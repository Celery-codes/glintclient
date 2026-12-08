use serde::{Deserialize, Serialize};

use crate::{Result, fs_util, paths::Paths};

pub const ENV_AZURE_CLIENT_ID: &str = "GLINT_AZURE_CLIENT_ID";
pub const ENV_CURSEFORGE_API_KEY: &str = "GLINT_CURSEFORGE_API_KEY";
pub const ENV_DISCORD_CLIENT_ID: &str = "GLINT_DISCORD_CLIENT_ID";

/// User-editable launcher settings, stored in `config.json`.
///
/// Nothing here is committed to the repo. The Azure client ID and CurseForge key can
/// also come from the environment or be baked in at build time (see [`resolve`]).
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    pub azure_client_id: Option<String>,
    pub curseforge_api_key: Option<String>,
    pub max_concurrent_downloads: usize,
    pub preferences: Preferences,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            azure_client_id: None,
            curseforge_api_key: None,
            max_concurrent_downloads: 16,
            preferences: Preferences::default(),
        }
    }
}

/// What the launcher's window does once the game has started.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum WhilePlaying {
    #[default]
    KeepVisible,
    /// Hidden until the game exits, then shown again.
    Hide,
    /// The launcher quits; the game carries on without it.
    Close,
}

/// How the launcher behaves. Unlike the rest of [`Config`], these are saved the moment
/// they are changed.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Preferences {
    pub while_playing: WhilePlaying,
    /// Show the instance's log when it is launched.
    pub open_log_on_launch: bool,
    /// Closing the window leaves the launcher running.
    pub run_in_background: bool,
    pub show_tray_icon: bool,
    /// Show on Discord that Glint is open and what is being played.
    pub discord_presence: bool,
    pub appearance: Appearance,
    pub sound: Sound,
}

/// The launcher's own sounds: the music behind it and the sounds its controls make.
/// Volumes are sliders, 0 to 100.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Sound {
    /// Silences everything without losing the volumes.
    pub muted: bool,
    pub master: i32,
    pub ambient: bool,
    pub ambient_volume: i32,
    pub effects: bool,
    pub effects_volume: i32,
}

impl Default for Sound {
    fn default() -> Self {
        Self {
            muted: false,
            master: 70,
            ambient: true,
            ambient_volume: 35,
            effects: true,
            effects_volume: 50,
        }
    }
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Theme {
    #[default]
    Dark,
    Light,
    /// Whichever of the two Windows is set to.
    System,
}

/// How the launcher looks. The window decides what the font names mean and falls back
/// to its defaults for any it doesn't know, so an older config never breaks a newer UI.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Appearance {
    pub theme: Theme,
    /// `#RRGGBB`.
    pub accent: String,
    pub heading_font: String,
    pub small_font: String,
    /// Home's scene shifts with the pointer.
    pub parallax: bool,
    pub animations: bool,
    /// Which scene Home shows.
    pub background: String,
    pub weather: Weather,
    /// The size of everything in the window, as a percentage.
    pub scale: i32,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum WeatherKind {
    #[default]
    Clear,
    Rain,
    Snow,
}

/// The weather in the launcher. The numbers are sliders: 0 to 100, and -100 to 100 for
/// the wind (negative blows left).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Weather {
    pub kind: WeatherKind,
    pub amount: i32,
    pub wind: i32,
    pub speed: i32,
    /// Snow settles on the ground and builds up.
    pub pile_up: bool,
    /// Rain and snow bring a grey sky with them.
    pub overcast: bool,
    /// On every page, not only over Home's scene.
    pub everywhere: bool,
}

impl Default for Weather {
    fn default() -> Self {
        Self {
            kind: WeatherKind::Clear,
            amount: 50,
            wind: 15,
            speed: 50,
            pile_up: true,
            overcast: true,
            everywhere: false,
        }
    }
}

impl Appearance {
    /// Write the look where the Glint mod reads it (`shared/appearance.json`), so the
    /// game's Glint screens follow the launcher. The mod's side is
    /// `theme/LauncherAppearance.java`.
    pub async fn share(&self, paths: &Paths) -> Result<()> {
        fs_util::write_json(&paths.shared_dir().join("appearance.json"), self).await
    }
}

impl Default for Appearance {
    fn default() -> Self {
        Self {
            theme: Theme::Dark,
            accent: "#F2C14E".into(),
            heading_font: "archivo".into(),
            small_font: "monocraft".into(),
            parallax: true,
            animations: true,
            background: "hills".into(),
            weather: Weather::default(),
            scale: 100,
        }
    }
}

