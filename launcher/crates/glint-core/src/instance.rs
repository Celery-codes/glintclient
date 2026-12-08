use std::path::Path;

use serde::{Deserialize, Serialize};

use crate::{Error, Result, fs_util, paths::Paths, system};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum GcPreset {
    /// Tuned G1: the long-standing choice for the client, with short pause targets.
    #[default]
    G1,
    /// Generational ZGC. Lower pauses, more CPU and memory overhead. Java 21+.
    Zgc,
}

/// A mod a preset wants, to be installed by the mod browser (Phase 2).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ModRef {
    /// `modrinth` or `curseforge`.
    pub source: String,
    /// Project slug on that source.
    pub project: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Instance {
    pub id: String,
    pub name: String,
    /// The picture on the instance's card: one of the launcher's built-in icon ids.
    /// None shows the name's first letter.
    #[serde(default)]
    pub icon: Option<String>,
    #[serde(default)]
    pub preset: Option<String>,
    pub mc_version: String,
    pub loader_version: String,
    pub memory_mb: u32,
    #[serde(default)]
    pub gc: GcPreset,
    /// Extra JVM arguments, space separated. Applied last, so they win.
    #[serde(default)]
    pub jvm_args: String,
    /// Use this Java executable instead of the managed Temurin runtime.
    #[serde(default)]
    pub java_path: Option<String>,
    #[serde(default)]
    pub width: Option<u32>,
    #[serde(default)]
    pub height: Option<u32>,
    #[serde(default)]
    pub mods: Vec<ModRef>,
    /// Whether the launcher keeps the Glint mod in this instance. Off for an instance
    /// made to run plain Fabric; instances from before this choice existed have it.
    #[serde(default = "yes")]
    pub glint_mod: bool,
    /// The modpack this instance was made from, if it was.
    #[serde(default)]
    pub modpack: Option<PackOrigin>,
    pub created_at: u64,
    #[serde(default)]
    pub last_played: Option<u64>,
}

fn yes() -> bool {
    true
}

/// Where a modpack instance came from: enough to show, and to find the pack again.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PackOrigin {
    /// None for a pack imported from a file.
    #[serde(default)]
    pub source: Option<crate::mods::Source>,
    #[serde(default)]
    pub project_id: Option<String>,
    #[serde(default)]
    pub version_id: Option<String>,
    pub title: String,
    #[serde(default)]
    pub version_name: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct NewInstance {
    pub name: String,
    /// None for a clean Fabric instance: no mods but, if wanted, Glint's.
    pub preset: Option<String>,
    pub mc_version: String,
    pub loader_version: String,
    /// Whether to include the Glint mod. A preset always does.
    #[serde(default = "yes")]
    pub glint_mod: bool,
}

/// A Glint feature a preset switches on or off, by the feature's id in the mod's config.
#[derive(Debug, Clone, Copy, Serialize)]
pub struct GlintToggle {
    pub feature: &'static str,
    pub enabled: bool,
}

/// A ready-made setup: mods, and optionally a shader pack and Glint features, chosen
/// to go together. Instances remember the id they were made from.
#[derive(Debug, Clone, Serialize)]
pub struct Preset {
    pub id: &'static str,
    pub name: &'static str,
    /// A few words under the name.
    pub tagline: &'static str,
    pub description: &'static str,
    /// What sets it apart, as short lines for the launcher to list.
    pub highlights: &'static [&'static str],
    /// Preferred allocation; reduced on machines with little RAM.
    pub memory_mb: u32,
    pub gc: GcPreset,
    pub mods: Vec<ModRef>,
    /// Shader packs, installed once when the instance is made.
    pub shaders: Vec<ModRef>,
    /// Glint features that start differently from the mod's defaults.
    pub glint: &'static [GlintToggle],
}

fn modrinth(projects: &[&str]) -> Vec<ModRef> {
    projects
        .iter()
        .map(|p| ModRef {
            source: "modrinth".into(),
            project: (*p).into(),
        })
        .collect()
}

