use std::{
    collections::{HashMap, HashSet, VecDeque},
    path::PathBuf,
    sync::Mutex,
};

use glint_core::{
    auth::{SignedIn, store::KeyringStore},
    capes::TokenCache,
    config::Preferences,
    launch::{GameHandle, LogLine},
    paths::Paths,
    stats::Tracker,
};
use tokio::task::AbortHandle;

use crate::discord::{Discord, Presence};

/// How many log lines are kept per instance for the log view to load when it opens.
pub const LOG_CAPACITY: usize = 5000;

/// What an instance that isn't idle is doing.
pub enum Activity {
    /// Installing or signing in. Aborting the task cancels it.
    Preparing(AbortHandle),
    Running(GameHandle),
}

pub struct AppState {
    pub paths: Paths,
    pub client: reqwest::Client,
    pub secrets: KeyringStore,
    pub total_memory_mb: u32,
    /// Minecraft sessions by account UUID, kept in memory only and reused until they
    /// are close to expiring.
    pub sessions: Mutex<HashMap<String, SignedIn>>,
    pub activity: Mutex<HashMap<String, Activity>>,
    pub logs: Mutex<HashMap<String, VecDeque<LogLine>>>,
    pub pending_login: Mutex<Option<AbortHandle>>,
    /// The saved preferences, kept here for code that can't wait on a file read, such
    /// as the window's close handler.
    pub preferences: Mutex<Preferences>,
    /// Running instances the window was hidden for. It comes back when the last exits.
    pub hidden_for: Mutex<HashSet<String>>,
    /// Serializes changes to mod folders and their indexes, so two installs can't
    /// overwrite each other's bookkeeping.
    pub mods_lock: tokio::sync::Mutex<()>,
    /// One session refresh at a time: commands that arrive together share the result
    /// instead of each asking Microsoft and Mojang, which rate-limits that.
    pub session_lock: tokio::sync::Mutex<()>,
    /// Cape-service tokens, one Mojang handshake per account per run.
    pub capes_tokens: TokenCache,
    /// Play sessions, for the Statistics page.
    pub stats: Tracker,
    pub discord: Discord,
    /// What friends were last told the player is doing, to notice when it changes.
    pub friends_activity: Mutex<Option<glint_core::friends::Activity>>,
    /// The line to running games, for notices shown in game. Empty until it is up.
    pub game_link: Mutex<Option<glint_core::gamelink::GameLink>>,
    /// Numbers the scratch files of shares in transit, so two made at once differ.
    pub share_counter: std::sync::atomic::AtomicU32,
}

impl AppState {
    pub fn new(data_dir: PathBuf) -> glint_core::Result<Self> {
        let paths = Paths::new(data_dir);
        Ok(Self {
            stats: Tracker::load(&paths),
            // Switched on once the saved preferences are known.
            discord: Discord::start(glint_core::config::discord_client_id(), false),
            paths,
            client: glint_core::http_client()?,
            secrets: KeyringStore,
            total_memory_mb: glint_core::system::total_memory_mb(),
            sessions: Mutex::default(),
            activity: Mutex::default(),
            logs: Mutex::default(),
            pending_login: Mutex::default(),
            preferences: Mutex::default(),
            hidden_for: Mutex::default(),
            mods_lock: tokio::sync::Mutex::default(),
            session_lock: tokio::sync::Mutex::default(),
            capes_tokens: TokenCache::default(),
            friends_activity: Mutex::default(),
            game_link: Mutex::default(),
            share_counter: Default::default(),
        })
    }

    /// Tell Discord what the launcher is doing now: the game most recently started,
    /// or nothing in particular.
    pub fn refresh_presence(&self) {
        self.discord.show(match self.stats.playing() {
            Some(session) => Presence::Playing {
                instance: session.instance_name,
                mc_version: session.mc_version,
                since: session.started,
            },
            None => Presence::Idle,
        });
    }

    pub fn push_log(&self, instance_id: &str, lines: &[LogLine]) {
        let mut logs = self.logs.lock().unwrap();
        let buffer = logs.entry(instance_id.to_string()).or_default();
        buffer.extend(lines.iter().cloned());
        let overflow = buffer.len().saturating_sub(LOG_CAPACITY);
        buffer.drain(..overflow);
    }
}
