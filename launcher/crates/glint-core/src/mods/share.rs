//! Sharing an instance with a friend: packing it up, and checking a pack that arrived.
//!
//! A shared instance is a Modrinth pack (`.mrpack` layout, see [`super::export`]) made
//! under stricter rules than an export, because it comes from someone else:
//!
//! - Mods are never in the file. One Modrinth has is listed by its download link and
//!   hash; one known to be from CurseForge is listed by project and file id for the
//!   other launcher to fetch; anything else is left out and named as left out.
//! - Resource packs and shader packs are listed by link when Modrinth has them, and
//!   only otherwise carried in the file, within a size limit.
//! - Settings travel only if the sender chose them.
//! - Nothing that could run is allowed in the file, on either side.
//!
//! What the pack holds is also written into it (`glint-share.json`), but the receiving
//! side does not take that on trust: [`inspect`] reads the archive itself.

use std::{
    collections::HashMap,
    io::{Read, Write},
    path::{Path, PathBuf},
};

use serde::{Deserialize, Serialize};
use serde_json::json;
use sha2::Digest;

use super::{
    Kind, Source,
    export::{Hashes, add_file, hash, zip_error},
    index,
    modpack::allowed_url,
    modrinth,
};
use crate::{Error, Result, fs_util, glintmod, instance, paths::Paths};

/// The service refuses a larger file.
pub const MAX_PACK_BYTES: u64 = 40 * 1024 * 1024;
/// Room kept for the settings once packs have been put in.
const PACKS_BUDGET: u64 = 34 * 1024 * 1024;
/// A single settings file larger than this is a cache or a log, not a setting.
const MAX_SETTING_BYTES: u64 = 4 * 1024 * 1024;
/// Limits on a pack that arrived, against one made to fill the disk.
const MAX_ENTRIES: usize = 20_000;
const MAX_UNPACKED_BYTES: u64 = 1024 * 1024 * 1024;

const SHARE_FILE: &str = "glint-share.json";
const INDEX_FILE: &str = "modrinth.index.json";
const GLINT_CONFIG: &str = "config/glintclient.json";
/// The game's own settings files: keybinds, video settings, the shader choice.
const OPTION_FILES: [&str; 3] = ["options.txt", "optionsshaders.txt", "optionsof.txt"];

/// File types that can run on someone's machine, or be run by the game as code. None
/// may be in a shared pack, whatever folder they sit in.
const BLOCKED_EXTENSIONS: [&str; 30] = [
    "jar", "class", "exe", "dll", "com", "scr", "msi", "msp", "bat", "cmd", "ps1", "psm1", "vbs",
    "vbe", "js", "jse", "wsf", "wsh", "hta", "cpl", "reg", "pif", "lnk", "sh", "so", "dylib",
    "jnilib", "appimage", "deb", "rpm",
];

/// Whether a file of this name is one that must not travel.
pub fn is_blocked(name: &str) -> bool {
    // "sodium.jar.disabled" is still a jar.
    let lower = name.to_ascii_lowercase();
    let lower = lower.strip_suffix(index::DISABLED_SUFFIX).unwrap_or(&lower);
    lower
        .rsplit_once('.')
        .is_some_and(|(_, extension)| BLOCKED_EXTENSIONS.contains(&extension))
}

/// What the sender chose to send along with the mod list.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Parts {
    /// Mod configs, keybinds and video settings.
    #[serde(default)]
    pub settings: bool,
    /// Resource packs and shader packs.
    #[serde(default)]
    pub packs: bool,
    /// Glint's own settings and HUD layout.
    #[serde(default)]
    pub glint: bool,
}

/// A mod the other launcher fetches from CurseForge.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CurseforgeRef {
    pub title: String,
    pub project_id: String,
    #[serde(default)]
    pub version_id: Option<String>,
    #[serde(default)]
    pub slug: Option<String>,
}

