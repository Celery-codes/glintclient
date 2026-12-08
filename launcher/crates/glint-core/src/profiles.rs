//! Settings profiles: a named, saved set of settings that any instance can use.
//!
//! A profile is made from an instance and holds any of: keybinds (the game's and
//! Glint's), the game's other settings (video included, and Sodium's), and Glint's
//! configuration with the HUD layout. Never resource packs or shaders: those are
//! files, not settings.
//!
//! Each profile is one JSON file in the launcher's shared folder, so the Glint mod can
//! list them and switch keybinds in the game. That same file is what exporting hands
//! out and importing takes in. Applying a profile to an instance goes through
//! `settings_copy`, the same way copying from another instance does.

use std::{
    collections::BTreeMap,
    path::{Path, PathBuf},
};

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::{
    Error, Result, fs_util,
    instance::{self, Instance},
    mods::options,
    paths::Paths,
    settings_copy::{self, Parts, Settings},
};

/// The file format this launcher writes, and the newest it reads.
const FORMAT: u32 = 1;
/// A real profile is a few tens of kilobytes. Anything far past that isn't one.
const MAX_FILE_BYTES: u64 = 4 * 1024 * 1024;
const MAX_NAME_CHARS: usize = 60;

/// Keybinds, kept by name so the mod can apply them without knowing the files.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Keybinds {
    /// The game's keybinds and other mods', as `options.txt` has them without the
    /// `key_` in front: `key.jump` to `key.keyboard.space`.
    #[serde(default)]
    pub game: BTreeMap<String, String>,
    /// Glint's own, by feature and then setting: `zoom`, `key`, `key.keyboard.c`.
    /// These can have modifiers (`alt+key.mouse.left`), which the game's can't.
    #[serde(default)]
    pub glint: BTreeMap<String, BTreeMap<String, String>>,
}

impl Keybinds {
    fn count(&self) -> usize {
        self.game.len() + self.glint.values().map(BTreeMap::len).sum::<usize>()
    }
}

/// The game's settings other than keybinds.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Game {
    /// Lines of `options.txt`, by name.
    #[serde(default)]
    pub options: BTreeMap<String, String>,
    /// Sodium's settings file, if the instance had one.
    #[serde(default)]
    pub sodium: Option<Value>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Profile {
    pub format: u32,
    pub id: String,
    pub name: String,
    /// The Minecraft version of the instance it was saved from.
    pub mc_version: String,
    /// The instance it was last saved from, by name.
    #[serde(default)]
    pub source_name: Option<String>,
    pub created_at: u64,
    pub updated_at: u64,
    /// The `version:` of the options file the settings came from, which tells another
    /// Minecraft version how to read them.
    #[serde(default)]
    pub options_version: Option<String>,
    #[serde(default)]
    pub keybinds: Option<Keybinds>,
    #[serde(default)]
    pub game: Option<Game>,
    /// Glint's configuration without its keybinds.
    #[serde(default)]
    pub glint: Option<Value>,
}

/// A profile as lists show it.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Summary {
    pub id: String,
    pub name: String,
    pub mc_version: String,
    pub source_name: Option<String>,
    pub created_at: u64,
    pub updated_at: u64,
    /// The parts it holds. Never packs.
    pub parts: Parts,
    pub keybind_count: usize,
}

impl Profile {
    fn parts(&self) -> Parts {
        Parts {
            keybinds: self.keybinds.is_some(),
            game: self.game.is_some(),
            glint: self.glint.is_some(),
            packs: false,
        }
    }

    pub fn summary(&self) -> Summary {
        Summary {
            id: self.id.clone(),
            name: self.name.clone(),
            mc_version: self.mc_version.clone(),
            source_name: self.source_name.clone(),
            created_at: self.created_at,
            updated_at: self.updated_at,
            parts: self.parts(),
            keybind_count: self.keybinds.as_ref().map_or(0, Keybinds::count),
        }
    }
}

fn file(paths: &Paths, id: &str) -> PathBuf {
    paths.profiles_dir().join(format!("{id}.json"))
}

/// Ids become file names, so anything but `[a-z0-9-]` is rejected outright.
fn check_id(id: &str) -> Result<()> {
    let ok = !id.is_empty()
        && id
            .chars()
            .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '-');
    if ok {
        Ok(())
    } else {
        Err(Error::NotFound(format!("profile {id}")))
    }
}

