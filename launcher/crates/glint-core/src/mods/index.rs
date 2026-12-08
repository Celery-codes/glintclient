//! What is installed in an instance.
//!
//! The content folder (`mods`, `resourcepacks` or `shaderpacks`) is the truth:
//! something is installed if its file is there. An index file next to the game
//! directory (`mods.json` and so on) only remembers where each file came from, so it
//! can be updated. Files the user copies in by hand show up too, as untracked entries.
//!
//! "Enabled" means different things: a mod is disabled by renaming its jar so Fabric
//! skips it; a resource pack is enabled by being listed in the game's `options.txt`;
//! a shader pack by being the one Iris has selected.

use std::{
    collections::{HashMap, HashSet},
    path::{Path, PathBuf},
};

use serde::{Deserialize, Serialize};

use super::{Kind, Source, iris, options};
use crate::{
    Error, Result,
    download::{self, Hash},
    fs_util,
    paths::Paths,
};

/// Fabric ignores files that don't end in `.jar`, so renaming is how a mod is disabled.
pub const DISABLED_SUFFIX: &str = ".disabled";

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct InstalledMod {
    /// The file's name, without the disabled suffix.
    pub filename: String,
    #[serde(default = "enabled_by_default")]
    pub enabled: bool,
    pub title: String,
    #[serde(default)]
    pub version_name: String,
    /// `None` for a file Glint didn't install and couldn't identify.
    #[serde(default)]
    pub source: Option<Source>,
    #[serde(default)]
    pub project_id: Option<String>,
    #[serde(default)]
    pub slug: Option<String>,
    #[serde(default)]
    pub version_id: Option<String>,
    #[serde(default)]
    pub icon_url: Option<String>,
    #[serde(default)]
    pub page_url: Option<String>,
    #[serde(default)]
    pub sha1: Option<String>,
    /// When the installed build was published; used to avoid "updating" backwards.
    #[serde(default)]
    pub published: Option<String>,
    #[serde(default)]
    pub size: u64,
}

fn enabled_by_default() -> bool {
    true
}

impl InstalledMod {
    /// Whether this entry is the given project on the given site. `project` may be an
    /// id or a slug, since presets name mods by slug.
    pub fn is_project(&self, source: Source, project: &str) -> bool {
        self.source == Some(source)
            && (self.project_id.as_deref() == Some(project)
                || self
                    .slug
                    .as_deref()
                    .is_some_and(|slug| slug.eq_ignore_ascii_case(project)))
    }

    /// Whether this entry is the same mod as a listing on the other site. The sites
    /// share no ids, so this goes by the slug or the name.
    pub fn is_same_mod_elsewhere(&self, source: Source, slug: &str, title: &str) -> bool {
        if self.source.is_none_or(|own| own == source) {
            return false;
        }
        let same_slug = self
            .slug
            .as_deref()
            .is_some_and(|own| !own.is_empty() && own.eq_ignore_ascii_case(slug));
        let key = title_key(title);
        same_slug || (!key.is_empty() && key == title_key(&self.title))
    }
}

/// A name boiled down for comparing across sites: "Sodium (Fabric)" and "sodium" give
/// the same key. Bracketed notes go first, then everything that isn't a letter or a
/// digit. Kept in step with `titleKey` in the launcher's stores/content.ts.
pub fn title_key(title: &str) -> String {
    let mut key = String::new();
    let mut closer = None;
    for c in title.chars() {
        match closer {
            Some(end) if c == end => closer = None,
            Some(_) => {}
            None if c == '(' => closer = Some(')'),
            None if c == '[' => closer = Some(']'),
            None if c.is_alphanumeric() => key.extend(c.to_lowercase()),
            None => {}
        }
    }
    key
}

#[derive(Default, Serialize, Deserialize)]
struct IndexFile {
    mods: Vec<InstalledMod>,
}

/// The folder the game loads this kind of content from.
pub fn dir(paths: &Paths, instance_id: &str, kind: Kind) -> PathBuf {
    paths.instance_game_dir(instance_id).join(kind.dir_name())
}

fn index_path(paths: &Paths, instance_id: &str, kind: Kind) -> PathBuf {
    paths.instance_dir(instance_id).join(kind.index_file())
}

/// Where the file currently is, given its enabled state.
pub fn file_path(
    paths: &Paths,
    instance_id: &str,
    kind: Kind,
    installed: &InstalledMod,
) -> PathBuf {
    let dir = dir(paths, instance_id, kind);
    if installed.enabled || kind != Kind::Mods {
        dir.join(&installed.filename)
    } else {
        dir.join(format!("{}{DISABLED_SUFFIX}", installed.filename))
    }
}

