//! Glint capes: the catalog from the cape service, and equipping one.
//!
//! Equipping has to prove the request is from the player, so it does Mojang's
//! server-join handshake with a random server id and hands the id to the service,
//! which asks Mojang who made that join. See `capes/README.md` in the repo.

use std::{collections::HashMap, sync::Mutex};

use serde::{Deserialize, Serialize};
use serde_json::json;

use crate::{Error, Result, fs_util, launch::Session};

/// The deployed service. A build can point elsewhere with `GLINT_CAPES_URL`.
pub const DEFAULT_SERVICE_URL: &str = "https://glintclient-capes.vercel.app";
const JOIN_URL: &str = "https://sessionserver.mojang.com/session/minecraft/join";

pub fn service_url() -> String {
    option_env!("GLINT_CAPES_URL")
        .map(str::trim)
        .filter(|u| !u.is_empty())
        .unwrap_or(DEFAULT_SERVICE_URL)
        .trim_end_matches('/')
        .to_string()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Style {
    /// The game's own cape physics.
    Wavy,
    /// Held flat, like a banner.
    Rigid,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Cape {
    pub id: String,
    pub name: String,
    /// Frames stacked vertically in the texture; 1 for a still cape.
    pub frames: u32,
    /// Time per frame; 0 for a still cape.
    pub frame_ms: u32,
    pub url: String,
}

/// A cape the player uploaded: what they call it, where its texture is and how it plays.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CustomCape {
    pub id: String,
    pub name: String,
    /// Names the image by its content, so a changed image always has a new address.
    pub url: String,
    #[serde(default = "one")]
    pub frames: u32,
    #[serde(default)]
    pub frame_ms: u32,
    /// When the image last changed, unix milliseconds.
    #[serde(default)]
    pub updated: u64,
}

fn one() -> u32 {
    1
}

/// A player's record with the service: what they wear and the capes they uploaded.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Equip {
    /// A catalog cape's id, `"custom"` for an uploaded one (then `id` says which), or none.
    pub cape: Option<String>,
    #[serde(default)]
    pub id: Option<String>,
    pub style: Style,
    /// The player's uploaded capes, worn or not.
    #[serde(default)]
    pub capes: Vec<CustomCape>,
}

impl Equip {
    pub fn none() -> Self {
        Self {
            cape: None,
            id: None,
            style: Style::Wavy,
            capes: Vec::new(),
        }
    }
}

#[derive(Deserialize)]
struct Catalog {
    capes: Vec<Cape>,
}

#[derive(Deserialize)]
struct Players {
    players: std::collections::HashMap<String, Equip>,
}

#[derive(Deserialize)]
struct ServiceError {
    error: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Challenge {
    server_id: String,
    challenge: String,
}

#[derive(Deserialize)]
struct SessionToken {
    token: String,
    /// Unix milliseconds.
    expires: u64,
}

/// Service tokens by account uuid, kept for the launcher's run. One Mojang handshake
/// earns a token good for hours; Mojang rate-limits the handshake, so it is not
/// repeated for every click.
#[derive(Default)]
pub struct TokenCache {
    tokens: Mutex<HashMap<String, SessionToken>>,
}

impl TokenCache {
    fn get(&self, uuid: &str) -> Option<String> {
        let tokens = self.tokens.lock().unwrap();
        tokens
            .get(uuid)
            // A minute's margin, so a token can't lapse mid-request.
            .filter(|t| t.expires > (fs_util::now_unix() + 60) * 1000)
            .map(|t| t.token.clone())
    }

    fn put(&self, uuid: &str, token: SessionToken) {
        self.tokens.lock().unwrap().insert(uuid.to_string(), token);
    }