impl Default for Preferences {
    fn default() -> Self {
        Self {
            while_playing: WhilePlaying::KeepVisible,
            open_log_on_launch: false,
            run_in_background: false,
            show_tray_icon: true,
            discord_presence: true,
            appearance: Appearance::default(),
            sound: Sound::default(),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Source {
    Env,
    File,
    Builtin,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Resolved {
    pub value: String,
    pub source: Source,
}

impl Config {
    pub async fn load(paths: &Paths) -> Result<Self> {
        Ok(fs_util::read_json_opt(&paths.config_file())
            .await?
            .unwrap_or_default())
    }

    pub async fn save(&self, paths: &Paths) -> Result<()> {
        fs_util::write_json(&paths.config_file(), self).await
    }

    pub fn azure_client_id(&self) -> Option<Resolved> {
        resolve(
            std::env::var(ENV_AZURE_CLIENT_ID).ok(),
            self.azure_client_id.clone(),
            builtin_azure_client_id(),
        )
    }

    pub fn curseforge_api_key(&self) -> Option<Resolved> {
        resolve(
            std::env::var(ENV_CURSEFORGE_API_KEY).ok(),
            self.curseforge_api_key.clone(),
            builtin_curseforge_api_key(),
        )
    }
}

/// The Azure client ID compiled into this binary, if the build set it.
pub fn builtin_azure_client_id() -> Option<&'static str> {
    option_env!("GLINT_AZURE_CLIENT_ID")
        .map(str::trim)
        .filter(|v| !v.is_empty())
}

/// The CurseForge key compiled into this binary, if the build set it.
pub fn builtin_curseforge_api_key() -> Option<&'static str> {
    option_env!("GLINT_CURSEFORGE_API_KEY")
        .map(str::trim)
        .filter(|v| !v.is_empty())
}

/// The Discord application Glint shows its presence as: from the environment, or
/// compiled into this binary. Not a secret, but it belongs to whoever publishes the
/// build, so it is not in the repo. None means there is no presence to show.
pub fn discord_client_id() -> Option<String> {
    std::env::var(ENV_DISCORD_CLIENT_ID)
        .ok()
        .or_else(|| option_env!("GLINT_DISCORD_CLIENT_ID").map(str::to_string))
        .map(|id| id.trim().to_string())
        .filter(|id| !id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()))
}

/// Precedence: environment variable, then `config.json`, then a value compiled into the
/// binary. The last one lets a public build ship a default without it living in the repo.
pub fn resolve(
    env: Option<String>,
    file: Option<String>,
    builtin: Option<&'static str>,
) -> Option<Resolved> {
    let pick = |value: Option<String>, source| {
        value
            .map(|v| v.trim().to_string())
            .filter(|v| !v.is_empty())
            .map(|value| Resolved { value, source })
    };
    pick(env, Source::Env)
        .or_else(|| pick(file, Source::File))
        .or_else(|| pick(builtin.map(str::to_string), Source::Builtin))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn env_beats_file_beats_builtin() {
        let r = resolve(Some("env".into()), Some("file".into()), Some("built"));
        assert_eq!(r.unwrap().source, Source::Env);
        let r = resolve(None, Some("file".into()), Some("built"));
        assert_eq!(r.unwrap().source, Source::File);
        let r = resolve(None, None, Some("built")).unwrap();
        assert_eq!((r.value.as_str(), r.source), ("built", Source::Builtin));
        assert_eq!(resolve(None, None, None), None);
    }

    #[test]
    fn blank_values_are_skipped() {
        let r = resolve(Some("  ".into()), Some(" id ".into()), None).unwrap();
        assert_eq!((r.value.as_str(), r.source), ("id", Source::File));
    }

    #[tokio::test]
    async fn missing_file_gives_defaults_and_roundtrips() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let mut cfg = Config::load(&paths).await.unwrap();
        assert_eq!(cfg.max_concurrent_downloads, 16);
        cfg.azure_client_id = Some("abc".into());
        cfg.save(&paths).await.unwrap();
        let again = Config::load(&paths).await.unwrap();
        assert_eq!(again.azure_client_id.as_deref(), Some("abc"));
    }

    #[tokio::test]
    async fn the_look_is_shared_with_the_mod() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let look = Appearance {
            accent: "#4FD6CB".into(),
            ..Appearance::default()
        };
        look.share(&paths).await.unwrap();
        let shared: serde_json::Value =
            fs_util::read_json_opt(&paths.shared_dir().join("appearance.json"))
                .await
                .unwrap()
                .unwrap();
        assert_eq!(shared["accent"], "#4FD6CB");
        assert_eq!(shared["background"], "hills");
        assert_eq!(shared["weather"]["kind"], "clear");
    }

    #[test]
    fn a_config_from_before_preferences_gets_the_defaults() {
        let cfg: Config = serde_json::from_str(r#"{"max_concurrent_downloads":8}"#).unwrap();
        assert_eq!(cfg.preferences, Preferences::default());
        assert!(cfg.preferences.show_tray_icon);
        assert!(!cfg.preferences.run_in_background);

        let cfg: Config =
            serde_json::from_str(r#"{"preferences":{"while_playing":"hide"}}"#).unwrap();
        assert_eq!(cfg.preferences.while_playing, WhilePlaying::Hide);
        assert!(cfg.preferences.show_tray_icon);
        assert_eq!(cfg.preferences.appearance, Appearance::default());
        // A config from before the launcher had sound gets it on, quietly.
        assert_eq!(cfg.preferences.sound, Sound::default());
        assert!(cfg.preferences.sound.ambient && !cfg.preferences.sound.muted);

        let cfg: Config =
            serde_json::from_str(r#"{"preferences":{"appearance":{"theme":"light"}}}"#).unwrap();
        assert_eq!(cfg.preferences.appearance.theme, Theme::Light);
        assert!(cfg.preferences.appearance.parallax);
        assert_eq!(cfg.preferences.appearance.weather, Weather::default());

        let cfg: Config = serde_json::from_str(
            r#"{"preferences":{"appearance":{"weather":{"kind":"snow","amount":80}}}}"#,
        )
        .unwrap();
        assert_eq!(cfg.preferences.appearance.weather.kind, WeatherKind::Snow);
        assert_eq!(cfg.preferences.appearance.weather.amount, 80);
        assert!(cfg.preferences.appearance.weather.pile_up);
    }
}
