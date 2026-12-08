//! Play sessions: when each game ran, on which instance and account, and which worlds
//! and servers it was in. The Statistics page is drawn from these.
//!
//! A session is opened when the game starts and closed when it exits. Where the player
//! is comes from the game's own log lines. A game the launcher is not watching (started
//! in "close the launcher" mode, or still running when the launcher quit) is picked up
//! again from its process ID and, once it has ended, from its `latest.log`.

use std::{
    collections::HashSet,
    path::{Path, PathBuf},
    sync::Mutex,
};

use serde::{Deserialize, Serialize};

use crate::{fs_util, instance::Instance, paths::Paths};

/// The Glint mod logs this when a world or server is left, which the game itself does
/// not announce for a server. The mod's side is `GlintClient.java`.
pub const LEFT_MARKER: &str = "Glint: left the world";

/// A step back in a log's clock larger than this is midnight passing, not two threads
/// writing a moment out of order.
const ROLLOVER_SLACK_SECS: i64 = 12 * 3600;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PlaceKind {
    Singleplayer,
    Server,
}

/// A stretch of a session spent in one world or on one server.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Place {
    pub kind: PlaceKind,
    /// The address as typed, for a server.
    #[serde(default)]
    pub host: Option<String>,
    #[serde(default)]
    pub port: Option<u16>,
    pub joined: u64,
    /// None while still there.
    #[serde(default)]
    pub left: Option<u64>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Session {
    pub instance_id: String,
    /// Kept here so the numbers outlive the instance being renamed or deleted.
    pub instance_name: String,
    pub mc_version: String,
    /// Account UUID without dashes. None for an offline test launch.
    #[serde(default)]
    pub account: Option<String>,
    pub started: u64,
    /// None while the game is running.
    #[serde(default)]
    pub ended: Option<u64>,
    /// The last time the game was known to be running, to end the session by if the
    /// machine went down with it.
    pub last_seen: u64,
    #[serde(default)]
    pub pid: Option<u32>,
    #[serde(default)]
    pub places: Vec<Place>,
}

#[derive(Debug, Default, Serialize, Deserialize)]
struct StatsFile {
    #[serde(default)]
    sessions: Vec<Session>,
}

/// What a log line says about where the player is.
#[derive(Debug, PartialEq, Eq)]
enum Move {
    Joined(Place),
    Left,
}

/// The message of a game log line: what follows `[12:00:00] [Render thread/INFO]: `.
fn message(line: &str) -> &str {
    match line.split_once("]: ") {
        Some((head, message)) if head.starts_with('[') => message,
        _ => line,
    }
}

fn parse_move(line: &str, now: u64) -> Option<Move> {
    let message = message(line).trim_end();
    if let Some(address) = message.strip_prefix("Connecting to ") {
        // "mc.example.net, 25565". Other mods log their own "Connecting to ..." lines
        // with a prefix in front, which the strip above does not match.
        let (host, port) = match address.rsplit_once(", ") {
            Some((host, port)) => (host, port.trim().parse().ok()),
            None => (address, None),
        };
        let host = host.trim().trim_end_matches('.').to_ascii_lowercase();
        if host.is_empty() || host.contains(' ') {
            return None;
        }
        return Some(Move::Joined(Place {
            kind: PlaceKind::Server,
            host: Some(host),
            port,
            joined: now,
            left: None,
        }));
    }
    if message.starts_with("Starting integrated minecraft server") {
        return Some(Move::Joined(Place {
            kind: PlaceKind::Singleplayer,
            host: None,
            port: None,
            joined: now,
            left: None,
        }));
    }
    const LEAVING: &[&str] = &[
        LEFT_MARKER,
        "Stopping singleplayer server",
        "Client disconnected with reason",
        "Disconnected from server",
        "Lost connection to server",
        "Connection lost",
        "Couldn't connect to server",
        "Stopping!",
    ];
    LEAVING
        .iter()
        .any(|marker| message.starts_with(marker))
        .then_some(Move::Left)
}