    fn forget(&self, uuid: &str) {
        self.tokens.lock().unwrap().remove(uuid);
    }
}

async fn check(response: reqwest::Response) -> Result<reqwest::Response> {
    if response.status().is_success() {
        return Ok(response);
    }
    let status = response.status();
    let message = response
        .json::<ServiceError>()
        .await
        .map(|e| e.error)
        .unwrap_or_else(|_| format!("the cape service answered {status}"));
    Err(Error::Other(message))
}

pub async fn catalog(client: &reqwest::Client) -> Result<Vec<Cape>> {
    let response = client
        .get(format!("{}/api/catalog", service_url()))
        .send()
        .await?;
    Ok(check(response).await?.json::<Catalog>().await?.capes)
}

/// These players' records, uploaded capes included. Players with neither a cape nor a
/// library are absent.
pub async fn players(
    client: &reqwest::Client,
    uuids: &[String],
) -> Result<std::collections::HashMap<String, Equip>> {
    if uuids.is_empty() {
        return Ok(Default::default());
    }
    // `full` adds each player's uploaded capes and skips the 30-second cache the game's
    // crowd look-ups get: the launcher asks about one player it may just have changed.
    let response = client
        .get(format!("{}/api/players", service_url()))
        .query(&[
            ("uuids", uuids.join(",")),
            ("full", "1".to_string()),
            ("t", crate::fs_util::now_unix().to_string()),
        ])
        .send()
        .await?;
    Ok(check(response).await?.json::<Players>().await?.players)
}

/// Mojang's server-join handshake: tell Mojang this account is joining `server_id`.
/// Whoever chose the id can then ask Mojang whether it happened, which proves the
/// account without the token ever leaving this machine for anywhere but Mojang.
pub(crate) async fn mojang_join(
    client: &reqwest::Client,
    session: &Session,
    server_id: &str,
) -> Result<()> {
    let join = client
        .post(JOIN_URL)
        .json(&json!({
            "accessToken": session.access_token,
            "selectedProfile": session.uuid,
            "serverId": server_id,
        }))
        .send()
        .await?;
    if join.status().as_u16() == 429 {
        return Err(Error::Other(
            "Mojang is asking us to slow down. Wait a minute and try again.".into(),
        ));
    }
    if !join.status().is_success() {
        return Err(Error::Other(format!(
            "Mojang wouldn't confirm your sign-in ({}). Try signing in again.",
            join.status()
        )));
    }
    Ok(())
}

/// Prove the account to the service once: a handshake nonce from the service, Mojang's
/// join handshake with it, then a token. The service chooses the nonce so that only a
/// handshake it set up counts.
async fn sign_in(client: &reqwest::Client, session: &Session) -> Result<SessionToken> {
    let response = client
        .get(format!("{}/api/challenge", service_url()))
        .send()
        .await?;
    let Challenge {
        server_id,
        challenge,
    } = check(response).await?.json().await?;
    // Mojang remembers this join for a short while; the service checks it next.
    mojang_join(client, session, &server_id).await?;
    let response = client
        .post(format!("{}/api/session", service_url()))
        .json(&json!({
            "uuid": session.uuid,
            "username": session.username,
            "serverId": server_id,
            "challenge": challenge,
        }))
        .send()
        .await?;
    Ok(check(response).await?.json().await?)
}

/// POST to the service as the signed-in account: `body` gains the account's uuid and a
/// service token, and the answer is the account's record.
async fn change(
    client: &reqwest::Client,
    tokens: &TokenCache,
    session: &Session,
    path: &str,
    mut body: serde_json::Value,
) -> Result<Equip> {
    let uuid = session.uuid.to_lowercase();
    body["uuid"] = json!(uuid);
    // A cached token may have been revoked (the service's secret changed, say); if the
    // service turns it down, sign in once more and retry.
    for attempt in 0..2 {
        let token = match tokens.get(&uuid) {
            Some(token) => token,
            None => {
                let fresh = sign_in(client, session).await?;
                let token = fresh.token.clone();
                tokens.put(&uuid, fresh);
                token
            }
        };
        body["token"] = json!(token);
        let response = client
            .post(format!("{}{path}", service_url()))
            .json(&body)
            .send()
            .await?;
        if response.status().as_u16() == 401 && attempt == 0 {
            tokens.forget(&uuid);
            continue;
        }
        return Ok(check(response).await?.json().await?);
    }
    unreachable!("the second attempt always returns")
}

/// Wear `cape` (or none) with `style`, for the signed-in account. For an uploaded cape
/// `cape` is `"custom"` and `custom_id` says which.
pub async fn equip(
    client: &reqwest::Client,
    tokens: &TokenCache,
    session: &Session,
    cape: Option<&str>,
    custom_id: Option<&str>,
    style: Style,
) -> Result<Equip> {
    let body = json!({ "cape": cape, "id": custom_id, "style": style });
    change(client, tokens, session, "/api/equip", body).await
}

/// One cape texture to send. Check it with [`check_texture`] first.
pub struct Upload<'a> {
    pub png: &'a [u8],
    /// What to call a new cape; the service picks a name when empty.
    pub name: &'a str,
    /// The cape whose image this replaces, or none to add a cape.
    pub replace: Option<&'a str>,
    pub style: Style,
    pub frame_ms: u32,
    /// Put a new cape on straight away. A new image for an old cape never changes
    /// what is worn.
    pub wear: bool,
}

