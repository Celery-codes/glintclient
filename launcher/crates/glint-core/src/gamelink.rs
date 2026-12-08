//! A line from the launcher to the games it started, for notices to show in game.
//!
//! The launcher listens on this machine only and writes where in
//! `shared/notify.json`: the port, and a token only a reader of that file can know, so
//! another program on the machine can't pose as a game. A game running the Glint mod
//! connects and then waits; the launcher writes one line of JSON per notice. The mod's
//! side is `notify/LauncherLink.java`.

use std::{
    sync::{Arc, Mutex},
    time::Duration,
};

use serde::Serialize;
use tokio::{
    io::{AsyncBufReadExt, AsyncWriteExt, BufReader},
    net::{TcpListener, TcpStream},
    sync::mpsc,
};

use crate::{Result, fs_util, paths::Paths};

/// How long a new connection has to say the token.
const HELLO_TIMEOUT: Duration = Duration::from_secs(5);

#[derive(Serialize)]
struct Where<'a> {
    port: u16,
    token: &'a str,
}

/// What a game shows: a toast with a title and one line under it.
#[derive(Debug, Clone, Serialize)]
pub struct Notice {
    pub title: String,
    pub body: String,
}

type Games = Arc<Mutex<Vec<mpsc::UnboundedSender<String>>>>;

/// The listening end. Cheap to clone; dropping it does not stop the listener.
#[derive(Clone, Default)]
pub struct GameLink {
    games: Games,
}

fn random_token() -> String {
    use sha2::{Digest, Sha256};
    // No random-number crate in the workspace: the hasher's own random keys, the clock
    // and this process are more than a same-machine guess can reach.
    let mut hash = Sha256::new();
    let state = std::collections::hash_map::RandomState::new();
    let seed = std::hash::BuildHasher::hash_one(&state, std::process::id());
    hash.update(seed.to_le_bytes());
    hash.update(std::hash::BuildHasher::hash_one(&state, fs_util::now_unix()).to_le_bytes());
    if let Ok(now) = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH) {
        hash.update(now.as_nanos().to_le_bytes());
    }
    hex::encode(hash.finalize())
}

impl GameLink {
    /// Start listening and say where in the shared folder. Must be called inside a
    /// Tokio runtime.
    pub async fn start(paths: &Paths) -> Result<Self> {
        let listener = TcpListener::bind(("127.0.0.1", 0)).await?;
        let port = listener.local_addr()?.port();
        let token = random_token();
        fs_util::write_json(
            &paths.shared_dir().join("notify.json"),
            &Where {
                port,
                token: &token,
            },
        )
        .await?;
        let link = Self::default();
        let games = link.games.clone();
        tokio::spawn(async move {
            loop {
                let Ok((stream, _)) = listener.accept().await else {
                    continue;
                };
                tokio::spawn(serve(stream, token.clone(), games.clone()));
            }
        });
        Ok(link)
    }

    /// How many games are listening.
    pub fn connected(&self) -> usize {
        let mut games = self.games.lock().unwrap();
        games.retain(|game| !game.is_closed());
        games.len()
    }

    /// Show `notice` in every running game. Returns how many it was sent to.
    pub fn send(&self, notice: &Notice) -> usize {
        let Ok(line) = serde_json::to_string(notice) else {
            return 0;
        };
        let mut games = self.games.lock().unwrap();
        games.retain(|game| game.send(line.clone()).is_ok());
        games.len()
    }
}

async fn serve(stream: TcpStream, token: String, games: Games) {
    let (read, mut write) = stream.into_split();
    let mut lines = BufReader::new(read).lines();
    let hello = tokio::time::timeout(HELLO_TIMEOUT, lines.next_line()).await;
    if !matches!(hello, Ok(Ok(Some(said))) if said == token) {
        return;
    }
    let (sender, mut notices) = mpsc::unbounded_channel::<String>();
    games.lock().unwrap().push(sender);
    loop {
        tokio::select! {
            notice = notices.recv() => {
                let Some(mut line) = notice else { return };
                line.push('\n');
                if write.write_all(line.as_bytes()).await.is_err() {
                    return;
                }
            }
            // The game says nothing after its token: anything read here is it leaving.
            _ = lines.next_line() => return,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    async fn connect(paths: &Paths, token: Option<&str>) -> BufReader<TcpStream> {
        let file: serde_json::Value =
            fs_util::read_json_opt(&paths.shared_dir().join("notify.json"))
                .await
                .unwrap()
                .unwrap();
        let port = file["port"].as_u64().unwrap() as u16;
        let mut stream = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        let token = token.unwrap_or_else(|| file["token"].as_str().unwrap());
        stream
            .write_all(format!("{token}\n").as_bytes())
            .await
            .unwrap();
        BufReader::new(stream)
    }

    async fn settle() {
        tokio::time::sleep(Duration::from_millis(150)).await;
    }

    #[tokio::test]
    async fn a_game_with_the_token_gets_notices() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let link = GameLink::start(&paths).await.unwrap();
        assert_eq!(link.connected(), 0);

        let mut game = connect(&paths, None).await;
        settle().await;
        assert_eq!(link.connected(), 1);
        let notice = Notice {
            title: "Alex".into(),
            body: "hi \"there\"\nsecond line".into(),
        };
        assert_eq!(link.send(&notice), 1);
        let mut line = String::new();
        game.read_line(&mut line).await.unwrap();
        let got: serde_json::Value = serde_json::from_str(&line).unwrap();
        assert_eq!(got["title"], "Alex");
        // One notice is one line, whatever the text holds.
        assert_eq!(got["body"], "hi \"there\"\nsecond line");

        drop(game);
        settle().await;
        assert_eq!(link.connected(), 0);
    }

    #[tokio::test]
    async fn a_stranger_gets_nothing() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let link = GameLink::start(&paths).await.unwrap();
        let _stranger = connect(&paths, Some("not-the-token")).await;
        settle().await;
        assert_eq!(link.connected(), 0);
    }
}
