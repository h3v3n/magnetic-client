use crate::config::{
    base_dir, get_active_profile_sync, load_profiles_sync, versions_dir, Profile,
};
use crate::installer::{build_http_client, download_file_verified_hashes, emit_progress};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use sha1::{Digest, Sha1};
use sha2::Sha256;
use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::future::Future;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::pin::Pin;
use std::sync::Arc;
use std::time::UNIX_EPOCH;
use tauri::path::BaseDirectory;
use tauri::{AppHandle, Emitter, Manager};
use tokio::sync::Semaphore;
use zip::ZipArchive;

const MODRINTH_API: &str = "https://api.modrinth.com/v2";

pub const OPTIMIZATION_PACK_VERSION: &str = "pack_version=6";

pub const CORE_MOD_SLUGS: &[&str] = &[
    "fabric-api",
    "sodium",
    "sodium-extra",
    "reeses-sodium-options",
    "lithium",
    "ferrite-core",
    "immediatelyfast",
    "entityculling",
    "moreculling",
    "dynamic-fps",
    "badoptimizations",
    "iris",
    "modmenu",
];

pub const OPTIONAL_MOD_SLUGS: &[&str] = &[
    "krypton",
    "ixeris",
    "better-block-entities",
    "fastquit",
    "rrls",
    "noisium",
    "threadtweak",
    "zakoopt",
    "gnetum",
    "particle-core",
    "slipstream",
];

pub const COMMON_MOD_SLUGS_26_1_2: &[&str] = &[
    "fabric-api",
    "lithium",
    "ferrite-core",
    "ixeris",
    "entityculling",
    "moreculling",
    "dynamic-fps",
    "badoptimizations",
    "modmenu",
    "krypton",
    "better-block-entities",
    "fastquit",
    "rrls",
    "noisium",
    "threadtweak",
    "modernfix-mvus",
    "particle-core",
    "slipstream",
];

pub const OPENGL_MOD_SLUGS_26_1_2: &[&str] = &[
    "sodium",
    "sodium-extra",
    "reeses-sodium-options",
    "immediatelyfast",
    "iris",
    "zakoopt",
    "gnetum",
    "kerria",
];

pub const VULKAN_MOD_SLUGS_26_1_2: &[&str] = &["vulkanmod"];

pub fn is_split_26_1_2_profile(profile: &Profile) -> bool {
    profile.loader == "fabric"
        && profile.mc_version == "26.1.2"
        && (profile.is_default || profile.custom_client_jar.is_some())
}

pub fn split_mods_root(profile: &Profile) -> PathBuf {
    PathBuf::from(&profile.game_dir).join("mods-26.1.2")
}

pub fn split_common_dir(profile: &Profile) -> PathBuf {
    split_mods_root(profile).join("common")
}

pub fn split_backend_dir(profile: &Profile, backend: &str) -> PathBuf {
    if backend == "vulkan" {
        split_mods_root(profile).join("vulkan")
    } else {
        split_mods_root(profile).join("opengl")
    }
}

const MOONRISE_SLUG: &str = "moonrise";
const C2ME_FALLBACK_SLUGS: &[&str] = &["c2me-fabric", "scalablelux"];
const MOONRISE_CONFLICT_SLUGS: &[&str] = &[
    "c2me-fabric",
    "c2me",
    "scalablelux",
    "starlight",
    "notenoughcrashes",
];
const LOADER_STEP_BACK: usize = 4;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ChunkEngine {
    Moonrise,
    C2meFallback,
}

fn is_mc_1_21_5_or_newer(mc_version: &str) -> bool {
    let parts: Vec<u32> = mc_version
        .trim()
        .split('.')
        .filter_map(|p| p.parse::<u32>().ok())
        .collect();
    match parts.as_slice() {
        [major, ..] if *major >= 26 => true,
        [1, minor, patch, ..] => *minor > 21 || (*minor == 21 && *patch >= 5),
        [1, minor] => *minor >= 22,
        _ => true,
    }
}

fn is_blocked_mod_identifier(value: &str) -> bool {
    let low = value.to_lowercase();
    low.contains("oneconfig")
        || low.contains("oneclient")
        || low.contains("polycompose")
        || low.contains("polyfrost")
        || low.contains("crashpatch")
        || low.contains("polyblur")
}