impl Session {
    pub fn is_open(&self) -> bool {
        self.ended.is_none()
    }

    fn leave(&mut self, now: u64) {
        if let Some(place) = self.places.last_mut()
            && place.left.is_none()
        {
            place.left = Some(now.max(place.joined));
        }
    }

    /// Returns whether the line changed anything.
    fn observe(&mut self, line: &str, now: u64) -> bool {
        match parse_move(line, now) {
            Some(Move::Joined(place)) => {
                self.leave(now);
                self.places.push(place);
                true
            }
            Some(Move::Left) => {
                let open = self.places.last().is_some_and(|p| p.left.is_none());
                self.leave(now);
                open
            }
            None => false,
        }
    }

    fn end(&mut self, now: u64) {
        let ended = now.max(self.started);
        self.leave(ended);
        self.ended = Some(ended);
        self.last_seen = ended;
        self.pid = None;
    }
}

/// Seconds into the day from a log line's `[12:34:56]` stamp.
fn clock(line: &str) -> Option<i64> {
    let stamp = line.strip_prefix('[')?.split(']').next()?;
    // Some packs' log setups put the date first: take the last word.
    let time = stamp.rsplit(' ').next()?;
    let mut parts = time.split(':');
    let hours: i64 = parts.next()?.parse().ok()?;
    let minutes: i64 = parts.next()?.parse().ok()?;
    // Seconds may carry a fraction.
    let seconds: i64 = parts.next()?.split(['.', ',']).next()?.parse().ok()?;
    (parts.next().is_none() && hours < 24 && minutes < 60 && seconds < 61)
        .then_some(hours * 3600 + minutes * 60 + seconds)
}

/// Rebuild a finished session's places from the game's log, and learn when it ended.
///
/// The log only has times of day, so lines are placed by counting back from the file's
/// last change, which is when its last line was written. `modified` is that time.
/// Returns the end time, or None if the log has no dated lines.
fn replay(session: &mut Session, log: &str, modified: u64) -> Option<u64> {
    // Seconds since the first dated line, for each line that has a stamp.
    let mut lines: Vec<(i64, &str)> = Vec::new();
    let (mut days, mut previous) = (0i64, None);
    for line in log.lines() {
        let Some(clock) = clock(line) else { continue };
        if let Some(previous) = previous
            && clock + ROLLOVER_SLACK_SECS < previous
        {
            days += 1;
        }
        previous = Some(clock);
        lines.push((days * 86400 + clock, line));
    }
    let last = lines.last()?.0;
    session.places.clear();
    for (at, line) in &lines {
        let behind = (last - at).max(0) as u64;
        let now = modified.saturating_sub(behind).max(session.started);
        session.observe(line, now);
    }
    Some(modified.max(session.started))
}

/// Whether the game a session recorded is still running: a process with its ID that
/// started when the session did. An ID alone could by now belong to something else.
pub fn game_alive(pid: u32, started: u64) -> bool {
    use sysinfo::{Pid, ProcessRefreshKind, ProcessesToUpdate, System};
    let Ok(mut system) = System::new() else {
        return false;
    };
    let pid = Pid::from_u32(pid);
    system.refresh_processes_specifics(
        ProcessesToUpdate::Some(&[pid]),
        true,
        ProcessRefreshKind::nothing(),
    );
    system
        .process(pid)
        .is_some_and(|process| process.start_time() <= started + 30)
}

struct Inner {
    sessions: Vec<Session>,
    /// Instances whose running game this launcher is watching.
    live: HashSet<String>,
}

/// The session list, kept in memory and written to `stats/sessions.json` on change.
pub struct Tracker {
    file: PathBuf,
    inner: Mutex<Inner>,
}

impl Tracker {
    pub fn file_for(paths: &Paths) -> PathBuf {
        paths.root().join("stats").join("sessions.json")
    }

