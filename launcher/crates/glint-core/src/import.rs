//! Instances brought over from other launchers.
//!
//! Each launcher keeps an instance as a game directory plus a note of which Minecraft
//! version and mod loader it runs. Importing reads that note, makes a Glint instance
//! for the same version, and copies the game directory across. Nothing is changed in
//! the other launcher.
//!
//! Glint runs Fabric: an instance for another loader is listed, so the user can see
//! why it isn't offered, but can't be imported. A vanilla instance can: it gets
//! Fabric, which runs the same worlds and settings.

use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::{
    Error, Result,
    download::{Progress, ProgressFn},
    instance::{self, NewInstance},
    meta::{
        fabric,
        mojang::{self, VersionManifest},
    },
    mods::modpack::{Context, InstallReport},
    paths::Paths,
    system,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Launcher {
    Prism,
    Multimc,
    Modrinth,
    Curseforge,
    /// The official launcher.
    Minecraft,
}

/// An instance found in another launcher, as shown to the user.
#[derive(Debug, Clone, Serialize)]
pub struct Found {
    pub launcher: Launcher,
    pub name: String,
    /// What to hand back to import it: the instance's folder, or for the official
    /// launcher its `.minecraft` folder.
    pub path: String,
    /// The official launcher keeps several profiles in one folder; this says which.
    pub profile: Option<String>,
    pub mc_version: Option<String>,
    /// `fabric`, `vanilla`, or the name of a loader Glint doesn't run.
    pub loader: String,
    pub loader_version: Option<String>,
    pub mods: usize,
    pub worlds: usize,
    /// Why it can't be imported, when it can't.
    pub blocked: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct ImportRequest {
    pub path: String,
    #[serde(default)]
    pub profile: Option<String>,
    /// The instance's name; the one it has in its launcher when empty.
    #[serde(default)]
    pub name: Option<String>,
    pub glint_mod: bool,
    /// Whether to bring its worlds, which can be large.
    pub worlds: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum Loader {
    /// With its version, when the launcher says which.
    Fabric(Option<String>),
    Vanilla,
    /// Named as the user knows it: "Forge".
    Other(&'static str),
}

/// An instance as its launcher describes it, before any of it is checked.
#[derive(Debug, Clone)]
struct Candidate {
    launcher: Launcher,
    name: String,
    path: PathBuf,
    profile: Option<String>,
    game_dir: PathBuf,
    /// A version id, or the official launcher's `latest-release` / `latest-snapshot`.
    mc_version: String,
    loader: Loader,
}

/// Top-level names in a game directory that are never worth bringing: logs, caches,
/// and what a launcher keeps for itself.
const SKIPPED: &[&str] = &[
    "logs",
    "crash-reports",
    "screenshots",
    "backups",
    "downloads",
    "debug",
    "cache",
    ".cache",
    ".fabric",
    ".mixin.out",
    ".curseclient",
    "minecraftinstance.json",
    "profileimage",
    "usercache.json",
    "usernamecache.json",
    "realms_persistence.json",
    "command_history.txt",
];

/// The official launcher's folder holds the launcher itself, every version and often
/// other clients. From there only what is known to be the game's is taken.
const MINECRAFT_KEPT: &[&str] = &[
    "mods",
    "config",
    "resourcepacks",
    "shaderpacks",
    "saves",
    "schematics",
    "options.txt",
    "optionsof.txt",
    "optionsshaders.txt",
    "servers.dat",
];

/// Which parts of a game directory to bring.
#[derive(Debug, Clone, Copy)]
struct Take {
    /// Only what is known to be the game's, for the official launcher's folder.
    allowlist: bool,
    worlds: bool,
    /// Off for a vanilla instance: mods lying in its folder weren't being loaded, and
    /// are as likely as not made for another version.
    mods: bool,
}

fn wanted(name: &str, take: Take) -> bool {
    let name = name.to_ascii_lowercase();
    if (name == "saves" && !take.worlds) || (name == "mods" && !take.mods) {
        return false;
    }
    if take.allowlist {
        MINECRAFT_KEPT.contains(&name.as_str())
    } else {
        !SKIPPED.contains(&name.as_str()) && !name.ends_with(".log")
    }
}

/// Copy a folder, counting files. Links are left behind, and so is the lock file a
/// running game holds on a world.
fn copy_tree(from: &Path, to: &Path, copied: &mut usize) -> std::io::Result<()> {
    std::fs::create_dir_all(to)?;
    for entry in std::fs::read_dir(from)? {
        let entry = entry?;
        let kind = entry.file_type()?;
        let target = to.join(entry.file_name());
        if kind.is_dir() {
            copy_tree(&entry.path(), &target, copied)?;
        } else if kind.is_file() && entry.file_name() != "session.lock" {
            std::fs::copy(entry.path(), target)?;
            *copied += 1;
        }
    }
    Ok(())
}

fn copy_game_dir(from: &Path, to: &Path, take: Take) -> std::io::Result<usize> {
    let mut copied = 0;
    std::fs::create_dir_all(to)?;
    for entry in std::fs::read_dir(from)? {
        let entry = entry?;
        let Ok(name) = entry.file_name().into_string() else {
            continue;
        };
        if !wanted(&name, take) {
            continue;
        }
        let kind = entry.file_type()?;
        if kind.is_dir() {
            copy_tree(&entry.path(), &to.join(&name), &mut copied)?;
        } else if kind.is_file() {
            std::fs::copy(entry.path(), to.join(&name))?;
            copied += 1;
        }
    }
    Ok(copied)
}

fn count(dir: &Path, counts: impl Fn(&std::fs::DirEntry) -> bool) -> usize {
    std::fs::read_dir(dir)
        .map(|entries| entries.flatten().filter(|e| counts(e)).count())
        .unwrap_or(0)
}

// ------------------------------------------------------------ Prism and MultiMC

#[derive(Deserialize)]
struct MmcPack {
    #[serde(default)]
    components: Vec<MmcComponent>,
}

#[derive(Deserialize)]
struct MmcComponent {
    uid: String,
    #[serde(default)]
    version: Option<String>,
}

/// `name=` from an `instance.cfg`, which is an ini file Qt writes.
fn mmc_name(cfg: &str) -> Option<String> {
    cfg.lines()
        .find_map(|line| line.strip_prefix("name="))
        .map(|name| name.trim().trim_matches('"').to_string())
        .filter(|name| !name.is_empty())
}

fn read_mmc_instance(dir: &Path) -> Option<Candidate> {
    let cfg = std::fs::read_to_string(dir.join("instance.cfg")).ok()?;
    let pack: MmcPack =
        serde_json::from_slice(&std::fs::read(dir.join("mmc-pack.json")).ok()?).ok()?;
    let version = |uid: &str| {
        pack.components
            .iter()
            .find(|c| c.uid == uid)
            .map(|c| c.version.clone())
    };
    let mc_version = version("net.minecraft")??;
    let loader = if let Some(fabric) = version("net.fabricmc.fabric-loader") {
        Loader::Fabric(fabric)
    } else if version("net.neoforged").is_some() {
        Loader::Other("NeoForge")
    } else if version("net.minecraftforge").is_some() {
        Loader::Other("Forge")
    } else if version("org.quiltmc.quilt-loader").is_some() {
        Loader::Other("Quilt")
    } else {
        Loader::Vanilla
    };
    let game_dir = [".minecraft", "minecraft"]
        .into_iter()
        .map(|name| dir.join(name))
        .find(|path| path.is_dir())?;
    // The launcher's own folder is two up: `<launcher>/instances/<this>`.
    let multimc = dir
        .parent()
        .and_then(Path::parent)
        .is_some_and(|root| root.join("multimc.cfg").is_file());
    Some(Candidate {
        launcher: if multimc {
            Launcher::Multimc
        } else {
            Launcher::Prism
        },
        name: mmc_name(&cfg)
            .unwrap_or_else(|| dir.file_name().unwrap_or_default().to_string_lossy().into()),
        path: dir.to_owned(),
        profile: None,
        game_dir,
        mc_version,
        loader,
    })
}

// ------------------------------------------------------------------- CurseForge

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CfInstance {
    #[serde(default)]
    name: String,
    game_version: String,
    #[serde(default)]
    base_mod_loader: Option<CfModLoader>,
}

#[derive(Deserialize)]
struct CfModLoader {
    name: String,
}

/// CurseForge names a loader `fabric-0.16.9-1.21.1` or `forge-47.2.0`.
fn curseforge_loader(name: &str) -> Loader {
    let mut parts = name.split('-');
    match parts.next().unwrap_or_default() {
        "fabric" => Loader::Fabric(parts.next().map(str::to_string)),
        "forge" => Loader::Other("Forge"),
        "neoforge" => Loader::Other("NeoForge"),
        "quilt" => Loader::Other("Quilt"),
        _ => Loader::Other("another mod loader"),
    }
}

fn read_curseforge_instance(dir: &Path) -> Option<Candidate> {
    let instance: CfInstance =
        serde_json::from_slice(&std::fs::read(dir.join("minecraftinstance.json")).ok()?).ok()?;
    Some(Candidate {
        launcher: Launcher::Curseforge,
        name: if instance.name.trim().is_empty() {
            dir.file_name().unwrap_or_default().to_string_lossy().into()
        } else {
            instance.name
        },
        path: dir.to_owned(),
        profile: None,
        game_dir: dir.to_owned(),
        mc_version: instance.game_version,
        loader: instance
            .base_mod_loader
            .map_or(Loader::Vanilla, |loader| curseforge_loader(&loader.name)),
    })
}

/// Every instance in a folder of instances, whichever of the two layouts each has.
fn scan_instances_dir(dir: &Path) -> Vec<Candidate> {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return Vec::new();
    };
    entries
        .flatten()
        .filter(|entry| entry.file_type().is_ok_and(|kind| kind.is_dir()))
        .filter_map(|entry| {
            let dir = entry.path();
            read_mmc_instance(&dir).or_else(|| read_curseforge_instance(&dir))
        })
        .collect()
}

// ----------------------------------------------------------------- Modrinth App

/// The Modrinth App keeps its profiles in a SQLite database beside their folders.
fn scan_modrinth_root(root: &Path) -> Vec<Candidate> {
    let read = || -> rusqlite::Result<Vec<Candidate>> {
        let db = rusqlite::Connection::open_with_flags(
            root.join("app.db"),
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
        )?;
        let mut query = db.prepare(
            "SELECT path, name, game_version, mod_loader, mod_loader_version FROM profiles",
        )?;
        let rows = query.query_map([], |row| {
            Ok((
                row.get::<_, String>(0)?,
                row.get::<_, String>(1)?,
                row.get::<_, String>(2)?,
                row.get::<_, String>(3)?,
                row.get::<_, Option<String>>(4)?,
            ))
        })?;
        let mut found = Vec::new();
        for row in rows {
            let (path, name, mc_version, loader, loader_version) = row?;
            // The path is a folder name; anything else isn't one of its profiles.
            let Ok(game_dir) = crate::fs_util::child(&root.join("profiles"), &path) else {
                continue;
            };
            if !game_dir.is_dir() {
                continue;
            }
            found.push(Candidate {
                launcher: Launcher::Modrinth,
                name,
                path: game_dir.clone(),
                profile: None,
                game_dir,
                mc_version,
                loader: match loader.as_str() {
                    "fabric" => Loader::Fabric(loader_version),
                    "vanilla" => Loader::Vanilla,
                    "forge" => Loader::Other("Forge"),
                    "neoforge" => Loader::Other("NeoForge"),
                    "quilt" => Loader::Other("Quilt"),
                    _ => Loader::Other("another mod loader"),
                },
            });
        }
        Ok(found)
    };
    read().unwrap_or_default()
}

// ------------------------------------------------------------ official launcher

#[derive(Deserialize)]
struct LauncherProfiles {
    #[serde(default)]
    profiles: std::collections::BTreeMap<String, LauncherProfile>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct LauncherProfile {
    #[serde(default)]
    name: String,
    #[serde(default)]
    last_version_id: String,
    #[serde(default)]
    game_dir: Option<String>,
}

/// What a version id of the official launcher runs: `fabric-loader-0.18.4-1.21.11`,
/// `1.21.1-forge-52.0.21`, or a plain `1.21.4`.
fn minecraft_version_id(id: &str) -> (String, Loader) {
    if let Some(rest) = id.strip_prefix("fabric-loader-")
        && let Some((loader, mc_version)) = rest.split_once('-')
    {
        return (
            mc_version.to_string(),
            Loader::Fabric(Some(loader.to_string())),
        );
    }
    let lower = id.to_ascii_lowercase();
    for (marker, name) in [
        ("neoforge", "NeoForge"),
        ("forge", "Forge"),
        ("quilt", "Quilt"),
        ("optifine", "OptiFine"),
    ] {
        if lower.contains(marker) {
            let mc_version = id.split('-').next().unwrap_or(id);
            return (mc_version.to_string(), Loader::Other(name));
        }
    }
    (id.to_string(), Loader::Vanilla)
}

fn scan_minecraft_root(root: &Path) -> Vec<Candidate> {
    let Some(file) = std::fs::read(root.join("launcher_profiles.json"))
        .ok()
        .and_then(|bytes| serde_json::from_slice::<LauncherProfiles>(&bytes).ok())
    else {
        return Vec::new();
    };
    file.profiles
        .into_iter()
        .filter_map(|(key, profile)| {
            let game_dir = profile
                .game_dir
                .as_deref()
                .filter(|dir| !dir.trim().is_empty())
                .map_or_else(|| root.to_owned(), PathBuf::from);
            if !game_dir.is_dir() || profile.last_version_id.is_empty() {
                return None;
            }
            let (mc_version, loader) = minecraft_version_id(&profile.last_version_id);
            let name = match (profile.name.trim(), profile.last_version_id.as_str()) {
                ("", "latest-release") => "Latest release".to_string(),
                ("", "latest-snapshot") => "Latest snapshot".to_string(),
                ("", id) => id.to_string(),
                (name, _) => name.to_string(),
            };
            Some(Candidate {
                launcher: Launcher::Minecraft,
                name,
                path: root.to_owned(),
                profile: Some(key),
                game_dir,
                mc_version,
                loader,
            })
        })
        .collect()
}

// --------------------------------------------------------------------- finding

/// Where each launcher keeps its instances on this machine, if it is installed.
fn system_roots() -> Vec<PathBuf> {
    let var = |name: &str| std::env::var_os(name).map(PathBuf::from);
    let mut roots = Vec::new();
    if cfg!(windows) {
        if let Some(appdata) = var("APPDATA") {
            for name in ["PrismLauncher", "ModrinthApp", ".minecraft"] {
                roots.push(appdata.join(name));
            }
        }
        if let Some(home) = var("USERPROFILE") {
            roots.push(home.join("curseforge").join("minecraft"));
        }
    } else if let Some(home) = var("HOME") {
        if cfg!(target_os = "macos") {
            let support = home.join("Library").join("Application Support");
            for name in ["PrismLauncher", "ModrinthApp", "minecraft"] {
                roots.push(support.join(name));
            }
            roots.push(home.join("Documents").join("curseforge").join("minecraft"));
        } else {
            let share = home.join(".local").join("share");
            for name in ["PrismLauncher", "ModrinthApp"] {
                roots.push(share.join(name));
            }
            roots.push(home.join(".minecraft"));
        }
    }
    roots
}

/// Whatever instances a folder holds: it may be one instance, or the folder of any of
/// the launchers.
fn scan_folder(folder: &Path) -> Vec<Candidate> {
    if let Some(instance) = read_mmc_instance(folder).or_else(|| read_curseforge_instance(folder)) {
        return vec![instance];
    }
    if folder.join("launcher_profiles.json").is_file() {
        return scan_minecraft_root(folder);
    }
    if folder.join("app.db").is_file() {
        return scan_modrinth_root(folder);
    }
    // One profile of the Modrinth App: `<app>/profiles/<this>`.
    if let Some(root) = folder.parent().and_then(Path::parent)
        && root.join("app.db").is_file()
    {
        return scan_modrinth_root(root)
            .into_iter()
            .filter(|candidate| candidate.path == folder)
            .collect();
    }
    let mut found = scan_instances_dir(&folder.join("instances"));
    if found.is_empty() {
        // The folder of instances itself.
        found = scan_instances_dir(folder);
    }
    found
}

impl Candidate {
    /// The Minecraft version it runs, with the official launcher's "latest" resolved.
    fn version(&self, manifest: Option<&VersionManifest>) -> Option<String> {
        match (self.mc_version.as_str(), manifest) {
            ("latest-release", Some(manifest)) => Some(manifest.latest.release.clone()),
            ("latest-snapshot", Some(manifest)) => Some(manifest.latest.snapshot.clone()),
            ("latest-release" | "latest-snapshot", None) => None,
            (version, _) => Some(version.to_string()),
        }
    }

    fn blocked(&self, manifest: Option<&VersionManifest>) -> Option<String> {
        if let Loader::Other(name) = &self.loader {
            return Some(format!("{name} isn't supported"));
        }
        let manifest = manifest?;
        let version = self.version(Some(manifest))?;
        match manifest.find(&version) {
            Ok(entry) if entry.is_supported() => None,
            Ok(_) => Some("Needs Minecraft 1.19 or newer".into()),
            Err(_) => Some("Unknown Minecraft version".into()),
        }
    }

    fn found(&self, manifest: Option<&VersionManifest>) -> Found {
        Found {
            launcher: self.launcher,
            name: self.name.clone(),
            path: self.path.to_string_lossy().into_owned(),
            profile: self.profile.clone(),
            mc_version: self.version(manifest),
            loader: match &self.loader {
                Loader::Fabric(_) => "fabric".into(),
                Loader::Vanilla => "vanilla".into(),
                Loader::Other(name) => (*name).into(),
            },
            loader_version: match &self.loader {
                Loader::Fabric(version) => version.clone(),
                _ => None,
            },
            mods: if self.loader == Loader::Vanilla {
                0
            } else {
                count(&self.game_dir.join("mods"), |entry| {
                    entry
                        .file_name()
                        .to_string_lossy()
                        .to_ascii_lowercase()
                        .ends_with(".jar")
                })
            },
            worlds: count(&self.game_dir.join("saves"), |entry| {
                entry.path().join("level.dat").is_file()
            }),
            blocked: self.blocked(manifest),
        }
    }
}

async fn scan(folders: Vec<PathBuf>) -> Result<Vec<Candidate>> {
    tokio::task::spawn_blocking(move || {
        folders
            .iter()
            .flat_map(|folder| scan_folder(folder))
            .collect()
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))
}

async fn describe(
    client: &reqwest::Client,
    paths: &Paths,
    candidates: Vec<Candidate>,
) -> Result<Vec<Found>> {
    // Without the list of versions (offline), instances are still shown; importing
    // one checks again.
    let manifest = mojang::version_manifest(client, paths).await.ok();
    tokio::task::spawn_blocking(move || {
        let mut found: Vec<Found> = candidates
            .iter()
            .map(|candidate| candidate.found(manifest.as_ref()))
            .collect();
        found.sort_by(|a, b| {
            (a.launcher, a.name.to_lowercase()).cmp(&(b.launcher, b.name.to_lowercase()))
        });
        found
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))
}

/// The instances of every other launcher installed on this machine.
pub async fn detect(client: &reqwest::Client, paths: &Paths) -> Result<Vec<Found>> {
    describe(client, paths, scan(system_roots()).await?).await
}

/// The instances in a folder the user pointed at.
pub async fn inspect(client: &reqwest::Client, paths: &Paths, folder: &Path) -> Result<Vec<Found>> {
    let candidates = scan(vec![folder.to_owned()]).await?;
    if candidates.is_empty() {
        return Err(Error::Config(
            "No instances were found there. Choose an instance's folder, or the folder of Prism Launcher, MultiMC, the Modrinth App, CurseForge or the official launcher."
                .into(),
        ));
    }
    describe(client, paths, candidates).await
}

/// Make a Glint instance from another launcher's, copying its game directory.
pub async fn import(
    ctx: &Context<'_>,
    request: &ImportRequest,
    progress: &ProgressFn,
) -> Result<InstallReport> {
    // Read again from disk rather than trusting what was listed a while ago.
    let folder = PathBuf::from(&request.path);
    let candidate = scan(vec![folder.clone()])
        .await?
        .into_iter()
        .find(|c| c.path == folder && c.profile == request.profile)
        .ok_or_else(|| Error::NotFound("that instance".into()))?;

    let manifest = mojang::version_manifest(ctx.client, ctx.paths).await?;
    if let Some(reason) = candidate.blocked(Some(&manifest)) {
        return Err(Error::Config(reason));
    }
    let mc_version = candidate
        .version(Some(&manifest))
        .ok_or_else(|| Error::NotFound("its Minecraft version".into()))?;
    let loader_version = match &candidate.loader {
        Loader::Fabric(Some(version)) => version.clone(),
        // A vanilla instance gets Fabric, which runs the same worlds and settings.
        _ => {
            let loaders = fabric::loader_versions(ctx.client, ctx.paths, &mc_version).await?;
            fabric::recommended_loader(&loaders)
                .map(|loader| loader.version.clone())
                .ok_or_else(|| {
                    Error::Config(format!("Fabric has no loader for Minecraft {mc_version}."))
                })?
        }
    };

    let name = request
        .name
        .as_deref()
        .map(str::trim)
        .filter(|name| !name.is_empty())
        .unwrap_or(&candidate.name)
        .to_string();
    let new = NewInstance {
        name,
        preset: None,
        mc_version,
        loader_version,
        glint_mod: request.glint_mod,
    };
    let mut instance = instance::create(ctx.paths, new, ctx.total_memory_mb).await?;

    progress(Progress {
        stage: "copy",
        done: 0,
        total: 0,
    });
    let (from, to) = (
        candidate.game_dir.clone(),
        ctx.paths.instance_game_dir(&instance.id),
    );
    let take = Take {
        // The official launcher's own folder is shared with the launcher itself.
        allowlist: candidate.launcher == Launcher::Minecraft,
        worlds: request.worlds,
        mods: candidate.loader != Loader::Vanilla,
    };
    let copied = tokio::task::spawn_blocking(move || copy_game_dir(&from, &to, take))
        .await
        .map_err(|e| Error::Other(e.to_string()))
        .and_then(|copied| copied.map_err(Error::from));
    let copied = match copied {
        Ok(copied) => copied,
        Err(error) => {
            // Half an instance is worse than none.
            let _ = instance::delete(ctx.paths, &instance.id).await;
            return Err(error);
        }
    };

    // A modded instance wants more room than a bare game.
    let mods = count(
        &ctx.paths.instance_game_dir(&instance.id).join("mods"),
        |_| true,
    );
    if mods >= 30 {
        instance.memory_mb = system::fit_memory(6144, ctx.total_memory_mb);
        instance::save(ctx.paths, &instance).await?;
    }
    Ok(InstallReport {
        instance,
        installed: copied,
        manual: Vec::new(),
        failed: Vec::new(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn write(path: &Path, contents: &str) {
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::write(path, contents).unwrap();
    }

    fn mmc_instance(root: &Path, folder: &str, name: &str, components: &str) -> PathBuf {
        let dir = root.join("instances").join(folder);
        write(
            &dir.join("instance.cfg"),
            &format!("[General]\nConfigVersion=1.2\nname={name}\nnotes=\n"),
        );
        write(
            &dir.join("mmc-pack.json"),
            &format!(r#"{{"components":[{components}],"formatVersion":1}}"#),
        );
        std::fs::create_dir_all(dir.join("minecraft")).unwrap();
        dir
    }

    const MC: &str = r#"{"uid":"net.minecraft","version":"1.21.11"}"#;

    #[test]
    fn reads_prism_and_multimc_instances() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path();
        let fabric = mmc_instance(
            root,
            "a",
            "My Pack",
            &format!(r#"{MC},{{"uid":"net.fabricmc.fabric-loader","version":"0.17.3"}}"#),
        );
        mmc_instance(
            root,
            "b",
            "Old Forge",
            &format!(r#"{MC},{{"uid":"net.minecraftforge","version":"47"}}"#),
        );
        mmc_instance(root, "c", "", MC);
        write(&fabric.join("minecraft/mods/sodium.jar"), "x");
        write(&fabric.join("minecraft/mods/notes.txt"), "x");
        write(&fabric.join("minecraft/saves/World/level.dat"), "x");

        let mut found = scan_folder(root);
        found.sort_by(|a, b| a.path.cmp(&b.path));
        assert_eq!(found.len(), 3);
        assert_eq!(found[0].name, "My Pack");
        assert_eq!(found[0].launcher, Launcher::Prism);
        assert_eq!(found[0].loader, Loader::Fabric(Some("0.17.3".into())));
        assert_eq!(found[1].loader, Loader::Other("Forge"));
        // No name in the file: the folder's.
        assert_eq!(
            (found[2].name.as_str(), &found[2].loader),
            ("c", &Loader::Vanilla)
        );

        let shown = found[0].found(None);
        assert_eq!((shown.mods, shown.worlds), (1, 1));
        assert_eq!(shown.blocked, None);
        assert!(found[1].found(None).blocked.unwrap().contains("Forge"));
        write(&root.join("instances/c/minecraft/mods/stray.jar"), "x");
        assert_eq!(found[2].found(None).mods, 0);

        // The same folder is MultiMC's once its config file says so, and one instance
        // can be pointed at directly.
        write(&root.join("multimc.cfg"), "");
        let one = scan_folder(&fabric);
        assert_eq!(one.len(), 1);
        assert_eq!(one[0].launcher, Launcher::Multimc);
    }

    #[test]
    fn reads_curseforge_instances() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("minecraft");
        write(
            &root.join("Instances/Cozy/minecraftinstance.json"),
            r#"{"name":"Cozy","gameVersion":"1.21.1","baseModLoader":{"name":"fabric-0.16.9-1.21.1"}}"#,
        );
        write(
            &root.join("Instances/Heavy/minecraftinstance.json"),
            r#"{"name":"Heavy","gameVersion":"1.20.1","baseModLoader":{"name":"forge-47.2.0"}}"#,
        );
        let mut found = scan_folder(&root);
        found.sort_by(|a, b| a.name.cmp(&b.name));
        assert_eq!(found.len(), 2);
        assert_eq!(found[0].launcher, Launcher::Curseforge);
        assert_eq!(found[0].loader, Loader::Fabric(Some("0.16.9".into())));
        assert_eq!(found[0].game_dir, found[0].path);
        assert_eq!(found[1].loader, Loader::Other("Forge"));
    }

    #[test]
    fn reads_modrinth_app_profiles() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path();
        std::fs::create_dir_all(root.join("profiles/Fabulously Optimized")).unwrap();
        let db = rusqlite::Connection::open(root.join("app.db")).unwrap();
        db.execute_batch(
            "CREATE TABLE profiles (path TEXT NOT NULL, install_stage TEXT NOT NULL,
                name TEXT NOT NULL, icon_path TEXT NULL, game_version TEXT NOT NULL,
                mod_loader TEXT NOT NULL, mod_loader_version TEXT NULL);
             INSERT INTO profiles VALUES
                ('Fabulously Optimized', 'installed', 'FO', NULL, '26.2', 'fabric', '0.19.2'),
                ('Gone', 'installed', 'Gone', NULL, '26.2', 'fabric', '0.19.2'),
                ('../escape', 'installed', 'Bad', NULL, '26.2', 'fabric', '0.19.2');",
        )
        .unwrap();
        drop(db);

        let found = scan_folder(root);
        // Only the profile whose folder exists, and never a path leading elsewhere.
        assert_eq!(found.len(), 1);
        assert_eq!(found[0].name, "FO");
        assert_eq!(found[0].loader, Loader::Fabric(Some("0.19.2".into())));
        // Pointing at the profile's own folder finds the same one.
        assert_eq!(scan_folder(&found[0].path).len(), 1);
    }

    #[test]
    fn reads_official_launcher_profiles() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path();
        let custom = root.join("instances").join("smp");
        std::fs::create_dir_all(&custom).unwrap();
        write(
            &root.join("launcher_profiles.json"),
            &serde_json::json!({"profiles": {
                "a": {"name": "", "type": "latest-release", "lastVersionId": "latest-release"},
                "b": {"name": "SMP", "lastVersionId": "fabric-loader-0.18.4-1.21.11", "gameDir": custom},
                "c": {"name": "forge", "lastVersionId": "1.21.1-forge-52.0.21"},
                "d": {"name": "gone", "lastVersionId": "1.21.4", "gameDir": root.join("missing")},
            }})
            .to_string(),
        );
        let found = scan_folder(root);
        assert_eq!(found.len(), 3);
        assert_eq!(found[0].name, "Latest release");
        assert_eq!(
            (found[0].mc_version.as_str(), &found[0].loader),
            ("latest-release", &Loader::Vanilla)
        );
        assert_eq!(found[0].game_dir, root);
        assert_eq!(found[1].game_dir, custom);
        assert_eq!(found[1].mc_version, "1.21.11");
        assert_eq!(found[1].loader, Loader::Fabric(Some("0.18.4".into())));
        assert_eq!(found[2].loader, Loader::Other("Forge"));
        assert_eq!(found[2].mc_version, "1.21.1");
        // "Latest" has no version until the list of versions is at hand.
        assert_eq!(found[0].found(None).mc_version, None);
    }

    fn take(allowlist: bool, worlds: bool, mods: bool) -> Take {
        Take {
            allowlist,
            worlds,
            mods,
        }
    }

    #[test]
    fn copies_what_belongs_to_the_game() {
        let dir = tempfile::tempdir().unwrap();
        let from = dir.path().join("from");
        for file in [
            "mods/sodium.jar",
            "config/sodium.json",
            "options.txt",
            "saves/World/level.dat",
            "saves/World/session.lock",
            "logs/latest.log",
            "screenshots/a.png",
            "versions/1.21/1.21.jar",
            "kubejs/startup.js",
        ] {
            write(&from.join(file), "x");
        }

        // An instance's own folder: everything but the junk, worlds only when asked.
        let to = dir.path().join("instance");
        assert_eq!(
            copy_game_dir(&from, &to, take(false, false, true)).unwrap(),
            5
        );
        assert!(to.join("kubejs/startup.js").is_file());
        assert!(to.join("versions/1.21/1.21.jar").is_file());
        assert!(!to.join("logs").exists() && !to.join("screenshots").exists());
        assert!(!to.join("saves").exists());

        // The official launcher's folder: only what is known to be the game's.
        let to = dir.path().join("official");
        assert_eq!(
            copy_game_dir(&from, &to, take(true, true, true)).unwrap(),
            4
        );
        assert!(to.join("saves/World/level.dat").is_file());
        assert!(!to.join("saves/World/session.lock").exists());
        assert!(!to.join("versions").exists() && !to.join("kubejs").exists());

        // A vanilla instance: the mods lying in its folder stay there.
        let to = dir.path().join("vanilla");
        assert_eq!(
            copy_game_dir(&from, &to, take(false, true, false)).unwrap(),
            5
        );
        assert!(!to.join("mods").exists());
    }
}