pub fn presets() -> Vec<Preset> {
    vec![Preset {
        id: "vanilla-plus-performance",
        name: "Vanilla+ Performance",
        tagline: "Vanilla, faster and better looking",
        description: "The game as it is, with the performance mods, shader support, maps and a long list of small improvements to the interface and everyday play.",
        highlights: &[
            "Sodium, Lithium, C2ME and more for frame rate and loading",
            "Iris for shader packs, dynamic lights, connected textures",
            "Xaero's maps, Jade, Simple Voice Chat",
        ],
        memory_mb: 6144,
        gc: GcPreset::G1,
        mods: modrinth(&[
            "fabric-api",
            "appleskin",
            "badoptimizations",
            "balm",
            "better-clouds",
            "better-mount-hud",
            "better-screens",
            "better-selection",
            "better-stats",
            "betterf3",
            "black-bar-concealer",
            "blur-plus",
            "cloth-config",
            "collective",
            "c2me-fabric",
            "continuity",
            "controlling",
            "creativecore",
            "cull-fewer-leaves",
            "droppeditemtweaks",
            "entityculling",
            "fabric-language-kotlin",
            "fast-ip-ping",
            "fast-item-frames",
            "zfastnoise",
            "fastserverpings",
            "zfastsurface",
            "ferrite-core",
            "forge-config-api-port",
            "immediatelyfast",
            "iris",
            "itemphysic-lite",
            "itemphysicliteconfig",
            "jade",
            "forcecloseworldloadingscreen",
            "lambdabettergrass",
            "lambdynamiclights",
            "lithium",
            "zmaterial-rule-compiler",
            "modmenu",
            "modernfix-mvus",
            "mountopacity",
            "mouse-tweaks",
            "nbt-autocomplete",
            "notenoughcrashes",
            "noxesium",
            "optigui",
            "obe",
            "overlaytweaks",
            "packet-fixer",
            "puzzles-lib",
            "quick-pack",
            "rsls",
            "redaction",
            "reeses-sodium-options",
            "rendertweaks",
            "resourceful-config",
            "resourcify",
            "scalablelux",
            "screenshot-compression",
            "screenshotmessageenhancer",
            "searchables",
            "servercore",
            "shaketweaks",
            "shulkerboxtooltip",
            "simple-nick-hider",
            "simple-voice-chat",
            "skyboxify",
            "smooth-scrolling-refurbished",
            "smooth-skies",
            "sodium",
            "sodium-extra",
            "sodium-shadowy-path-blocks",
            "structure-layout-optimizer",
            "tcdcommons",
            "placeholder-api",
            "vmp-fabric",
            "xaeros-minimap",
            "xaeros-world-map",
            "yacl",
            "zconfig",
        ]),
        shaders: Vec::new(),
        glint: &[],
    }]
}

pub fn preset(id: &str) -> Option<Preset> {
    presets().into_iter().find(|p| p.id == id)
}

/// The Glint mod's config with a preset's features switched. The mod fills in
/// everything the file leaves out, so only the switches are written.
fn glint_config(toggles: &[GlintToggle]) -> serde_json::Value {
    let features: serde_json::Map<String, serde_json::Value> = toggles
        .iter()
        .map(|t| {
            (
                t.feature.to_string(),
                serde_json::json!({ "enabled": t.enabled }),
            )
        })
        .collect();
    serde_json::json!({ "version": 1, "features": features })
}

/// A filesystem-safe id derived from the name, e.g. `pvp-practice`.
pub(crate) fn slugify(name: &str) -> String {
    let mut slug = String::new();
    for c in name.chars() {
        if c.is_ascii_alphanumeric() {
            slug.push(c.to_ascii_lowercase());
        } else if !slug.is_empty() && !slug.ends_with('-') {
            slug.push('-');
        }
    }
    let slug = slug.trim_end_matches('-');
    let slug: String = slug.chars().take(40).collect();
    if slug.is_empty() {
        "instance".into()
    } else {
        slug
    }
}

async fn unique_id(paths: &Paths, name: &str) -> String {
    let base = slugify(name);
    let mut candidate = base.clone();
    let mut n = 2;
    while tokio::fs::try_exists(paths.instance_dir(&candidate))
        .await
        .unwrap_or(false)
    {
        candidate = format!("{base}-{n}");
        n += 1;
    }
    candidate
}

fn validate_name(name: &str) -> Result<String> {
    let name = name.trim();
    if name.is_empty() {
        return Err(Error::Config("Give the instance a name.".into()));
    }
    Ok(name.to_string())
}

