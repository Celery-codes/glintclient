//! Skins kept on disk for the Cosmetics page, and Mojang texture downloads.
//!
//! The library is a folder of PNGs plus `library.json` naming them, so a player can
//! switch between skins without digging the files up each time. Changing the skin
//! itself goes through Mojang's profile API (see [`crate::auth::minecraft`]).

use serde::{Deserialize, Serialize};
use sha1::{Digest, Sha1};

use crate::{Error, Result, fs_util, paths::Paths};

/// Mojang rejects anything bigger; this just gives a clearer message first.
const MAX_SKIN_BYTES: usize = 1024 * 1024;
const TEXTURE_HOSTS: [&str; 2] = [
    "https://textures.minecraft.net/",
    "http://textures.minecraft.net/",
];

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SavedSkin {
    /// SHA-1 of the PNG, so the same file is never saved twice.
    pub id: String,
    pub name: String,
    /// The arm model the skin was made for.
    pub slim: bool,
    pub added_at: u64,
}

#[derive(Default, Serialize, Deserialize)]
struct Library {
    skins: Vec<SavedSkin>,
}

/// Width and height from a PNG's header. Errors if the bytes aren't a PNG.
pub fn png_size(bytes: &[u8]) -> Result<(u32, u32)> {
    const SIGNATURE: [u8; 8] = [0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A];
    if bytes.len() < 24 || bytes[..8] != SIGNATURE || &bytes[12..16] != b"IHDR" {
        return Err(Error::Other("That file isn't a PNG image.".into()));
    }
    let be =
        |at: usize| u32::from_be_bytes([bytes[at], bytes[at + 1], bytes[at + 2], bytes[at + 3]]);
    Ok((be(16), be(20)))
}

/// A skin is a 64x64 PNG (or the old 64x32 layout).
pub fn validate_skin(bytes: &[u8]) -> Result<()> {
    if bytes.len() > MAX_SKIN_BYTES {
        return Err(Error::Other("That file is too big for a skin.".into()));
    }
    match png_size(bytes)? {
        (64, 64) | (64, 32) => Ok(()),
        (w, h) => Err(Error::Other(format!(
            "A skin has to be 64x64 pixels (or 64x32); this one is {w}x{h}."
        ))),
    }
}

pub fn sha1_hex(bytes: &[u8]) -> String {
    hex::encode(Sha1::digest(bytes))
}

fn library_dir(paths: &Paths) -> std::path::PathBuf {
    paths.meta_dir().join("skin-library")
}

fn library_index(paths: &Paths) -> std::path::PathBuf {
    library_dir(paths).join("library.json")
}

pub fn library_png_path(paths: &Paths, id: &str) -> std::path::PathBuf {
    library_dir(paths).join(format!("{id}.png"))
}

fn check_id(id: &str) -> Result<()> {
    if id.len() == 40 && id.chars().all(|c| c.is_ascii_hexdigit()) {
        Ok(())
    } else {
        Err(Error::NotFound(format!("saved skin {id}")))
    }
}

async fn load_library(paths: &Paths) -> Result<Library> {
    Ok(fs_util::read_json_opt(&library_index(paths))
        .await?
        .unwrap_or_default())
}

/// Saved skins, newest first.
pub async fn library_list(paths: &Paths) -> Result<Vec<SavedSkin>> {
    let mut skins = load_library(paths).await?.skins;
    skins.sort_by_key(|s| std::cmp::Reverse(s.added_at));
    Ok(skins)
}

/// Save a skin. The same PNG saved again just takes the new name and model.
pub async fn library_add(paths: &Paths, name: &str, png: &[u8], slim: bool) -> Result<SavedSkin> {
    validate_skin(png)?;
    let name = name.trim();
    let name = if name.is_empty() { "Skin" } else { name };
    let id = sha1_hex(png);
    let mut library = load_library(paths).await?;
    fs_util::write_atomic(&library_png_path(paths, &id), png).await?;
    let saved = match library.skins.iter_mut().find(|s| s.id == id) {
        Some(existing) => {
            existing.name = name.to_string();
            existing.slim = slim;
            existing.clone()
        }
        None => {
            let saved = SavedSkin {
                id,
                name: name.to_string(),
                slim,
                added_at: fs_util::now_unix(),
            };
            library.skins.push(saved.clone());
            saved
        }
    };
    fs_util::write_json(&library_index(paths), &library).await?;
    Ok(saved)
}

