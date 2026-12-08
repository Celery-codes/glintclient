//! The multiplayer server list (`servers.dat`) and asking a server for its status.
//!
//! The game reads the list when the multiplayer screen opens and rewrites it whenever
//! the player changes it there, so it must only be edited while the game is stopped.

use std::{
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

use hickory_resolver::TokioResolver;
use serde::{Deserialize, Serialize};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpStream,
};

use crate::{
    Error, Result, fs_util,
    nbt::{self, Value},
};

const DEFAULT_PORT: u16 = 25565;
const TIMEOUT: Duration = Duration::from_secs(6);
/// A status reply carries a 64x64 icon as text; anything far past that is not a reply.
const MAX_STATUS_BYTES: usize = 1024 * 1024;
const MAX_NAME_CHARS: usize = 64;
const MAX_ADDRESS_CHARS: usize = 255;

/// One entry of the list as the UI sees it.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Server {
    /// Position in the file, which is what an edit refers back to.
    pub index: usize,
    pub name: String,
    pub address: String,
    /// The icon the game last saw, as a data URL.
    pub icon: Option<String>,
}

/// An entry of the list the UI wants saved.
#[derive(Debug, Clone, Deserialize)]
pub struct ServerEntry {
    pub name: String,
    pub address: String,
    /// [`Server::index`] of the entry this one is an edit of; `None` for a new server.
    /// Everything else the game stored for it (icon, resource pack choice) is kept.
    #[serde(default)]
    pub from: Option<usize>,
}

pub fn file(game_dir: &Path) -> PathBuf {
    game_dir.join("servers.dat")
}

/// The raw entries of the file. A missing file is an empty list.
async fn read_entries(game_dir: &Path) -> Result<Vec<Value>> {
    let bytes = match tokio::fs::read(file(game_dir)).await {
        Ok(bytes) => bytes,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(e) => return Err(e.into()),
    };
    let root = nbt::read(&bytes)
        .map_err(|_| Error::Other("servers.dat is damaged and couldn't be read.".into()))?;
    Ok(match root.get("servers") {
        Some(Value::List(entries)) => entries
            .iter()
            .filter(|entry| matches!(entry, Value::Compound(_)))
            .cloned()
            .collect(),
        _ => Vec::new(),
    })
}

fn text<'a>(entry: &'a Value, key: &str) -> &'a str {
    entry.get(key).and_then(Value::as_str).unwrap_or_default()
}

/// Servers the game remembers from "Direct Connection" are kept in the same file,
/// marked hidden. They aren't in the game's list, so they aren't in ours.
fn is_hidden(entry: &Value) -> bool {
    entry.get("hidden").and_then(Value::as_i64) == Some(1)
}

fn visible(entries: &[Value]) -> Vec<Server> {
    entries
        .iter()
        .enumerate()
        .filter(|(_, entry)| !is_hidden(entry))
        .map(|(index, entry)| Server {
            index,
            name: text(entry, "name").to_string(),
            address: text(entry, "ip").to_string(),
            icon: Some(text(entry, "icon"))
                .filter(|icon| !icon.is_empty())
                .map(|icon| format!("data:image/png;base64,{icon}")),
        })
        .collect()
}

pub async fn list(game_dir: &Path) -> Result<Vec<Server>> {
    Ok(visible(&read_entries(game_dir).await?))
}

/// `entry` with `key` set to `value`, in place if it is already there.
fn set_text(entry: &mut Value, key: &str, value: &str) {
    let Value::Compound(fields) = entry else {
        return;
    };
    match fields.iter_mut().find(|(name, _)| name == key) {
        Some((_, field)) => *field = Value::String(value.to_string()),
        None => fields.push((key.to_string(), Value::String(value.to_string()))),
    }
}

fn clean(entry: &ServerEntry) -> Result<(String, String)> {
    let address = entry.address.trim();
    if address.is_empty() {
        return Err(Error::Config("Enter the server's address.".into()));
    }
    if address.chars().count() > MAX_ADDRESS_CHARS
        || address.chars().any(|c| c.is_whitespace() || c.is_control())
    {
        return Err(Error::Config(format!(
            "\"{address}\" isn't a server address. It should look like play.example.com or play.example.com:25565."
        )));
    }
    let name: String = entry.name.trim().chars().take(MAX_NAME_CHARS).collect();
    let name = if name.is_empty() {
        "Minecraft Server".to_string()
    } else {
        name
    };
    Ok((name, address.to_string()))
}

