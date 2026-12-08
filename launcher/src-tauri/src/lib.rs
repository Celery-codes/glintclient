mod commands;
mod discord;
mod state;
mod window;

use tauri::{Manager, WindowEvent};

use glint_core::config::Config;
use state::AppState;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        // Must be the first plugin: a second launch focuses the running window instead
        // of starting another launcher that fights over the same files.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            // Also the way back to a window that is hidden with no tray icon to click.
            window::show_main(app);
        }))
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_dialog::init())
        // In-app updates from GitHub Releases; the UI asks before installing.
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_process::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .plugin(tauri_plugin_notification::init())
        .setup(|app| {
            let data_dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&data_dir)?;
            let state = AppState::new(data_dir)?;
            // A config that can't be read is no reason not to start; Settings reports it.
            let preferences = tauri::async_runtime::block_on(Config::load(&state.paths))
                .map(|config| config.preferences)
                .unwrap_or_default();
            let show_tray = preferences.show_tray_icon;
            // So a game started before anything is changed here still gets the look.
            let _ = tauri::async_runtime::block_on(preferences.appearance.share(&state.paths));
            state.discord.set_enabled(preferences.discord_presence);
            *state.preferences.lock().unwrap() = preferences;
            app.manage(state);
            commands::stats::keep_current(app.handle().clone());
            commands::friends::start_game_link(app.handle().clone());
            if let Err(error) = window::set_tray_visible(app.handle(), show_tray) {
                eprintln!("couldn't create the tray icon: {error}");
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if window.label() != "main" {
                return;
            }
            if let WindowEvent::CloseRequested { api, .. } = event {
                let state = window.state::<AppState>();
                if state.preferences.lock().unwrap().run_in_background {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            commands::system::system_info,
            commands::system::get_settings,
            commands::system::save_settings,
            commands::system::get_preferences,
            commands::system::save_preferences,
            commands::system::setup_new_instances,
            commands::system::set_setup_new_instances,
            commands::system::open_data_folder,
            commands::backgrounds::list_backgrounds,
            commands::backgrounds::add_background,
            commands::backgrounds::select_background,
            commands::backgrounds::remove_background,
            commands::backgrounds::background_thumbnail,
            commands::meta::list_game_versions,
            commands::meta::list_loader_versions,
            commands::instances::list_presets,
            commands::instances::list_instances,
            commands::instances::create_instance,
            commands::instances::update_instance,
            commands::instances::delete_instance,
            commands::instances::duplicate_instance,
            commands::instances::open_instance_folder,
            commands::mods::mod_categories,
            commands::mods::search_mods,
            commands::mods::list_instance_mods,
            commands::mods::install_mod,
            commands::mods::install_preset_mods,
            commands::mods::install_preset_shaders,
            commands::mods::project_briefs,
            commands::modpacks::search_modpacks,
            commands::modpacks::modpack_versions,
            commands::modpacks::install_modpack,
            commands::import::detect_launcher_instances,
            commands::import::inspect_import_folder,
            commands::import::import_launcher_instance,
            commands::import::inspect_pack_file,
            commands::import::install_pack_file,
            commands::import::export_instance,
            commands::mods::set_mod_enabled,
            commands::mods::remove_mod,
            commands::mods::check_mod_updates,
            commands::mods::update_mod,
            commands::mods::add_content_files,
            commands::mods::glint_mod_support,
            commands::servers::list_servers,
            commands::servers::save_servers,
            commands::servers::ping_server,
            commands::settings_copy::preview_settings_copy,
            commands::settings_copy::copy_instance_settings,
            commands::profiles::list_profiles,
            commands::profiles::create_profile,
            commands::profiles::update_profile,
            commands::profiles::rename_profile,
            commands::profiles::duplicate_profile,
            commands::profiles::delete_profile,
            commands::profiles::export_profile,
            commands::profiles::import_profile,
            commands::worlds::list_worlds,
            commands::worlds::delete_world,
            commands::screenshots::list_screenshots,
            commands::screenshots::screenshot_thumbnail,
            commands::screenshots::screenshot_image,
            commands::screenshots::copy_screenshot,
            commands::screenshots::delete_screenshot,
            commands::launch::launch_instance,
            commands::launch::stop_instance,
            commands::launch::instance_states,
            commands::launch::instance_log,
            commands::stats::play_sessions,
            commands::auth::auth_begin,
            commands::auth::auth_cancel,
            commands::auth::list_accounts,
            commands::auth::set_active_account,
            commands::auth::remove_account,
            commands::auth::account_skin,
            commands::cosmetics::cosmetics_profile,
            commands::cosmetics::upload_skin,
            commands::cosmetics::set_skin_model,
            commands::cosmetics::reset_skin,
            commands::cosmetics::set_cape,
            commands::cosmetics::skin_library,
            commands::cosmetics::skin_library_add,
            commands::cosmetics::skin_library_remove,
            commands::cosmetics::skin_library_apply,
            commands::cosmetics::glint_capes,
            commands::cosmetics::equip_glint_cape,
            commands::cosmetics::upload_custom_cape,
            commands::cosmetics::rename_custom_cape,
            commands::cosmetics::delete_custom_cape,
            commands::cosmetics::cape_settings,
            commands::cosmetics::save_cape_settings,
            commands::friends::friends_service,
            commands::friends::friends_handshake,
            commands::friends::friends_token,
            commands::friends::friends_set_token,
            commands::friends::friends_activity,
            commands::friends::friends_games_connected,
            commands::friends::friends_notify_game,
            commands::share::share_pack_instance,
            commands::share::share_read,
            commands::share::share_discard,
            commands::share::share_fetch,
            commands::share::share_inspect_instance,
            commands::share::share_install_instance,
            commands::share::share_glint_features,
            commands::share::share_glint_build,
            commands::share::share_glint_preview,
            commands::share::share_glint_apply,
            commands::share::share_glint_undo,
            commands::share::share_cape_file,
            commands::share::share_add_cape,
            commands::share::share_save_image,
            commands::share::share_copy_image,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Glint");
}
