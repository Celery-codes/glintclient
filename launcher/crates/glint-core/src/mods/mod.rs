//! Mod, resource pack and shader pack discovery and management: one model over
//! Modrinth and CurseForge.

pub mod curseforge;
pub mod export;
pub mod index;
pub mod iris;
pub mod manage;
pub mod modpack;
pub mod modrinth;
pub mod options;
pub mod share;

use serde::{Deserialize, Serialize};

/// Glint only creates Fabric instances.
pub const LOADER: &str = "fabric";

/// The kind of content being browsed or installed. Mods, resource packs and shader
/// packs come from the same two sites and are managed the same way; this says which
/// folder, file type and site section apply.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum Kind {
    #[default]
    #[serde(rename = "mods")]
    Mods,
    #[serde(rename = "resourcepacks")]
    ResourcePacks,
    /// Shader packs, which the Iris mod loads.
    #[serde(rename = "shaderpacks")]
    Shaders,
}

impl Kind {
    /// Folder inside the game directory.
    pub fn dir_name(self) -> &'static str {
        match self {
            Kind::Mods => "mods",
            Kind::ResourcePacks => "resourcepacks",
            Kind::Shaders => "shaderpacks",
        }
    }

    /// Bookkeeping file next to the game directory.
    pub fn index_file(self) -> &'static str {
        match self {
            Kind::Mods => "mods.json",
            Kind::ResourcePacks => "resourcepacks.json",
            Kind::Shaders => "shaderpacks.json",
        }
    }

    /// File extension (lower case, with the dot) that counts as this kind of content.
    pub fn extension(self) -> &'static str {
        match self {
            Kind::Mods => ".jar",
            Kind::ResourcePacks | Kind::Shaders => ".zip",
        }
    }

    /// Whether an unpacked folder counts too. Iris loads a shader pack from a folder
    /// as readily as from a zip, and people unpack them to edit them.
    pub fn allows_folders(self) -> bool {
        matches!(self, Kind::Shaders)
    }

    /// Whether builds are specific to a mod loader. Resource packs work on any loader.
    pub fn uses_loader(self) -> bool {
        matches!(self, Kind::Mods)
    }

    /// Whether required dependencies are followed. A resource pack's dependencies are
    /// mods, which don't belong in its folder, so they are left to the user.
    pub fn follows_dependencies(self) -> bool {
        matches!(self, Kind::Mods)
    }

    pub fn categories(self) -> &'static [Category] {
        match self {
            Kind::Mods => MOD_CATEGORIES,
            Kind::ResourcePacks => RESOURCE_PACK_CATEGORIES,
            Kind::Shaders => SHADER_CATEGORIES,
        }
    }

    pub fn noun(self) -> &'static str {
        match self {
            Kind::Mods => "mod",
            Kind::ResourcePacks => "resource pack",
            Kind::Shaders => "shader pack",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Source {
    Modrinth,
    Curseforge,
}

/// Ordered best first, so `min` picks the most stable.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ReleaseType {
    Release,
    Beta,
    Alpha,
}

#[derive(Debug, Clone, Default)]
pub struct SearchQuery {
    pub kind: Kind,
    pub text: String,
    pub mc_version: Option<String>,
    /// Restrict to mods for [`LOADER`]. Ignored for resource packs.
    pub fabric_only: bool,
    /// One of the kind's [`Kind::categories`] ids.
    pub category: Option<String>,
    pub page: u32,
    pub page_size: u32,
}

#[derive(Debug, Clone, Serialize)]
pub struct SearchHit {
    pub source: Source,
    pub project_id: String,
    pub slug: String,
    pub title: String,
    pub description: String,
    pub author: String,
    pub icon_url: Option<String>,
    pub downloads: u64,
    pub page_url: String,
    /// False when the author has turned off third-party downloads (CurseForge only).
    /// Such a mod can only be fetched from its page in a browser.
    pub downloadable: bool,
}

#[derive(Debug, Clone, Default)]
pub struct SearchPage {
    pub hits: Vec<SearchHit>,
    pub total: u64,
}

/// What an installer needs to know about a project.
#[derive(Debug, Clone)]
pub struct ProjectInfo {
    pub project_id: String,
    pub slug: String,
    pub title: String,
    pub icon_url: Option<String>,
    pub page_url: String,
    /// Loaders the project supports at all, when the site says. Empty if unknown.
    pub loaders: Vec<String>,
}

