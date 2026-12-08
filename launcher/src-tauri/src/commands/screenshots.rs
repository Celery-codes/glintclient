use glint_core::{
    Error, instance,
    screenshots::{self, Screenshot},
};
use tauri::{AppHandle, State, image::Image, ipc::Response};
use tauri_plugin_clipboard_manager::ClipboardExt;

use super::CmdResult;
use crate::state::AppState;

#[tauri::command]
pub async fn list_screenshots(
    state: State<'_, AppState>,
    id: String,
) -> CmdResult<Vec<Screenshot>> {
    let instance = instance::get(&state.paths, &id).await?;
    screenshots::list(&state.paths.instance_game_dir(&instance.id)).await
}

/// A small JPEG for the grid. Sent as raw bytes rather than JSON, which would have to
/// spell every byte out as text.
#[tauri::command]
pub async fn screenshot_thumbnail(
    state: State<'_, AppState>,
    id: String,
    name: String,
) -> CmdResult<Response> {
    let instance = instance::get(&state.paths, &id).await?;
    let bytes = screenshots::thumbnail(&state.paths, &instance.id, &name).await?;
    Ok(Response::new(bytes))
}

/// The original file, for the large preview.
#[tauri::command]
pub async fn screenshot_image(
    state: State<'_, AppState>,
    id: String,
    name: String,
) -> CmdResult<Response> {
    let instance = instance::get(&state.paths, &id).await?;
    let bytes = screenshots::read(&state.paths.instance_game_dir(&instance.id), &name).await?;
    Ok(Response::new(bytes))
}

#[tauri::command]
pub async fn copy_screenshot(
    app: AppHandle,
    state: State<'_, AppState>,
    id: String,
    name: String,
) -> CmdResult<()> {
    let instance = instance::get(&state.paths, &id).await?;
    let (rgba, width, height) =
        screenshots::pixels(&state.paths.instance_game_dir(&instance.id), &name).await?;
    app.clipboard()
        .write_image(&Image::new_owned(rgba, width, height))
        .map_err(|e| Error::Other(format!("couldn't copy the screenshot: {e}")))
}

#[tauri::command]
pub async fn delete_screenshot(
    state: State<'_, AppState>,
    id: String,
    name: String,
) -> CmdResult<()> {
    let instance = instance::get(&state.paths, &id).await?;
    screenshots::delete(&state.paths, &instance.id, &name).await
}