/// What a shared instance holds, for the card in chat and the install dialog.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Summary {
    pub name: String,
    pub mc_version: String,
    pub loader_version: String,
    /// Mods listed by their Modrinth link, by title.
    #[serde(default)]
    pub mods: Vec<String>,
    #[serde(default)]
    pub curseforge: Vec<CurseforgeRef>,
    /// Mods that are on neither site and so are not sent.
    #[serde(default)]
    pub left_out: Vec<String>,
    #[serde(default)]
    pub resource_packs: Vec<String>,
    #[serde(default)]
    pub shaders: Vec<String>,
    /// Packs too large to carry, or kept as a folder.
    #[serde(default)]
    pub packs_left_out: Vec<String>,
    #[serde(default)]
    pub parts: Parts,
}

/// A pack written and ready to upload.
#[derive(Debug, Clone, Serialize)]
pub struct Packed {
    pub path: PathBuf,
    pub size: u64,
    pub sha256: String,
    pub summary: Summary,
}

pub fn sha256_bytes(bytes: &[u8]) -> String {
    hex::encode(sha2::Sha256::digest(bytes))
}

pub fn sha256_file(path: &Path) -> std::io::Result<String> {
    let mut file = std::fs::File::open(path)?;
    let mut hasher = sha2::Sha256::new();
    let mut buffer = vec![0u8; 1 << 16];
    loop {
        let read = file.read(&mut buffer)?;
        if read == 0 {
            break;
        }
        hasher.update(&buffer[..read]);
    }
    Ok(hex::encode(hasher.finalize()))
}

fn zip_damaged(error: zip::result::ZipError) -> Error {
    Error::Other(format!("The shared file is damaged: {error}"))
}

/// The first file in a zip that must not travel, if there is one.
fn blocked_inside(path: &Path) -> Option<String> {
    let mut zip = zip::ZipArchive::new(std::fs::File::open(path).ok()?).ok()?;
    (0..zip.len()).find_map(|index| {
        let entry = zip.by_index(index).ok()?;
        let name = entry.name().ok()?.to_string();
        (!entry.is_dir() && is_blocked(&name)).then_some(name)
    })
}

struct Item {
    kind: Kind,
    title: String,
    /// Inside the game directory: `mods/sodium.jar`.
    relative: String,
    path: PathBuf,
    entry: index::InstalledMod,
    /// None for a folder.
    hashes: Option<Hashes>,
}

/// The settings files to carry: everything under `config` that is a setting, and the
/// game's own options. Glint's config is in or out by its own switch.
fn settings_files(game_dir: &Path, parts: Parts) -> Vec<(PathBuf, String)> {
    fn walk(dir: &Path, relative: &str, out: &mut Vec<(PathBuf, String)>) {
        let Ok(entries) = std::fs::read_dir(dir) else {
            return;
        };
        for entry in entries.flatten() {
            let Ok(name) = entry.file_name().into_string() else {
                continue;
            };
            let Ok(metadata) = std::fs::symlink_metadata(entry.path()) else {
                continue;
            };
            let child = format!("{relative}/{name}");
            if metadata.is_dir() {
                walk(&entry.path(), &child, out);
            } else if metadata.is_file() && metadata.len() <= MAX_SETTING_BYTES && !is_blocked(&name)
            {
                out.push((entry.path(), child));
            }
        }
    }
    let mut files = Vec::new();
    if parts.settings {
        walk(&game_dir.join("config"), "config", &mut files);
        files.retain(|(_, relative)| relative != GLINT_CONFIG);
        for name in OPTION_FILES {
            let path = game_dir.join(name);
            if path.is_file() {
                files.push((path, name.to_string()));
            }
        }
    }
    if parts.glint {
        let path = game_dir.join(GLINT_CONFIG);
        if path.is_file() {
            files.push((path, GLINT_CONFIG.to_string()));
        }
    }
    files
}