    /// A file that can't be read is set aside and the list starts empty: losing the
    /// numbers is better than a launcher that won't start or launch.
    pub fn load(paths: &Paths) -> Self {
        let file = Self::file_for(paths);
        let sessions = match std::fs::read(&file) {
            Ok(bytes) => match serde_json::from_slice::<StatsFile>(&bytes) {
                Ok(stats) => stats.sessions,
                Err(_) => {
                    let _ = std::fs::rename(&file, file.with_extension("json.unreadable"));
                    Vec::new()
                }
            },
            Err(_) => Vec::new(),
        };
        Self {
            file,
            inner: Mutex::new(Inner {
                sessions,
                live: HashSet::new(),
            }),
        }
    }

    fn save(&self, inner: &Inner) {
        let write = || -> std::io::Result<()> {
            if let Some(parent) = self.file.parent() {
                std::fs::create_dir_all(parent)?;
            }
            let stats = serde_json::json!({ "sessions": inner.sessions });
            let tmp = fs_util::tmp_path(&self.file);
            std::fs::write(&tmp, serde_json::to_vec(&stats)?)?;
            std::fs::rename(&tmp, &self.file)
        };
        if let Err(error) = write() {
            eprintln!("couldn't save the play statistics: {error}");
        }
    }

    pub fn sessions(&self) -> Vec<Session> {
        self.inner.lock().unwrap().sessions.clone()
    }

    /// The running game most recently started under this launcher's eye, if any.
    pub fn playing(&self) -> Option<Session> {
        let inner = self.inner.lock().unwrap();
        inner
            .sessions
            .iter()
            .filter(|s| s.is_open() && inner.live.contains(&s.instance_id))
            .max_by_key(|s| s.started)
            .cloned()
    }

    /// The game is about to start. `watched` is false for a game this launcher will
    /// not see exit.
    pub fn begin(&self, instance: &Instance, account: Option<&str>, watched: bool, now: u64) {
        let mut inner = self.inner.lock().unwrap();
        // One game per instance: anything still open for it ended without being seen.
        for session in &mut inner.sessions {
            if session.is_open() && session.instance_id == instance.id {
                let ended = session.last_seen;
                session.end(ended);
            }
        }
        inner.sessions.push(Session {
            instance_id: instance.id.clone(),
            instance_name: instance.name.clone(),
            mc_version: instance.mc_version.clone(),
            account: account.map(str::to_string),
            started: now,
            ended: None,
            last_seen: now,
            pid: None,
            places: Vec::new(),
        });
        if watched {
            inner.live.insert(instance.id.clone());
        }
        self.save(&inner);
    }

