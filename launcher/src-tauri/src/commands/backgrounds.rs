use std::path::PathBuf;

use glint_core::backgrounds::{self, Backgrounds};
use tauri::{State, ipc::Response};

use super::CmdResult;
use crate::state::AppState;

/// The player's title screen pictures and which one the game shows.
#[tauri::command]
pub async fn list_backgrounds(state: State<'_, AppState>) -> CmdResult<Backgrounds> {
    backgrounds::list(&state.paths).await
}

/// Add a picture from a file the player picked, and choose it.
#[tauri::command]
pub async fn add_background(state: State<'_, AppState>, path: PathBuf) -> CmdResult<Backgrounds> {
    backgrounds::add(&state.paths, path).await?;
    backgrounds::list(&state.paths).await
}

#[tauri::command]
pub async fn select_background(
    state: State<'_, AppState>,
    name: String,
) -> CmdResult<Backgrounds> {
    backgrounds::select(&state.paths, &name).await?;
    backgrounds::list(&state.paths).await
}

/// Moves the picture to the Recycle Bin.
#[tauri::command]
pub async fn remove_background(
    state: State<'_, AppState>,
    name: String,
) -> CmdResult<Backgrounds> {
    backgrounds::remove(&state.paths, &name).await?;
    backgrounds::list(&state.paths).await
}

/// A small JPEG for the picker, as raw bytes.
#[tauri::command]
pub async fn background_thumbnail(
    state: State<'_, AppState>,
    name: String,
) -> CmdResult<Response> {
    Ok(Response::new(
        backgrounds::thumbnail(&state.paths, &name).await?,
    ))
}