/// Write the instance to `dest` as a pack to share.
pub async fn pack(
    client: &reqwest::Client,
    paths: &Paths,
    instance_id: &str,
    parts: Parts,
    dest: &Path,
) -> Result<Packed> {
    let instance = instance::get(paths, instance_id).await?;
    let game_dir = paths.instance_game_dir(&instance.id);

    let mut found = Vec::new();
    let kinds: &[Kind] = if parts.packs {
        &[Kind::Mods, Kind::ResourcePacks, Kind::Shaders]
    } else {
        &[Kind::Mods]
    };
    for &kind in kinds {
        for entry in index::scan(paths, &instance.id, kind).await? {
            // The launcher puts its own mod into whichever instance wants it.
            if kind == Kind::Mods && glintmod::is_mod_jar(&entry.filename) {
                continue;
            }
            let path = index::file_path(paths, &instance.id, kind, &entry);
            let Some(name) = path.file_name().and_then(|name| name.to_str()) else {
                continue;
            };
            found.push((kind, format!("{}/{name}", kind.dir_name()), path, entry));
        }
    }
    let items = tokio::task::spawn_blocking(move || -> Result<Vec<Item>> {
        found
            .into_iter()
            .map(|(kind, relative, path, entry)| {
                let hashes = if path.is_file() {
                    Some(hash(&path)?)
                } else {
                    None
                };
                let title = if entry.title.trim().is_empty() {
                    entry.filename.clone()
                } else {
                    entry.title.clone()
                };
                Ok(Item {
                    kind,
                    title,
                    relative,
                    path,
                    entry,
                    hashes,
                })
            })
            .collect()
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))??;

    let sha1s: Vec<String> = items
        .iter()
        .filter_map(|item| item.hashes.as_ref().map(|h| h.sha1.clone()))
        .collect();
    // Unlike an export, a share can't fall back on putting mods in the file, so not
    // reaching Modrinth is an error rather than a bigger pack.
    let known: HashMap<String, String> = modrinth::identify(client, &sha1s)
        .await
        .map_err(|_| {
            Error::Other("Couldn't reach Modrinth to look up this instance's mods. Try again.".into())
        })?
        .into_iter()
        .filter_map(|(sha1, file)| Some((sha1, file.url.filter(|url| allowed_url(url))?)))
        .collect();

    let mut summary = Summary {
        name: instance.name.clone(),
        mc_version: instance.mc_version.clone(),
        loader_version: instance.loader_version.clone(),
        parts,
        ..Summary::default()
    };
    let mut files = Vec::new();
    let mut bundled: Vec<(PathBuf, String)> = Vec::new();
    let mut carried = 0u64;
    for item in items {
        let link = item
            .hashes
            .as_ref()
            .and_then(|hashes| Some((hashes, known.get(&hashes.sha1)?)));
        if let Some((hashes, url)) = link {
            files.push(json!({
                "path": item.relative,
                "hashes": { "sha1": hashes.sha1, "sha512": hashes.sha512 },
                "downloads": [url],
                "fileSize": hashes.size,
            }));
            match item.kind {
                Kind::Mods => summary.mods.push(item.title),
                Kind::ResourcePacks => summary.resource_packs.push(item.title),
                Kind::Shaders => summary.shaders.push(item.title),
            }
            continue;
        }
        if item.kind == Kind::Mods {
            match (item.entry.source, item.entry.project_id.clone()) {
                (Some(Source::Curseforge), Some(project_id)) => {
                    summary.curseforge.push(CurseforgeRef {
                        title: item.title,
                        project_id,
                        version_id: item.entry.version_id.clone(),
                        slug: item.entry.slug.clone(),
                    })
                }
                _ => summary.left_out.push(item.title),
            }
            continue;
        }
        // A pack Modrinth doesn't have: carried in the file if it is one zip with
        // nothing in it that could run, and there is room.
        let size = item.hashes.as_ref().map_or(u64::MAX, |h| h.size);
        let fits = carried.saturating_add(size) <= PACKS_BUDGET;
        let is_zip = item.relative.to_ascii_lowercase().ends_with(".zip");
        let path = item.path.clone();
        let clean = is_zip
            && fits
            && tokio::task::spawn_blocking(move || blocked_inside(&path).is_none())
                .await
                .unwrap_or(false);
        if clean {
            carried += size;
            bundled.push((item.path, format!("overrides/{}", item.relative)));
            match item.kind {
                Kind::ResourcePacks => summary.resource_packs.push(item.title),
                _ => summary.shaders.push(item.title),
            }
        } else {
            summary.packs_left_out.push(item.title);
        }
    }
    for (path, relative) in settings_files(&game_dir, parts) {
        bundled.push((path, format!("overrides/{relative}")));
    }

    let manifest = json!({
        "formatVersion": 1,
        "game": "minecraft",
        "versionId": "1.0.0",
        "name": instance.name,
        "summary": "Shared from Glint",
        "files": files,
        "dependencies": {
            "minecraft": instance.mc_version,
            "fabric-loader": instance.loader_version,
        },
    });

    let dest = dest.to_owned();
    let (target, about) = (dest.clone(), summary.clone());
    let (size, sha256) = tokio::task::spawn_blocking(move || -> Result<(u64, String)> {
        let dest = target;
        let tmp = fs_util::tmp_path(&dest);
        let write = || -> Result<()> {
            let mut zip = zip::ZipWriter::new(std::fs::File::create(&tmp)?);
            let plain = zip::write::SimpleFileOptions::default();
            zip.start_file(INDEX_FILE, plain).map_err(zip_error)?;
            zip.write_all(&serde_json::to_vec_pretty(&manifest)?)?;
            zip.start_file(SHARE_FILE, plain).map_err(zip_error)?;
            zip.write_all(&serde_json::to_vec_pretty(&about)?)?;
            for (path, name) in &bundled {
                add_file(&mut zip, path, name)?;
            }
            zip.finish().map_err(zip_error)?;
            Ok(())
        };
        if let Err(error) = write() {
            let _ = std::fs::remove_file(&tmp);
            return Err(error);
        }
        std::fs::rename(&tmp, &dest)?;
        Ok((std::fs::metadata(&dest)?.len(), sha256_file(&dest)?))
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))??;

    if size > MAX_PACK_BYTES {
        let _ = tokio::fs::remove_file(&dest).await;
        return Err(Error::Other(
            "That's more than 40 MB to send. Leave out the settings or the packs.".into(),
        ));
    }
    Ok(Packed {
        path: dest,
        size,
        sha256,
        summary,
    })
}

