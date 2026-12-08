use glint_core::{
    instance,
    worlds::{self, World},
};
use tauri::State;

use super::{CmdResult, ensure_idle};
use crate::state::AppState;

#[tauri::command]
pub async fn list_worlds(state: State<'_, AppState>, id: String) -> CmdResult<Vec<World>> {
    let instance = instance::get(&state.paths, &id).await?;
    worlds::list(&state.paths.instance_game_dir(&instance.id)).await
}

#[tauri::command]
pub async fn delete_world(state: State<'_, AppState>, id: String, folder: String) -> CmdResult<()> {
    // The game keeps the world it has open locked, and writes to it as it goes.
    ensure_idle(&state, &id, "delete a world from")?;
    let instance = instance::get(&state.paths, &id).await?;
    worlds::delete(&state.paths.instance_game_dir(&instance.id), &folder).await
}