fn validate_name(name: &str) -> Result<String> {
    let name = name.trim();
    if name.is_empty() {
        return Err(Error::Config("Give the profile a name.".into()));
    }
    Ok(name.chars().take(MAX_NAME_CHARS).collect())
}

async fn unique_id(paths: &Paths, name: &str) -> String {
    let base = match instance::slugify(name) {
        slug if slug == "instance" => "profile".to_string(),
        slug => slug,
    };
    let mut candidate = base.clone();
    let mut n = 2;
    while tokio::fs::try_exists(file(paths, &candidate))
        .await
        .unwrap_or(false)
    {
        candidate = format!("{base}-{n}");
        n += 1;
    }
    candidate
}

async fn save(paths: &Paths, profile: &Profile) -> Result<()> {
    check_id(&profile.id)?;
    fs_util::write_json(&file(paths, &profile.id), profile).await
}

pub async fn get(paths: &Paths, id: &str) -> Result<Profile> {
    check_id(id)?;
    fs_util::read_json_opt(&file(paths, id))
        .await?
        .ok_or_else(|| Error::NotFound(format!("profile {id}")))
}

/// Every profile, by name.
pub async fn list(paths: &Paths) -> Result<Vec<Summary>> {
    let mut profiles = Vec::new();
    let mut dir = match tokio::fs::read_dir(paths.profiles_dir()).await {
        Ok(dir) => dir,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(profiles),
        Err(e) => return Err(e.into()),
    };
    while let Some(entry) = dir.next_entry().await? {
        let path = entry.path();
        if path.extension().is_none_or(|ext| ext != "json") {
            continue;
        }
        // A file that isn't a profile, or is named for another id, isn't ours to list.
        if let Ok(Some(profile)) = fs_util::read_json_opt::<Profile>(&path).await
            && path
                .file_stem()
                .is_some_and(|stem| stem == profile.id.as_str())
        {
            profiles.push(profile.summary());
        }
    }
    profiles.sort_by_key(|p| (p.name.to_lowercase(), p.id.clone()));
    Ok(profiles)
}

/// What a profile holds, taken from settings.
struct Contents {
    options_version: Option<String>,
    keybinds: Option<Keybinds>,
    game: Option<Game>,
    glint: Option<Value>,
}

/// The chosen parts of `settings`. A part the settings don't have (an instance that
/// has never run has none) is left out rather than saved empty.
fn capture(settings: &Settings, parts: Parts) -> Contents {
    let options = settings.options.as_deref();
    let config: Option<Value> = settings
        .glint
        .as_deref()
        .and_then(|text| serde_json::from_str(text).ok());

    let keybinds = parts.keybinds.then(|| {
        let mut keybinds = Keybinds {
            game: options
                .map(|text| options::entries(text, true))
                .unwrap_or_default()
                .into_iter()
                .collect(),
            glint: BTreeMap::new(),
        };
        for (feature, setting, binding) in config
            .as_ref()
            .map(settings_copy::glint_keys)
            .unwrap_or_default()
        {
            if let Value::String(binding) = binding {
                keybinds
                    .glint
                    .entry(feature)
                    .or_default()
                    .insert(setting, binding);
            }
        }
        keybinds
    });
    let game = parts.game.then(|| Game {
        options: options
            .map(|text| options::entries(text, false))
            .unwrap_or_default()
            .into_iter()
            .collect(),
        sodium: settings
            .sodium
            .as_deref()
            .and_then(|text| serde_json::from_str(text).ok()),
    });
    let glint = config.filter(|_| parts.glint).map(|mut config| {
        settings_copy::remove_glint_keys(&mut config);
        config
    });
    Contents {
        options_version: options.and_then(options::version),
        keybinds: keybinds.filter(|k| k.count() > 0),
        game: game.filter(|g| !g.options.is_empty() || g.sodium.is_some()),
        glint,
    }
}

async fn capture_instance(
    paths: &Paths,
    instance_id: &str,
    parts: Parts,
) -> Result<(Instance, Contents)> {
    let instance = instance::get(paths, instance_id).await?;
    let settings = settings_copy::instance_settings(paths, &instance);
    let contents = capture(&settings, parts);
    if contents.keybinds.is_none() && contents.game.is_none() && contents.glint.is_none() {
        return Err(Error::Config(format!(
            "{} has none of those settings saved yet. The game saves them the first time it runs.",
            instance.name
        )));
    }
    Ok((instance, contents))
}

