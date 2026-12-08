//! Sharing Glint's settings with a friend, and taking in settings a friend sent.
//!
//! What travels is a small JSON document: the chosen features of an instance's Glint
//! config (each with its switch, its settings and, if wanted, where its HUD element
//! sits), and any saved settings profiles the sender added. Nothing is applied on
//! arrival. The receiving side is shown what would change ([`preview`]), and applying
//! keeps a copy of what was there so it can be put back ([`undo`]).

use std::path::PathBuf;

use serde::{Deserialize, Serialize};
use serde_json::{Map, Value, json};

use crate::{Error, Result, fs_util, instance, paths::Paths, profiles};

pub const FORMAT: u32 = 1;
/// More than any real set of Glint settings and profiles comes to.
pub const MAX_BYTES: usize = 1024 * 1024;
const MAX_FEATURES: usize = 200;
const MAX_PROFILES: usize = 20;
/// How many undo copies an instance keeps.
const KEPT_BACKUPS: usize = 5;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SettingsShare {
    pub format: u32,
    /// The instance they came from, to show.
    #[serde(default)]
    pub from: String,
    /// Feature id to `{ enabled, settings, hud }`, as in `config/glintclient.json`.
    #[serde(default)]
    pub features: Map<String, Value>,
    /// Whole settings profiles, as their files.
    #[serde(default)]
    pub profiles: Vec<Value>,
}

fn config_file(paths: &Paths, instance_id: &str) -> PathBuf {
    paths
        .instance_game_dir(instance_id)
        .join("config")
        .join("glintclient.json")
}

fn backups_dir(paths: &Paths, instance_id: &str) -> PathBuf {
    paths.instance_dir(instance_id).join("glint-backups")
}

fn valid_feature_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 48
        && id
            .bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'_')
}

async fn read_config(paths: &Paths, instance_id: &str) -> Result<Option<(String, Value)>> {
    let file = config_file(paths, instance_id);
    match tokio::fs::read_to_string(&file).await {
        Ok(text) => {
            let value = serde_json::from_str(&text).map_err(|_| {
                Error::Config("This instance's Glint settings file can't be read.".into())
            })?;
            Ok(Some((text, value)))
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e.into()),
    }
}

/// The features an instance has settings for, by id, for the sender to pick from.
pub async fn features(paths: &Paths, instance_id: &str) -> Result<Vec<String>> {
    instance::get(paths, instance_id).await?;
    Ok(read_config(paths, instance_id)
        .await?
        .and_then(|(_, config)| config.get("features")?.as_object().cloned())
        .map(|features| features.keys().cloned().collect())
        .unwrap_or_default())
}

/// Put together what to send: `only` these features (or all of them), with or without
/// where their HUD elements sit, plus these saved profiles.
pub async fn build(
    paths: &Paths,
    instance_id: &str,
    only: Option<&[String]>,
    hud: bool,
    profile_ids: &[String],
) -> Result<SettingsShare> {
    let instance = instance::get(paths, instance_id).await?;
    let mut features = read_config(paths, instance_id)
        .await?
        .and_then(|(_, config)| config.get("features")?.as_object().cloned())
        .unwrap_or_default();
    if let Some(only) = only {
        features.retain(|id, _| only.contains(id));
    }
    features.retain(|id, value| valid_feature_id(id) && value.is_object());
    if !hud {
        for feature in features.values_mut() {
            if let Some(feature) = feature.as_object_mut() {
                feature.remove("hud");
            }
        }
    }
    let mut sent_profiles = Vec::new();
    for id in profile_ids.iter().take(MAX_PROFILES) {
        sent_profiles.push(serde_json::to_value(profiles::get(paths, id).await?)?);
    }
    if features.is_empty() && sent_profiles.is_empty() {
        return Err(Error::Config(
            "There's nothing to share: this instance has no Glint settings yet. Start it once first.".into(),
        ));
    }
    let share = SettingsShare {
        format: FORMAT,
        from: instance.name,
        features,
        profiles: sent_profiles,
    };
    if serde_json::to_vec(&share)?.len() > MAX_BYTES {
        return Err(Error::Config("That's too much to share at once.".into()));
    }
    Ok(share)
}

/// Read settings a friend sent. Anything that isn't the expected shape is refused
/// whole; nothing here is trusted because of where it came from.
pub fn parse(bytes: &[u8]) -> Result<SettingsShare> {
    let not_settings = || Error::Config("That isn't a set of Glint settings.".into());
    if bytes.len() > MAX_BYTES {
        return Err(not_settings());
    }
    let share: SettingsShare = serde_json::from_slice(bytes).map_err(|_| not_settings())?;
    if share.format > FORMAT {
        return Err(Error::Config(
            "Those settings were made by a newer version of Glint. Update Glint to use them.".into(),
        ));
    }
    if share.features.len() > MAX_FEATURES
        || share.profiles.len() > MAX_PROFILES
        || !share
            .features
            .iter()
            .all(|(id, feature)| valid_feature_id(id) && feature.is_object())
        || (share.features.is_empty() && share.profiles.is_empty())
    {
        return Err(not_settings());
    }
    Ok(share)
}