/// Add a cape of the player's own and wear it, or give one of theirs a new image.
pub async fn upload_custom(
    client: &reqwest::Client,
    tokens: &TokenCache,
    session: &Session,
    upload: Upload<'_>,
) -> Result<Equip> {
    use base64::Engine;
    let body = json!({
        "action": "upload",
        "png": base64::engine::general_purpose::STANDARD.encode(upload.png),
        "name": upload.name,
        "id": upload.replace,
        "style": upload.style,
        "frameMs": upload.frame_ms,
        // A new cape is put on; a new image for an old one leaves what is worn alone.
        "wear": upload.wear && upload.replace.is_none(),
    });
    change(client, tokens, session, "/api/custom", body).await
}

pub async fn rename_custom(
    client: &reqwest::Client,
    tokens: &TokenCache,
    session: &Session,
    id: &str,
    name: &str,
) -> Result<Equip> {
    let body = json!({ "action": "rename", "id": id, "name": name });
    change(client, tokens, session, "/api/custom", body).await
}

/// Delete an uploaded cape. If it was being worn, the player ends up with no cape.
pub async fn delete_custom(
    client: &reqwest::Client,
    tokens: &TokenCache,
    session: &Session,
    id: &str,
) -> Result<Equip> {
    let body = json!({ "action": "delete", "id": id });
    change(client, tokens, session, "/api/custom", body).await
}

/// How Glint capes are drawn on this computer: the player's own choices, not part of
/// their record with the service. The launcher and the Glint mod share one file, so a
/// change on the Cosmetics page shows in a running game within a second, and a change
/// in the game's menu shows on the page. The mod's side is `CapeSettingsFile.java`.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct LocalSettings {
    /// Glint capes move like cloth instead of the game's stiff cape.
    pub wavy: bool,
    /// 0 to 100: stiff and quick to settle, to loose and trailing.
    pub flow: f32,
    /// 0 to 100: a breeze that stirs the cape when standing still.
    pub wind: f32,
    /// 0 to 100: ripples that run down the cape when moving.
    pub wave: f32,
    /// Show other players' Glint capes, not only your own.
    pub others: bool,
    /// Blocks: players further away keep the game's stiff cape.
    pub wavy_distance: f32,
}

impl Default for LocalSettings {
    fn default() -> Self {
        Self {
            wavy: false,
            flow: 60.0,
            wind: 30.0,
            wave: 40.0,
            others: true,
            wavy_distance: 32.0,
        }
    }
}

impl LocalSettings {
    /// Bring every value into the range and step the game's sliders use.
    pub fn cleaned(self) -> Self {
        let step = |value: f32, default: f32, min: f32, max: f32, step: f32| {
            if value.is_finite() {
                ((value.clamp(min, max) - min) / step).round() * step + min
            } else {
                default
            }
        };
        let defaults = Self::default();
        Self {
            flow: step(self.flow, defaults.flow, 0.0, 100.0, 5.0),
            wind: step(self.wind, defaults.wind, 0.0, 100.0, 5.0),
            wave: step(self.wave, defaults.wave, 0.0, 100.0, 5.0),
            wavy_distance: step(self.wavy_distance, defaults.wavy_distance, 8.0, 96.0, 4.0),
            ..self
        }
    }
}

fn local_settings_file(paths: &crate::paths::Paths) -> std::path::PathBuf {
    paths.shared_dir().join("capes.json")
}

/// The cape settings as last saved by the launcher or the game; the defaults if
/// neither has, or if the file can't be read (the game may be half-way through
/// writing it; the next look will see it whole).
pub async fn local_settings(paths: &crate::paths::Paths) -> LocalSettings {
    fs_util::read_json_opt::<LocalSettings>(&local_settings_file(paths))
        .await
        .ok()
        .flatten()
        .unwrap_or_default()
        .cleaned()
}

