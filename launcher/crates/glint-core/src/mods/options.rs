//! The resource pack list in the game's `options.txt`.
//!
//! A pack in the `resourcepacks` folder is only *available*; the game applies the ones
//! named in `resourcePacks:[...]`, in order, the last having the highest priority.
//! Minecraft writes this file on exit and reads it on start, so it must only be
//! changed while the game is stopped.

use std::path::{Path, PathBuf};

use crate::Result;

const KEY: &str = "resourcePacks:";
/// The game names a pack from the folder as `file/<filename>`.
const FILE_PREFIX: &str = "file/";

pub fn options_path(game_dir: &Path) -> PathBuf {
    game_dir.join("options.txt")
}

async fn read(game_dir: &Path) -> Result<String> {
    match tokio::fs::read_to_string(options_path(game_dir)).await {
        Ok(text) => Ok(text),
        // Never launched: no options yet.
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(String::new()),
        Err(e) => Err(e.into()),
    }
}

fn parse_list(text: &str) -> Vec<String> {
    text.lines()
        .find_map(|line| line.strip_prefix(KEY))
        .and_then(|value| serde_json::from_str::<Vec<String>>(value.trim()).ok())
        .unwrap_or_default()
}

/// Filenames of packs from the folder that the game has turned on, in load order.
pub async fn active_packs(game_dir: &Path) -> Result<Vec<String>> {
    Ok(parse_list(&read(game_dir).await?)
        .into_iter()
        .filter_map(|entry| entry.strip_prefix(FILE_PREFIX).map(str::to_string))
        .collect())
}

/// `text` with the pack list replaced, keeping every other line as it was. A missing
/// line is added; the game fills in defaults for anything else that's missing.
fn with_list(text: &str, list: &[String]) -> String {
    let line = format!("{KEY}{}", serde_json::to_string(list).unwrap_or_default());
    let mut lines: Vec<String> = text.lines().map(str::to_string).collect();
    match lines.iter().position(|l| l.starts_with(KEY)) {
        Some(index) => lines[index] = line,
        None => lines.push(line),
    }
    let mut out = lines.join("\n");
    out.push('\n');
    out
}

/// Which parts of one options file go into another.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Take {
    pub keybinds: bool,
    /// Every setting that isn't a keybind: video, sound, controls, chat and the rest.
    pub game: bool,
    /// Which resource packs are on.
    pub packs: bool,
}

impl Take {
    pub const ALL: Take = Take {
        keybinds: true,
        game: true,
        packs: true,
    };

