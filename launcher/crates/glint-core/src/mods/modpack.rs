//! Modpacks: an instance made from a pack file.
//!
//! Two formats are read. A Modrinth pack (`.mrpack`) is a zip with
//! `modrinth.index.json`, which lists every file with its download links, and
//! `overrides` folders of configuration to copy over the game directory. A CurseForge
//! pack is a zip with `manifest.json`, which lists files only by project and file id,
//! so those are looked up through the CurseForge API.
//!
//! Glint runs Fabric, so a pack made for another loader is refused before anything is
//! created.

use std::{
    collections::HashMap,
    path::{Path, PathBuf},
};

use futures::StreamExt;
use serde::{Deserialize, Serialize};

use super::{
    Kind, LOADER, ModFile, ReleaseType, Source,
    curseforge::CurseForge,
    index::{self, InstalledMod},
    manage::{Failure, ManualDownload},
    modrinth,
};
use crate::{
    Error, Result,
    download::{self, Download, Hash, Progress, ProgressFn},
    instance::{self, Instance, NewInstance, PackOrigin},
    paths::Paths,
    system,
};

/// The hosts a Modrinth pack may download from, as its format lays down. Anything
/// else in a pack is not fetched.
const ALLOWED_HOSTS: &[&str] = &[
    "cdn.modrinth.com",
    "github.com",
    "raw.githubusercontent.com",
    "gitlab.com",
];

/// What a pack's instance is given to run in; packs carry far more than a bare game.
const PACK_MEMORY_MB: u32 = 6144;

pub struct Context<'a> {
    pub client: &'a reqwest::Client,
    pub paths: &'a Paths,
    pub curseforge_key: Option<&'a str>,
    pub total_memory_mb: u32,
    /// How many files to download at once.
    pub concurrency: usize,
}

impl Context<'_> {
    fn curseforge(&self) -> Result<CurseForge<'_>> {
        let api_key = self.curseforge_key.ok_or_else(|| {
            Error::Config(
                "Add a CurseForge API key in Settings to install CurseForge packs.".into(),
            )
        })?;
        Ok(CurseForge {
            client: self.client,
            api_key,
        })
    }
}

/// One version of a pack, as offered to the user.
#[derive(Debug, Clone, Serialize)]
pub struct PackVersion {
    pub id: String,
    pub name: String,
    /// The Minecraft versions it is made for; nearly always one.
    pub mc_versions: Vec<String>,
    pub release_type: ReleaseType,
    pub published: String,
    pub size: u64,
}

/// CurseForge lists the loader among a file's game versions ("Fabric", "26.3").
fn minecraft_versions(listed: Vec<String>) -> Vec<String> {
    listed
        .into_iter()
        .filter(|v| v.starts_with(|c: char| c.is_ascii_digit()))
        .collect()
}

async fn pack_files(ctx: &Context<'_>, source: Source, project: &str) -> Result<Vec<ModFile>> {
    match source {
        Source::Modrinth => modrinth::pack_versions(ctx.client, project).await,
        Source::Curseforge => ctx.curseforge()?.pack_versions(project).await,
    }
}

/// The Fabric versions of a pack, newest first.
pub async fn versions(
    ctx: &Context<'_>,
    source: Source,
    project: &str,
) -> Result<Vec<PackVersion>> {
    let mut files = pack_files(ctx, source, project).await?;
    files.sort_by(|a, b| b.published.cmp(&a.published));
    Ok(files
        .into_iter()
        .map(|file| PackVersion {
            id: file.version_id,
            name: file.version_name,
            mc_versions: minecraft_versions(file.game_versions),
            release_type: file.release_type,
            published: file.published,
            size: file.size,
        })
        .collect())
}

/// A pack chosen in the browser, and how its instance should be made.
#[derive(Debug, Clone, Deserialize)]
pub struct InstallRequest {
    pub source: Source,
    /// Project id or slug.
    pub project: String,
    pub version_id: String,
    /// The pack's name on its site, remembered with the instance.
    pub title: String,
    /// The instance's name; the pack's own when empty.
    #[serde(default)]
    pub name: Option<String>,
    pub glint_mod: bool,
}