pub async fn save_local_settings(
    paths: &crate::paths::Paths,
    settings: LocalSettings,
) -> Result<LocalSettings> {
    let settings = settings.cleaned();
    fs_util::write_json(&local_settings_file(paths), &settings).await?;
    Ok(settings)
}

/// The service takes nothing bigger.
pub const MAX_TEXTURE_BYTES: usize = 512 * 1024;
const MAX_FRAMES: u32 = 64;

/// A rectangle of the 64x32 cape layout: left, top, right, bottom.
type Area = (u32, u32, u32, u32);
/// The cape's outer face, the side everyone sees.
const OUTER_FACE: Area = (1, 1, 11, 17);
/// The block the cape's six faces are drawn in, and the elytra's beside it. Anything
/// else in a frame is never shown by the game.
const CAPE_BLOCK: Area = (0, 0, 22, 17);
const ELYTRA_BLOCK: Area = (22, 0, 46, 22);

fn inside(area: Area, x: u32, y: u32) -> bool {
    x >= area.0 && x < area.2 && y >= area.1 && y < area.3
}

/// Check that a file is a cape texture the game can draw: a PNG of 64x32 pixels (or a
/// whole multiple), animation frames stacked top to bottom, with the cape drawn where
/// the game's cape layout puts it. Returns the number of frames; the error says what is
/// wrong in words a player can act on.
pub fn check_texture(png: &[u8]) -> Result<u32> {
    let wrong = |message: String| Err(Error::Other(message));
    let (width, height) = crate::cosmetics::png_size(png)?;
    if png.len() > MAX_TEXTURE_BYTES {
        return wrong(format!(
            "The image is {} KB; a cape can be at most {} KB.",
            png.len() / 1024,
            MAX_TEXTURE_BYTES / 1024
        ));
    }
    if width == 0 || height == 0 {
        return wrong("The image is empty.".into());
    }
    // OptiFine-style capes are the same drawing on a 46x22 sheet: common, and not this.
    if width * 22 == height * 46 {
        return wrong(format!(
            "This image is {width}x{height}, the 46x22 cape layout some other clients use. \
             Glint uses the game's own layout: 64x32 pixels, with the cape in the top-left corner."
        ));
    }
    if !(64..=2048).contains(&width) || width % 64 != 0 {
        return wrong(format!(
            "A cape texture is 64x32 pixels (or 128x64, 256x128 and so on for more detail). \
             This image is {width}x{height}."
        ));
    }
    let frame_height = width / 2;
    if height % frame_height != 0 {
        return wrong(format!(
            "At {width} pixels wide each frame is {width}x{frame_height}, and an animated cape \
             stacks its frames top to bottom. This image is {height} pixels tall, which isn't \
             a whole number of frames."
        ));
    }
    let frames = height / frame_height;
    if frames > MAX_FRAMES {
        return wrong(format!(
            "An animated cape can have up to {MAX_FRAMES} frames; this image has {frames}."
        ));
    }

    let image = image::load_from_memory_with_format(png, image::ImageFormat::Png)
        .map_err(|_| Error::Other("The image couldn't be read; the PNG file is damaged.".into()))?
        .to_rgba8();
    let scale = width / 64;
    for frame in 0..frames {
        let top = frame * frame_height;
        let (mut face, mut face_filled) = (0u32, 0u32);
        let (mut outside, mut outside_filled) = (0u32, 0u32);
        let mut outside_colors = std::collections::HashSet::new();
        for y in 0..frame_height {
            for x in 0..width {
                let pixel = image.get_pixel(x, top + y).0;
                let filled = pixel[3] >= 128;
                // The layout's own pixel this one belongs to.
                let (lx, ly) = (x / scale, y / scale);
                if inside(OUTER_FACE, lx, ly) {
                    face += 1;
                    face_filled += u32::from(filled);
                } else if !inside(CAPE_BLOCK, lx, ly) && !inside(ELYTRA_BLOCK, lx, ly) {
                    outside += 1;
                    if filled {
                        outside_filled += 1;
                        // Coarse, so a flat background's compression noise is one color.
                        outside_colors.insert([pixel[0] >> 4, pixel[1] >> 4, pixel[2] >> 4]);
                    }
                }
            }
        }
        let which = if frames > 1 {
            format!("Frame {} of {frames}", frame + 1)
        } else {
            "This image".to_string()
        };
        // A picture that fills the sheet isn't laid out as a cape. A flat background
        // color is harmless, so only varied artwork counts.
        let stray = outside_filled * 4 > outside && outside_colors.len() > 2;
        let bare = face_filled * 2 < face;
        // A square sheet that fails either way is almost always a skin (64x64), which
        // would otherwise read as two frames.
        if (stray || bare) && width == height {
            return wrong(format!(
                "This {width}x{height} image looks like a skin, not a cape. A cape texture is \
                 64x32 pixels with the cape drawn in the top-left corner."
            ));
        }
        if stray {
            return wrong(format!(
                "{which} has artwork outside the cape layout, so it isn't a cape texture. \
                 The cape goes in the top-left corner: its outer face is the 10x16 block \
                 starting one pixel in from the left and top (at 64x32)."
            ));
        }
        if bare {
            return wrong(format!(
                "{which} has little or nothing where the cape goes. In the game's layout the \
                 cape's outer face is the 10x16 block starting one pixel in from the left and \
                 top (at 64x32)."
            ));
        }
    }
    Ok(frames)
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{Rgba, RgbaImage};

    #[test]
    fn style_serializes_lowercase() {
        assert_eq!(serde_json::to_string(&Style::Wavy).unwrap(), "\"wavy\"");
        let equip: Equip = serde_json::from_str(r#"{"cape":"glint","style":"rigid"}"#).unwrap();
        assert_eq!(equip.style, Style::Rigid);
        assert_eq!(equip.cape.as_deref(), Some("glint"));
        assert!(equip.capes.is_empty() && equip.id.is_none());
    }

    #[test]
    fn reads_the_service_record() {
        // The answer carries more than the launcher keeps (the worn texture inline, for
        // the game); the library is what matters here.
        let equip: Equip = serde_json::from_str(
            r#"{"uuid":"ab","cape":"custom","id":"0123456789ab","style":"wavy","url":"https://x/c.png",
                "frames":4,"frame_ms":100,"updated":7,"custom":{"url":"https://x/c.png"},
                "capes":[{"id":"0123456789ab","name":"Dragon","url":"https://x/c.png","frames":4,"frame_ms":100,"updated":7},
                         {"id":"0123456789ac","name":"Plain","url":"https://x/d.png"}]}"#,
        )
        .unwrap();
        assert_eq!(equip.id.as_deref(), Some("0123456789ab"));
        assert_eq!(equip.capes.len(), 2);
        assert_eq!((equip.capes[0].frames, equip.capes[0].frame_ms), (4, 100));
        assert_eq!((equip.capes[1].frames, equip.capes[1].updated), (1, 0));
        // A library with nothing worn.
        let equip: Equip =
            serde_json::from_str(r#"{"cape":null,"style":"rigid","capes":[]}"#).unwrap();
        assert_eq!(equip.cape, None);
    }

    #[tokio::test]
    async fn local_settings_default_then_round_trip_cleaned() {
        let dir = tempfile::tempdir().unwrap();
        let paths = crate::paths::Paths::new(dir.path());
        assert_eq!(local_settings(&paths).await, LocalSettings::default());
        assert!(
            !LocalSettings::default().wavy,
            "wavy capes are off by default"
        );

        let saved = save_local_settings(
            &paths,
            LocalSettings {
                wavy: true,
                flow: 83.0,
                wind: -5.0,
                wave: f32::NAN,
                others: false,
                wavy_distance: 500.0,
            },
        )
        .await
        .unwrap();
        assert_eq!(
            (saved.flow, saved.wind, saved.wave, saved.wavy_distance),
            (85.0, 0.0, 40.0, 96.0)
        );
        assert_eq!(local_settings(&paths).await, saved);

        // What the game writes: the same names; anything missing keeps its default.
        std::fs::write(
            paths.shared_dir().join("capes.json"),
            r#"{"wavy":true,"flow":20,"others":false}"#,
        )
        .unwrap();
        let read = local_settings(&paths).await;
        assert!(read.wavy && !read.others);
        assert_eq!((read.flow, read.wind), (20.0, 30.0));
        // Half-written by the game: defaults for now, not an error.
        std::fs::write(paths.shared_dir().join("capes.json"), r#"{"wavy":tr"#).unwrap();
        assert_eq!(local_settings(&paths).await, LocalSettings::default());
    }

    #[test]
    fn service_url_has_no_trailing_slash() {
        assert!(!service_url().ends_with('/'));
        assert!(service_url().starts_with("https://"));
    }

    fn encode(image: &RgbaImage) -> Vec<u8> {
        let mut bytes = std::io::Cursor::new(Vec::new());
        image.write_to(&mut bytes, image::ImageFormat::Png).unwrap();
        bytes.into_inner()
    }

    /// A blank sheet of `frames` frames at `scale`, with the cape block of each painted.
    fn cape(scale: u32, frames: u32) -> RgbaImage {
        let mut image = RgbaImage::new(64 * scale, 32 * scale * frames);
        for frame in 0..frames {
            for y in 0..17 * scale {
                for x in 0..22 * scale {
                    let shade = (x * 7 + y * 3 + frame * 40) as u8;
                    image.put_pixel(x, frame * 32 * scale + y, Rgba([200, shade, 40, 255]));
                }
            }
        }
        image
    }

    fn message(result: Result<u32>) -> String {
        result.unwrap_err().to_string()
    }

    #[test]
    fn accepts_capes_in_the_games_layout() {
        assert_eq!(check_texture(&encode(&cape(1, 1))).unwrap(), 1);
        assert_eq!(check_texture(&encode(&cape(1, 12))).unwrap(), 12);
        assert_eq!(check_texture(&encode(&cape(2, 3))).unwrap(), 3);
        // A flat background behind the cape is harmless.
        let mut backed = cape(1, 1);
        for pixel in backed.pixels_mut().filter(|p| p.0[3] == 0) {
            *pixel = Rgba([255, 255, 255, 255]);
        }
        assert_eq!(check_texture(&encode(&backed)).unwrap(), 1);
    }

    #[test]
    fn the_catalog_capes_pass() {
        let dir =
            std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../capes/public/capes");
        let mut seen = 0;
        for entry in std::fs::read_dir(dir).unwrap() {
            let path = entry.unwrap().path();
            let frames = check_texture(&std::fs::read(&path).unwrap());
            assert!(frames.is_ok(), "{}: {}", path.display(), message(frames));
            seen += 1;
        }
        assert!(seen >= 3);
    }

    #[test]
    fn explains_what_is_wrong_with_an_image() {
        assert!(message(check_texture(b"GIF89a, not a png at all....")).contains("isn't a PNG"));
        assert!(message(check_texture(&encode(&RgbaImage::new(100, 50)))).contains("64x32"));
        assert!(message(check_texture(&encode(&RgbaImage::new(92, 44)))).contains("46x22"));
        assert!(
            message(check_texture(&encode(&RgbaImage::new(64, 40))))
                .contains("whole number of frames")
        );
        assert!(message(check_texture(&encode(&cape(1, 65)))).contains("up to 64 frames"));

        // The right size, but nothing where the cape goes.
        assert!(
            message(check_texture(&encode(&RgbaImage::new(64, 32))))
                .contains("where the cape goes")
        );
        // Only the second frame is empty: the message says which.
        let mut second_blank = cape(1, 3);
        for y in 32..64 {
            for x in 0..64 {
                second_blank.put_pixel(x, y, Rgba([0, 0, 0, 0]));
            }
        }
        assert!(message(check_texture(&encode(&second_blank))).contains("Frame 2 of 3"));

        // A skin: 64x64 and painted all over, which would otherwise pass as two frames.
        let mut skin = RgbaImage::new(64, 64);
        for (x, y, pixel) in skin.enumerate_pixels_mut() {
            *pixel = Rgba([(x * 4) as u8, (y * 4) as u8, 90, 255]);
        }
        assert!(message(check_texture(&encode(&skin))).contains("looks like a skin"));
        // Any other picture squeezed onto a cape-sized sheet.
        let mut picture = RgbaImage::new(64, 32);
        for (x, y, pixel) in picture.enumerate_pixels_mut() {
            *pixel = Rgba([(x * 4) as u8, (y * 8) as u8, 90, 255]);
        }
        assert!(message(check_texture(&encode(&picture))).contains("outside the cape layout"));

        // Too big to send, whatever is in it.
        let mut big = encode(&cape(1, 1));
        big.resize(MAX_TEXTURE_BYTES + 1, 0);
        assert!(message(check_texture(&big)).contains("at most 512 KB"));
    }
}
