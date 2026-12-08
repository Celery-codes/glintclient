use glint_core::{
    Error,
    instance::{self, Instance, NewInstance, Preset},
    mods::Kind,
    screenshots, worlds,
};
use serde::Deserialize;
use tauri::{AppHandle, State};
use tauri_plugin_opener::OpenerExt;

use super::{CmdResult, ensure_idle};
use crate::state::AppState;

#[tauri::command]
pub fn list_presets() -> Vec<Preset> {
    instance::presets()
}

#[tauri::command]
pub async fn list_instances(state: State<'_, AppState>) -> CmdResult<Vec<Instance>> {
    instance::list(&state.paths).await
}

#[tauri::command]
pub async fn create_instance(state: State<'_, AppState>, new: NewInstance) -> CmdResult<Instance> {
    instance::create(&state.paths, new, state.total_memory_mb).await
}

#[tauri::command]
pub async fn update_instance(
    state: State<'_, AppState>,
    instance: Instance,
) -> CmdResult<Instance> {
    // Only settings are editable; identity and history come from what's on disk.
    let existing = instance::get(&state.paths, &instance.id).await?;
    let updated = Instance {
        id: existing.id,
        created_at: existing.created_at,
        last_played: existing.last_played,
        ..instance
    };
    instance::save(&state.paths, &updated).await?;
    // The folder is named after the instance. It can't be moved while the game is
    // using it; it follows the next time the instance is saved.
    if state.activity.lock().unwrap().contains_key(&updated.id) {
        return Ok(updated);
    }
    let synced = instance::sync_folder(&state.paths, &updated.id).await?;
    if synced.id != updated.id {
        let mut logs = state.logs.lock().unwrap();
        if let Some(lines) = logs.remove(&updated.id) {
            logs.insert(synced.id.clone(), lines);
        }
    }
    Ok(synced)
}

#[tauri::command]
pub async fn delete_instance(state: State<'_, AppState>, id: String) -> CmdResult<()> {
    ensure_idle(&state, &id, "delete")?;
    instance::delete(&state.paths, &id).await?;
    state.logs.lock().unwrap().remove(&id);
    Ok(())
}

#[tauri::command]
pub async fn duplicate_instance(state: State<'_, AppState>, id: String) -> CmdResult<Instance> {
    // Copying a world while the game is writing to it can produce a corrupt copy.
    ensure_idle(&state, &id, "duplicate")?;
    instance::duplicate(&state.paths, &id).await
}

/// The folders of an instance the UI can open. A fixed list, so the UI never hands
/// over a path.
#[derive(Debug, Clone, Copy, Default, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum InstanceFolder {
    /// The game directory itself: what Minecraft calls `.minecraft`.
    #[default]
    Root,
    Mods,
    ResourcePacks,
    ShaderPacks,
    Saves,
    Screenshots,
}

/// Open one of the instance's folders in the file manager, creating it first if the
/// game hasn't yet.
#[tauri::command]
pub async fn open_instance_folder(
    app: AppHandle,
    state: State<'_, AppState>,
    id: String,
    folder: Option<InstanceFolder>,
) -> CmdResult<()> {
    let instance = instance::get(&state.paths, &id).await?;
    let game_dir = state.paths.instance_game_dir(&instance.id);
    let dir = match folder.unwrap_or_default() {
        InstanceFolder::Root => game_dir,
        InstanceFolder::Mods => game_dir.join(Kind::Mods.dir_name()),
        InstanceFolder::ResourcePacks => game_dir.join(Kind::ResourcePacks.dir_name()),
        InstanceFolder::ShaderPacks => game_dir.join(Kind::Shaders.dir_name()),
        InstanceFolder::Saves => worlds::saves_dir(&game_dir),
        InstanceFolder::Screenshots => screenshots::dir(&game_dir),
    };
    tokio::fs::create_dir_all(&dir).await?;
    app.opener()
        .open_path(dir.to_string_lossy(), None::<&str>)
        .map_err(|e| Error::Other(format!("couldn't open the folder: {e}")))
}
