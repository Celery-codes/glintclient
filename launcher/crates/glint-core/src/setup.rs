//! Whether new instances start with the Glint mod's in-game setup.
//!
//! One answer for every instance, and one the game can change too (the setup's first
//! page has the switch), so it lives in a file both sides read and write rather than in
//! `config.json`. The mod's side is `setup/NewInstanceSetup.java`.

use serde::{Deserialize, Serialize};

use crate::{Result, fs_util, paths::Paths};

#[derive(Serialize, Deserialize)]
struct SetupFile {
    new_instances: bool,
}

fn file(paths: &Paths) -> std::path::PathBuf {
    paths.shared_dir().join("setup.json")
}

/// True unless it has been turned off. A missing or unreadable file means yes: better
/// to offer the setup once too often than never.
pub async fn new_instances(paths: &Paths) -> bool {
    fs_util::read_json_opt::<SetupFile>(&file(paths))
        .await
        .ok()
        .flatten()
        .is_none_or(|saved| saved.new_instances)
}

pub async fn set_new_instances(paths: &Paths, wanted: bool) -> Result<()> {
    fs_util::write_json(
        &file(paths),
        &SetupFile {
            new_instances: wanted,
        },
    )
    .await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn on_until_turned_off_and_survives_a_bad_file() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        assert!(new_instances(&paths).await);

        set_new_instances(&paths, false).await.unwrap();
        assert!(!new_instances(&paths).await);
        // As the mod writes it: compact, the one key.
        std::fs::write(file(&paths), r#"{"new_instances":true}"#).unwrap();
        assert!(new_instances(&paths).await);

        std::fs::write(file(&paths), "not json").unwrap();
        assert!(new_instances(&paths).await);
    }
}
