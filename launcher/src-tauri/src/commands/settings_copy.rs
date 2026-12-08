use glint_core::settings_copy::{self, CopyPlan, CopySource, Parts};
use tauri::State;

use super::{CmdResult, ensure_idle};
use crate::state::AppState;

/// What copying `from`'s settings (an instance's or a saved profile's) into the
/// instance `to` would do, for the confirmation: all of them, unless `parts` says
/// which. Changes nothing on either side.
#[tauri::command]
pub async fn preview_settings_copy(
    state: State<'_, AppState>,
    from: CopySource,
    to: String,
    parts: Option<Parts>,
) -> CmdResult<CopyPlan> {
    settings_copy::plan(
        &state.client,
        &state.paths,
        &from,
        &to,
        parts.unwrap_or_default(),
    )
    .await
}

/// Copy `from`'s settings into `to`, and report what was done.
#[tauri::command]
pub async fn copy_instance_settings(
    state: State<'_, AppState>,
    from: CopySource,
    to: String,
    parts: Option<Parts>,
) -> CmdResult<CopyPlan> {
    // A running game rewrites its settings when it exits: the source's copy would be
    // stale, and the target's would be overwritten again.
    ensure_idle(&state, &to, "copy settings into")?;
    if let Some(instance) = from.instance() {
        ensure_idle(&state, instance, "copy settings from")?;
    }
    let _guard = state.mods_lock.lock().await;
    settings_copy::apply(
        &state.client,
        &state.paths,
        &from,
        &to,
        parts.unwrap_or_default(),
    )
    .await
}
