//! Copying settings into an instance, from another instance or from a saved profile
//! (see `profiles`).
//!
//! What moves, each part only if asked for: keybinds; the game's own settings, video
//! included; Glint's configuration and HUD layout; and resource packs and shader packs
//! together with which of them are switched on.
//! What never moves: the server list, worlds and mods.
//!
//! Keybinds are kept in two files: the game's are lines of `options.txt`, and Glint's
//! own (which may have a modifier held with the key) are settings in Glint's
//! configuration. Taking keybinds without the rest, or the rest without keybinds,
//! means both files are merged rather than replaced.
//!
//! The two instances may be on different Minecraft versions. Settings the target's
//! version doesn't have are left out and reported, and each resource pack is checked
//! against the target version first.

use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

use crate::{
    Error, Result,
    instance::{self, Instance},
    mods::{
        Kind, Source,
        index::{self, InstalledMod},
        options::{self, Take},
    },
    optionkeys::{self, Keys},
    packformat,
    paths::Paths,
    profiles,
};

const OPTIONS: &str = "options.txt";
/// Glint's features, their settings and the HUD layout.
const GLINT: &str = "config/glintclient.json";
/// The video settings Sodium replaces the game's with. Every Glint preset has Sodium.
const SODIUM: &str = "config/sodium-options.json";
/// Which shader pack is on, and Iris's other settings.
const IRIS: &str = "config/iris.properties";

/// Which kinds of settings a copy takes. Everything, unless told otherwise.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Parts {
    /// The game's keybinds and Glint's.
    pub keybinds: bool,
    /// The game's settings other than keybinds, and Sodium's video settings.
    pub game: bool,
    /// Glint's features, their settings and the HUD layout.
    pub glint: bool,
    /// Resource packs and shader packs, and which of them are on.
    pub packs: bool,
}

impl Default for Parts {
    fn default() -> Self {
        Self {
            keybinds: true,
            game: true,
            glint: true,
            packs: true,
        }
    }
}

impl Parts {
    /// The parts in both.
    pub(crate) fn and(self, other: Parts) -> Parts {
        Parts {
            keybinds: self.keybinds && other.keybinds,
            game: self.game && other.game,
            glint: self.glint && other.glint,
            packs: self.packs && other.packs,
        }
    }

    fn options(self) -> Take {
        Take {
            keybinds: self.keybinds,
            game: self.game,
            packs: self.packs,
        }
    }

    fn any(self) -> bool {
        self.keybinds || self.game || self.glint || self.packs
    }
}

/// Where a copy's settings come from.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", content = "id", rename_all = "lowercase")]
pub enum CopySource {
    Instance(String),
    Profile(String),
}

impl CopySource {
    /// The instance, if it is one: its game mustn't be running during a copy.
    pub fn instance(&self) -> Option<&str> {
        match self {
            CopySource::Instance(id) => Some(id),
            CopySource::Profile(_) => None,
        }
    }
}

/// The settings a copy starts from, read into memory.
pub(crate) struct Settings {
    pub name: String,
    pub mc_version: String,
    /// The text of `options.txt`.
    pub options: Option<String>,
    /// The text of Glint's configuration.
    pub glint: Option<String>,
    /// The text of Sodium's settings.
    pub sodium: Option<String>,
    /// The game directory of an instance, where its packs and shader settings are.
    /// A profile has none.
    pub dir: Option<PathBuf>,
    /// The parts it can give. An instance can give any; a profile only what was
    /// saved in it, so that taking a part it lacks can't wipe the target's.
    pub has: Parts,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SkippedPack {
    pub name: String,
    pub reason: String,
}

/// What a copy does. Made before anything is touched, so it can be shown for
/// confirmation, and returned again afterwards as the record of what happened.
#[derive(Debug, Clone, Default, Serialize)]
pub struct CopyPlan {
    pub source_name: String,
    pub source_version: String,
    pub target_version: String,
    /// The parts that were asked for.
    pub parts: Parts,
    /// What is copied, in words.
    pub items: Vec<String>,
    /// Settings files written, as paths inside the game directory.
    pub files: Vec<String>,
    pub resource_packs: Vec<String>,
    pub shader_packs: Vec<String>,
    /// Resource packs left behind because they don't fit the target's version.
    pub skipped: Vec<SkippedPack>,
    /// Settings and keybinds left behind because the target's Minecraft version
    /// doesn't have them, by the names `options.txt` saves them under.
    pub skipped_options: Vec<String>,
    /// Things the target already has that the copy changes or replaces, as paths
    /// inside its game directory.
    pub overwrites: Vec<String>,
    /// Anything else worth knowing, in plain sentences.
    pub notes: Vec<String>,
}

/// What two Minecraft versions' games save in `options.txt`, for leaving out what the
/// target's doesn't have.
struct Known {
    target: Keys,
    /// Missing when the source's version isn't installed here.
    source: Option<Keys>,
}

impl Known {
    fn fits(&self, key: &str) -> bool {
        optionkeys::fits(key, &self.target, self.source.as_ref())
    }
}

/// Whether a setting's value is a key binding the way Glint writes one: the game's
/// name for a key, with any modifiers before it (`alt+key.mouse.left`).
fn is_key_binding(value: &Value) -> bool {
    value.as_str().is_some_and(|text| {
        let key = text.rsplit('+').next().unwrap_or(text);
        ["key.keyboard.", "key.mouse.", "scancode."]
            .iter()
            .any(|prefix| key.starts_with(prefix))
    })
}

fn settings_of(feature: &Value) -> Option<&Map<String, Value>> {
    feature.get("settings")?.as_object()
}

/// Glint's keybinds in its configuration, as `(feature, setting, binding)`.
pub(crate) fn glint_keys(config: &Value) -> Vec<(String, String, Value)> {
    let Some(features) = config.get("features").and_then(Value::as_object) else {
        return Vec::new();
    };
    let mut keys = Vec::new();
    for (feature, entry) in features {
        for (setting, value) in settings_of(entry).into_iter().flatten() {
            if is_key_binding(value) {
                keys.push((feature.clone(), setting.clone(), value.clone()));
            }
        }
    }
    keys
}

pub(crate) fn remove_glint_keys(config: &mut Value) {
    let Some(features) = config.get_mut("features").and_then(Value::as_object_mut) else {
        return;
    };
    for entry in features.values_mut() {
        if let Some(settings) = entry.get_mut("settings").and_then(Value::as_object_mut) {
            settings.retain(|_, value| !is_key_binding(value));
        }
    }
}

/// The object under `key`, made (or made an object) first if it isn't one.
fn object_at<'a>(parent: &'a mut Map<String, Value>, key: &str) -> &'a mut Map<String, Value> {
    let slot = parent
        .entry(key.to_string())
        .or_insert_with(|| Value::Object(Map::new()));
    if !slot.is_object() {
        *slot = Value::Object(Map::new());
    }
    slot.as_object_mut().expect("just made an object")
}

