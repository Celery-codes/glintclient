//! Resource pack format numbers: which one a Minecraft version uses, and which ones a
//! pack says it supports.
//!
//! Each Minecraft version reads one resource pack format. A pack declares the formats
//! it was made for in its `pack.mcmeta`; outside that range the game lists it as
//! incompatible.

use std::{io::Read, path::Path};

use serde_json::Value;

use crate::{
    Error, Result,
    download::{self, Download, Hash},
    meta::mojang,
    paths::Paths,
};

/// A format as `(major, minor)`. Versions before 1.21.9 only have a major number.
pub type Format = (u32, u32);

/// The formats a pack supports, both ends included.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Supported {
    pub min: Format,
    pub max: Format,
}

impl Supported {
    pub fn includes(&self, format: Format) -> bool {
        self.min <= format && format <= self.max
    }
}

fn number(value: &Value) -> Option<u32> {
    value.as_u64().and_then(|n| u32::try_from(n).ok())
}

/// A format written as `N` or `[major, minor]`. A bare number as an upper bound covers
/// every minor version of it, so `open_minor` says what to fill in.
fn format(value: &Value, open_minor: u32) -> Option<Format> {
    match value {
        Value::Array(parts) => Some((
            number(parts.first()?)?,
            parts.get(1).and_then(number).unwrap_or(open_minor),
        )),
        other => Some((number(other)?, open_minor)),
    }
}

/// The last format the game reads the old way, from `pack_format` and
/// `supported_formats`. Versions after it (1.21.9 on) read `min_format` and
/// `max_format` instead, and refuse a pack that claims to support them without those.
const LAST_OLD_FORMAT: u32 = 64;
/// The first format whose game understands `supported_formats` (1.20.2). Earlier
/// versions only look at `pack_format`.
const FIRST_WITH_SUPPORTED_FORMATS: u32 = 18;

/// The range given by `min_format` and `max_format`.
fn new_style(pack: &Value) -> Option<Supported> {
    Some(Supported {
        min: format(pack.get("min_format")?, 0)?,
        max: format(pack.get("max_format")?, u32::MAX)?,
    })
}

/// The range given by `pack_format`, widened by `supported_formats` if the game
/// reading it knows that field.
fn old_style(pack: &Value, ranges_understood: bool) -> Option<Supported> {
    let whole = |min: u32, max: u32| Supported {
        min: (min, 0),
        max: (max, u32::MAX),
    };
    let widened = pack
        .get("supported_formats")
        .filter(|_| ranges_understood)
        .and_then(|formats| {
            Some(match formats {
                Value::Array(ends) => whole(number(ends.first()?)?, number(ends.get(1)?)?),
                Value::Object(ends) => whole(
                    number(ends.get("min_inclusive")?)?,
                    number(ends.get("max_inclusive")?)?,
                ),
                one => whole(number(one)?, number(one)?),
            })
        });
    widened.or_else(|| {
        pack.get("pack_format")
            .and_then(number)
            .map(|n| whole(n, n))
    })
}

/// The formats a `pack.mcmeta` supports, as the game that uses format `target` reads
/// it. The two generations of the game look at different fields, so the same file can
/// mean different things to them. `None` if it declares nothing readable.
pub fn supported(mcmeta: &Value, target: Format) -> Option<Supported> {
    let pack = mcmeta.get("pack")?;
    if target.0 > LAST_OLD_FORMAT {
        new_style(pack).or_else(|| {
            // Without the new fields the pack can't reach these versions, whatever its
            // old fields claim: the game rejects it. So its range stops at the last
            // old format.
            let old = old_style(pack, true)?;
            let max = old.max.min((LAST_OLD_FORMAT, u32::MAX));
            Some(Supported {
                min: old.min.min(max),
                max,
            })
        })
    } else {
        old_style(pack, target.0 >= FIRST_WITH_SUPPORTED_FORMATS).or_else(|| new_style(pack))
    }
}

fn parse_mcmeta(bytes: &[u8], target: Format) -> Option<Supported> {
    let text = String::from_utf8_lossy(bytes);
    // Some editors save the file with a byte order mark, which JSON doesn't allow.
    supported(
        &serde_json::from_str(text.trim_start_matches('\u{feff}')).ok()?,
        target,
    )
}

/// The formats the pack at `path` (a zip or a folder) supports, as the game using
/// `target` reads them. `None` if it has no `pack.mcmeta` that can be read, in which
/// case it isn't a usable pack.
pub fn of_pack(path: &Path, target: Format) -> Option<Supported> {
    if path.is_dir() {
        return parse_mcmeta(&std::fs::read(path.join("pack.mcmeta")).ok()?, target);
    }
    let mut zip = zip::ZipArchive::new(std::fs::File::open(path).ok()?).ok()?;
    let mut entry = zip.by_name("pack.mcmeta").ok()?;
    let mut bytes = Vec::new();
    // A real pack.mcmeta is a few hundred bytes.
    entry
        .by_ref()
        .take(1024 * 1024)
        .read_to_end(&mut bytes)
        .ok()?;
    parse_mcmeta(&bytes, target)
}

