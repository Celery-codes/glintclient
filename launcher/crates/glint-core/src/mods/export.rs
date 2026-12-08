//! Export an instance as a Modrinth pack (`.mrpack`), which Glint and most other
//! launchers can import.
//!
//! Mods, resource packs and shader packs that Modrinth has are listed by their
//! download link, as the format intends, so the pack stays small and nothing is
//! redistributed. Anything else is put in the pack itself, with the instance's
//! configuration (Glint's settings among it).

use std::{
    collections::HashMap,
    io::{Read, Write},
    path::{Path, PathBuf},
};

use serde::{Deserialize, Serialize};
use serde_json::json;
use sha1::Digest;

use super::{Kind, index, modpack::allowed_url, modrinth};
use crate::{Error, Result, fs_util, glintmod, instance, paths::Paths};

#[derive(Debug, Clone, Copy, Default, Deserialize)]
pub struct ExportOptions {
    /// The game's options and keybinds.
    #[serde(default)]
    pub options: bool,
    /// The server list.
    #[serde(default)]
    pub servers: bool,
    /// Worlds, which can be large.
    #[serde(default)]
    pub worlds: bool,
}

#[derive(Debug, Serialize)]
pub struct ExportReport {
    /// Files listed by their Modrinth link.
    pub linked: usize,
    /// Mods and packs put in the file itself.
    pub bundled: usize,
    /// The size of the pack file.
    pub size: u64,
}

/// A mod, resource pack or shader pack of the instance.
struct Item {
    /// Where it is, inside the game directory: `mods/sodium.jar`.
    relative: String,
    path: PathBuf,
    /// Set for a file; a folder (an unpacked shader pack) is always bundled.
    hashes: Option<Hashes>,
}

pub(super) struct Hashes {
    pub(super) sha1: String,
    pub(super) sha512: String,
    pub(super) size: u64,
}

pub(super) fn hash(path: &Path) -> std::io::Result<Hashes> {
    let mut file = std::fs::File::open(path)?;
    let (mut sha1, mut sha512) = (sha1::Sha1::new(), sha2::Sha512::new());
    let mut buffer = vec![0u8; 1 << 16];
    let mut size = 0;
    loop {
        let read = file.read(&mut buffer)?;
        if read == 0 {
            break;
        }
        sha1.update(&buffer[..read]);
        sha512.update(&buffer[..read]);
        size += read as u64;
    }
    Ok(Hashes {
        sha1: hex::encode(sha1.finalize()),
        sha512: hex::encode(sha512.finalize()),
        size,
    })
}

type Zip = zip::ZipWriter<std::fs::File>;

pub(super) fn zip_error(error: zip::result::ZipError) -> Error {
    Error::Other(format!("couldn't write the pack file: {error}"))
}

pub(super) fn add_file(zip: &mut Zip, path: &Path, name: &str) -> Result<()> {
    let mut file = std::fs::File::open(path)?;
    let size = file.metadata()?.len();
    // Jars and zips are compressed already.
    let lower = name.to_ascii_lowercase();
    let stored = [".jar", ".zip", ".png", ".ogg", ".mca"]
        .iter()
        .any(|extension| lower.ends_with(extension));
    let options = zip::write::SimpleFileOptions::default()
        .compression_method(if stored {
            zip::CompressionMethod::Stored
        } else {
            zip::CompressionMethod::Deflated
        })
        .large_file(size >= u32::MAX as u64);
    zip.start_file(name, options).map_err(zip_error)?;
    std::io::copy(&mut file, zip)?;
    Ok(())
}

/// Add a file or a whole folder under `name`. Links are left out, and so is the lock
/// file a running game holds on a world.
fn add_tree(zip: &mut Zip, path: &Path, name: &str) -> Result<()> {
    let metadata = match std::fs::symlink_metadata(path) {
        Ok(metadata) => metadata,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(e) => return Err(e.into()),
    };
    if metadata.is_file() {
        return add_file(zip, path, name);
    }
    if !metadata.is_dir() {
        return Ok(());
    }
    for entry in std::fs::read_dir(path)? {
        let entry = entry?;
        let Ok(child) = entry.file_name().into_string() else {
            continue;
        };
        if child == "session.lock" {
            continue;
        }
        add_tree(zip, &entry.path(), &format!("{name}/{child}"))?;
    }
    Ok(())
}