pub(crate) fn set_glint_keys(config: &mut Value, keys: Vec<(String, String, Value)>) {
    if !config.is_object() {
        *config = Value::Object(Map::new());
    }
    let root = config.as_object_mut().expect("just made an object");
    let features = object_at(root, "features");
    for (feature, setting, binding) in keys {
        // A feature mentioned only for its key keeps its other settings at their
        // defaults: the mod fills in whatever a saved feature doesn't say.
        object_at(object_at(features, &feature), "settings").insert(setting, binding);
    }
}

/// Glint's configuration for the target: `source`'s keybinds, its other settings, or
/// both, with whatever isn't taken staying as `target` has it. `None` when there is
/// nothing to write: no part asked for, a source that can't be read, or keybinds
/// asked for from a source that has none.
fn merge_glint(source: &str, target: Option<&str>, keybinds: bool, rest: bool) -> Option<String> {
    if keybinds && rest {
        return Some(source.to_string());
    }
    let source: Value = serde_json::from_str(source).ok()?;
    let target: Option<Value> = target.and_then(|text| serde_json::from_str(text).ok());
    let merged = if rest {
        let mut merged = source;
        remove_glint_keys(&mut merged);
        set_glint_keys(
            &mut merged,
            target.as_ref().map(glint_keys).unwrap_or_default(),
        );
        merged
    } else if keybinds {
        let keys = glint_keys(&source);
        if keys.is_empty() {
            return None;
        }
        let mut merged = target.unwrap_or_else(|| serde_json::json!({ "version": 1 }));
        remove_glint_keys(&mut merged);
        set_glint_keys(&mut merged, keys);
        merged
    } else {
        return None;
    };
    serde_json::to_string_pretty(&merged).ok()
}

fn is_zip(name: &str) -> bool {
    name.to_ascii_lowercase().ends_with(".zip")
}

/// The packs in a folder: zips, and unpacked folders holding `marker`.
fn list_packs(dir: &Path, marker: &str) -> Vec<String> {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return Vec::new();
    };
    let mut names: Vec<String> = entries
        .flatten()
        .filter(|entry| {
            let path = entry.path();
            if path.is_dir() {
                path.join(marker).exists()
            } else {
                entry.file_name().to_str().is_some_and(is_zip)
            }
        })
        .filter_map(|entry| entry.file_name().into_string().ok())
        .collect();
    names.sort_by_key(|name| name.to_lowercase());
    names
}

fn resource_packs_dir(game_dir: &Path) -> PathBuf {
    game_dir.join(Kind::ResourcePacks.dir_name())
}

fn shader_packs_dir(game_dir: &Path) -> PathBuf {
    game_dir.join(Kind::Shaders.dir_name())
}

/// Whether the instance has Iris, without which shader packs do nothing.
async fn has_iris(paths: &Paths, instance_id: &str) -> bool {
    index::scan(paths, instance_id, Kind::Mods)
        .await
        .unwrap_or_default()
        .iter()
        .any(|m: &InstalledMod| {
            m.enabled
                && (m.is_project(Source::Modrinth, "iris")
                    || m.filename.to_ascii_lowercase().starts_with("iris-"))
        })
}

/// Sort the source's resource packs into those that fit `format` and those that don't.
fn check_packs(
    dir: &Path,
    names: Vec<String>,
    format: packformat::Format,
    target_version: &str,
) -> (Vec<String>, Vec<SkippedPack>) {
    let mut fitting = Vec::new();
    let mut skipped = Vec::new();
    for name in names {
        let reason = match packformat::of_pack(&dir.join(&name), format) {
            Some(range) if range.includes(format) => {
                fitting.push(name);
                continue;
            }
            Some(range) if range.max < format => {
                format!("It was made for older versions of Minecraft than {target_version}.")
            }
            Some(_) => format!("It needs a newer version of Minecraft than {target_version}."),
            None => "It doesn't say which versions it's for, so it can't be checked.".to_string(),
        };
        skipped.push(SkippedPack { name, reason });
    }
    (fitting, skipped)
}

