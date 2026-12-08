//! Sharing in chat: what the window can't do itself. It talks to the friends service;
//! these commands read and write this machine's instances, capes and settings, and
//! check everything that arrives before it is used.
//!
//! Files in transit sit in a scratch folder and are named to the window by a token
//! (the file's name), never by a path, so a command here can only ever touch that
//! folder.

use std::{path::PathBuf, sync::Arc};

use glint_core::{
    Error, capes,
    download::{Progress, ProgressFn},
    friends, fs_util,
    mods::{
        modpack::{self, InstallReport},
        share::{self as packs, Contents, Parts, Summary},
    },
    share::{self, Applied, Preview},
};
use serde::Serialize;
use tauri::{AppHandle, Emitter, State, image::Image, ipc::Response};
use tauri_plugin_clipboard_manager::ClipboardExt;

use super::{
    CmdResult,
    auth::active_session,
    ensure_idle,
    modpacks::{Loaded, MODPACK_PROGRESS},
};
use crate::state::AppState;

/// Scratch files older than this are left over from a share that was never finished.
const STALE_SECS: u64 = 24 * 3600;
const MAX_IMAGE_BYTES: usize = 8 * 1024 * 1024;

fn scratch_dir(state: &AppState) -> PathBuf {
    state.paths.root().join("tmp").join("share")
}

/// A new scratch file's token. Old leftovers are cleared out on the way.
async fn new_token(state: &AppState, extension: &str) -> CmdResult<String> {
    let dir = scratch_dir(state);
    tokio::fs::create_dir_all(&dir).await?;
    let now = fs_util::now_unix();
    if let Ok(mut entries) = tokio::fs::read_dir(&dir).await {
        while let Ok(Some(entry)) = entries.next_entry().await {
            let old = entry
                .metadata()
                .await
                .ok()
                .and_then(|m| m.modified().ok())
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                .is_some_and(|t| now.saturating_sub(t.as_secs()) > STALE_SECS);
            if old {
                let _ = tokio::fs::remove_file(entry.path()).await;
            }
        }
    }
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|t| t.as_nanos())
        .unwrap_or_default();
    let count = state
        .share_counter
        .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    Ok(format!("{nanos:x}{count:04x}.{extension}"))
}

/// The scratch file a token names. Anything that isn't a plain token is refused, so
/// the window can't point these commands at another file.
fn scratch_file(state: &AppState, token: &str) -> CmdResult<PathBuf> {
    let plain = token.len() <= 64
        && token
            .rsplit_once('.')
            .is_some_and(|(stem, extension)| {
                !stem.is_empty()
                    && stem.bytes().all(|b| b.is_ascii_hexdigit())
                    && matches!(extension, "zip" | "json" | "png")
            });
    if !plain {
        return Err(Error::Other("That isn't a file being shared.".into()));
    }
    Ok(scratch_dir(state).join(token))
}

#[derive(Serialize)]
pub struct PackedView {
    token: String,
    size: u64,
    sha256: String,
    summary: Summary,
}

/// Pack an instance to send: its mod list, and the parts the sender chose.
#[tauri::command]
pub async fn share_pack_instance(
    state: State<'_, AppState>,
    id: String,
    parts: Parts,
) -> CmdResult<PackedView> {
    let token = new_token(&state, "zip").await?;
    let dest = scratch_file(&state, &token)?;
    let packed = packs::pack(&state.client, &state.paths, &id, parts, &dest).await?;
    Ok(PackedView {
        token,
        size: packed.size,
        sha256: packed.sha256,
        summary: packed.summary,
    })
}

/// A scratch file's bytes, for the window to upload.
#[tauri::command]
pub async fn share_read(state: State<'_, AppState>, token: String) -> CmdResult<Response> {
    Ok(Response::new(
        tokio::fs::read(scratch_file(&state, &token)?).await?,
    ))
}

/// Forget a scratch file: the share was sent, installed, or given up on.
#[tauri::command]
pub async fn share_discard(state: State<'_, AppState>, token: String) -> CmdResult<()> {
    let _ = tokio::fs::remove_file(scratch_file(&state, &token)?).await;
    Ok(())
}

/// Download from the friends service's storage, and nowhere else. `bucket` is the one
/// the link must be for.
async fn fetch(state: &AppState, url: &str, bucket: &str, max: usize) -> CmdResult<Vec<u8>> {
    let service = friends::service()
        .ok_or_else(|| Error::Other("This build has no friends service.".into()))?;
    let prefix = format!("{}/storage/v1/object/sign/{bucket}/", service.url);
    if !url.starts_with(&prefix) {
        return Err(Error::Other("That link isn't to a shared file.".into()));
    }
    let response = state.client.get(url).send().await?;
    if !response.status().is_success() {
        return Err(Error::Other(
            "That file is gone. Shared files are deleted after 30 days.".into(),
        ));
    }
    if response.content_length().is_some_and(|len| len > max as u64) {
        return Err(Error::Other("That file is larger than Glint accepts.".into()));
    }
    let bytes = response.bytes().await?;
    if bytes.len() > max {
        return Err(Error::Other("That file is larger than Glint accepts.".into()));
    }
    Ok(bytes.to_vec())
}