    fn open_mut<'a>(inner: &'a mut Inner, instance_id: &str) -> Option<&'a mut Session> {
        inner
            .sessions
            .iter_mut()
            .rev()
            .find(|s| s.is_open() && s.instance_id == instance_id)
    }

    /// The game started, as this process.
    pub fn started(&self, instance_id: &str, pid: Option<u32>) {
        let mut inner = self.inner.lock().unwrap();
        if let Some(session) = Self::open_mut(&mut inner, instance_id) {
            session.pid = pid;
            self.save(&inner);
        }
    }

    /// The game never started: forget the session `begin` opened.
    pub fn cancel(&self, instance_id: &str) {
        let mut inner = self.inner.lock().unwrap();
        inner.live.remove(instance_id);
        if let Some(index) = inner
            .sessions
            .iter()
            .rposition(|s| s.is_open() && s.instance_id == instance_id)
        {
            inner.sessions.remove(index);
            self.save(&inner);
        }
    }

    /// Lines the running game just printed. True if they moved the player: into a
    /// world or server, or out of one.
    pub fn observe<'a>(
        &self,
        instance_id: &str,
        lines: impl Iterator<Item = &'a str>,
        now: u64,
    ) -> bool {
        let mut inner = self.inner.lock().unwrap();
        if !inner.live.contains(instance_id) {
            return false;
        }
        let Some(session) = Self::open_mut(&mut inner, instance_id) else {
            return false;
        };
        let mut changed = false;
        for line in lines {
            changed |= session.observe(line, now);
        }
        if changed {
            session.last_seen = now;
            self.save(&inner);
        }
        changed
    }

    /// The watched game exited.
    pub fn end(&self, instance_id: &str, now: u64) {
        let mut inner = self.inner.lock().unwrap();
        inner.live.remove(instance_id);
        if let Some(session) = Self::open_mut(&mut inner, instance_id) {
            session.end(now);
            self.save(&inner);
        }
    }

    /// Whether any session is open, so the caller knows there is something to tick for.
    pub fn any_open(&self) -> bool {
        self.inner.lock().unwrap().sessions.iter().any(Session::is_open)
    }

    /// Keep open sessions current: note that watched games are still running, and
    /// close unwatched ones whose game has gone, reading what happened from its log.
    /// `alive` answers whether a session's game is still running.
    pub fn tick(&self, paths: &Paths, alive: impl Fn(u32, u64) -> bool, now: u64) {
        let mut inner = self.inner.lock().unwrap();
        let Inner { sessions, live } = &mut *inner;
        let mut changed = false;
        for session in sessions.iter_mut().filter(|s| s.is_open()) {
            let running = live.contains(&session.instance_id)
                || session.pid.is_some_and(|pid| alive(pid, session.started));
            if running {
                session.last_seen = now;
            } else {
                let log = paths
                    .instance_game_dir(&session.instance_id)
                    .join("logs")
                    .join("latest.log");
                let ended = finish_from_log(session, &log, now);
                session.end(ended);
            }
            changed = true;
        }
        if changed {
            self.save(&inner);
        }
    }
}