pub async fn create(paths: &Paths, new: NewInstance, total_memory_mb: u32) -> Result<Instance> {
    let name = validate_name(&new.name)?;
    let preset = match new.preset.as_deref() {
        Some(id) => Some(preset(id).ok_or_else(|| Error::NotFound(format!("preset {id}")))?),
        None => None,
    };
    let glint = preset.as_ref().map_or(&[][..], |p| p.glint);
    let instance = Instance {
        id: unique_id(paths, &name).await,
        name,
        icon: None,
        preset: preset.as_ref().map(|p| p.id.to_string()),
        mc_version: new.mc_version,
        loader_version: new.loader_version,
        memory_mb: system::fit_memory(
            preset.as_ref().map_or(4096, |p| p.memory_mb),
            total_memory_mb,
        ),
        gc: preset.as_ref().map(|p| p.gc).unwrap_or_default(),
        jvm_args: String::new(),
        java_path: None,
        width: None,
        height: None,
        glint_mod: new.glint_mod || preset.is_some(),
        mods: preset.map(|p| p.mods).unwrap_or_default(),
        modpack: None,
        created_at: fs_util::now_unix(),
        last_played: None,
    };
    let game_dir = paths.instance_game_dir(&instance.id);
    tokio::fs::create_dir_all(&game_dir).await?;
    if !glint.is_empty() {
        fs_util::write_json(
            &game_dir.join("config").join("glintclient.json"),
            &glint_config(glint),
        )
        .await?;
    }
    save(paths, &instance).await?;
    Ok(instance)
}

/// Ids become folder names, so anything but `[a-z0-9-]` is rejected outright. This is
/// what stops an id like `..` from pointing outside the instances folder.
fn check_id(id: &str) -> Result<()> {
    let ok = !id.is_empty()
        && id
            .chars()
            .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '-');
    if ok {
        Ok(())
    } else {
        Err(Error::NotFound(format!("instance {id}")))
    }
}

pub async fn save(paths: &Paths, instance: &Instance) -> Result<()> {
    check_id(&instance.id)?;
    validate_name(&instance.name)?;
    fs_util::write_json(&paths.instance_file(&instance.id), instance).await
}

/// Whether a folder name is the one this name gives, with or without the number
/// that tells two instances of the same name apart.
fn folder_fits(id: &str, name: &str) -> bool {
    let base = slugify(name);
    match id.strip_prefix(base.as_str()) {
        Some("") => true,
        Some(rest) => rest
            .strip_prefix('-')
            .is_some_and(|n| !n.is_empty() && n.chars().all(|c| c.is_ascii_digit())),
        None => false,
    }
}

/// Name an instance's folder after the instance, if it isn't already: the folder's
/// name is the instance's id, so this gives it a new id. Returns the instance as it
/// is afterwards. A folder that can't be moved now (something has a file in it open)
/// is left where it is, and the instance keeps its id.
pub async fn sync_folder(paths: &Paths, id: &str) -> Result<Instance> {
    let instance = get(paths, id).await?;
    if folder_fits(&instance.id, &instance.name) {
        return Ok(instance);
    }
    let renamed = Instance {
        id: unique_id(paths, &instance.name).await,
        ..instance.clone()
    };
    let (from, to) = (
        paths.instance_dir(&instance.id),
        paths.instance_dir(&renamed.id),
    );
    if tokio::fs::rename(&from, &to).await.is_err() {
        return Ok(instance);
    }
    if let Err(e) = save(paths, &renamed).await {
        // Put it back, so the folder and the file inside it never disagree.
        let _ = tokio::fs::rename(&to, &from).await;
        return Err(e);
    }
    Ok(renamed)
}

pub async fn get(paths: &Paths, id: &str) -> Result<Instance> {
    check_id(id)?;
    fs_util::read_json_opt(&paths.instance_file(id))
        .await?
        .ok_or_else(|| Error::NotFound(format!("instance {id}")))
}

/// All instances, most recently played first, then newest.
pub async fn list(paths: &Paths) -> Result<Vec<Instance>> {
    let mut instances = Vec::new();
    let mut dir = match tokio::fs::read_dir(paths.instances_dir()).await {
        Ok(dir) => dir,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(instances),
        Err(e) => return Err(e.into()),
    };
    while let Some(entry) = dir.next_entry().await? {
        // A folder with a missing or unreadable instance.json isn't ours to list.
        if let Ok(Some(instance)) =
            fs_util::read_json_opt::<Instance>(&entry.path().join("instance.json")).await
        {
            instances.push(instance);
        }
    }
    instances.sort_by_key(|i| std::cmp::Reverse((i.last_played, i.created_at)));
    Ok(instances)
}

