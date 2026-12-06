//! Instances hub: profile CRUD helpers, per-instance mod management and Modrinth `.mrpack` installs.

use crate::config::{
    base_dir, create_profile_record, load_profiles_sync, save_profiles_sync, Profile,
};
use crate::installer::{build_http_client, download_file_verified_hashes, emit_progress};
use crate::modrinth::{
    self, find_mod_path_for_profile, is_split_26_1_2_profile, list_mods_for_profile,
    resolve_profile, sanitize_filename, split_backend_dir, split_common_dir, split_mods_root,
    InstalledMod,
};
use futures_util::stream::{self, StreamExt};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Component, Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use tauri::AppHandle;

const MODRINTH_API: &str = "https://api.modrinth.com/v2";
const SUPPORTED_MAGNETIC_VERSIONS: &[&str] = &["26.1.2", "26.3"];
const MAX_ICON_BYTES: usize = 768 * 1024;
const PACK_DOWNLOAD_CONCURRENCY: usize = 8;

#[derive(Debug, Clone, Serialize)]
pub struct InstanceInfo {
    #[serde(flatten)]
    pub profile: Profile,
    pub mod_count: usize,
    pub enabled_mod_count: usize,
    pub has_magnetic: bool,
}

#[derive(Debug, Clone, Serialize)]
pub struct CreateInstanceResult {
    pub profile: Profile,
    pub warnings: Vec<String>,
}

fn has_magnetic(profile: &Profile) -> bool {
    profile.is_default || profile.custom_client_jar.is_some()
}

fn validate_icon(icon: Option<String>) -> Result<Option<String>, String> {
    let Some(icon) = icon.map(|i| i.trim().to_string()).filter(|i| !i.is_empty()) else {
        return Ok(None);
    };
    if icon.starts_with("preset:") || icon.starts_with("https://") {
        return Ok(Some(icon));
    }
    if icon.starts_with("data:image/") {
        if icon.len() > MAX_ICON_BYTES {
            return Err("Icon image is too large (max ~512 KB)".to_string());
        }
        return Ok(Some(icon));
    }
    Err("Unsupported icon format".to_string())
}

fn open_dir(path: &Path) -> Result<(), String> {
    fs::create_dir_all(path).map_err(|e| e.to_string())?;
    #[cfg(target_os = "linux")]
    let status = Command::new("xdg-open").arg(path).spawn();
    #[cfg(target_os = "macos")]
    let status = Command::new("open").arg(path).spawn();
    #[cfg(target_os = "windows")]
    let status = Command::new("explorer").arg(path).spawn();
    status.map(|_| ()).map_err(|e| format!("Failed to open folder: {}", e))
}

/// Rejects absolute paths and `..` so archive / index paths can never escape the instance dir.
fn safe_relative_path(raw: &str) -> Option<PathBuf> {
    let normalized = raw.replace('\\', "/");
    let path = Path::new(&normalized);
    let mut out = PathBuf::new();
    for comp in path.components() {
        match comp {
            Component::Normal(part) => out.push(part),
            Component::CurDir => {}
            _ => return None,
        }
    }
    if out.as_os_str().is_empty() {
        None
    } else {
        Some(out)
    }
}

// ==================== LIST / CREATE / DELETE ====================