/// Save the chosen parts of an instance's settings as a new profile.
pub async fn create(paths: &Paths, name: &str, instance_id: &str, parts: Parts) -> Result<Summary> {
    let name = validate_name(name)?;
    let (instance, contents) = capture_instance(paths, instance_id, parts).await?;
    let now = fs_util::now_unix();
    let profile = Profile {
        format: FORMAT,
        id: unique_id(paths, &name).await,
        name,
        mc_version: instance.mc_version,
        source_name: Some(instance.name),
        created_at: now,
        updated_at: now,
        options_version: contents.options_version,
        keybinds: contents.keybinds,
        game: contents.game,
        glint: contents.glint,
    };
    save(paths, &profile).await?;
    Ok(profile.summary())
}

/// Replace what a profile holds with the chosen parts of an instance's settings. Its
/// name stays. Parts not chosen are dropped: afterwards the profile is what was saved
/// just now, not a mix of two saves.
pub async fn update(paths: &Paths, id: &str, instance_id: &str, parts: Parts) -> Result<Summary> {
    let existing = get(paths, id).await?;
    let (instance, contents) = capture_instance(paths, instance_id, parts).await?;
    let profile = Profile {
        format: FORMAT,
        mc_version: instance.mc_version,
        source_name: Some(instance.name),
        updated_at: fs_util::now_unix(),
        options_version: contents.options_version,
        keybinds: contents.keybinds,
        game: contents.game,
        glint: contents.glint,
        ..existing
    };
    save(paths, &profile).await?;
    Ok(profile.summary())
}

pub async fn rename(paths: &Paths, id: &str, name: &str) -> Result<Summary> {
    let mut profile = get(paths, id).await?;
    profile.name = validate_name(name)?;
    save(paths, &profile).await?;
    Ok(profile.summary())
}

pub async fn duplicate(paths: &Paths, id: &str) -> Result<Summary> {
    let source = get(paths, id).await?;
    let name = validate_name(&format!("{} (copy)", source.name))?;
    let now = fs_util::now_unix();
    let copy = Profile {
        id: unique_id(paths, &name).await,
        name,
        created_at: now,
        updated_at: now,
        ..source
    };
    save(paths, &copy).await?;
    Ok(copy.summary())
}

pub async fn delete(paths: &Paths, id: &str) -> Result<()> {
    get(paths, id).await?;
    tokio::fs::remove_file(file(paths, id)).await?;
    Ok(())
}

/// Write a profile to a file of the user's choosing.
pub async fn export(paths: &Paths, id: &str, to: &Path) -> Result<()> {
    let profile = get(paths, id).await?;
    fs_util::write_json(to, &profile).await
}

/// Whether a name or value can sit on a line of `options.txt` without breaking it or
/// adding lines of its own.
fn one_line(text: &str) -> bool {
    !text.contains(['\n', '\r'])
}

fn option_name(name: &str) -> bool {
    !name.is_empty() && one_line(name) && !name.contains(':')
}

/// Drop anything from a file that came from elsewhere that couldn't have been written
/// by saving a profile here.
fn clean(profile: &mut Profile) {
    profile.options_version = profile
        .options_version
        .take()
        .filter(|version| !version.is_empty() && version.chars().all(|c| c.is_ascii_digit()));
    if let Some(keybinds) = &mut profile.keybinds {
        keybinds
            .game
            .retain(|name, key| option_name(name) && one_line(key));
    }
    if let Some(game) = &mut profile.game {
        game.options
            .retain(|name, value| option_name(name) && one_line(value));
        // Keybinds and the lines the launcher manages belong elsewhere.
        let text: String = game
            .options
            .keys()
            .map(|name| format!("{name}:\n"))
            .collect();
        let allowed: std::collections::BTreeSet<String> = options::entries(&text, false)
            .into_iter()
            .map(|(name, _)| name)
            .collect();
        game.options.retain(|name, _| allowed.contains(name));
    }
    if profile
        .glint
        .as_ref()
        .is_some_and(|config| !config.is_object())
    {
        profile.glint = None;
    }
    if let Some(config) = &mut profile.glint {
        settings_copy::remove_glint_keys(config);
    }
}

