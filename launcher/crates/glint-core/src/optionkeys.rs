//! Which settings a Minecraft version's `options.txt` has.
//!
//! The game names each setting in the class that reads the file, and the names of its
//! own keybinds too, so that class's text constants are the list. In versions whose
//! code is obfuscated the class has another name; it is the one that mentions
//! `options.txt`.
//!
//! Used when settings move between Minecraft versions, to leave out the ones the other
//! version doesn't have and say which they were.

use std::{
    collections::HashSet,
    io::Read,
    path::{Path, PathBuf},
};

use crate::{Error, Result, fs_util, packformat, paths::Paths};

const OPTIONS_CLASS: &str = "net/minecraft/client/Options.class";
const OPTIONS_FILE: &[u8] = b"options.txt";
/// A setting every version has had, to tell the right class from a lookalike.
const ALWAYS_THERE: &str = "fov";

/// Lines the game builds from a prefix and a name kept elsewhere (a sound category, a
/// part of the skin). They can't be checked, and have hardly ever changed.
const UNCHECKED_PREFIXES: &[&str] = &["soundCategory_", "modelPart_"];
const KEYBIND_PREFIX: &str = "key_";

/// The names a version's options class mentions: its settings, and its keybinds
/// without the `key_` they are saved under.
#[derive(Debug, Clone, Default)]
pub struct Keys(HashSet<String>);

impl Keys {
    pub fn contains(&self, name: &str) -> bool {
        self.0.contains(name)
    }

    #[cfg(test)]
    pub(crate) fn of(names: &[&str]) -> Self {
        Self(names.iter().map(|n| (*n).to_string()).collect())
    }
}

/// Whether a line of `options.txt` saved under `key` belongs in a game that has the
/// settings in `target`.
///
/// Mods save keybinds (and now and then a setting) in the same file, and the game
/// can't be asked about those, so only the game's own are ever left out: a name the
/// source version had and the target doesn't. Without the source's list, a setting the
/// target doesn't have is left out, and every keybind is kept.
pub fn fits(key: &str, target: &Keys, source: Option<&Keys>) -> bool {
    if UNCHECKED_PREFIXES.iter().any(|p| key.starts_with(p)) {
        return true;
    }
    let name = key.strip_prefix(KEYBIND_PREFIX).unwrap_or(key);
    if target.contains(name) {
        return true;
    }
    match source {
        Some(source) => !source.contains(name),
        None => key.starts_with(KEYBIND_PREFIX),
    }
}

/// The text constants of a compiled Java class. `None` if it isn't one.
fn class_strings(bytes: &[u8]) -> Option<HashSet<String>> {
    let u16_at = |at: usize| Some(u16::from_be_bytes([*bytes.get(at)?, *bytes.get(at + 1)?]));
    if bytes.get(..4)? != [0xCA, 0xFE, 0xBA, 0xBE] {
        return None;
    }
    let count = u16_at(8)?;
    let mut at = 10;
    let mut strings = HashSet::new();
    let mut index = 1;
    while index < count {
        let tag = *bytes.get(at)?;
        at += 1;
        match tag {
            1 => {
                let len = usize::from(u16_at(at)?);
                at += 2;
                strings.insert(String::from_utf8_lossy(bytes.get(at..at + len)?).into_owned());
                at += len;
            }
            3 | 4 | 9 | 10 | 11 | 12 | 17 | 18 => at += 4,
            // Longs and doubles take two places in the table.
            5 | 6 => {
                at += 8;
                index += 1;
            }
            7 | 8 | 16 | 19 | 20 => at += 2,
            15 => at += 3,
            _ => return None,
        }
        index += 1;
    }
    Some(strings)
}

fn contains(haystack: &[u8], needle: &[u8]) -> bool {
    haystack.windows(needle.len()).any(|w| w == needle)
}

fn keys_of_class(bytes: &[u8]) -> Option<Keys> {
    let strings = class_strings(bytes)?;
    strings.contains(ALWAYS_THERE).then_some(Keys(strings))
}

fn read_jar(jar: &Path) -> Result<Keys> {
    let unreadable = || Error::Other("couldn't read the game's list of settings".into());
    let mut zip = zip::ZipArchive::new(std::fs::File::open(jar)?).map_err(|_| unreadable())?;
    let mut bytes = Vec::new();
    if let Ok(mut entry) = zip.by_name(OPTIONS_CLASS) {
        entry.read_to_end(&mut bytes)?;
        return keys_of_class(&bytes).ok_or_else(unreadable);
    }
    // An obfuscated version: look through its classes for the one.
    for index in 0..zip.len() {
        let Ok(mut entry) = zip.by_index(index) else {
            continue;
        };
        if !entry.name().is_ok_and(|name| name.ends_with(".class")) {
            continue;
        }
        bytes.clear();
        if entry.read_to_end(&mut bytes).is_err() || !contains(&bytes, OPTIONS_FILE) {
            continue;
        }
        if let Some(keys) = keys_of_class(&bytes) {
            return Ok(keys);
        }
    }
    Err(unreadable())
}

fn cache_file(paths: &Paths, mc_version: &str) -> PathBuf {
    paths
        .meta_dir()
        .join("optionkeys")
        .join(format!("{mc_version}.json"))
}

