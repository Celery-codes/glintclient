use glint_core::{
    Error,
    auth::store::SecretStore,
    friends::{self, Activity, Login, Service},
    gamelink::{GameLink, Notice},
};
use tauri::{AppHandle, Emitter, Manager, State};

use super::{CmdResult, auth};
use crate::state::AppState;

const FRIENDS_ACTIVITY: &str = "friends-activity";

/// Where the friends service is, or `None` in a build without one.
#[tauri::command]
pub fn friends_service() -> Option<Service> {
    friends::service()
}

/// Prove the active Minecraft account to the friends service. The answer is a one-time
/// code for the window to trade for a session; the Minecraft token stays on this side.
#[tauri::command]
pub async fn friends_handshake(state: State<'_, AppState>) -> CmdResult<Login> {
    let service = friends::service()
        .ok_or_else(|| Error::Other("This build has no friends service.".into()))?;
    let session = auth::active_session(&state).await?;
    friends::handshake(&state.client, &service, &session).await
}

/// The keyring entry holding an account's friends-service refresh token. It sits with
/// the Microsoft tokens rather than in the window's own storage, which is a plain file.
fn token_key(uuid: &str) -> CmdResult<String> {
    if uuid.len() == 32 && uuid.bytes().all(|b| b.is_ascii_hexdigit()) {
        Ok(format!("friends-refresh-{}", uuid.to_ascii_lowercase()))
    } else {
        Err(Error::Other("Not an account id.".into()))
    }
}

#[tauri::command]
pub fn friends_token(state: State<'_, AppState>, uuid: String) -> CmdResult<Option<String>> {
    state.secrets.get(&token_key(&uuid)?)
}

/// Remember the token, or forget it when `token` is `None`.
#[tauri::command]
pub fn friends_set_token(
    state: State<'_, AppState>,
    uuid: String,
    token: Option<String>,
) -> CmdResult<()> {
    let key = token_key(&uuid)?;
    match token {
        Some(token) => state.secrets.set(&key, &token),
        None => state.secrets.delete(&key),
    }
}

fn current(state: &AppState) -> Activity {
    friends::activity(state.stats.playing().as_ref())
}

/// What the player is doing right now, for the window to pass on to friends.
#[tauri::command]
pub fn friends_activity(state: State<'_, AppState>) -> Activity {
    let activity = current(&state);
    *state.friends_activity.lock().unwrap() = Some(activity.clone());
    activity
}

/// Tell the window if what the player is doing has changed: a game started or ended,
/// a server joined or left.
pub fn announce(app: &AppHandle) {
    let state = app.state::<AppState>();
    let activity = current(&state);
    {
        let mut last = state.friends_activity.lock().unwrap();
        if last.as_ref() == Some(&activity) {
            return;
        }
        *last = Some(activity.clone());
    }
    let _ = app.emit(FRIENDS_ACTIVITY, activity);
}

/// Open the line running games listen on for notices. Without it (the port could not
/// be opened, say) notices simply are not shown in game.
pub fn start_game_link(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        let state = app.state::<AppState>();
        match GameLink::start(&state.paths).await {
            Ok(link) => *state.game_link.lock().unwrap() = Some(link),
            Err(error) => eprintln!("couldn't open the line to running games: {error}"),
        }
    });
}

/// How many running games can show a notice.
#[tauri::command]
pub fn friends_games_connected(state: State<'_, AppState>) -> usize {
    let link = state.game_link.lock().unwrap();
    link.as_ref().map_or(0, GameLink::connected)
}

/// Show a notice in every running game. Returns how many showed it.
#[tauri::command]
pub fn friends_notify_game(state: State<'_, AppState>, title: String, body: String) -> usize {
    // One line each, and short: a toast has room for little.
    let tidy = |text: String, max: usize| -> String {
        text.split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
            .chars()
            .take(max)
            .collect()
    };
    let notice = Notice {
        title: tidy(title, 60),
        body: tidy(body, 120),
    };
    let link = state.game_link.lock().unwrap();
    link.as_ref().map_or(0, |link| link.send(&notice))
}