/// What applying would do to one feature.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct FeatureChange {
    pub feature: String,
    /// Switched on or off: what it is now and what it would be. None if unchanged.
    pub enabled: Option<(bool, bool)>,
    /// The names of the settings that would get a different value.
    pub settings: Vec<String>,
    /// Its HUD element would move.
    pub hud: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize)]
pub struct Preview {
    pub changes: Vec<FeatureChange>,
    /// Features sent that already match.
    pub unchanged: usize,
    /// Names of the profiles that would be added.
    pub profiles: Vec<String>,
}

/// One feature of the target with the sent one laid over it. Sent values replace the
/// ones they name; settings the sender's feature doesn't mention stay as they are.
fn merged_feature(current: Option<&Value>, sent: &Value) -> Value {
    let mut merged = current
        .and_then(Value::as_object)
        .cloned()
        .unwrap_or_default();
    let Some(sent) = sent.as_object() else {
        return Value::Object(merged);
    };
    if let Some(enabled) = sent.get("enabled").filter(|v| v.is_boolean()) {
        merged.insert("enabled".into(), enabled.clone());
    }
    if let Some(settings) = sent.get("settings").and_then(Value::as_object) {
        let mut target = merged
            .get("settings")
            .and_then(Value::as_object)
            .cloned()
            .unwrap_or_default();
        for (name, value) in settings {
            target.insert(name.clone(), value.clone());
        }
        merged.insert("settings".into(), Value::Object(target));
    }
    if let Some(hud) = sent.get("hud").filter(|v| v.is_object()) {
        merged.insert("hud".into(), hud.clone());
    }
    Value::Object(merged)
}

fn change(id: &str, current: Option<&Value>, merged: &Value) -> Option<FeatureChange> {
    let enabled = |value: Option<&Value>| value.and_then(|v| v.get("enabled")?.as_bool());
    let (before, after) = (enabled(current), enabled(Some(merged)));
    let settings_of = |value: Option<&Value>| {
        value
            .and_then(|v| v.get("settings")?.as_object())
            .cloned()
            .unwrap_or_default()
    };
    let (old, new) = (settings_of(current), settings_of(Some(merged)));
    let settings: Vec<String> = new
        .iter()
        .filter(|(name, value)| old.get(*name) != Some(*value))
        .map(|(name, _)| name.clone())
        .collect();
    let hud = current.and_then(|v| v.get("hud")) != merged.get("hud");
    let switched = match (before, after) {
        (before, Some(after)) if before != Some(after) => Some((before.unwrap_or(false), after)),
        _ => None,
    };
    (switched.is_some() || !settings.is_empty() || hud).then(|| FeatureChange {
        feature: id.to_string(),
        enabled: switched,
        settings,
        hud,
    })
}

fn profile_name(profile: &Value) -> String {
    profile
        .get("name")
        .and_then(Value::as_str)
        .unwrap_or("Profile")
        .chars()
        .take(60)
        .collect()
}

/// What applying `share` to the instance would change. Nothing is written.
pub async fn preview(paths: &Paths, instance_id: &str, share: &SettingsShare) -> Result<Preview> {
    instance::get(paths, instance_id).await?;
    let current = read_config(paths, instance_id).await?.map(|(_, value)| value);
    let features = current.as_ref().and_then(|c| c.get("features"));
    let mut preview = Preview::default();
    for (id, sent) in &share.features {
        let now = features.and_then(|f| f.get(id));
        match change(id, now, &merged_feature(now, sent)) {
            Some(change) => preview.changes.push(change),
            None => preview.unchanged += 1,
        }
    }
    preview.profiles = share.profiles.iter().map(profile_name).collect();
    Ok(preview)
}

/// What [`apply`] did, and the handle to take it back with.
#[derive(Debug, Clone, Serialize)]
pub struct Applied {
    pub backup: String,
    pub changed: usize,
    pub profiles: Vec<String>,
}

#[derive(Serialize, Deserialize)]
struct Backup {
    /// The config file as it was. None if there was none.
    config: Option<String>,
    /// The profiles the apply added, to remove again.
    profiles: Vec<String>,
}

