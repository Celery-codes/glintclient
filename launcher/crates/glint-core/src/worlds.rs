//! The singleplayer worlds in an instance's `saves` folder.

use std::path::{Path, PathBuf};

use base64::Engine;
use serde::Serialize;

use crate::{Error, Result, fs_util, nbt};

/// World icons are 64x64 PNGs; anything much bigger isn't one the game wrote.
const MAX_ICON_BYTES: u64 = 512 * 1024;

#[derive(Debug, Clone, Serialize)]
pub struct World {
    /// Folder name inside `saves`, which is what identifies the world.
    pub folder: String,
    /// The name shown in the game. The folder name if `level.dat` can't be read.
    pub name: String,
    /// Unix seconds.
    pub last_played: Option<u64>,
    /// `survival`, `creative`, `adventure` or `spectator`.
    pub game_mode: Option<&'static str>,
    pub hardcore: bool,
    /// The Minecraft version that last saved it, e.g. `26.3`.
    pub version: Option<String>,
    /// Bytes on disk.
    pub size: u64,
    /// The world's icon as a data URL.
    pub icon: Option<String>,
}

pub fn saves_dir(game_dir: &Path) -> PathBuf {
    game_dir.join("saves")
}

struct Level {
    name: Option<String>,
    last_played: Option<u64>,
    game_mode: Option<&'static str>,
    hardcore: bool,
    version: Option<String>,
}

fn parse_level(bytes: &[u8]) -> Result<Level> {
    let root = nbt::read(bytes)?;
    let data = root
        .get("Data")
        .ok_or_else(|| Error::Other("no Data".into()))?;
    let flag = |value: Option<&nbt::Value>| value.and_then(nbt::Value::as_i64) == Some(1);
    Ok(Level {
        name: data
            .get("LevelName")
            .and_then(nbt::Value::as_str)
            .map(str::to_string),
        // Stored in milliseconds.
        last_played: data
            .get("LastPlayed")
            .and_then(nbt::Value::as_i64)
            .and_then(|ms| u64::try_from(ms / 1000).ok())
            .filter(|secs| *secs > 0),
        game_mode: match data.get("GameType").and_then(nbt::Value::as_i64) {
            Some(0) => Some("survival"),
            Some(1) => Some("creative"),
            Some(2) => Some("adventure"),
            Some(3) => Some("spectator"),
            _ => None,
        },
        // Newer versions keep it with the difficulty; older ones directly in `Data`.
        hardcore: flag(
            data.get("difficulty_settings")
                .and_then(|d| d.get("hardcore")),
        ) || flag(data.get("hardcore")),
        version: data
            .get("Version")
            .and_then(|v| v.get("Name"))
            .and_then(nbt::Value::as_str)
            .map(str::to_string),
    })
}

fn read_icon(world_dir: &Path) -> Option<String> {
    let path = world_dir.join("icon.png");
    if std::fs::metadata(&path).ok()?.len() > MAX_ICON_BYTES {
        return None;
    }
    let bytes = std::fs::read(path).ok()?;
    Some(format!(
        "data:image/png;base64,{}",
        base64::engine::general_purpose::STANDARD.encode(bytes)
    ))
}

fn list_blocking(game_dir: &Path) -> Result<Vec<World>> {
    let mut worlds = Vec::new();
    let entries = match std::fs::read_dir(saves_dir(game_dir)) {
        Ok(entries) => entries,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(worlds),
        Err(e) => return Err(e.into()),
    };
    for entry in entries.flatten() {
        let dir = entry.path();
        // A folder without a level.dat isn't a world the game would list either.
        let Ok(bytes) = std::fs::read(dir.join("level.dat")) else {
            continue;
        };
        let Ok(folder) = entry.file_name().into_string() else {
            continue;
        };
        // A damaged level.dat still gets a row, so the world can be found and removed.
        let level = parse_level(&bytes).ok();
        worlds.push(World {
            name: level
                .as_ref()
                .and_then(|l| l.name.clone())
                .unwrap_or_else(|| folder.clone()),
            last_played: level.as_ref().and_then(|l| l.last_played),
            game_mode: level.as_ref().and_then(|l| l.game_mode),
            hardcore: level.as_ref().is_some_and(|l| l.hardcore),
            version: level.and_then(|l| l.version),
            size: fs_util::dir_size(&dir),
            icon: read_icon(&dir),
            folder,
        });
    }
    worlds.sort_by(|a, b| {
        b.last_played
            .cmp(&a.last_played)
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });
    Ok(worlds)
}

