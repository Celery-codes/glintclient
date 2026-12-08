//! Installing, updating, enabling and removing mods, resource packs and shader packs
//! in an instance.

use std::collections::{HashMap, HashSet, VecDeque};

use serde::Serialize;

use super::{
    Kind, LOADER, ModFile, ProjectInfo, Source,
    curseforge::CurseForge,
    index::{self, DISABLED_SUFFIX, InstalledMod},
    iris, modrinth, options, pick_file, pick_file_for,
};
use crate::{
    Error, Result,
    download::{self, Download, Hash},
    glintmod,
    instance::{Instance, ModRef},
    paths::Paths,
};

const LOOKUP_CONCURRENCY: usize = 8;

/// OneConfig on Modrinth. The Glint mod carries its own stand-in for it, so an
/// instance with the Glint mod never has it fetched as another mod's dependency.
const ONECONFIG_MODRINTH: &str = "AibBIVmj";

pub struct Context<'a> {
    pub client: &'a reqwest::Client,
    pub paths: &'a Paths,
    pub instance: &'a Instance,
    pub kind: Kind,
    pub curseforge_key: Option<&'a str>,
}

/// A mod that has to be downloaded by hand because its site won't give Glint a link.
#[derive(Debug, Clone, Serialize)]
pub struct ManualDownload {
    pub title: String,
    pub page_url: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct Failure {
    pub project: String,
    pub message: String,
}

#[derive(Debug, Default, Serialize)]
pub struct InstallOutcome {
    pub installed: Vec<InstalledMod>,
    /// Titles of requested mods that were already there.
    pub already_installed: Vec<String>,
    pub manual: Vec<ManualDownload>,
    pub failed: Vec<Failure>,
}

#[derive(Debug, Clone, Serialize)]
pub struct ModUpdate {
    pub filename: String,
    pub title: String,
    pub current_version: String,
    pub new_version: String,
    /// The installed build is for another Minecraft version (the instance's was
    /// changed), and this is the build for the instance's. It may be an older one.
    pub for_version: bool,
}

/// What an update check found.
#[derive(Debug, Default, Serialize)]
pub struct UpdateCheck {
    pub updates: Vec<ModUpdate>,
    /// File names of mods whose build is for another Minecraft version and that have
    /// none for the instance's, or that Glint can't identify and whose jar says it
    /// doesn't run on it. They stay as they are, and may stop the game loading.
    pub no_build: Vec<String>,
}

/// What an installed build should become.
#[derive(Debug)]
enum Verdict {
    Keep,
    /// Replace it with this build. The flag is [`ModUpdate::for_version`].
    Move(Box<ModFile>, bool),
    /// It is for another Minecraft version, and there is nothing for this one.
    NoBuild,
}

/// The build to use among those a site lists for an instance.
fn pick(kind: Kind, mc_version: &str, files: &[ModFile]) -> Option<ModFile> {
    if kind.uses_loader() {
        // Already filtered by the site to this version and loader.
        pick_file(files).cloned()
    } else {
        pick_file_for(files, mc_version)
    }
}

/// Whether an installed build is one for the instance's Minecraft version, going by the
/// builds its site lists for the instance (`files`: for a mod, only those for this
/// version on Fabric). `None` when the list can't say: a mod's build that isn't in it
/// was either made for another version or withdrawn by its author.
fn fits_by_listing(
    kind: Kind,
    mc_version: &str,
    files: &[ModFile],
    installed: &InstalledMod,
) -> Option<bool> {
    // Nothing is known about the build, so nothing says it is the wrong one.
    let Some(id) = installed.version_id.as_deref() else {
        return Some(true);
    };
    let listed = |file: &ModFile| file.game_versions.iter().any(|v| v == mc_version);
    match files.iter().find(|f| f.version_id == id) {
        Some(file) => Some(kind.uses_loader() || listed(file) || !files.iter().any(listed)),
        None if kind.uses_loader() => None,
        // A pack's list is all of its builds, so a missing one was withdrawn. Packs
        // load on versions they weren't made for, so it stays.
        None => Some(true),
    }
}

/// Decide what an installed build should become. `fits` is whether it is a build for
/// the instance's Minecraft version.
///
/// A build that fits only ever moves to a newer one. One that doesn't, because the
/// instance was moved to another version, goes to the build for that version whichever
/// is newer: downgrading the game downgrades the mod.
fn verdict(
    kind: Kind,
    mc_version: &str,
    files: &[ModFile],
    installed: &InstalledMod,
    fits: bool,
) -> Verdict {
    let Some(file) = pick(kind, mc_version, files) else {
        return if fits { Verdict::Keep } else { Verdict::NoBuild };
    };
    if installed.version_id.as_deref() == Some(file.version_id.as_str()) {
        return Verdict::Keep;
    }
    if !fits {
        return Verdict::Move(Box::new(file), true);
    }
    // Someone on a beta newer than the latest release shouldn't be offered the
    // older release as an "update".
    let newer = installed
        .published
        .as_deref()
        .is_none_or(|published| file.published.as_str() > published);
    if newer {
        Verdict::Move(Box::new(file), false)
    } else {
        Verdict::Keep
    }
}

struct Request {
    source: Source,
    /// Project id, or slug for a root request.
    project: String,
    pinned_version: Option<String>,
    is_root: bool,
}

/// Whether a request is for something the Glint mod in this instance already supplies:
/// OneConfig, wanted by another mod. Asked for by name, it is still installed.
fn glint_supplies(instance: &Instance, kind: Kind, request: &Request) -> bool {
    instance.glint_mod
        && kind == Kind::Mods
        && !request.is_root
        && request.source == Source::Modrinth
        && request.project == ONECONFIG_MODRINTH
}

impl Context<'_> {
    fn curseforge(&self) -> Result<CurseForge<'_>> {
        let api_key = self.curseforge_key.ok_or_else(|| {
            Error::Config("Add a CurseForge API key in Settings to use CurseForge.".into())
        })?;
        Ok(CurseForge {
            client: self.client,
            api_key,
        })
    }

    async fn files(&self, source: Source, project: &str) -> Result<Vec<ModFile>> {
        let mc_version = &self.instance.mc_version;
        match source {
            Source::Modrinth => modrinth::files(self.client, self.kind, project, mc_version).await,
            Source::Curseforge => {
                self.curseforge()?
                    .files(self.kind, project, mc_version)
                    .await
            }
        }
    }

    async fn projects(&self, source: Source, ids: &[String]) -> Result<Vec<ProjectInfo>> {
        match source {
            Source::Modrinth => modrinth::projects(self.client, ids).await,
            Source::Curseforge => self.curseforge()?.projects(ids).await,
        }
    }

    /// The build of `project` to use on this instance.
    /// `Ok(None)` means the project exists but has nothing for this Minecraft version
    /// on Fabric (or, for a resource pack, no files at all).
    async fn choose(
        &self,
        source: Source,
        project: &str,
        pinned_version: Option<&str>,
    ) -> Result<Option<ModFile>> {
        let files = self.files(source, project).await?;
        // A dependency may ask for one exact build. Honor that only if the build is
        // for this Minecraft version; otherwise the normal choice is the better guess.
        let pinned = pinned_version.and_then(|id| files.iter().find(|f| f.version_id == id));
        if let Some(pinned) = pinned {
            return Ok(Some(pinned.clone()));
        }
        Ok(pick(self.kind, &self.instance.mc_version, &files))
    }

    /// Record that `request` has no usable build, unless it doesn't matter.
    ///
    /// Mods that ship one jar for several loaders list every loader's dependencies as
    /// required. A dependency whose project doesn't support Fabric at all (a NeoForge
    /// language adapter, say) isn't needed here, so it is skipped without comment.
    async fn report_no_build(&self, request: Request, outcome: &mut InstallOutcome) {
        let info = self
            .projects(request.source, std::slice::from_ref(&request.project))
            .await
            .ok()
            .and_then(|projects| projects.into_iter().next());
        if let Some(info) = &info
            && !request.is_root
            && !info.loaders.is_empty()
            && !info.loaders.iter().any(|loader| loader == LOADER)
        {
            return;
        }
        let version = &self.instance.mc_version;
        outcome.failed.push(Failure {
            project: info.map_or(request.project, |info| info.title),
            message: if !self.kind.uses_loader() {
                "It has no files to download.".to_string()
            } else if request.is_root {
                format!("It has no build for Minecraft {version} on Fabric.")
            } else {
                format!(
                    "It has no build for Minecraft {version} on Fabric, and a mod you installed requires it, so that mod may not work."
                )
            },
        });
    }

    /// Work out every file needed for `requests`, following required dependencies.
    /// Problems with individual projects are recorded in `outcome`, not returned.
    /// The second value is the planned projects that were asked for by name, as
    /// opposed to pulled in as dependencies.
    async fn resolve(
        &self,
        requests: Vec<Request>,
        installed: &[InstalledMod],
        outcome: &mut InstallOutcome,
    ) -> (Vec<ModFile>, HashSet<(Source, String)>) {
        let mut queue: VecDeque<Request> = requests.into();
        let mut seen: HashSet<(Source, String)> = HashSet::new();
        let mut roots = HashSet::new();
        let mut plan = Vec::new();

        while let Some(request) = queue.pop_front() {
            if glint_supplies(self.instance, self.kind, &request) {
                continue;
            }
            let existing = |project: &str| {
                installed
                    .iter()
                    .find(|m| m.is_project(request.source, project))
            };
            if let Some(found) = existing(&request.project) {
                if request.is_root {
                    outcome.already_installed.push(found.title.clone());
                }
                continue;
            }
            let file = match self
                .choose(
                    request.source,
                    &request.project,
                    request.pinned_version.as_deref(),
                )
                .await
            {
                Ok(Some(file)) => file,
                Ok(None) => {
                    self.report_no_build(request, outcome).await;
                    continue;
                }
                Err(error) => {
                    outcome.failed.push(Failure {
                        project: request.project,
                        message: error.to_string(),
                    });
                    continue;
                }
            };
            // A slug request only reveals its project id here, so check again.
            if let Some(found) = existing(&file.project_id) {
                if request.is_root {
                    outcome.already_installed.push(found.title.clone());
                }
                continue;
            }
            if !seen.insert((file.source, file.project_id.clone())) {
                continue;
            }
            if request.is_root {
                roots.insert((file.source, file.project_id.clone()));
            }
            for dependency in file
                .dependencies
                .iter()
                .filter(|_| self.kind.follows_dependencies())
            {
                queue.push_back(Request {
                    source: file.source,
                    project: dependency.project_id.clone(),
                    pinned_version: dependency.version_id.clone(),
                    is_root: false,
                });
            }
            plan.push(file);
        }
        (plan, roots)
    }

    /// Titles, icons and page links for the planned files. Best effort: a failed
    /// lookup just means the mod is listed by file name.
    async fn describe(&self, plan: &[ModFile]) -> HashMap<(Source, String), ProjectInfo> {
        let mut info = HashMap::new();
        for source in [Source::Modrinth, Source::Curseforge] {
            let ids: Vec<String> = plan
                .iter()
                .filter(|f| f.source == source)
                .map(|f| f.project_id.clone())
                .collect();
            if ids.is_empty() {
                continue;
            }
            if let Ok(projects) = self.projects(source, &ids).await {
                for project in projects {
                    info.insert((source, project.project_id.clone()), project);
                }
            }
        }
        info
    }

    async fn install_requests(&self, requests: Vec<Request>) -> Result<InstallOutcome> {
        let (id, kind) = (&self.instance.id, self.kind);
        let mut mods = index::scan(self.paths, id, kind).await?;
        let mut outcome = InstallOutcome::default();
        let (mut plan, roots) = self.resolve(requests, &mods, &mut outcome).await;
        if plan.is_empty() {
            return Ok(outcome);
        }
        let info = self.describe(&plan).await;
        // One copy of each mod: leave out anything already here from the other site,
        // whether it was asked for or is a dependency (Fabric API from Modrinth serves
        // a CurseForge mod that requires it). Two copies of a mod stop the game loading.
        plan.retain(|file| {
            let key = (file.source, file.project_id.clone());
            let twin = info.get(&key).and_then(|project| {
                mods.iter()
                    .find(|m| m.is_same_mod_elsewhere(file.source, &project.slug, &project.title))
            });
            if let Some(twin) = twin
                && roots.contains(&key)
            {
                outcome.already_installed.push(twin.title.clone());
            }
            twin.is_none()
        });
        if plan.is_empty() {
            return Ok(outcome);
        }
        let mods_dir = index::dir(self.paths, id, kind);
        tokio::fs::create_dir_all(&mods_dir).await?;

        // Decide what can be downloaded, then fetch those in parallel.
        let mut downloads = Vec::new();
        for file in plan {
            let project = info.get(&(file.source, file.project_id.clone()));
            let title = project.map_or_else(|| file.filename.clone(), |p| p.title.clone());
            let Some(url) = file.url.clone() else {
                outcome.manual.push(ManualDownload {
                    title,
                    page_url: project.map_or_else(
                        || fallback_page_url(file.source, &file.project_id),
                        |p| p.page_url.clone(),
                    ),
                });
                continue;
            };
            let filename = match index::safe_filename(kind, &file.filename) {
                Ok(filename) => filename,
                Err(error) => {
                    outcome.failed.push(Failure {
                        project: title,
                        message: error.to_string(),
                    });
                    continue;
                }
            };
            let download = Download {
                url,
                path: mods_dir.join(&filename),
                hash: file.sha1.clone().map(Hash::Sha1),
                size: Some(file.size).filter(|size| *size > 0),
            };
            let installed = InstalledMod {
                filename,
                enabled: true,
                title,
                version_name: file.version_name,
                source: Some(file.source),
                project_id: Some(file.project_id),
                slug: project.map(|p| p.slug.clone()),
                version_id: Some(file.version_id),
                icon_url: project.and_then(|p| p.icon_url.clone()),
                page_url: project.map(|p| p.page_url.clone()),
                sha1: file.sha1,
                published: Some(file.published),
                size: file.size,
            };
            downloads.push((download, installed));
        }

        let client = self.client;
        let results = futures::future::join_all(downloads.into_iter().map(
            |(download, installed)| async move {
                let result = download::fetch(client, &download).await;
                (result, installed)
            },
        ))
        .await;

        let game_dir = self.paths.instance_game_dir(id);
        for (result, installed) in results {
            match result {
                Ok(()) => {
                    match kind {
                        Kind::Mods => {
                            // Installing a mod that was sitting there disabled replaces it.
                            let disabled =
                                mods_dir.join(format!("{}{DISABLED_SUFFIX}", installed.filename));
                            let _ = tokio::fs::remove_file(disabled).await;
                        }
                        // A freshly installed pack is turned on, like a mod is.
                        Kind::ResourcePacks => {
                            options::set_active(&game_dir, &installed.filename, true).await?;
                        }
                        // Only one shader pack is on at a time, so a new one is turned
                        // on only when that doesn't override the player's choice.
                        Kind::Shaders => {
                            if iris::active_pack(&game_dir).await?.is_none() {
                                iris::set_active(&game_dir, Some(&installed.filename)).await?;
                            }
                        }
                    }
                    mods.retain(|m| m.filename != installed.filename);
                    mods.push(installed.clone());
                    outcome.installed.push(installed);
                }
                Err(error) => outcome.failed.push(Failure {
                    project: installed.title,
                    message: error.to_string(),
                }),
            }
        }
        index::save(self.paths, id, kind, &mods).await?;
        Ok(outcome)
    }

    /// Install one mod and whatever it requires.
    pub async fn install(&self, source: Source, project: &str) -> Result<InstallOutcome> {
        self.install_requests(vec![Request {
            source,
            project: project.to_string(),
            pinned_version: None,
            is_root: true,
        }])
        .await
    }

    /// Install a list of mods (a preset's), skipping any that are already present.
    pub async fn install_many(&self, mods: &[ModRef]) -> Result<InstallOutcome> {
        let mut outcome_failures = Vec::new();
        let mut requests = Vec::new();
        for reference in mods {
            let source = match reference.source.as_str() {
                "modrinth" => Source::Modrinth,
                "curseforge" => Source::Curseforge,
                other => {
                    outcome_failures.push(Failure {
                        project: reference.project.clone(),
                        message: format!("unknown mod source {other}"),
                    });
                    continue;
                }
            };
            requests.push(Request {
                source,
                project: reference.project.clone(),
                pinned_version: None,
                is_root: true,
            });
        }
        let mut outcome = self.install_requests(requests).await?;
        outcome.failed.extend(outcome_failures);
        Ok(outcome)
    }

    /// What an installed mod should become: see [`verdict`]. One that can't be looked
    /// up is kept as it is.
    async fn verdict(&self, installed: &InstalledMod) -> Verdict {
        let (Some(source), Some(project)) = (installed.source, installed.project_id.as_deref())
        else {
            return Verdict::Keep;
        };
        // No CurseForge key: those mods just aren't checked.
        let Ok(files) = self.files(source, project).await else {
            return Verdict::Keep;
        };
        let mc_version = &self.instance.mc_version;
        let fits = match fits_by_listing(self.kind, mc_version, &files, installed) {
            Some(fits) => fits,
            None => self.build_fits(source, installed).await,
        };
        verdict(self.kind, mc_version, &files, installed, fits)
    }

    /// Whether a mod's installed build, missing from its site's list for this
    /// instance, is one for the instance's Minecraft version all the same. The site is
    /// asked about that one build. If it no longer has it (withdrawn), the jar's own
    /// word decides: it stays unless it says it doesn't run on this version.
    async fn build_fits(&self, source: Source, installed: &InstalledMod) -> bool {
        let mc_version = &self.instance.mc_version;
        let id = installed.version_id.as_deref().unwrap_or_default();
        let build = match source {
            Source::Modrinth => modrinth::file(self.client, id).await.ok().flatten(),
            Source::Curseforge => match (self.curseforge(), id.parse::<u64>()) {
                (Ok(curseforge), Ok(id)) => curseforge
                    .files_by_ids(&[id])
                    .await
                    .ok()
                    .and_then(|files| files.into_iter().next()),
                _ => None,
            },
        };
        match build {
            Some(build) => build.game_versions.iter().any(|v| v == mc_version),
            None => {
                let path = index::file_path(self.paths, &self.instance.id, self.kind, installed);
                !glintmod::jar_rules_out(&path, mc_version)
            }
        }
    }

    /// Recognize hand-copied jars, then report which mods have a newer build, or the
    /// wrong one for the instance's Minecraft version.
    pub async fn check_updates(&self) -> Result<UpdateCheck> {
        let id = &self.instance.id;
        let mut mods = index::scan(self.paths, id, self.kind).await?;
        if self.adopt_untracked(&mut mods).await.unwrap_or(false) {
            index::save(self.paths, id, self.kind, &mods).await?;
        }

        let mut check = UpdateCheck::default();
        for chunk in mods.chunks(LOOKUP_CONCURRENCY) {
            let lookups = chunk.iter().cloned().map(|installed| async move {
                let verdict = self.verdict(&installed).await;
                (installed, verdict)
            });
            for (installed, verdict) in futures::future::join_all(lookups).await {
                match verdict {
                    Verdict::Keep => {}
                    Verdict::Move(file, for_version) => check.updates.push(ModUpdate {
                        filename: installed.filename,
                        title: installed.title,
                        current_version: installed.version_name,
                        new_version: file.version_name,
                        for_version,
                    }),
                    Verdict::NoBuild => check.no_build.push(installed.filename),
                }
            }
        }
        // A jar nobody could identify can't be looked up, but it says itself which
        // Minecraft versions it runs on. The Glint mod's own is seen to at launch.
        if self.kind == Kind::Mods {
            for installed in mods.iter().filter(|m| m.source.is_none()) {
                let path = index::file_path(self.paths, id, self.kind, installed);
                if !glintmod::is_mod_jar(&installed.filename)
                    && glintmod::jar_rules_out(&path, &self.instance.mc_version)
                {
                    check.no_build.push(installed.filename.clone());
                }
            }
        }
        Ok(check)
    }

    /// Look up untracked jars on Modrinth by hash and fill in what they are. Returns
    /// whether anything changed.
    async fn adopt_untracked(&self, mods: &mut [InstalledMod]) -> Result<bool> {
        let hashes: Vec<String> = mods
            .iter()
            .filter(|m| m.source.is_none())
            .filter_map(|m| m.sha1.clone())
            .collect();
        let found = modrinth::identify(self.client, &hashes).await?;
        if found.is_empty() {
            return Ok(false);
        }
        let files: Vec<ModFile> = found.values().cloned().collect();
        let info = self.describe(&files).await;
        for installed in mods.iter_mut().filter(|m| m.source.is_none()) {
            let Some(file) = installed.sha1.as_ref().and_then(|sha1| found.get(sha1)) else {
                continue;
            };
            let project = info.get(&(file.source, file.project_id.clone()));
            installed.source = Some(file.source);
            installed.project_id = Some(file.project_id.clone());
            installed.version_id = Some(file.version_id.clone());
            installed.version_name = file.version_name.clone();
            installed.published = Some(file.published.clone());
            if let Some(project) = project {
                installed.title = project.title.clone();
                installed.slug = Some(project.slug.clone());
                installed.icon_url = project.icon_url.clone();
                installed.page_url = Some(project.page_url.clone());
            }
        }
        Ok(true)
    }

    /// Replace an installed mod with the build it should have (the newest, or after a
    /// change of Minecraft version the one for that version), keeping it enabled or
    /// disabled as it was, and install anything the new build newly requires.
    pub async fn update(&self, filename: &str) -> Result<InstalledMod> {
        let (id, kind) = (&self.instance.id, self.kind);
        let mut mods = index::scan(self.paths, id, kind).await?;
        let position = mods
            .iter()
            .position(|m| m.filename == filename)
            .ok_or_else(|| Error::NotFound(format!("mod {filename}")))?;
        let current = mods[position].clone();
        let file = match self.verdict(&current).await {
            Verdict::Move(file, _) => *file,
            Verdict::Keep => {
                return Err(Error::Other(format!(
                    "{} is already up to date.",
                    current.title
                )));
            }
            Verdict::NoBuild => {
                return Err(Error::Other(format!(
                    "{} has no build for Minecraft {} on Fabric.",
                    current.title, self.instance.mc_version
                )));
            }
        };
        let url = file.url.clone().ok_or_else(|| {
            Error::Other(format!(
                "{} can only be downloaded from its page: {}",
                current.title,
                current.page_url.clone().unwrap_or_default()
            ))
        })?;

        let new_filename = index::safe_filename(kind, &file.filename)?;
        let mods_dir = index::dir(self.paths, id, kind);
        let download = Download {
            url,
            path: mods_dir.join(&new_filename),
            hash: file.sha1.clone().map(Hash::Sha1),
            size: Some(file.size).filter(|size| *size > 0),
        };
        // Download first: if it fails, the old build is still in place.
        download::fetch(self.client, &download).await?;
        let renamed = new_filename != current.filename;
        if renamed || (kind == Kind::Mods && !current.enabled) {
            remove_file(&index::file_path(self.paths, id, kind, &current)).await?;
        }
        match kind {
            Kind::Mods if !current.enabled => {
                let disabled = mods_dir.join(format!("{new_filename}{DISABLED_SUFFIX}"));
                tokio::fs::rename(&download.path, &disabled).await?;
            }
            // Keep the game pointing at the pack under its new name.
            Kind::ResourcePacks if renamed => {
                let game_dir = self.paths.instance_game_dir(id);
                options::rename(&game_dir, &current.filename, &new_filename).await?;
            }
            Kind::Shaders if renamed => {
                let game_dir = self.paths.instance_game_dir(id);
                iris::rename(&game_dir, &mods_dir, &current.filename, &new_filename).await?;
            }
            _ => {}
        }

        let updated = InstalledMod {
            filename: new_filename,
            version_name: file.version_name.clone(),
            version_id: Some(file.version_id.clone()),
            sha1: file.sha1.clone(),
            published: Some(file.published.clone()),
            size: file.size,
            ..current
        };
        mods[position] = updated.clone();
        index::save(self.paths, id, kind, &mods).await?;

        let dependencies = file
            .dependencies
            .iter()
            .map(|d| Request {
                source: file.source,
                project: d.project_id.clone(),
                pinned_version: d.version_id.clone(),
                is_root: false,
            })
            .collect::<Vec<_>>();
        if !dependencies.is_empty() {
            self.install_requests(dependencies).await?;
        }
        Ok(updated)
    }
}