fn is_moonrise_conflict_filename(fname: &str) -> bool {
    let low = fname.to_lowercase();
    low.contains("c2me")
        || low.contains("scalablelux")
        || low.contains("starlight")
        || low.contains("notenoughcrashes")
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ModrinthSearchHit {
    pub project_id: String,
    pub slug: String,
    pub title: String,
    pub description: String,
    pub author: String,
    pub icon_url: Option<String>,
    pub downloads: u64,
    pub follows: u64,
    pub project_type: String,
    pub categories: Vec<String>,
    pub versions: Vec<String>,
    pub date_modified: String,
}

#[derive(Debug, Deserialize)]
struct ModrinthSearchResponse {
    hits: Vec<ModrinthSearchHit>,
    total_hits: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ModrinthSearchResult {
    pub hits: Vec<ModrinthSearchHit>,
    pub total_hits: u64,
}

#[derive(Debug, Clone, Deserialize)]
struct ModrinthDependency {
    version_id: Option<String>,
    project_id: Option<String>,
    #[serde(default)]
    dependency_type: String,
}

#[derive(Debug, Clone, Deserialize)]
struct ModrinthVersion {
    id: String,
    project_id: Option<String>,
    version_number: String,
    #[serde(default)]
    version_type: Option<String>,
    #[serde(default)]
    date_published: Option<String>,
    game_versions: Vec<String>,
    loaders: Vec<String>,
    #[serde(default)]
    dependencies: Vec<ModrinthDependency>,
    files: Vec<ModrinthFile>,
}

#[derive(Debug, Clone, Deserialize)]
struct ModrinthFile {
    hashes: Option<ModrinthHashes>,
    url: String,
    filename: String,
    primary: bool,
}

#[derive(Debug, Clone, Deserialize)]
struct ModrinthHashes {
    sha1: Option<String>,
    sha512: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
struct ModrinthProjectMeta {
    id: String,
    slug: String,
    #[allow(dead_code)]
    title: String,
}

#[derive(Debug, Deserialize)]
struct FabricModJsonMeta {
    id: String,
    #[serde(default)]
    depends: HashMap<String, serde_json::Value>,
    #[serde(default)]
    breaks: HashMap<String, serde_json::Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InstalledMod {
    pub file_name: String,
    pub display_name: String,
    pub enabled: bool,
    pub size_bytes: u64,
    pub modified_at: u64,
    pub is_magnetic_core: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SyncOptimizationReport {
    pub installed: Vec<String>,
    pub skipped: Vec<String>,
    pub warnings: Vec<String>,
    pub magnetic_client_detected: bool,
}

pub(crate) fn resolve_profile(profile_id: Option<String>) -> Result<Profile, String> {
    if let Some(id) = profile_id {
        let profiles = load_profiles_sync()?;
        profiles
            .into_iter()
            .find(|p| p.id == id)
            .ok_or_else(|| format!("Nie znaleziono profilu '{}'", id))
    } else {
        get_active_profile_sync()
    }
}

fn target_subdir_for_type(project_type: &str) -> &'static str {
    match project_type {
        "resourcepack" => "resourcepacks",
        "shader" => "shaderpacks",
        _ => "mods",
    }
}

pub(crate) fn sanitize_filename(name: &str) -> Result<&str, String> {
    if name.is_empty() || name.contains('/') || name.contains('\\') || name.contains("..") {
        return Err("Invalid file name".to_string());
    }
    Ok(name)
}

fn collect_existing_mod_filenames(mods_dir: &Path) -> HashSet<String> {
    let mut set = HashSet::new();
    if let Ok(entries) = fs::read_dir(mods_dir) {
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().to_lowercase();
            if name.ends_with(".jar") || name.ends_with(".jar.disabled") {
                set.insert(name);
            }
        }
    }
    set
}

fn is_slug_already_present(existing_files: &HashSet<String>, slug: &str) -> bool {
    let normalized = slug.replace('-', "");
    let short_alias = match slug {
        "c2me-fabric" => "c2me",
        "reeses-sodium-options" => "reeses",
        "better-block-entities" => "betterblockentities",
        "modernfix-mvus" => "modernfix",
        _ => normalized.as_str(),
    };
    existing_files.iter().any(|fname| {
        let f_norm = fname.replace('-', "");
        (f_norm.contains(&normalized) || f_norm.contains(short_alias))
            && (fname.ends_with(".jar") || fname.ends_with(".jar.disabled"))
    })
}

fn channel_rank(version_type: Option<&str>) -> u8 {
    match version_type.unwrap_or("release").to_lowercase().as_str() {
        "release" => 0,
        "beta" => 1,
        "alpha" => 2,
        _ => 3,
    }
}

fn sort_versions_by_stability(versions: &mut [ModrinthVersion]) {
    versions.sort_by(|a, b| {
        channel_rank(a.version_type.as_deref())
            .cmp(&channel_rank(b.version_type.as_deref()))
            .then_with(|| b.date_published.cmp(&a.date_published))
    });
}

async fn batch_fetch_projects(
    client: &Client,
    slugs: &[&str],
) -> HashMap<String, String> {
    let mut slug_to_id = HashMap::new();
    for chunk in slugs.chunks(50) {
        let ids_json = match serde_json::to_string(chunk) {
            Ok(j) => j,
            Err(_) => continue,
        };
        let url = format!("{}/projects", MODRINTH_API);
        if let Ok(resp) = client.get(&url).query(&[("ids", ids_json)]).send().await {
            if resp.status().is_success() {
                if let Ok(metas) = resp.json::<Vec<ModrinthProjectMeta>>().await {
                    for m in metas {
                        slug_to_id.insert(m.slug.to_lowercase(), m.id);
                    }
                }
            }
        }
    }
    slug_to_id
}

async fn batch_fetch_versions_by_ids(
    client: &Client,
    version_ids: &[String],
) -> HashMap<String, ModrinthVersion> {
    let mut map = HashMap::new();
    for chunk in version_ids.chunks(50) {
        let ids_json = match serde_json::to_string(chunk) {
            Ok(j) => j,
            Err(_) => continue,
        };
        let url = format!("{}/versions", MODRINTH_API);
        if let Ok(resp) = client.get(&url).query(&[("ids", ids_json)]).send().await {
            if resp.status().is_success() {
                if let Ok(vers) = resp.json::<Vec<ModrinthVersion>>().await {
                    for v in vers {
                        map.insert(v.id.clone(), v);
                    }
                }
            }
        }
    }
    map
}

fn read_fabric_mod_json(jar_path: &Path) -> Option<FabricModJsonMeta> {
    let file = File::open(jar_path).ok()?;
    let mut archive = ZipArchive::new(file).ok()?;
    let mut entry = archive.by_name("fabric.mod.json").ok()?;
    let mut raw = String::new();
    entry.read_to_string(&mut raw).ok()?;
    serde_json::from_str::<FabricModJsonMeta>(&raw).ok()
}

fn collect_installed_fabric_mod_ids(mods_dir: &Path) -> HashSet<String> {
    let mut ids = HashSet::new();
    if let Ok(entries) = fs::read_dir(mods_dir) {
        for entry in entries.flatten() {
            let path = entry.path();
            let fname = entry.file_name().to_string_lossy().to_lowercase();
            if path.is_file() && fname.ends_with(".jar") {
                if let Some(meta) = read_fabric_mod_json(&path) {
                    ids.insert(meta.id.to_lowercase());
                }
            }
        }
    }
    ids
}

fn jar_clashes_with_environment(
    meta: &FabricModJsonMeta,
    installed_mod_ids: &HashSet<String>,
    blocked_mod_ids: &HashSet<String>,
    profile: &Profile,
) -> Option<String> {
    for broken_id in meta.breaks.keys() {
        let low = broken_id.to_lowercase();
        if installed_mod_ids.contains(&low) {
            return Some(format!("{} breaks installed mod '{}'", meta.id, broken_id));
        }
    }
    let self_id = meta.id.to_lowercase();
    if blocked_mod_ids.contains(&self_id) {
        return Some(format!("Mod '{}' is excluded by active engine", meta.id));
    }
    if let Some(pinned_loader) = profile.loader_version.as_deref() {
        if let Some(req) = meta.depends.get("fabricloader").and_then(|v| v.as_str()) {
            if req.starts_with(">=") && req[2..].trim() > pinned_loader {
                return Some(format!(
                    "{} requires fabricloader {} (pinned {})",
                    meta.id, req, pinned_loader
                ));
            }
        }
    }
    None
}

async fn fetch_compatible_versions(
    client: &Client,
    project_id: &str,
    profile: &Profile,
    project_type: &str,
    strict_mc_version: bool,
) -> Result<Vec<ModrinthVersion>, String> {
    let url = format!("{}/project/{}/version", MODRINTH_API, project_id);

    let mut query_params: Vec<(&str, String)> = Vec::new();
    let is_mod_like = project_type == "mod" || project_type == "modpack";
    if is_mod_like && !profile.loader.is_empty() && profile.loader != "vanilla" {
        query_params.push(("loaders", format!("[\"{}\"]", profile.loader)));
    }
    if !profile.mc_version.is_empty() {
        query_params.push(("game_versions", format!("[\"{}\"]", profile.mc_version)));
    }

    let mut versions: Vec<ModrinthVersion> = client
        .get(&url)
        .query(&query_params)
        .send()
        .await
        .map_err(|e| format!("Modrinth query failed for {}: {}", project_id, e))?
        .json()
        .await
        .map_err(|e| format!("Failed to parse Modrinth versions for {}: {}", project_id, e))?;

    // Only allow fallback without strict mc_version for non-strict installs (e.g. shaders/resourcepacks)
    if versions.is_empty() && !strict_mc_version {
        if is_mod_like && !profile.loader.is_empty() {
            let fallback_params = [("loaders", format!("[\"{}\"]", profile.loader))];
            versions = client
                .get(&url)
                .query(&fallback_params)
                .send()
                .await
                .map_err(|e| format!("Modrinth fallback failed for {}: {}", project_id, e))?
                .json()
                .await
                .map_err(|e| format!("Failed to parse Modrinth fallback: {}", e))?;
        }
        if versions.is_empty() && !is_mod_like {
            versions = client
                .get(&url)
                .send()
                .await
                .map_err(|e| format!("Failed to fetch Modrinth versions: {}", e))?
                .json()
                .await
                .map_err(|e| format!("Failed to parse Modrinth versions: {}", e))?;
        }
    }

    versions.retain(|v| !v.files.is_empty());
    sort_versions_by_stability(&mut versions);

    if versions.is_empty() {
        return Err(format!(
            "No compatible release for '{}' on {} ({})",
            project_id, profile.mc_version, profile.loader
        ));
    }
    Ok(versions)
}

async fn install_version_with_deps<'a>(
    app: &'a AppHandle,
    client: &'a Client,
    chosen: ModrinthVersion,
    project_label: &'a str,
    profile: &'a Profile,
    project_type: &'a str,
    strict_mc_version: bool,
    override_dest_dir: Option<&'a Path>,
    visited_projects: &'a mut HashSet<String>,
    visited_versions: &'a mut HashSet<String>,
    known_filenames: &'a mut HashSet<String>,
    installed_mod_ids: &'a mut HashSet<String>,
    blocked_mod_ids: &'a HashSet<String>,
    prefetched_versions: &'a HashMap<String, Vec<ModrinthVersion>>,
) -> Result<Vec<String>, String> {
    if chosen.files.iter().any(|f| is_blocked_mod_identifier(&f.filename)) {
        return Ok(Vec::new());
    }
    if !visited_versions.insert(chosen.id.clone()) {
        return Ok(Vec::new());
    }
    if let Some(ref pid) = chosen.project_id {
        visited_projects.insert(pid.clone());
    }

    // Check Modrinth API incompatible edges
    for dep in &chosen.dependencies {
        if dep.dependency_type == "incompatible" {
            if let Some(ref pid) = dep.project_id {
                if visited_projects.contains(pid) {
                    return Err(format!(
                        "'{}' declares Modrinth incompatibility with '{}'",
                        project_label, pid
                    ));
                }
            }
        }
    }

    let mut installed_names = Vec::new();
    let is_mod_like = project_type == "mod" || project_type == "modpack";

    // Resolve required dependencies first (batch version_ids if any)
    if is_mod_like {
        let missing_vids: Vec<String> = chosen
            .dependencies
            .iter()
            .filter(|d| d.dependency_type == "required" && d.project_id.is_none())
            .filter_map(|d| d.version_id.clone())
            .filter(|vid| !visited_versions.contains(vid))
            .collect();
        let batched_dep_versions = if missing_vids.is_empty() {
            HashMap::new()
        } else {
            batch_fetch_versions_by_ids(client, &missing_vids).await
        };

        for dep in &chosen.dependencies {
            if dep.dependency_type != "required" {
                continue;
            }
            if let Some(ref dep_pid) = dep.project_id {
                if visited_projects.contains(dep_pid) || blocked_mod_ids.contains(&dep_pid.to_lowercase()) {
                    continue;
                }
                if dep_pid == "P7dR8mSH" && is_slug_already_present(known_filenames, "fabric-api") {
                    visited_projects.insert(dep_pid.clone());
                    continue;
                }
                let dep_files = install_project_recursive(
                    app,
                    client,
                    dep_pid,
                    profile,
                    "mod",
                    strict_mc_version,
                    override_dest_dir,
                    visited_projects,
                    visited_versions,
                    known_filenames,
                    installed_mod_ids,
                    blocked_mod_ids,
                    prefetched_versions,
                )
                .await?;
                installed_names.extend(dep_files);
            } else if let Some(ref dep_vid) = dep.version_id {
                if visited_versions.contains(dep_vid) {
                    continue;
                }
                let dep_ver = if let Some(v) = batched_dep_versions.get(dep_vid) {
                    v.clone()
                } else {
                    let ver_url = format!("{}/version/{}", MODRINTH_API, dep_vid);
                    client
                        .get(&ver_url)
                        .send()
                        .await
                        .map_err(|e| format!("Failed to fetch dependency {}: {}", dep_vid, e))?
                        .json()
                        .await
                        .map_err(|e| format!("Failed to parse dependency {}: {}", dep_vid, e))?
                };

                if let Some(ref pid) = dep_ver.project_id {
                    if visited_projects.contains(pid) || blocked_mod_ids.contains(&pid.to_lowercase()) {
                        continue;
                    }
                    if pid == "P7dR8mSH" && is_slug_already_present(known_filenames, "fabric-api") {
                        visited_projects.insert(pid.clone());
                        continue;
                    }
                }
                let dep_files = Box::pin(install_version_with_deps(
                    app,
                    client,
                    dep_ver,
                    dep_vid,
                    profile,
                    "mod",
                    strict_mc_version,
                    override_dest_dir,
                    visited_projects,
                    visited_versions,
                    known_filenames,
                    installed_mod_ids,
                    blocked_mod_ids,
                    prefetched_versions,
                ))
                .await?;
                installed_names.extend(dep_files);
            }
        }
    }

    let _ = (&chosen.version_number, &chosen.game_versions, &chosen.loaders);

    let file = chosen
        .files
        .iter()
        .find(|f| f.primary)
        .or_else(|| chosen.files.first())
        .ok_or_else(|| format!("No files found in release for '{}'", project_label))?;

    let lower_name = file.filename.to_lowercase();
    if is_blocked_mod_identifier(&lower_name) {
        return Ok(installed_names);
    }
    let disabled_name = format!("{}.disabled", lower_name);
    if known_filenames.contains(&lower_name) || known_filenames.contains(&disabled_name) {
        return Ok(installed_names);
    }

    let dest_dir = match override_dest_dir {
        Some(dir) => dir.to_path_buf(),
        None => {
            let subdir = target_subdir_for_type(project_type);
            PathBuf::from(&profile.game_dir).join(subdir)
        }
    };
    fs::create_dir_all(&dest_dir).map_err(|e| e.to_string())?;
    let dest_path = dest_dir.join(&file.filename);

    emit_progress(
        app,
        "modrinth",
        &format!("Downloading {}...", file.filename),
        0,
        100,
    );

    let sha512 = file.hashes.as_ref().and_then(|h| h.sha512.as_deref());
    let sha1 = file.hashes.as_ref().and_then(|h| h.sha1.as_deref());
    download_file_verified_hashes(client, &file.url, &dest_path, sha512, sha1).await?;

    if is_mod_like && lower_name.ends_with(".jar") {
        if let Some(meta) = read_fabric_mod_json(&dest_path) {
            if let Some(reason) =
                jar_clashes_with_environment(&meta, installed_mod_ids, blocked_mod_ids, profile)
            {
                let _ = fs::remove_file(&dest_path);
                return Err(reason);
            }
            installed_mod_ids.insert(meta.id.to_lowercase());
        }
        let _ = cas_adopt_downloaded_file(&dest_path);
    }

    known_filenames.insert(lower_name);
    installed_names.push(file.filename.clone());

    emit_progress(
        app,
        "modrinth",
        &format!("Installed {}", file.filename),
        100,
        100,
    );

    Ok(installed_names)
}

fn install_project_recursive<'a>(
    app: &'a AppHandle,
    client: &'a Client,
    project_id: &'a str,
    profile: &'a Profile,
    project_type: &'a str,
    strict_mc_version: bool,
    override_dest_dir: Option<&'a Path>,
    visited_projects: &'a mut HashSet<String>,
    visited_versions: &'a mut HashSet<String>,
    known_filenames: &'a mut HashSet<String>,
    installed_mod_ids: &'a mut HashSet<String>,
    blocked_mod_ids: &'a HashSet<String>,
    prefetched_versions: &'a HashMap<String, Vec<ModrinthVersion>>,
) -> Pin<Box<dyn Future<Output = Result<Vec<String>, String>> + Send + 'a>> {
    Box::pin(async move {
        if is_blocked_mod_identifier(project_id)
            || blocked_mod_ids.contains(&project_id.to_lowercase())
        {
            return Ok(Vec::new());
        }
        if !visited_projects.insert(project_id.to_string()) {
            return Ok(Vec::new());
        }
        let candidates = if let Some(cached) = prefetched_versions.get(project_id) {
            cached.clone()
        } else {
            fetch_compatible_versions(client, project_id, profile, project_type, strict_mc_version)
                .await?
        };

        let mut last_err = None;
        for candidate in candidates.into_iter().take(LOADER_STEP_BACK) {
            match install_version_with_deps(
                app,
                client,
                candidate,
                project_id,
                profile,
                project_type,
                strict_mc_version,
                override_dest_dir,
                visited_projects,
                visited_versions,
                known_filenames,
                installed_mod_ids,
                blocked_mod_ids,
                prefetched_versions,
            )
            .await
            {
                Ok(files) => return Ok(files),
                Err(err) => {
                    last_err = Some(err);
                }
            }
        }
        Err(last_err.unwrap_or_else(|| format!("No compatible candidate for '{}'", project_id)))
    })
}