    pub fn any(self) -> bool {
        self.keybinds || self.game || self.packs
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Part {
    /// The format the file was saved in, which is what lets another Minecraft version
    /// upgrade old settings.
    Version,
    Keybinds,
    Game,
    Packs,
    Server,
}

fn key_of(line: &str) -> &str {
    line.split_once(':').map_or(line, |(key, _)| key)
}

fn part_of(key: &str) -> Part {
    match key {
        "version" => Part::Version,
        "lastServer" => Part::Server,
        "resourcePacks" | "incompatibleResourcePacks" => Part::Packs,
        key if key.starts_with("key_") => Part::Keybinds,
        _ => Part::Game,
    }
}

/// The format version a file says it was saved in.
pub(crate) fn version(text: &str) -> Option<String> {
    text.lines()
        .find_map(|line| line.strip_prefix("version:"))
        .map(|value| value.trim().to_string())
}

/// A file's keybinds (without the `key_` they are saved under) or its other
/// settings, as names and values. Not its version, pack lists or last server.
pub(crate) fn entries(text: &str, keybinds: bool) -> Vec<(String, String)> {
    let wanted = if keybinds { Part::Keybinds } else { Part::Game };
    text.lines()
        .filter_map(|line| line.split_once(':'))
        .filter(|(key, _)| part_of(key) == wanted)
        .map(|(key, value)| {
            let name = key.strip_prefix("key_").filter(|_| keybinds).unwrap_or(key);
            (name.to_string(), value.to_string())
        })
        .collect()
}

/// A pack list line with only the packs `has_pack` knows. A listed pack that isn't
/// there would just be dropped by the game with a warning. A list that isn't valid is
/// left for the game to sort out.
fn only_packs_present(line: &str, has_pack: &impl Fn(&str) -> bool) -> String {
    let Some((key, value)) = line.split_once(':') else {
        return line.to_string();
    };
    let Ok(list) = serde_json::from_str::<Vec<String>>(value.trim()) else {
        return line.to_string();
    };
    let kept: Vec<String> = list
        .into_iter()
        .filter(|entry| entry.strip_prefix(FILE_PREFIX).is_none_or(has_pack))
        .collect();
    format!("{key}:{}", serde_json::to_string(&kept).unwrap_or_default())
}

/// One instance's options rewritten for use in another. The parts in `take` come from
/// `source`; everything else stays as `target` had it, and the last-joined server
/// always does: it belongs with the server list, not the settings.
///
/// `fits` says whether the other instance's game has a setting or keybind, by the name
/// it is saved under. Those it doesn't have are left out and returned. Packs from the
/// folder are only listed if `has_pack` says the other instance has that file.
///
/// The file's `version:` comes with the game settings, and otherwise stays the
/// target's if it has one.
pub fn merge(
    source: &str,
    target: &str,
    take: Take,
    has_pack: impl Fn(&str) -> bool,
    fits: impl Fn(&str) -> bool,
) -> (String, Vec<String>) {
    let target_has_version = target.lines().any(|l| part_of(key_of(l)) == Part::Version);
    let taken = |part: Part| match part {
        Part::Version => take.game || !target_has_version,
        Part::Keybinds => take.keybinds,
        Part::Game => take.game,
        Part::Packs => take.packs,
        Part::Server => false,
    };
    let mut lines = Vec::new();
    let mut left_out = Vec::new();
    for line in source.lines().filter(|l| !l.trim().is_empty()) {
        let key = key_of(line);
        let part = part_of(key);
        if !taken(part) {
            continue;
        }
        match part {
            Part::Keybinds | Part::Game if !fits(key) => left_out.push(key.to_string()),
            Part::Packs => lines.push(only_packs_present(line, &has_pack)),
            _ => lines.push(line.to_string()),
        }
    }
    lines.extend(
        target
            .lines()
            .filter(|l| !l.trim().is_empty() && !taken(part_of(key_of(l))))
            .map(str::to_string),
    );
    let mut out = lines.join("\n");
    out.push('\n');
    (out, left_out)
}

/// Turn a pack from the folder on (appended, so it takes priority) or off.
pub async fn set_active(game_dir: &Path, filename: &str, active: bool) -> Result<()> {
    let text = read(game_dir).await?;
    let entry = format!("{FILE_PREFIX}{filename}");
    let mut list = parse_list(&text);
    list.retain(|e| e != &entry);
    if active {
        list.push(entry);
    }
    tokio::fs::create_dir_all(game_dir).await?;
    tokio::fs::write(options_path(game_dir), with_list(&text, &list)).await?;
    Ok(())
}

/// Rename a pack's entry, for a pack that was updated to a file with another name.
pub async fn rename(game_dir: &Path, from: &str, to: &str) -> Result<()> {
    let text = read(game_dir).await?;
    let from = format!("{FILE_PREFIX}{from}");
    let mut list = parse_list(&text);
    let Some(index) = list.iter().position(|e| e == &from) else {
        return Ok(());
    };
    list[index] = format!("{FILE_PREFIX}{to}");
    tokio::fs::write(options_path(game_dir), with_list(&text, &list)).await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = "version:4325\nfov:0.0\nresourcePacks:[\"vanilla\",\"fabric\",\"file/Faithful 32x.zip\"]\nincompatibleResourcePacks:[]\nlang:en_us\n";

    #[test]
    fn parses_only_folder_packs() {
        let list = parse_list(SAMPLE);
        assert_eq!(list, ["vanilla", "fabric", "file/Faithful 32x.zip"]);
        assert_eq!(parse_list("fov:0.0\n"), Vec::<String>::new());
        assert_eq!(parse_list("resourcePacks:not json\n"), Vec::<String>::new());
    }

    #[test]
    fn replaces_the_line_in_place_or_appends() {
        let out = with_list(SAMPLE, &["vanilla".to_string(), "file/a.zip".to_string()]);
        assert!(out.contains("version:4325\nfov:0.0\nresourcePacks:[\"vanilla\",\"file/a.zip\"]\nincompatibleResourcePacks:[]\nlang:en_us\n"));
        assert_eq!(out.lines().count(), 5);

        let out = with_list("fov:0.0\n", &["file/a.zip".to_string()]);
        assert_eq!(out, "fov:0.0\nresourcePacks:[\"file/a.zip\"]\n");
        assert_eq!(with_list("", &[]), "resourcePacks:[]\n");
    }

    #[tokio::test]
    async fn set_active_roundtrips_without_a_file() {
        let dir = tempfile::tempdir().unwrap();
        let game = dir.path().join("minecraft");
        assert!(active_packs(&game).await.unwrap().is_empty());

        set_active(&game, "a.zip", true).await.unwrap();
        set_active(&game, "b.zip", true).await.unwrap();
        assert_eq!(active_packs(&game).await.unwrap(), ["a.zip", "b.zip"]);

        // Turning on again moves it to the top of the order rather than duplicating.
        set_active(&game, "a.zip", true).await.unwrap();
        assert_eq!(active_packs(&game).await.unwrap(), ["b.zip", "a.zip"]);

        set_active(&game, "b.zip", false).await.unwrap();
        set_active(&game, "missing.zip", false).await.unwrap();
        assert_eq!(active_packs(&game).await.unwrap(), ["a.zip"]);

        rename(&game, "a.zip", "a2.zip").await.unwrap();
        rename(&game, "nope.zip", "x.zip").await.unwrap();
        assert_eq!(active_packs(&game).await.unwrap(), ["a2.zip"]);
    }

    #[test]
    fn merge_keeps_settings_but_not_missing_packs_or_the_last_server() {
        let source = "version:4325\nfov:0.5\nresourcePacks:[\"vanilla\",\"fabric\",\"file/Kept.zip\",\"file/Skipped.zip\"]\nincompatibleResourcePacks:[\"file/Skipped.zip\",\"file/Kept.zip\"]\nlastServer:old.example\nkey_key.jump:key.keyboard.space\n";
        let (out, left_out) = merge(
            source,
            "fov:1.0\nlastServer:mine.example\n",
            Take::ALL,
            |pack| pack == "Kept.zip",
            |_| true,
        );
        assert_eq!(
            out,
            "version:4325\nfov:0.5\nresourcePacks:[\"vanilla\",\"fabric\",\"file/Kept.zip\"]\nincompatibleResourcePacks:[\"file/Kept.zip\"]\nkey_key.jump:key.keyboard.space\nlastServer:mine.example\n"
        );
        assert!(left_out.is_empty());
        // A target that never joined a server gets none, rather than the source's.
        let (out, _) = merge(source, "", Take::ALL, |_| false, |_| true);
        assert!(!out.contains("lastServer"));
        assert!(out.contains("resourcePacks:[\"vanilla\",\"fabric\"]\n"));
        // A list that isn't valid is left for the game to sort out.
        assert_eq!(
            merge("resourcePacks:oops\n", "", Take::ALL, |_| true, |_| true).0,
            "resourcePacks:oops\n"
        );
    }

    #[test]
    fn merge_takes_only_the_parts_asked_for() {
        let source = "version:4325\nfov:0.5\nresourcePacks:[\"file/Theirs.zip\"]\nkey_key.jump:key.keyboard.j\nkey_key.old:key.keyboard.o\noldSetting:1\n";
        let target = "version:4700\nfov:1.0\ngamma:0.3\nresourcePacks:[\"file/Mine.zip\"]\nkey_key.jump:key.keyboard.space\nkey_key.sneak:key.keyboard.c\nlastServer:mine.example\n";
        let fits = |key: &str| !key.to_lowercase().contains("old");
        let only = |keybinds, game, packs| Take {
            keybinds,
            game,
            packs,
        };

        // Keybinds alone: the target's own settings, packs and file version stay. A
        // keybind the source doesn't mention goes back to the game's default.
        let (out, left_out) = merge(source, target, only(true, false, false), |_| true, fits);
        assert_eq!(
            out,
            "key_key.jump:key.keyboard.j\nversion:4700\nfov:1.0\ngamma:0.3\nresourcePacks:[\"file/Mine.zip\"]\nlastServer:mine.example\n"
        );
        assert_eq!(left_out, ["key_key.old"]);

        // Game settings alone: the file version comes with them.
        let (out, left_out) = merge(source, target, only(false, true, false), |_| true, fits);
        assert_eq!(
            out,
            "version:4325\nfov:0.5\nresourcePacks:[\"file/Mine.zip\"]\nkey_key.jump:key.keyboard.space\nkey_key.sneak:key.keyboard.c\nlastServer:mine.example\n"
        );
        assert_eq!(left_out, ["oldSetting"]);

        // Into an instance that has never run: the source's version says how to read
        // the keybinds.
        let (out, _) = merge(source, "", only(true, false, false), |_| true, fits);
        assert_eq!(out, "version:4325\nkey_key.jump:key.keyboard.j\n");

        assert!(Take::ALL.any() && !only(false, false, false).any());
    }

    #[tokio::test]
    async fn other_settings_survive() {
        let dir = tempfile::tempdir().unwrap();
        std::fs::write(dir.path().join("options.txt"), SAMPLE).unwrap();
        set_active(dir.path(), "New.zip", true).await.unwrap();
        let text = std::fs::read_to_string(dir.path().join("options.txt")).unwrap();
        assert!(text.starts_with("version:4325\nfov:0.0\n"));
        assert!(text.contains("\nlang:en_us\n"));
        assert_eq!(
            active_packs(dir.path()).await.unwrap(),
            ["Faithful 32x.zip", "New.zip"]
        );
    }
}
