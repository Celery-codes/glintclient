use std::path::PathBuf;

use glint_core::{
    profiles::{self, Summary},
    settings_copy::Parts,
};
use tauri::State;

use super::{CmdResult, ensure_idle};
use crate::state::AppState;

#[tauri::command]
pub async fn list_profiles(state: State<'_, AppState>) -> CmdResult<Vec<Summary>> {
    profiles::list(&state.paths).await
}

/// Save the chosen parts of an instance's settings as a new profile.
#[tauri::command]
pub async fn create_profile(
    state: State<'_, AppState>,
    name: String,
    instance: String,
    parts: Parts,
) -> CmdResult<Summary> {
    // A running game rewrites its settings when it exits; what is on disk is stale.
    ensure_idle(&state, &instance, "save a profile from")?;
    profiles::create(&state.paths, &name, &instance, parts).await
}

/// Replace what a profile holds with the chosen parts of an instance's settings.
#[tauri::command]
pub async fn update_profile(
    state: State<'_, AppState>,
    id: String,
    instance: String,
    parts: Parts,
) -> CmdResult<Summary> {
    ensure_idle(&state, &instance, "save a profile from")?;
    profiles::update(&state.paths, &id, &instance, parts).await
}

#[tauri::command]
pub async fn rename_profile(
    state: State<'_, AppState>,
    id: String,
    name: String,
) -> CmdResult<Summary> {
    profiles::rename(&state.paths, &id, &name).await
}

#[tauri::command]
pub async fn duplicate_profile(state: State<'_, AppState>, id: String) -> CmdResult<Summary> {
    profiles::duplicate(&state.paths, &id).await
}

#[tauri::command]
pub async fn delete_profile(state: State<'_, AppState>, id: String) -> CmdResult<()> {
    profiles::delete(&state.paths, &id).await
}

/// Write a profile to the file the user picked in the save dialog.
#[tauri::command]
pub async fn export_profile(state: State<'_, AppState>, id: String, path: String) -> CmdResult<()> {
    profiles::export(&state.paths, &id, &PathBuf::from(path)).await
}

/// Add a profile from a file the user picked.
#[tauri::command]
pub async fn import_profile(state: State<'_, AppState>, path: String) -> CmdResult<Summary> {
    profiles::import(&state.paths, &PathBuf::from(path)).await
}