/// An instance's settings as they are on disk now.
pub(crate) fn instance_settings(paths: &Paths, instance: &Instance) -> Settings {
    let dir = paths.instance_game_dir(&instance.id);
    Settings {
        name: instance.name.clone(),
        mc_version: instance.mc_version.clone(),
        options: read_text(&dir.join(OPTIONS)),
        glint: read_text(&dir.join(GLINT)),
        sodium: read_text(&dir.join(SODIUM)),
        dir: Some(dir),
        has: Parts::default(),
    }
}

async fn load(paths: &Paths, from: &CopySource, to: &str) -> Result<(Settings, Instance)> {
    let source = match from {
        CopySource::Instance(id) if id == to => {
            return Err(Error::Config(
                "Choose a different instance to copy settings from.".into(),
            ));
        }
        CopySource::Instance(id) => instance_settings(paths, &instance::get(paths, id).await?),
        CopySource::Profile(id) => profiles::settings(paths, id).await?,
    };
    Ok((source, instance::get(paths, to).await?))
}

/// A settings file's text, or `None` if the instance doesn't have it (yet).
fn read_text(path: &Path) -> Option<String> {
    std::fs::read_to_string(path).ok()
}

/// The resource packs of `source_dir` that go along, and those left behind.
async fn plan_packs(
    client: &reqwest::Client,
    paths: &Paths,
    source_dir: &Path,
    target_version: &str,
    cross_version: bool,
    plan: &mut CopyPlan,
) -> Result<()> {
    let packs_dir = resource_packs_dir(source_dir);
    let packs = list_packs(&packs_dir, "pack.mcmeta");
    if !cross_version || packs.is_empty() {
        plan.resource_packs = packs;
        return Ok(());
    }
    match packformat::of_version(client, paths, target_version).await {
        Ok(format) => {
            let version = target_version.to_string();
            let (fitting, skipped) = tokio::task::spawn_blocking(move || {
                check_packs(&packs_dir, packs, format, &version)
            })
            .await
            .map_err(|e| Error::Other(e.to_string()))?;
            plan.resource_packs = fitting;
            plan.skipped = skipped;
        }
        Err(error) => {
            plan.notes.push(format!(
                "Glint couldn't find out which resource packs Minecraft {target_version} accepts ({error}), so all of them are copied. The game marks any that don't fit."
            ));
            plan.resource_packs = packs;
        }
    }
    Ok(())
}

/// What the two versions' games save in `options.txt`. The target's client jar is
/// downloaded if that version has never been installed; the source's is only read if
/// it is already here.
async fn known_options(
    client: &reqwest::Client,
    paths: &Paths,
    source_version: &str,
    target_version: &str,
) -> Result<Known> {
    let target = optionkeys::of_version(client, paths, target_version, true)
        .await?
        .ok_or_else(|| Error::Other("its settings couldn't be read".into()))?;
    let source = optionkeys::of_version(client, paths, source_version, false)
        .await
        .unwrap_or(None);
    Ok(Known { target, source })
}