#[tauri::command]
pub async fn list_instances() -> Result<Vec<InstanceInfo>, String> {
    tokio::task::spawn_blocking(|| {
        let profiles = load_profiles_sync()?;
        Ok(profiles
            .into_iter()
            .map(|p| {
                let mods = list_mods_for_profile(&p).unwrap_or_default();
                InstanceInfo {
                    mod_count: mods.len(),
                    enabled_mod_count: mods.iter().filter(|m| m.enabled).count(),
                    has_magnetic: has_magnetic(&p),
                    profile: p,
                }
            })
            .collect())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn create_instance(
    app: AppHandle,
    name: String,
    mc_version: String,
    icon: Option<String>,
    inject_client: bool,
    install_optimization: bool,
) -> Result<CreateInstanceResult, String> {
    let mc = mc_version.trim().to_string();
    if !SUPPORTED_MAGNETIC_VERSIONS.contains(&mc.as_str()) {
        return Err(format!("Unsupported Minecraft version '{}'", mc));
    }
    let icon = validate_icon(icon)?;
    let profile = create_profile_record(&name, &mc, "fabric", None, icon, inject_client, None)?;
    let mut warnings = Vec::new();

    if inject_client {
        emit_progress(&app, "instance", "Injecting Magnetic Client...", 0, 1);
        if let Err(e) = modrinth::prepare_instance(&app, &profile) {
            warnings.push(format!("Magnetic Client: {}", e));
        }
    }
    if install_optimization {
        match modrinth::sync_default_optimization_mods(app.clone(), Some(profile.id.clone())).await {
            Ok(report) => warnings.extend(report.warnings),
            Err(e) => warnings.push(format!("Optimization stack: {}", e)),
        }
    }
    emit_progress(&app, "instance", "Instance ready", 1, 1);
    Ok(CreateInstanceResult { profile, warnings })
}

#[tauri::command]
pub async fn delete_instance(profile_id: String) -> Result<Vec<Profile>, String> {
    crate::config::delete_profile(profile_id).await
}

#[tauri::command]
pub async fn update_instance_meta(
    profile_id: String,
    name: Option<String>,
    icon: Option<String>,
) -> Result<Profile, String> {
    let mut profiles = load_profiles_sync()?;
    let p = profiles
        .iter_mut()
        .find(|p| p.id == profile_id)
        .ok_or_else(|| "Profile not found".to_string())?;
    if let Some(n) = name.map(|n| n.trim().to_string()).filter(|n| !n.is_empty()) {
        p.name = n;
    }
    if icon.is_some() {
        p.icon = validate_icon(icon)?;
    }
    let updated = p.clone();
    save_profiles_sync(&profiles)?;
    Ok(updated)
}

// ==================== DUPLICATE ====================

const DUPLICATE_SKIP_DIRS: &[&str] = &["logs", "crash-reports", "natives", ".fabric", "debug"];

fn copy_tree(src: &Path, dst: &Path, top_level: bool) -> Result<(), String> {
    fs::create_dir_all(dst).map_err(|e| e.to_string())?;
    for entry in fs::read_dir(src).map_err(|e| e.to_string())?.flatten() {
        let name = entry.file_name();
        let name_str = name.to_string_lossy();
        if top_level && DUPLICATE_SKIP_DIRS.contains(&name_str.as_ref()) {
            continue;
        }
        let path = entry.path();
        let target = dst.join(&name);
        let ft = entry.file_type().map_err(|e| e.to_string())?;
        if ft.is_dir() {
            copy_tree(&path, &target, false)?;
        } else if ft.is_file() {
            let lower = name_str.to_lowercase();
            if lower.ends_with(".jar") || lower.ends_with(".jar.disabled") {
                modrinth::cas_dedup_copy(&path, &target)?;
            } else {
                fs::copy(&path, &target).map_err(|e| format!("Copy {:?} failed: {}", path, e))?;
            }
        }
    }
    Ok(())
}

#[tauri::command]
pub async fn duplicate_instance(profile_id: String, new_name: Option<String>) -> Result<Profile, String> {
    let source = resolve_profile(Some(profile_id))?;
    let name = new_name
        .map(|n| n.trim().to_string())
        .filter(|n| !n.is_empty())
        .unwrap_or_else(|| format!("{} (copy)", source.name));

    let created = create_profile_record(
        &name,
        &source.mc_version,
        &source.loader,
        source.loader_version.clone(),
        source.icon.clone(),
        has_magnetic(&source),
        None,
    )?;

    let src_dir = PathBuf::from(&source.game_dir);
    let dst_dir = PathBuf::from(&created.game_dir);
    let copy_result = tokio::task::spawn_blocking(move || {
        if src_dir.is_dir() {
            copy_tree(&src_dir, &dst_dir, true)
        } else {
            Ok(())
        }
    })
    .await
    .map_err(|e| e.to_string())?;
    if let Err(e) = copy_result {
        let _ = crate::config::delete_profile(created.id.clone()).await;
        return Err(e);
    }

    // Keep the renderer choice of the source
    let mut profiles = load_profiles_sync()?;
    let mut result = created.clone();
    if let Some(p) = profiles.iter_mut().find(|p| p.id == created.id) {
        p.renderer_backend = source.renderer_backend.clone();
        result = p.clone();
    }
    save_profiles_sync(&profiles)?;
    Ok(result)
}

// ==================== EXPORT (.mrpack snapshot) ====================

fn add_dir_to_zip<W: Write + std::io::Seek>(
    zip: &mut zip::ZipWriter<W>,
    dir: &Path,
    prefix: &str,
    filter: &dyn Fn(&str) -> bool,
) -> Result<usize, String> {
    let mut count = 0;
    if !dir.is_dir() {
        return Ok(0);
    }
    let options = zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
    for entry in fs::read_dir(dir).map_err(|e| e.to_string())?.flatten() {
        let path = entry.path();
        let name = entry.file_name().to_string_lossy().to_string();
        let zip_path = format!("{}/{}", prefix, name);
        if path.is_dir() {
            count += add_dir_to_zip(zip, &path, &zip_path, filter)?;
        } else if path.is_file() && filter(&name) {
            zip.start_file(&zip_path, options).map_err(|e| e.to_string())?;
            let mut buf = Vec::new();
            File::open(&path)
                .and_then(|mut f| f.read_to_end(&mut buf))
                .map_err(|e| e.to_string())?;
            zip.write_all(&buf).map_err(|e| e.to_string())?;
            count += 1;
        }
    }
    Ok(count)
}

#[tauri::command]
pub async fn export_instance_snapshot(profile_id: String) -> Result<String, String> {
    let profile = resolve_profile(Some(profile_id))?;
    tokio::task::spawn_blocking(move || {
        let exports = base_dir()?.join("exports");
        fs::create_dir_all(&exports).map_err(|e| e.to_string())?;
        let out_path = exports.join(format!("{}-{}.mrpack", profile.id, crate::config::unix_timestamp()));
        let file = File::create(&out_path).map_err(|e| e.to_string())?;
        let mut zip = zip::ZipWriter::new(file);

        let mut deps = serde_json::Map::new();
        deps.insert("minecraft".into(), serde_json::Value::String(profile.mc_version.clone()));
        if profile.loader == "fabric" {
            if let Some(v) = profile.loader_version.as_ref() {
                deps.insert("fabric-loader".into(), serde_json::Value::String(v.clone()));
            }
        }
        let index = serde_json::json!({
            "formatVersion": 1,
            "game": "minecraft",
            "versionId": format!("snapshot-{}", crate::config::unix_timestamp()),
            "name": profile.name,
            "summary": "Exported from Magnetic Launcher",
            "files": [],
            "dependencies": deps,
        });
        let options = zip::write::SimpleFileOptions::default();
        zip.start_file("modrinth.index.json", options).map_err(|e| e.to_string())?;
        zip.write_all(serde_json::to_string_pretty(&index).map_err(|e| e.to_string())?.as_bytes())
            .map_err(|e| e.to_string())?;

        let game_dir = PathBuf::from(&profile.game_dir);
        let enabled_jar = |n: &str| n.to_lowercase().ends_with(".jar");
        let any = |_: &str| true;
        add_dir_to_zip(&mut zip, &game_dir.join("mods"), "overrides/mods", &enabled_jar)?;
        if is_split_26_1_2_profile(&profile) {
            add_dir_to_zip(&mut zip, &split_common_dir(&profile), "overrides/mods", &enabled_jar)?;
            add_dir_to_zip(
                &mut zip,
                &split_backend_dir(&profile, &profile.renderer_backend),
                "overrides/mods",
                &enabled_jar,
            )?;
        }
        for sub in ["config", "resourcepacks", "shaderpacks"] {
            add_dir_to_zip(&mut zip, &game_dir.join(sub), &format!("overrides/{}", sub), &any)?;
        }
        let options_txt = game_dir.join("options.txt");
        if options_txt.is_file() {
            zip.start_file("overrides/options.txt", options).map_err(|e| e.to_string())?;
            let data = fs::read(&options_txt).map_err(|e| e.to_string())?;
            zip.write_all(&data).map_err(|e| e.to_string())?;
        }
        zip.finish().map_err(|e| e.to_string())?;
        Ok(out_path.to_string_lossy().to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn open_exports_folder() -> Result<(), String> {
    open_dir(&base_dir()?.join("exports"))
}

// ==================== MOD TOGGLE / FOLDER ====================

/// Sets a mod's enabled state explicitly by renaming `.jar` <-> `.jar.disabled` (idempotent).
#[tauri::command]
pub async fn toggle_mod_jar(
    profile_id: Option<String>,
    file_name: String,
    enabled: bool,
) -> Result<Vec<InstalledMod>, String> {
    let safe_name = sanitize_filename(&file_name)?.to_string();
    let profile = resolve_profile(profile_id)?;
    let src = find_mod_path_for_profile(&profile, &safe_name)
        .ok_or_else(|| format!("File '{}' not found", safe_name))?;
    let lower = safe_name.to_lowercase();
    if lower.contains("magnetic-reworked") && !enabled {
        return Err("The Magnetic Client core jar cannot be disabled here".to_string());
    }

    let currently_enabled = if lower.ends_with(".jar") {
        true
    } else if lower.ends_with(".jar.disabled") {
        false
    } else {
        return Err("Only .jar and .jar.disabled files are supported".to_string());
    };
    if currently_enabled != enabled {
        let new_name = if enabled {
            safe_name[..safe_name.len() - ".disabled".len()].to_string()
        } else {
            format!("{}.disabled", safe_name)
        };
        let dst = src.parent().unwrap_or_else(|| Path::new(".")).join(new_name);
        if dst.exists() {
            return Err("A file with the target name already exists".to_string());
        }
        fs::rename(&src, &dst).map_err(|e| format!("Failed to toggle mod: {}", e))?;
    }
    list_mods_for_profile(&profile)
}

#[tauri::command]
pub async fn open_mods_folder(profile_id: Option<String>) -> Result<(), String> {
    let profile = resolve_profile(profile_id)?;
    let dir = if is_split_26_1_2_profile(&profile) {
        split_mods_root(&profile)
    } else {
        PathBuf::from(&profile.game_dir).join("mods")
    };
    open_dir(&dir)
}

// ==================== MODPACK (.mrpack) INSTALL ====================

#[derive(Debug, Deserialize)]
struct PackProject {
    slug: String,
    title: String,
    #[serde(default)]
    icon_url: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
struct PackVersionFile {
    url: String,
    filename: String,
    #[serde(default)]
    primary: bool,
    #[serde(default)]
    hashes: HashMap<String, String>,
}

#[derive(Debug, Clone, Deserialize)]
struct PackVersion {
    #[serde(default)]
    version_type: Option<String>,
    #[serde(default)]
    date_published: Option<String>,
    #[serde(default)]
    game_versions: Vec<String>,
    #[serde(default)]
    loaders: Vec<String>,
    files: Vec<PackVersionFile>,
}

#[derive(Debug, Deserialize)]
struct MrpackIndex {
    #[serde(default)]
    name: Option<String>,
    #[serde(default)]
    files: Vec<MrpackFile>,
    #[serde(default)]
    dependencies: HashMap<String, String>,
}

#[derive(Debug, Clone, Deserialize)]
struct MrpackFile {
    path: String,
    #[serde(default)]
    hashes: HashMap<String, String>,
    #[serde(default)]
    env: Option<HashMap<String, String>>,
    #[serde(default)]
    downloads: Vec<String>,
}

fn version_rank(v: &PackVersion) -> (u8, u8) {
    let magnetic = if v.game_versions.iter().any(|g| SUPPORTED_MAGNETIC_VERSIONS.contains(&g.as_str())) {
        0
    } else {
        1
    };
    let channel = match v.version_type.as_deref().unwrap_or("release") {
        "release" => 0,
        "beta" => 1,
        _ => 2,
    };
    (magnetic, channel)
}

/// Extracts `overrides/` then `client-overrides/` into the instance directory (zip-slip safe).
fn extract_overrides(pack_path: &Path, game_dir: &Path) -> Result<usize, String> {
    let file = File::open(pack_path).map_err(|e| e.to_string())?;
    let mut archive = zip::ZipArchive::new(file).map_err(|e| format!("Invalid .mrpack: {}", e))?;
    let mut written = 0;
    for prefix in ["overrides/", "client-overrides/"] {
        for i in 0..archive.len() {
            let mut entry = archive.by_index(i).map_err(|e| e.to_string())?;
            let Some(name) = entry.enclosed_name() else { continue };
            let name_str = name.to_string_lossy().replace('\\', "/");
            let Some(rel) = name_str.strip_prefix(prefix) else { continue };
            let Some(rel_path) = safe_relative_path(rel) else { continue };
            let dest = game_dir.join(rel_path);
            if entry.is_dir() {
                fs::create_dir_all(&dest).map_err(|e| e.to_string())?;
                continue;
            }
            if let Some(parent) = dest.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let mut out = File::create(&dest).map_err(|e| format!("Write {:?} failed: {}", dest, e))?;
            std::io::copy(&mut entry, &mut out).map_err(|e| e.to_string())?;
            written += 1;
        }
    }
    Ok(written)
}

fn read_mrpack_index(pack_path: &Path) -> Result<MrpackIndex, String> {
    let file = File::open(pack_path).map_err(|e| e.to_string())?;
    let mut archive = zip::ZipArchive::new(file).map_err(|e| format!("Invalid .mrpack: {}", e))?;
    let mut entry = archive
        .by_name("modrinth.index.json")
        .map_err(|_| "modrinth.index.json missing in modpack".to_string())?;
    let mut raw = String::new();
    entry.read_to_string(&mut raw).map_err(|e| e.to_string())?;
    serde_json::from_str(&raw).map_err(|e| format!("Invalid modrinth.index.json: {}", e))
}

async fn install_modpack_into(
    app: &AppHandle,
    client: &reqwest::Client,
    pack_path: &Path,
    index: MrpackIndex,
    profile: &Profile,
) -> Result<(), String> {
    let game_dir = PathBuf::from(&profile.game_dir);
    let files: Vec<(PathBuf, MrpackFile)> = index
        .files
        .into_iter()
        .filter(|f| {
            f.env
                .as_ref()
                .and_then(|e| e.get("client"))
                .map(|c| c != "unsupported")
                .unwrap_or(true)
        })
        .filter_map(|f| safe_relative_path(&f.path).map(|p| (game_dir.join(p), f)))
        .collect();

    let total = files.len() as u64 + 1;
    let done = Arc::new(AtomicU64::new(0));
    emit_progress(app, "modpack", "Downloading modpack files...", 0, total);

    let results: Vec<Result<(), String>> = stream::iter(files.into_iter())
        .map(|(dest, f)| {
            let client = client.clone();
            let done = done.clone();
            let app = app.clone();
            async move {
                let url = f
                    .downloads
                    .first()
                    .ok_or_else(|| format!("No download URL for {}", f.path))?;
                if let Some(parent) = dest.parent() {
                    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                download_file_verified_hashes(
                    &client,
                    url,
                    &dest,
                    f.hashes.get("sha512").map(|s| s.as_str()),
                    f.hashes.get("sha1").map(|s| s.as_str()),
                )
                .await
                .map_err(|e| format!("{}: {}", f.path, e))?;
                let n = done.fetch_add(1, Ordering::Relaxed) + 1;
                let short = dest.file_name().map(|s| s.to_string_lossy().to_string()).unwrap_or_default();
                emit_progress(&app, "modpack", &format!("Downloaded {}", short), n, total);
                Ok(())
            }
        })
        .buffer_unordered(PACK_DOWNLOAD_CONCURRENCY)
        .collect()
        .await;

    let errors: Vec<String> = results.into_iter().filter_map(|r| r.err()).collect();
    if !errors.is_empty() {
        return Err(format!(
            "{} file(s) failed to download: {}",
            errors.len(),
            errors.into_iter().take(3).collect::<Vec<_>>().join("; ")
        ));
    }

    emit_progress(app, "modpack", "Applying overrides...", total - 1, total);
    let pack = pack_path.to_path_buf();
    let gd = game_dir.clone();
    tokio::task::spawn_blocking(move || extract_overrides(&pack, &gd))
        .await
        .map_err(|e| e.to_string())??;
    Ok(())
}

#[tauri::command]
pub async fn install_modpack(
    app: AppHandle,
    project_id: String,
    inject_client: bool,
) -> Result<Profile, String> {
    let client = build_http_client()?;
    emit_progress(&app, "modpack", "Resolving modpack...", 0, 1);

    let project: PackProject = client
        .get(format!("{}/project/{}", MODRINTH_API, project_id))
        .send()
        .await
        .map_err(|e| format!("Modrinth request failed: {}", e))?
        .error_for_status()
        .map_err(|e| format!("Modrinth: {}", e))?
        .json()
        .await
        .map_err(|e| format!("Invalid Modrinth project: {}", e))?;

    let mut versions: Vec<PackVersion> = client
        .get(format!("{}/project/{}/version", MODRINTH_API, project_id))
        .query(&[("loaders", "[\"fabric\"]")])
        .send()
        .await
        .map_err(|e| format!("Modrinth request failed: {}", e))?
        .error_for_status()
        .map_err(|e| format!("Modrinth: {}", e))?
        .json()
        .await
        .map_err(|e| format!("Invalid Modrinth versions: {}", e))?;
    versions.retain(|v| v.loaders.iter().any(|l| l == "fabric") && v.files.iter().any(|f| f.filename.ends_with(".mrpack")));
    // Stable sort keeps Modrinth's newest-first order inside each rank
    versions.sort_by(|a, b| version_rank(a).cmp(&version_rank(b)).then_with(|| b.date_published.cmp(&a.date_published)));
    let version = versions
        .into_iter()
        .next()
        .ok_or_else(|| "This modpack has no Fabric release".to_string())?;
    let pack_file = version
        .files
        .iter()
        .find(|f| f.primary && f.filename.ends_with(".mrpack"))
        .or_else(|| version.files.iter().find(|f| f.filename.ends_with(".mrpack")))
        .cloned()
        .ok_or_else(|| "No .mrpack file in this release".to_string())?;

    let cache_dir = base_dir()?.join("cache").join("modpacks");
    fs::create_dir_all(&cache_dir).map_err(|e| e.to_string())?;
    let file_name = sanitize_filename(&pack_file.filename)
        .map(|s| s.to_string())
        .unwrap_or_else(|_| format!("{}.mrpack", project.slug));
    let pack_path = cache_dir.join(file_name);
    emit_progress(&app, "modpack", &format!("Downloading {}...", pack_file.filename), 0, 1);
    download_file_verified_hashes(
        &client,
        &pack_file.url,
        &pack_path,
        pack_file.hashes.get("sha512").map(|s| s.as_str()),
        pack_file.hashes.get("sha1").map(|s| s.as_str()),
    )
    .await?;

    let pp = pack_path.clone();
    let index = tokio::task::spawn_blocking(move || read_mrpack_index(&pp))
        .await
        .map_err(|e| e.to_string())??;

    let mc_version = index
        .dependencies
        .get("minecraft")
        .cloned()
        .ok_or_else(|| "Modpack does not declare a Minecraft version".to_string())?;
    let loader_version = index.dependencies.get("fabric-loader").cloned();
    if loader_version.is_none() {
        return Err("Only Fabric modpacks are supported".to_string());
    }
    let compatible = SUPPORTED_MAGNETIC_VERSIONS.contains(&mc_version.as_str());
    let inject = inject_client && compatible;
    let name = index.name.clone().unwrap_or_else(|| project.title.clone());

    let profile = create_profile_record(
        &name,
        &mc_version,
        "fabric",
        loader_version,
        project.icon_url.clone(),
        inject,
        Some(&project.slug),
    )?;

    if let Err(e) = install_modpack_into(&app, &client, &pack_path, index, &profile).await {
        let _ = crate::config::delete_profile(profile.id.clone()).await;
        emit_progress(&app, "modpack", "Modpack install failed", 1, 1);
        return Err(e);
    }
    if inject {
        modrinth::prepare_instance(&app, &profile)?;
    }
    let _ = fs::remove_file(&pack_path);
    emit_progress(&app, "modpack", &format!("{} installed", name), 1, 1);
    Ok(profile)
}