async fn install_project_internal(
    app: &AppHandle,
    client: &Client,
    project_id: &str,
    profile: &Profile,
    project_type: &str,
) -> Result<String, String> {
    let subdir = target_subdir_for_type(project_type);
    let dest_dir = PathBuf::from(&profile.game_dir).join(subdir);
    fs::create_dir_all(&dest_dir).map_err(|e| e.to_string())?;

    let strict_mc_version = project_type == "mod" || project_type == "modpack";
    let mut visited_projects = HashSet::new();
    let mut visited_versions = HashSet::new();
    let mut known_filenames = collect_existing_mod_filenames(&dest_dir);
    let mut installed_mod_ids = collect_installed_fabric_mod_ids(&dest_dir);
    let blocked_mod_ids = HashSet::new();
    let prefetched_versions = HashMap::new();

    let installed = install_project_recursive(
        app,
        client,
        project_id,
        profile,
        project_type,
        strict_mc_version,
        None,
        &mut visited_projects,
        &mut visited_versions,
        &mut known_filenames,
        &mut installed_mod_ids,
        &blocked_mod_ids,
        &prefetched_versions,
    )
    .await?;

    Ok(installed
        .last()
        .cloned()
        .unwrap_or_else(|| project_id.to_string()))
}

#[tauri::command]
pub async fn search_modrinth(
    query: String,
    mc_version: Option<String>,
    loader: Option<String>,
    project_type: Option<String>,
    category: Option<String>,
    sort: Option<String>,
    limit: Option<u32>,
    offset: Option<u32>,
    categories: Option<Vec<String>>,
    game_versions: Option<Vec<String>>,
) -> Result<ModrinthSearchResult, String> {
    let client = build_http_client()?;

    let mut facets: Vec<Vec<String>> = Vec::new();
    let p_type = project_type.unwrap_or_else(|| "mod".to_string());
    if !p_type.is_empty() && p_type != "all" {
        facets.push(vec![format!("project_type:{}", p_type)]);
    }
    if let Some(ver) = mc_version {
        let trimmed = ver.trim();
        if !trimmed.is_empty() && trimmed != "all" {
            facets.push(vec![format!("versions:{}", trimmed)]);
        }
    }
    if let Some(ldr) = loader {
        let trimmed = ldr.trim().to_lowercase();
        if !trimmed.is_empty() && trimmed != "all" && (p_type == "mod" || p_type == "modpack") {
            facets.push(vec![format!("categories:{}", trimmed)]);
        }
    }
    if let Some(cat) = category {
        let trimmed = cat.trim().to_lowercase();
        if !trimmed.is_empty() && trimmed != "all" {
            facets.push(vec![format!("categories:{}", trimmed)]);
        }
    }

    // OR-groups: any of the listed categories / game versions
    let any_categories: Vec<String> = categories
        .unwrap_or_default()
        .into_iter()
        .map(|c| c.trim().to_lowercase())
        .filter(|c| !c.is_empty() && c != "all")
        .map(|c| format!("categories:{}", c))
        .collect();
    if !any_categories.is_empty() {
        facets.push(any_categories);
    }
    let any_versions: Vec<String> = game_versions
        .unwrap_or_default()
        .into_iter()
        .map(|v| v.trim().to_string())
        .filter(|v| !v.is_empty() && v != "all")
        .map(|v| format!("versions:{}", v))
        .collect();
    if !any_versions.is_empty() {
        facets.push(any_versions);
    }

    let index = match sort.as_deref() {
        Some("downloads") => "downloads",
        Some("updated") => "updated",
        Some("newest") => "newest",
        Some("follows") => "follows",
        _ => "relevance",
    };

    let facets_json = serde_json::to_string(&facets).map_err(|e| e.to_string())?;
    let limit_str = limit.unwrap_or(20).min(100).to_string();
    let offset_str = offset.unwrap_or(0).to_string();

    let resp = client
        .get(format!("{}/search", MODRINTH_API))
        .query(&[
            ("query", query.as_str()),
            ("facets", facets_json.as_str()),
            ("index", index),
            ("limit", limit_str.as_str()),
            ("offset", offset_str.as_str()),
        ])
        .send()
        .await
        .map_err(|e| format!("Modrinth search failed: {}", e))?;

    if !resp.status().is_success() {
        return Err(format!("Modrinth API returned HTTP {}", resp.status()));
    }

    let parsed: ModrinthSearchResponse = resp
        .json()
        .await
        .map_err(|e| format!("Failed to parse Modrinth search results: {}", e))?;

    Ok(ModrinthSearchResult {
        hits: parsed.hits,
        total_hits: parsed.total_hits,
    })
}