/// Replace the list with `entries`, in that order. Entries that came from the file keep
/// what the game stored with them; hidden entries stay, after the visible ones.
pub async fn save(game_dir: &Path, entries: &[ServerEntry]) -> Result<Vec<Server>> {
    let existing = read_entries(game_dir).await?;
    let mut servers = Vec::with_capacity(entries.len());
    for entry in entries {
        let (name, address) = clean(entry)?;
        let mut server = match entry.from {
            Some(index) => existing
                .get(index)
                .filter(|original| !is_hidden(original))
                .cloned()
                .ok_or_else(|| {
                    Error::Other(
                        "The server list changed on disk. Reopen the tab and try again.".into(),
                    )
                })?,
            None => Value::Compound(Vec::new()),
        };
        // The stored icon belongs to the old address.
        if entry.from.is_some()
            && text(&server, "ip") != address
            && let Value::Compound(fields) = &mut server
        {
            fields.retain(|(key, _)| key != "icon");
        }
        set_text(&mut server, "name", &name);
        set_text(&mut server, "ip", &address);
        servers.push(server);
    }
    servers.extend(existing.iter().filter(|entry| is_hidden(entry)).cloned());

    let listed = visible(&servers);
    let root = Value::Compound(vec![("servers".to_string(), Value::List(servers))]);
    tokio::fs::create_dir_all(game_dir).await?;
    fs_util::write_atomic(&file(game_dir), &nbt::write(&root)?).await?;
    Ok(listed)
}

/// What a server said about itself.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ServerStatus {
    pub players_online: u32,
    pub players_max: u32,
    /// The version name the server reports, e.g. `Paper 1.21.8`.
    pub version: String,
    /// The message of the day as plain text.
    pub motd: String,
    /// Round trip in milliseconds.
    pub latency_ms: u32,
    /// The server's icon as a data URL.
    pub icon: Option<String>,
}

/// Split `host`, `host:port` or `[v6]:port`. The port is `None` when not given.
fn split_address(address: &str) -> Result<(String, Option<u16>)> {
    let invalid = || Error::Config(format!("\"{address}\" isn't a valid server address."));
    let address = address.trim();
    let (host, port) = if let Some(rest) = address.strip_prefix('[') {
        let (host, after) = rest.split_once(']').ok_or_else(invalid)?;
        (host, after.strip_prefix(':'))
    } else {
        match address.rsplit_once(':') {
            // More than one colon without brackets is a bare IPv6 address.
            Some((host, _)) if host.contains(':') => (address, None),
            Some((host, port)) => (host, Some(port)),
            None => (address, None),
        }
    };
    let port = match port {
        Some(port) => Some(port.parse::<u16>().map_err(|_| invalid())?),
        None => None,
    };
    if host.is_empty() {
        return Err(invalid());
    }
    Ok((host.to_string(), port))
}

/// Where to connect for `address`, the way the game decides it: an explicit port wins;
/// otherwise a `_minecraft._tcp` SRV record may point somewhere else entirely.
async fn resolve(host: &str, port: Option<u16>) -> (String, u16) {
    if let Some(port) = port {
        return (host.to_string(), port);
    }
    if host.parse::<std::net::IpAddr>().is_err()
        && let Ok(resolver) = TokioResolver::builder_tokio().map(|builder| builder.build())
        && let Ok(Ok(records)) = tokio::time::timeout(
            Duration::from_secs(3),
            resolver.srv_lookup(format!("_minecraft._tcp.{host}")),
        )
        .await
        && let Some(record) = records.iter().next()
    {
        let target = record.target().to_utf8();
        return (target.trim_end_matches('.').to_string(), record.port());
    }
    (host.to_string(), DEFAULT_PORT)
}

fn write_varint(out: &mut Vec<u8>, value: i32) {
    let mut value = value as u32;
    loop {
        let byte = (value & 0x7F) as u8;
        value >>= 7;
        if value == 0 {
            out.push(byte);
            return;
        }
        out.push(byte | 0x80);
    }
}

async fn read_varint(stream: &mut TcpStream) -> Result<i32> {
    let mut value: u32 = 0;
    for shift in (0..35).step_by(7) {
        let byte = stream.read_u8().await?;
        value |= u32::from(byte & 0x7F) << shift;
        if byte & 0x80 == 0 {
            return Ok(value as i32);
        }
    }
    Err(bad_reply())
}

fn bad_reply() -> Error {
    Error::Other("The server sent a reply Glint couldn't understand.".into())
}