/// One downloadable build of a mod or resource pack.
#[derive(Debug, Clone)]
pub struct ModFile {
    pub source: Source,
    pub project_id: String,
    pub version_id: String,
    pub version_name: String,
    pub filename: String,
    /// `None` when the site won't hand out a download link for this file.
    pub url: Option<String>,
    pub sha1: Option<String>,
    pub size: u64,
    pub release_type: ReleaseType,
    /// ISO 8601 timestamp; compares correctly as text within one source.
    pub published: String,
    pub game_versions: Vec<String>,
    /// Required dependencies only.
    pub dependencies: Vec<Dependency>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Dependency {
    pub project_id: String,
    /// Set when the mod asks for one exact build of the dependency.
    pub version_id: Option<String>,
}

/// The build to install: the newest release if there is one, otherwise the newest
/// beta, otherwise the newest alpha. Stability wins over freshness, so a mod with a
/// release from September and a beta from last week installs the release.
pub fn pick_file(files: &[ModFile]) -> Option<&ModFile> {
    let best = files.iter().map(|f| f.release_type).min()?;
    files
        .iter()
        .filter(|f| f.release_type == best)
        .max_by(|a, b| a.published.cmp(&b.published))
}

/// Like [`pick_file`], preferring builds that list `mc_version`. Builds for other
/// versions are only considered when none is marked for this one: a resource pack made
/// for 1.21 still loads on 1.21.1, with the game's "made for an older version" note.
pub fn pick_file_for(files: &[ModFile], mc_version: &str) -> Option<ModFile> {
    let matching: Vec<ModFile> = files
        .iter()
        .filter(|f| f.game_versions.iter().any(|v| v == mc_version))
        .cloned()
        .collect();
    if matching.is_empty() {
        pick_file(files).cloned()
    } else {
        pick_file(&matching).cloned()
    }
}

/// A category that exists, under different names, on both sites.
#[derive(Debug, Clone, Serialize)]
pub struct Category {
    pub id: &'static str,
    pub label: &'static str,
    /// Modrinth's category name.
    #[serde(skip)]
    pub modrinth: &'static str,
    /// A word that identifies the matching CurseForge category by name. `None` if
    /// CurseForge has no equivalent, in which case it is left out of filtered searches.
    #[serde(skip)]
    pub curseforge: Option<&'static str>,
}

pub const MOD_CATEGORIES: &[Category] = &[
    category(
        "optimization",
        "Optimization",
        "optimization",
        Some("performance"),
    ),
    category("utility", "Utility", "utility", Some("utility")),
    category("library", "Library", "library", Some("library")),
    category("adventure", "Adventure", "adventure", Some("adventure")),
    category("decoration", "Decoration", "decoration", Some("cosmetic")),
    category("equipment", "Equipment", "equipment", Some("armor")),
    category("food", "Food", "food", Some("food")),
    category("game-mechanics", "Game mechanics", "game-mechanics", None),
    category("magic", "Magic", "magic", Some("magic")),
    category("mobs", "Mobs", "mobs", Some("mobs")),
    category("social", "Social", "social", None),
    category("storage", "Storage", "storage", Some("storage")),
    category("technology", "Technology", "technology", Some("technology")),
    category("transportation", "Transportation", "transportation", None),
    category(
        "worldgen",
        "World generation",
        "worldgen",
        Some("world gen"),
    ),
];

/// Resource pack categories. Resolutions and themes exist on both sites, under
/// different names; CurseForge has no equivalent for the rest.
pub const RESOURCE_PACK_CATEGORIES: &[Category] = &[
    category("16x", "16x", "16x", Some("16x")),
    category("32x", "32x", "32x", Some("32x")),
    category("64x", "64x", "64x", Some("64x")),
    category("128x", "128x", "128x", Some("128x")),
    category("256x", "256x", "256x", Some("256x")),
    category("512x", "512x and up", "512x+", Some("512x")),
    category("realistic", "Realistic", "realistic", Some("realistic")),
    category("simplistic", "Simplistic", "simplistic", None),
    category("vanilla-like", "Vanilla-like", "vanilla-like", None),
    category("themed", "Themed", "themed", None),
    category("utility", "Utility", "utility", None),
    category("fonts", "Fonts", "fonts", Some("font")),
    category("gui", "Interface", "gui", None),
    category("modded", "Mod support", "modded", Some("mod support")),
];

/// Shader styles and how hard they are on the graphics card. These are Modrinth's;
/// CurseForge sorts shaders differently, so it sits out of a filtered search.
pub const SHADER_CATEGORIES: &[Category] = &[
    category("realistic", "Realistic", "realistic", None),
    category("semi-realistic", "Semi-realistic", "semi-realistic", None),
    category("vanilla-like", "Vanilla-like", "vanilla-like", None),
    category("fantasy", "Fantasy", "fantasy", None),
    category("cartoon", "Cartoon", "cartoon", None),
    category("potato", "Lightest on performance", "potato", None),
    category("low", "Low performance cost", "low", None),
    category("medium", "Medium performance cost", "medium", None),
    category("high", "High performance cost", "high", None),
    category("screenshot", "For screenshots", "screenshot", None),
];

const fn category(
    id: &'static str,
    label: &'static str,
    modrinth: &'static str,
    curseforge: Option<&'static str>,
) -> Category {
    Category {
        id,
        label,
        modrinth,
        curseforge,
    }
}

pub fn find_category(kind: Kind, id: &str) -> Option<&'static Category> {
    kind.categories().iter().find(|c| c.id == id)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn file(id: &str, release_type: ReleaseType, published: &str) -> ModFile {
        ModFile {
            source: Source::Modrinth,
            project_id: "p".into(),
            version_id: id.into(),
            version_name: id.into(),
            filename: format!("{id}.jar"),
            url: None,
            sha1: None,
            size: 0,
            release_type,
            published: published.into(),
            game_versions: vec![],
            dependencies: vec![],
        }
    }

    #[test]
    fn prefers_newest_release_over_newer_prereleases() {
        let files = [
            file("beta-new", ReleaseType::Beta, "2026-11-08"),
            file("alpha", ReleaseType::Alpha, "2026-09-20"),
            file("release-old", ReleaseType::Release, "2026-09-01"),
            file("release-new", ReleaseType::Release, "2026-09-15"),
        ];
        assert_eq!(pick_file(&files).unwrap().version_id, "release-new");
    }

    #[test]
    fn falls_back_to_prereleases() {
        let files = [
            file("alpha", ReleaseType::Alpha, "2026-11-01"),
            file("beta-old", ReleaseType::Beta, "2026-10-01"),
            file("beta-new", ReleaseType::Beta, "2026-10-15"),
        ];
        assert_eq!(pick_file(&files).unwrap().version_id, "beta-new");
        assert!(pick_file(&[]).is_none());
    }
}
