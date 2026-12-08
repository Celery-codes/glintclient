//! The pictures the Glint mod can show behind its title screen.
//!
//! The mod comes with one of its own; any others are the player's, added here. They are
//! PNG files in a folder the launcher shares with the game (`shared/backgrounds`), and
//! which one is chosen is a line of text beside them (`selected.txt`), so the game can
//! change it too. The mod's side is `ui/title/Backgrounds.java`.

use std::path::{Path, PathBuf};

use serde::Serialize;

use crate::{Error, Result, fs_util, paths::Paths};

/// The name that stands for the picture the mod comes with.
pub const DEFAULT: &str = "default";
/// Larger pictures are scaled down to fit this: more would only cost memory in the game.
const MAX_WIDTH: u32 = 2560;
const MAX_HEIGHT: u32 = 1440;
const THUMB_WIDTH: u32 = 480;
const THUMB_HEIGHT: u32 = 270;

#[derive(Debug, Clone, Serialize)]
pub struct Backgrounds {
    /// The player's pictures, by file name, in the order the game lists them.
    pub pictures: Vec<String>,
    /// A file name, or `default`.
    pub selected: String,
}

pub fn dir(paths: &Paths) -> PathBuf {
    paths.shared_dir().join("backgrounds")
}

fn selected_file(paths: &Paths) -> PathBuf {
    dir(paths).join("selected.txt")
}

fn is_picture(name: &str) -> bool {
    name.to_ascii_lowercase().ends_with(".png")
}

/// The path of a picture named by the UI, checked to be one in the folder.
fn locate(paths: &Paths, name: &str) -> Result<PathBuf> {
    let path = fs_util::child(&dir(paths), name)?;
    if is_picture(name) && path.is_file() {
        Ok(path)
    } else {
        Err(Error::NotFound(format!("background {name}")))
    }
}

pub async fn list(paths: &Paths) -> Result<Backgrounds> {
    let mut pictures = Vec::new();
    match tokio::fs::read_dir(dir(paths)).await {
        Ok(mut entries) => {
            while let Some(entry) = entries.next_entry().await? {
                if let Ok(name) = entry.file_name().into_string()
                    && is_picture(&name)
                {
                    pictures.push(name);
                }
            }
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
        Err(e) => return Err(e.into()),
    }
    pictures.sort_by_key(|name| name.to_lowercase());
    let chosen = tokio::fs::read_to_string(selected_file(paths))
        .await
        .map(|text| text.trim().to_string())
        .unwrap_or_default();
    // A picture that has since been removed counts as the mod's own.
    let selected = if pictures.contains(&chosen) {
        chosen
    } else {
        DEFAULT.to_string()
    };
    Ok(Backgrounds { pictures, selected })
}

pub async fn select(paths: &Paths, name: &str) -> Result<()> {
    if name != DEFAULT {
        locate(paths, name)?;
    }
    fs_util::write_atomic(&selected_file(paths), name.as_bytes()).await
}

/// A file name for a new picture, from the name of the file it came from.
fn file_name(paths: &Paths, source: &Path) -> String {
    let stem = source
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    let mut clean: String = stem
        .chars()
        .map(|c| {
            if c.is_alphanumeric() || c == '-' || c == '_' || c == ' ' {
                c
            } else {
                '-'
            }
        })
        .collect::<String>()
        .trim()
        .chars()
        .take(48)
        .collect();
    if clean.is_empty() || clean == DEFAULT || clean == "selected" {
        clean = "picture".into();
    }
    let mut candidate = format!("{clean}.png");
    let mut n = 2;
    while dir(paths).join(&candidate).exists() {
        candidate = format!("{clean} {n}.png");
        n += 1;
    }
    candidate
}

/// Add a picture (PNG or JPEG) and choose it. It is saved as a PNG, which is what the
/// game reads, scaled down if it is very large. Returns the new picture's name.
pub async fn add(paths: &Paths, source: PathBuf) -> Result<String> {
    tokio::fs::create_dir_all(dir(paths)).await?;
    let name = file_name(paths, &source);
    let target = dir(paths).join(&name);
    tokio::task::spawn_blocking(move || {
        let image = image::open(&source).map_err(|e| {
            Error::Other(format!(
                "couldn't read that picture ({e}). PNG and JPEG files work."
            ))
        })?;
        let image = if image.width() > MAX_WIDTH || image.height() > MAX_HEIGHT {
            image.resize(
                MAX_WIDTH,
                MAX_HEIGHT,
                image::imageops::FilterType::Lanczos3,
            )
        } else {
            image
        };
        image
            .into_rgb8()
            .save_with_format(&target, image::ImageFormat::Png)
            .map_err(|e| Error::Other(format!("couldn't save the picture: {e}")))
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))??;
    select(paths, &name).await?;
    Ok(name)
}

/// Move one of the player's pictures to the Recycle Bin. If it was the chosen one, the
/// mod's own is chosen instead.
pub async fn remove(paths: &Paths, name: &str) -> Result<()> {
    let path = locate(paths, name)?;
    let was_selected = list(paths).await?.selected == name;
    fs_util::trash(path).await?;
    if was_selected {
        select(paths, DEFAULT).await?;
    }
    Ok(())
}

/// A small JPEG of one of the player's pictures, for the picker.
pub async fn thumbnail(paths: &Paths, name: &str) -> Result<Vec<u8>> {
    let source = locate(paths, name)?;
    tokio::task::spawn_blocking(move || {
        let image = image::open(&source)
            .map_err(|e| Error::Other(format!("couldn't read the picture: {e}")))?;
        let small = image.thumbnail(THUMB_WIDTH, THUMB_HEIGHT).into_rgb8();
        let mut out = Vec::new();
        image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 84)
            .encode_image(&small)
            .map_err(|e| Error::Other(format!("couldn't make a thumbnail: {e}")))?;
        Ok(out)
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))?
}