/// The resource pack format in a client jar's `version.json`.
fn parse_version_json(bytes: &[u8]) -> Option<Format> {
    let version: Value = serde_json::from_slice(bytes).ok()?;
    let pack = version.get("pack_version")?;
    if let Some(major) = pack.get("resource_major").and_then(number) {
        return Some((
            major,
            pack.get("resource_minor").and_then(number).unwrap_or(0),
        ));
    }
    // Older jars: `{"resource": N, "data": M}`, and before that just `N`.
    Some((number(pack.get("resource").unwrap_or(pack))?, 0))
}

fn read_jar_format(jar: &Path) -> Result<Format> {
    let unreadable = || Error::Other("couldn't read the game's resource pack format".into());
    let mut zip = zip::ZipArchive::new(std::fs::File::open(jar)?).map_err(|_| unreadable())?;
    let mut entry = zip.by_name("version.json").map_err(|_| unreadable())?;
    let mut bytes = Vec::new();
    entry.read_to_end(&mut bytes)?;
    parse_version_json(&bytes).ok_or_else(unreadable)
}

/// Where a version's client jar is kept.
pub fn client_jar_path(paths: &Paths, mc_version: &str) -> std::path::PathBuf {
    paths
        .version_dir(mc_version)
        .join(format!("{mc_version}.jar"))
}

/// A version's client jar, downloaded first if this version hasn't been installed yet.
/// Launching needs it anyway, so nothing is fetched twice.
pub async fn client_jar(
    client: &reqwest::Client,
    paths: &Paths,
    mc_version: &str,
) -> Result<std::path::PathBuf> {
    let jar = client_jar_path(paths, mc_version);
    if !tokio::fs::try_exists(&jar).await.unwrap_or(false) {
        let manifest = mojang::version_manifest(client, paths).await?;
        let info = mojang::version_info(client, paths, manifest.find(mc_version)?).await?;
        let item = Download {
            url: info.downloads.client.url.clone(),
            path: jar.clone(),
            hash: Some(Hash::Sha1(info.downloads.client.sha1.clone())),
            size: Some(info.downloads.client.size),
        };
        download::fetch(client, &item).await?;
    }
    Ok(jar)
}

/// The resource pack format `mc_version` uses, read from its client jar.
pub async fn of_version(
    client: &reqwest::Client,
    paths: &Paths,
    mc_version: &str,
) -> Result<Format> {
    let jar = client_jar(client, paths, mc_version).await?;
    tokio::task::spawn_blocking(move || read_jar_format(&jar))
        .await
        .map_err(|e| Error::Other(e.to_string()))?
}

#[cfg(test)]
pub(crate) mod tests {
    use std::io::Write;

    use serde_json::json;

    use super::*;

    /// A zip holding one file, for tests that need a pack or a client jar.
    pub(crate) fn write_zip(path: &Path, name: &str, contents: &str) {
        write_zip_bytes(path, name, contents.as_bytes());
    }

    pub(crate) fn write_zip_bytes(path: &Path, name: &str, contents: &[u8]) {
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        let mut zip = zip::ZipWriter::new(std::fs::File::create(path).unwrap());
        zip.start_file(name, zip::write::SimpleFileOptions::default())
            .unwrap();
        zip.write_all(contents).unwrap();
        zip.finish().unwrap();
    }

    const ANY: u32 = u32::MAX;
    /// Minecraft 1.21.1 and 26.3.
    const OLD_GAME: Format = (34, 0);
    const NEW_GAME: Format = (97, 1);

    fn range(mcmeta: Value, target: Format) -> Option<(Format, Format)> {
        supported(&mcmeta, target).map(|s| (s.min, s.max))
    }

    #[test]
    fn an_older_game_reads_the_old_fields() {
        assert_eq!(
            range(
                json!({"pack": {"pack_format": 34, "description": "x"}}),
                OLD_GAME
            ),
            Some(((34, 0), (34, ANY)))
        );
        assert_eq!(
            range(
                json!({"pack": {"pack_format": 34, "supported_formats": [18, 46]}}),
                OLD_GAME
            ),
            Some(((18, 0), (46, ANY)))
        );
        assert_eq!(
            range(
                json!({"pack": {"pack_format": 34, "supported_formats": {"min_inclusive": 22, "max_inclusive": 34}}}),
                OLD_GAME
            ),
            Some(((22, 0), (34, ANY)))
        );
        assert_eq!(
            range(
                json!({"pack": {"pack_format": 15, "supported_formats": 15}}),
                OLD_GAME
            ),
            Some(((15, 0), (15, ANY)))
        );
        // Before 1.20.2 the game didn't know about ranges at all.
        assert_eq!(
            range(
                json!({"pack": {"pack_format": 15, "supported_formats": [15, 34]}}),
                (15, 0)
            ),
            Some(((15, 0), (15, ANY)))
        );
        // A pack spanning the change: the old fields are the ones this game sees.
        assert_eq!(
            range(
                json!({"pack": {"pack_format": 64, "supported_formats": [34, 64], "min_format": 34, "max_format": 97}}),
                OLD_GAME
            ),
            Some(((34, 0), (64, ANY)))
        );
        // A pack with only the new fields is for newer games.
        let newer = range(
            json!({"pack": {"min_format": 84, "max_format": 97}}),
            OLD_GAME,
        )
        .unwrap();
        assert!(newer.0 > OLD_GAME);
        assert_eq!(
            range(json!({"pack": {"description": "no format"}}), OLD_GAME),
            None
        );
        assert_eq!(range(json!({"other": 1}), OLD_GAME), None);
    }

