//! A player's current skin, looked up by profile UUID.
//!
//! This uses Mojang's public session server, which needs no sign-in token, so the
//! launcher can show an account's skin whichever way it signed in. Results are cached
//! on disk: the endpoint is rate-limited per profile, and the launcher should still
//! show the skin when offline.

use std::time::Duration;

use base64::Engine;
use serde::{Deserialize, Serialize};

use crate::{Error, Result, fs_util, paths::Paths};

const PROFILE_URL: &str = "https://sessionserver.mojang.com/session/minecraft/profile";
/// How long a cached skin is used before checking for a new one.
const FRESH_FOR: Duration = Duration::from_secs(10 * 60);

#[derive(Debug, Clone)]
pub struct Skin {
    pub png: Vec<u8>,
    /// The "slim" (Alex) arm model rather than the classic one.
    pub slim: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
struct Cached {
    url: String,
    slim: bool,
    fetched_at: u64,
}

#[derive(Deserialize)]
struct Profile {
    #[serde(default)]
    properties: Vec<Property>,
}

#[derive(Deserialize)]
struct Property {
    name: String,
    value: String,
}

#[derive(Deserialize)]
struct Textures {
    textures: TextureMap,
}

#[derive(Deserialize)]
struct TextureMap {
    #[serde(rename = "SKIN")]
    skin: Option<SkinTexture>,
}

#[derive(Deserialize)]
struct SkinTexture {
    url: String,
    #[serde(default)]
    metadata: Option<SkinMetadata>,
}

#[derive(Deserialize)]
struct SkinMetadata {
    #[serde(default)]
    model: Option<String>,
}

fn is_uuid(uuid: &str) -> bool {
    uuid.len() == 32 && uuid.chars().all(|c| c.is_ascii_hexdigit())
}

/// Pull the skin's URL and arm model out of a session-server profile. `None` if the
/// profile uses a default skin (it then has no SKIN entry).
fn skin_of(profile: &Profile) -> Option<(String, bool)> {
    let property = profile.properties.iter().find(|p| p.name == "textures")?;
    let decoded = base64::engine::general_purpose::STANDARD
        .decode(&property.value)
        .ok()?;
    let textures: Textures = serde_json::from_slice(&decoded).ok()?;
    let skin = textures.textures.skin?;
    // Only fetch from Mojang's own texture host, whatever the profile claims.
    let host_ok = skin.url.starts_with("http://textures.minecraft.net/")
        || skin.url.starts_with("https://textures.minecraft.net/");
    if !host_ok {
        return None;
    }
    let slim = skin
        .metadata
        .and_then(|m| m.model)
        .is_some_and(|model| model == "slim");
    Some((skin.url.replacen("http://", "https://", 1), slim))
}

async fn read_cached(png_path: &std::path::Path, slim: bool) -> Result<Skin> {
    Ok(Skin {
        png: tokio::fs::read(png_path).await?,
        slim,
    })
}

async fn lookup(client: &reqwest::Client, uuid: &str) -> Result<Option<(String, bool)>> {
    let response = client.get(format!("{PROFILE_URL}/{uuid}")).send().await?;
    // 204/404: no such profile.
    if response.status() == reqwest::StatusCode::NO_CONTENT
        || response.status() == reqwest::StatusCode::NOT_FOUND
    {
        return Ok(None);
    }
    let profile: Profile = response.error_for_status()?.json().await?;
    Ok(skin_of(&profile))
}

/// The account's skin, or `None` if it has no custom skin (or the profile doesn't
/// exist). Served from cache when that is recent, or when Mojang can't be reached.
pub async fn fetch(client: &reqwest::Client, paths: &Paths, uuid: &str) -> Result<Option<Skin>> {
    if !is_uuid(uuid) {
        return Err(Error::NotFound(format!("profile {uuid}")));
    }
    let dir = paths.meta_dir().join("skins");
    let png_path = dir.join(format!("{uuid}.png"));
    let info_path = dir.join(format!("{uuid}.json"));
    let cached: Option<Cached> = fs_util::read_json_opt(&info_path).await.unwrap_or(None);
    if let Some(cached) = &cached
        && fs_util::now_unix().saturating_sub(cached.fetched_at) < FRESH_FOR.as_secs()
        && let Ok(skin) = read_cached(&png_path, cached.slim).await
    {
        return Ok(Some(skin));
    }

    let looked_up = match lookup(client, uuid).await {
        Ok(result) => result,
        // Offline or rate-limited: an older skin beats none.
        Err(error) => {
            return match cached {
                Some(cached) => Ok(read_cached(&png_path, cached.slim).await.ok()),
                None => Err(error),
            };
        }
    };
    let Some((url, slim)) = looked_up else {
        return Ok(None);
    };

    // Same texture as last time: just note that it was checked.
    let unchanged = cached.as_ref().is_some_and(|c| c.url == url);
    let png = match (unchanged, tokio::fs::read(&png_path).await) {
        (true, Ok(png)) => png,
        _ => {
            let bytes = client
                .get(&url)
                .send()
                .await?
                .error_for_status()?
                .bytes()
                .await?;
            fs_util::write_atomic(&png_path, &bytes).await?;
            bytes.to_vec()
        }
    };
    let info = Cached {
        url,
        slim,
        fetched_at: fs_util::now_unix(),
    };
    fs_util::write_json(&info_path, &info).await?;
    Ok(Some(Skin { png, slim }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn profile_with(textures_json: &str) -> Profile {
        let value = base64::engine::general_purpose::STANDARD.encode(textures_json);
        serde_json::from_str(&format!(
            r#"{{"id":"x","name":"n","properties":[{{"name":"textures","value":"{value}"}}]}}"#
        ))
        .unwrap()
    }

    #[test]
    fn reads_url_and_arm_model() {
        let slim = profile_with(
            r#"{"textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/abc","metadata":{"model":"slim"}}}}"#,
        );
        assert_eq!(
            skin_of(&slim),
            Some(("https://textures.minecraft.net/texture/abc".into(), true))
        );

        let classic = profile_with(
            r#"{"textures":{"SKIN":{"url":"https://textures.minecraft.net/texture/def"},"CAPE":{"url":"x"}}}"#,
        );
        assert_eq!(
            skin_of(&classic),
            Some(("https://textures.minecraft.net/texture/def".into(), false))
        );
    }

    #[test]
    fn default_skins_and_bad_data_give_none() {
        assert_eq!(skin_of(&profile_with(r#"{"textures":{}}"#)), None);
        assert_eq!(skin_of(&profile_with("not json")), None);
        // A texture URL on any other host is not fetched.
        let elsewhere =
            profile_with(r#"{"textures":{"SKIN":{"url":"https://evil.example/texture/abc"}}}"#);
        assert_eq!(skin_of(&elsewhere), None);
        let none: Profile = serde_json::from_str(r#"{"id":"x","name":"n"}"#).unwrap();
        assert_eq!(skin_of(&none), None);
    }

    #[test]
    fn uuid_shape() {
        assert!(is_uuid("069a79f444e94726a5befca90e38aaf5"));
        assert!(!is_uuid("069a79f4-44e9-4726-a5be-fca90e38aaf5"));
        assert!(!is_uuid("../../etc"));
    }
}