#[tauri::command]
pub async fn install_modrinth_project(
    app: AppHandle,
    project_id: String,
    project_type: Option<String>,
    profile_id: Option<String>,
) -> Result<String, String> {
    let profile = resolve_profile(profile_id)?;
    let client = build_http_client()?;
    let p_type = project_type.unwrap_or_else(|| "mod".to_string());
    install_project_internal(&app, &client, &project_id, &profile, &p_type).await
}

fn compute_file_sha1(path: &Path) -> Result<String, String> {
    let mut file = File::open(path).map_err(|e| format!("Unable to open {:?}: {}", path, e))?;
    let mut hasher = Sha1::new();
    let mut buf = [0u8; 65536];
    loop {
        let n = file.read(&mut buf).map_err(|e| format!("Failed to read {:?}: {}", path, e))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    let digest = hasher.finalize();
    Ok(digest.iter().map(|b| format!("{:02x}", b)).collect())
}

const EMBEDDED_CLIENT_JAR_26_3: &[u8] = include_bytes!("../embedded/magnetic-reworked-26.3.jar");
const EMBEDDED_CLIENT_JAR_26_1_2: &[u8] = include_bytes!("../embedded/magnetic-reworked-26.1.2.jar");

fn embedded_client_for_mc(mc_version: &str) -> (&'static [u8], &'static str) {
    if mc_version.trim() == "26.1.2" {
        (EMBEDDED_CLIENT_JAR_26_1_2, "magnetic-reworked-26.1.2.jar")
    } else {
        (EMBEDDED_CLIENT_JAR_26_3, "magnetic-reworked-26.3.jar")
    }
}

fn compute_bytes_sha256(bytes: &[u8]) -> [u8; 32] {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hasher.finalize().into()
}

fn compute_file_sha256(path: &Path) -> Result<[u8; 32], String> {
    let mut file = File::open(path).map_err(|e| e.to_string())?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 16384];
    loop {
        let n = file.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hasher.finalize().into())
}

const CAS_MIN_HARDLINK_BYTES: u64 = 64 * 1024;

fn bytes_sha256_hex(bytes: &[u8]) -> String {
    let digest = compute_bytes_sha256(bytes);
    digest.iter().map(|b| format!("{:02x}", b)).collect()
}

fn file_sha256_hex(path: &Path) -> Result<String, String> {
    let digest = compute_file_sha256(path)?;
    Ok(digest.iter().map(|b| format!("{:02x}", b)).collect())
}

fn cas_object_path(sha256_hex: &str) -> Result<PathBuf, String> {
    if sha256_hex.len() < 2 {
        return Err("Invalid CAS hash".to_string());
    }
    Ok(base_dir()?
        .join("objects")
        .join(&sha256_hex[..2])
        .join(sha256_hex))
}

fn link_or_copy_file(cas_path: &Path, dest: &Path) -> Result<(), String> {
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    if dest.exists() {
        let _ = fs::remove_file(dest);
    }
    if fs::hard_link(cas_path, dest).is_ok() {
        return Ok(());
    }
    let tmp = dest.with_extension("cas.tmp");
    fs::copy(cas_path, &tmp).map_err(|e| format!("Failed copying CAS object {:?}: {}", cas_path, e))?;
    fs::rename(&tmp, dest).map_err(|e| format!("Failed renaming {:?} -> {:?}: {}", tmp, dest, e))?;
    Ok(())
}