/// Add a profile from a file that was exported, here or by someone else. It gets a
/// new id, so it never replaces a profile that is already here.
pub async fn import(paths: &Paths, from: &Path) -> Result<Summary> {
    let not_a_profile = || Error::Config("That file isn't a Glint settings profile.".into());
    let size = tokio::fs::metadata(from).await?.len();
    if size > MAX_FILE_BYTES {
        return Err(not_a_profile());
    }
    let bytes = tokio::fs::read(from).await?;
    let mut profile: Profile = serde_json::from_slice(&bytes).map_err(|_| not_a_profile())?;
    if profile.format > FORMAT {
        return Err(Error::Config(
            "That profile was made by a newer version of Glint. Update Glint to import it.".into(),
        ));
    }
    clean(&mut profile);
    profile.keybinds = profile.keybinds.take().filter(|k| k.count() > 0);
    profile.game = profile
        .game
        .take()
        .filter(|g| !g.options.is_empty() || g.sodium.is_some());
    if profile.keybinds.is_none() && profile.game.is_none() && profile.glint.is_none() {
        return Err(Error::Config("That profile has no settings in it.".into()));
    }
    profile.format = FORMAT;
    profile.name = validate_name(&profile.name)?;
    profile.id = unique_id(paths, &profile.name).await;
    save(paths, &profile).await?;
    Ok(profile.summary())
}