/// What a pack that arrived really holds, read from the archive and not from what its
/// sender said about it.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize)]
pub struct Contents {
    pub name: String,
    pub mc_version: String,
    pub loader_version: String,
    /// Mods to download, by file name. The names are the archive's own: what the
    /// sender calls a mod is not shown, since nothing ties a name to a file.
    pub mods: Vec<String>,
    pub curseforge: Vec<CurseforgeRef>,
    /// Named by the sender as not included.
    pub left_out: Vec<String>,
    pub resource_packs: Vec<String>,
    pub shaders: Vec<String>,
    /// How many mod config files it would write.
    pub config_files: usize,
    /// It carries the game's options: keybinds and video settings.
    pub options: bool,
    /// It carries Glint's settings and HUD layout.
    pub glint: bool,
    /// Bytes to download from Modrinth on top of the file itself.
    pub download_size: u64,
}

#[derive(Deserialize)]
struct IndexFile {
    path: String,
    #[serde(default)]
    hashes: HashMap<String, String>,
    #[serde(default)]
    downloads: Vec<String>,
    #[serde(default, rename = "fileSize")]
    file_size: u64,
}

#[derive(Deserialize)]
struct Index {
    #[serde(default)]
    name: String,
    #[serde(default)]
    files: Vec<IndexFile>,
    #[serde(default)]
    dependencies: HashMap<String, String>,
}

