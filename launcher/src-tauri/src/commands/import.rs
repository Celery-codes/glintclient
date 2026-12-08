//! Bringing instances in (a pack file, another launcher's instance) and out (a pack
//! file anyone can import).

use std::{path::PathBuf, sync::Arc};

use glint_core::{
    download::{Progress, ProgressFn},
    import::{self, Found, ImportRequest},
    mods::{
        export::{self, ExportOptions, ExportReport},
        modpack::{self, InstallReport, PackFile},
    },
};
use tauri::{AppHandle, Emitter, State};

use super::{
    CmdResult, ensure_idle,
    modpacks::{Loaded, MODPACK_PROGRESS},
};
use crate::state::AppState;

fn progress(app: AppHandle) -> ProgressFn {
    Arc::new(move |progress: Progress| {
        let _ = app.emit(MODPACK_PROGRESS, progress);
    })
}

/// The instances of other launchers installed on this machine.
#[tauri::command]
pub async fn detect_launcher_instances(state: State<'_, AppState>) -> CmdResult<Vec<Found>> {
    import::detect(&state.client, &state.paths).await
}

/// The instances in a folder the user chose.
#[tauri::command]
pub async fn inspect_import_folder(
    state: State<'_, AppState>,
    path: String,
) -> CmdResult<Vec<Found>> {
    import::inspect(&state.client, &state.paths, &PathBuf::from(path)).await
}

/// Copy another launcher's instance into a new Glint instance.
#[tauri::command]
pub async fn import_launcher_instance(
    app: AppHandle,
    state: State<'_, AppState>,
    request: ImportRequest,
) -> CmdResult<InstallReport> {
    let loaded = Loaded::new(&state).await?;
    import::import(&loaded.context(&state), &request, &progress(app)).await
}

/// What a pack file the user chose is, before installing it.
#[tauri::command]
pub async fn inspect_pack_file(path: String) -> CmdResult<PackFile> {
    modpack::inspect_file(&PathBuf::from(path)).await
}

/// Make an instance from a pack file on disk.
#[tauri::command]
pub async fn install_pack_file(
    app: AppHandle,
    state: State<'_, AppState>,
    path: String,
    name: Option<String>,
    glint_mod: bool,
) -> CmdResult<InstallReport> {
    let loaded = Loaded::new(&state).await?;
    modpack::install_file(
        &loaded.context(&state),
        &PathBuf::from(path),
        None,
        name.as_deref(),
        glint_mod,
        &progress(app),
    )
    .await
}

/// Write an instance to `dest` as a `.mrpack`.
#[tauri::command]
pub async fn export_instance(
    state: State<'_, AppState>,
    id: String,
    dest: String,
    options: ExportOptions,
) -> CmdResult<ExportReport> {
    if options.worlds {
        // A world the game is writing to can come out corrupt.
        ensure_idle(&state, &id, "export with its worlds")?;
    }
    export::export(
        &state.client,
        &state.paths,
        &id,
        &PathBuf::from(dest),
        options,
    )
    .await
}