fn cas_dedup_bytes(bytes: &[u8], dest: &Path) -> Result<(), String> {
    if (bytes.len() as u64) < CAS_MIN_HARDLINK_BYTES {
        let tmp = dest.with_extension("tmp");
        fs::write(&tmp, bytes).map_err(|e| e.to_string())?;
        fs::rename(&tmp, dest).map_err(|e| e.to_string())?;
        return Ok(());
    }
    let hex = bytes_sha256_hex(bytes);
    let cas_path = cas_object_path(&hex)?;
    if !cas_path.is_file() {
        if let Some(parent) = cas_path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let tmp = cas_path.with_extension("tmp");
        fs::write(&tmp, bytes).map_err(|e| format!("Failed writing CAS object {:?}: {}", tmp, e))?;
        if fs::rename(&tmp, &cas_path).is_err() && !cas_path.is_file() {
            let _ = fs::remove_file(&tmp);
            return Err(format!("Failed storing CAS object {:?}", cas_path));
        }
        let _ = fs::remove_file(&tmp);
    }
    link_or_copy_file(&cas_path, dest)
}

fn cas_adopt_downloaded_file(path: &Path) -> Result<(), String> {
    let meta = fs::metadata(path).map_err(|e| e.to_string())?;
    if !meta.is_file() || meta.len() < CAS_MIN_HARDLINK_BYTES {
        return Ok(());
    }
    let hex = file_sha256_hex(path)?;
    let cas_path = cas_object_path(&hex)?;
    if !cas_path.is_file() {
        if let Some(parent) = cas_path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let tmp = cas_path.with_extension("tmp");
        fs::copy(path, &tmp).map_err(|e| e.to_string())?;
        if fs::rename(&tmp, &cas_path).is_err() && !cas_path.is_file() {
            let _ = fs::remove_file(&tmp);
            return Ok(());
        }
        let _ = fs::remove_file(&tmp);
    }
    let tmp_link = path.with_extension("link.tmp");
    if fs::hard_link(&cas_path, &tmp_link).is_ok() {
        let _ = fs::rename(&tmp_link, path);
    }
    Ok(())
}

pub(crate) fn cas_dedup_copy(src: &Path, dest: &Path) -> Result<(), String> {
    let meta = fs::metadata(src).map_err(|e| e.to_string())?;
    if !meta.is_file() || meta.len() < CAS_MIN_HARDLINK_BYTES {
        fs::copy(src, dest).map_err(|e| e.to_string())?;
        return Ok(());
    }
    let hex = file_sha256_hex(src)?;
    let cas_path = cas_object_path(&hex)?;
    if !cas_path.is_file() {
        if let Some(parent) = cas_path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let tmp = cas_path.with_extension("tmp");
        fs::copy(src, &tmp).map_err(|e| e.to_string())?;
        if fs::rename(&tmp, &cas_path).is_err() && !cas_path.is_file() {
            let _ = fs::remove_file(&tmp);
        } else {
            let _ = fs::remove_file(&tmp);
        }
    }
    link_or_copy_file(&cas_path, dest)
}

pub fn sync_embedded_client_to_mods_dir_for_mc(mods_dir: &Path, mc_version: &str) -> Result<bool, String> {
    fs::create_dir_all(mods_dir).map_err(|e| format!("Failed to create mods directory: {}", e))?;
    let (embedded_bytes, target_filename) = embedded_client_for_mc(mc_version);
    let dest_jar = mods_dir.join(target_filename);
    let embedded_hash = compute_bytes_sha256(embedded_bytes);

    let needs_write = if dest_jar.is_file() {
        match compute_file_sha256(&dest_jar) {
            Ok(existing_hash) => existing_hash != embedded_hash,
            Err(_) => true,
        }
    } else {
        true
    };

    if needs_write {
        cas_dedup_bytes(embedded_bytes, &dest_jar)?;
    }

    // Remove stale magnetic-reworked*.jar duplicates so Fabric Loader doesn't collide
    let target_lower = target_filename.to_lowercase();
    if let Ok(entries) = fs::read_dir(mods_dir) {
        for entry in entries.flatten() {
            let fname = entry.file_name().to_string_lossy().to_string();
            let lower = fname.to_lowercase();
            if lower != target_lower
                && lower.contains("magnetic-reworked")
                && lower.ends_with(".jar")
            {
                let _ = fs::remove_file(entry.path());
            }
        }
    }

    Ok(true)
}

pub fn ensure_default_profile_client_synced() -> Result<bool, String> {
    let profiles_root = crate::config::profiles_dir()?;
    let default_mods_dir = profiles_root
        .join(crate::config::DEFAULT_PROFILE_ID)
        .join("mods");
    sync_embedded_client_to_mods_dir_for_mc(&default_mods_dir, crate::config::DEFAULT_MC_VERSION)?;

    let mods_26_3_dir = profiles_root
        .join(crate::config::PROFILE_26_3_ID)
        .join("mods");
    sync_embedded_client_to_mods_dir_for_mc(&mods_26_3_dir, "26.3")?;
    Ok(true)
}

fn resolve_bundled_magnetic_jar(app: &AppHandle, profile: &Profile) -> Option<PathBuf> {
    let versioned_name = format!("magnetic-reworked-{}.jar", profile.mc_version.trim());
    let versioned_res = format!("resources/{}", versioned_name);

    if let Ok(resource_path) = app
        .path()
        .resolve(&versioned_res, BaseDirectory::Resource)
    {
        if resource_path.is_file() {
            return Some(resource_path);
        }
    }

    let dev_versioned = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("resources")
        .join(&versioned_name);
    if dev_versioned.is_file() {
        return Some(dev_versioned);
    }

    if profile.mc_version.trim() != "26.1.2" {
        if let Ok(resource_path) = app
            .path()
            .resolve("resources/magnetic-reworked.jar", BaseDirectory::Resource)
        {
            if resource_path.is_file() {
                return Some(resource_path);
            }
        }

        let dev_resource = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("resources")
            .join("magnetic-reworked.jar");
        if dev_resource.is_file() {
            return Some(dev_resource);
        }
    }

    if let (Ok(root), Ok(v_dir)) = (base_dir(), versions_dir()) {
        let mut candidates = vec![
            root.join(&versioned_name),
            v_dir.join(&versioned_name),
        ];
        if let Some(custom) = profile.custom_client_jar.as_ref() {
            candidates.insert(0, root.join(custom));
        }
        if profile.mc_version.trim() != "26.1.2" {
            candidates.push(root.join("magnetic-reworked.jar"));
        }
        for src in candidates {
            if src.is_file() {
                return Some(src);
            }
        }
    }

    None
}

/// Ensures the embedded Magnetic Reworked client .jar is synced into the profile's mods/ folder
/// whenever its SHA-256 differs from the binary-embedded client.
pub fn prepare_instance(app: &AppHandle, profile: &Profile) -> Result<bool, String> {
    if !profile.is_default && profile.custom_client_jar.is_none() {
        return Ok(false);
    }

    let legacy_mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    let mods_dir = if is_split_26_1_2_profile(profile) {
        // Remove stale magnetic-reworked*.jar from legacy mods/ so -Dfabric.addMods common/ never collides
        if let Ok(entries) = fs::read_dir(&legacy_mods_dir) {
            for entry in entries.flatten() {
                let lower = entry.file_name().to_string_lossy().to_lowercase();
                if lower.contains("magnetic-reworked") && lower.ends_with(".jar") {
                    let _ = fs::remove_file(entry.path());
                }
            }
        }
        split_common_dir(profile)
    } else {
        legacy_mods_dir
    };

    if profile.custom_client_jar.is_none() {
        return sync_embedded_client_to_mods_dir_for_mc(&mods_dir, &profile.mc_version);
    }

    fs::create_dir_all(&mods_dir).map_err(|e| format!("Failed to create mods directory: {}", e))?;
    let (_, target_filename) = embedded_client_for_mc(&profile.mc_version);
    let dest_jar = mods_dir.join(target_filename);

    if let Some(src_jar) = resolve_bundled_magnetic_jar(app, profile) {
        let src_sha1 = compute_file_sha1(&src_jar)?;
        let needs_copy = if dest_jar.is_file() {
            match compute_file_sha1(&dest_jar) {
                Ok(dest_sha1) => dest_sha1 != src_sha1,
                Err(_) => true,
            }
        } else {
            true
        };

        if needs_copy {
            fs::copy(&src_jar, &dest_jar).map_err(|e| {
                format!(
                    "Failed to copy bundled client from {:?} to {:?}: {}",
                    src_jar, dest_jar, e
                )
            })?;
        }

        // Remove stale magnetic-reworked*.jar duplicates so Fabric Loader doesn't collide
        let target_lower = target_filename.to_lowercase();
        if let Ok(entries) = fs::read_dir(&mods_dir) {
            for entry in entries.flatten() {
                let fname = entry.file_name().to_string_lossy().to_string();
                let lower = fname.to_lowercase();
                if lower != target_lower
                    && lower.contains("magnetic-reworked")
                    && lower.ends_with(".jar")
                {
                    let _ = fs::remove_file(entry.path());
                }
            }
        }
        return Ok(true);
    }

    sync_embedded_client_to_mods_dir_for_mc(&mods_dir, &profile.mc_version)
}