fn file_name(path: &str) -> &str {
    path.rsplit('/').next().unwrap_or(path)
}

fn refuse(what: impl std::fmt::Display) -> Error {
    Error::Other(format!(
        "This share can't be used: {what}. Nothing was installed."
    ))
}

fn inspect_blocking(archive: &Path) -> Result<Contents> {
    let mut zip = zip::ZipArchive::new(std::fs::File::open(archive)?).map_err(zip_damaged)?;
    if zip.len() > MAX_ENTRIES {
        return Err(refuse("it holds too many files"));
    }
    let mut contents = Contents::default();
    let mut unpacked = 0u64;
    let mut nested = Vec::new();
    for at in 0..zip.len() {
        let entry = zip.by_index(at).map_err(zip_damaged)?;
        let Ok(name) = entry.name().map(|name| name.replace('\\', "/")) else {
            return Err(refuse("a file in it has a name that can't be read"));
        };
        // `enclosed_name` is None for a path that would climb out of the folder.
        // Nor is a path with ".." in it wanted, even one that ends up back inside.
        let climbs = name
            .trim_end_matches('/')
            .split('/')
            .any(|part| part.is_empty() || part == "." || part == "..");
        if entry.enclosed_name().is_none() || climbs {
            return Err(refuse("a file in it has an unsafe path"));
        }
        if entry.is_dir() {
            continue;
        }
        unpacked = unpacked.saturating_add(entry.size());
        if unpacked > MAX_UNPACKED_BYTES {
            return Err(refuse("it unpacks to more than 1 GB"));
        }
        if name == INDEX_FILE || name == SHARE_FILE {
            continue;
        }
        if is_blocked(&name) {
            return Err(refuse(format!(
                "it contains a program or script ({})",
                file_name(&name)
            )));
        }
        let Some(relative) = name.strip_prefix("overrides/") else {
            return Err(refuse(format!("it has a file where none belongs ({name})")));
        };
        if relative == GLINT_CONFIG {
            contents.glint = true;
        } else if relative.starts_with("config/") {
            contents.config_files += 1;
        } else if OPTION_FILES.contains(&relative) {
            contents.options = true;
        } else if let Some(pack) = relative.strip_prefix("resourcepacks/") {
            if pack.contains('/') || !pack.to_ascii_lowercase().ends_with(".zip") {
                return Err(refuse("a resource pack in it isn't a single zip file"));
            }
            contents.resource_packs.push(pack.to_string());
            nested.push(at);
        } else if let Some(pack) = relative.strip_prefix("shaderpacks/") {
            if pack.contains('/') || !pack.to_ascii_lowercase().ends_with(".zip") {
                return Err(refuse("a shader pack in it isn't a single zip file"));
            }
            contents.shaders.push(pack.to_string());
            nested.push(at);
        } else {
            // Mods, worlds, anything else: a share has no business writing there.
            return Err(refuse(format!("it has a file where none belongs ({name})")));
        }
    }

    // Packs carried in the file are zips themselves: look inside those too.
    for at in nested {
        let mut entry = zip.by_index(at).map_err(zip_damaged)?;
        let mut bytes = Vec::with_capacity(entry.size().min(MAX_PACK_BYTES) as usize);
        entry
            .by_ref()
            .take(MAX_PACK_BYTES + 1)
            .read_to_end(&mut bytes)?;
        let name = entry
            .name()
            .map(|name| file_name(&name).to_string())
            .unwrap_or_default();
        let mut inner = zip::ZipArchive::new(std::io::Cursor::new(bytes))
            .map_err(|_| refuse(format!("{name} isn't a zip file")))?;
        for index in 0..inner.len() {
            let file = inner.by_index(index).map_err(zip_damaged)?;
            // A name that can't be read is treated as one that must not travel.
            if !file.is_dir() && file.name().map(|name| is_blocked(&name)).unwrap_or(true) {
                return Err(refuse(format!("{name} contains a program or script")));
            }
        }
    }

    let index: Index = {
        let entry = zip
            .by_name(INDEX_FILE)
            .map_err(|_| refuse("it isn't a shared instance"))?;
        serde_json::from_reader(entry.take(8 * 1024 * 1024))
            .map_err(|_| refuse("its list of mods can't be read"))?
    };
    // What the sender wrote about it: used for titles and for what was left out, which
    // the archive itself can't tell.
    let about: Summary = zip
        .by_name(SHARE_FILE)
        .ok()
        .and_then(|entry| serde_json::from_reader(entry.take(1024 * 1024)).ok())
        .unwrap_or_default();

    contents.name = index.name;
    contents.mc_version = index
        .dependencies
        .get("minecraft")
        .cloned()
        .ok_or_else(|| refuse("it doesn't say which Minecraft version it is for"))?;
    contents.loader_version = index
        .dependencies
        .get("fabric-loader")
        .cloned()
        .ok_or_else(|| refuse("it isn't a Fabric instance"))?;

    for file in &index.files {
        let name = file_name(&file.path);
        let folder = file.path.split('/').next().unwrap_or_default();
        let plain = file.path.matches('/').count() == 1 && !name.is_empty() && !name.contains("..");
        if !plain {
            return Err(refuse("a download in it has an unsafe path"));
        }
        if !file.hashes.contains_key("sha1") {
            return Err(refuse(format!("{name} has no hash to check the download by")));
        }
        if file.downloads.is_empty() || !file.downloads.iter().all(|url| allowed_url(url)) {
            return Err(refuse(format!(
                "{name} would be downloaded from somewhere other than Modrinth"
            )));
        }
        contents.download_size += file.file_size;
        let lower = name.to_ascii_lowercase();
        let lower = lower.strip_suffix(index::DISABLED_SUFFIX).unwrap_or(&lower);
        match folder {
            "mods" if lower.ends_with(".jar") => contents.mods.push(name.to_string()),
            "resourcepacks" if lower.ends_with(".zip") => {
                contents.resource_packs.push(name.to_string())
            }
            "shaderpacks" if lower.ends_with(".zip") => contents.shaders.push(name.to_string()),
            _ => return Err(refuse(format!("{name} would be put where it doesn't belong"))),
        }
    }
    // From what the sender wrote, only a CurseForge project number is acted on. The
    // name beside it is the sender's word and is shown as such; the slug, which could
    // name a different project than the number, is not kept at all.
    let digits = |text: &str| !text.is_empty() && text.len() <= 12 && text.bytes().all(|b| b.is_ascii_digit());
    let label = |text: String| -> String { text.chars().filter(|c| !c.is_control()).take(80).collect() };
    contents.curseforge = about
        .curseforge
        .into_iter()
        .filter(|cf| digits(&cf.project_id))
        .take(500)
        .map(|cf| CurseforgeRef {
            title: label(cf.title),
            project_id: cf.project_id,
            version_id: cf.version_id.filter(|id| digits(id)),
            slug: None,
        })
        .collect();
    contents.left_out = about.left_out.into_iter().take(500).map(label).collect();
    Ok(contents)
}

