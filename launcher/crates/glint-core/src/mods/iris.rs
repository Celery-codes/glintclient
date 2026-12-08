//! Which shader pack Iris has selected, kept in `config/iris.properties`.
//!
//! A pack in the `shaderpacks` folder is only *available*. Iris loads the one named by
//! `shaderPack`, and only while `enableShaders` isn't `false`, so one pack is on at a
//! time. Iris reads the file on start and rewrites it when the player changes shader
//! settings, so it must only be changed while the game is stopped.

use std::path::{Path, PathBuf};

use crate::{Result, fs_util};

const PACK: &str = "shaderPack";
const ENABLED: &str = "enableShaders";

pub fn config_path(game_dir: &Path) -> PathBuf {
    game_dir.join("config").join("iris.properties")
}

async fn read(game_dir: &Path) -> Result<String> {
    match tokio::fs::read_to_string(config_path(game_dir)).await {
        Ok(text) => Ok(text),
        // Iris hasn't run here yet: no settings.
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(String::new()),
        Err(e) => Err(e.into()),
    }
}

/// Undo the escaping Java uses in `.properties` values.
fn unescape(value: &str) -> String {
    let mut units: Vec<u16> = Vec::with_capacity(value.len());
    let mut chars = value.chars();
    let push = |c: char, units: &mut Vec<u16>| {
        let mut buffer = [0; 2];
        units.extend_from_slice(c.encode_utf16(&mut buffer));
    };
    while let Some(c) = chars.next() {
        if c != '\\' {
            push(c, &mut units);
            continue;
        }
        match chars.next() {
            Some('u') => {
                let hex: String = chars.by_ref().take(4).collect();
                units.push(u16::from_str_radix(&hex, 16).unwrap_or(0xFFFD));
            }
            Some('t') => push('\t', &mut units),
            Some('n') => push('\n', &mut units),
            Some('r') => push('\r', &mut units),
            Some('f') => push('\u{c}', &mut units),
            Some(other) => push(other, &mut units),
            None => {}
        }
    }
    String::from_utf16_lossy(&units)
}

/// Escape a value the way Java's `Properties.store` does, so Iris reads back exactly
/// the file name that was written.
fn escape(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for (index, c) in value.chars().enumerate() {
        match c {
            ' ' if index == 0 => out.push_str("\\ "),
            '\\' | '=' | ':' | '#' | '!' => {
                out.push('\\');
                out.push(c);
            }
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\u{c}' => out.push_str("\\f"),
            ' '..='~' => out.push(c),
            _ => {
                let mut buffer = [0; 2];
                for unit in c.encode_utf16(&mut buffer) {
                    out.push_str(&format!("\\u{unit:04X}"));
                }
            }
        }
    }
    out
}

/// The key and raw value of a `key=value` line; `None` for comments and blank lines.
fn split_line(line: &str) -> Option<(&str, &str)> {
    let line = line.trim_start();
    if line.is_empty() || line.starts_with(['#', '!']) {
        return None;
    }
    let (key, value) = line.split_once(['=', ':'])?;
    Some((key.trim_end(), value.trim_start()))
}

fn value_of(text: &str, key: &str) -> Option<String> {
    text.lines()
        .filter_map(split_line)
        .find(|(k, _)| *k == key)
        .map(|(_, value)| unescape(value))
}

fn parse_active(text: &str) -> Option<String> {
    if value_of(text, ENABLED).as_deref() == Some("false") {
        return None;
    }
    value_of(text, PACK).filter(|name| !name.is_empty())
}

/// The file name of the shader pack that is switched on, if any.
pub async fn active_pack(game_dir: &Path) -> Result<Option<String>> {
    Ok(parse_active(&read(game_dir).await?))
}

/// `text` with one key set, keeping every other line as it was. A missing key is
/// added; Iris fills in defaults for anything else that's missing.
fn with_value(text: &str, key: &str, value: &str) -> String {
    let line = format!("{key}={}", escape(value));
    let mut lines: Vec<String> = text.lines().map(str::to_string).collect();
    match lines
        .iter()
        .position(|l| split_line(l).is_some_and(|(k, _)| k == key))
    {
        Some(index) => lines[index] = line,
        None => lines.push(line),
    }
    let mut out = lines.join("\n");
    out.push('\n');
    out
}

/// Switch shaders to `filename`, or off with `None`. Turning them off leaves Iris's
/// own choice of pack alone, so the in-game toggle brings the same one back.
pub async fn set_active(game_dir: &Path, filename: Option<&str>) -> Result<()> {
    let mut text = read(game_dir).await?;
    if let Some(filename) = filename {
        text = with_value(&text, PACK, filename);
    }
    text = with_value(
        &text,
        ENABLED,
        if filename.is_some() { "true" } else { "false" },
    );
    fs_util::write_atomic(&config_path(game_dir), text.as_bytes()).await
}