/// A packet: its length, its id, then its body.
fn packet(id: i32, body: &[u8]) -> Vec<u8> {
    let mut inner = Vec::new();
    write_varint(&mut inner, id);
    inner.extend(body);
    let mut out = Vec::new();
    write_varint(&mut out, inner.len() as i32);
    out.extend(inner);
    out
}

/// Reads one packet and returns its id and body.
async fn read_packet(stream: &mut TcpStream) -> Result<(i32, Vec<u8>)> {
    let length = usize::try_from(read_varint(stream).await?).map_err(|_| bad_reply())?;
    if length == 0 || length > MAX_STATUS_BYTES {
        return Err(bad_reply());
    }
    let mut body = vec![0; length];
    stream.read_exact(&mut body).await?;
    // The id is a varint at the front; every id used here fits in one byte.
    let id = i32::from(body[0]);
    Ok((id, body.split_off(1)))
}

/// A chat component flattened to its text, without formatting.
fn plain_text(component: &serde_json::Value) -> String {
    let mut out = String::new();
    fn walk(value: &serde_json::Value, out: &mut String) {
        match value {
            serde_json::Value::String(text) => out.push_str(text),
            serde_json::Value::Array(items) => items.iter().for_each(|item| walk(item, out)),
            serde_json::Value::Object(fields) => {
                if let Some(text) = fields.get("text").and_then(|t| t.as_str()) {
                    out.push_str(text);
                }
                if let Some(extra) = fields.get("extra") {
                    walk(extra, out);
                }
            }
            _ => {}
        }
    }
    walk(component, &mut out);
    // Old-style color codes: a section sign and the character after it.
    let mut text = String::with_capacity(out.len());
    let mut chars = out.chars();
    while let Some(c) = chars.next() {
        if c == '\u{a7}' {
            chars.next();
        } else {
            text.push(c);
        }
    }
    text.lines()
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .collect::<Vec<_>>()
        .join("\n")
}

fn parse_status(json: &[u8], latency_ms: u32) -> Result<ServerStatus> {
    let status: serde_json::Value = serde_json::from_slice(json).map_err(|_| bad_reply())?;
    let count = |key: &str| {
        status["players"][key]
            .as_u64()
            .and_then(|n| u32::try_from(n).ok())
            .unwrap_or(0)
    };
    Ok(ServerStatus {
        players_online: count("online"),
        players_max: count("max"),
        version: plain_text(&status["version"]["name"]),
        motd: plain_text(&status["description"]),
        latency_ms,
        icon: status["favicon"]
            .as_str()
            .filter(|icon| icon.starts_with("data:image/png;base64,"))
            .map(|icon| icon.replace('\n', "")),
    })
}

async fn ping_at(host: &str, port: u16, shown_host: &str) -> Result<ServerStatus> {
    let mut stream = TcpStream::connect((host, port)).await?;
    stream.set_nodelay(true)?;

    // Handshake: protocol version (-1: "just asking"), the address as typed, the port,
    // and 1 for "status". Then the status request, which has no body.
    let mut handshake = Vec::new();
    write_varint(&mut handshake, -1);
    write_varint(&mut handshake, shown_host.len() as i32);
    handshake.extend(shown_host.as_bytes());
    handshake.extend(port.to_be_bytes());
    write_varint(&mut handshake, 1);
    let mut request = packet(0, &handshake);
    request.extend(packet(0, &[]));
    let asked = Instant::now();
    stream.write_all(&request).await?;

    let (id, body) = read_packet(&mut stream).await?;
    let status_ms = asked.elapsed().as_millis();
    if id != 0 {
        return Err(bad_reply());
    }
    // The body is one string: a varint length, then JSON.
    let mut start = 0;
    while body.get(start).ok_or_else(bad_reply)? & 0x80 != 0 {
        start += 1;
    }
    let json = &body[start + 1..];

    // A ping packet times the round trip properly. Servers that hang up after the
    // status get the time the status took instead.
    let pinged = Instant::now();
    let pong = async {
        stream.write_all(&packet(1, &0_i64.to_be_bytes())).await?;
        read_packet(&mut stream).await
    };
    let latency = match pong.await {
        Ok((1, _)) => pinged.elapsed().as_millis(),
        _ => status_ms,
    };
    parse_status(json, u32::try_from(latency).unwrap_or(u32::MAX))
}