/// The instance's worlds, most recently played first.
pub async fn list(game_dir: &Path) -> Result<Vec<World>> {
    let game_dir = game_dir.to_path_buf();
    tokio::task::spawn_blocking(move || list_blocking(&game_dir))
        .await
        .map_err(|e| Error::Other(e.to_string()))?
}

/// Move a world to the Recycle Bin. The game must not be running.
pub async fn delete(game_dir: &Path, folder: &str) -> Result<()> {
    let dir = fs_util::child(&saves_dir(game_dir), folder)?;
    if !dir.join("level.dat").is_file() {
        return Err(Error::NotFound(format!("world {folder}")));
    }
    fs_util::trash(dir).await
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::nbt::tests::{compound, root, string};

    fn level(name: &str, last_played_ms: i64, game_type: i32, modern_hardcore: bool) -> Vec<u8> {
        let mut entries = vec![
            (8, "LevelName", string(name)),
            (4, "LastPlayed", last_played_ms.to_be_bytes().to_vec()),
            (3, "GameType", game_type.to_be_bytes().to_vec()),
            (10, "Version", compound(&[(8, "Name", string("26.3"))])),
        ];
        if modern_hardcore {
            entries.push((
                10,
                "difficulty_settings",
                compound(&[(1, "hardcore", vec![1])]),
            ));
        } else {
            entries.push((1, "hardcore", vec![0]));
        }
        root(compound(&[(10, "Data", compound(&entries))]))
    }

    fn write_world(game_dir: &Path, folder: &str, level_dat: &[u8]) {
        let dir = saves_dir(game_dir).join(folder);
        std::fs::create_dir_all(dir.join("region")).unwrap();
        std::fs::write(dir.join("level.dat"), level_dat).unwrap();
        std::fs::write(dir.join("region/r.0.0.mca"), [0u8; 1000]).unwrap();
    }

    #[tokio::test]
    async fn lists_worlds_newest_first() {
        let dir = tempfile::tempdir().unwrap();
        assert!(list(dir.path()).await.unwrap().is_empty());

        write_world(
            dir.path(),
            "old",
            &level("Old one", 1_700_000_000_000, 0, false),
        );
        write_world(
            dir.path(),
            "new",
            &level("Hardcore!", 1_794_270_895_191, 1, true),
        );
        write_world(dir.path(), "broken", b"not nbt");
        std::fs::create_dir_all(saves_dir(dir.path()).join("not-a-world")).unwrap();
        std::fs::write(saves_dir(dir.path()).join("new/icon.png"), b"png").unwrap();

        let worlds = list(dir.path()).await.unwrap();
        let folders: Vec<_> = worlds.iter().map(|w| w.folder.as_str()).collect();
        assert_eq!(folders, ["new", "old", "broken"]);

        let new = &worlds[0];
        assert_eq!(new.name, "Hardcore!");
        assert_eq!(new.last_played, Some(1_794_270_895));
        assert_eq!(new.game_mode, Some("creative"));
        assert!(new.hardcore);
        assert_eq!(new.version.as_deref(), Some("26.3"));
        assert!(new.size > 1000);
        assert_eq!(new.icon.as_deref(), Some("data:image/png;base64,cG5n"));

        assert_eq!(worlds[1].game_mode, Some("survival"));
        assert!(!worlds[1].hardcore && worlds[1].icon.is_none());
        // Unreadable: named after its folder, with nothing else known.
        assert_eq!(worlds[2].name, "broken");
        assert!(worlds[2].last_played.is_none() && worlds[2].game_mode.is_none());
    }

    #[tokio::test]
    async fn delete_refuses_anything_but_a_world() {
        let dir = tempfile::tempdir().unwrap();
        write_world(dir.path(), "keep", &level("Keep", 1, 0, false));
        std::fs::create_dir_all(saves_dir(dir.path()).join("empty")).unwrap();

        for bad in [
            "..",
            "",
            "keep/region",
            "..\\saves\\keep",
            "empty",
            "missing",
            "keep/",
        ] {
            assert!(delete(dir.path(), bad).await.is_err(), "{bad:?}");
        }
        assert!(saves_dir(dir.path()).join("keep/level.dat").is_file());
    }
}