/// The settings `mc_version` has, read from its client jar and remembered. With
/// `download`, a version that hasn't been installed yet has its jar fetched first
/// (launching needs it anyway); without, such a version is `Ok(None)`.
pub async fn of_version(
    client: &reqwest::Client,
    paths: &Paths,
    mc_version: &str,
    download: bool,
) -> Result<Option<Keys>> {
    let cache = cache_file(paths, mc_version);
    if let Ok(Some(names)) = fs_util::read_json_opt::<HashSet<String>>(&cache).await
        && names.contains(ALWAYS_THERE)
    {
        return Ok(Some(Keys(names)));
    }
    let jar = if download {
        packformat::client_jar(client, paths, mc_version).await?
    } else {
        let jar = packformat::client_jar_path(paths, mc_version);
        if !tokio::fs::try_exists(&jar).await.unwrap_or(false) {
            return Ok(None);
        }
        jar
    };
    let keys = tokio::task::spawn_blocking(move || read_jar(&jar))
        .await
        .map_err(|e| Error::Other(e.to_string()))??;
    // Only saves time on the next copy, so failing to save it isn't a failure.
    let _ = fs_util::write_json(&cache, &keys.0).await;
    Ok(Some(keys))
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::packformat::tests::write_zip_bytes;

    /// A compiled class holding just these text constants, and a number between them
    /// to step over.
    pub(crate) fn class_with(strings: &[&str]) -> Vec<u8> {
        let mut bytes = vec![0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, 65];
        // One more than the places used: a long takes two.
        let count = u16::try_from(strings.len() + 3).unwrap();
        bytes.extend(count.to_be_bytes());
        bytes.push(5);
        bytes.extend(7u64.to_be_bytes());
        for string in strings {
            bytes.push(1);
            bytes.extend(u16::try_from(string.len()).unwrap().to_be_bytes());
            bytes.extend(string.as_bytes());
        }
        bytes
    }

    /// Stands in for a version's client jar, so nothing is downloaded.
    pub(crate) fn write_jar(paths: &Paths, mc_version: &str, names: &[&str]) {
        write_zip_bytes(
            &packformat::client_jar_path(paths, mc_version),
            OPTIONS_CLASS,
            &class_with(names),
        );
    }

    #[test]
    fn reads_the_text_constants_of_a_class() {
        let strings = class_strings(&class_with(&["fov", "key.jump"])).unwrap();
        assert!(strings.contains("fov") && strings.contains("key.jump"));
        assert_eq!(strings.len(), 2);
        assert!(class_strings(b"not a class").is_none());
        // Cut short: not half a list.
        let whole = class_with(&["fov"]);
        assert!(class_strings(&whole[..whole.len() - 1]).is_none());
    }

    #[test]
    fn only_the_games_own_settings_are_left_out() {
        let target = Keys::of(&["fov", "key.jump"]);
        let source = Keys::of(&["fov", "key.jump", "oldSetting", "key.old"]);
        for (key, with_source, without) in [
            ("fov", true, true),
            ("key_key.jump", true, true),
            // The source version's own, gone from the target.
            ("oldSetting", false, false),
            ("key_key.old", false, true),
            // A mod's: neither version's game knows it.
            ("key_key.glintclient.menu", true, true),
            ("modSetting", true, false),
            ("soundCategory_master", true, true),
            ("modelPart_cape", true, true),
        ] {
            assert_eq!(fits(key, &target, Some(&source)), with_source, "{key}");
            assert_eq!(fits(key, &target, None), without, "{key} without a source");
        }
    }

    #[tokio::test]
    async fn reads_a_jar_once_and_finds_an_obfuscated_class() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        assert!(
            of_version(&client, &paths, "26.3", false)
                .await
                .unwrap()
                .is_none()
        );

        write_jar(&paths, "26.3", &["fov", "newSetting"]);
        let keys = of_version(&client, &paths, "26.3", false)
            .await
            .unwrap()
            .unwrap();
        assert!(keys.contains("newSetting") && !keys.contains("other"));
        // Remembered: the jar isn't needed again.
        std::fs::remove_file(packformat::client_jar_path(&paths, "26.3")).unwrap();
        assert!(
            of_version(&client, &paths, "26.3", false)
                .await
                .unwrap()
                .unwrap()
                .contains("newSetting")
        );

        // Under another name, among classes that aren't it.
        let jar = packformat::client_jar_path(&paths, "1.21.1");
        std::fs::create_dir_all(jar.parent().unwrap()).unwrap();
        let mut zip = zip::ZipWriter::new(std::fs::File::create(&jar).unwrap());
        let options = zip::write::SimpleFileOptions::default();
        for (name, strings) in [
            ("a.class", vec!["fov", "elsewhere"]),
            ("b.class", vec!["options.txt", "no settings here"]),
            ("fxo.class", vec!["options.txt", "fov", "oldSetting"]),
        ] {
            use std::io::Write;
            zip.start_file(name, options).unwrap();
            zip.write_all(&class_with(&strings)).unwrap();
        }
        zip.finish().unwrap();
        let keys = of_version(&client, &paths, "1.21.1", false)
            .await
            .unwrap()
            .unwrap();
        assert!(keys.contains("oldSetting") && !keys.contains("elsewhere"));
    }
}
