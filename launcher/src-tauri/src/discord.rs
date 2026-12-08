//! Discord Rich Presence: "In the launcher", or what is being played.
//!
//! Discord is spoken to from a thread of its own, since its pipe blocks and Discord may
//! not be running at all. Nothing here can fail the launcher: with Discord closed, the
//! thread tries again once a minute and is otherwise asleep.

use std::{
    sync::mpsc::{self, Receiver, RecvTimeoutError, Sender},
    time::{Duration, Instant},
};

use discord_rich_presence::{
    DiscordIpc, DiscordIpcClient,
    activity::{Activity, Assets, Timestamps},
};
use glint_core::fs_util::now_unix;

const RETRY_EVERY: Duration = Duration::from_secs(60);
/// While connected or switched off there is nothing to wake up for.
const ASLEEP: Duration = Duration::from_secs(3600);
/// The art asset's name in the Discord application.
const LARGE_IMAGE: &str = "glint";

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub enum Presence {
    #[default]
    Idle,
    Playing {
        instance: String,
        mc_version: String,
        /// When the game started, for the elapsed time Discord shows.
        since: u64,
    },
}

impl Presence {
    fn details(&self) -> String {
        match self {
            Self::Idle => "In the launcher".into(),
            Self::Playing { mc_version, .. } => format!("Playing Minecraft {mc_version}"),
        }
    }

    fn state(&self) -> Option<&str> {
        match self {
            // Discord refuses a line shorter than two characters.
            Self::Playing { instance, .. } if instance.chars().count() >= 2 => Some(instance),
            _ => None,
        }
    }
}

enum Command {
    Show(Presence),
    Enable(bool),
}

/// The handle the rest of the launcher holds. Without a Discord application ID in this
/// build there is no thread behind it and every call does nothing.
pub struct Discord {
    commands: Option<Sender<Command>>,
}

impl Discord {
    pub fn start(client_id: Option<String>, enabled: bool) -> Self {
        let Some(client_id) = client_id else {
            return Self { commands: None };
        };
        let (commands, inbox) = mpsc::channel();
        let spawned = std::thread::Builder::new()
            .name("discord".into())
            .spawn(move || Worker::new(&client_id, enabled).run(&inbox));
        Self {
            commands: spawned.is_ok().then_some(commands),
        }
    }

    /// Whether this build can show a presence at all.
    pub fn available(&self) -> bool {
        self.commands.is_some()
    }

    pub fn show(&self, presence: Presence) {
        self.send(Command::Show(presence));
    }

    pub fn set_enabled(&self, enabled: bool) {
        self.send(Command::Enable(enabled));
    }

    fn send(&self, command: Command) {
        if let Some(commands) = &self.commands {
            let _ = commands.send(command);
        }
    }
}

struct Worker {
    client: DiscordIpcClient,
    enabled: bool,
    connected: bool,
    /// A pipe has been opened before, so it is closed before opening another.
    opened_pipe: bool,
    presence: Presence,
    /// When the launcher opened: the elapsed time shown while idle.
    opened: u64,
    next_attempt: Instant,
}

impl Worker {
    fn new(client_id: &str, enabled: bool) -> Self {
        Self {
            client: DiscordIpcClient::new(client_id),
            enabled,
            connected: false,
            opened_pipe: false,
            presence: Presence::Idle,
            opened: now_unix(),
            next_attempt: Instant::now(),
        }
    }

    fn run(mut self, inbox: &Receiver<Command>) {
        self.publish();
        loop {
            match inbox.recv_timeout(self.wait()) {
                Ok(Command::Show(presence)) => {
                    if presence != self.presence {
                        self.presence = presence;
                        self.publish();
                    }
                }
                Ok(Command::Enable(enabled)) => {
                    if enabled != self.enabled {
                        self.enabled = enabled;
                        if enabled {
                            self.next_attempt = Instant::now();
                            self.publish();
                        } else {
                            self.disconnect();
                        }
                    }
                }
                Err(RecvTimeoutError::Timeout) => self.publish(),
                // The launcher is going away.
                Err(RecvTimeoutError::Disconnected) => break,
            }
        }
        self.disconnect();
    }

