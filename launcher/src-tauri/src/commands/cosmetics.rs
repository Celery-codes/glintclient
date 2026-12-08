//! The Cosmetics page: the signed-in account's skin and Mojang capes, changed through
//! Mojang's profile API, plus a local library of saved skins.

use base64::Engine;
use glint_core::{
    Error,
    auth::minecraft::{self, Profile},
    capes::{self, Cape, Equip, LocalSettings, Style},
    cosmetics,
};
use serde::Serialize;
use tauri::State;

use super::{CmdResult, auth::active_session};
use crate::state::AppState;

#[derive(Serialize)]
pub struct SkinInfo {
    url: String,
    data_url: String,
    slim: bool,
}

#[derive(Serialize)]
pub struct CapeInfo {
    id: String,
    /// Mojang's short name for the cape ("Migrator", "Vanilla", ...).
    alias: String,
    data_url: String,
    active: bool,
}

#[derive(Serialize)]
pub struct CosmeticsProfile {
    uuid: String,
    name: String,
    /// `None` when the account uses a default skin.
    skin: Option<SkinInfo>,
    capes: Vec<CapeInfo>,
}

/// Glint capes: what exists, and what the signed-in account wears.
#[derive(Serialize)]
pub struct GlintCapes {
    capes: Vec<Cape>,
    equipped: Equip,
}

#[tauri::command]
pub async fn glint_capes(state: State<'_, AppState>) -> CmdResult<GlintCapes> {
    let session = active_session(&state).await?;
    let (capes, players) = tokio::join!(
        capes::catalog(&state.client),
        capes::players(&state.client, std::slice::from_ref(&session.uuid)),
    );
    let equipped = players?
        .remove(&session.uuid.to_lowercase())
        .unwrap_or_else(Equip::none);
    Ok(GlintCapes {
        capes: capes?,
        equipped,
    })
}

/// Wear a Glint cape, or none, with the given style. For one of the account's own
/// uploads `cape_id` is `"custom"` and `custom_id` says which.
#[tauri::command]
pub async fn equip_glint_cape(
    state: State<'_, AppState>,
    cape_id: Option<String>,
    custom_id: Option<String>,
    style: Style,
) -> CmdResult<Equip> {
    let session = active_session(&state).await?;
    capes::equip(
        &state.client,
        &state.capes_tokens,
        &session,
        cape_id.as_deref(),
        custom_id.as_deref(),
        style,
    )
    .await
}

/// Upload a cape texture from disk: a new cape, worn straight away, or with `replace` a
/// new image for the cape with that id. Animated capes stack their frames vertically;
/// `frame_ms` is the time per frame. A new cape is named after the file unless `name`
/// is given.
#[tauri::command]
pub async fn upload_custom_cape(
    state: State<'_, AppState>,
    path: String,
    name: Option<String>,
    replace: Option<String>,
    style: Style,
    frame_ms: Option<u32>,
) -> CmdResult<Equip> {
    let png = tokio::fs::read(&path).await?;
    capes::check_texture(&png)?;
    // A new image for an existing cape keeps the name the player gave it.
    let name = match (name, &replace) {
        (Some(name), _) => name,
        (None, Some(_)) => String::new(),
        (None, None) => std::path::Path::new(&path)
            .file_stem()
            .map(|stem| stem.to_string_lossy().into_owned())
            .unwrap_or_default(),
    };
    let session = active_session(&state).await?;
    capes::upload_custom(
        &state.client,
        &state.capes_tokens,
        &session,
        capes::Upload {
            png: &png,
            name: &name,
            replace: replace.as_deref(),
            style,
            frame_ms: frame_ms.unwrap_or(100),
            wear: true,
        },
    )
    .await
}

/// How Glint capes are drawn on this computer; shared with the game, which may have
/// changed it since the page last looked.
#[tauri::command]
pub async fn cape_settings(state: State<'_, AppState>) -> CmdResult<LocalSettings> {
    Ok(capes::local_settings(&state.paths).await)
}

