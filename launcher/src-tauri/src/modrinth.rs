use crate::config::{
    base_dir, get_active_profile_sync, load_profiles_sync, versions_dir, Profile,
};
use crate::installer::{build_http_client, download_file_verified, emit_progress};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use sha1::{Digest, Sha1};
use sha2::Sha256;
use std::collections::HashSet;
use std::fs::{self, File};
use std::future::Future;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::pin::Pin;
use std::time::UNIX_EPOCH;
use tauri::path::BaseDirectory;
use tauri::{AppHandle, Emitter, Manager};

const MODRINTH_API: &str = "https://api.modrinth.com/v2";

pub const OPTIMIZATION_PACK_VERSION: &str = "pack_version=3";

pub const DEFAULT_OPTIMIZATION_SLUGS: &[&str] = &[
    "sodium",
    "lithium",
    "ferrite-core",
    "immediatelyfast",
    "entityculling",
    "moreculling",
    "c2me-fabric",
    "modernfix",
    "noisium",
    "badoptimizations",
    "threadtweak",
    "sodium-extra",
    "reeses-sodium-options",
    "dynamic-fps",
    "notenoughcrashes",
    "noxesium",
    "iris",
    "modmenu",
];

fn is_blocked_mod_identifier(value: &str) -> bool {
    let low = value.to_lowercase();
    low.contains("oneconfig")
        || low.contains("oneclient")
        || low.contains("polycompose")
        || low.contains("polyfrost")
        || low.contains("crashpatch")
        || low.contains("polyblur")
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

#[derive(Debug, Deserialize)]
struct ModrinthDependency {
    version_id: Option<String>,
    project_id: Option<String>,
    #[serde(default)]
    dependency_type: String,
}

#[derive(Debug, Deserialize)]
struct ModrinthVersion {
    id: String,
    project_id: Option<String>,
    version_number: String,
    game_versions: Vec<String>,
    loaders: Vec<String>,
    #[serde(default)]
    dependencies: Vec<ModrinthDependency>,
    files: Vec<ModrinthFile>,
}

#[derive(Debug, Deserialize)]
struct ModrinthFile {
    hashes: Option<ModrinthHashes>,
    url: String,
    filename: String,
    primary: bool,
}

#[derive(Debug, Deserialize)]
struct ModrinthHashes {
    sha1: Option<String>,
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

fn resolve_profile(profile_id: Option<String>) -> Result<Profile, String> {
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

fn sanitize_filename(name: &str) -> Result<&str, String> {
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
        _ => normalized.as_str(),
    };
    existing_files.iter().any(|fname| {
        let f_norm = fname.replace('-', "");
        (f_norm.contains(&normalized) || f_norm.contains(short_alias))
            && (fname.ends_with(".jar") || fname.ends_with(".jar.disabled"))
    })
}

async fn fetch_compatible_version(
    client: &Client,
    project_id: &str,
    profile: &Profile,
    project_type: &str,
    strict_mc_version: bool,
) -> Result<ModrinthVersion, String> {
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

    versions
        .into_iter()
        .find(|v| !v.files.is_empty())
        .ok_or_else(|| {
            format!(
                "No compatible release for '{}' on {} ({})",
                project_id, profile.mc_version, profile.loader
            )
        })
}

async fn install_version_with_deps<'a>(
    app: &'a AppHandle,
    client: &'a Client,
    chosen: ModrinthVersion,
    project_label: &'a str,
    profile: &'a Profile,
    project_type: &'a str,
    strict_mc_version: bool,
    visited_projects: &'a mut HashSet<String>,
    visited_versions: &'a mut HashSet<String>,
    known_filenames: &'a mut HashSet<String>,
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

    let mut installed_names = Vec::new();
    let is_mod_like = project_type == "mod" || project_type == "modpack";

    // Resolve required dependencies first (e.g. fabric-api)
    if is_mod_like {
        for dep in &chosen.dependencies {
            if dep.dependency_type != "required" {
                continue;
            }
            if let Some(ref dep_pid) = dep.project_id {
                if visited_projects.contains(dep_pid) {
                    continue;
                }
                // Check known Fabric API project ID (P7dR8mSH) against already-installed files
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
                    visited_projects,
                    visited_versions,
                    known_filenames,
                )
                .await?;
                installed_names.extend(dep_files);
            } else if let Some(ref dep_vid) = dep.version_id {
                if visited_versions.contains(dep_vid) {
                    continue;
                }
                let ver_url = format!("{}/version/{}", MODRINTH_API, dep_vid);
                let dep_ver: ModrinthVersion = client
                    .get(&ver_url)
                    .send()
                    .await
                    .map_err(|e| format!("Failed to fetch dependency {}: {}", dep_vid, e))?
                    .json()
                    .await
                    .map_err(|e| format!("Failed to parse dependency {}: {}", dep_vid, e))?;

                if let Some(ref pid) = dep_ver.project_id {
                    if visited_projects.contains(pid) {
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
                    visited_projects,
                    visited_versions,
                    known_filenames,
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

    let subdir = target_subdir_for_type(project_type);
    let dest_dir = PathBuf::from(&profile.game_dir).join(subdir);
    fs::create_dir_all(&dest_dir).map_err(|e| e.to_string())?;
    let dest_path = dest_dir.join(&file.filename);

    emit_progress(
        app,
        "modrinth",
        &format!("Downloading {}...", file.filename),
        0,
        100,
    );

    let sha1 = file.hashes.as_ref().and_then(|h| h.sha1.as_deref());
    download_file_verified(client, &file.url, &dest_path, sha1).await?;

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
    visited_projects: &'a mut HashSet<String>,
    visited_versions: &'a mut HashSet<String>,
    known_filenames: &'a mut HashSet<String>,
) -> Pin<Box<dyn Future<Output = Result<Vec<String>, String>> + Send + 'a>> {
    Box::pin(async move {
        if is_blocked_mod_identifier(project_id) {
            return Ok(Vec::new());
        }
        if !visited_projects.insert(project_id.to_string()) {
            return Ok(Vec::new());
        }
        let chosen =
            fetch_compatible_version(client, project_id, profile, project_type, strict_mc_version)
                .await?;
        install_version_with_deps(
            app,
            client,
            chosen,
            project_id,
            profile,
            project_type,
            strict_mc_version,
            visited_projects,
            visited_versions,
            known_filenames,
        )
        .await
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

    let installed = install_project_recursive(
        app,
        client,
        project_id,
        profile,
        project_type,
        strict_mc_version,
        &mut visited_projects,
        &mut visited_versions,
        &mut known_filenames,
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

    let index = match sort.as_deref() {
        Some("downloads") => "downloads",
        Some("updated") => "updated",
        _ => "relevance",
    };

    let facets_json = serde_json::to_string(&facets).map_err(|e| e.to_string())?;
    let limit_str = limit.unwrap_or(20).to_string();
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
        let tmp_jar = mods_dir.join(format!(".{}.tmp", target_filename));
        fs::write(&tmp_jar, embedded_bytes)
            .map_err(|e| format!("Failed to write embedded client to {:?}: {}", tmp_jar, e))?;
        fs::rename(&tmp_jar, &dest_jar)
            .map_err(|e| format!("Failed to replace file {:?}: {}", dest_jar, e))?;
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

    let mods_dir = PathBuf::from(&profile.game_dir).join("mods");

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

#[tauri::command]
pub async fn sync_default_optimization_mods(
    app: AppHandle,
    profile_id: Option<String>,
) -> Result<SyncOptimizationReport, String> {
    let profile = resolve_profile(profile_id)?;
    let mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    fs::create_dir_all(&mods_dir).map_err(|e| e.to_string())?;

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
    let mut visited_projects = HashSet::new();
    let mut visited_versions = HashSet::new();

    let client = build_http_client()?;
    let mut installed = Vec::new();
    let mut skipped = Vec::new();
    let mut warnings = Vec::new();

    let total = DEFAULT_OPTIMIZATION_SLUGS.len() as u64;
    for (idx, slug) in DEFAULT_OPTIMIZATION_SLUGS.iter().enumerate() {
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
            &mut visited_projects,
            &mut visited_versions,
            &mut known_filenames,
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

#[tauri::command]
pub async fn get_installed_mods(profile_id: Option<String>) -> Result<Vec<InstalledMod>, String> {
    let profile = resolve_profile(profile_id)?;
    let mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    list_mods_in_dir(&mods_dir)
}

#[tauri::command]
pub async fn toggle_mod(
    profile_id: Option<String>,
    file_name: String,
) -> Result<Vec<InstalledMod>, String> {
    let safe_name = sanitize_filename(&file_name)?;
    let profile = resolve_profile(profile_id)?;
    let mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    let src = mods_dir.join(safe_name);

    if !src.exists() {
        return Err(format!("File '{}' not found", safe_name));
    }

    let new_name = if safe_name.ends_with(".jar.disabled") {
        safe_name.trim_end_matches(".disabled").to_string()
    } else if safe_name.ends_with(".jar") {
        format!("{}.disabled", safe_name)
    } else {
        return Err("Only .jar and .jar.disabled files are supported".to_string());
    };

    let dst = mods_dir.join(new_name);
    fs::rename(&src, &dst).map_err(|e| format!("Failed to toggle mod state: {}", e))?;
    list_mods_in_dir(&mods_dir)
}

#[tauri::command]
pub async fn delete_installed_mod(
    profile_id: Option<String>,
    file_name: String,
) -> Result<Vec<InstalledMod>, String> {
    let safe_name = sanitize_filename(&file_name)?;
    let profile = resolve_profile(profile_id)?;
    let mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    let target = mods_dir.join(safe_name);

    if target.exists() {
        fs::remove_file(&target).map_err(|e| format!("Failed to delete file: {}", e))?;
    }
    list_mods_in_dir(&mods_dir)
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
                        let _ = fs::copy(&path, dst_mods.join(fname));
                    }
                }
            }
        }
    }

    Ok(created)
}