#[cfg(test)]
mod tests {
    use super::*;

    fn picture(path: &Path, width: u32, height: u32) {
        image::RgbImage::from_pixel(width, height, image::Rgb([40, 90, 160]))
            .save(path)
            .unwrap();
    }

    #[tokio::test]
    async fn add_choose_and_remove() {
        let dir_ = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir_.path().join("data"));
        let empty = list(&paths).await.unwrap();
        assert!(empty.pictures.is_empty());
        assert_eq!(empty.selected, DEFAULT);

        // A JPEG larger than the limit comes in as a PNG that fits it, and is chosen.
        let source = dir_.path().join("My: valley?.jpg");
        picture(&source, 4000, 1000);
        let name = add(&paths, source.clone()).await.unwrap();
        assert_eq!(name, "My- valley-.png");
        let saved = image::open(dir(&paths).join(&name)).unwrap();
        assert_eq!((saved.width(), saved.height()), (2560, 640));
        let now = list(&paths).await.unwrap();
        assert_eq!(now.pictures, vec![name.clone()]);
        assert_eq!(now.selected, name);

        // The same file again gets a name of its own.
        let second = add(&paths, source).await.unwrap();
        assert_eq!(second, "My- valley- 2.png");
        assert!(!thumbnail(&paths, &second).await.unwrap().is_empty());

        // The game writes the choice as plain text too.
        std::fs::write(dir(&paths).join("selected.txt"), &name).unwrap();
        assert_eq!(list(&paths).await.unwrap().selected, name);
        select(&paths, DEFAULT).await.unwrap();
        assert_eq!(list(&paths).await.unwrap().selected, DEFAULT);

        // Names that would leave the folder, or aren't pictures, are refused.
        assert!(select(&paths, "../config.json").await.is_err());
        assert!(select(&paths, "selected.txt").await.is_err());
        assert!(thumbnail(&paths, "nope.png").await.is_err());

        // A chosen picture that has gone counts as the mod's own.
        select(&paths, &second).await.unwrap();
        std::fs::remove_file(dir(&paths).join(&second)).unwrap();
        assert_eq!(list(&paths).await.unwrap().selected, DEFAULT);

        // Not a picture at all.
        let text = dir_.path().join("notes.png");
        std::fs::write(&text, "hello").unwrap();
        assert!(add(&paths, text).await.is_err());
    }
}