async fn prepare(
    client: &reqwest::Client,
    paths: &Paths,
    from: &CopySource,
    to: &str,
    parts: Parts,
) -> Result<(CopyPlan, Option<Known>, Settings)> {
    let (source, target) = load(paths, from, to).await?;
    let asked = parts;
    let parts = parts.and(source.has);
    let target_dir = paths.instance_game_dir(&target.id);
    let mut plan = CopyPlan {
        source_name: source.name.clone(),
        source_version: source.mc_version.clone(),
        target_version: target.mc_version.clone(),
        // What was asked for and the source can give.
        parts,
        ..CopyPlan::default()
    };
    let cross_version = source.mc_version != target.mc_version;
    let mut known = None;

    let options = source.options.as_deref();
    let wants_options = parts.keybinds || parts.game;
    if let Some(options) = options
        && parts.options().any()
    {
        plan.files.push(OPTIONS.to_string());
        if cross_version && wants_options {
            match known_options(client, paths, &source.mc_version, &target.mc_version).await {
                Ok(checked) => {
                    // Only to learn what gets left out: nothing is written here.
                    let (_, left_out) =
                        options::merge(options, "", parts.options(), |_| true, |key| {
                            checked.fits(key)
                        });
                    plan.skipped_options = left_out;
                    known = Some(checked);
                }
                Err(error) => plan.notes.push(format!(
                    "Glint couldn't check which settings Minecraft {} has ({error}), so all of them are copied. The game ignores any it doesn't know.",
                    target.mc_version
                )),
            }
        }
    }

    let glint = source.glint.as_deref().and_then(|text| {
        let target = read_text(&target_dir.join(GLINT));
        merge_glint(text, target.as_deref(), parts.keybinds, parts.glint)
    });
    if glint.is_some() {
        plan.files.push(GLINT.to_string());
    }
    if parts.game && source.sodium.is_some() {
        plan.files.push(SODIUM.to_string());
    }
    if parts.packs
        && source
            .dir
            .as_ref()
            .is_some_and(|dir| dir.join(IRIS).is_file())
    {
        plan.files.push(IRIS.to_string());
    }
    let has = |file: &str| plan.files.iter().any(|f| f == file);
    for (item, there) in [
        ("Keybinds", parts.keybinds && (has(OPTIONS) || has(GLINT))),
        ("Game and video settings", parts.game && has(OPTIONS)),
        ("Sodium's video settings", has(SODIUM)),
        ("Glint settings and HUD layout", parts.glint && has(GLINT)),
        ("Shader settings, including which pack is on", has(IRIS)),
    ] {
        if there {
            plan.items.push(item.to_string());
        }
    }
    for file in &plan.files {
        if target_dir.join(file).is_file() {
            plan.overwrites.push(file.clone());
        }
    }

    if parts.packs
        && let Some(source_dir) = &source.dir
    {
        plan_packs(
            client,
            paths,
            source_dir,
            &target.mc_version,
            cross_version,
            &mut plan,
        )
        .await?;
        plan.shader_packs = list_packs(&shader_packs_dir(source_dir), "shaders");
    }
    for (dir, names) in [
        (Kind::ResourcePacks.dir_name(), &plan.resource_packs),
        (Kind::Shaders.dir_name(), &plan.shader_packs),
    ] {
        for name in names {
            if target_dir.join(dir).join(name).exists() {
                plan.overwrites.push(format!("{dir}/{name}"));
            }
        }
    }

    let from_profile = source.dir.is_none();
    if !asked.any() {
        plan.notes
            .push("Nothing is chosen to copy. Tick at least one kind of setting.".to_string());
    } else if from_profile && plan.files.is_empty() {
        plan.notes.push(format!(
            "The profile {} doesn't hold any of the chosen settings.",
            source.name
        ));
    } else if plan.files.is_empty()
        && plan.resource_packs.is_empty()
        && plan.shader_packs.is_empty()
    {
        plan.notes.push(format!(
            "{} has none of these settings to copy yet. The game saves them the first time it runs.",
            source.name
        ));
    } else if options.is_none() && wants_options && !from_profile {
        plan.notes.push(format!(
            "{} hasn't saved its options yet, so there are no game keybinds or game settings to copy.",
            source.name
        ));
    }
    if !plan.shader_packs.is_empty() && !has_iris(paths, &target.id).await {
        plan.notes.push(
            "This instance doesn't have the Iris mod, so the shader packs won't load until it's installed. The Shaders tab can install it."
                .to_string(),
        );
    }
    Ok((plan, known, source))
}

/// Work out what copying `from`'s settings into `to` would do. Nothing changes on
/// either side. If the versions differ and the target's has never been
/// installed, its client jar is downloaded to learn which settings and packs it
/// accepts.
pub async fn plan(
    client: &reqwest::Client,
    paths: &Paths,
    from: &CopySource,
    to: &str,
    parts: Parts,
) -> Result<CopyPlan> {
    Ok(prepare(client, paths, from, to, parts).await?.0)
}

/// Replace `to` (a file or folder) with a copy of `from`.
fn replace_with_copy(from: &Path, to: &Path) -> std::io::Result<()> {
    if to.is_dir() {
        std::fs::remove_dir_all(to)?;
    }
    if from.is_dir() {
        instance::copy_dir(from, to)
    } else {
        if let Some(parent) = to.parent() {
            std::fs::create_dir_all(parent)?;
        }
        std::fs::copy(from, to).map(|_| ())
    }
}

fn write_text(path: &Path, text: &str) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    std::fs::write(path, text)
}

fn copy_files(
    source: &Settings,
    target_dir: &Path,
    plan: &CopyPlan,
    known: Option<&Known>,
) -> std::io::Result<()> {
    if let Some(source_dir) = &source.dir {
        for (dir, names) in [
            (Kind::ResourcePacks.dir_name(), &plan.resource_packs),
            (Kind::Shaders.dir_name(), &plan.shader_packs),
        ] {
            for name in names {
                replace_with_copy(
                    &source_dir.join(dir).join(name),
                    &target_dir.join(dir).join(name),
                )?;
            }
        }
        // The choices made inside each shader pack, which Iris keeps beside it.
        let (from, to) = (shader_packs_dir(source_dir), shader_packs_dir(target_dir));
        for name in &plan.shader_packs {
            let settings = format!("{name}.txt");
            if from.join(&settings).is_file() {
                std::fs::copy(from.join(&settings), to.join(&settings))?;
            }
        }
    }

    let parts = plan.parts;
    let gone = || std::io::Error::other("the settings to copy are no longer there");
    for file in &plan.files {
        let to = target_dir.join(file);
        match file.as_str() {
            OPTIONS => {
                let source = source.options.as_deref().ok_or_else(gone)?;
                let target = read_text(&to).unwrap_or_default();
                let packs = resource_packs_dir(target_dir);
                let (text, _) = options::merge(
                    source,
                    &target,
                    parts.options(),
                    |pack| packs.join(pack).exists(),
                    |key| known.is_none_or(|known| known.fits(key)),
                );
                write_text(&to, &text)?;
            }
            GLINT => {
                let source = source.glint.as_deref().ok_or_else(gone)?;
                let target = read_text(&to);
                if let Some(text) =
                    merge_glint(source, target.as_deref(), parts.keybinds, parts.glint)
                {
                    write_text(&to, &text)?;
                }
            }
            SODIUM => write_text(&to, source.sodium.as_deref().ok_or_else(gone)?)?,
            _ => {
                let source_dir = source.dir.as_ref().ok_or_else(gone)?;
                replace_with_copy(&source_dir.join(file), &to)?;
            }
        }
    }
    Ok(())
}

