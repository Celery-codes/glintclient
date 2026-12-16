//! Keeping the Glint mod in every instance it has a build for.
//!
//! The mod is what shows Glint capes (and the HUD) in the game, so an instance gets it
//! before launch: a `glintclient-<version>.jar` attached to the launcher's latest
//! GitHub release. A build only works on the Minecraft versions it was made for, which
//! it states in its `fabric.mod.json`, and Fabric refuses to start the game with a
//! build that doesn't fit. So each instance gets the build that accepts its Minecraft
//! version, and an instance no build accepts runs without the mod. A release may carry
//! several builds, one per Minecraft version.
//!
//! The check is cached for an hour, and nothing here stops a launch: without a network
//! the instance plays with whatever jar it has.

use std::{
    io::Read,
    path::{Path, PathBuf},
    time::Duration,
};

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::{
    Error, Result,
    download::{self, Download},
    fs_util,
    instance::Instance,
    mods::{Kind, Source, index, manage::Context},
    paths::Paths,
};

const RELEASES_API: &str = "https://api.github.com/repos/Celery-codes/glintclient/releases/latest";
const JAR_PREFIX: &str = "glintclient-";
const CHECK_EVERY: Duration = Duration::from_secs(60 * 60);
/// The mod needs Fabric API; this is its Modrinth slug.
const FABRIC_API: &str = "fabric-api";

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct Latest {
    checked_at: u64,
    /// The launcher version that asked. A launcher that has just updated itself asks
    /// again: its own release is the one carrying the mod build it is meant to install.
    #[serde(default)]
    launcher: String,
    /// The mod builds attached to the latest release. Empty when it has none.
    jars: Vec<Jar>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Jar {
    pub name: String,
    pub url: String,
    pub size: u64,
}

#[derive(Deserialize)]
struct Release {
    #[serde(default)]
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    browser_download_url: String,
    #[serde(default)]
    size: u64,
}

pub(crate) fn is_mod_jar(name: &str) -> bool {
    name.starts_with(JAR_PREFIX) && name.ends_with(".jar")
}

fn pick_jars(release: Release) -> Vec<Jar> {
    release
        .assets
        .into_iter()
        .filter(|a| is_mod_jar(&a.name))
        .map(|a| Jar {
            name: a.name,
            url: a.browser_download_url,
            size: a.size,
        })
        .collect()
}

impl Latest {
    /// Whether this answer can still be used: asked by this launcher version, within
    /// the hour. Without the version check, a launcher that updated itself kept
    /// installing the previous release's mod until the hour was up.
    fn fresh(&self, now: u64) -> bool {
        self.launcher == crate::LAUNCHER_VERSION
            && now.saturating_sub(self.checked_at) < CHECK_EVERY.as_secs()
    }
}

/// The mod builds on GitHub, asked at most once an hour, and again straight away by a
/// launcher that has just been updated.
pub async fn latest(client: &reqwest::Client, paths: &Paths) -> Result<Vec<Jar>> {
    // Not the name earlier launchers used: their file holds a single jar.
    let cache_path = paths.meta_dir().join("glintmod-builds.json");
    let cached: Option<Latest> = fs_util::read_json_opt(&cache_path).await.unwrap_or(None);
    if let Some(cached) = &cached
        && cached.fresh(fs_util::now_unix())
    {
        return Ok(cached.jars.clone());
    }
    let fetched = client
        .get(RELEASES_API)
        .header("Accept", "application/vnd.github+json")
        .send()
        .await
        .and_then(|r| r.error_for_status());
    let release: Release = match fetched {
        Ok(response) => response.json().await?,
        // Offline or rate-limited: an older answer beats none.
        Err(error) => {
            return match cached {
                Some(cached) => Ok(cached.jars),
                None => Err(error.into()),
            };
        }
    };
    let latest = Latest {
        checked_at: fs_util::now_unix(),
        launcher: crate::LAUNCHER_VERSION.to_string(),
        jars: pick_jars(release),
    };
    fs_util::write_json(&cache_path, &latest).await?;
    Ok(latest.jars)
}

/// The leading run of numbers in a version: `26.3` is `[26, 3]`, `1.21.1` is
/// `[1, 21, 1]`. `None` for versions that aren't plain numbers, such as snapshots,
/// which only ever match a requirement that names them exactly.
fn numbers(version: &str) -> Option<Vec<u64>> {
    version
        .split('.')
        .map(|part| part.parse::<u64>().ok())
        .collect()
}

/// Compare two versions number by number, a missing number counting as zero.
fn compare(a: &[u64], b: &[u64]) -> std::cmp::Ordering {
    let len = a.len().max(b.len());
    let at = |v: &[u64], i: usize| v.get(i).copied().unwrap_or(0);
    (0..len)
        .map(|i| at(a, i).cmp(&at(b, i)))
        .find(|order| order.is_ne())
        .unwrap_or(std::cmp::Ordering::Equal)
}

/// Whether `version` meets one term of a Fabric version requirement, such as `~26.3`,
/// `>=1.21`, `1.21.x` or `*`.
fn meets_term(term: &str, version: &str) -> bool {
    use std::cmp::Ordering::{Equal, Greater, Less};
    if term == "*" || term == version {
        return true;
    }
    let Some(actual) = numbers(version) else {
        return false;
    };
    let (operator, wanted) = ["<=", ">=", "<", ">", "=", "~", "^"]
        .iter()
        .find_map(|op| term.strip_prefix(op).map(|rest| (*op, rest)))
        .unwrap_or(("", term));
    // `>=26.3-` and `~26.3-rc.1` take in the pre-releases of that version as well.
    // Those aren't told apart here, so the bound is the version itself.
    let wanted = wanted.split_once('-').map_or(wanted, |(release, _)| release);
    // `1.21.x` and `1.21.*`: every version that starts that way.
    let fixed = wanted.trim_end_matches(".x").trim_end_matches(".*");
    let Some(wanted_numbers) = numbers(fixed) else {
        return false;
    };
    if fixed != wanted {
        return operator.is_empty()
            && actual.len() >= wanted_numbers.len()
            && actual[..wanted_numbers.len()] == wanted_numbers[..];
    }
    let order = compare(&actual, &wanted_numbers);
    // The first version too new for `~` (same minor) and `^` (same major).
    let next = |keep: usize| {
        let mut bound: Vec<u64> = wanted_numbers.iter().copied().take(keep).collect();
        bound.resize(keep, 0);
        bound[keep - 1] += 1;
        bound
    };
    match operator {
        ">=" => order != Less,
        "<=" => order != Greater,
        ">" => order == Greater,
        "<" => order == Less,
        "~" => order != Less && compare(&actual, &next(2)) == Less,
        "^" => order != Less && compare(&actual, &next(1)) == Less,
        _ => order == Equal,
    }
}

/// Whether a mod that declares `requirement` for Minecraft runs on `mc_version`. The
/// requirement is what `fabric.mod.json` has under `depends.minecraft`: one string of
/// terms that must all hold, or a list of such strings of which one must. A mod that
/// declares nothing runs anywhere; one whose requirement can't be read is assumed not
/// to fit, since a wrong guess the other way stops the game from starting.
pub fn supports(requirement: Option<&Value>, mc_version: &str) -> bool {
    let all_terms = |text: &str| {
        let mut terms = text.split_whitespace().peekable();
        terms.peek().is_some() && terms.all(|term| meets_term(term, mc_version))
    };
    match requirement {
        None | Some(Value::Null) => true,
        Some(Value::String(text)) => all_terms(text),
        Some(Value::Array(options)) => options
            .iter()
            .any(|option| option.as_str().is_some_and(all_terms)),
        Some(_) => false,
    }
}

/// What a mod jar says about the Minecraft versions it runs on. `Ok(None)` if it says
/// nothing.
fn minecraft_requirement(jar: &Path) -> Result<Option<Value>> {
    let unreadable = |_| Error::Other(format!("{} isn't a readable mod jar", jar.display()));
    let mut zip = zip::ZipArchive::new(std::fs::File::open(jar)?).map_err(unreadable)?;
    let mut entry = zip.by_name("fabric.mod.json").map_err(unreadable)?;
    let mut text = String::new();
    entry.read_to_string(&mut text)?;
    let manifest: Value = serde_json::from_str(&text)?;
    Ok(manifest
        .get("depends")
        .and_then(|depends| depends.get("minecraft"))
        .cloned())
}

/// Whether the mod jar at `path` runs on `mc_version`. A jar that can't be read doesn't.
fn jar_supports(path: &Path, mc_version: &str) -> bool {
    minecraft_requirement(path).is_ok_and(|requirement| supports(requirement.as_ref(), mc_version))
}

/// Whether the mod jar at `path` says it doesn't run on `mc_version`. A jar that can't
/// be read, or says nothing about Minecraft, doesn't say so.
pub(crate) fn jar_rules_out(path: &Path, mc_version: &str) -> bool {
    minecraft_requirement(path)
        .is_ok_and(|requirement| !supports(requirement.as_ref(), mc_version))
}

/// Where downloaded builds are kept, so each is fetched once and shared by instances.
fn cache_dir(paths: &Paths) -> PathBuf {
    paths.meta_dir().join("glintmod")
}

/// The build on disk, downloaded first if it isn't there yet.
async fn cached(client: &reqwest::Client, paths: &Paths, jar: &Jar) -> Result<PathBuf> {
    let item = Download {
        url: jar.url.clone(),
        path: cache_dir(paths).join(index::safe_filename(Kind::Mods, &jar.name)?),
        hash: None,
        size: Some(jar.size).filter(|s| *s > 0),
    };
    if !download::is_valid(&item, false).await {
        download::fetch(client, &item).await?;
    }
    Ok(item.path)
}

/// One at a time: two callers asking at once (the interface and a launch, say) would
/// otherwise both download the same build to the same place.
static FETCHING: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

/// The latest release's builds, each with its file on disk.
async fn builds(client: &reqwest::Client, paths: &Paths) -> Result<Vec<(Jar, PathBuf)>> {
    let _one_at_a_time = FETCHING.lock().await;
    let mut builds = Vec::new();
    for jar in latest(client, paths).await? {
        let path = cached(client, paths, &jar).await?;
        builds.push((jar, path));
    }
    Ok(builds)
}

/// The build for `mc_version` among the latest release's, with its file on disk.
/// `Ok(None)` when no build accepts that version.
async fn build_for(
    client: &reqwest::Client,
    paths: &Paths,
    mc_version: &str,
) -> Result<Option<(Jar, PathBuf)>> {
    for (jar, path) in builds(client, paths).await? {
        let (check, version) = (path.clone(), mc_version.to_string());
        let fits = tokio::task::spawn_blocking(move || jar_supports(&check, &version))
            .await
            .unwrap_or(false);
        if fits {
            return Ok(Some((jar, path)));
        }
    }
    Ok(None)
}

/// Whether the Glint mod has a build for a Minecraft version.
#[derive(Debug, Clone, Serialize)]
pub struct Support {
    pub available: bool,
    /// The Minecraft versions the mod is made for, as its builds state them (for
    /// example `~26.3`), for explaining why a version has none.
    pub made_for: Vec<String>,
}

/// Whether instances on `mc_version` get the Glint mod.
pub async fn support(client: &reqwest::Client, paths: &Paths, mc_version: &str) -> Result<Support> {
    let mut made_for = Vec::new();
    for (_, path) in builds(client, paths).await? {
        let requirement = tokio::task::spawn_blocking(move || minecraft_requirement(&path))
            .await
            .map_err(|e| Error::Other(e.to_string()))?;
        match requirement {
            Ok(requirement) if supports(requirement.as_ref(), mc_version) => {
                return Ok(Support {
                    available: true,
                    made_for: Vec::new(),
                });
            }
            Ok(Some(Value::String(text))) => made_for.push(text),
            Ok(Some(Value::Array(options))) => made_for.extend(
                options
                    .iter()
                    .filter_map(|option| option.as_str().map(str::to_string)),
            ),
            _ => {}
        }
    }
    made_for.dedup();
    Ok(Support {
        available: false,
        made_for,
    })
}

/// Take out copies of the mod that the instance's Minecraft version can't run: Fabric
/// would refuse to start the game with one in place. This is how an instance whose
/// version was changed, or that got the mod before builds were matched to versions,
/// becomes playable again. Needs no network.
async fn remove_unfit(paths: &Paths, instance: &Instance) -> Result<()> {
    let mods = index::scan(paths, &instance.id, Kind::Mods).await?;
    for installed in mods.iter().filter(|m| m.enabled && is_mod_jar(&m.filename)) {
        let path = index::file_path(paths, &instance.id, Kind::Mods, installed);
        let (check, version) = (path.clone(), instance.mc_version.clone());
        let fits = tokio::task::spawn_blocking(move || jar_supports(&check, &version))
            .await
            .unwrap_or(false);
        if !fits {
            tokio::fs::remove_file(&path).await?;
        }
    }
    Ok(())
}

/// Make sure the instance has the mod build for its Minecraft version (and Fabric API,
/// which it needs), and no build that doesn't fit it. Returns the file installed, or
/// `None` if nothing was. A mod jar the user disabled is left alone: that is their
/// choice.
pub async fn ensure(
    client: &reqwest::Client,
    paths: &Paths,
    instance: &Instance,
) -> Result<Option<String>> {
    let id = &instance.id;
    // First, and whatever happens after: nothing that would stop the game starting.
    remove_unfit(paths, instance).await?;
    let mut mods = index::scan(paths, id, Kind::Mods).await?;
    if !instance.glint_mod {
        // An instance kept without the mod: take out any copy an earlier launch put
        // in. Fabric API stays; other mods may need it.
        for copy in mods.iter().filter(|m| m.enabled && is_mod_jar(&m.filename)) {
            tokio::fs::remove_file(index::file_path(paths, id, Kind::Mods, copy)).await?;
        }
        return Ok(None);
    }
    if mods.iter().any(|m| is_mod_jar(&m.filename) && !m.enabled) {
        return Ok(None);
    }
    let Some((jar, source)) = build_for(client, paths, &instance.mc_version).await? else {
        return Ok(None);
    };
    let filename = index::safe_filename(Kind::Mods, &jar.name)?;

    if !mods
        .iter()
        .any(|m| m.filename.to_ascii_lowercase().contains(FABRIC_API))
    {
        let context = Context {
            client,
            paths,
            instance,
            kind: Kind::Mods,
            curseforge_key: None,
        };
        // Best effort: if Modrinth is down the game still starts (without the mod's
        // dependency, Fabric will say so plainly).
        let _ = context.install(Source::Modrinth, FABRIC_API).await;
        mods = index::scan(paths, id, Kind::Mods).await?;
    }

    if mods.iter().any(|m| m.filename == filename) {
        return Ok(None);
    }
    let dir = index::dir(paths, id, Kind::Mods);
    tokio::fs::create_dir_all(&dir).await?;
    tokio::fs::copy(&source, dir.join(&filename)).await?;
    // Older copies go, so the game never loads two versions of the mod.
    for old in mods.iter().filter(|m| is_mod_jar(&m.filename)) {
        let _ = tokio::fs::remove_file(index::file_path(paths, id, Kind::Mods, old)).await;
    }
    // Name it properly in the Mods tab rather than as a stray jar.
    let mut mods = index::scan(paths, id, Kind::Mods).await?;
    if let Some(entry) = mods.iter_mut().find(|m| m.filename == filename) {
        entry.title = "Glint Client".into();
        entry.version_name = filename
            .trim_start_matches(JAR_PREFIX)
            .trim_end_matches(".jar")
            .to_string();
        entry.page_url = Some("https://github.com/Celery-codes/glintclient".into());
        index::save(paths, id, Kind::Mods, &mods).await?;
    }
    Ok(Some(filename))
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;
    use crate::{instance, instance::NewInstance, packformat::tests::write_zip};

    #[test]
    fn an_updated_launcher_asks_for_the_mod_builds_again() {
        let now = 1_000_000;
        let asked = |launcher: &str, ago: u64| Latest {
            checked_at: now - ago,
            launcher: launcher.to_string(),
            jars: Vec::new(),
        };
        assert!(asked(crate::LAUNCHER_VERSION, 60).fresh(now));
        assert!(!asked(crate::LAUNCHER_VERSION, 2 * 60 * 60).fresh(now));
        // Asked a minute ago, but by the version before this one.
        assert!(!asked("0.0.1", 60).fresh(now));
        // A list saved before launchers recorded their version.
        let old: Latest = serde_json::from_str(r#"{"checked_at":999990,"jars":[]}"#).unwrap();
        assert!(!old.fresh(now));
    }

    #[test]
    fn picks_the_mod_jars_among_assets() {
        let release: Release = serde_json::from_str(
            r#"{"assets":[{"name":"Glint_0.2.0_x64-setup.exe","browser_download_url":"u1","size":1},
                          {"name":"latest.json","browser_download_url":"u2","size":2},
                          {"name":"glintclient-0.2.0.jar","browser_download_url":"u3","size":3},
                          {"name":"glintclient-0.2.0+mc1.21.1.jar","browser_download_url":"u4","size":4}]}"#,
        )
        .unwrap();
        let jars = pick_jars(release);
        let names: Vec<_> = jars.iter().map(|j| j.name.as_str()).collect();
        assert_eq!(
            names,
            ["glintclient-0.2.0.jar", "glintclient-0.2.0+mc1.21.1.jar"]
        );
        assert_eq!((jars[0].url.as_str(), jars[0].size), ("u3", 3));
        let none: Release = serde_json::from_str(r#"{"assets":[]}"#).unwrap();
        assert!(pick_jars(none).is_empty());
    }

    #[test]
    fn version_requirements() {
        let fits = |requirement: Value, version: &str| supports(Some(&requirement), version);
        // Bounds that take in pre-releases, as other mods' jars write them.
        for (requirement, version, expected) in [
            ("~26.3-", "26.3", true),
            ("~26.3-", "1.21.11", false),
            (">=26.3-rc.1", "26.3", true),
            (">=26.1- <26.5-", "26.3", true),
            (">=26.1- <26.5-", "26.5", false),
            (">=1.20.2-beta.2", "1.21.11", true),
            ("~26.3-alpha.1", "26.2", false),
        ] {
            assert_eq!(fits(json!(requirement), version), expected, "{requirement} on {version}");
        }
        // What a release's two builds declare, 26.4.x and 26.3.x: each version gets its own.
        for (version, newer, older) in [("26.4", true, false), ("26.4.1", true, false), ("26.3", false, true)] {
            assert_eq!(fits(json!("~26.4"), version), newer, "~26.4 on {version}");
            assert_eq!(fits(json!("~26.3"), version), older, "~26.3 on {version}");
        }
        for (version, expected) in [
            ("26.3", true),
            ("26.3.1", true),
            ("26.2", false),
            ("26.4", false),
            ("27.0", false),
            ("1.21.1", false),
            ("26.4-snapshot-8", false),
            ("25w14a", false),
        ] {
            assert_eq!(
                fits(json!("~26.3"), version),
                expected,
                "~26.3 on {version}"
            );
        }
        assert!(fits(json!(">=1.21 <1.21.5"), "1.21.4"));
        assert!(!fits(json!(">=1.21 <1.21.5"), "1.21.5"));
        assert!(fits(json!(">1.20.6"), "1.21") && !fits(json!(">1.21"), "1.21"));
        assert!(fits(json!("<=26.3"), "26.3") && !fits(json!("<26.3"), "26.3"));
        assert!(fits(json!("^1.20"), "1.21.1") && !fits(json!("^1.20"), "26.1"));
        assert!(fits(json!("1.21.x"), "1.21.8") && !fits(json!("1.21.x"), "1.20.6"));
        assert!(fits(json!("=1.21.1"), "1.21.1") && fits(json!("1.21"), "1.21.0"));
        assert!(fits(json!("*"), "25w14a") && fits(json!("25w14a"), "25w14a"));
        // A list: any one of them.
        assert!(fits(json!(["~26.3", "1.21.1"]), "1.21.1"));
        assert!(!fits(json!(["~26.3", "1.21.1"]), "1.21.2"));
        // Nothing declared runs anywhere; nonsense is taken as "doesn't fit".
        assert!(supports(None, "1.21.1"));
        for unreadable in [
            json!(""),
            json!("soon"),
            json!(5),
            json!({"a": 1}),
            json!([]),
        ] {
            assert!(!fits(unreadable.clone(), "26.3"), "{unreadable}");
        }
    }

    fn mod_jar(path: &Path, minecraft: &str) {
        write_zip(
            path,
            "fabric.mod.json",
            &format!(r#"{{"id":"glintclient","depends":{{"minecraft":"{minecraft}"}}}}"#),
        );
    }

    /// An instance, and a cache that says the latest release has these builds, so the
    /// tests never reach for the network.
    async fn setup(paths: &Paths, mc_version: &str, builds: &[(&str, &str)]) -> Instance {
        let mut jars = Vec::new();
        for (name, minecraft) in builds {
            let path = cache_dir(paths).join(name);
            mod_jar(&path, minecraft);
            jars.push(Jar {
                name: (*name).to_string(),
                url: "http://127.0.0.1:9/unused".into(),
                size: std::fs::metadata(&path).unwrap().len(),
            });
        }
        let latest = Latest {
            checked_at: fs_util::now_unix(),
            launcher: crate::LAUNCHER_VERSION.to_string(),
            jars,
        };
        fs_util::write_json(&paths.meta_dir().join("glintmod-builds.json"), &latest)
            .await
            .unwrap();
        let new = NewInstance {
            name: "Test".into(),
            preset: None,
            mc_version: mc_version.into(),
            loader_version: "0.20.1".into(),
            glint_mod: true,
        };
        let created = instance::create(paths, new, 16384).await.unwrap();
        // Stands in for Fabric API, so `ensure` doesn't go looking for it online.
        let mods = index::dir(paths, &created.id, Kind::Mods);
        std::fs::create_dir_all(&mods).unwrap();
        std::fs::write(mods.join("fabric-api-1.0.jar"), b"jar").unwrap();
        created
    }

    fn mod_files(paths: &Paths) -> Vec<String> {
        let mut names: Vec<String> = std::fs::read_dir(index::dir(paths, "test", Kind::Mods))
            .unwrap()
            .map(|e| e.unwrap().file_name().into_string().unwrap())
            .filter(|name| name.starts_with(JAR_PREFIX))
            .collect();
        names.sort();
        names
    }

    #[tokio::test]
    async fn installs_the_build_that_fits() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        let builds = [
            ("glintclient-0.4.0.jar", "~26.3"),
            ("glintclient-0.4.0+mc1.21.1.jar", "1.21.1"),
        ];
        let instance = setup(&paths, "26.3", &builds).await;
        // An older copy is replaced.
        mod_jar(
            &index::dir(&paths, "test", Kind::Mods).join("glintclient-0.3.0.jar"),
            "~26.3",
        );

        let installed = ensure(&client, &paths, &instance).await.unwrap();
        assert_eq!(installed.as_deref(), Some("glintclient-0.4.0.jar"));
        assert_eq!(mod_files(&paths), ["glintclient-0.4.0.jar"]);
        // Already there: nothing to do.
        assert_eq!(ensure(&client, &paths, &instance).await.unwrap(), None);
        let support = support(&client, &paths, "26.3").await.unwrap();
        assert!(support.available && support.made_for.is_empty());

        // The same release serves another version with its own build.
        let other = Instance {
            mc_version: "1.21.1".into(),
            ..instance
        };
        let installed = ensure(&client, &paths, &other).await.unwrap();
        assert_eq!(installed.as_deref(), Some("glintclient-0.4.0+mc1.21.1.jar"));
        assert_eq!(mod_files(&paths), ["glintclient-0.4.0+mc1.21.1.jar"]);
    }

    #[tokio::test]
    async fn leaves_out_and_removes_a_build_that_does_not_fit() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        let instance = setup(&paths, "1.21.1", &[("glintclient-0.4.0.jar", "~26.3")]).await;
        // Put there by a launcher that gave every instance the mod.
        let mods = index::dir(&paths, "test", Kind::Mods);
        mod_jar(&mods.join("glintclient-0.3.0.jar"), "~26.3");

        assert_eq!(ensure(&client, &paths, &instance).await.unwrap(), None);
        assert!(mod_files(&paths).is_empty());
        assert!(mods.join("fabric-api-1.0.jar").is_file());

        let support = support(&client, &paths, "1.21.1").await.unwrap();
        assert!(!support.available);
        assert_eq!(support.made_for, ["~26.3"]);
    }

    #[tokio::test]
    async fn an_instance_without_the_mod_stays_without_it() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        let instance = setup(&paths, "26.3", &[("glintclient-0.4.0.jar", "~26.3")]).await;
        let plain = Instance {
            glint_mod: false,
            ..instance.clone()
        };
        assert_eq!(ensure(&client, &paths, &plain).await.unwrap(), None);
        assert!(mod_files(&paths).is_empty());

        // Switched off after a launch had installed it: the copy goes, Fabric API stays.
        ensure(&client, &paths, &instance).await.unwrap();
        assert_eq!(mod_files(&paths), ["glintclient-0.4.0.jar"]);
        assert_eq!(ensure(&client, &paths, &plain).await.unwrap(), None);
        assert!(mod_files(&paths).is_empty());
        assert!(
            index::dir(&paths, "test", Kind::Mods)
                .join("fabric-api-1.0.jar")
                .is_file()
        );
    }

    #[tokio::test]
    async fn a_disabled_copy_is_the_users_choice() {
        let dir = tempfile::tempdir().unwrap();
        let paths = Paths::new(dir.path());
        let client = reqwest::Client::new();
        let instance = setup(&paths, "26.3", &[("glintclient-0.4.0.jar", "~26.3")]).await;
        let mods = index::dir(&paths, "test", Kind::Mods);
        mod_jar(&mods.join("glintclient-0.3.0.jar.disabled"), "~26.3");

        assert_eq!(ensure(&client, &paths, &instance).await.unwrap(), None);
        assert_eq!(mod_files(&paths), ["glintclient-0.3.0.jar.disabled"]);
    }
}
