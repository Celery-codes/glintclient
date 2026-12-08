//! The pictures in an instance's `screenshots` folder.

use std::path::{Path, PathBuf};

use serde::Serialize;

use crate::{Error, Result, fs_util, paths::Paths};

/// Thumbnails fit inside this box, enough for a sharp tile on a high-DPI screen.
const THUMB_WIDTH: u32 = 480;
const THUMB_HEIGHT: u32 = 320;

#[derive(Debug, Clone, Serialize)]
pub struct Screenshot {
    pub name: String,
    /// Bytes.
    pub size: u64,
    /// When it was taken, in Unix seconds.
    pub taken: u64,
}

pub fn dir(game_dir: &Path) -> PathBuf {
    game_dir.join("screenshots")
}

fn is_image(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    [".png", ".jpg", ".jpeg"]
        .iter()
        .any(|ext| lower.ends_with(ext))
}

/// The path of a screenshot named by the UI, checked to be a picture in the folder.
fn locate(game_dir: &Path, name: &str) -> Result<PathBuf> {
    let path = fs_util::child(&dir(game_dir), name)?;
    if is_image(name) && path.is_file() {
        Ok(path)
    } else {
        Err(Error::NotFound(format!("screenshot {name}")))
    }
}

/// The instance's screenshots, newest first.
pub async fn list(game_dir: &Path) -> Result<Vec<Screenshot>> {
    let mut shots = Vec::new();
    let mut entries = match tokio::fs::read_dir(dir(game_dir)).await {
        Ok(entries) => entries,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(shots),
        Err(e) => return Err(e.into()),
    };
    while let Some(entry) = entries.next_entry().await? {
        let Ok(name) = entry.file_name().into_string() else {
            continue;
        };
        let Ok(meta) = entry.metadata().await else {
            continue;
        };
        if !meta.is_file() || !is_image(&name) {
            continue;
        }
        shots.push(Screenshot {
            name,
            size: meta.len(),
            taken: meta.modified().map(fs_util::unix_secs).unwrap_or(0),
        });
    }
    shots.sort_by(|a, b| b.taken.cmp(&a.taken).then_with(|| b.name.cmp(&a.name)));
    Ok(shots)
}

/// The original file's bytes, for the full-size preview.
pub async fn read(game_dir: &Path, name: &str) -> Result<Vec<u8>> {
    Ok(tokio::fs::read(locate(game_dir, name)?).await?)
}

fn thumbs_dir(paths: &Paths, instance_id: &str) -> PathBuf {
    paths
        .instance_dir(instance_id)
        .join("cache")
        .join("screenshots")
}

fn make_thumbnail(source: &Path) -> Result<Vec<u8>> {
    let image = image::open(source)
        .map_err(|e| Error::Other(format!("couldn't read the screenshot: {e}")))?;
    let small = image.thumbnail(THUMB_WIDTH, THUMB_HEIGHT).into_rgb8();
    let mut out = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 82)
        .encode_image(&small)
        .map_err(|e| Error::Other(format!("couldn't make a thumbnail: {e}")))?;
    Ok(out)
}

/// A small JPEG of a screenshot. Made once and kept next to the instance, keyed by the
/// file's size and time so a replaced file gets a new one.
pub async fn thumbnail(paths: &Paths, instance_id: &str, name: &str) -> Result<Vec<u8>> {
    let source = locate(&paths.instance_game_dir(instance_id), name)?;
    let meta = tokio::fs::metadata(&source).await?;
    let stamp = meta.modified().map(fs_util::unix_secs).unwrap_or(0);
    let cached = thumbs_dir(paths, instance_id).join(format!("{name}.{stamp}.{}.jpg", meta.len()));
    if let Ok(bytes) = tokio::fs::read(&cached).await {
        return Ok(bytes);
    }
    let bytes = tokio::task::spawn_blocking(move || make_thumbnail(&source))
        .await
        .map_err(|e| Error::Other(e.to_string()))??;
    // The cache is a convenience: failing to write it isn't worth failing the request.
    let _ = fs_util::write_atomic(&cached, &bytes).await;
    Ok(bytes)
}

/// The screenshot decoded to RGBA pixels, with its width and height, for the clipboard.
pub async fn pixels(game_dir: &Path, name: &str) -> Result<(Vec<u8>, u32, u32)> {
    let source = locate(game_dir, name)?;
    tokio::task::spawn_blocking(move || {
        let image = image::open(&source)
            .map_err(|e| Error::Other(format!("couldn't read the screenshot: {e}")))?
            .into_rgba8();
        let (width, height) = image.dimensions();
        Ok((image.into_raw(), width, height))
    })
    .await
    .map_err(|e| Error::Other(e.to_string()))?
}