/// Carry over what Glint knows about the copied packs (where they came from, their
/// versions), so the target can check them for updates like the source could.
async fn copy_bookkeeping(
    paths: &Paths,
    from: &str,
    to: &str,
    kind: Kind,
    names: &[String],
) -> Result<()> {
    if names.is_empty() {
        return Ok(());
    }
    let known = index::scan(paths, from, kind).await?;
    let mut packs = index::scan(paths, to, kind).await?;
    for pack in &mut packs {
        if names.contains(&pack.filename)
            && let Some(original) = known.iter().find(|k| k.filename == pack.filename)
        {
            *pack = InstalledMod {
                enabled: pack.enabled,
                size: pack.size,
                ..original.clone()
            };
        }
    }
    index::save(paths, to, kind, &packs).await
}

/// Copy the chosen parts of `from`'s settings into `to` and report what was done.
/// Neither game may be running: each rewrites these files when it exits.
pub async fn apply(
    client: &reqwest::Client,
    paths: &Paths,
    from: &CopySource,
    to: &str,
    parts: Parts,
) -> Result<CopyPlan> {
    let (plan, known, source) = prepare(client, paths, from, to, parts).await?;
    let target_dir = paths.instance_game_dir(to);
    let files = plan.clone();
    tokio::task::spawn_blocking(move || copy_files(&source, &target_dir, &files, known.as_ref()))
        .await
        .map_err(|e| Error::Other(e.to_string()))??;
    if let Some(from) = from.instance() {
        copy_bookkeeping(paths, from, to, Kind::ResourcePacks, &plan.resource_packs).await?;
        copy_bookkeeping(paths, from, to, Kind::Shaders, &plan.shader_packs).await?;
    }
    Ok(plan)
}