/// Both sites redirect these to the project's page whatever its type.
fn fallback_page_url(source: Source, project_id: &str) -> String {
    match source {
        Source::Modrinth => format!("https://modrinth.com/project/{project_id}"),
        Source::Curseforge => format!("https://www.curseforge.com/projects/{project_id}"),
    }
}

/// Deleting or renaming a file the running game has open fails on Windows; say why.
fn explain_locked(error: std::io::Error) -> Error {
    if error.kind() == std::io::ErrorKind::PermissionDenied || error.raw_os_error() == Some(32) {
        Error::Other("That file is in use. Stop the game and try again.".into())
    } else {
        error.into()
    }
}

/// Delete a file, or a whole folder for an unpacked shader pack.
async fn remove_file(path: &std::path::Path) -> Result<()> {
    let removed = if path.is_dir() {
        tokio::fs::remove_dir_all(path).await
    } else {
        tokio::fs::remove_file(path).await
    };
    match removed {
        Ok(()) => Ok(()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(e) => Err(explain_locked(e)),
    }
}

async fn find(
    paths: &Paths,
    instance_id: &str,
    kind: Kind,
    filename: &str,
) -> Result<(Vec<InstalledMod>, usize)> {
    let mods = index::scan(paths, instance_id, kind).await?;
    let position = mods
        .iter()
        .position(|m| m.filename == filename)
        .ok_or_else(|| Error::NotFound(format!("{} {filename}", kind.noun())))?;
    Ok((mods, position))
}

/// Turn a mod (renamed so Fabric skips it), a resource pack (listed in the game's
/// options) or a shader pack (the one Iris has selected) on or off.
pub async fn set_enabled(
    paths: &Paths,
    instance_id: &str,
    kind: Kind,
    filename: &str,
    enabled: bool,
) -> Result<InstalledMod> {
    let (mut mods, position) = find(paths, instance_id, kind, filename).await?;
    if mods[position].enabled != enabled {
        match kind {
            Kind::Mods => {
                let from = index::file_path(paths, instance_id, kind, &mods[position]);
                mods[position].enabled = enabled;
                let to = index::file_path(paths, instance_id, kind, &mods[position]);
                tokio::fs::rename(from, to).await.map_err(explain_locked)?;
            }
            Kind::ResourcePacks => {
                let game_dir = paths.instance_game_dir(instance_id);
                options::set_active(&game_dir, filename, enabled).await?;
                mods[position].enabled = enabled;
            }
            Kind::Shaders => {
                let game_dir = paths.instance_game_dir(instance_id);
                iris::set_active(&game_dir, enabled.then_some(filename)).await?;
                // Turning one on turns the others off.
                for (index, pack) in mods.iter_mut().enumerate() {
                    pack.enabled = enabled && index == position;
                }
            }
        }
        index::save(paths, instance_id, kind, &mods).await?;
    }
    Ok(mods[position].clone())
}

pub async fn remove(paths: &Paths, instance_id: &str, kind: Kind, filename: &str) -> Result<()> {
    let (mut mods, position) = find(paths, instance_id, kind, filename).await?;
    remove_file(&index::file_path(paths, instance_id, kind, &mods[position])).await?;
    let game_dir = paths.instance_game_dir(instance_id);
    match kind {
        Kind::ResourcePacks if mods[position].enabled => {
            options::set_active(&game_dir, filename, false).await?;
        }
        Kind::Shaders => {
            if mods[position].enabled {
                iris::set_active(&game_dir, None).await?;
            }
            // The pack's own settings, which Iris keeps beside it.
            let settings = index::dir(paths, instance_id, kind).join(format!("{filename}.txt"));
            let _ = tokio::fs::remove_file(settings).await;
        }
        _ => {}
    }
    mods.remove(position);
    index::save(paths, instance_id, kind, &mods).await
}

/// What happened to files the user picked to add.
#[derive(Debug, Default, Serialize)]
pub struct AddOutcome {
    /// File names now in the folder.
    pub added: Vec<String>,
    /// Files that weren't copied, with the reason. `project` is the file's name.
    pub failed: Vec<Failure>,
}

/// Copy files the user chose from elsewhere on disk into the instance's folder for
/// this kind. They are listed as added by hand until an update check recognizes them.
pub async fn add_files(
    paths: &Paths,
    instance_id: &str,
    kind: Kind,
    sources: &[std::path::PathBuf],
) -> Result<AddOutcome> {
    let dir = index::dir(paths, instance_id, kind);
    tokio::fs::create_dir_all(&dir).await?;
    let mut outcome = AddOutcome::default();
    for source in sources {
        let name = source
            .file_name()
            .map(|name| name.to_string_lossy().into_owned())
            .unwrap_or_default();
        let copied = async {
            let filename = index::safe_filename(kind, &name)
                .map_err(|_| Error::Other(format!("It isn't a {} file.", kind.extension())))?;
            let target = dir.join(&filename);
            if tokio::fs::try_exists(&target).await.unwrap_or(false) {
                return Err(Error::Other(format!(
                    "This instance already has a {} with that file name.",
                    kind.noun()
                )));
            }
            tokio::fs::copy(source, &target).await?;
            Ok(filename)
        };
        match copied.await {
            Ok(filename) => outcome.added.push(filename),
            Err(error) => outcome.failed.push(Failure {
                project: name,
                message: error.to_string(),
            }),
        }
    }
    // The first shader pack someone adds is the one they want to see.
    if kind == Kind::Shaders
        && let Some(first) = outcome.added.first()
    {
        let game_dir = paths.instance_game_dir(instance_id);
        if iris::active_pack(&game_dir).await?.is_none() {
            iris::set_active(&game_dir, Some(first)).await?;
        }
    }
    Ok(outcome)
}

#[cfg(test)]
mod tests {
    use super::*;

    const MODS: Kind = Kind::Mods;
    const PACKS: Kind = Kind::ResourcePacks;
    const SHADERS: Kind = Kind::Shaders;

    #[test]
    fn oneconfig_as_a_dependency_is_left_to_the_glint_mod() {
        let with_glint = Instance {
            id: "inst".into(),
            name: "Inst".into(),
            preset: None,
            mc_version: "26.3".into(),
            loader_version: "0.20.1".into(),
            memory_mb: 4096,
            gc: crate::instance::GcPreset::G1,
            jvm_args: String::new(),
            java_path: None,
            width: None,
            height: None,
            mods: vec![],
            modpack: None,
            created_at: 0,
            last_played: None,
            icon: None,
            glint_mod: true,
        };
        let without = Instance {
            glint_mod: false,
            ..with_glint.clone()
        };
        let request = |project: &str, is_root: bool| Request {
            source: Source::Modrinth,
            project: project.into(),
            pinned_version: None,
            is_root,
        };
        assert!(glint_supplies(&with_glint, MODS, &request(ONECONFIG_MODRINTH, false)));
        // Asked for by name, wanted in an instance without Glint, or anything else: installed.
        assert!(!glint_supplies(&with_glint, MODS, &request(ONECONFIG_MODRINTH, true)));
        assert!(!glint_supplies(&without, MODS, &request(ONECONFIG_MODRINTH, false)));
        assert!(!glint_supplies(&with_glint, MODS, &request("P7dR8mSH", false)));
        assert!(!glint_supplies(&with_glint, PACKS, &request(ONECONFIG_MODRINTH, false)));
    }

    fn build(id: &str, published: &str, versions: &[&str]) -> ModFile {
        ModFile {
            source: Source::Modrinth,
            project_id: "proj".into(),
            version_id: id.into(),
            version_name: id.into(),
            filename: format!("{id}.jar"),
            url: Some("u".into()),
            sha1: None,
            size: 1,
            release_type: crate::mods::ReleaseType::Release,
            published: published.into(),
            game_versions: versions.iter().map(|v| v.to_string()).collect(),
            dependencies: vec![],
        }
    }

    fn installed_build(id: Option<&str>, published: &str) -> InstalledMod {
        InstalledMod {
            filename: "mod.jar".into(),
            enabled: true,
            title: "Mod".into(),
            version_name: String::new(),
            source: Some(Source::Modrinth),
            project_id: Some("proj".into()),
            slug: None,
            version_id: id.map(str::to_string),
            icon_url: None,
            page_url: None,
            sha1: None,
            published: Some(published.into()),
            size: 1,
        }
    }

    #[test]
    fn a_changed_minecraft_version_moves_mods_to_its_builds() {
        let moved = |v: Verdict| match v {
            Verdict::Move(file, for_version) => Some((file.version_id, for_version)),
            _ => None,
        };
        // What the listing alone says, and the verdict that follows from it.
        let fits = |kind, mc: &str, files: &[ModFile], installed: &InstalledMod| {
            fits_by_listing(kind, mc, files, installed)
        };
        let decide = |kind, mc: &str, files: &[ModFile], installed: &InstalledMod, fits| {
            verdict(kind, mc, files, installed, fits)
        };
        // The instance went from 26.3 down to 26.2. The site lists a mod's builds for
        // 26.2 only, and the installed one (newer, for 26.3) is not among them: the
        // list can't say whether it was made for another version or withdrawn.
        let for_old = [
            build("old-a", "2026-05-01", &["26.2"]),
            build("old-b", "2026-06-01", &["26.2"]),
        ];
        let on_new = installed_build(Some("new"), "2026-11-01");
        assert_eq!(fits(MODS, "26.2", &for_old, &on_new), None);
        // Made for another version: an older build is the right one after a downgrade.
        assert_eq!(
            moved(decide(MODS, "26.2", &for_old, &on_new, false)),
            Some(("old-b".into(), true))
        );
        // Withdrawn but fine here: it stays, and is not "updated" to an older build.
        assert!(matches!(
            decide(MODS, "26.2", &for_old, &on_new, true),
            Verdict::Keep
        ));
        // Once it is on the listed build there is nothing more to do.
        let on_old = installed_build(Some("old-b"), "2026-06-01");
        assert_eq!(fits(MODS, "26.2", &for_old, &on_old), Some(true));
        assert!(matches!(
            decide(MODS, "26.2", &for_old, &on_old, true),
            Verdict::Keep
        ));
        // A build that fits is only ever replaced by a newer one.
        let on_old_a = installed_build(Some("old-a"), "2026-05-01");
        assert_eq!(
            moved(decide(MODS, "26.2", &for_old, &on_old_a, true)),
            Some(("old-b".into(), false))
        );
        let mut beta = build("beta", "2026-07-01", &["26.2"]);
        beta.release_type = crate::mods::ReleaseType::Beta;
        let with_beta = [for_old[0].clone(), for_old[1].clone(), beta];
        let on_beta = installed_build(Some("beta"), "2026-07-01");
        assert!(matches!(
            decide(MODS, "26.2", &with_beta, &on_beta, true),
            Verdict::Keep
        ));
        // Nothing for this version: said, not passed over.
        assert!(matches!(
            decide(MODS, "26.2", &[], &on_new, false),
            Verdict::NoBuild
        ));
        // A jar nobody could identify is left alone.
        let unknown = installed_build(None, "2026-11-01");
        assert_eq!(fits(MODS, "26.2", &[], &unknown), Some(true));
        assert!(matches!(
            decide(MODS, "26.2", &[], &unknown, true),
            Verdict::Keep
        ));

        // Packs are listed whole. One made for the newer version gives way to the one
        // marked for this version, and stays when no build is marked for it.
        let packs = [
            build("p-new", "2026-11-01", &["26.3"]),
            build("p-old", "2026-06-01", &["26.2"]),
        ];
        let pack_on_new = installed_build(Some("p-new"), "2026-11-01");
        assert_eq!(fits(PACKS, "26.2", &packs, &pack_on_new), Some(false));
        assert_eq!(
            moved(decide(PACKS, "26.2", &packs, &pack_on_new, false)),
            Some(("p-old".into(), true))
        );
        assert_eq!(fits(PACKS, "26.1", &packs, &pack_on_new), Some(true));
        let withdrawn = installed_build(Some("gone"), "2026-12-01");
        assert_eq!(fits(PACKS, "26.3", &packs, &withdrawn), Some(true));
        assert!(matches!(
            decide(PACKS, "26.3", &packs, &withdrawn, true),
            Verdict::Keep
        ));
    }

    fn write_file(paths: &Paths, kind: Kind, name: &str) {
        let dir = index::dir(paths, "inst", kind);
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join(name), name.as_bytes()).unwrap();
    }

    #[tokio::test]
    async fn disabling_renames_and_enabling_restores() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        write_file(&paths, MODS, "a.jar");
        let mods_dir = index::dir(&paths, "inst", MODS);

        let off = set_enabled(&paths, "inst", MODS, "a.jar", false)
            .await
            .unwrap();
        assert!(!off.enabled);
        assert!(mods_dir.join("a.jar.disabled").is_file());
        assert!(!mods_dir.join("a.jar").exists());
        assert!(!index::scan(&paths, "inst", MODS).await.unwrap()[0].enabled);

        // Asking for the state it's already in is a no-op, not an error.
        set_enabled(&paths, "inst", MODS, "a.jar", false)
            .await
            .unwrap();

        let on = set_enabled(&paths, "inst", MODS, "a.jar", true)
            .await
            .unwrap();
        assert!(on.enabled);
        assert!(mods_dir.join("a.jar").is_file());

        assert!(
            set_enabled(&paths, "inst", MODS, "missing.jar", true)
                .await
                .is_err()
        );
        assert!(
            set_enabled(&paths, "inst", MODS, "../a.jar", true)
                .await
                .is_err()
        );
    }

    #[tokio::test]
    async fn remove_deletes_either_state() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        write_file(&paths, MODS, "a.jar");
        write_file(&paths, MODS, "b.jar.disabled");

        remove(&paths, "inst", MODS, "a.jar").await.unwrap();
        remove(&paths, "inst", MODS, "b.jar").await.unwrap();
        assert!(index::scan(&paths, "inst", MODS).await.unwrap().is_empty());
        assert_eq!(
            std::fs::read_dir(index::dir(&paths, "inst", MODS))
                .unwrap()
                .count(),
            0
        );
        assert!(remove(&paths, "inst", MODS, "a.jar").await.is_err());
    }

    #[tokio::test]
    async fn resource_packs_toggle_in_options_and_stay_put() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        write_file(&paths, PACKS, "Pack.zip");
        let packs_dir = index::dir(&paths, "inst", PACKS);
        let game_dir = paths.instance_game_dir("inst");

        assert!(!index::scan(&paths, "inst", PACKS).await.unwrap()[0].enabled);
        let on = set_enabled(&paths, "inst", PACKS, "Pack.zip", true)
            .await
            .unwrap();
        assert!(on.enabled);
        assert!(packs_dir.join("Pack.zip").is_file());
        assert_eq!(
            options::active_packs(&game_dir).await.unwrap(),
            ["Pack.zip"]
        );
        assert!(index::scan(&paths, "inst", PACKS).await.unwrap()[0].enabled);

        let off = set_enabled(&paths, "inst", PACKS, "Pack.zip", false)
            .await
            .unwrap();
        assert!(!off.enabled);
        assert!(options::active_packs(&game_dir).await.unwrap().is_empty());

        set_enabled(&paths, "inst", PACKS, "Pack.zip", true)
            .await
            .unwrap();
        remove(&paths, "inst", PACKS, "Pack.zip").await.unwrap();
        assert!(!packs_dir.join("Pack.zip").exists());
        assert!(options::active_packs(&game_dir).await.unwrap().is_empty());
    }

    #[tokio::test]
    async fn one_shader_pack_is_on_at_a_time() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        write_file(&paths, SHADERS, "A.zip");
        write_file(&paths, SHADERS, "B.zip");
        write_file(&paths, SHADERS, "B.zip.txt");
        let packs_dir = index::dir(&paths, "inst", SHADERS);
        std::fs::create_dir_all(packs_dir.join("Folder/shaders")).unwrap();
        let game_dir = paths.instance_game_dir("inst");
        let on = || async {
            index::scan(&paths, "inst", SHADERS)
                .await
                .unwrap()
                .into_iter()
                .filter(|p| p.enabled)
                .map(|p| p.filename)
                .collect::<Vec<_>>()
        };

        assert!(on().await.is_empty());
        set_enabled(&paths, "inst", SHADERS, "A.zip", true)
            .await
            .unwrap();
        assert_eq!(on().await, ["A.zip"]);
        set_enabled(&paths, "inst", SHADERS, "B.zip", true)
            .await
            .unwrap();
        assert_eq!(on().await, ["B.zip"]);
        set_enabled(&paths, "inst", SHADERS, "Folder", true)
            .await
            .unwrap();
        assert_eq!(on().await, ["Folder"]);
        set_enabled(&paths, "inst", SHADERS, "Folder", false)
            .await
            .unwrap();
        assert!(on().await.is_empty());

        // Removing the pack that is on turns shaders off; its settings file goes too.
        set_enabled(&paths, "inst", SHADERS, "B.zip", true)
            .await
            .unwrap();
        remove(&paths, "inst", SHADERS, "B.zip").await.unwrap();
        assert!(!packs_dir.join("B.zip").exists() && !packs_dir.join("B.zip.txt").exists());
        assert_eq!(iris::active_pack(&game_dir).await.unwrap(), None);
        // An unpacked pack is removed folder and all.
        remove(&paths, "inst", SHADERS, "Folder").await.unwrap();
        assert!(!packs_dir.join("Folder").exists());
        assert_eq!(index::scan(&paths, "inst", SHADERS).await.unwrap().len(), 1);
    }

    #[tokio::test]
    async fn adding_files_copies_and_checks_them() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let downloads = dir.path().join("downloads");
        std::fs::create_dir_all(&downloads).unwrap();
        for name in ["New.zip", "Second.zip", "notes.txt"] {
            std::fs::write(downloads.join(name), name).unwrap();
        }
        write_file(&paths, SHADERS, "Second.zip");
        let sources: Vec<_> = ["New.zip", "Second.zip", "notes.txt", "missing.zip"]
            .iter()
            .map(|name| downloads.join(name))
            .collect();

        let outcome = add_files(&paths, "inst", SHADERS, &sources).await.unwrap();
        assert_eq!(outcome.added, ["New.zip"]);
        let failed: Vec<_> = outcome.failed.iter().map(|f| f.project.as_str()).collect();
        assert_eq!(failed, ["Second.zip", "notes.txt", "missing.zip"]);
        // The original stays where it was, and the existing pack wasn't overwritten.
        assert!(downloads.join("New.zip").is_file());
        let packs_dir = index::dir(&paths, "inst", SHADERS);
        assert_eq!(
            std::fs::read(packs_dir.join("Second.zip")).unwrap(),
            b"Second.zip"
        );
        // With nothing on before, the new pack is.
        let game_dir = paths.instance_game_dir("inst");
        assert_eq!(
            iris::active_pack(&game_dir).await.unwrap().as_deref(),
            Some("New.zip")
        );
    }
}
