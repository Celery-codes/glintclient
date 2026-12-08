//! Glint friends: the parts that need this machine rather than the friends service.
//!
//! The service is a Supabase project, and the launcher's window talks to it directly.
//! What lives here is what the window must not or cannot do: proving the Minecraft
//! account (which uses the account's token, kept on this side), and saying what the
//! player is doing right now.

use serde::{Deserialize, Serialize};
use serde_json::json;

use crate::{
    Error, Result,
    capes::mojang_join,
    launch::Session,
    stats::{self, PlaceKind},
};

pub const ENV_SUPABASE_URL: &str = "GLINT_SUPABASE_URL";
pub const ENV_SUPABASE_ANON_KEY: &str = "GLINT_SUPABASE_ANON_KEY";

/// Minecraft's default port, left off an address.
const DEFAULT_PORT: u16 = 25565;

/// Where the friends service is. Neither value is a secret (the key is the public one,
/// and the database decides what each player may see), but they belong to whoever
/// publishes the build, so they come from the environment or are compiled in.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Service {
    pub url: String,
    pub anon_key: String,
}

fn setting(env: &str, builtin: Option<&'static str>) -> Option<String> {
    std::env::var(env)
        .ok()
        .or_else(|| builtin.map(str::to_string))
        .map(|v| v.trim().trim_end_matches('/').to_string())
        .filter(|v| !v.is_empty())
}

/// None means this build has no friends service, and the launcher hides the feature.
pub fn service() -> Option<Service> {
    let url = setting(ENV_SUPABASE_URL, option_env!("GLINT_SUPABASE_URL"))?;
    let anon_key = setting(ENV_SUPABASE_ANON_KEY, option_env!("GLINT_SUPABASE_ANON_KEY"))?;
    url.starts_with("https://").then_some(Service { url, anon_key })
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Challenge {
    server_id: String,
    challenge: String,
}

#[derive(Deserialize)]
struct ServiceError {
    error: String,
}

/// What the service hands back once Mojang has confirmed the account: a one-time code
/// the window trades for a session. It is not a Minecraft credential.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Login {
    pub token_hash: String,
    pub user_id: String,
    pub mc_uuid: String,
    pub username: String,
}

async fn call<T: serde::de::DeserializeOwned>(
    client: &reqwest::Client,
    service: &Service,
    body: serde_json::Value,
) -> Result<T> {
    let response = client
        .post(format!("{}/functions/v1/mc-auth", service.url))
        .header("apikey", &service.anon_key)
        .json(&body)
        .send()
        .await?;
    if response.status().is_success() {
        return Ok(response.json().await?);
    }
    let status = response.status();
    let message = response
        .json::<ServiceError>()
        .await
        .map(|e| e.error)
        .unwrap_or_else(|_| format!("The friends service answered {status}."));
    Err(Error::Other(message))
}

/// Prove the account to the friends service: a nonce from the service, Mojang's join
/// handshake with it, then the service asks Mojang and answers with a login code. The
/// Minecraft token goes to Mojang only.
pub async fn handshake(
    client: &reqwest::Client,
    service: &Service,
    session: &Session,
) -> Result<Login> {
    let Challenge {
        server_id,
        challenge,
    } = call(client, service, json!({ "action": "challenge" })).await?;
    mojang_join(client, session, &server_id).await?;
    call(
        client,
        service,
        json!({
            "action": "session",
            "username": session.username,
            "serverId": server_id,
            "challenge": challenge,
        }),
    )
    .await
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Status {
    Launcher,
    Ingame,
}

/// What the player is doing, as friends will see it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Activity {
    pub status: Status,
    /// In a game: where. None in the game's menus.
    pub place: Option<PlaceKind>,
    /// `host`, or `host:port` for an unusual port.
    pub server: Option<String>,
    pub mc_version: Option<String>,
    /// The account playing, so one account's game is never shown as another's.
    pub account: Option<String>,
}

impl Activity {
    pub fn launcher() -> Self {
        Self {
            status: Status::Launcher,
            place: None,
            server: None,
            mc_version: None,
            account: None,
        }
    }
}