/// Apply `share` to the instance, keeping a copy of what was there. The game must not
/// be running: it writes its settings back when it closes.
pub async fn apply(paths: &Paths, instance_id: &str, share: &SettingsShare) -> Result<Applied> {
    instance::get(paths, instance_id).await?;
    let current = read_config(paths, instance_id).await?;
    let (original, mut config) = match current {
        Some((text, value)) => (Some(text), value),
        None => (None, json!({ "version": 1 })),
    };
    if !config.is_object() {
        config = json!({ "version": 1 });
    }

    let mut changed = 0;
    if !share.features.is_empty() {
        let root = config.as_object_mut().expect("made an object above");
        let features = root
            .entry("features")
            .or_insert_with(|| Value::Object(Map::new()));
        if !features.is_object() {
            *features = Value::Object(Map::new());
        }
        let features = features.as_object_mut().expect("made an object above");
        for (id, sent) in &share.features {
            let merged = merged_feature(features.get(id), sent);
            if features.get(id) != Some(&merged) {
                changed += 1;
            }
            features.insert(id.clone(), merged);
        }
    }

    // The profiles first: each is checked as it is imported, and a bad one stops the
    // apply before the instance's settings are touched.
    let mut added = Vec::new();
    let scratch = backups_dir(paths, instance_id);
    tokio::fs::create_dir_all(&scratch).await?;
    for (index, profile) in share.profiles.iter().enumerate() {
        let file = scratch.join(format!("incoming-{index}.json"));
        tokio::fs::write(&file, serde_json::to_vec(profile)?).await?;
        let imported = profiles::import(paths, &file).await;
        let _ = tokio::fs::remove_file(&file).await;
        match imported {
            Ok(summary) => added.push(summary.id),
            Err(error) => {
                for id in &added {
                    let _ = profiles::delete(paths, id).await;
                }
                return Err(error);
            }
        }
    }

    let backup = fs_util::now_unix().to_string();
    fs_util::write_json(
        &scratch.join(format!("{backup}.json")),
        &Backup {
            config: original,
            profiles: added.clone(),
        },
    )
    .await?;
    if !share.features.is_empty() {
        let file = config_file(paths, instance_id);
        if let Some(parent) = file.parent() {
            tokio::fs::create_dir_all(parent).await?;
        }
        tokio::fs::write(&file, serde_json::to_string_pretty(&config)?).await?;
    }
    prune(&scratch).await;
    Ok(Applied {
        backup,
        changed,
        profiles: added,
    })
}

/// Keep only the newest few undo copies.
async fn prune(dir: &std::path::Path) {
    let Ok(mut entries) = tokio::fs::read_dir(dir).await else {
        return;
    };
    let mut stamps = Vec::new();
    while let Ok(Some(entry)) = entries.next_entry().await {
        let name = entry.file_name().to_string_lossy().into_owned();
        if let Some(stamp) = name.strip_suffix(".json").and_then(|s| s.parse::<u64>().ok()) {
            stamps.push(stamp);
        }
    }
    stamps.sort_unstable();
    let extra = stamps.len().saturating_sub(KEPT_BACKUPS);
    for stamp in &stamps[..extra] {
        let _ = tokio::fs::remove_file(dir.join(format!("{stamp}.json"))).await;
    }
}