/// Fill in an unwatched session from the game's log and return when it ended: the
/// log's last line or the last time the game was seen running, whichever is later.
fn finish_from_log(session: &mut Session, log: &Path, now: u64) -> u64 {
    let modified = std::fs::metadata(log)
        .and_then(|meta| meta.modified())
        .map(fs_util::unix_secs)
        .unwrap_or(0);
    // A log last written before the session began belongs to an earlier run.
    if modified < session.started {
        return session.last_seen;
    }
    let modified = modified.min(now);
    let Ok(bytes) = std::fs::read(log) else {
        return modified;
    };
    let ended = replay(session, &String::from_utf8_lossy(&bytes), modified).unwrap_or(modified);
    // A game sitting idle writes nothing, so one that was killed may have run on well
    // past its last line.
    ended.max(session.last_seen)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn instance(id: &str) -> Instance {
        serde_json::from_value(serde_json::json!({
            "id": id,
            "name": format!("Name of {id}"),
            "mc_version": "26.3",
            "loader_version": "0.17.0",
            "memory_mb": 4096,
            "created_at": 1,
        }))
        .unwrap()
    }

    fn tracker() -> (tempfile::TempDir, Paths, Tracker) {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let tracker = Tracker::load(&paths);
        (dir, paths, tracker)
    }

    #[test]
    fn reads_joins_and_leaves_from_log_lines() {
        let joined = parse_move(
            "[12:00:00] [Render thread/INFO]: Connecting to MC.Example.net, 25565",
            7,
        );
        let Some(Move::Joined(place)) = joined else {
            panic!("expected a join");
        };
        assert_eq!(place.host.as_deref(), Some("mc.example.net"));
        assert_eq!((place.port, place.joined), (Some(25565), 7));

        let single = parse_move(
            "[12:00:00] [Server thread/INFO]: Starting integrated minecraft server version 26.3",
            7,
        );
        assert!(matches!(single, Some(Move::Joined(p)) if p.kind == PlaceKind::Singleplayer));

        for line in [
            "[12:00:00] [Render thread/INFO]: Glint: left the world",
            "[12:00:00] [Server thread/INFO]: Stopping singleplayer server as player logged out",
            "[12:00:00] [Render thread/WARN]: Client disconnected with reason: Kicked",
            "[12:00:00] [Render thread/INFO]: Stopping!",
        ] {
            assert_eq!(parse_move(line, 7), Some(Move::Left), "{line}");
        }
        // Another mod's line that merely contains the words.
        for line in [
            "[12:00:00] [Render thread/INFO]: [voicechat] Connecting to voice chat server: '127.0.0.1:60557'",
            "[12:00:00] [Render thread/INFO]: Stopping worker threads",
            "[12:00:00] [Render thread/INFO]: [CHAT] Connecting to lobby, 3",
        ] {
            assert_eq!(parse_move(line, 7), None, "{line}");
        }
    }

    #[test]
    fn a_watched_session_records_places_and_survives_a_reload() {
        let (_dir, paths, tracker) = tracker();
        tracker.begin(&instance("a"), Some("uuid"), true, 100);
        tracker.started("a", Some(42));
        let lines = [
            "[12:00:00] [Server thread/INFO]: Starting integrated minecraft server version 26.3",
        ];
        tracker.observe("a", lines.into_iter(), 110);
        // Joining a server ends the stay in the world before it.
        let lines = ["[12:00:00] [Render thread/INFO]: Connecting to play.example.net, 25565"];
        tracker.observe("a", lines.into_iter(), 200);
        assert_eq!(tracker.playing().unwrap().instance_id, "a");
        tracker.end("a", 500);
        assert!(tracker.playing().is_none());

        let sessions = Tracker::load(&paths).sessions();
        assert_eq!(sessions.len(), 1);
        let session = &sessions[0];
        assert_eq!((session.started, session.ended), (100, Some(500)));
        assert_eq!(session.account.as_deref(), Some("uuid"));
        assert_eq!(session.instance_name, "Name of a");
        assert_eq!(session.places.len(), 2);
        assert_eq!(session.places[0].kind, PlaceKind::Singleplayer);
        assert_eq!((session.places[0].joined, session.places[0].left), (110, Some(200)));
        assert_eq!((session.places[1].joined, session.places[1].left), (200, Some(500)));
    }

    #[test]
    fn a_launch_that_fails_leaves_no_session() {
        let (_dir, paths, tracker) = tracker();
        tracker.begin(&instance("a"), None, true, 100);
        tracker.cancel("a");
        assert!(tracker.sessions().is_empty());
        assert!(Tracker::load(&paths).sessions().is_empty());
    }

    #[test]
    fn starting_again_closes_what_was_left_open() {
        let (_dir, _paths, tracker) = tracker();
        tracker.begin(&instance("a"), None, false, 100);
        tracker.begin(&instance("a"), None, true, 900);
        let sessions = tracker.sessions();
        assert_eq!(sessions[0].ended, Some(100));
        assert!(sessions[1].is_open());
    }

    #[test]
    fn an_unwatched_session_stays_open_while_its_game_runs() {
        let (_dir, paths, tracker) = tracker();
        tracker.begin(&instance("a"), None, false, 100);
        tracker.started("a", Some(42));
        tracker.tick(&paths, |pid, started| pid == 42 && started == 100, 400);
        let session = &tracker.sessions()[0];
        assert!(session.is_open());
        assert_eq!(session.last_seen, 400);
        // Nothing watched, so nothing is "playing" as far as this launcher knows.
        assert!(tracker.playing().is_none());
    }

    #[test]
    fn an_unwatched_session_is_finished_from_its_log() {
        let (_dir, paths, tracker) = tracker();
        let log_dir = paths.instance_game_dir("a").join("logs");
        std::fs::create_dir_all(&log_dir).unwrap();
        let now = fs_util::now_unix();
        // Started ten minutes ago; the log, written just now, runs across midnight.
        tracker.begin(&instance("a"), None, false, now - 600);
        tracker.started("a", Some(42));
        std::fs::write(
            log_dir.join("latest.log"),
            "[23:55:00] [Render thread/INFO]: Setting user: Someone\n\
             [23:56:00] [Render thread/INFO]: Connecting to play.example.net, 25565\n\
             not a dated line\n\
             [23:59:00] [Render thread/INFO]: Glint: left the world\n\
             [00:01:00] [Server thread/INFO]: Starting integrated minecraft server version 26.3\n\
             [00:04:00] [Render thread/INFO]: Stopping!\n",
        )
        .unwrap();
        tracker.tick(&paths, |_, _| false, now + 5);

        let session = &tracker.sessions()[0];
        let ended = session.ended.expect("closed");
        assert!(ended >= now && ended <= now + 5, "{ended} vs {now}");
        assert_eq!(session.places.len(), 2);
        let server = &session.places[0];
        assert_eq!(server.host.as_deref(), Some("play.example.net"));
        // Joined eight minutes before the last line, left three minutes later.
        assert_eq!(ended - server.joined, 8 * 60);
        assert_eq!(server.left.unwrap() - server.joined, 3 * 60);
        let world = &session.places[1];
        assert_eq!(world.kind, PlaceKind::Singleplayer);
        assert_eq!(ended - world.joined, 3 * 60);
        assert_eq!(world.left, Some(ended));
    }

    #[test]
    fn an_unwatched_session_without_a_log_ends_when_last_seen() {
        let (_dir, paths, tracker) = tracker();
        tracker.begin(&instance("a"), None, false, 100);
        tracker.tick(&paths, |_, _| true, 250);
        tracker.tick(&paths, |_, _| false, 900);
        // No pid was recorded, so the first tick already found nothing running.
        assert_eq!(tracker.sessions()[0].ended, Some(100));
    }

    #[test]
    fn a_game_killed_while_idle_ends_when_last_seen_not_at_its_last_line() {
        let (_dir, paths, tracker) = tracker();
        let log_dir = paths.instance_game_dir("a").join("logs");
        std::fs::create_dir_all(&log_dir).unwrap();
        let now = fs_util::now_unix();
        tracker.begin(&instance("a"), None, false, now - 600);
        tracker.started("a", Some(42));
        std::fs::write(
            log_dir.join("latest.log"),
            "[12:00:00] [Render thread/INFO]: Setting user: Someone
",
        )
        .unwrap();
        // Still running five minutes after that line, gone a minute later.
        tracker.tick(&paths, |_, _| true, now + 300);
        tracker.tick(&paths, |_, _| false, now + 360);
        assert_eq!(tracker.sessions()[0].ended, Some(now + 300));
    }

    #[test]
    fn an_unreadable_file_is_set_aside() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let file = Tracker::file_for(&paths);
        std::fs::create_dir_all(file.parent().unwrap()).unwrap();
        std::fs::write(&file, "{ not json").unwrap();
        let tracker = Tracker::load(&paths);
        assert!(tracker.sessions().is_empty());
        assert!(file.with_extension("json.unreadable").exists());
    }

    #[test]
    fn knows_a_running_process_from_a_reused_id() {
        let now = fs_util::now_unix();
        // This test's own process: running, and started before now.
        assert!(game_alive(std::process::id(), now));
        // The same ID for a session from long before this process existed.
        assert!(!game_alive(std::process::id(), 1000));
    }

    #[test]
    fn reads_log_clocks() {
        assert_eq!(clock("[12:29:00] [Render thread/INFO]: x"), Some(44940));
        assert_eq!(clock("[12:29:00.123] x"), Some(44940));
        assert_eq!(clock("[2026-11-19 12:29:00] x"), Some(44940));
        assert_eq!(clock("[Render thread/INFO]: x"), None);
        assert_eq!(clock("	at java.base/Thread.run"), None);
    }
}