    fn wait(&self) -> Duration {
        if !self.enabled || self.connected {
            return ASLEEP;
        }
        self.next_attempt
            .saturating_duration_since(Instant::now())
            .max(Duration::from_millis(100))
    }

    fn publish(&mut self) {
        if !self.enabled || !self.connect() {
            return;
        }
        let details = self.presence.details();
        let since = match &self.presence {
            Presence::Idle => self.opened,
            Presence::Playing { since, .. } => *since,
        };
        let mut activity = Activity::new()
            .details(details.as_str())
            .timestamps(Timestamps::new().start(since as i64))
            .assets(Assets::new().large_image(LARGE_IMAGE).large_text("Glint"));
        if let Some(state) = self.presence.state() {
            activity = activity.state(state);
        }
        if self.client.set_activity(activity).is_err() {
            // Discord was closed. Try again later rather than on every change.
            self.connected = false;
            self.next_attempt = Instant::now() + RETRY_EVERY;
        }
    }

    fn connect(&mut self) -> bool {
        if self.connected {
            return true;
        }
        if Instant::now() < self.next_attempt {
            return false;
        }
        self.next_attempt = Instant::now() + RETRY_EVERY;
        self.connected = self.handshake();
        self.connected
    }

    /// Open Discord's pipe and introduce the application. Done by hand because the
    /// library's own `connect` reports success whatever Discord answers, and Discord
    /// answers with a refusal and hangs up when nobody is signed in to it.
    fn handshake(&mut self) -> bool {
        if self.opened_pipe {
            let _ = self.client.close();
        }
        if self.client.connect_ipc().is_err() {
            return false;
        }
        self.opened_pipe = true;
        let hello = serde_json::json!({ "v": 1, "client_id": self.client.get_client_id() });
        // Opcode 1 is a normal message (Discord's READY); 2 is it closing the pipe.
        self.client.send(hello, 0).is_ok() && matches!(self.client.recv(), Ok((1, _)))
    }

    fn disconnect(&mut self) {
        if self.connected {
            let _ = self.client.clear_activity();
            let _ = self.client.close();
            self.connected = false;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn says_what_is_being_played() {
        let playing = Presence::Playing {
            instance: "Vanilla+ Performance".into(),
            mc_version: "26.3".into(),
            since: 1,
        };
        assert_eq!(playing.details(), "Playing Minecraft 26.3");
        assert_eq!(playing.state(), Some("Vanilla+ Performance"));
        assert_eq!(Presence::Idle.details(), "In the launcher");
        assert_eq!(Presence::Idle.state(), None);
        // Too short a name for Discord to accept as a line.
        let short = Presence::Playing {
            instance: "A".into(),
            mc_version: "26.3".into(),
            since: 1,
        };
        assert_eq!(short.state(), None);
    }

    /// Against a real, running Discord: `GLINT_DISCORD_CLIENT_ID=... cargo test -p
    /// glint-launcher live_presence -- --ignored`. Shows the presence for a few seconds.
    #[test]
    #[ignore]
    fn live_presence() {
        let id = glint_core::config::discord_client_id().expect("an application ID");
        let mut worker = Worker::new(&id, true);
        worker.presence = Presence::Playing {
            instance: "Vanilla+ Performance".into(),
            mc_version: "26.3".into(),
            since: now_unix(),
        };
        worker.publish();
        assert!(worker.connected, "Discord did not accept the presence");
        std::thread::sleep(Duration::from_secs(8));
        worker.disconnect();
    }

    #[test]
    fn does_nothing_without_an_application_id() {
        let discord = Discord::start(None, true);
        assert!(!discord.available());
        discord.show(Presence::Idle);
        discord.set_enabled(false);
    }
}