/// Put back what [`apply`] replaced: the instance's Glint settings as they were, and
/// the profiles it added removed again.
pub async fn undo(paths: &Paths, instance_id: &str, backup: &str) -> Result<()> {
    if backup.is_empty() || !backup.bytes().all(|b| b.is_ascii_digit()) {
        return Err(Error::Config("That isn't something Glint can undo.".into()));
    }
    let file = backups_dir(paths, instance_id).join(format!("{backup}.json"));
    let saved: Backup = fs_util::read_json_opt(&file).await?.ok_or_else(|| {
        Error::Config("The copy from before is gone, so this can't be undone any more.".into())
    })?;
    let config = config_file(paths, instance_id);
    match saved.config {
        Some(text) => tokio::fs::write(&config, text).await?,
        None => {
            let _ = tokio::fs::remove_file(&config).await;
        }
    }
    for id in &saved.profiles {
        let _ = profiles::delete(paths, id).await;
    }
    let _ = tokio::fs::remove_file(&file).await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::instance::NewInstance;

    async fn instance_with(paths: &Paths, config: Option<&str>) -> String {
        let new = NewInstance {
            name: "Mine".into(),
            preset: None,
            mc_version: "26.3".into(),
            loader_version: "0.20.1".into(),
            glint_mod: true,
        };
        let instance = instance::create(paths, new, 16384).await.unwrap();
        if let Some(config) = config {
            let file = config_file(paths, &instance.id);
            std::fs::create_dir_all(file.parent().unwrap()).unwrap();
            std::fs::write(file, config).unwrap();
        }
        instance.id
    }

    const THEIRS: &str = r##"{"version":1,"features":{
        "fps":{"enabled":true,"settings":{"background":false,"text_color":"#FF00FF00"},"hud":{"x":50,"y":4}},
        "zoom":{"enabled":true,"settings":{"amount":4}},
        "keystrokes":{"enabled":false,"settings":{"mouse":true}}}}"##;
    const MINE: &str = r##"{"version":1,"features":{
        "fps":{"enabled":false,"settings":{"background":true,"text_color":"#FF00FF00","shadow":true},"hud":{"x":4,"y":4}},
        "keystrokes":{"enabled":false,"settings":{"mouse":true}},
        "crosshair":{"enabled":true,"settings":{}}}}"##;

    #[tokio::test]
    async fn chosen_features_travel_with_or_without_their_place() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let id = instance_with(&paths, Some(THEIRS)).await;
        let mut got = features(&paths, &id).await.unwrap();
        got.sort();
        assert_eq!(got, ["fps", "keystrokes", "zoom"]);

        let only = ["fps".to_string(), "nope".to_string()];
        let share = build(&paths, &id, Some(&only), false, &[]).await.unwrap();
        assert_eq!(share.features.len(), 1);
        assert!(share.features["fps"].get("hud").is_none());
        let all = build(&paths, &id, None, true, &[]).await.unwrap();
        assert_eq!(all.features.len(), 3);
        assert_eq!(all.features["fps"]["hud"]["x"], 50);
        // It survives the trip.
        assert_eq!(parse(&serde_json::to_vec(&all).unwrap()).unwrap(), all);
    }

    #[tokio::test]
    async fn the_preview_matches_what_applying_does_and_undo_puts_it_back() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let theirs = instance_with(&paths, Some(THEIRS)).await;
        let share = build(&paths, &theirs, None, true, &[]).await.unwrap();
        let mine = instance_with(&paths, Some(MINE)).await;

        let preview = preview(&paths, &mine, &share).await.unwrap();
        assert_eq!(preview.unchanged, 1);
        let fps = preview.changes.iter().find(|c| c.feature == "fps").unwrap();
        assert_eq!(fps.enabled, Some((false, true)));
        assert_eq!(fps.settings, ["background"]);
        assert!(fps.hud);
        let zoom = preview.changes.iter().find(|c| c.feature == "zoom").unwrap();
        assert_eq!(zoom.enabled, Some((false, true)));

        let applied = apply(&paths, &mine, &share).await.unwrap();
        assert_eq!(applied.changed, 2);
        let now: Value =
            serde_json::from_str(&std::fs::read_to_string(config_file(&paths, &mine)).unwrap()).unwrap();
        assert_eq!(now["features"]["fps"]["enabled"], true);
        assert_eq!(now["features"]["fps"]["settings"]["background"], false);
        // What the sender's feature doesn't mention, and features not sent, stay.
        assert_eq!(now["features"]["fps"]["settings"]["shadow"], true);
        assert_eq!(now["features"]["crosshair"]["enabled"], true);
        assert_eq!(now["features"]["zoom"]["settings"]["amount"], 4);
        // Applying again changes nothing more.
        assert!(super::preview(&paths, &mine, &share).await.unwrap().changes.is_empty());

        undo(&paths, &mine, &applied.backup).await.unwrap();
        assert_eq!(std::fs::read_to_string(config_file(&paths, &mine)).unwrap(), MINE);
        assert!(undo(&paths, &mine, &applied.backup).await.is_err());
        assert!(undo(&paths, &mine, "../../x").await.is_err());
    }

    #[tokio::test]
    async fn an_instance_with_no_settings_yet_can_take_some_and_give_them_back() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let theirs = instance_with(&paths, Some(THEIRS)).await;
        let share = build(&paths, &theirs, None, false, &[]).await.unwrap();
        let fresh = instance_with(&paths, None).await;
        assert!(build(&paths, &fresh, None, true, &[]).await.is_err());
        let applied = apply(&paths, &fresh, &share).await.unwrap();
        assert!(config_file(&paths, &fresh).exists());
        undo(&paths, &fresh, &applied.backup).await.unwrap();
        assert!(!config_file(&paths, &fresh).exists());
    }

    #[test]
    fn what_is_not_settings_is_refused() {
        assert!(parse(b"not json").is_err());
        assert!(parse(br#"{"format":1}"#).is_err());
        assert!(parse(br#"{"format":99,"features":{"fps":{}}}"#).is_err());
        assert!(parse(br#"{"format":1,"features":{"../x":{}}}"#).is_err());
        assert!(parse(br#"{"format":1,"features":{"fps":"on"}}"#).is_err());
        assert!(parse(br#"{"format":1,"features":{"fps":{"enabled":true}}}"#).is_ok());
    }
}