pub async fn delete(paths: &Paths, id: &str) -> Result<()> {
    get(paths, id).await?;
    tokio::fs::remove_dir_all(paths.instance_dir(id)).await?;
    Ok(())
}

/// Copy an instance with its whole game directory (worlds, mods, settings).
pub async fn duplicate(paths: &Paths, id: &str) -> Result<Instance> {
    let source = get(paths, id).await?;
    let name = format!("{} (copy)", source.name);
    let copy = Instance {
        id: unique_id(paths, &name).await,
        name,
        created_at: fs_util::now_unix(),
        last_played: None,
        ..source.clone()
    };
    let (from, to) = (
        paths.instance_game_dir(&source.id),
        paths.instance_game_dir(&copy.id),
    );
    tokio::task::spawn_blocking(move || copy_dir(&from, &to))
        .await
        .map_err(|e| Error::Other(e.to_string()))??;
    save(paths, &copy).await?;
    Ok(copy)
}

pub(crate) fn copy_dir(from: &Path, to: &Path) -> std::io::Result<()> {
    std::fs::create_dir_all(to)?;
    if !from.exists() {
        return Ok(());
    }
    for entry in std::fs::read_dir(from)? {
        let entry = entry?;
        let target = to.join(entry.file_name());
        if entry.file_type()?.is_dir() {
            copy_dir(&entry.path(), &target)?;
        } else {
            std::fs::copy(entry.path(), target)?;
        }
    }
    Ok(())
}

pub async fn mark_played(paths: &Paths, id: &str) -> Result<()> {
    let mut instance = get(paths, id).await?;
    instance.last_played = Some(fs_util::now_unix());
    save(paths, &instance).await
}

#[cfg(test)]
mod tests {
    use super::*;

    fn new(name: &str, preset: Option<&str>) -> NewInstance {
        NewInstance {
            name: name.into(),
            preset: preset.map(str::to_string),
            mc_version: "26.3".into(),
            loader_version: "0.20.1".into(),
            glint_mod: true,
        }
    }

    #[test]
    fn slugs() {
        assert_eq!(slugify("PvP Practice!"), "pvp-practice");
        assert_eq!(slugify("  ../..  "), "instance");
        assert_eq!(slugify("SMP — Season 3"), "smp-season-3");
    }