fn sha256(bytes: &[u8]) -> String {
    packs::sha256_bytes(bytes)
}

/// Fetch a shared file into the scratch folder, refusing it unless it is exactly the
/// file the message says it is (`sha256`). Returns its token.
#[tauri::command]
pub async fn share_fetch(
    state: State<'_, AppState>,
    url: String,
    sha256_hex: String,
    extension: String,
) -> CmdResult<String> {
    if !matches!(extension.as_str(), "zip" | "json" | "png") {
        return Err(Error::Other("That isn't a kind of file Glint shares.".into()));
    }
    let bytes = fetch(&state, &url, "chat-files", packs::MAX_PACK_BYTES as usize).await?;
    if !sha256(&bytes).eq_ignore_ascii_case(sha256_hex.trim()) {
        return Err(Error::Other(
            "The file doesn't match what was sent, so it wasn't used. Ask for it again.".into(),
        ));
    }
    let token = new_token(&state, &extension).await?;
    tokio::fs::write(scratch_file(&state, &token)?, bytes).await?;
    Ok(token)
}

/// Check a shared instance that was fetched, and say exactly what is in it.
#[tauri::command]
pub async fn share_inspect_instance(
    state: State<'_, AppState>,
    token: String,
) -> CmdResult<Contents> {
    packs::inspect(&scratch_file(&state, &token)?).await
}

/// Make a new instance from a shared one. It is checked again first: nothing is
/// installed from a file that hasn't passed.
#[tauri::command]
pub async fn share_install_instance(
    app: AppHandle,
    state: State<'_, AppState>,
    token: String,
    name: Option<String>,
) -> CmdResult<InstallReport> {
    let archive = scratch_file(&state, &token)?;
    packs::inspect(&archive).await?;
    let loaded = Loaded::new(&state).await?;
    let progress: ProgressFn = Arc::new(move |progress: Progress| {
        let _ = app.emit(MODPACK_PROGRESS, progress);
    });
    let report = modpack::install_file(
        &loaded.context(&state),
        &archive,
        None,
        name.as_deref(),
        true,
        &progress,
    )
    .await?;
    let _ = tokio::fs::remove_file(&archive).await;
    Ok(report)
}

/// The Glint features an instance has settings for.
#[tauri::command]
pub async fn share_glint_features(state: State<'_, AppState>, id: String) -> CmdResult<Vec<String>> {
    share::features(&state.paths, &id).await
}

/// Put Glint settings together to send; returns the token of the file to upload, and
/// its hash.
#[tauri::command]
pub async fn share_glint_build(
    state: State<'_, AppState>,
    id: String,
    only: Option<Vec<String>>,
    hud: bool,
    profiles: Vec<String>,
) -> CmdResult<(String, String, u64)> {
    let built = share::build(&state.paths, &id, only.as_deref(), hud, &profiles).await?;
    let bytes = serde_json::to_vec(&built)?;
    let token = new_token(&state, "json").await?;
    tokio::fs::write(scratch_file(&state, &token)?, &bytes).await?;
    Ok((token, sha256(&bytes), bytes.len() as u64))
}

async fn settings_from(state: &AppState, token: &str) -> CmdResult<share::SettingsShare> {
    share::parse(&tokio::fs::read(scratch_file(state, token)?).await?)
}

/// What applying fetched settings to an instance would change.
#[tauri::command]
pub async fn share_glint_preview(
    state: State<'_, AppState>,
    id: String,
    token: String,
) -> CmdResult<Preview> {
    share::preview(&state.paths, &id, &settings_from(&state, &token).await?).await
}

/// Apply fetched settings to an instance, keeping a copy of what was there.
#[tauri::command]
pub async fn share_glint_apply(
    state: State<'_, AppState>,
    id: String,
    token: String,
) -> CmdResult<Applied> {
    // The game writes its settings back when it closes, over whatever is put here.
    ensure_idle(&state, &id, "change the Glint settings of")?;
    let settings = settings_from(&state, &token).await?;
    let applied = share::apply(&state.paths, &id, &settings).await?;
    let _ = tokio::fs::remove_file(scratch_file(&state, &token)?).await;
    Ok(applied)
}

#[tauri::command]
pub async fn share_glint_undo(
    state: State<'_, AppState>,
    id: String,
    backup: String,
) -> CmdResult<()> {
    ensure_idle(&state, &id, "change the Glint settings of")?;
    share::undo(&state.paths, &id, &backup).await
}