/// `host:port` as a player would type it.
pub fn address(host: &str, port: Option<u16>) -> String {
    // A bare IPv6 address needs brackets before a port can follow it.
    let host = if host.contains(':') && !host.starts_with('[') {
        format!("[{host}]")
    } else {
        host.to_string()
    };
    match port {
        Some(port) if port != DEFAULT_PORT => format!("{host}:{port}"),
        _ => host,
    }
}

/// The activity for the game being played (see [`stats::Tracker::playing`]), or for
/// sitting in the launcher.
pub fn activity(playing: Option<&stats::Session>) -> Activity {
    let Some(session) = playing else {
        return Activity::launcher();
    };
    let place = session.places.last().filter(|p| p.left.is_none());
    Activity {
        status: Status::Ingame,
        place: place.map(|p| p.kind),
        server: place
            .filter(|p| p.kind == PlaceKind::Server)
            .and_then(|p| p.host.as_deref().map(|host| address(host, p.port))),
        mc_version: Some(session.mc_version.clone()),
        account: session.account.clone(),
    }
}

/// Whether `server` is an address the game can be started straight into: something
/// that looks like a host with an optional port, and nothing that could be read as
/// another launch argument.
pub fn valid_server(server: &str) -> bool {
    !server.is_empty()
        && server.len() <= 255
        && !server.starts_with('-')
        && server
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_' | ':' | '[' | ']'))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::stats::Place;

    fn session(places: Vec<Place>) -> stats::Session {
        stats::Session {
            instance_id: "a".into(),
            instance_name: "A".into(),
            mc_version: "26.3".into(),
            account: Some("abc".into()),
            started: 10,
            ended: None,
            last_seen: 10,
            pid: None,
            places,
        }
    }

    fn place(kind: PlaceKind, host: Option<&str>, port: Option<u16>, left: Option<u64>) -> Place {
        Place {
            kind,
            host: host.map(str::to_string),
            port,
            joined: 20,
            left,
        }
    }

    #[test]
    fn nothing_running_is_the_launcher() {
        assert_eq!(activity(None), Activity::launcher());
    }

    #[test]
    fn a_game_in_its_menus_has_no_place() {
        let got = activity(Some(&session(vec![])));
        assert_eq!(got.status, Status::Ingame);
        assert_eq!((got.place, got.server.as_deref()), (None, None));
        assert_eq!(got.mc_version.as_deref(), Some("26.3"));

        // Back at the title screen after leaving a server.
        let left = place(PlaceKind::Server, Some("mc.example.net"), Some(25565), Some(30));
        assert_eq!(activity(Some(&session(vec![left]))).place, None);
    }

    #[test]
    fn a_server_gives_its_address() {
        let on = place(PlaceKind::Server, Some("mc.example.net"), Some(25565), None);
        let got = activity(Some(&session(vec![on])));
        assert_eq!(got.place, Some(PlaceKind::Server));
        assert_eq!(got.server.as_deref(), Some("mc.example.net"));

        let odd = place(PlaceKind::Server, Some("mc.example.net"), Some(25570), None);
        assert_eq!(
            activity(Some(&session(vec![odd]))).server.as_deref(),
            Some("mc.example.net:25570")
        );
    }

    #[test]
    fn singleplayer_has_no_address() {
        let world = place(PlaceKind::Singleplayer, None, None, None);
        let got = activity(Some(&session(vec![world])));
        assert_eq!(got.place, Some(PlaceKind::Singleplayer));
        assert_eq!(got.server, None);
    }

    #[test]
    fn addresses() {
        assert_eq!(address("mc.example.net", None), "mc.example.net");
        assert_eq!(address("::1", Some(25570)), "[::1]:25570");
        assert!(valid_server("play.example.net:25570"));
        assert!(valid_server("[::1]:25565"));
        assert!(!valid_server("--demo"));
        assert!(!valid_server("a b"));
        assert!(!valid_server(""));
    }
}