    #[tokio::test]
    async fn create_applies_preset_and_ids_are_unique() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());

        let a = create(
            &paths,
            new("My SMP", Some("vanilla-plus-performance")),
            32768,
        )
        .await
        .unwrap();
        assert_eq!(a.id, "my-smp");
        assert_eq!(a.memory_mb, 6144);
        assert!(a.mods.iter().any(|m| m.project == "sodium"));
        assert!(paths.instance_game_dir(&a.id).is_dir());

        // Same name again gets its own folder; 8 GB machine gets a smaller heap.
        let b = create(
            &paths,
            new("My SMP", Some("vanilla-plus-performance")),
            8192,
        )
        .await
        .unwrap();
        assert_eq!(b.id, "my-smp-2");
        assert_eq!(b.memory_mb, 4096);

        assert_eq!(list(&paths).await.unwrap().len(), 2);

        // A clean instance: no mods listed, and the Glint mod only if asked for.
        let clean = NewInstance {
            glint_mod: false,
            ..new("Plain", None)
        };
        let clean = create(&paths, clean, 16384).await.unwrap();
        assert!(clean.mods.is_empty() && clean.preset.is_none() && !clean.glint_mod);
        assert!(
            create(&paths, new("With Glint", None), 16384)
                .await
                .unwrap()
                .glint_mod
        );
        // A preset is built around the mod, so it comes whatever was said.
        let preset = NewInstance {
            glint_mod: false,
            ..new("Preset", Some("vanilla-plus-performance"))
        };
        let preset = create(&paths, preset, 16384).await.unwrap();
        assert!(preset.glint_mod);
        // A preset that switches Glint features does it in a config the mod completes on
        // first run. This one switches none, so it writes no config and the mod's
        // first-time setup starts from the mod's own defaults.
        let config = glint_config(&[GlintToggle {
            feature: "keystrokes",
            enabled: true,
        }]);
        assert_eq!(config["features"]["keystrokes"]["enabled"], true);
        assert!(
            !paths
                .instance_game_dir(&a.id)
                .join("config/glintclient.json")
                .exists()
        );
        // Retired presets are refused for new instances.
        assert!(create(&paths, new("x", Some("smp")), 8192).await.is_err());
        assert!(create(&paths, new("x", Some("pvp")), 8192).await.is_err());
        // Instances saved before the choice existed keep the mod.
        let old: Instance = serde_json::from_str(
            r#"{"id":"old","name":"Old","mc_version":"26.3","loader_version":"0.20.1","memory_mb":4096,"created_at":1}"#,
        )
        .unwrap();
        assert!(old.glint_mod);

        assert_eq!(list(&paths).await.unwrap().len(), 5);
        assert!(create(&paths, new("  ", None), 8192).await.is_err());
        assert!(create(&paths, new("x", Some("nope")), 8192).await.is_err());
    }

    #[tokio::test]
    async fn folder_follows_the_name() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let mut a = create(&paths, new("Base", None), 16384).await.unwrap();
        let world = paths.instance_game_dir(&a.id).join("saves/w");
        std::fs::create_dir_all(&world).unwrap();
        std::fs::write(world.join("level.dat"), b"x").unwrap();

        // Nothing to do while the name still gives this folder.
        assert_eq!(sync_folder(&paths, &a.id).await.unwrap().id, "base");

        a.name = "PvP Practice".into();
        save(&paths, &a).await.unwrap();
        let moved = sync_folder(&paths, "base").await.unwrap();
        assert_eq!(moved.id, "pvp-practice");
        assert!(!paths.instance_dir("base").exists());
        assert!(
            paths
                .instance_game_dir("pvp-practice")
                .join("saves/w/level.dat")
                .is_file()
        );
        assert_eq!(
            get(&paths, "pvp-practice").await.unwrap().name,
            "PvP Practice"
        );
        assert!(get(&paths, "base").await.is_err());

        // A name another folder already has gets a number, and keeps it afterwards.
        let mut b = create(&paths, new("Other", None), 16384).await.unwrap();
        b.name = "PvP practice!".into();
        save(&paths, &b).await.unwrap();
        let second = sync_folder(&paths, &b.id).await.unwrap();
        assert_eq!(second.id, "pvp-practice-2");
        assert_eq!(
            sync_folder(&paths, &second.id).await.unwrap().id,
            "pvp-practice-2"
        );

        assert!(folder_fits("pvp-practice-12", "PvP Practice"));
        assert!(!folder_fits("pvp-practice-x", "PvP Practice"));
        assert!(!folder_fits("pvp-practices", "PvP Practice"));
        assert_eq!(list(&paths).await.unwrap().len(), 2);
    }

    #[tokio::test]
    async fn duplicate_copies_game_files_and_delete_removes() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let a = create(&paths, new("Base", None), 16384).await.unwrap();
        let mods = paths.instance_game_dir(&a.id).join("mods");
        std::fs::create_dir_all(&mods).unwrap();
        std::fs::write(mods.join("a.jar"), b"jar").unwrap();

        let copy = duplicate(&paths, &a.id).await.unwrap();
        assert_eq!(copy.name, "Base (copy)");
        assert!(
            paths
                .instance_game_dir(&copy.id)
                .join("mods/a.jar")
                .is_file()
        );

        delete(&paths, &a.id).await.unwrap();
        assert!(!paths.instance_dir(&a.id).exists());
        assert!(get(&paths, &a.id).await.is_err());
        // Path traversal can't reach outside the instances folder.
        assert!(delete(&paths, "..").await.is_err());
        assert!(dir.path().exists());
    }

    #[tokio::test]
    async fn list_orders_by_last_played() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let a = create(&paths, new("A", None), 16384).await.unwrap();
        let _b = create(&paths, new("B", None), 16384).await.unwrap();
        mark_played(&paths, &a.id).await.unwrap();
        assert_eq!(list(&paths).await.unwrap()[0].id, "a");
    }
}