/// File names come from remote APIs, so make sure one is a plain file name of the
/// right type before it is joined to a path: no directories, no `..`.
pub fn safe_filename(kind: Kind, name: &str) -> Result<String> {
    let plain = Path::new(name)
        .file_name()
        .and_then(|n| n.to_str())
        .is_some_and(|n| n == name);
    let extension = kind.extension();
    let typed = name.to_ascii_lowercase().ends_with(extension) && name.len() > extension.len();
    if plain && typed && !name.contains(['/', '\\', ':']) && !name.chars().any(char::is_control) {
        Ok(name.to_string())
    } else {
        Err(Error::Other(format!(
            "refusing unsafe {} file name: {name:?}",
            kind.noun()
        )))
    }
}

pub async fn save(
    paths: &Paths,
    instance_id: &str,
    kind: Kind,
    mods: &[InstalledMod],
) -> Result<()> {
    let file = IndexFile {
        mods: mods.to_vec(),
    };
    fs_util::write_json(&index_path(paths, instance_id, kind), &file).await
}

/// An unpacked shader pack: a folder with a `shaders` folder inside, which is what
/// Iris looks for.
fn is_shader_folder(path: &Path) -> bool {
    path.join("shaders").is_dir()
}

/// "sodium-fabric-0.6.13+mc1.21.jar" → "sodium-fabric-0.6.13+mc1.21"
fn title_from_filename(filename: &str, kind: Kind) -> String {
    let extension = kind.extension();
    match filename.len().checked_sub(extension.len()) {
        Some(cut) if filename[cut..].eq_ignore_ascii_case(extension) => filename[..cut].to_string(),
        _ => filename.to_string(),
    }
}