#[tauri::command]
pub async fn save_cape_settings(
    state: State<'_, AppState>,
    settings: LocalSettings,
) -> CmdResult<LocalSettings> {
    capes::save_local_settings(&state.paths, settings).await
}

#[tauri::command]
pub async fn rename_custom_cape(
    state: State<'_, AppState>,
    id: String,
    name: String,
) -> CmdResult<Equip> {
    let session = active_session(&state).await?;
    capes::rename_custom(&state.client, &state.capes_tokens, &session, &id, &name).await
}

/// Delete one of the account's uploaded capes. A worn one is taken off.
#[tauri::command]
pub async fn delete_custom_cape(state: State<'_, AppState>, id: String) -> CmdResult<Equip> {
    let session = active_session(&state).await?;
    capes::delete_custom(&state.client, &state.capes_tokens, &session, &id).await
}

#[derive(Serialize)]
pub struct SavedSkinView {
    id: String,
    name: String,
    slim: bool,
    added_at: u64,
    data_url: String,
}

fn data_url(png: &[u8]) -> String {
    format!(
        "data:image/png;base64,{}",
        base64::engine::general_purpose::STANDARD.encode(png)
    )
}

fn variant(slim: bool) -> &'static str {
    if slim { "slim" } else { "classic" }
}

async fn view(state: &AppState, profile: Profile) -> CmdResult<CosmeticsProfile> {
    let active_skin = profile.skins.iter().find(|s| s.state == "ACTIVE");
    let skin = match active_skin {
        Some(skin) => Some(SkinInfo {
            data_url: data_url(&cosmetics::texture(&state.client, &state.paths, &skin.url).await?),
            url: skin.url.clone(),
            slim: skin
                .variant
                .as_deref()
                .is_some_and(|v| v.eq_ignore_ascii_case("slim")),
        }),
        None => None,
    };
    let mut capes = Vec::with_capacity(profile.capes.len());
    for cape in &profile.capes {
        capes.push(CapeInfo {
            id: cape.id.clone(),
            alias: cape.alias.clone().unwrap_or_else(|| "Cape".into()),
            data_url: data_url(&cosmetics::texture(&state.client, &state.paths, &cape.url).await?),
            active: cape.state == "ACTIVE",
        });
    }
    Ok(CosmeticsProfile {
        uuid: profile.id,
        name: profile.name,
        skin,
        capes,
    })
}

/// Reload the profile after a change, and let the rest of the launcher see it.
async fn refreshed(state: &AppState, token: &str, uuid: &str) -> CmdResult<CosmeticsProfile> {
    cosmetics::forget_cached_skin(&state.paths, uuid).await?;
    let profile = minecraft::profile(&state.client, token).await?;
    view(state, profile).await
}

#[tauri::command]
pub async fn cosmetics_profile(state: State<'_, AppState>) -> CmdResult<CosmeticsProfile> {
    let session = active_session(&state).await?;
    let profile = minecraft::profile(&state.client, &session.access_token).await?;
    view(&state, profile).await
}

/// Upload a skin file from disk.
#[tauri::command]
pub async fn upload_skin(
    state: State<'_, AppState>,
    path: String,
    slim: bool,
) -> CmdResult<CosmeticsProfile> {
    let png = tokio::fs::read(&path).await?;
    cosmetics::validate_skin(&png)?;
    let session = active_session(&state).await?;
    minecraft::upload_skin(&state.client, &session.access_token, png, variant(slim)).await?;
    refreshed(&state, &session.access_token, &session.uuid).await
}

/// Keep the current skin but switch between the classic and slim arm models.
#[tauri::command]
pub async fn set_skin_model(state: State<'_, AppState>, slim: bool) -> CmdResult<CosmeticsProfile> {
    let session = active_session(&state).await?;
    let profile = minecraft::profile(&state.client, &session.access_token).await?;
    let current = profile
        .skins
        .iter()
        .find(|s| s.state == "ACTIVE")
        .ok_or_else(|| {
            Error::Other("Upload a skin first; the default skin's model can't be changed.".into())
        })?;
    // Mojang won't take its own texture URL back (403), so the texture goes up as a
    // file, exactly as a new upload would.
    let png = cosmetics::texture(&state.client, &state.paths, &current.url).await?;
    minecraft::upload_skin(&state.client, &session.access_token, png, variant(slim)).await?;
    refreshed(&state, &session.access_token, &session.uuid).await
}