/// A profile as settings to copy from: the files an instance would have had, put
/// back together from what was saved.
pub(crate) async fn settings(paths: &Paths, id: &str) -> Result<Settings> {
    let profile = get(paths, id).await?;
    let has = profile.parts();

    let mut lines = Vec::new();
    if let Some(game) = &profile.game {
        lines.extend(
            game.options
                .iter()
                .map(|(name, value)| format!("{name}:{value}")),
        );
    }
    if let Some(keybinds) = &profile.keybinds {
        lines.extend(
            keybinds
                .game
                .iter()
                .map(|(name, key)| format!("key_{name}:{key}")),
        );
    }
    let options = (!lines.is_empty()).then(|| {
        let version = profile
            .options_version
            .iter()
            .map(|version| format!("version:{version}"));
        let mut text = version.chain(lines).collect::<Vec<_>>().join("\n");
        text.push('\n');
        text
    });

    let keys: Vec<(String, String, Value)> = profile
        .keybinds
        .iter()
        .flat_map(|keybinds| &keybinds.glint)
        .flat_map(|(feature, settings)| {
            settings.iter().map(move |(setting, binding)| {
                (
                    feature.clone(),
                    setting.clone(),
                    Value::String(binding.clone()),
                )
            })
        })
        .collect();
    let glint = (profile.glint.is_some() || !keys.is_empty()).then(|| {
        let mut config = profile
            .glint
            .clone()
            .unwrap_or_else(|| serde_json::json!({ "version": 1 }));
        settings_copy::set_glint_keys(&mut config, keys);
        config.to_string()
    });
    let sodium = profile
        .game
        .as_ref()
        .and_then(|game| game.sodium.as_ref())
        .and_then(|sodium| serde_json::to_string_pretty(sodium).ok());

    Ok(Settings {
        name: profile.name,
        mc_version: profile.mc_version,
        options,
        glint,
        sodium,
        dir: None,
        has,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{instance::NewInstance, settings_copy::CopySource};

    const OPTIONS: &str = "version:4325\nfov:0.5\ngamma:1.0\nresourcePacks:[\"vanilla\",\"file/Mine.zip\"]\nlastServer:theirs.example\nkey_key.jump:key.keyboard.j\nkey_key.glintclient.menu:key.keyboard.right.shift\n";
    const GLINT: &str = r##"{"version":1,"features":{
        "zoom":{"enabled":true,"settings":{"key":"key.keyboard.z","smooth":true}},
        "autoclicker":{"enabled":false,"settings":{"fast-left-key":"alt+key.mouse.left"}},
        "fps":{"enabled":true,"settings":{"label":true},"hud":{"x":4,"y":4}}}}"##;

    const ALL: Parts = Parts {
        keybinds: true,
        game: true,
        glint: true,
        packs: false,
    };
    const KEYBINDS: Parts = Parts {
        keybinds: true,
        game: false,
        glint: false,
        packs: false,
    };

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

    fn write(path: PathBuf, contents: &str) {
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::write(path, contents).unwrap();
    }

    fn read(path: PathBuf) -> String {
        std::fs::read_to_string(path).unwrap()
    }

    fn json(text: &str) -> Value {
        serde_json::from_str(text).unwrap()
    }

    /// An instance that has been played, with one of everything.
    async fn played(paths: &Paths, name: &str) -> PathBuf {
        let dir = make(paths, name, "26.3").await;
        write(dir.join("options.txt"), OPTIONS);
        write(dir.join("config/glintclient.json"), GLINT);
        write(dir.join("config/sodium-options.json"), "{\"quality\":1}");
        write(dir.join("resourcepacks/Mine.zip"), "zip");
        write(dir.join("servers.dat"), "servers");
        dir
    }

    #[tokio::test]
    async fn saves_the_chosen_parts_of_an_instance() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        played(&paths, "Source").await;

        let all = create(&paths, "  Everything  ", "source", ALL)
            .await
            .unwrap();
        assert_eq!(
            (all.id.as_str(), all.name.as_str()),
            ("everything", "Everything")
        );
        assert_eq!(all.parts, ALL);
        // Two of the game's and two of Glint's.
        assert_eq!(all.keybind_count, 4);
        assert_eq!(all.source_name.as_deref(), Some("Source"));
        assert_eq!(all.mc_version, "26.3");

        let saved = get(&paths, "everything").await.unwrap();
        let keybinds = saved.keybinds.unwrap();
        assert_eq!(keybinds.game["key.jump"], "key.keyboard.j");
        assert_eq!(
            keybinds.glint["autoclicker"]["fast-left-key"],
            "alt+key.mouse.left"
        );
        let game = saved.game.unwrap();
        // Settings only: not the packs that are on, the last server or the version.
        assert_eq!(game.options.keys().collect::<Vec<_>>(), ["fov", "gamma"]);
        assert_eq!(game.sodium, Some(json("{\"quality\":1}")));
        assert_eq!(saved.options_version.as_deref(), Some("4325"));
        let glint = saved.glint.unwrap();
        assert_eq!(glint["features"]["fps"]["hud"]["x"], 4);
        // Glint's keybinds are with the keybinds, not here.
        assert_eq!(
            glint["features"]["zoom"]["settings"],
            json("{\"smooth\":true}")
        );
        // In the folder the mod is told about.
        assert!(dir.path().join("shared/profiles/everything.json").is_file());

        let keys = create(&paths, "Everything", "source", KEYBINDS)
            .await
            .unwrap();
        assert_eq!(keys.id, "everything-2");
        assert_eq!(keys.parts, KEYBINDS);
        let saved = get(&paths, "everything-2").await.unwrap();
        assert!(saved.game.is_none() && saved.glint.is_none());

        // An instance that has never run has nothing to save.
        make(&paths, "Fresh", "26.3").await;
        assert!(create(&paths, "Empty", "fresh", ALL).await.is_err());
        assert!(create(&paths, "  ", "source", ALL).await.is_err());
        assert!(create(&paths, "X", "missing", ALL).await.is_err());
        assert_eq!(list(&paths).await.unwrap().len(), 2);
    }

    #[tokio::test]
    async fn applies_to_an_instance_without_touching_what_it_does_not_hold() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        played(&paths, "Source").await;
        create(&paths, "PvP", "source", KEYBINDS).await.unwrap();
        create(&paths, "Full", "source", ALL).await.unwrap();

        let target = make(&paths, "Target", "26.3").await;
        write(
            target.join("options.txt"),
            "version:4700\nfov:1.0\nresourcePacks:[\"file/Theirs.zip\"]\nkey_key.jump:key.keyboard.space\nlastServer:mine.example\n",
        );
        write(
            target.join("config/glintclient.json"),
            r#"{"version":1,"features":{"zoom":{"enabled":false,"settings":{"key":"key.keyboard.c","smooth":false}}}}"#,
        );

        // Everything is asked for, but a keybind profile only has keybinds to give:
        // the target's own settings stay.
        let pvp = CopySource::Profile("pvp".into());
        let planned = settings_copy::plan(&client, &paths, &pvp, "target", Parts::default())
            .await
            .unwrap();
        assert_eq!(planned.items, ["Keybinds"]);
        assert_eq!(planned.parts, KEYBINDS);
        assert_eq!(planned.source_name, "PvP");
        assert!(planned.notes.is_empty());
        assert!(read(target.join("options.txt")).contains("key.keyboard.space"));

        settings_copy::apply(&client, &paths, &pvp, "target", Parts::default())
            .await
            .unwrap();
        assert_eq!(
            read(target.join("options.txt")),
            "key_key.glintclient.menu:key.keyboard.right.shift\nkey_key.jump:key.keyboard.j\nversion:4700\nfov:1.0\nresourcePacks:[\"file/Theirs.zip\"]\nlastServer:mine.example\n"
        );
        let glint = json(&read(target.join("config/glintclient.json")));
        assert_eq!(
            glint["features"]["zoom"]["settings"]["key"],
            "key.keyboard.z"
        );
        assert_eq!(glint["features"]["zoom"]["settings"]["smooth"], false);
        assert_eq!(glint["features"]["zoom"]["enabled"], false);
        assert!(!target.join("config/sodium-options.json").exists());

        // The full profile, taking only the game settings.
        let game = Parts {
            keybinds: false,
            game: true,
            glint: false,
            packs: true,
        };
        let full = CopySource::Profile("full".into());
        let done = settings_copy::apply(&client, &paths, &full, "target", game)
            .await
            .unwrap();
        assert_eq!(
            done.items,
            ["Game and video settings", "Sodium's video settings"]
        );
        assert!(done.resource_packs.is_empty() && done.shader_packs.is_empty());
        let options = read(target.join("options.txt"));
        assert!(options.starts_with("version:4325\nfov:0.5\ngamma:1.0\n"));
        // The target's packs and server were never the profile's to change.
        assert!(options.contains("resourcePacks:[\"file/Theirs.zip\"]\n"));
        assert!(options.ends_with("lastServer:mine.example\n"));
        assert_eq!(
            json(&read(target.join("config/sodium-options.json"))),
            json("{\"quality\":1}")
        );
        assert!(!target.join("resourcepacks").exists());
        assert!(!target.join("servers.dat").exists());

        // Everything, into an instance that has never run.
        let fresh = make(&paths, "Fresh", "26.3").await;
        settings_copy::apply(&client, &paths, &full, "fresh", Parts::default())
            .await
            .unwrap();
        assert_eq!(
            read(fresh.join("options.txt")),
            "version:4325\nfov:0.5\ngamma:1.0\nkey_key.glintclient.menu:key.keyboard.right.shift\nkey_key.jump:key.keyboard.j\n"
        );
        // The same configuration the source had, keybinds and all.
        assert_eq!(
            json(&read(fresh.join("config/glintclient.json"))),
            json(GLINT)
        );

        // Asking a keybind profile for parts it lacks changes nothing, and says so.
        let done = settings_copy::apply(&client, &paths, &pvp, "fresh", game)
            .await
            .unwrap();
        assert!(done.files.is_empty());
        assert!(done.notes[0].contains("doesn't hold"));
        let missing = CopySource::Profile("missing".into());
        assert!(
            settings_copy::plan(&client, &paths, &missing, "fresh", ALL)
                .await
                .is_err()
        );
    }

    #[tokio::test]
    async fn rename_update_duplicate_and_delete() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let source = played(&paths, "Source").await;
        let made = create(&paths, "PvP", "source", ALL).await.unwrap();

        let renamed = rename(&paths, "pvp", " Building ").await.unwrap();
        assert_eq!(
            (renamed.id.as_str(), renamed.name.as_str()),
            ("pvp", "Building")
        );
        assert!(rename(&paths, "pvp", " ").await.is_err());

        // Updating overwrites what it holds with what is chosen now; the name stays.
        write(
            source.join("options.txt"),
            "version:4325\nfov:0.9\nkey_key.jump:key.keyboard.k\n",
        );
        let updated = update(&paths, "pvp", "source", KEYBINDS).await.unwrap();
        assert_eq!(updated.name, "Building");
        assert_eq!(updated.parts, KEYBINDS);
        assert_eq!(updated.created_at, made.created_at);
        let saved = get(&paths, "pvp").await.unwrap();
        assert_eq!(saved.keybinds.unwrap().game["key.jump"], "key.keyboard.k");
        assert!(update(&paths, "missing", "source", ALL).await.is_err());

        let copy = duplicate(&paths, "pvp").await.unwrap();
        assert_eq!(
            (copy.id.as_str(), copy.name.as_str()),
            ("building-copy", "Building (copy)")
        );
        assert_eq!(copy.parts, KEYBINDS);
        let names: Vec<String> = list(&paths)
            .await
            .unwrap()
            .into_iter()
            .map(|p| p.name)
            .collect();
        assert_eq!(names, ["Building", "Building (copy)"]);

        delete(&paths, "pvp").await.unwrap();
        assert!(get(&paths, "pvp").await.is_err());
        assert_eq!(list(&paths).await.unwrap().len(), 1);
        // Ids can't point outside the profiles folder.
        for bad in ["..", "../config", "a/b", "A", ""] {
            assert!(delete(&paths, bad).await.is_err(), "{bad}");
            assert!(get(&paths, bad).await.is_err(), "{bad}");
        }
        assert!(dir.path().join("instances/source").exists());
    }

    #[tokio::test]
    async fn exports_and_imports_one_file() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        played(&paths, "Source").await;
        create(&paths, "PvP", "source", ALL).await.unwrap();
        let exported = dir.path().join("out/PvP.glintprofile");
        export(&paths, "pvp", &exported).await.unwrap();

        // Into a launcher that already has one called that: both are kept.
        let imported = import(&paths, &exported).await.unwrap();
        assert_eq!(
            (imported.id.as_str(), imported.name.as_str()),
            ("pvp-2", "PvP")
        );
        assert_eq!(imported.parts, ALL);
        let (a, b) = (
            get(&paths, "pvp").await.unwrap(),
            get(&paths, "pvp-2").await.unwrap(),
        );
        assert_eq!((a.keybinds, a.game, a.glint), (b.keybinds, b.game, b.glint));

        // Into another launcher altogether.
        let other = tempfile::tempdir().unwrap();
        let elsewhere = Paths::new(other.path());
        assert_eq!(import(&elsewhere, &exported).await.unwrap().id, "pvp");

        // A file from elsewhere can't smuggle lines into options.txt, choose where it
        // is saved, or bring keybinds in as settings.
        let hostile = dir.path().join("hostile.glintprofile");
        write(
            hostile.clone(),
            r#"{"format":1,"id":"../../config","name":"Hostile","mc_version":"26.3","created_at":1,"updated_at":1,
                "options_version":"1\nlastServer:evil.example",
                "keybinds":{"game":{"key.jump":"key.keyboard.j","bad\nname":"x","key.use":"a\nlastServer:evil.example"}},
                "game":{"options":{"fov":"0.5","lastServer":"evil.example","resourcePacks":"[]","key_key.drop":"x","a:b":"c"}},
                "glint":{"features":{"zoom":{"settings":{"key":"key.keyboard.z","smooth":true}}}}}"#,
        );
        let imported = import(&paths, &hostile).await.unwrap();
        assert_eq!(imported.id, "hostile");
        let saved = get(&paths, "hostile").await.unwrap();
        assert_eq!(saved.options_version, None);
        assert_eq!(
            saved.keybinds.unwrap().game.keys().collect::<Vec<_>>(),
            ["key.jump"]
        );
        assert_eq!(
            saved.game.unwrap().options.keys().collect::<Vec<_>>(),
            ["fov"]
        );
        assert_eq!(
            saved.glint.unwrap()["features"]["zoom"]["settings"],
            json("{\"smooth\":true}")
        );
        assert!(!dir.path().join("config.json").exists());

        for (name, contents) in [
            ("text.glintprofile", "not json"),
            ("other.glintprofile", "{\"some\":\"json\"}"),
            (
                "empty.glintprofile",
                r#"{"format":1,"id":"x","name":"Empty","mc_version":"26.3","created_at":1,"updated_at":1}"#,
            ),
            (
                "newer.glintprofile",
                r#"{"format":2,"id":"x","name":"Newer","mc_version":"26.3","created_at":1,"updated_at":1,"keybinds":{"game":{"key.jump":"x"}}}"#,
            ),
        ] {
            let path = dir.path().join(name);
            write(path.clone(), contents);
            assert!(import(&paths, &path).await.is_err(), "{name}");
        }
        assert!(
            import(&paths, &dir.path().join("missing.glintprofile"))
                .await
                .is_err()
        );
        assert_eq!(list(&paths).await.unwrap().len(), 3);
    }
}