/// One of the player's own capes as a file to upload. `url` is where the cape service
/// keeps it.
#[tauri::command]
pub async fn share_cape_file(
    state: State<'_, AppState>,
    url: String,
) -> CmdResult<(String, String, u64)> {
    if !url.starts_with(&format!("{}/", capes::service_url())) {
        return Err(Error::Other("That isn't one of your capes.".into()));
    }
    let response = state.client.get(&url).send().await?;
    if !response.status().is_success() {
        return Err(Error::Other("Couldn't fetch that cape.".into()));
    }
    let bytes = response.bytes().await?;
    if bytes.len() > capes::MAX_TEXTURE_BYTES {
        return Err(Error::Other("That cape is too large to share.".into()));
    }
    capes::check_texture(&bytes)?;
    let token = new_token(&state, "png").await?;
    tokio::fs::write(scratch_file(&state, &token)?, &bytes).await?;
    Ok((token, sha256(&bytes), bytes.len() as u64))
}

/// Add a cape a friend sent to the player's own capes. It is not put on.
#[tauri::command]
pub async fn share_add_cape(
    state: State<'_, AppState>,
    token: String,
    name: String,
    frame_ms: Option<u32>,
) -> CmdResult<capes::Equip> {
    let file = scratch_file(&state, &token)?;
    let png = tokio::fs::read(&file).await?;
    if png.len() > capes::MAX_TEXTURE_BYTES {
        return Err(Error::Other("That cape is too large.".into()));
    }
    capes::check_texture(&png)?;
    let session = active_session(&state).await?;
    let name: String = name.trim().chars().take(40).collect();
    let equip = capes::upload_custom(
        &state.client,
        &state.capes_tokens,
        &session,
        capes::Upload {
            png: &png,
            name: &name,
            replace: None,
            style: capes::Style::Rigid,
            frame_ms: frame_ms.unwrap_or(100).clamp(20, 2000),
            wear: false,
        },
    )
    .await?;
    let _ = tokio::fs::remove_file(&file).await;
    Ok(equip)
}

/// What kind of picture these bytes are, by how they begin: the file extension, or
/// None for anything that isn't one of the four kinds chat carries.
fn image_kind(bytes: &[u8]) -> Option<&'static str> {
    if bytes.starts_with(&[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]) {
        Some("png")
    } else if bytes.starts_with(&[0xFF, 0xD8, 0xFF]) {
        Some("jpg")
    } else if bytes.starts_with(b"GIF87a") || bytes.starts_with(b"GIF89a") {
        Some("gif")
    } else if bytes.len() > 12 && &bytes[..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        Some("webp")
    } else {
        None
    }
}

/// Save a picture from chat to a place the player chose. Returns where it went: the
/// extension is made to match what the file really is.
#[tauri::command]
pub async fn share_save_image(
    state: State<'_, AppState>,
    url: String,
    dest: String,
) -> CmdResult<String> {
    let bytes = fetch(&state, &url, "chat-images", MAX_IMAGE_BYTES).await?;
    let kind = image_kind(&bytes)
        .ok_or_else(|| Error::Other("That file isn't a picture, so it wasn't saved.".into()))?;
    let dest = PathBuf::from(dest).with_extension(kind);
    tokio::fs::write(&dest, bytes).await?;
    Ok(dest.to_string_lossy().into_owned())
}

/// Put a picture from chat on the clipboard.
#[tauri::command]
pub async fn share_copy_image(
    app: AppHandle,
    state: State<'_, AppState>,
    url: String,
) -> CmdResult<()> {
    let bytes = fetch(&state, &url, "chat-images", MAX_IMAGE_BYTES).await?;
    let (rgba, width, height) = tokio::task::spawn_blocking(move || {
        glint_core::screenshots::decode(&bytes)
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))??;
    app.clipboard()
        .write_image(&Image::new_owned(rgba, width, height))
        .map_err(|e| Error::Other(format!("Couldn't copy the picture: {e}")))
}

#[cfg(test)]
mod tests {
    use super::image_kind;

    #[test]
    fn pictures_are_known_by_how_they_begin() {
        assert_eq!(image_kind(b"\x89PNG\r\n\x1a\nrest"), Some("png"));
        assert_eq!(image_kind(b"\xff\xd8\xff\xe0rest"), Some("jpg"));
        assert_eq!(image_kind(b"GIF89a..."), Some("gif"));
        assert_eq!(image_kind(b"RIFF\0\0\0\0WEBPVP8 "), Some("webp"));
        assert_eq!(image_kind(b"MZ\x90\0"), None);
        assert_eq!(image_kind(b""), None);
    }
}
