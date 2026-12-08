use std::time::Duration;

use glint_core::{
    fs_util::now_unix,
    stats::{self, Session},
};
use serde::Serialize;
use tauri::{AppHandle, Manager, State};

use crate::state::AppState;

/// How often open sessions are looked at. Only matters while a game is running.
const TICK: Duration = Duration::from_secs(60);

#[derive(Serialize)]
pub struct PlaySessions {
    sessions: Vec<Session>,
    /// The launcher's clock, to measure a still-running session against.
    now: u64,
}

/// Every recorded session, oldest first. The page does the adding up, since days and
/// hours are the viewer's local ones.
#[tauri::command]
pub fn play_sessions(state: State<'_, AppState>) -> PlaySessions {
    PlaySessions {
        sessions: state.stats.sessions(),
        now: now_unix(),
    }
}

/// Close sessions left open by an earlier run now, and keep running ones current for
/// as long as the launcher lives.
pub fn keep_current(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        loop {
            let handle = app.clone();
            let _ = tauri::async_runtime::spawn_blocking(move || {
                let state = handle.state::<AppState>();
                if state.stats.any_open() {
                    state.stats.tick(&state.paths, stats::game_alive, now_unix());
                }
            })
            .await;
            tokio::time::sleep(TICK).await;
        }
    });
}