/// Point Iris at a pack's new file name, for a pack that was updated. The settings the
/// player chose for the pack, which Iris keeps in `<pack>.txt` beside it, move along.
pub async fn rename(game_dir: &Path, packs_dir: &Path, from: &str, to: &str) -> Result<()> {
    let text = read(game_dir).await?;
    if value_of(&text, PACK).as_deref() == Some(from) {
        fs_util::write_atomic(
            &config_path(game_dir),
            with_value(&text, PACK, to).as_bytes(),
        )
        .await?;
    }
    let _ = tokio::fs::rename(
        packs_dir.join(format!("{from}.txt")),
        packs_dir.join(format!("{to}.txt")),
    )
    .await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = "#This file stores configuration options for Iris\n#Tue Nov 10 16:00:00 PST 2026\ncolorSpace=SRGB\nshaderPack=Complementary Unbound \\= r5.zip\nenableShaders=true\nmaxShadowRenderDistance=32\n";

    #[test]
    fn reads_the_selected_pack() {
        assert_eq!(
            parse_active(SAMPLE).as_deref(),
            Some("Complementary Unbound = r5.zip")
        );
        assert_eq!(parse_active(""), None);
        assert_eq!(parse_active("shaderPack=\nenableShaders=true\n"), None);
        assert_eq!(
            parse_active("shaderPack=a.zip\nenableShaders=false\n"),
            None
        );
        // Iris treats a missing switch as on.
        assert_eq!(
            parse_active("shaderPack = a.zip\n").as_deref(),
            Some("a.zip")
        );
        assert_eq!(parse_active("#shaderPack=a.zip\n"), None);
    }

    #[test]
    fn escaping_round_trips() {
        for name in [
            "Plain_v1.2.zip",
            " leading and inner spaces.zip",
            "odd=name:with#marks!.zip",
            "back\\slash.zip",
            "Caf\u{e9} \u{1F600}.zip",
        ] {
            assert_eq!(unescape(&escape(name)), name, "{name:?}");
        }
        assert_eq!(escape("a b=c"), "a b\\=c");
        assert_eq!(escape("\u{e9}"), "\\u00E9");
    }

    #[tokio::test]
    async fn switches_packs_and_keeps_other_settings() {
        let dir = tempfile::tempdir().unwrap();
        let game = dir.path();
        assert_eq!(active_pack(game).await.unwrap(), None);

        // No file yet: one is made with just what's needed.
        set_active(game, Some("A.zip")).await.unwrap();
        assert_eq!(active_pack(game).await.unwrap().as_deref(), Some("A.zip"));

        std::fs::write(config_path(game), SAMPLE).unwrap();
        set_active(game, Some("B pack.zip")).await.unwrap();
        assert_eq!(
            active_pack(game).await.unwrap().as_deref(),
            Some("B pack.zip")
        );
        let text = std::fs::read_to_string(config_path(game)).unwrap();
        assert!(text.starts_with("#This file stores configuration options for Iris\n"));
        assert!(text.contains("\ncolorSpace=SRGB\nshaderPack=B pack.zip\nenableShaders=true\nmaxShadowRenderDistance=32\n"));
        assert_eq!(text.lines().count(), 6);

        set_active(game, None).await.unwrap();
        assert_eq!(active_pack(game).await.unwrap(), None);
        // Off, but Iris still remembers which pack.
        assert_eq!(
            value_of(&std::fs::read_to_string(config_path(game)).unwrap(), PACK).as_deref(),
            Some("B pack.zip")
        );
    }

    #[tokio::test]
    async fn rename_follows_the_file() {
        let dir = tempfile::tempdir().unwrap();
        let game = dir.path();
        let packs = game.join("shaderpacks");
        std::fs::create_dir_all(&packs).unwrap();
        std::fs::write(packs.join("old.zip.txt"), "SHADOWS=true").unwrap();
        set_active(game, Some("old.zip")).await.unwrap();

        rename(game, &packs, "old.zip", "new.zip").await.unwrap();
        assert_eq!(active_pack(game).await.unwrap().as_deref(), Some("new.zip"));
        assert!(packs.join("new.zip.txt").is_file());

        // A pack that isn't the selected one leaves the selection alone.
        rename(game, &packs, "other.zip", "other2.zip")
            .await
            .unwrap();
        assert_eq!(active_pack(game).await.unwrap().as_deref(), Some("new.zip"));
    }
}