fn cleanup_legacy_managed_mods_in_dir(mods_dir: &Path) {
    const LEGACY_PREFIXES: &[&str] = &[
        "fabric-api",
        "sodium",
        "reeses-sodium",
        "reeses_sodium",
        "immediatelyfast",
        "lithium",
        "ferritecore",
        "ferrite-core",
        "entityculling",
        "moreculling",
        "dynamic-fps",
        "dynamic_fps",
        "badoptimizations",
        "iris",
        "modmenu",
        "krypton",
        "ixeris",
        "better-block-entities",
        "fastquit",
        "rrls",
        "noisium",
        "threadtweak",
        "modernfix",
        "moonrise",
        "c2me",
        "scalablelux",
        "vulkanmod",
        "zakoopt",
        "gnetum",
        "particle-core",
        "slipstream",
        "kerria",
        "magnetic-reworked",
    ];
    if let Ok(entries) = fs::read_dir(mods_dir) {
        for entry in entries.flatten() {
            let lower = entry.file_name().to_string_lossy().to_lowercase();
            if (lower.ends_with(".jar") || lower.ends_with(".jar.disabled"))
                && LEGACY_PREFIXES.iter().any(|p| lower.starts_with(p) || lower.contains(p))
            {
                let _ = fs::remove_file(entry.path());
            }
        }
    }
}

async fn sync_slugs_into_dir(
    app: &AppHandle,
    client: &Client,
    profile: &Profile,
    slugs: &[&str],
    dest_dir: &Path,
    blocked_mod_ids: &HashSet<String>,
    prefetched_versions: &HashMap<String, Vec<ModrinthVersion>>,
    installed: &mut Vec<String>,
    skipped: &mut Vec<String>,
    warnings: &mut Vec<String>,
    progress_offset: u64,
    progress_total: u64,
) {
    fs::create_dir_all(dest_dir).ok();
    let mut known_filenames = collect_existing_mod_filenames(dest_dir);
    let mut installed_mod_ids = collect_installed_fabric_mod_ids(dest_dir);
    let mut visited_projects = HashSet::new();
    let mut visited_versions = HashSet::new();

    for (idx, slug) in slugs.iter().enumerate() {
        if is_slug_already_present(&known_filenames, slug) {
            skipped.push((*slug).to_string());
            continue;
        }
        emit_progress(
            app,
            "optimization",
            &format!("Syncing {}: {} ({}/{})", dest_dir.file_name().and_then(|n| n.to_str()).unwrap_or("mods"), slug, progress_offset + idx as u64 + 1, progress_total),
            progress_offset + idx as u64,
            progress_total,
        );
        match install_project_recursive(
            app,
            client,
            slug,
            profile,
            "mod",
            true,
            Some(dest_dir),
            &mut visited_projects,
            &mut visited_versions,
            &mut known_filenames,
            &mut installed_mod_ids,
            blocked_mod_ids,
            prefetched_versions,
        )
        .await
        {
            Ok(files) => installed.extend(files),
            Err(err) => {
                let warn_msg = format!(
                    "Skipped optional mod '{}' for MC {}: {}",
                    slug, profile.mc_version, err
                );
                let _ = app.emit("game-log", format!("[Modrinth][WARN] {}", warn_msg));
                warnings.push(warn_msg);
            }
        }
    }
}