/// Check a pack that arrived and say what is in it. An error means it must not be
/// installed: a file that could run, a path that escapes, a download from somewhere
/// other than Modrinth.
pub async fn inspect(archive: &Path) -> Result<Contents> {
    let archive = archive.to_owned();
    tokio::task::spawn_blocking(move || inspect_blocking(&archive))
        .await
        .map_err(|e| Error::Other(e.to_string()))?
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::instance::NewInstance;

    fn zip_of(path: &Path, files: &[(&str, &[u8])]) {
        let mut zip = zip::ZipWriter::new(std::fs::File::create(path).unwrap());
        for (name, contents) in files {
            zip.start_file(*name, zip::write::SimpleFileOptions::default())
                .unwrap();
            zip.write_all(contents).unwrap();
        }
        zip.finish().unwrap();
    }

    const INDEX: &str = r#"{"formatVersion":1,"game":"minecraft","versionId":"1","name":"Mine",
        "files":[{"path":"mods/sodium.jar","hashes":{"sha1":"abc","sha512":"def"},
                  "downloads":["https://cdn.modrinth.com/data/x/versions/y/sodium.jar"],"fileSize":10}],
        "dependencies":{"minecraft":"26.3","fabric-loader":"0.20.1"}}"#;

    #[test]
    fn programs_are_told_from_settings() {
        for name in ["a.jar", "A.EXE", "mods/x.jar.disabled", "run.bat", "x.ps1", "lib.dll", "s.js"] {
            assert!(is_blocked(name), "{name}");
        }
        for name in ["options.txt", "config/sodium-options.json", "pack.zip", "a.toml", "jar", "notes.jar.txt"] {
            assert!(!is_blocked(name), "{name}");
        }
    }

    #[tokio::test]
    async fn a_clean_pack_is_described_from_its_own_files() {
        let dir = tempfile::tempdir().unwrap();
        let pack = dir.path().join("share.zip");
        let inner = dir.path().join("inner.zip");
        zip_of(&inner, &[("pack.mcmeta", b"{}"), ("assets/a.png", b"png")]);
        let inner = std::fs::read(&inner).unwrap();
        let about = r#"{"name":"Mine","mc_version":"26.3","loader_version":"0.20.1","mods":["Something Harmless"],
            "curseforge":[{"title":"Cupboard","project_id":"326652","version_id":"1; drop","slug":"another-project"},{"title":"Bad","project_id":"../x"}],
            "left_out":["homemade"]}"#;
        zip_of(
            &pack,
            &[
                (INDEX_FILE, INDEX.as_bytes()),
                (SHARE_FILE, about.as_bytes()),
                ("overrides/config/sodium-options.json", b"{}"),
                ("overrides/config/glintclient.json", b"{}"),
                ("overrides/options.txt", b"fov:0.5"),
                ("overrides/resourcepacks/Faithful.zip", &inner),
            ],
        );
        let contents = inspect(&pack).await.unwrap();
        // The file's own name, not what the sender called it.
        assert_eq!(contents.mods, ["sodium.jar"]);
        assert_eq!((contents.mc_version.as_str(), contents.loader_version.as_str()), ("26.3", "0.20.1"));
        assert_eq!(contents.resource_packs, ["Faithful.zip"]);
        assert_eq!(contents.config_files, 1);
        assert!(contents.options && contents.glint);
        assert_eq!(contents.download_size, 10);
        assert_eq!(contents.left_out, ["homemade"]);
        // Only a CurseForge project number is taken from what the sender wrote.
        assert_eq!(contents.curseforge.len(), 1);
        assert_eq!(contents.curseforge[0].project_id, "326652");
        assert_eq!(contents.curseforge[0].slug, None);
        assert_eq!(contents.curseforge[0].version_id, None);
    }

    #[tokio::test]
    async fn anything_that_could_run_or_escape_is_refused() {
        let dir = tempfile::tempdir().unwrap();
        let pack = dir.path().join("share.zip");
        let evil_pack = dir.path().join("evil.zip");
        zip_of(&evil_pack, &[("pack.mcmeta", b"{}"), ("run.exe", b"MZ")]);
        let evil_pack = std::fs::read(&evil_pack).unwrap();
        let elsewhere = INDEX.replace("https://cdn.modrinth.com/", "https://example.com/");
        let no_hash = INDEX.replace(r#""sha1":"abc","#, "");
        let climbing = INDEX.replace("mods/sodium.jar", "mods/../../sodium.jar");
        let misplaced = INDEX.replace("mods/sodium.jar", "config/sodium.jar");
        let cases: Vec<(&str, Vec<(&str, &[u8])>)> = vec![
            ("a mod in the file", vec![(INDEX_FILE, INDEX.as_bytes()), ("overrides/mods/x.jar", b"jar")]),
            ("a program among the settings", vec![(INDEX_FILE, INDEX.as_bytes()), ("overrides/config/a.exe", b"MZ")]),
            ("a script", vec![(INDEX_FILE, INDEX.as_bytes()), ("overrides/config/a.bat", b"@echo")]),
            ("a file outside overrides", vec![(INDEX_FILE, INDEX.as_bytes()), ("startup/x.txt", b"x")]),
            ("a world", vec![(INDEX_FILE, INDEX.as_bytes()), ("overrides/saves/w/level.dat", b"x")]),
            ("a path that climbs", vec![(INDEX_FILE, INDEX.as_bytes()), ("overrides/config/../../x.txt", b"x")]),
            ("a program inside a pack", vec![(INDEX_FILE, INDEX.as_bytes()), ("overrides/resourcepacks/p.zip", &evil_pack)]),
            ("a download from elsewhere", vec![(INDEX_FILE, elsewhere.as_bytes())]),
            ("a download with no hash", vec![(INDEX_FILE, no_hash.as_bytes())]),
            ("a download that climbs", vec![(INDEX_FILE, climbing.as_bytes())]),
            ("a jar sent to config", vec![(INDEX_FILE, misplaced.as_bytes())]),
            ("no index", vec![("overrides/options.txt", b"x")]),
        ];
        for (what, files) in cases {
            zip_of(&pack, &files);
            assert!(inspect(&pack).await.is_err(), "{what} was let through");
        }
    }

    #[tokio::test]
    async fn packing_leaves_mods_out_and_takes_only_what_was_chosen() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path().join("data"));
        let new = NewInstance {
            name: "Mine".into(),
            preset: None,
            mc_version: "26.3".into(),
            loader_version: "0.20.1".into(),
            glint_mod: true,
        };
        let instance = instance::create(&paths, new, 16384).await.unwrap();
        let game = paths.instance_game_dir(&instance.id);
        let put = |file: &str, contents: &[u8]| {
            let path = game.join(file);
            std::fs::create_dir_all(path.parent().unwrap()).unwrap();
            std::fs::write(path, contents).unwrap();
        };
        put("mods/homemade.jar", b"not on any site");
        put("mods/glintclient-0.70.0.jar", b"the launcher's own");
        put("config/glintclient.json", br#"{"version":1}"#);
        put("config/some-mod.toml", b"a = 1");
        put("config/helper.exe", b"MZ");
        put("options.txt", b"fov:0.5");
        put("saves/World/level.dat", b"world");

        let client = reqwest::Client::new();
        let dest = dir.path().join("share.zip");
        let parts = Parts { settings: true, packs: false, glint: false };
        // Reaching Modrinth with a hash it has never seen is still an answer; offline,
        // packing refuses, which is right but not what this test is about.
        let Ok(packed) = pack(&client, &paths, &instance.id, parts, &dest).await else {
            return;
        };
        assert_eq!(packed.summary.left_out, ["homemade"]);
        assert!(packed.summary.mods.is_empty());
        assert_eq!(packed.sha256, sha256_file(&dest).unwrap());

        let contents = inspect(&dest).await.unwrap();
        assert_eq!(contents.config_files, 1);
        assert!(contents.options);
        // Glint's settings were not chosen, and nothing that runs came along.
        assert!(!contents.glint);
        assert_eq!(contents.left_out, ["homemade"]);
        let mut zip = zip::ZipArchive::new(std::fs::File::open(&dest).unwrap()).unwrap();
        let names: Vec<String> = (0..zip.len()).map(|i| zip.by_index(i).unwrap().name().unwrap().to_string()).collect();
        assert!(names.iter().all(|name| !name.contains("mods/") && !name.contains("saves/") && !name.ends_with(".exe")), "{names:?}");
    }
}
