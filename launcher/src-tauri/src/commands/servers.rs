use glint_core::{
    instance,
    servers::{self, Server, ServerEntry, ServerStatus},
};
use tauri::State;

use super::{CmdResult, ensure_idle};
use crate::state::AppState;

#[tauri::command]
pub async fn list_servers(state: State<'_, AppState>, id: String) -> CmdResult<Vec<Server>> {
    let instance = instance::get(&state.paths, &id).await?;
    servers::list(&state.paths.instance_game_dir(&instance.id)).await
}

/// Replace the instance's server list: adds, edits, removals and reordering all come
/// through here as the whole new list.
#[tauri::command]
pub async fn save_servers(
    state: State<'_, AppState>,
    id: String,
    entries: Vec<ServerEntry>,
) -> CmdResult<Vec<Server>> {
    // The running game holds its own copy of the list and would write over this one.
    ensure_idle(&state, &id, "change the servers of")?;
    let instance = instance::get(&state.paths, &id).await?;
    servers::save(&state.paths.instance_game_dir(&instance.id), &entries).await
}

/// Ask a server how many players are on and how long it takes to answer.
#[tauri::command]
pub async fn ping_server(address: String) -> CmdResult<ServerStatus> {
    servers::ping(&address).await
}