#[tauri::command]
pub async fn sync_default_optimization_mods(
    app: AppHandle,
    profile_id: Option<String>,
) -> Result<SyncOptimizationReport, String> {
    let profile = resolve_profile(profile_id)?;
    let is_split = is_split_26_1_2_profile(&profile);
    let legacy_mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    fs::create_dir_all(&legacy_mods_dir).map_err(|e| e.to_string())?;

    if is_split {
        cleanup_legacy_managed_mods_in_dir(&legacy_mods_dir);
        let common_dir = split_common_dir(&profile);
        let opengl_dir = split_backend_dir(&profile, "opengl");
        let vulkan_dir = split_backend_dir(&profile, "vulkan");
        fs::create_dir_all(&common_dir).map_err(|e| e.to_string())?;
        fs::create_dir_all(&opengl_dir).map_err(|e| e.to_string())?;
        fs::create_dir_all(&vulkan_dir).map_err(|e| e.to_string())?;

        let magnetic_client_detected = prepare_instance(&app, &profile).unwrap_or(false);
        let client = build_http_client()?;
        let mut installed = Vec::new();
        let mut skipped = Vec::new();
        let mut warnings = Vec::new();

        let mut candidate_slugs: Vec<&str> = Vec::with_capacity(
            COMMON_MOD_SLUGS_26_1_2.len()
                + OPENGL_MOD_SLUGS_26_1_2.len()
                + VULKAN_MOD_SLUGS_26_1_2.len()
                + C2ME_FALLBACK_SLUGS.len()
                + 1,
        );
        candidate_slugs.push(MOONRISE_SLUG);
        candidate_slugs.extend_from_slice(COMMON_MOD_SLUGS_26_1_2);
        candidate_slugs.extend_from_slice(OPENGL_MOD_SLUGS_26_1_2);
        candidate_slugs.extend_from_slice(VULKAN_MOD_SLUGS_26_1_2);
        candidate_slugs.extend_from_slice(C2ME_FALLBACK_SLUGS);

        emit_progress(
            &app,
            "optimization",
            &format!("Querying Modrinth metadata for MC {} (OpenGL + Vulkan)...", profile.mc_version),
            0,
            100,
        );
        let _slug_to_id = batch_fetch_projects(&client, &candidate_slugs).await;

        let common_known = collect_existing_mod_filenames(&common_dir);
        let opengl_known = collect_existing_mod_filenames(&opengl_dir);
        let vulkan_known = collect_existing_mod_filenames(&vulkan_dir);

        let sem = Arc::new(Semaphore::new(6));
        let mut prefetch_handles = Vec::new();
        for &slug in &candidate_slugs {
            if is_slug_already_present(&common_known, slug)
                || is_slug_already_present(&opengl_known, slug)
                || is_slug_already_present(&vulkan_known, slug)
            {
                continue;
            }
            let permit_sem = Arc::clone(&sem);
            let c = client.clone();
            let prof = profile.clone();
            let s = slug.to_string();
            prefetch_handles.push(tokio::spawn(async move {
                let _permit = permit_sem.acquire_owned().await.ok()?;
                let vers = fetch_compatible_versions(&c, &s, &prof, "mod", true).await.ok()?;
                Some((s, vers))
            }));
        }

        let mut prefetched_versions: HashMap<String, Vec<ModrinthVersion>> = HashMap::new();
        for handle in prefetch_handles {
            if let Ok(Some((s, vers))) = handle.await {
                prefetched_versions.insert(s, vers);
            }
        }

        // 1. Common chunk/lighting engine (Moonrise preferred)
        let mut blocked_common: HashSet<String> = HashSet::new();
        let mut common_known_mut = common_known;
        let mut common_mod_ids = collect_installed_fabric_mod_ids(&common_dir);
        let mut visited_projects = HashSet::new();
        let mut visited_versions = HashSet::new();
        let active_engine = if is_slug_already_present(&common_known_mut, MOONRISE_SLUG) {
            skipped.push(MOONRISE_SLUG.to_string());
            ChunkEngine::Moonrise
        } else if prefetched_versions.contains_key(MOONRISE_SLUG) {
            match install_project_recursive(
                &app,
                &client,
                MOONRISE_SLUG,
                &profile,
                "mod",
                true,
                Some(&common_dir),
                &mut visited_projects,
                &mut visited_versions,
                &mut common_known_mut,
                &mut common_mod_ids,
                &blocked_common,
                &prefetched_versions,
            )
            .await
            {
                Ok(files) => {
                    installed.extend(files);
                    ChunkEngine::Moonrise
                }
                Err(err) => {
                    warnings.push(format!("Moonrise fallback triggered: {}", err));
                    ChunkEngine::C2meFallback
                }
            }
        } else {
            ChunkEngine::C2meFallback
        };

        if active_engine == ChunkEngine::Moonrise {
            for conflict in MOONRISE_CONFLICT_SLUGS {
                blocked_common.insert((*conflict).to_string());
            }
        }

        let mut common_slugs: Vec<&str> = Vec::new();
        if active_engine == ChunkEngine::C2meFallback {
            common_slugs.extend_from_slice(C2ME_FALLBACK_SLUGS);
        }
        common_slugs.extend_from_slice(COMMON_MOD_SLUGS_26_1_2);

        let total = (common_slugs.len() + OPENGL_MOD_SLUGS_26_1_2.len() + VULKAN_MOD_SLUGS_26_1_2.len()) as u64;
        sync_slugs_into_dir(
            &app, &client, &profile, &common_slugs, &common_dir, &blocked_common,
            &prefetched_versions, &mut installed, &mut skipped, &mut warnings, 0, total,
        ).await;
        sync_slugs_into_dir(
            &app, &client, &profile, OPENGL_MOD_SLUGS_26_1_2, &opengl_dir, &blocked_common,
            &prefetched_versions, &mut installed, &mut skipped, &mut warnings, common_slugs.len() as u64, total,
        ).await;
        sync_slugs_into_dir(
            &app, &client, &profile, VULKAN_MOD_SLUGS_26_1_2, &vulkan_dir, &blocked_common,
            &prefetched_versions, &mut installed, &mut skipped, &mut warnings,
            (common_slugs.len() + OPENGL_MOD_SLUGS_26_1_2.len()) as u64, total,
        ).await;

        let marker = split_mods_root(&profile).join(".magnetic-optimization-synced");
        let _ = fs::write(
            &marker,
            format!("synced_for={}\n{}\n", profile.mc_version, OPTIMIZATION_PACK_VERSION),
        );
        emit_progress(&app, "optimization", "Optimization pack ready (OpenGL + Vulkan)", total, total);
        return Ok(SyncOptimizationReport {
            installed,
            skipped,
            warnings,
            magnetic_client_detected,
        });
    }

    let mods_dir = legacy_mods_dir;

    // Remove any leftover conflicting UI/CrashPatch framework jars if present
    if let Ok(entries) = fs::read_dir(&mods_dir) {
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().to_string();
            if is_blocked_mod_identifier(&name) {
                let _ = fs::remove_file(entry.path());
            }
        }
    }

    let magnetic_client_detected = prepare_instance(&app, &profile).unwrap_or(false);

    let mut known_filenames = collect_existing_mod_filenames(&mods_dir);
    let mut installed_mod_ids = collect_installed_fabric_mod_ids(&mods_dir);
    let mut visited_projects = HashSet::new();
    let mut visited_versions = HashSet::new();

    let client = build_http_client()?;
    let mut installed = Vec::new();
    let mut skipped = Vec::new();
    let mut warnings = Vec::new();

    // Build layered mod list: Core + Optional (with modernfix-mvus for >=1.21.5/26.x, modernfix for older)
    let mut candidate_slugs: Vec<&str> = Vec::with_capacity(
        CORE_MOD_SLUGS.len() + OPTIONAL_MOD_SLUGS.len() + C2ME_FALLBACK_SLUGS.len() + 2,
    );
    candidate_slugs.push(MOONRISE_SLUG);
    candidate_slugs.extend_from_slice(CORE_MOD_SLUGS);
    candidate_slugs.extend_from_slice(OPTIONAL_MOD_SLUGS);
    if is_mc_1_21_5_or_newer(&profile.mc_version) {
        candidate_slugs.push("modernfix-mvus");
    } else {
        candidate_slugs.push("modernfix");
    }
    candidate_slugs.extend_from_slice(C2ME_FALLBACK_SLUGS);

    // Batch-prefetch Modrinth project metadata & version lists concurrently
    emit_progress(
        &app,
        "optimization",
        &format!("Querying Modrinth metadata for MC {}...", profile.mc_version),
        0,
        100,
    );
    let _slug_to_id = batch_fetch_projects(&client, &candidate_slugs).await;

    let sem = Arc::new(Semaphore::new(6));
    let mut prefetch_handles = Vec::new();
    for &slug in &candidate_slugs {
        if is_slug_already_present(&known_filenames, slug) {
            continue;
        }
        let permit_sem = Arc::clone(&sem);
        let c = client.clone();
        let prof = profile.clone();
        let s = slug.to_string();
        prefetch_handles.push(tokio::spawn(async move {
            let _permit = permit_sem.acquire_owned().await.ok()?;
            let vers = fetch_compatible_versions(&c, &s, &prof, "mod", true).await.ok()?;
            Some((s, vers))
        }));
    }

    let mut prefetched_versions: HashMap<String, Vec<ModrinthVersion>> = HashMap::new();
    for handle in prefetch_handles {
        if let Ok(Some((s, vers))) = handle.await {
            prefetched_versions.insert(s, vers);
        }
    }

    // 1. Resolve Chunk & Lighting Engine: Moonrise (with integrated Starlight) preferred; fallback C2ME + ScalableLux
    let mut blocked_mod_ids: HashSet<String> = HashSet::new();
    let moonrise_present = is_slug_already_present(&known_filenames, MOONRISE_SLUG);
    let active_engine = if moonrise_present {
        skipped.push(MOONRISE_SLUG.to_string());
        ChunkEngine::Moonrise
    } else if prefetched_versions.contains_key(MOONRISE_SLUG) {
        match install_project_recursive(
            &app,
            &client,
            MOONRISE_SLUG,
            &profile,
            "mod",
            true,
            None,
            &mut visited_projects,
            &mut visited_versions,
            &mut known_filenames,
            &mut installed_mod_ids,
            &blocked_mod_ids,
            &prefetched_versions,
        )
        .await
        {
            Ok(files) => {
                installed.extend(files);
                ChunkEngine::Moonrise
            }
            Err(err) => {
                warnings.push(format!("Moonrise fallback triggered: {}", err));
                ChunkEngine::C2meFallback
            }
        }
    } else {
        ChunkEngine::C2meFallback
    };

    if active_engine == ChunkEngine::Moonrise {
        for conflict in MOONRISE_CONFLICT_SLUGS {
            blocked_mod_ids.insert((*conflict).to_string());
        }
        // Clean out conflicting chunk/light/crash jars (c2me, scalablelux, starlight, notenoughcrashes)
        if let Ok(entries) = fs::read_dir(&mods_dir) {
            for entry in entries.flatten() {
                let name = entry.file_name().to_string_lossy().to_string();
                if is_moonrise_conflict_filename(&name) {
                    let _ = fs::remove_file(entry.path());
                    known_filenames.remove(&name.to_lowercase());
                }
            }
        }
        installed_mod_ids = collect_installed_fabric_mod_ids(&mods_dir);
    }

    // 2. Build final ordered install queue
    let mut install_slugs: Vec<&str> = Vec::new();
    install_slugs.extend_from_slice(CORE_MOD_SLUGS);
    if active_engine == ChunkEngine::C2meFallback {
        install_slugs.extend_from_slice(C2ME_FALLBACK_SLUGS);
    }
    install_slugs.extend_from_slice(OPTIONAL_MOD_SLUGS);
    if is_mc_1_21_5_or_newer(&profile.mc_version) {
        install_slugs.push("modernfix-mvus");
    } else {
        install_slugs.push("modernfix");
    }

    let total = install_slugs.len() as u64;
    for (idx, slug) in install_slugs.iter().enumerate() {
        if is_slug_already_present(&known_filenames, slug) {
            skipped.push((*slug).to_string());
            continue;
        }

        emit_progress(
            &app,
            "optimization",
            &format!("Syncing optimization mod pack: {} ({}/{})", slug, idx + 1, total),
            idx as u64,
            total,
        );

        match install_project_recursive(
            &app,
            &client,
            slug,
            &profile,
            "mod",
            true,
            None,
            &mut visited_projects,
            &mut visited_versions,
            &mut known_filenames,
            &mut installed_mod_ids,
            &blocked_mod_ids,
            &prefetched_versions,
        )
        .await
        {
            Ok(files) => installed.extend(files),
            Err(err) => {
                let warn_msg = format!(
                    "Skipped optional mod '{}' for MC {}: {}",
                    slug, profile.mc_version, err
                );
                let _ = app.emit("game-log", format!("[Modrinth][WARN] {}", warn_msg));
                warnings.push(warn_msg);
            }
        }
    }

    let marker = mods_dir.join(".magnetic-optimization-synced");
    let _ = fs::write(
        &marker,
        format!("synced_for={}\n{}\n", profile.mc_version, OPTIMIZATION_PACK_VERSION),
    );

    emit_progress(
        &app,
        "optimization",
        "Optimization pack ready",
        total,
        total,
    );

    Ok(SyncOptimizationReport {
        installed,
        skipped,
        warnings,
        magnetic_client_detected,
    })
}