pub async fn library_remove(paths: &Paths, id: &str) -> Result<()> {
    check_id(id)?;
    let mut library = load_library(paths).await?;
    let before = library.skins.len();
    library.skins.retain(|s| s.id != id);
    if library.skins.len() == before {
        return Err(Error::NotFound(format!("saved skin {id}")));
    }
    fs_util::write_json(&library_index(paths), &library).await?;
    match tokio::fs::remove_file(library_png_path(paths, id)).await {
        Ok(()) => Ok(()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(e) => Err(e.into()),
    }
}

pub async fn library_png(paths: &Paths, id: &str) -> Result<Vec<u8>> {
    check_id(id)?;
    match tokio::fs::read(library_png_path(paths, id)).await {
        Ok(bytes) => Ok(bytes),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            Err(Error::NotFound(format!("saved skin {id}")))
        }
        Err(e) => Err(e.into()),
    }
}

/// A skin or cape texture from Mojang's texture host, cached for good: a texture URL
/// names its content by hash, so it never changes.
pub async fn texture(client: &reqwest::Client, paths: &Paths, url: &str) -> Result<Vec<u8>> {
    if !TEXTURE_HOSTS.iter().any(|host| url.starts_with(host)) {
        return Err(Error::Other(format!(
            "refusing to fetch a texture from {url}"
        )));
    }
    let url = url.replacen("http://", "https://", 1);
    let path = paths
        .meta_dir()
        .join("textures")
        .join(format!("{}.png", sha1_hex(url.as_bytes())));
    if let Ok(bytes) = tokio::fs::read(&path).await {
        return Ok(bytes);
    }
    let bytes = client
        .get(&url)
        .send()
        .await?
        .error_for_status()?
        .bytes()
        .await?;
    fs_util::write_atomic(&path, &bytes).await?;
    Ok(bytes.to_vec())
}

/// Drop the cached copy of an account's skin, so the next look-up sees a change made
/// through the profile API straight away instead of after the usual wait.
pub async fn forget_cached_skin(paths: &Paths, uuid: &str) -> Result<()> {
    let info = paths.meta_dir().join("skins").join(format!("{uuid}.json"));
    match tokio::fs::remove_file(info).await {
        Ok(()) => Ok(()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(e) => Err(e.into()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A PNG header claiming the given size; enough for the checks here.
    fn png(width: u32, height: u32) -> Vec<u8> {
        let mut bytes = vec![0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13];
        bytes.extend_from_slice(b"IHDR");
        bytes.extend_from_slice(&width.to_be_bytes());
        bytes.extend_from_slice(&height.to_be_bytes());
        bytes.extend_from_slice(&[8, 6, 0, 0, 0]);
        bytes
    }

    #[test]
    fn checks_png_header_and_size() {
        assert_eq!(png_size(&png(64, 64)).unwrap(), (64, 64));
        assert!(validate_skin(&png(64, 64)).is_ok());
        assert!(validate_skin(&png(64, 32)).is_ok());
        assert!(validate_skin(&png(128, 128)).is_err());
        assert!(validate_skin(b"GIF89a....").is_err());
        assert!(validate_skin(&vec![0; MAX_SKIN_BYTES + 1]).is_err());
    }

    #[tokio::test]
    async fn library_roundtrip_dedupes_by_content() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        assert!(library_list(&paths).await.unwrap().is_empty());

        let a = library_add(&paths, " Knight ", &png(64, 64), false)
            .await
            .unwrap();
        assert_eq!(a.name, "Knight");
        let again = library_add(&paths, "Knight v2", &png(64, 64), true)
            .await
            .unwrap();
        assert_eq!(again.id, a.id);
        let b = library_add(&paths, "", &png(64, 32), false).await.unwrap();
        assert_eq!(b.name, "Skin");

        let list = library_list(&paths).await.unwrap();
        assert_eq!(list.len(), 2);
        assert!(
            list.iter()
                .any(|s| s.id == a.id && s.name == "Knight v2" && s.slim)
        );
        assert_eq!(library_png(&paths, &a.id).await.unwrap(), png(64, 64));

        library_remove(&paths, &a.id).await.unwrap();
        assert_eq!(library_list(&paths).await.unwrap().len(), 1);
        assert!(library_png(&paths, &a.id).await.is_err());
        assert!(library_remove(&paths, &a.id).await.is_err());
        assert!(library_remove(&paths, "../x").await.is_err());
    }
}