/// Back to the default skin.
#[tauri::command]
pub async fn reset_skin(state: State<'_, AppState>) -> CmdResult<CosmeticsProfile> {
    let session = active_session(&state).await?;
    minecraft::reset_skin(&state.client, &session.access_token).await?;
    refreshed(&state, &session.access_token, &session.uuid).await
}

/// Wear one of the account's Mojang capes, or none.
#[tauri::command]
pub async fn set_cape(
    state: State<'_, AppState>,
    cape_id: Option<String>,
) -> CmdResult<CosmeticsProfile> {
    let session = active_session(&state).await?;
    match cape_id {
        Some(id) => minecraft::set_cape(&state.client, &session.access_token, &id).await?,
        None => minecraft::clear_cape(&state.client, &session.access_token).await?,
    }
    refreshed(&state, &session.access_token, &session.uuid).await
}

async fn library_views(state: &AppState) -> CmdResult<Vec<SavedSkinView>> {
    let mut views = Vec::new();
    for saved in cosmetics::library_list(&state.paths).await? {
        // A missing file (deleted by hand) just drops that entry from the list.
        let Ok(png) = cosmetics::library_png(&state.paths, &saved.id).await else {
            continue;
        };
        views.push(SavedSkinView {
            data_url: data_url(&png),
            id: saved.id,
            name: saved.name,
            slim: saved.slim,
            added_at: saved.added_at,
        });
    }
    Ok(views)
}

#[tauri::command]
pub async fn skin_library(state: State<'_, AppState>) -> CmdResult<Vec<SavedSkinView>> {
    library_views(&state).await
}

/// Save a skin file, or with no path the skin the account wears now.
#[tauri::command]
pub async fn skin_library_add(
    state: State<'_, AppState>,
    name: String,
    path: Option<String>,
    slim: Option<bool>,
) -> CmdResult<Vec<SavedSkinView>> {
    let (png, slim) = match path {
        Some(path) => (tokio::fs::read(&path).await?, slim.unwrap_or(false)),
        None => {
            let session = active_session(&state).await?;
            let profile = minecraft::profile(&state.client, &session.access_token).await?;
            let current = profile
                .skins
                .iter()
                .find(|s| s.state == "ACTIVE")
                .ok_or_else(|| {
                    Error::Other(
                        "The account is using a default skin, so there is nothing to save.".into(),
                    )
                })?;
            let png = cosmetics::texture(&state.client, &state.paths, &current.url).await?;
            let slim = current
                .variant
                .as_deref()
                .is_some_and(|v| v.eq_ignore_ascii_case("slim"));
            (png, slim)
        }
    };
    cosmetics::library_add(&state.paths, &name, &png, slim).await?;
    library_views(&state).await
}

#[tauri::command]
pub async fn skin_library_remove(
    state: State<'_, AppState>,
    id: String,
) -> CmdResult<Vec<SavedSkinView>> {
    cosmetics::library_remove(&state.paths, &id).await?;
    library_views(&state).await
}

/// Wear a saved skin.
#[tauri::command]
pub async fn skin_library_apply(
    state: State<'_, AppState>,
    id: String,
) -> CmdResult<CosmeticsProfile> {
    let saved = cosmetics::library_list(&state.paths)
        .await?
        .into_iter()
        .find(|s| s.id == id)
        .ok_or_else(|| Error::NotFound("saved skin".into()))?;
    let png = cosmetics::library_png(&state.paths, &id).await?;
    let session = active_session(&state).await?;
    minecraft::upload_skin(
        &state.client,
        &session.access_token,
        png,
        variant(saved.slim),
    )
    .await?;
    refreshed(&state, &session.access_token, &session.uuid).await
}
