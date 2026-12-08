use serde::{Deserialize, Serialize};
use serde_json::json;

use super::AuthError;
use crate::{Error, Result};

const API: &str = "https://api.minecraftservices.com";

#[derive(Clone, Deserialize)]
pub struct MinecraftToken {
    pub access_token: String,
    /// Seconds; 24 hours in practice.
    pub expires_in: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Profile {
    /// UUID without dashes.
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub skins: Vec<Skin>,
    #[serde(default)]
    pub capes: Vec<Cape>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Skin {
    pub id: String,
    pub state: String,
    pub url: String,
    #[serde(default)]
    pub variant: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Cape {
    pub id: String,
    pub state: String,
    pub url: String,
    #[serde(default)]
    pub alias: Option<String>,
}

#[derive(Deserialize)]
struct Entitlements {
    #[serde(default)]
    items: Vec<serde_json::Value>,
}

/// Exchange the XSTS token for a Minecraft access token.
pub async fn login_with_xbox(
    client: &reqwest::Client,
    user_hash: &str,
    xsts_token: &str,
) -> Result<MinecraftToken> {
    let response = client
        .post(format!("{API}/authentication/login_with_xbox"))
        .header("Accept", "application/json")
        .json(&json!({ "identityToken": format!("XBL3.0 x={user_hash};{xsts_token}") }))
        .send()
        .await?;
    // 403 here means the Azure app itself isn't on Mojang's allow-list; the account is
    // fine. New app registrations stay in this state until Mojang reviews them.
    if response.status() == reqwest::StatusCode::FORBIDDEN {
        return Err(AuthError::AppNotApproved.into());
    }
    Ok(response.error_for_status()?.json().await?)
}

/// Whether the account has any Java Edition entitlement (purchase or Game Pass).
pub async fn owns_game(client: &reqwest::Client, access_token: &str) -> Result<bool> {
    let entitlements: Entitlements = client
        .get(format!("{API}/entitlements/mcstore"))
        .bearer_auth(access_token)
        .send()
        .await?
        .error_for_status()?
        .json()
        .await?;
    Ok(!entitlements.items.is_empty())
}

pub async fn profile(client: &reqwest::Client, access_token: &str) -> Result<Profile> {
    let response = client
        .get(format!("{API}/minecraft/profile"))
        .bearer_auth(access_token)
        .send()
        .await?;
    // Owns the game but never picked a username (typical for new Game Pass accounts).
    if response.status() == reqwest::StatusCode::NOT_FOUND {
        return Err(AuthError::NoProfile.into());
    }
    Ok(response.error_for_status()?.json().await?)
}

/// Turn the profile API's failures into words. 401 means the session is gone (the
/// caller's token was fresh a moment ago, so this is rare); 400 carries Mojang's reason.
async fn check(response: reqwest::Response) -> Result<reqwest::Response> {
    match response.status().as_u16() {
        401 => Err(AuthError::SessionExpired.into()),
        403 => Err(Error::Other(
            "Mojang refused that change for this account.".into(),
        )),
        429 => Err(Error::Other(
            "Mojang is asking us to slow down. Try again in a minute.".into(),
        )),
        400 => {
            let body = response.text().await.unwrap_or_default();
            let reason = serde_json::from_str::<serde_json::Value>(&body)
                .ok()
                .and_then(|v| {
                    v.get("errorMessage")
                        .or_else(|| v.get("error"))
                        .and_then(|m| m.as_str().map(str::to_string))
                })
                .unwrap_or_else(|| "Mojang rejected the request.".into());
            Err(Error::Other(reason))
        }
        _ => Ok(response.error_for_status()?),
    }
}

/// Upload a skin PNG. `variant` is `classic` or `slim`.
pub async fn upload_skin(
    client: &reqwest::Client,
    access_token: &str,
    png: Vec<u8>,
    variant: &str,
) -> Result<Profile> {
    let file = reqwest::multipart::Part::bytes(png)
        .file_name("skin.png")
        .mime_str("image/png")?;
    let form = reqwest::multipart::Form::new()
        .text("variant", variant.to_string())
        .part("file", file);
    let response = client
        .post(format!("{API}/minecraft/profile/skins"))
        .bearer_auth(access_token)
        .multipart(form)
        .send()
        .await?;
    Ok(check(response).await?.json().await?)
}

/// Set the skin from a texture URL Mojang already hosts. Used to switch the arm model
/// of the current skin without re-uploading the file.
pub async fn set_skin_url(
    client: &reqwest::Client,
    access_token: &str,
    url: &str,
    variant: &str,
) -> Result<Profile> {
    let response = client
        .post(format!("{API}/minecraft/profile/skins"))
        .bearer_auth(access_token)
        .json(&json!({ "variant": variant, "url": url }))
        .send()
        .await?;
    Ok(check(response).await?.json().await?)
}

/// Back to the default skin.
pub async fn reset_skin(client: &reqwest::Client, access_token: &str) -> Result<()> {
    let response = client
        .delete(format!("{API}/minecraft/profile/skins/active"))
        .bearer_auth(access_token)
        .send()
        .await?;
    check(response).await?;
    Ok(())
}

/// Wear one of the account's capes.
pub async fn set_cape(client: &reqwest::Client, access_token: &str, cape_id: &str) -> Result<()> {
    let response = client
        .put(format!("{API}/minecraft/profile/capes/active"))
        .bearer_auth(access_token)
        .json(&json!({ "capeId": cape_id }))
        .send()
        .await?;
    check(response).await?;
    Ok(())
}

/// Wear no cape.
pub async fn clear_cape(client: &reqwest::Client, access_token: &str) -> Result<()> {
    let response = client
        .delete(format!("{API}/minecraft/profile/capes/active"))
        .bearer_auth(access_token)
        .send()
        .await?;
    check(response).await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_profile() {
        let json = r#"{"id":"069a79f444e94726a5befca90e38aaf5","name":"Notch","skins":[{"id":"s","state":"ACTIVE","url":"http://textures.minecraft.net/texture/x","textureKey":"x","variant":"CLASSIC"}],"capes":[],"profileActions":{}}"#;
        let profile: Profile = serde_json::from_str(json).unwrap();
        assert_eq!(profile.name, "Notch");
        assert_eq!(profile.skins[0].variant.as_deref(), Some("CLASSIC"));
    }
}