/// A PNG or JPEG decoded to RGBA pixels, with its width and height, for the clipboard.
pub fn decode(bytes: &[u8]) -> Result<(Vec<u8>, u32, u32)> {
    let image = image::load_from_memory(bytes)
        .map_err(|_| Error::Other("Only PNG and JPEG pictures can be copied.".into()))?
        .into_rgba8();
    let (width, height) = image.dimensions();
    Ok((image.into_raw(), width, height))
}

/// Thumbnails whose screenshot is gone or has changed.
async fn prune_thumbnails(paths: &Paths, instance_id: &str, name: &str) {
    let Ok(mut entries) = tokio::fs::read_dir(thumbs_dir(paths, instance_id)).await else {
        return;
    };
    let prefix = format!("{name}.");
    while let Ok(Some(entry)) = entries.next_entry().await {
        if entry.file_name().to_string_lossy().starts_with(&prefix) {
            let _ = tokio::fs::remove_file(entry.path()).await;
        }
    }
}

/// Move a screenshot to the Recycle Bin.
pub async fn delete(paths: &Paths, instance_id: &str, name: &str) -> Result<()> {
    let source = locate(&paths.instance_game_dir(instance_id), name)?;
    fs_util::trash(source).await?;
    prune_thumbnails(paths, instance_id, name).await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn write_png(path: &Path, width: u32, height: u32) {
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        image::RgbaImage::from_pixel(width, height, image::Rgba([40, 120, 200, 255]))
            .save(path)
            .unwrap();
    }

    #[tokio::test]
    async fn lists_only_pictures() {
        let root = tempfile::tempdir().unwrap();
        let paths = Paths::new(root.path());
        let game = paths.instance_game_dir("a");
        assert!(list(&game).await.unwrap().is_empty());

        write_png(&dir(&game).join("2026-11-09_16.34.10.png"), 8, 8);
        write_png(&dir(&game).join("2026-11-09_16.35.00.PNG"), 8, 8);
        std::fs::write(dir(&game).join("notes.txt"), b"x").unwrap();
        std::fs::create_dir_all(dir(&game).join("folder.png")).unwrap();

        let shots = list(&game).await.unwrap();
        assert_eq!(shots.len(), 2);
        assert!(shots.iter().all(|s| s.size > 0 && s.taken > 0));
    }

    #[tokio::test]
    async fn thumbnails_are_small_and_cached() {
        let root = tempfile::tempdir().unwrap();
        let paths = Paths::new(root.path());
        let game = paths.instance_game_dir("a");
        write_png(&dir(&game).join("shot.png"), 1920, 1080);

        let thumb = thumbnail(&paths, "a", "shot.png").await.unwrap();
        let decoded = image::load_from_memory(&thumb).unwrap();
        assert_eq!((decoded.width(), decoded.height()), (480, 270));
        assert_eq!(
            std::fs::read_dir(thumbs_dir(&paths, "a")).unwrap().count(),
            1
        );
        // Second time comes from the cache, byte for byte.
        assert_eq!(thumbnail(&paths, "a", "shot.png").await.unwrap(), thumb);

        let (rgba, width, height) = pixels(&game, "shot.png").await.unwrap();
        assert_eq!((width, height), (1920, 1080));
        assert_eq!(rgba.len(), 1920 * 1080 * 4);
        assert_eq!(
            read(&game, "shot.png").await.unwrap().len() as u64,
            std::fs::metadata(dir(&game).join("shot.png"))
                .unwrap()
                .len()
        );

        prune_thumbnails(&paths, "a", "shot.png").await;
        assert_eq!(
            std::fs::read_dir(thumbs_dir(&paths, "a")).unwrap().count(),
            0
        );
    }

    #[tokio::test]
    async fn names_cannot_leave_the_folder() {
        let root = tempfile::tempdir().unwrap();
        let paths = Paths::new(root.path());
        let game = paths.instance_game_dir("a");
        write_png(&dir(&game).join("shot.png"), 4, 4);
        write_png(&game.join("secret.png"), 4, 4);
        std::fs::write(dir(&game).join("notes.txt"), b"x").unwrap();

        for bad in [
            "../secret.png",
            "..\\secret.png",
            "notes.txt",
            "missing.png",
            "",
            "..",
        ] {
            assert!(read(&game, bad).await.is_err(), "{bad:?}");
            assert!(thumbnail(&paths, "a", bad).await.is_err(), "{bad:?}");
            assert!(delete(&paths, "a", bad).await.is_err(), "{bad:?}");
        }
        assert!(game.join("secret.png").is_file());
    }
}