#[cfg(test)]
fn untouched() -> [&'static str; 3] {
    ["servers.dat", "saves", "mods"]
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{instance::NewInstance, mods::iris, packformat::tests::write_zip};

    async fn make(paths: &Paths, name: &str, mc_version: &str) -> PathBuf {
        let new = NewInstance {
            name: name.into(),
            preset: None,
            mc_version: mc_version.into(),
            loader_version: "0.20.1".into(),
            glint_mod: true,
        };
        let created = instance::create(paths, new, 16384).await.unwrap();
        paths.instance_game_dir(&created.id)
    }

    fn from(id: &str) -> CopySource {
        CopySource::Instance(id.to_string())
    }

    fn write(path: PathBuf, contents: &str) {
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::write(path, contents).unwrap();
    }

    fn read(path: PathBuf) -> String {
        std::fs::read_to_string(path).unwrap()
    }

    fn pack(dir: &Path, name: &str, mcmeta: &str) {
        write_zip(&dir.join("resourcepacks").join(name), "pack.mcmeta", mcmeta);
    }

    /// A source with one of everything, including the things that must stay behind.
    async fn full_source(paths: &Paths, mc_version: &str) -> PathBuf {
        let source = make(paths, "Source", mc_version).await;
        write(
            source.join("options.txt"),
            "version:4325\nfov:0.5\nresourcePacks:[\"vanilla\",\"file/New.zip\",\"file/Old.zip\"]\nlastServer:theirs.example\nkey_key.jump:key.keyboard.j\n",
        );
        write(
            source.join("config/glintclient.json"),
            "{\"hud\":\"source\"}",
        );
        write(source.join("config/sodium-options.json"), "{\"quality\":1}");
        write(source.join("config/other-mod.json"), "{}");
        pack(
            &source,
            "New.zip",
            r#"{"pack":{"min_format":69,"max_format":97}}"#,
        );
        pack(&source, "Old.zip", r#"{"pack":{"pack_format":34}}"#);
        pack(&source, "Broken.zip", "not json");
        write(
            source.join("resourcepacks/Folder/pack.mcmeta"),
            r#"{"pack":{"min_format":97,"max_format":97}}"#,
        );
        write(source.join("resourcepacks/Folder/assets/a.png"), "png");
        write(source.join("resourcepacks/notes.txt"), "not a pack");
        write(source.join("shaderpacks/Shader.zip"), "zip");
        write(source.join("shaderpacks/Shader.zip.txt"), "SHADOWS=true");
        write(
            source.join("shaderpacks/Unpacked/shaders/final.fsh"),
            "void main(){}",
        );
        iris::set_active(&source, Some("Shader.zip")).await.unwrap();
        // Never copied.
        write(source.join("servers.dat"), "servers");
        write(source.join("saves/World/level.dat"), "world");
        write(source.join("mods/a.jar"), "jar");
        source
    }

    #[tokio::test]
    async fn copies_settings_and_packs_but_not_servers_worlds_or_mods() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        let source = full_source(&paths, "26.3").await;
        let target = make(&paths, "Target", "26.3").await;

        let done = apply(&client, &paths, &from("source"), "target", Parts::default())
            .await
            .unwrap();
        assert_eq!(
            done.files,
            [
                "options.txt",
                "config/glintclient.json",
                "config/sodium-options.json",
                "config/iris.properties"
            ]
        );
        // Same version: every pack comes along, whatever it says about itself.
        assert_eq!(
            done.resource_packs,
            ["Broken.zip", "Folder", "New.zip", "Old.zip"]
        );
        assert_eq!(done.shader_packs, ["Shader.zip", "Unpacked"]);
        assert!(done.skipped.is_empty() && done.overwrites.is_empty());
        // Only the missing-Iris warning: nothing needs converting on the same version.
        assert_eq!(done.notes.len(), 1);
        assert!(done.notes[0].contains("Iris"));

        assert_eq!(
            read(target.join("config/glintclient.json")),
            "{\"hud\":\"source\"}"
        );
        assert_eq!(
            read(target.join("config/sodium-options.json")),
            "{\"quality\":1}"
        );
        assert!(!target.join("config/other-mod.json").exists());
        assert!(target.join("resourcepacks/Folder/assets/a.png").is_file());
        assert!(!target.join("resourcepacks/notes.txt").exists());
        assert!(
            target
                .join("shaderpacks/Unpacked/shaders/final.fsh")
                .is_file()
        );
        assert_eq!(
            read(target.join("shaderpacks/Shader.zip.txt")),
            "SHADOWS=true"
        );
        assert_eq!(
            iris::active_pack(&target).await.unwrap().as_deref(),
            Some("Shader.zip")
        );
        let options = read(target.join("options.txt"));
        assert!(options.contains("key_key.jump:key.keyboard.j\n"));
        assert!(options.contains("resourcePacks:[\"vanilla\",\"file/New.zip\",\"file/Old.zip\"]"));
        assert!(!options.contains("lastServer"));

        for left in untouched() {
            assert!(!target.join(left).exists(), "{left} was copied");
            assert!(source.join(left).exists(), "{left} left the source");
        }
    }

    #[tokio::test]
    async fn skips_packs_that_do_not_fit_another_version() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        full_source(&paths, "1.21.1").await;
        let target = make(&paths, "Target", "26.3").await;
        // The target version's jar is already there, so nothing is downloaded.
        write_zip(
            &paths.version_dir("26.3").join("26.3.jar"),
            "version.json",
            r#"{"pack_version":{"resource_major":97,"resource_minor":1}}"#,
        );
        // Things the target already has.
        write(
            target.join("options.txt"),
            "fov:1.0\nlastServer:mine.example\n",
        );
        write(
            target.join("config/glintclient.json"),
            "{\"hud\":\"target\"}",
        );
        pack(&target, "New.zip", r#"{"pack":{"pack_format":97}}"#);
        pack(&target, "Mine.zip", r#"{"pack":{"pack_format":97}}"#);
        options::set_active(&target, "Mine.zip", true)
            .await
            .unwrap();
        write(target.join("servers.dat"), "my servers");

        // Planning changes nothing.
        let planned = plan(&client, &paths, &from("source"), "target", Parts::default())
            .await
            .unwrap();
        assert_eq!(
            read(target.join("config/glintclient.json")),
            "{\"hud\":\"target\"}"
        );
        // "Folder" says exactly 97, any minor; New.zip spans 69 to 97.
        assert_eq!(planned.resource_packs, ["Folder", "New.zip"]);
        let skipped: Vec<_> = planned
            .skipped
            .iter()
            .map(|s| (s.name.as_str(), s.reason.as_str()))
            .collect();
        assert_eq!(
            skipped,
            [
                (
                    "Broken.zip",
                    "It doesn't say which versions it's for, so it can't be checked."
                ),
                (
                    "Old.zip",
                    "It was made for older versions of Minecraft than 26.3."
                ),
            ]
        );
        assert_eq!(
            planned.overwrites,
            [
                "options.txt",
                "config/glintclient.json",
                "resourcepacks/New.zip"
            ]
        );
        // This stand-in jar has no list of settings, so they all go, and it says so.
        assert!(planned.skipped_options.is_empty());
        assert!(planned.notes.iter().any(|n| n.contains("couldn't check")));

        let done = apply(&client, &paths, &from("source"), "target", Parts::default())
            .await
            .unwrap();
        assert_eq!(done.resource_packs, planned.resource_packs);
        assert!(!target.join("resourcepacks/Old.zip").exists());
        assert!(!target.join("resourcepacks/Broken.zip").exists());
        // The target's own pack stays, but is off: the source didn't have it on.
        assert!(target.join("resourcepacks/Mine.zip").is_file());
        let options = read(target.join("options.txt"));
        assert!(options.starts_with("version:4325\nfov:0.5\n"));
        assert!(options.contains("resourcePacks:[\"vanilla\",\"file/New.zip\"]\n"));
        assert!(options.ends_with("lastServer:mine.example\n"));
        assert_eq!(read(target.join("servers.dat")), "my servers");
        assert_eq!(
            read(target.join("config/glintclient.json")),
            "{\"hud\":\"source\"}"
        );
    }

    const GLINT_SOURCE: &str = r##"{"version":1,"features":{
        "zoom":{"enabled":true,"settings":{"key":"key.keyboard.z","smooth":true}},
        "autoclicker":{"enabled":false,"settings":{"fast-left-key":"alt+key.mouse.left","cps":12.0}},
        "fps":{"enabled":true,"settings":{"label":true},"hud":{"x":4,"y":4}}}}"##;
    const GLINT_TARGET: &str = r##"{"version":1,"features":{
        "zoom":{"enabled":false,"settings":{"key":"key.keyboard.c","smooth":false}},
        "fps":{"enabled":false,"settings":{"label":false},"hud":{"x":90,"y":90}}}}"##;

    fn json(text: &str) -> Value {
        serde_json::from_str(text).unwrap()
    }

    #[test]
    fn glint_keybinds_and_settings_merge_separately() {
        assert!(is_key_binding(&json("\"ctrl+shift+key.keyboard.6\"")));
        assert!(is_key_binding(&json("\"key.keyboard.unknown\"")));
        assert!(is_key_binding(&json("\"scancode.86\"")));
        for other in [
            "\"one_line\"",
            "\"{x} {y} {z}\"",
            "\"#FFFFFFFF\"",
            "true",
            "4",
        ] {
            assert!(!is_key_binding(&json(other)), "{other}");
        }

        // Both: the source's file as it is.
        assert_eq!(
            merge_glint(GLINT_SOURCE, Some(GLINT_TARGET), true, true).as_deref(),
            Some(GLINT_SOURCE)
        );
        assert_eq!(
            merge_glint(GLINT_SOURCE, Some(GLINT_TARGET), false, false),
            None
        );

        // Keybinds alone: the target's settings and layout with the source's keys. A
        // feature the target never saved is mentioned only for its key.
        let keys = json(&merge_glint(GLINT_SOURCE, Some(GLINT_TARGET), true, false).unwrap());
        let features = &keys["features"];
        assert_eq!(features["zoom"]["settings"]["key"], "key.keyboard.z");
        assert_eq!(features["zoom"]["settings"]["smooth"], false);
        assert_eq!(features["zoom"]["enabled"], false);
        assert_eq!(features["fps"]["hud"]["x"], 90);
        assert_eq!(
            features["autoclicker"],
            json(r#"{"settings":{"fast-left-key":"alt+key.mouse.left"}}"#)
        );
        // Into an instance with no Glint settings yet.
        let fresh = json(&merge_glint(GLINT_SOURCE, None, true, false).unwrap());
        assert_eq!(fresh["version"], 1);
        assert_eq!(
            fresh["features"]["zoom"],
            json(r#"{"settings":{"key":"key.keyboard.z"}}"#)
        );
        // A source with no keybinds leaves the target's file alone.
        assert_eq!(
            merge_glint(
                GLINT_TARGET.replace("key.keyboard.c", "x").as_str(),
                None,
                true,
                false
            ),
            None
        );

        // Everything but keybinds: the source's settings and layout, the target's keys.
        let rest = json(&merge_glint(GLINT_SOURCE, Some(GLINT_TARGET), false, true).unwrap());
        let features = &rest["features"];
        assert_eq!(features["zoom"]["settings"]["key"], "key.keyboard.c");
        assert_eq!(features["zoom"]["settings"]["smooth"], true);
        assert_eq!(features["fps"]["hud"]["x"], 4);
        // The target had no key here, so the mod's default applies.
        assert_eq!(features["autoclicker"]["settings"], json(r#"{"cps":12.0}"#));

        assert_eq!(
            merge_glint("not json", Some(GLINT_TARGET), true, false),
            None
        );
    }

    #[tokio::test]
    async fn copies_only_the_parts_asked_for() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        let source = full_source(&paths, "26.3").await;
        write(source.join("config/glintclient.json"), GLINT_SOURCE);
        let target = make(&paths, "Target", "26.3").await;
        write(
            target.join("options.txt"),
            "version:4700\nfov:1.0\nkey_key.jump:key.keyboard.space\nlastServer:mine.example\n",
        );
        write(target.join("config/glintclient.json"), GLINT_TARGET);
        write(target.join("config/sodium-options.json"), "{\"quality\":9}");

        let keybinds = Parts {
            keybinds: true,
            game: false,
            glint: false,
            packs: false,
        };
        let done = apply(&client, &paths, &from("source"), "target", keybinds)
            .await
            .unwrap();
        assert_eq!(done.items, ["Keybinds"]);
        assert_eq!(done.files, ["options.txt", "config/glintclient.json"]);
        assert_eq!(done.overwrites, done.files);
        assert!(done.resource_packs.is_empty() && done.shader_packs.is_empty());
        assert!(done.notes.is_empty());
        assert_eq!(
            read(target.join("options.txt")),
            "key_key.jump:key.keyboard.j\nversion:4700\nfov:1.0\nlastServer:mine.example\n"
        );
        let glint = json(&read(target.join("config/glintclient.json")));
        assert_eq!(
            glint["features"]["zoom"]["settings"]["key"],
            "key.keyboard.z"
        );
        assert_eq!(glint["features"]["fps"]["hud"]["x"], 90);
        assert_eq!(
            read(target.join("config/sodium-options.json")),
            "{\"quality\":9}"
        );
        assert!(!target.join("resourcepacks").exists());
        assert!(!target.join("config/iris.properties").exists());

        // Game settings alone: Sodium's come with them, keybinds and Glint stay.
        let game = Parts {
            keybinds: false,
            game: true,
            glint: false,
            packs: false,
        };
        let done = apply(&client, &paths, &from("source"), "target", game)
            .await
            .unwrap();
        assert_eq!(
            done.items,
            ["Game and video settings", "Sodium's video settings"]
        );
        let options = read(target.join("options.txt"));
        assert!(options.starts_with("version:4325\nfov:0.5\n"));
        assert!(options.contains("key_key.jump:key.keyboard.j\n"));
        assert!(!options.contains("resourcePacks"));
        assert_eq!(
            read(target.join("config/sodium-options.json")),
            "{\"quality\":1}"
        );
        assert_eq!(
            json(&read(target.join("config/glintclient.json")))["features"]["fps"]["hud"]["x"],
            90
        );

        let nothing = Parts {
            game: false,
            ..keybinds
        };
        let nothing = Parts {
            keybinds: false,
            ..nothing
        };
        let done = apply(&client, &paths, &from("source"), "target", nothing)
            .await
            .unwrap();
        assert!(done.files.is_empty() && done.items.is_empty());
        assert!(done.notes[0].contains("Nothing is chosen"));
    }

    #[tokio::test]
    async fn leaves_out_settings_another_version_does_not_have() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        let source = make(&paths, "Source", "1.21.1").await;
        write(
            source.join("options.txt"),
            "version:3955\nfov:0.5\noldSetting:true\nkey_key.jump:key.keyboard.j\nkey_key.old:key.keyboard.o\nkey_key.glintclient.menu:key.keyboard.right.shift\nsoundCategory_master:1.0\n",
        );
        let target = make(&paths, "Target", "26.3").await;
        // Both versions are installed, so nothing is downloaded.
        optionkeys::tests::write_jar(
            &paths,
            "1.21.1",
            &["fov", "oldSetting", "key.jump", "key.old"],
        );
        optionkeys::tests::write_jar(&paths, "26.3", &["fov", "newSetting", "key.jump"]);

        let planned = plan(&client, &paths, &from("source"), "target", Parts::default())
            .await
            .unwrap();
        assert_eq!(planned.skipped_options, ["oldSetting", "key_key.old"]);
        assert!(planned.notes.is_empty());
        assert!(!target.join("options.txt").exists());

        let done = apply(&client, &paths, &from("source"), "target", Parts::default())
            .await
            .unwrap();
        assert_eq!(done.skipped_options, planned.skipped_options);
        // The game's own settings it doesn't have are gone; a mod's keybind and the
        // file's version, which lets the game convert the rest, are kept.
        assert_eq!(
            read(target.join("options.txt")),
            "version:3955\nfov:0.5\nkey_key.jump:key.keyboard.j\nkey_key.glintclient.menu:key.keyboard.right.shift\nsoundCategory_master:1.0\n"
        );

        // Only what is being copied is reported.
        let game = Parts {
            keybinds: false,
            ..Parts::default()
        };
        let planned = plan(&client, &paths, &from("source"), "target", game)
            .await
            .unwrap();
        assert_eq!(planned.skipped_options, ["oldSetting"]);
    }

    #[tokio::test]
    async fn carries_over_where_packs_came_from() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let source = make(&paths, "Source", "26.3").await;
        make(&paths, "Target", "26.3").await;
        pack(&source, "Tracked.zip", r#"{"pack":{"pack_format":97}}"#);
        let mut known = index::scan(&paths, "source", Kind::ResourcePacks)
            .await
            .unwrap();
        known[0].title = "Tracked Pack".into();
        known[0].source = Some(Source::Modrinth);
        known[0].project_id = Some("proj".into());
        index::save(&paths, "source", Kind::ResourcePacks, &known)
            .await
            .unwrap();

        apply(
            &reqwest::Client::new(),
            &paths,
            &from("source"),
            "target",
            Parts::default(),
        )
        .await
        .unwrap();
        let copied = index::scan(&paths, "target", Kind::ResourcePacks)
            .await
            .unwrap();
        assert_eq!(copied[0].title, "Tracked Pack");
        assert!(copied[0].is_project(Source::Modrinth, "proj"));
        // Not switched on: the source never had it on.
        assert!(!copied[0].enabled);
    }

    #[tokio::test]
    async fn an_unlaunched_source_and_bad_requests() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        make(&paths, "Source", "26.3").await;
        let target = make(&paths, "Target", "26.3").await;
        write(target.join("options.txt"), "fov:1.0\n");

        let done = apply(&client, &paths, &from("source"), "target", Parts::default())
            .await
            .unwrap();
        assert!(done.files.is_empty() && done.overwrites.is_empty());
        assert!(done.notes[0].contains("to copy yet"));
        assert_eq!(read(target.join("options.txt")), "fov:1.0\n");

        assert!(
            apply(&client, &paths, &from("target"), "target", Parts::default())
                .await
                .is_err()
        );
        assert!(
            apply(
                &client,
                &paths,
                &from("missing"),
                "target",
                Parts::default()
            )
            .await
            .is_err()
        );
        assert!(
            apply(
                &client,
                &paths,
                &from("../source"),
                "target",
                Parts::default()
            )
            .await
            .is_err()
        );
    }
}
