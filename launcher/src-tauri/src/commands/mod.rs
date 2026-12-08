//! Tauri commands. These are thin: they validate, call into `glint-core`, and emit
//! events. Launcher logic belongs in the core crate.

pub mod auth;
pub mod backgrounds;
pub mod cosmetics;
pub mod friends;
pub mod import;
pub mod instances;
pub mod launch;
pub mod meta;
pub mod modpacks;
pub mod mods;
pub mod profiles;
pub mod screenshots;
pub mod servers;
pub mod settings_copy;
pub mod share;
pub mod stats;
pub mod system;
pub mod worlds;

pub type CmdResult<T> = Result<T, glint_core::Error>;

/// Refuse an operation that would fight with a running or installing game.
pub fn ensure_idle(state: &crate::state::AppState, id: &str, action: &str) -> CmdResult<()> {
    if state.activity.lock().unwrap().contains_key(id) {
        return Err(glint_core::Error::Launch(format!(
            "Stop the game before you {action} this instance."
        )));
    }
    Ok(())
}
