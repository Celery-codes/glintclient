use glint_core::{
    config::{Config, Preferences, Source},
    system::{self, MemoryLimits},
};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, State};
use tauri_plugin_opener::OpenerExt;

use super::CmdResult;
use crate::state::AppState;

#[derive(Serialize)]
pub struct SystemInfo {
    launcher_version: &'static str,
    memory: MemoryLimits,
    data_dir: String,
    /// Offline launch exists for testing the launch pipeline and is compiled out of
    /// release builds.
    offline_launch: bool,
    /// Whether this build has a Discord application to show a presence as.
    discord_available: bool,
}

#[tauri::command]
pub fn system_info(state: State<'_, AppState>) -> SystemInfo {
    SystemInfo {
        launcher_version: glint_core::LAUNCHER_VERSION,
        memory: system::memory_limits(state.total_memory_mb),
        data_dir: state.paths.root().to_string_lossy().into_owned(),
        offline_launch: cfg!(debug_assertions),
        discord_available: state.discord.available(),
    }
}

/// The saved values plus where the value actually in effect comes from, so the UI can
/// say "set by environment variable" instead of showing an empty box.
#[derive(Serialize)]
pub struct SettingsView {
    azure_client_id: Option<String>,
    azure_client_id_source: Option<Source>,
    /// True when a value is compiled into this build. Settings then hides the field,
    /// whatever `config.json` says, since users of a release never need it.
    azure_client_id_builtin: bool,
    curseforge_api_key: Option<String>,
    curseforge_api_key_source: Option<Source>,
    curseforge_api_key_builtin: bool,
    max_concurrent_downloads: usize,
}

impl From<Config> for SettingsView {
    fn from(config: Config) -> Self {
        Self {
            azure_client_id_source: config.azure_client_id().map(|r| r.source),
            azure_client_id_builtin: glint_core::config::builtin_azure_client_id().is_some(),
            curseforge_api_key_source: config.curseforge_api_key().map(|r| r.source),
            curseforge_api_key_builtin: glint_core::config::builtin_curseforge_api_key().is_some(),
            azure_client_id: config.azure_client_id,
            curseforge_api_key: config.curseforge_api_key,
            max_concurrent_downloads: config.max_concurrent_downloads,
        }
    }
}

#[derive(Deserialize)]
pub struct SettingsInput {
    azure_client_id: Option<String>,
    curseforge_api_key: Option<String>,
    max_concurrent_downloads: usize,
}

#[tauri::command]
pub async fn get_settings(state: State<'_, AppState>) -> CmdResult<SettingsView> {
    Ok(Config::load(&state.paths).await?.into())
}

#[tauri::command]
pub async fn save_settings(
    state: State<'_, AppState>,
    settings: SettingsInput,
) -> CmdResult<SettingsView> {
    let clean = |value: Option<String>| {
        value
            .map(|v| v.trim().to_string())
            .filter(|v| !v.is_empty())
    };
    let config = Config {
        azure_client_id: clean(settings.azure_client_id),
        curseforge_api_key: clean(settings.curseforge_api_key),
        max_concurrent_downloads: settings.max_concurrent_downloads.clamp(1, 64),
        // Saved on their own, by `save_preferences`.
        ..Config::load(&state.paths).await?
    };
    config.save(&state.paths).await?;
    Ok(config.into())
}

#[tauri::command]
pub fn get_preferences(state: State<'_, AppState>) -> Preferences {
    state.preferences.lock().unwrap().clone()
}

/// Saves and applies the preferences at once; there is no Save button for these.
#[tauri::command]
pub async fn save_preferences(
    app: AppHandle,
    state: State<'_, AppState>,
    preferences: Preferences,
) -> CmdResult<Preferences> {
    let mut config = Config::load(&state.paths).await?;
    config.preferences = preferences.clone();
    config.save(&state.paths).await?;
    // The game's Glint screens follow the launcher's look. Not being able to tell them
    // is no reason to refuse the change here.
    if let Err(error) = preferences.appearance.share(&state.paths).await {
        eprintln!("couldn't share the appearance with the game: {error}");
    }
    *state.preferences.lock().unwrap() = preferences.clone();
    state.discord.set_enabled(preferences.discord_presence);
    if let Err(error) = crate::window::set_tray_visible(&app, preferences.show_tray_icon) {
        eprintln!("couldn't update the tray icon: {error}");
    }
    Ok(preferences)
}

/// Whether new instances start with the Glint mod's in-game setup.
#[tauri::command]
pub async fn setup_new_instances(state: State<'_, AppState>) -> CmdResult<bool> {
    Ok(glint_core::setup::new_instances(&state.paths).await)
}

#[tauri::command]
pub async fn set_setup_new_instances(state: State<'_, AppState>, wanted: bool) -> CmdResult<()> {
    glint_core::setup::set_new_instances(&state.paths, wanted).await
}

#[tauri::command]
pub fn open_data_folder(app: AppHandle, state: State<'_, AppState>) -> CmdResult<()> {
    app.opener()
        .open_path(state.paths.root().to_string_lossy(), None::<&str>)
        .map_err(|e| glint_core::Error::Other(format!("couldn't open the folder: {e}")))
}