/// Write the instance to `dest` as a `.mrpack`.
pub async fn export(
    client: &reqwest::Client,
    paths: &Paths,
    instance_id: &str,
    dest: &Path,
    options: ExportOptions,
) -> Result<ExportReport> {
    let instance = instance::get(paths, instance_id).await?;
    let game_dir = paths.instance_game_dir(&instance.id);

    let mut found = Vec::new();
    for kind in [Kind::Mods, Kind::ResourcePacks, Kind::Shaders] {
        for entry in index::scan(paths, &instance.id, kind).await? {
            // The launcher adds its own mod to whichever instance wants it.
            if kind == Kind::Mods && glintmod::is_mod_jar(&entry.filename) {
                continue;
            }
            let path = index::file_path(paths, &instance.id, kind, &entry);
            let Some(name) = path.file_name().and_then(|name| name.to_str()) else {
                continue;
            };
            found.push((format!("{}/{name}", kind.dir_name()), path));
        }
    }
    let items = tokio::task::spawn_blocking(move || -> Result<Vec<Item>> {
        found
            .into_iter()
            .map(|(relative, path)| {
                let hashes = if path.is_file() {
                    Some(hash(&path)?)
                } else {
                    None
                };
                Ok(Item {
                    relative,
                    path,
                    hashes,
                })
            })
            .collect()
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))??;

    // Which of them Modrinth has. If it can't be asked, the pack is still made, with
    // everything inside it.
    let sha1s: Vec<String> = items
        .iter()
        .filter_map(|item| item.hashes.as_ref().map(|h| h.sha1.clone()))
        .collect();
    let known: HashMap<String, String> = modrinth::identify(client, &sha1s)
        .await
        .unwrap_or_default()
        .into_iter()
        .filter_map(|(sha1, file)| Some((sha1, file.url.filter(|url| allowed_url(url))?)))
        .collect();

    let mut files = Vec::new();
    let mut bundled = Vec::new();
    for item in items {
        let link = item
            .hashes
            .as_ref()
            .and_then(|hashes| Some((hashes, known.get(&hashes.sha1)?)));
        match link {
            Some((hashes, url)) => files.push(json!({
                "path": item.relative,
                "hashes": { "sha1": hashes.sha1, "sha512": hashes.sha512 },
                "downloads": [url],
                "fileSize": hashes.size,
            })),
            None => bundled.push((item.path, format!("overrides/{}", item.relative))),
        }
    }
    let report = (files.len(), bundled.len());
    let manifest = json!({
        "formatVersion": 1,
        "game": "minecraft",
        "versionId": "1.0.0",
        "name": instance.name,
        "summary": "Exported from Glint",
        "files": files,
        "dependencies": {
            "minecraft": instance.mc_version,
            "fabric-loader": instance.loader_version,
        },
    });

    bundled.push((game_dir.join("config"), "overrides/config".into()));
    let mut extra = Vec::new();
    if options.options {
        extra.extend(["options.txt", "optionsof.txt", "optionsshaders.txt"]);
    }
    if options.servers {
        extra.push("servers.dat");
    }
    if options.worlds {
        extra.push("saves");
    }
    for name in extra {
        bundled.push((game_dir.join(name), format!("overrides/{name}")));
    }

    let dest = dest.to_owned();
    let size = tokio::task::spawn_blocking(move || -> Result<u64> {
        // Written beside the destination and moved into place, so a failed export
        // never leaves half a pack under the chosen name.
        let tmp = fs_util::tmp_path(&dest);
        let write = || -> Result<()> {
            let mut zip = zip::ZipWriter::new(std::fs::File::create(&tmp)?);
            zip.start_file(
                "modrinth.index.json",
                zip::write::SimpleFileOptions::default(),
            )
            .map_err(zip_error)?;
            zip.write_all(&serde_json::to_vec_pretty(&manifest)?)?;
            for (path, name) in &bundled {
                add_tree(&mut zip, path, name)?;
            }
            zip.finish().map_err(zip_error)?;
            Ok(())
        };
        if let Err(error) = write() {
            let _ = std::fs::remove_file(&tmp);
            return Err(error);
        }
        std::fs::rename(&tmp, &dest)?;
        Ok(std::fs::metadata(&dest)?.len())
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))??;

    Ok(ExportReport {
        linked: report.0,
        bundled: report.1,
        size,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        download,
        instance::NewInstance,
        mods::modpack::{self, Context},
    };

    #[tokio::test]
    async fn an_exported_pack_imports_again() {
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
        let put = |file: &str, contents: &str| {
            let path = game.join(file);
            std::fs::create_dir_all(path.parent().unwrap()).unwrap();
            std::fs::write(path, contents).unwrap();
        };
        // Nothing Modrinth could know: all of it has to travel in the pack.
        put("mods/homemade.jar", "not really a jar");
        put("mods/off.jar.disabled", "switched off");
        put("mods/glintclient-0.33.0.jar", "the launcher's own");
        put("config/glintclient.json", r#"{"version":1}"#);
        put("options.txt", "fov:0.5");
        put("servers.dat", "servers");
        put("saves/World/level.dat", "world");
        put("saves/World/session.lock", "lock");

        let client = reqwest::Client::new();
        let pack = dir.path().join("mine.mrpack");
        let options = ExportOptions {
            options: true,
            servers: false,
            worlds: true,
        };
        let report = export(&client, &paths, &instance.id, &pack, options)
            .await
            .unwrap();
        assert_eq!((report.linked, report.bundled), (0, 2));
        assert!(report.size > 0);
        assert!(!fs_util::tmp_path(&pack).exists());

        let info = modpack::inspect_file(&pack).await.unwrap();
        assert_eq!(
            (
                info.name.as_str(),
                info.mc_version.as_str(),
                info.loader_version.as_str()
            ),
            ("Mine", "26.3", "0.20.1")
        );

        let ctx = Context {
            client: &client,
            paths: &paths,
            curseforge_key: None,
            total_memory_mb: 16384,
            concurrency: 4,
        };
        let copy = modpack::install_file(
            &ctx,
            &pack,
            None,
            Some("Copy"),
            true,
            &download::no_progress(),
        )
        .await
        .unwrap()
        .instance;
        let game = paths.instance_game_dir(&copy.id);
        let read = |file: &str| std::fs::read_to_string(game.join(file)).ok();
        assert_eq!(
            read("mods/homemade.jar").as_deref(),
            Some("not really a jar")
        );
        assert_eq!(
            read("mods/off.jar.disabled").as_deref(),
            Some("switched off")
        );
        assert_eq!(
            read("config/glintclient.json").as_deref(),
            Some(r#"{"version":1}"#)
        );
        assert_eq!(read("options.txt").as_deref(), Some("fov:0.5"));
        assert_eq!(read("saves/World/level.dat").as_deref(), Some("world"));
        // Left out: the launcher's own mod, the server list (not asked for), the lock.
        assert_eq!(read("mods/glintclient-0.33.0.jar"), None);
        assert_eq!(read("servers.dat"), None);
        assert_eq!(read("saves/World/session.lock"), None);
    }
}