/// Ask a server for its status, as the game's server list does.
pub async fn ping(address: &str) -> Result<ServerStatus> {
    let (host, port) = split_address(address)?;
    let attempt = async {
        let (target, port) = resolve(&host, port).await;
        ping_at(&target, port, &host).await
    };
    match tokio::time::timeout(TIMEOUT, attempt).await {
        Ok(Ok(status)) => Ok(status),
        Ok(Err(Error::Io(_))) | Err(_) => Err(Error::Other("Can't reach the server.".into())),
        Ok(Err(error)) => Err(error),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(name: &str, address: &str, from: Option<usize>) -> ServerEntry {
        ServerEntry {
            name: name.into(),
            address: address.into(),
            from,
        }
    }

    fn names(servers: &[Server]) -> Vec<(&str, &str)> {
        servers
            .iter()
            .map(|s| (s.name.as_str(), s.address.as_str()))
            .collect()
    }

    #[tokio::test]
    async fn adds_edits_reorders_and_removes() {
        let dir = tempfile::tempdir().unwrap();
        let game = dir.path().join("minecraft");
        assert!(list(&game).await.unwrap().is_empty());

        let saved = save(
            &game,
            &[
                entry(" Hypixel ", " mc.hypixel.net ", None),
                entry("", "localhost:25566", None),
            ],
        )
        .await
        .unwrap();
        assert_eq!(
            names(&saved),
            [
                ("Hypixel", "mc.hypixel.net"),
                ("Minecraft Server", "localhost:25566")
            ]
        );
        assert_eq!(list(&game).await.unwrap(), saved);

        // Swap them, rename one, add a third.
        let saved = save(
            &game,
            &[
                entry("Local", "localhost:25566", Some(1)),
                entry("Hypixel", "mc.hypixel.net", Some(0)),
                entry("New", "example.org", None),
            ],
        )
        .await
        .unwrap();
        assert_eq!(
            names(&saved),
            [
                ("Local", "localhost:25566"),
                ("Hypixel", "mc.hypixel.net"),
                ("New", "example.org")
            ]
        );

        let saved = save(&game, &[entry("Hypixel", "mc.hypixel.net", Some(1))])
            .await
            .unwrap();
        assert_eq!(names(&saved), [("Hypixel", "mc.hypixel.net")]);

        for bad in ["", "  ", "two words", "a\nb"] {
            assert!(
                save(&game, &[entry("x", bad, None)]).await.is_err(),
                "{bad:?}"
            );
        }
        // A stale index is refused rather than guessed at.
        assert!(save(&game, &[entry("x", "y", Some(9))]).await.is_err());
        assert_eq!(list(&game).await.unwrap().len(), 1);
    }

    #[tokio::test]
    async fn keeps_what_the_game_stored() {
        let dir = tempfile::tempdir().unwrap();
        let server = |name: &str, ip: &str, extra: Vec<(String, Value)>| {
            let mut fields = vec![
                ("name".to_string(), Value::String(name.into())),
                ("ip".to_string(), Value::String(ip.into())),
            ];
            fields.extend(extra);
            Value::Compound(fields)
        };
        let root = Value::Compound(vec![(
            "servers".into(),
            Value::List(vec![
                server(
                    "Direct",
                    "direct.example",
                    vec![("hidden".into(), Value::Byte(1))],
                ),
                server(
                    "Main",
                    "main.example",
                    vec![
                        ("icon".into(), Value::String("aWNvbg==".into())),
                        ("acceptTextures".into(), Value::Byte(1)),
                    ],
                ),
            ]),
        )]);
        std::fs::write(file(dir.path()), nbt::write(&root).unwrap()).unwrap();

        let listed = list(dir.path()).await.unwrap();
        assert_eq!(names(&listed), [("Main", "main.example")]);
        assert_eq!(listed[0].index, 1);
        assert_eq!(
            listed[0].icon.as_deref(),
            Some("data:image/png;base64,aWNvbg==")
        );

        // Renamed: everything else stays. A new server goes in front of it.
        save(
            dir.path(),
            &[
                entry("Other", "other.example", None),
                entry("Renamed", "main.example", Some(1)),
            ],
        )
        .await
        .unwrap();
        let entries = read_entries(dir.path()).await.unwrap();
        assert_eq!(entries.len(), 3);
        assert_eq!(text(&entries[1], "name"), "Renamed");
        assert_eq!(text(&entries[1], "icon"), "aWNvbg==");
        assert_eq!(entries[1].get("acceptTextures"), Some(&Value::Byte(1)));
        // The hidden direct-connect entry survives, out of the way at the end.
        assert_eq!(text(&entries[2], "name"), "Direct");
        assert!(is_hidden(&entries[2]));
        // A hidden entry can't be claimed as the source of an edit.
        assert!(save(dir.path(), &[entry("x", "y", Some(2))]).await.is_err());

        // A changed address drops the old server's icon.
        let listed = save(dir.path(), &[entry("Renamed", "moved.example", Some(1))])
            .await
            .unwrap();
        assert!(listed[0].icon.is_none());
    }

    #[test]
    fn addresses_split() {
        let ok = |address: &str| split_address(address).unwrap();
        assert_eq!(ok("mc.example.com"), ("mc.example.com".into(), None));
        assert_eq!(
            ok(" mc.example.com:25570 "),
            ("mc.example.com".into(), Some(25570))
        );
        assert_eq!(ok("[::1]:25570"), ("::1".into(), Some(25570)));
        assert_eq!(ok("[::1]"), ("::1".into(), None));
        assert_eq!(ok("2001:db8::1"), ("2001:db8::1".into(), None));
        for bad in ["", ":25565", "host:port", "host:99999", "[::1"] {
            assert!(split_address(bad).is_err(), "{bad:?}");
        }
    }

    #[test]
    fn status_text_is_flattened() {
        let json = r#"{"version":{"name":"Paper 1.21.8","protocol":772},
            "players":{"max":100,"online":12},
            "description":{"text":"","extra":[{"text":"  §aHello ","color":"green"},{"text":"world\n","bold":true},"§lline two"]},
            "favicon":"data:image/png;base64,AAAA"}"#;
        let status = parse_status(json.as_bytes(), 42).unwrap();
        assert_eq!((status.players_online, status.players_max), (12, 100));
        assert_eq!(status.version, "Paper 1.21.8");
        assert_eq!(status.motd, "Hello world\nline two");
        assert_eq!(status.latency_ms, 42);
        assert_eq!(status.icon.as_deref(), Some("data:image/png;base64,AAAA"));

        let old =
            parse_status(r#"{"description":"A §cserver","players":{}}"#.as_bytes(), 1).unwrap();
        assert_eq!(old.motd, "A server");
        assert_eq!(old.players_max, 0);
        assert!(old.icon.is_none());
        assert!(parse_status(b"nope", 1).is_err());
    }

    /// A stand-in server that speaks just enough of the protocol to answer one ping.
    async fn fake_server(answer_ping: bool) -> u16 {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        tokio::spawn(async move {
            let (mut stream, _) = listener.accept().await.unwrap();
            let (id, handshake) = read_packet(&mut stream).await.unwrap();
            assert_eq!(id, 0);
            // Ends with the port and the "status" intent.
            assert_eq!(handshake.last(), Some(&1));
            let (id, body) = read_packet(&mut stream).await.unwrap();
            assert_eq!((id, body.len()), (0, 0));

            let json = br#"{"version":{"name":"Test 26.3"},"players":{"max":20,"online":3},"description":"Hi"}"#;
            let mut body = Vec::new();
            write_varint(&mut body, json.len() as i32);
            body.extend(json);
            stream.write_all(&packet(0, &body)).await.unwrap();
            if answer_ping {
                let (id, payload) = read_packet(&mut stream).await.unwrap();
                assert_eq!(id, 1);
                stream.write_all(&packet(1, &payload)).await.unwrap();
            }
        });
        port
    }

    #[tokio::test]
    async fn pings_a_server() {
        for answer_ping in [true, false] {
            let port = fake_server(answer_ping).await;
            let status = ping(&format!("127.0.0.1:{port}")).await.unwrap();
            assert_eq!((status.players_online, status.players_max), (3, 20));
            assert_eq!(status.version, "Test 26.3");
            assert_eq!(status.motd, "Hi");
        }
    }

    #[tokio::test]
    async fn unreachable_servers_say_so() {
        // Bound, then dropped: nothing is listening on this port.
        let port = {
            let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
            listener.local_addr().unwrap().port()
        };
        let error = ping(&format!("127.0.0.1:{port}")).await.unwrap_err();
        assert_eq!(error.to_string(), "Can't reach the server.");
        assert!(ping("not an address:x").await.is_err());
    }

    #[test]
    fn varints() {
        for (value, bytes) in [
            (0, vec![0]),
            (127, vec![0x7F]),
            (128, vec![0x80, 0x01]),
            (25565, vec![0xDD, 0xC7, 0x01]),
            (-1, vec![0xFF, 0xFF, 0xFF, 0xFF, 0x0F]),
        ] {
            let mut out = Vec::new();
            write_varint(&mut out, value);
            assert_eq!(out, bytes, "{value}");
        }
    }
}