/// List the instance's content of one kind by reading its folder and joining what the
/// index knows. Entries for deleted files are dropped and new files are added as
/// untracked.
pub async fn scan(paths: &Paths, instance_id: &str, kind: Kind) -> Result<Vec<InstalledMod>> {
    let index: IndexFile = fs_util::read_json_opt(&index_path(paths, instance_id, kind))
        .await?
        .unwrap_or_default();
    let mut known: HashMap<String, InstalledMod> = index
        .mods
        .iter()
        .cloned()
        .map(|m| (m.filename.clone(), m))
        .collect();
    // Resource packs and shader packs: the game's own settings say which are on.
    let game_dir = paths.instance_game_dir(instance_id);
    let active: HashSet<String> = match kind {
        Kind::Mods => HashSet::new(),
        Kind::ResourcePacks => options::active_packs(&game_dir)
            .await?
            .into_iter()
            .collect(),
        Kind::Shaders => iris::active_pack(&game_dir).await?.into_iter().collect(),
    };

    // filename → (enabled, size). If a jar exists both enabled and disabled, the
    // enabled copy is the one the game loads, so it wins.
    let mut on_disk: HashMap<String, (bool, u64)> = HashMap::new();
    let dir = dir(paths, instance_id, kind);
    match tokio::fs::read_dir(&dir).await {
        Ok(mut entries) => {
            while let Some(entry) = entries.next_entry().await? {
                let Ok(name) = entry.file_name().into_string() else {
                    continue;
                };
                let (filename, enabled) = match (kind, name.strip_suffix(DISABLED_SUFFIX)) {
                    (Kind::Mods, Some(base)) => (base.to_string(), false),
                    (Kind::Mods, None) => (name, true),
                    (Kind::ResourcePacks | Kind::Shaders, _) => {
                        let enabled = active.contains(&name);
                        (name, enabled)
                    }
                };
                let metadata = entry.metadata().await?;
                let size = if metadata.is_file()
                    && filename.to_ascii_lowercase().ends_with(kind.extension())
                {
                    metadata.len()
                } else if kind.allows_folders() && is_shader_folder(&entry.path()) {
                    let path = entry.path();
                    tokio::task::spawn_blocking(move || fs_util::dir_size(&path))
                        .await
                        .unwrap_or(0)
                } else {
                    continue;
                };
                let slot = on_disk.entry(filename).or_insert((enabled, size));
                if enabled {
                    *slot = (true, size);
                }
            }
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
        Err(e) => return Err(e.into()),
    }

    let mut mods = Vec::with_capacity(on_disk.len());
    for (filename, (enabled, size)) in on_disk {
        let installed = match known.remove(&filename) {
            Some(existing) => InstalledMod {
                enabled,
                size,
                ..existing
            },
            None => {
                let mut untracked = InstalledMod {
                    title: title_from_filename(&filename, kind),
                    filename,
                    enabled,
                    size,
                    version_name: String::new(),
                    source: None,
                    project_id: None,
                    slug: None,
                    version_id: None,
                    icon_url: None,
                    page_url: None,
                    sha1: None,
                    published: None,
                };
                // Hashed once, when the file is first seen, so it can be looked up later.
                let path = file_path(paths, instance_id, kind, &untracked);
                untracked.sha1 = download::hash_file(&path, &Hash::Sha1(String::new()))
                    .await
                    .ok();
                untracked
            }
        };
        mods.push(installed);
    }
    mods.sort_by_cached_key(|m| (m.title.to_lowercase(), m.filename.clone()));

    if mods != index.mods {
        save(paths, instance_id, kind, &mods).await?;
    }
    Ok(mods)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filenames_are_checked() {
        assert!(safe_filename(Kind::Mods, "sodium-fabric-0.6.13+mc1.21.jar").is_ok());
        assert!(safe_filename(Kind::Mods, "Mod Name [Fabric] 1.0.JAR").is_ok());
        assert!(safe_filename(Kind::ResourcePacks, "Faithful 32x - 1.21.zip").is_ok());
        assert!(safe_filename(Kind::ResourcePacks, "pack.jar").is_err());
        assert!(safe_filename(Kind::Shaders, "Complementary Unbound r5.3.zip").is_ok());
        assert!(safe_filename(Kind::Shaders, "shader.jar").is_err());
        for bad in [
            "../evil.jar",
            "..\\evil.jar",
            "sub/mod.jar",
            "C:evil.jar",
            "mod.exe",
            "mod.zip",
            "mod.jar.disabled",
            ".jar",
            "",
        ] {
            assert!(
                safe_filename(Kind::Mods, bad).is_err(),
                "{bad:?} should be rejected"
            );
        }
    }

    #[test]
    fn the_same_mod_is_recognized_across_sites() {
        assert_eq!(title_key("Sodium (Fabric)"), "sodium");
        assert_eq!(title_key("[Fabric] Xaero's Minimap"), "xaerosminimap");
        assert_eq!(title_key("(only a note)"), "");

        let installed = |source, slug: &str, title: &str| InstalledMod {
            filename: "a.jar".into(),
            enabled: true,
            title: title.into(),
            version_name: String::new(),
            source,
            project_id: Some("id".into()),
            slug: Some(slug.into()),
            version_id: None,
            icon_url: None,
            page_url: None,
            sha1: None,
            published: None,
            size: 0,
        };
        let iris = installed(Some(Source::Modrinth), "iris", "Iris Shaders");
        // By name when the slugs differ, by slug when the names differ.
        assert!(iris.is_same_mod_elsewhere(Source::Curseforge, "irisshaders", "Iris Shaders"));
        assert!(iris.is_same_mod_elsewhere(Source::Curseforge, "Iris", "Iris (Fabric)"));
        assert!(!iris.is_same_mod_elsewhere(Source::Curseforge, "sodium", "Sodium"));
        // The same site is the same project or it isn't; names don't come into it.
        assert!(!iris.is_same_mod_elsewhere(Source::Modrinth, "iris", "Iris Shaders"));
        // A hand-copied file has no site, and names with nothing to compare don't match.
        assert!(
            !installed(None, "iris", "Iris Shaders").is_same_mod_elsewhere(
                Source::Curseforge,
                "iris",
                "Iris Shaders"
            )
        );
        assert!(
            !installed(Some(Source::Modrinth), "a", "(note)").is_same_mod_elsewhere(
                Source::Curseforge,
                "b",
                "[other]"
            )
        );
    }

    #[test]
    fn titles_drop_the_extension() {
        assert_eq!(title_from_filename("a-mod.JAR", Kind::Mods), "a-mod");
        assert_eq!(title_from_filename("Pack.zip", Kind::ResourcePacks), "Pack");
        assert_eq!(title_from_filename("odd", Kind::Mods), "odd");
    }

    #[tokio::test]
    async fn scan_tracks_the_folder() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        assert!(scan(&paths, "inst", Kind::Mods).await.unwrap().is_empty());

        let mods = super::dir(&paths, "inst", Kind::Mods);
        std::fs::create_dir_all(&mods).unwrap();
        std::fs::write(mods.join("b-mod.jar"), b"bbb").unwrap();
        std::fs::write(mods.join("a-mod.jar.disabled"), b"a").unwrap();
        std::fs::write(mods.join("notes.txt"), b"not a mod").unwrap();

        let found = scan(&paths, "inst", Kind::Mods).await.unwrap();
        assert_eq!(found.len(), 2);
        assert_eq!(
            (found[0].filename.as_str(), found[0].enabled),
            ("a-mod.jar", false)
        );
        assert_eq!(
            (found[1].filename.as_str(), found[1].enabled, found[1].size),
            ("b-mod.jar", true, 3)
        );
        assert_eq!(found[1].title, "b-mod");
        assert_eq!(found[1].sha1.as_deref().map(str::len), Some(40));

        // Metadata recorded in the index survives rescans and state changes on disk.
        let mut tracked = found.clone();
        tracked[1].title = "B Mod".into();
        tracked[1].source = Some(Source::Modrinth);
        tracked[1].project_id = Some("proj".into());
        save(&paths, "inst", Kind::Mods, &tracked).await.unwrap();
        std::fs::rename(mods.join("b-mod.jar"), mods.join("b-mod.jar.disabled")).unwrap();
        std::fs::remove_file(mods.join("a-mod.jar.disabled")).unwrap();

        let found = scan(&paths, "inst", Kind::Mods).await.unwrap();
        assert_eq!(found.len(), 1);
        assert_eq!(found[0].title, "B Mod");
        assert!(!found[0].enabled);
        assert!(found[0].is_project(Source::Modrinth, "proj"));
        assert!(!found[0].is_project(Source::Curseforge, "proj"));
    }

    #[tokio::test]
    async fn resource_packs_take_enabled_from_options() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let packs = super::dir(&paths, "inst", Kind::ResourcePacks);
        std::fs::create_dir_all(&packs).unwrap();
        std::fs::write(packs.join("On.zip"), b"on").unwrap();
        std::fs::write(packs.join("Off.zip"), b"off").unwrap();
        std::fs::write(packs.join("a-mod.jar"), b"wrong folder").unwrap();
        options::set_active(&paths.instance_game_dir("inst"), "On.zip", true)
            .await
            .unwrap();

        let found = scan(&paths, "inst", Kind::ResourcePacks).await.unwrap();
        let names: Vec<_> = found
            .iter()
            .map(|p| (p.filename.as_str(), p.enabled))
            .collect();
        assert_eq!(names, [("Off.zip", false), ("On.zip", true)]);
        assert_eq!(found[1].title, "On");
        // Packs live at one path whatever their state.
        assert_eq!(
            file_path(&paths, "inst", Kind::ResourcePacks, &found[0]),
            packs.join("Off.zip")
        );
        // The two kinds keep separate books.
        assert!(scan(&paths, "inst", Kind::Mods).await.unwrap().is_empty());
    }

    #[tokio::test]
    async fn shader_packs_take_enabled_from_iris() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let packs = super::dir(&paths, "inst", Kind::Shaders);
        std::fs::create_dir_all(packs.join("Unpacked/shaders")).unwrap();
        std::fs::write(packs.join("Unpacked/shaders/final.fsh"), b"void main(){}").unwrap();
        std::fs::create_dir_all(packs.join("just a folder")).unwrap();
        std::fs::write(packs.join("Zipped.zip"), b"zip").unwrap();
        // Iris keeps each pack's settings beside it; that isn't a pack.
        std::fs::write(packs.join("Zipped.zip.txt"), b"SHADOWS=true").unwrap();
        let game = paths.instance_game_dir("inst");

        let names = |found: &[InstalledMod]| -> Vec<(String, bool)> {
            found
                .iter()
                .map(|p| (p.filename.clone(), p.enabled))
                .collect()
        };
        let found = scan(&paths, "inst", Kind::Shaders).await.unwrap();
        assert_eq!(
            names(&found),
            [
                ("Unpacked".to_string(), false),
                ("Zipped.zip".to_string(), false)
            ]
        );
        assert_eq!(found[0].size, 13);
        assert_eq!(found[1].title, "Zipped");

        iris::set_active(&game, Some("Unpacked")).await.unwrap();
        let found = scan(&paths, "inst", Kind::Shaders).await.unwrap();
        assert_eq!(
            names(&found),
            [
                ("Unpacked".to_string(), true),
                ("Zipped.zip".to_string(), false)
            ]
        );
        iris::set_active(&game, None).await.unwrap();
        assert!(
            scan(&paths, "inst", Kind::Shaders)
                .await
                .unwrap()
                .iter()
                .all(|p| !p.enabled)
        );
    }
}