    #[test]
    fn a_newer_game_reads_the_new_fields() {
        assert_eq!(
            range(
                json!({"pack": {"min_format": 69, "max_format": 97}}),
                NEW_GAME
            ),
            Some(((69, 0), (97, ANY)))
        );
        assert_eq!(
            range(
                json!({"pack": {"min_format": [88, 2], "max_format": [97, 0]}}),
                NEW_GAME
            ),
            Some(((88, 2), (97, 0)))
        );
        assert_eq!(
            range(
                json!({"pack": {"pack_format": 64, "supported_formats": [34, 64], "min_format": 34, "max_format": 97}}),
                NEW_GAME
            ),
            Some(((34, 0), (97, ANY)))
        );
        // Old fields alone never reach a newer game, even when they claim to: the game
        // itself refuses such a pack ("missing mandatory fields min_format and
        // max_format"). Seen with Minecraft 26.3.
        let claimed = json!({"pack": {"pack_format": 34, "supported_formats": [15, 99]}});
        assert_eq!(range(claimed.clone(), NEW_GAME), Some(((15, 0), (64, ANY))));
        assert!(!supported(&claimed, NEW_GAME).unwrap().includes(NEW_GAME));
        assert_eq!(
            range(json!({"pack": {"pack_format": 97}}), NEW_GAME),
            Some(((64, ANY), (64, ANY)))
        );
        assert_eq!(
            range(json!({"pack": {"pack_format": 34}}), NEW_GAME),
            Some(((34, 0), (34, ANY)))
        );
        assert_eq!(
            range(json!({"pack": {"description": "no format"}}), NEW_GAME),
            None
        );
    }

    #[test]
    fn ranges_include_their_ends() {
        let pack = Supported {
            min: (88, 2),
            max: (97, 0),
        };
        assert!(pack.includes((88, 2)) && pack.includes((90, 0)) && pack.includes((97, 0)));
        assert!(!pack.includes((88, 1)) && !pack.includes((97, 1)) && !pack.includes((34, 0)));
    }

    #[test]
    fn reads_packs_and_jars_from_disk() {
        let dir = tempfile::tempdir().unwrap();
        let zipped = dir.path().join("Zipped.zip");
        write_zip(
            &zipped,
            "pack.mcmeta",
            "\u{feff}{\"pack\":{\"pack_format\":34}}",
        );
        assert_eq!(of_pack(&zipped, (34, 0)).map(|s| s.min), Some((34, 0)));

        let folder = dir.path().join("Folder");
        std::fs::create_dir_all(&folder).unwrap();
        std::fs::write(
            folder.join("pack.mcmeta"),
            r#"{"pack":{"min_format":97,"max_format":97}}"#,
        )
        .unwrap();
        assert!(of_pack(&folder, (97, 1)).unwrap().includes((97, 1)));

        let broken = dir.path().join("Broken.zip");
        write_zip(&broken, "pack.mcmeta", "not json");
        assert_eq!(of_pack(&broken, (34, 0)), None);
        let empty = dir.path().join("Empty.zip");
        write_zip(&empty, "readme.txt", "hi");
        assert_eq!(of_pack(&empty, (34, 0)), None);
        assert_eq!(of_pack(&dir.path().join("missing.zip"), (34, 0)), None);

        // The three shapes `version.json` has had.
        let modern =
            r#"{"pack_version":{"resource_major":97,"resource_minor":1,"data_major":121}}"#;
        assert_eq!(parse_version_json(modern.as_bytes()), Some((97, 1)));
        assert_eq!(
            parse_version_json(br#"{"pack_version":{"resource":34,"data":48}}"#),
            Some((34, 0))
        );
        assert_eq!(parse_version_json(br#"{"pack_version":6}"#), Some((6, 0)));
        assert_eq!(parse_version_json(br#"{"id":"x"}"#), None);

        let jar = dir.path().join("client.jar");
        write_zip(&jar, "version.json", modern);
        assert_eq!(read_jar_format(&jar).unwrap(), (97, 1));
    }
}