fn clean_mod_display_name(file_name: &str) -> String {
    file_name
        .trim_end_matches(".disabled")
        .trim_end_matches(".jar")
        .to_string()
}

fn list_mods_in_dir(mods_dir: &Path) -> Result<Vec<InstalledMod>, String> {
    if !mods_dir.exists() {
        fs::create_dir_all(mods_dir).map_err(|e| e.to_string())?;
    }

    let mut mods = Vec::new();
    for entry in fs::read_dir(mods_dir).map_err(|e| e.to_string())?.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let file_name = entry.file_name().to_string_lossy().to_string();
        let enabled = if file_name.ends_with(".jar") {
            true
        } else if file_name.ends_with(".jar.disabled") {
            false
        } else {
            continue;
        };

        let meta = entry.metadata().ok();
        let size_bytes = meta.as_ref().map(|m| m.len()).unwrap_or(0);
        let modified_at = meta
            .and_then(|m| m.modified().ok())
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_secs())
            .unwrap_or(0);

        let is_magnetic_core = file_name.to_lowercase().contains("magnetic-reworked");

        mods.push(InstalledMod {
            display_name: clean_mod_display_name(&file_name),
            file_name,
            enabled,
            size_bytes,
            modified_at,
            is_magnetic_core,
        });
    }

    mods.sort_by(|a, b| b.modified_at.cmp(&a.modified_at).then_with(|| a.display_name.cmp(&b.display_name)));
    Ok(mods)
}

pub(crate) fn list_mods_for_profile(profile: &Profile) -> Result<Vec<InstalledMod>, String> {
    if !is_split_26_1_2_profile(profile) {
        let mods_dir = PathBuf::from(&profile.game_dir).join("mods");
        return list_mods_in_dir(&mods_dir);
    }
    let mut combined = Vec::new();
    for dir in [
        split_common_dir(profile),
        split_backend_dir(profile, &profile.renderer_backend),
        PathBuf::from(&profile.game_dir).join("mods"),
    ] {
        if dir.exists() {
            combined.extend(list_mods_in_dir(&dir)?);
        }
    }
    combined.sort_by(|a, b| b.modified_at.cmp(&a.modified_at).then_with(|| a.display_name.cmp(&b.display_name)));
    Ok(combined)
}

pub(crate) fn find_mod_path_for_profile(profile: &Profile, safe_name: &str) -> Option<PathBuf> {
    let candidates = if is_split_26_1_2_profile(profile) {
        vec![
            split_common_dir(profile).join(safe_name),
            split_backend_dir(profile, &profile.renderer_backend).join(safe_name),
            PathBuf::from(&profile.game_dir).join("mods").join(safe_name),
        ]
    } else {
        vec![PathBuf::from(&profile.game_dir).join("mods").join(safe_name)]
    };
    candidates.into_iter().find(|p| p.exists())
}

#[tauri::command]
pub async fn get_installed_mods(profile_id: Option<String>) -> Result<Vec<InstalledMod>, String> {
    let profile = resolve_profile(profile_id)?;
    list_mods_for_profile(&profile)
}

#[tauri::command]
pub async fn toggle_mod(
    profile_id: Option<String>,
    file_name: String,
) -> Result<Vec<InstalledMod>, String> {
    let safe_name = sanitize_filename(&file_name)?;
    let profile = resolve_profile(profile_id)?;
    let src = find_mod_path_for_profile(&profile, &safe_name)
        .ok_or_else(|| format!("File '{}' not found", safe_name))?;

    let new_name = if safe_name.ends_with(".jar.disabled") {
        safe_name.trim_end_matches(".disabled").to_string()
    } else if safe_name.ends_with(".jar") {
        format!("{}.disabled", safe_name)
    } else {
        return Err("Only .jar and .jar.disabled files are supported".to_string());
    };

    let dst = src.parent().unwrap_or_else(|| Path::new(".")).join(new_name);
    fs::rename(&src, &dst).map_err(|e| format!("Failed to toggle mod state: {}", e))?;
    list_mods_for_profile(&profile)
}

#[tauri::command]
pub async fn delete_installed_mod(
    profile_id: Option<String>,
    file_name: String,
) -> Result<Vec<InstalledMod>, String> {
    let safe_name = sanitize_filename(&file_name)?;
    let profile = resolve_profile(profile_id)?;
    if let Some(target) = find_mod_path_for_profile(&profile, &safe_name) {
        fs::remove_file(&target).map_err(|e| format!("Failed to delete file: {}", e))?;
    }
    list_mods_for_profile(&profile)
}

#[tauri::command]
pub async fn save_profile_snapshot(
    source_profile_id: String,
    new_name: String,
) -> Result<Profile, String> {
    let source = resolve_profile(Some(source_profile_id))?;
    let created = crate::config::create_profile(
        new_name,
        source.mc_version.clone(),
        source.loader.clone(),
    )
    .await?;

    let src_mods = PathBuf::from(&source.game_dir).join("mods");
    let dst_mods = PathBuf::from(&created.game_dir).join("mods");
    fs::create_dir_all(&dst_mods).map_err(|e| e.to_string())?;

    if src_mods.exists() {
        for entry in fs::read_dir(&src_mods).map_err(|e| e.to_string())?.flatten() {
            let path = entry.path();
            if path.is_file() {
                if let Some(fname) = path.file_name().and_then(|n| n.to_str()) {
                    if fname.ends_with(".jar") || fname.ends_with(".jar.disabled") {
                        let _ = cas_dedup_copy(&path, &dst_mods.join(fname));
                    }
                }
            }
        }
    }

    Ok(created)
}