#[derive(Debug, Serialize)]
pub struct InstallReport {
    pub instance: Instance,
    /// How many files were downloaded.
    pub installed: usize,
    /// Files their authors only allow to be downloaded from their own page.
    pub manual: Vec<ManualDownload>,
    pub failed: Vec<Failure>,
}

// ------------------------------------------------------------------ pack files

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct MrIndex {
    #[serde(default)]
    game: String,
    #[serde(default)]
    version_id: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    files: Vec<MrFile>,
    #[serde(default)]
    dependencies: HashMap<String, String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct MrFile {
    path: String,
    #[serde(default)]
    hashes: HashMap<String, String>,
    #[serde(default)]
    env: Option<MrEnv>,
    #[serde(default)]
    downloads: Vec<String>,
    #[serde(default)]
    file_size: u64,
}

#[derive(Deserialize)]
struct MrEnv {
    #[serde(default)]
    client: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CfManifest {
    #[serde(default)]
    manifest_type: String,
    minecraft: CfMinecraft,
    #[serde(default)]
    name: String,
    #[serde(default)]
    version: String,
    #[serde(default)]
    files: Vec<CfFile>,
    #[serde(default)]
    overrides: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CfMinecraft {
    version: String,
    #[serde(default)]
    mod_loaders: Vec<CfLoader>,
}

#[derive(Deserialize)]
struct CfLoader {
    id: String,
    #[serde(default)]
    primary: bool,
}

#[derive(Deserialize)]
struct CfFile {
    #[serde(rename = "projectID")]
    project_id: u64,
    #[serde(rename = "fileID")]
    file_id: u64,
}

enum Manifest {
    Modrinth(MrIndex),
    Curseforge(CfManifest),
}

fn not_a_pack() -> Error {
    Error::Config("This file isn't a Modrinth or CurseForge modpack.".into())
}

/// Read the pack's listing out of its zip.
fn read_manifest(archive: &Path) -> Result<Manifest> {
    let mut zip = zip::ZipArchive::new(std::fs::File::open(archive)?).map_err(|_| not_a_pack())?;
    if let Ok(entry) = zip.by_name("modrinth.index.json") {
        return Ok(Manifest::Modrinth(
            serde_json::from_reader(entry).map_err(|_| not_a_pack())?,
        ));
    }
    let entry = zip.by_name("manifest.json").map_err(|_| not_a_pack())?;
    let manifest: CfManifest = serde_json::from_reader(entry).map_err(|_| not_a_pack())?;
    if manifest.manifest_type != "minecraftModpack" {
        return Err(not_a_pack());
    }
    Ok(Manifest::Curseforge(manifest))
}

/// A path from a pack, as one inside the game directory. Packs come from strangers:
/// anything that could point elsewhere (`..`, a drive, an absolute path) is refused.
fn safe_relative(path: &str) -> Result<PathBuf> {
    let unsafe_path = || Error::Other(format!("the pack has an unsafe file path: {path:?}"));
    if path.contains(['\\', ':']) || path.chars().any(char::is_control) {
        return Err(unsafe_path());
    }
    let mut relative = PathBuf::new();
    for part in path.split('/') {
        if part.is_empty() || part == "." || part == ".." {
            return Err(unsafe_path());
        }
        relative.push(part);
    }
    Ok(relative)
}

fn loader_name(id: &str) -> &'static str {
    match id {
        "forge" => "Forge",
        "neoforge" => "NeoForge",
        "quilt" | "quilt-loader" => "Quilt",
        _ => "another mod loader",
    }
}

fn wrong_loader(id: &str) -> Error {
    Error::Config(format!(
        "This pack is made for {}. Glint runs Fabric packs only.",
        loader_name(id)
    ))
}

/// A file the pack wants, and where it goes.
struct Planned {
    title: String,
    url: String,
    /// Inside the game directory.
    relative: PathBuf,
    sha1: Option<String>,
    size: u64,
    /// What to remember about it, for files whose origin is known.
    tracked: Option<(Kind, InstalledMod)>,
}

/// Everything worked out about a pack before its instance is made.
struct Plan {
    name: String,
    version: String,
    mc_version: String,
    loader_version: String,
    files: Vec<Planned>,
    manual: Vec<ManualDownload>,
    failed: Vec<Failure>,
    /// Folders in the zip to copy over the game directory, in order.
    overrides: Vec<String>,
}

pub(super) fn allowed_url(url: &str) -> bool {
    reqwest::Url::parse(url).is_ok_and(|url| {
        url.scheme() == "https"
            && url
                .host_str()
                .is_some_and(|host| ALLOWED_HOSTS.contains(&host))
    })
}

fn plan_modrinth(index: MrIndex) -> Result<Plan> {
    if index.game != "minecraft" {
        return Err(not_a_pack());
    }
    for other in ["forge", "neoforge", "quilt-loader"] {
        if index.dependencies.contains_key(other) {
            return Err(wrong_loader(other));
        }
    }
    let loader_version = index
        .dependencies
        .get("fabric-loader")
        .cloned()
        .ok_or_else(|| Error::Config("This pack isn't made for Fabric.".into()))?;
    let mc_version = index
        .dependencies
        .get("minecraft")
        .cloned()
        .ok_or_else(not_a_pack)?;

    let mut plan = Plan {
        name: index.name,
        version: index.version_id,
        mc_version,
        loader_version,
        files: Vec::new(),
        manual: Vec::new(),
        failed: Vec::new(),
        // The client's own overrides go last, so they win.
        overrides: vec!["overrides".into(), "client-overrides".into()],
    };
    for file in index.files {
        // Server-only files have no business in a client.
        if file
            .env
            .as_ref()
            .is_some_and(|env| env.client == "unsupported")
        {
            continue;
        }
        let relative = safe_relative(&file.path)?;
        let title = relative
            .file_name()
            .map(|name| name.to_string_lossy().into_owned())
            .unwrap_or_default();
        match file.downloads.iter().find(|url| allowed_url(url)) {
            Some(url) => plan.files.push(Planned {
                title,
                url: url.clone(),
                relative,
                sha1: file.hashes.get("sha1").cloned(),
                size: file.file_size,
                tracked: None,
            }),
            None => plan.failed.push(Failure {
                project: title,
                message: "The pack gives no download link Glint is allowed to use for it.".into(),
            }),
        }
    }
    Ok(plan)
}

/// The Fabric Loader version a CurseForge pack asks for; an error if it is made for
/// another loader.
fn curseforge_loader(manifest: &CfManifest) -> Result<String> {
    let loader = manifest
        .minecraft
        .mod_loaders
        .iter()
        .find(|l| l.primary)
        .or(manifest.minecraft.mod_loaders.first())
        .ok_or_else(|| Error::Config("This pack isn't made for Fabric.".into()))?;
    match loader.id.strip_prefix(&format!("{LOADER}-")) {
        Some(version) => Ok(version.to_string()),
        None => Err(wrong_loader(
            loader.id.split('-').next().unwrap_or_default(),
        )),
    }
}

/// A pack file on disk, as shown before it is installed.
#[derive(Debug, Serialize)]
pub struct PackFile {
    pub name: String,
    pub version: String,
    pub mc_version: String,
    pub loader_version: String,
    /// How many files it lists to download.
    pub files: usize,
    /// Which site's format it is in.
    pub format: Source,
}

/// Look inside a pack file without installing it. Refuses what `install_file` would,
/// as far as can be told without asking a site.
pub async fn inspect_file(archive: &Path) -> Result<PackFile> {
    let archive = archive.to_owned();
    let manifest = tokio::task::spawn_blocking(move || read_manifest(&archive))
        .await
        .map_err(|e| Error::Other(e.to_string()))??;
    Ok(match manifest {
        Manifest::Modrinth(index) => {
            let plan = plan_modrinth(index)?;
            PackFile {
                name: plan.name,
                version: plan.version,
                mc_version: plan.mc_version,
                loader_version: plan.loader_version,
                files: plan.files.len(),
                format: Source::Modrinth,
            }
        }
        Manifest::Curseforge(manifest) => PackFile {
            loader_version: curseforge_loader(&manifest)?,
            name: manifest.name,
            version: manifest.version,
            mc_version: manifest.minecraft.version,
            files: manifest.files.len(),
            format: Source::Curseforge,
        },
    })
}

async fn plan_curseforge(ctx: &Context<'_>, manifest: CfManifest) -> Result<Plan> {
    let loader_version = curseforge_loader(&manifest)?;
    let overrides = manifest.overrides.as_deref().unwrap_or("overrides");
    safe_relative(overrides)?;

    let mut plan = Plan {
        name: manifest.name,
        version: manifest.version,
        mc_version: manifest.minecraft.version,
        loader_version,
        files: Vec::new(),
        manual: Vec::new(),
        failed: Vec::new(),
        overrides: vec![overrides.to_string()],
    };
    if manifest.files.is_empty() {
        return Ok(plan);
    }

    let curseforge = ctx.curseforge()?;
    let file_ids: Vec<u64> = manifest.files.iter().map(|f| f.file_id).collect();
    let mut project_ids: Vec<u64> = manifest.files.iter().map(|f| f.project_id).collect();
    project_ids.sort_unstable();
    project_ids.dedup();
    let (files, projects) = tokio::try_join!(
        curseforge.files_by_ids(&file_ids),
        curseforge.projects_with_kind(&project_ids)
    )?;
    let files: HashMap<String, ModFile> = files
        .into_iter()
        .map(|file| (file.version_id.clone(), file))
        .collect();
    let projects: HashMap<String, _> = projects
        .into_iter()
        .map(|(info, kind)| (info.project_id.clone(), (info, kind)))
        .collect();

    // Files CurseForge won't hand out, looked up on Modrinth by their hash. Best
    // effort: if Modrinth can't be asked, they are simply left for the user.
    let blocked: Vec<String> = files
        .values()
        .filter(|file| file.url.is_none())
        .filter_map(|file| file.sha1.clone())
        .collect();
    let mirrors = modrinth::identify(ctx.client, &blocked)
        .await
        .unwrap_or_default();

    for wanted in manifest.files {
        let project = projects.get(&wanted.project_id.to_string());
        let title = project.map(|(info, _)| info.title.clone());
        let Some(file) = files.get(&wanted.file_id.to_string()) else {
            plan.failed.push(Failure {
                project: title.unwrap_or_else(|| format!("CurseForge file {}", wanted.file_id)),
                message: "CurseForge no longer has this file.".into(),
            });
            continue;
        };
        let title = title.unwrap_or_else(|| file.filename.clone());
        // The site says what a project is; failing that, the file name does.
        let kind = project.and_then(|(_, kind)| *kind).unwrap_or_else(|| {
            if file.filename.to_ascii_lowercase().ends_with(".jar") {
                Kind::Mods
            } else {
                Kind::ResourcePacks
            }
        });
        let filename = match index::safe_filename(kind, &file.filename) {
            Ok(filename) => filename,
            Err(error) => {
                plan.failed.push(Failure {
                    project: title,
                    message: error.to_string(),
                });
                continue;
            }
        };
        let page_url = project.map_or_else(
            || format!("https://www.curseforge.com/projects/{}", wanted.project_id),
            |(info, _)| info.page_url.clone(),
        );
        let Some(url) = file.url.clone() else {
            // The author keeps CurseForge downloads to the site. The very same file is
            // often on Modrinth too, which hands it out freely.
            let mirror = file
                .sha1
                .as_ref()
                .and_then(|sha1| mirrors.get(sha1))
                .and_then(|mirror| mirror.url.clone());
            match mirror {
                Some(url) => plan.files.push(Planned {
                    title,
                    url,
                    relative: Path::new(kind.dir_name()).join(&filename),
                    sha1: file.sha1.clone(),
                    size: file.size,
                    // Left for the Mods tab to recognize as Modrinth's, by its hash.
                    tracked: None,
                }),
                None => plan.manual.push(ManualDownload { title, page_url }),
            }
            continue;
        };
        plan.files.push(Planned {
            title: title.clone(),
            url,
            relative: Path::new(kind.dir_name()).join(&filename),
            sha1: file.sha1.clone(),
            size: file.size,
            tracked: Some((
                kind,
                InstalledMod {
                    filename,
                    enabled: true,
                    title,
                    version_name: file.version_name.clone(),
                    source: Some(Source::Curseforge),
                    project_id: Some(file.project_id.clone()),
                    slug: project.map(|(info, _)| info.slug.clone()),
                    version_id: Some(file.version_id.clone()),
                    icon_url: project.and_then(|(info, _)| info.icon_url.clone()),
                    page_url: Some(page_url),
                    sha1: file.sha1.clone(),
                    published: Some(file.published.clone()),
                    size: file.size,
                },
            )),
        });
    }
    Ok(plan)
}

/// Copy the pack's override folders over the game directory.
fn extract_overrides(archive: &Path, folders: &[String], game_dir: &Path) -> Result<()> {
    let bad = |e: zip::result::ZipError| Error::Other(format!("the pack file is damaged: {e}"));
    let mut zip = zip::ZipArchive::new(std::fs::File::open(archive)?).map_err(bad)?;
    for folder in folders {
        for index in 0..zip.len() {
            let mut entry = zip.by_index(index).map_err(bad)?;
            // `enclosed_name` is None for a name that would escape the folder.
            let Some(relative) = entry
                .enclosed_name()
                .and_then(|path| path.strip_prefix(folder).ok().map(Path::to_owned))
                .filter(|relative| !relative.as_os_str().is_empty())
            else {
                continue;
            };
            let out = game_dir.join(relative);
            if entry.is_dir() {
                std::fs::create_dir_all(&out)?;
                continue;
            }
            if let Some(parent) = out.parent() {
                std::fs::create_dir_all(parent)?;
            }
            std::io::copy(&mut entry, &mut std::fs::File::create(&out)?)?;
        }
    }
    Ok(())
}

/// Put the pack's contents into its new instance. Files that fail are reported, not
/// fatal: a pack of two hundred mods shouldn't be lost to one dead link.
async fn fill(
    ctx: &Context<'_>,
    archive: &Path,
    instance: &Instance,
    plan: Plan,
    progress: &ProgressFn,
) -> Result<InstallReport> {
    let game_dir = ctx.paths.instance_game_dir(&instance.id);
    progress(Progress {
        stage: "overrides",
        done: 0,
        total: 0,
    });
    {
        let (archive, folders, game_dir) =
            (archive.to_owned(), plan.overrides.clone(), game_dir.clone());
        tokio::task::spawn_blocking(move || extract_overrides(&archive, &folders, &game_dir))
            .await
            .map_err(|e| Error::Other(e.to_string()))??;
    }

    let total = plan.files.len() as u64;
    let report = |done: u64| {
        progress(Progress {
            stage: "files",
            done,
            total,
        })
    };
    report(0);
    let client = ctx.client;
    let mut results = futures::stream::iter(plan.files.into_iter().map(|file| {
        let download = Download {
            url: file.url.clone(),
            path: game_dir.join(&file.relative),
            hash: file.sha1.clone().map(Hash::Sha1),
            size: Some(file.size).filter(|size| *size > 0),
        };
        async move {
            let result = download::fetch(client, &download).await;
            (file, result)
        }
    }))
    .buffer_unordered(ctx.concurrency.max(1));

    let mut failed = plan.failed;
    let mut tracked: HashMap<Kind, Vec<InstalledMod>> = HashMap::new();
    let mut installed = 0;
    let mut done = 0;
    while let Some((file, result)) = results.next().await {
        done += 1;
        report(done);
        match result {
            Ok(()) => {
                installed += 1;
                if let Some((kind, entry)) = file.tracked {
                    tracked.entry(kind).or_default().push(entry);
                }
            }
            Err(error) => failed.push(Failure {
                project: file.title,
                message: error.to_string(),
            }),
        }
    }
    for (kind, entries) in tracked {
        index::save(ctx.paths, &instance.id, kind, &entries).await?;
    }
    Ok(InstallReport {
        instance: instance.clone(),
        installed,
        manual: plan.manual,
        failed,
    })
}

/// Make an instance from a pack file on disk. `origin` says where the file came from,
/// when it came from a site; `name` is the instance's name, the pack's own when empty.
pub async fn install_file(
    ctx: &Context<'_>,
    archive: &Path,
    origin: Option<PackOrigin>,
    name: Option<&str>,
    glint_mod: bool,
    progress: &ProgressFn,
) -> Result<InstallReport> {
    let manifest = {
        let archive = archive.to_owned();
        tokio::task::spawn_blocking(move || read_manifest(&archive))
            .await
            .map_err(|e| Error::Other(e.to_string()))??
    };
    // Everything that can refuse the pack happens before an instance exists.
    let plan = match manifest {
        Manifest::Modrinth(index) => plan_modrinth(index)?,
        Manifest::Curseforge(manifest) => plan_curseforge(ctx, manifest).await?,
    };

    let name = [name, Some(plan.name.as_str())]
        .into_iter()
        .flatten()
        .map(str::trim)
        .find(|name| !name.is_empty())
        .or(origin.as_ref().map(|o| o.title.as_str()))
        .unwrap_or("Modpack")
        .to_string();
    let new = NewInstance {
        name: name.clone(),
        preset: None,
        mc_version: plan.mc_version.clone(),
        loader_version: plan.loader_version.clone(),
        glint_mod,
    };
    let mut instance = instance::create(ctx.paths, new, ctx.total_memory_mb).await?;
    instance.memory_mb = system::fit_memory(PACK_MEMORY_MB, ctx.total_memory_mb);
    instance.modpack = Some(match origin {
        Some(origin) => origin,
        None => PackOrigin {
            source: None,
            project_id: None,
            version_id: None,
            title: if plan.name.trim().is_empty() {
                name
            } else {
                plan.name.clone()
            },
            version_name: plan.version.clone(),
        },
    });
    instance::save(ctx.paths, &instance).await?;

    match fill(ctx, archive, &instance, plan, progress).await {
        Ok(report) => Ok(report),
        Err(error) => {
            // Half a pack is worse than none.
            let _ = instance::delete(ctx.paths, &instance.id).await;
            Err(error)
        }
    }
}

/// Download a pack from its site and make an instance from it.
pub async fn install(
    ctx: &Context<'_>,
    request: &InstallRequest,
    progress: &ProgressFn,
) -> Result<InstallReport> {
    let file = pack_files(ctx, request.source, &request.project)
        .await?
        .into_iter()
        .find(|file| file.version_id == request.version_id)
        .ok_or_else(|| Error::NotFound("that version of the pack".into()))?;
    let url = file.url.clone().ok_or_else(|| {
        Error::Config(
            "This pack's author only allows it to be downloaded from its own page.".into(),
        )
    })?;

    progress(Progress {
        stage: "pack",
        done: 0,
        total: 0,
    });
    let dir = ctx.paths.meta_dir().join("packs");
    let archive = dir.join(format!("{}.pack", crate::fs_util::now_unix()));
    let download = Download {
        url,
        path: archive.clone(),
        hash: file.sha1.clone().map(Hash::Sha1),
        size: Some(file.size).filter(|size| *size > 0),
    };
    download::fetch(ctx.client, &download).await?;

    let origin = PackOrigin {
        source: Some(request.source),
        project_id: Some(file.project_id.clone()),
        version_id: Some(file.version_id.clone()),
        title: request.title.clone(),
        version_name: file.version_name.clone(),
    };
    let result = install_file(
        ctx,
        &archive,
        Some(origin),
        request.name.as_deref(),
        request.glint_mod,
        progress,
    )
    .await;
    let _ = tokio::fs::remove_file(&archive).await;
    result
}

#[cfg(test)]
mod tests {
    use std::io::Write;

    use super::*;

    fn index(json: &str) -> MrIndex {
        serde_json::from_str(json).unwrap()
    }

    const FABRIC_PACK: &str = r#"{
        "formatVersion": 1, "game": "minecraft", "versionId": "1.2.0", "name": "Test Pack",
        "files": [
            {"path": "mods/sodium.jar", "hashes": {"sha1": "abc"}, "fileSize": 10,
             "downloads": ["https://cdn.modrinth.com/data/x/sodium.jar"]},
            {"path": "mods/server-only.jar", "env": {"client": "unsupported", "server": "required"},
             "downloads": ["https://cdn.modrinth.com/data/x/server.jar"]},
            {"path": "mods/elsewhere.jar", "downloads": ["https://example.com/elsewhere.jar"]}
        ],
        "dependencies": {"minecraft": "26.3", "fabric-loader": "0.20.1"}
    }"#;

    #[test]
    fn plans_a_modrinth_pack() {
        let plan = plan_modrinth(index(FABRIC_PACK)).unwrap();
        assert_eq!(
            (plan.name.as_str(), plan.version.as_str()),
            ("Test Pack", "1.2.0")
        );
        assert_eq!(
            (plan.mc_version.as_str(), plan.loader_version.as_str()),
            ("26.3", "0.20.1")
        );
        // The server-only file is left out, and the link to an unknown host isn't used.
        assert_eq!(plan.files.len(), 1);
        assert_eq!(plan.files[0].relative, Path::new("mods").join("sodium.jar"));
        assert_eq!(plan.files[0].sha1.as_deref(), Some("abc"));
        assert_eq!(plan.failed.len(), 1);
        assert_eq!(plan.failed[0].project, "elsewhere.jar");
    }

    #[test]
    fn refuses_other_loaders_and_unsafe_paths() {
        let forge = FABRIC_PACK.replace("fabric-loader", "forge");
        let error = plan_modrinth(index(&forge)).err().unwrap().to_string();
        assert!(error.contains("Forge") && error.contains("Fabric packs only"));
        let vanilla = FABRIC_PACK.replace(r#", "fabric-loader": "0.20.1""#, "");
        assert!(plan_modrinth(index(&vanilla)).is_err());

        for path in [
            "../outside.jar",
            "/etc/passwd",
            "C:/x.jar",
            "mods\\x.jar",
            "mods//x.jar",
        ] {
            assert!(safe_relative(path).is_err(), "{path}");
            let pack = FABRIC_PACK.replace("mods/sodium.jar", &path.replace('\\', "\\\\"));
            assert!(plan_modrinth(index(&pack)).is_err(), "{path}");
        }
        assert_eq!(
            safe_relative("config/a/b.toml").unwrap(),
            Path::new("config").join("a").join("b.toml")
        );
    }

    #[test]
    fn only_listed_hosts_over_https() {
        assert!(allowed_url("https://cdn.modrinth.com/data/a/b.jar"));
        assert!(allowed_url(
            "https://github.com/a/b/releases/download/1/b.jar"
        ));
        assert!(!allowed_url("http://cdn.modrinth.com/data/a/b.jar"));
        assert!(!allowed_url("https://cdn.modrinth.com.evil.example/b.jar"));
        assert!(!allowed_url("not a url"));
    }

    #[test]
    fn curseforge_versions_are_told_from_loaders() {
        assert_eq!(
            minecraft_versions(vec!["Fabric".into(), "26.3".into(), "Client".into()]),
            ["26.3"]
        );
    }

    fn write_zip(path: &Path, entries: &[(&str, &str)]) {
        let mut zip = zip::ZipWriter::new(std::fs::File::create(path).unwrap());
        let options = zip::write::SimpleFileOptions::default()
            .compression_method(zip::CompressionMethod::Stored);
        for (name, contents) in entries {
            zip.start_file(*name, options).unwrap();
            zip.write_all(contents.as_bytes()).unwrap();
        }
        zip.finish().unwrap();
    }

    fn context<'a>(client: &'a reqwest::Client, paths: &'a Paths) -> Context<'a> {
        Context {
            client,
            paths,
            curseforge_key: None,
            total_memory_mb: 16384,
            concurrency: 4,
        }
    }

    #[tokio::test]
    async fn installs_a_pack_file_with_overrides() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path().join("data"));
        let pack = dir.path().join("pack.mrpack");
        write_zip(
            &pack,
            &[
                (
                    "modrinth.index.json",
                    r#"{"formatVersion":1,"game":"minecraft","versionId":"2.0","name":"Cozy",
                        "files":[],"dependencies":{"minecraft":"26.3","fabric-loader":"0.20.1"}}"#,
                ),
                ("overrides/options.txt", "fov:0.5"),
                ("overrides/config/a.toml", "from overrides"),
                ("client-overrides/config/a.toml", "from client overrides"),
                ("unrelated.txt", "ignored"),
            ],
        );
        let client = reqwest::Client::new();
        let report = install_file(
            &context(&client, &paths),
            &pack,
            None,
            Some("  "),
            true,
            &download::no_progress(),
        )
        .await
        .unwrap();

        let instance = report.instance;
        assert_eq!(instance.name, "Cozy");
        assert_eq!(
            (
                instance.mc_version.as_str(),
                instance.loader_version.as_str()
            ),
            ("26.3", "0.20.1")
        );
        assert_eq!(instance.memory_mb, 6144);
        let origin = instance.modpack.clone().unwrap();
        assert_eq!(
            (origin.title.as_str(), origin.version_name.as_str()),
            ("Cozy", "2.0")
        );
        let game = paths.instance_game_dir(&instance.id);
        assert_eq!(
            std::fs::read_to_string(game.join("options.txt")).unwrap(),
            "fov:0.5"
        );
        assert_eq!(
            std::fs::read_to_string(game.join("config/a.toml")).unwrap(),
            "from client overrides"
        );
        assert!(!game.join("unrelated.txt").exists());
        // What was saved is what comes back.
        assert_eq!(
            instance::get(&paths, &instance.id).await.unwrap().modpack,
            Some(origin)
        );
    }

    #[tokio::test]
    async fn a_refused_pack_leaves_no_instance() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path().join("data"));
        let client = reqwest::Client::new();
        let ctx = context(&client, &paths);

        let forge = dir.path().join("forge.zip");
        write_zip(
            &forge,
            &[(
                "manifest.json",
                r#"{"manifestType":"minecraftModpack","name":"Forge Pack","version":"1",
                    "minecraft":{"version":"1.20.1","modLoaders":[{"id":"forge-47.2.0","primary":true}]},
                    "files":[{"projectID":1,"fileID":2,"required":true}],"overrides":"overrides"}"#,
            )],
        );
        let error = install_file(&ctx, &forge, None, None, true, &download::no_progress())
            .await
            .err()
            .unwrap()
            .to_string();
        assert!(error.contains("Forge"), "{error}");

        let not_a_pack = dir.path().join("photos.zip");
        write_zip(&not_a_pack, &[("cat.txt", "meow")]);
        assert!(
            install_file(
                &ctx,
                &not_a_pack,
                None,
                None,
                true,
                &download::no_progress()
            )
            .await
            .is_err()
        );
        assert!(instance::list(&paths).await.unwrap().is_empty());

        // A CurseForge pack with nothing to look up needs no API key.
        let fabric = dir.path().join("fabric.zip");
        write_zip(
            &fabric,
            &[
                (
                    "manifest.json",
                    r#"{"manifestType":"minecraftModpack","name":"Tiny","version":"3",
                        "minecraft":{"version":"26.3","modLoaders":[{"id":"fabric-0.20.1","primary":true}]},
                        "files":[],"overrides":"stuff"}"#,
                ),
                ("stuff/servers.dat", "x"),
            ],
        );
        let report = install_file(
            &ctx,
            &fabric,
            None,
            Some("Mine"),
            false,
            &download::no_progress(),
        )
        .await
        .unwrap();
        assert_eq!(report.instance.name, "Mine");
        assert_eq!(report.instance.loader_version, "0.20.1");
        assert!(!report.instance.glint_mod);
        assert!(
            paths
                .instance_game_dir(&report.instance.id)
                .join("servers.dat")
                .is_file()
        );
    }
}
