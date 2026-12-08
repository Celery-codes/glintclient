use std::sync::Arc;

use glint_core::{
    Error,
    config::Config,
    download::{Progress, ProgressFn},
    mods::{
        SearchHit, SearchPage, Source,
        curseforge::CurseForge,
        modpack::{self, Context, InstallReport, InstallRequest, PackVersion},
        modrinth,
    },
};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, State};

use super::{CmdResult, mods::merge};
use crate::state::AppState;

const PAGE_SIZE: u32 = 20;
/// How far a pack's installation has got: `{ stage, done, total }`.
pub(super) const MODPACK_PROGRESS: &str = "modpack-progress";

#[derive(Deserialize)]
pub struct PackSearchRequest {
    text: String,
    /// `all`, `modrinth` or `curseforge`.
    source: String,
    page: u32,
}

#[derive(Serialize)]
pub struct PackSearchResponse {
    hits: Vec<SearchHit>,
    has_more: bool,
    /// False when no CurseForge API key is configured.
    curseforge_enabled: bool,
    /// Problems with one site that didn't stop the other from answering.
    warnings: Vec<String>,
}

/// Search both sites for Fabric modpacks.
#[tauri::command]
pub async fn search_modpacks(
    state: State<'_, AppState>,
    request: PackSearchRequest,
) -> CmdResult<PackSearchResponse> {
    let config = Config::load(&state.paths).await?;
    let api_key = config.curseforge_api_key().map(|key| key.value);
    let text = request.text.trim();
    let want_modrinth = request.source != "curseforge";
    let want_curseforge = request.source != "modrinth";
    if !want_modrinth && api_key.is_none() {
        return Err(Error::Config(
            "Add a CurseForge API key in Settings to search CurseForge.".into(),
        ));
    }

    let modrinth_search = async {
        if want_modrinth {
            Some(modrinth::search_packs(&state.client, text, request.page, PAGE_SIZE).await)
        } else {
            None
        }
    };
    let curseforge_search = async {
        match (&api_key, want_curseforge) {
            (Some(api_key), true) => {
                let curseforge = CurseForge {
                    client: &state.client,
                    api_key,
                };
                Some(curseforge.search_packs(text, request.page, PAGE_SIZE).await)
            }
            _ => None,
        }
    };
    let (modrinth_result, curseforge_result) = tokio::join!(modrinth_search, curseforge_search);

    let mut warnings = Vec::new();
    let mut failures = Vec::new();
    let mut unpack = |name: &str, result: Option<Result<SearchPage, Error>>| match result {
        Some(Ok(page)) => Some(page),
        Some(Err(error)) => {
            warnings.push(format!("{name} search failed: {error}"));
            failures.push(error);
            None
        }
        None => None,
    };
    let modrinth_page = unpack("Modrinth", modrinth_result);
    let curseforge_page = unpack("CurseForge", curseforge_result);
    // If nothing answered, that's an error, not an empty result.
    if modrinth_page.is_none()
        && curseforge_page.is_none()
        && let Some(error) = failures.into_iter().next()
    {
        return Err(error);
    }

    let shown = u64::from((request.page + 1) * PAGE_SIZE);
    let has_more = [&modrinth_page, &curseforge_page]
        .iter()
        .any(|page| page.as_ref().is_some_and(|p| p.total > shown));
    Ok(PackSearchResponse {
        hits: merge(
            modrinth_page.map(|p| p.hits).unwrap_or_default(),
            curseforge_page.map(|p| p.hits).unwrap_or_default(),
        ),
        has_more,
        curseforge_enabled: api_key.is_some(),
        warnings,
    })
}

/// What the modpack commands need from the app, loaded once per command.
pub(super) struct Loaded {
    curseforge_key: Option<String>,
    concurrency: usize,
}

impl Loaded {
    pub(super) async fn new(state: &AppState) -> CmdResult<Self> {
        let config = Config::load(&state.paths).await?;
        Ok(Self {
            curseforge_key: config.curseforge_api_key().map(|key| key.value),
            // Mod files are large; fewer at once than the game's thousands of assets.
            concurrency: config.max_concurrent_downloads.clamp(1, 8),
        })
    }

    pub(super) fn context<'a>(&'a self, state: &'a AppState) -> Context<'a> {
        Context {
            client: &state.client,
            paths: &state.paths,
            curseforge_key: self.curseforge_key.as_deref(),
            total_memory_mb: state.total_memory_mb,
            concurrency: self.concurrency,
        }
    }
}

/// The Fabric versions of a pack, newest first.
#[tauri::command]
pub async fn modpack_versions(
    state: State<'_, AppState>,
    source: Source,
    project: String,
) -> CmdResult<Vec<PackVersion>> {
    let loaded = Loaded::new(&state).await?;
    modpack::versions(&loaded.context(&state), source, &project).await
}

/// Download a pack and make an instance from it. Progress arrives as
/// `modpack-progress` events; the result says what couldn't be installed.
#[tauri::command]
pub async fn install_modpack(
    app: AppHandle,
    state: State<'_, AppState>,
    request: InstallRequest,
) -> CmdResult<InstallReport> {
    let loaded = Loaded::new(&state).await?;
    let progress: ProgressFn = Arc::new(move |progress: Progress| {
        let _ = app.emit(MODPACK_PROGRESS, progress);
    });
    modpack::install(&loaded.context(&state), &request, &progress).await
}
