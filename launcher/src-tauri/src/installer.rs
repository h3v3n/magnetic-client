use crate::config::{
    Profile, shared_assets_dir, shared_libraries_dir, versions_dir,
};
use futures_util::StreamExt;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use sha1::{Digest, Sha1};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use tauri::{AppHandle, Emitter};
use tokio::io::AsyncWriteExt;
use tokio::sync::Semaphore;

const MOJANG_MANIFEST_URL: &str = "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json";
const RESOURCES_BASE_URL: &str = "https://resources.download.minecraft.net";
const FABRIC_META_BASE: &str = "https://meta.fabricmc.net/v2";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DownloadProgress {
    pub stage: String,
    pub message: String,
    pub current: u64,
    pub total: u64,
    pub percent: f64,
}

#[derive(Debug, Clone)]
pub struct InstalledLaunchData {
    pub main_class: String,
    pub classpath_jars: Vec<PathBuf>,
    pub native_jars: Vec<PathBuf>,
    pub client_jar: PathBuf,
    pub asset_index_id: String,
    pub extra_jvm_args: Vec<String>,
}

#[derive(Debug, Deserialize)]
struct VersionManifest {
    versions: Vec<ManifestVersionEntry>,
}

#[derive(Debug, Deserialize)]
struct ManifestVersionEntry {
    id: String,
    url: String,
    sha1: Option<String>,
}

#[derive(Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct MojangVersionJson {
    id: String,
    main_class: Option<String>,
    asset_index: Option<AssetIndexRef>,
    downloads: Option<VersionDownloads>,
    libraries: Option<Vec<MojangLibrary>>,
}

#[derive(Debug, Deserialize, Serialize)]
struct AssetIndexRef {
    id: String,
    sha1: Option<String>,
    url: String,
}

#[derive(Debug, Deserialize, Serialize)]
struct VersionDownloads {
    client: Option<DownloadArtifact>,
}

#[derive(Debug, Deserialize, Serialize, Clone)]
struct DownloadArtifact {
    path: Option<String>,
    sha1: Option<String>,
    size: Option<u64>,
    url: String,
}

#[derive(Debug, Deserialize, Serialize)]
struct MojangLibrary {
    name: String,
    downloads: Option<LibraryDownloads>,
    natives: Option<HashMap<String, String>>,
    rules: Option<Vec<LibraryRule>>,
    url: Option<String>,
}

#[derive(Debug, Deserialize, Serialize)]
struct LibraryDownloads {
    artifact: Option<DownloadArtifact>,
    classifiers: Option<HashMap<String, DownloadArtifact>>,
}

#[derive(Debug, Deserialize, Serialize)]
struct LibraryRule {
    action: String,
    os: Option<OsRule>,
}

#[derive(Debug, Deserialize, Serialize)]
struct OsRule {
    name: Option<String>,
    arch: Option<String>,
}

#[derive(Debug, Deserialize)]
struct AssetIndexFile {
    objects: HashMap<String, AssetObject>,
}

#[derive(Debug, Deserialize)]
struct AssetObject {
    hash: String,
    #[allow(dead_code)]
    size: u64,
}

#[derive(Debug, Deserialize)]
struct FabricLoaderEntry {
    loader: FabricLoaderInfo,
}

#[derive(Debug, Deserialize)]
struct FabricLoaderInfo {
    version: String,
    stable: Option<bool>,
}

#[derive(Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct FabricProfileJson {
    id: String,
    main_class: Option<String>,
    libraries: Vec<FabricLibrary>,
    arguments: Option<FabricArguments>,
}

#[derive(Debug, Deserialize, Serialize)]
struct FabricLibrary {
    name: String,
    url: Option<String>,
    sha1: Option<String>,
}

#[derive(Debug, Deserialize, Serialize)]
struct FabricArguments {
    jvm: Option<Vec<serde_json::Value>>,
}

pub fn build_http_client() -> Result<Client, String> {
    Client::builder()
        .user_agent("MagneticLauncher/0.1.0 (https://magnetic-client.local)")
        .build()
        .map_err(|e| format!("HTTP client initialization error: {}", e))
}

pub fn emit_progress(app: &AppHandle, stage: &str, message: &str, current: u64, total: u64) {
    let percent = if total > 0 {
        ((current as f64 / total as f64) * 100.0).min(100.0)
    } else {
        0.0
    };
    let _ = app.emit(
        "download-progress",
        DownloadProgress {
            stage: stage.to_string(),
            message: message.to_string(),
            current,
            total,
            percent,
        },
    );
}

fn current_os_name() -> &'static str {
    if cfg!(target_os = "windows") {
        "windows"
    } else if cfg!(target_os = "macos") {
        "osx"
    } else {
        "linux"
    }
}

fn current_arch_name() -> &'static str {
    match std::env::consts::ARCH {
        "x86_64" => "x86_64",
        "x86" => "x86",
        "aarch64" => "arm64",
        other => other,
    }
}

fn rules_allow_current_os(rules: &Option<Vec<LibraryRule>>) -> bool {
    let Some(rules) = rules else {
        return true;
    };
    let os_name = current_os_name();
    let arch_name = current_arch_name();
    let mut allowed = false;

    for rule in rules {
        let matches = if let Some(os) = &rule.os {
            let name_ok = os
                .name
                .as_deref()
                .map(|n| n == os_name)
                .unwrap_or(true);
            let arch_ok = os
                .arch
                .as_deref()
                .map(|a| a == arch_name)
                .unwrap_or(true);
            name_ok && arch_ok
        } else {
            true
        };

        if matches {
            allowed = rule.action == "allow";
        }
    }
    allowed
}

pub fn maven_coord_to_path(coord: &str) -> Option<String> {
    let (base, ext) = match coord.split_once('@') {
        Some((b, e)) => (b, e),
        None => (coord, "jar"),
    };
    let parts: Vec<&str> = base.split(':').collect();
    if parts.len() < 3 {
        return None;
    }
    let group_path = parts[0].replace('.', "/");
    let artifact = parts[1];
    let version = parts[2];
    let classifier = parts.get(3).copied();

    let filename = if let Some(cls) = classifier {
        format!("{}-{}-{}.{}", artifact, version, cls, ext)
    } else {
        format!("{}-{}.{}", artifact, version, ext)
    };

    Some(format!("{}/{}/{}/{}", group_path, artifact, version, filename))
}

fn maven_key(coord: &str) -> String {
    let base = coord.split('@').next().unwrap_or(coord);
    let parts: Vec<&str> = base.split(':').collect();
    if parts.len() >= 2 {
        if let Some(cls) = parts.get(3) {
            format!("{}:{}:{}", parts[0], parts[1], cls)
        } else {
            format!("{}:{}", parts[0], parts[1])
        }
    } else {
        coord.to_string()
    }
}

pub fn file_matches_sha1(path: &Path, expected_sha1: &str) -> bool {
    let Ok(data) = fs::read(path) else {
        return false;
    };
    let mut hasher = Sha1::new();
    hasher.update(&data);
    let hex = format!("{:x}", hasher.finalize());
    hex.eq_ignore_ascii_case(expected_sha1)
}

pub async fn download_file_verified(
    client: &Client,
    url: &str,
    dest: &Path,
    expected_sha1: Option<&str>,
) -> Result<(), String> {
    if dest.exists() {
        if let Some(sha1) = expected_sha1 {
            if file_matches_sha1(dest, sha1) {
                return Ok(());
            }
        } else {
            return Ok(());
        }
    }

    if let Some(parent) = dest.parent() {
        tokio::fs::create_dir_all(parent)
            .await
            .map_err(|e| format!("Failed to create directory {:?}: {}", parent, e))?;
    }

    let response = client
        .get(url)
        .send()
        .await
        .map_err(|e| format!("Failed to download {}: {}", url, e))?;

    if !response.status().is_success() {
        return Err(format!("HTTP {} while downloading {}", response.status(), url));
    }

    let tmp_path = dest.with_extension("part");
    let mut file = tokio::fs::File::create(&tmp_path)
        .await
        .map_err(|e| format!("Failed to write file {:?}: {}", tmp_path, e))?;

    let mut hasher = Sha1::new();
    let mut stream = response.bytes_stream();
    while let Some(chunk_res) = stream.next().await {
        let chunk = chunk_res.map_err(|e| format!("Stream error for {}: {}", url, e))?;
        hasher.update(&chunk);
        file.write_all(&chunk)
            .await
            .map_err(|e| format!("Failed to write chunk {:?}: {}", tmp_path, e))?;
    }
    file.flush()
        .await
        .map_err(|e| format!("Failed to flush buffer {:?}: {}", tmp_path, e))?;
    drop(file);

    if let Some(expected) = expected_sha1 {
        let actual = format!("{:x}", hasher.finalize());
        if !actual.eq_ignore_ascii_case(expected) {
            let _ = tokio::fs::remove_file(&tmp_path).await;
            return Err(format!(
                "SHA-1 mismatch for {} (expected {}, got {})",
                url, expected, actual
            ));
        }
    }

    tokio::fs::rename(&tmp_path, dest)
        .await
        .map_err(|e| format!("Failed to move {:?} -> {:?}: {}", tmp_path, dest, e))?;

    Ok(())
}

async fn load_or_fetch_mojang_version_json(
    client: &Client,
    mc_version: &str,
) -> Result<MojangVersionJson, String> {
    let ver_dir = versions_dir()?.join(mc_version);
    let ver_json_path = ver_dir.join(format!("{}.json", mc_version));

    match client.get(MOJANG_MANIFEST_URL).send().await {
        Ok(resp) if resp.status().is_success() => {
            let manifest: VersionManifest = resp
                .json()
                .await
                .map_err(|e| format!("Failed to parse Mojang version manifest: {}", e))?;

            if let Some(entry) = manifest.versions.iter().find(|v| v.id == mc_version) {
                download_file_verified(
                    client,
                    &entry.url,
                    &ver_json_path,
                    entry.sha1.as_deref(),
                )
                .await?;
            } else if !ver_json_path.exists() {
                return Err(format!(
                    "Minecraft version '{}' not found in Mojang Piston API or locally at {:?}",
                    mc_version, ver_json_path
                ));
            }
        }
        Ok(resp) => {
            if !ver_json_path.exists() {
                return Err(format!(
                    "Mojang Piston API returned HTTP {} and local file {:?} is missing",
                    resp.status(),
                    ver_json_path
                ));
            }
        }
        Err(err) => {
            if !ver_json_path.exists() {
                return Err(format!(
                    "Cannot reach Mojang Piston API ({}) and local file {:?} is missing",
                    err, ver_json_path
                ));
            }
        }
    }

    let raw = tokio::fs::read_to_string(&ver_json_path)
        .await
        .map_err(|e| format!("Cannot read {:?}: {}", ver_json_path, e))?;
    serde_json::from_str::<MojangVersionJson>(&raw)
        .map_err(|e| format!("Invalid version JSON for {}: {}", mc_version, e))
}

pub async fn ensure_minecraft_and_fabric(
    app: &AppHandle,
    profile: &Profile,
) -> Result<InstalledLaunchData, String> {
    let client = build_http_client()?;
    let mc_version = &profile.mc_version;

    emit_progress(app, "manifest", &format!("Fetching Minecraft {} manifest...", mc_version), 0, 100);
    let version_json = load_or_fetch_mojang_version_json(&client, mc_version).await?;

    // 1. Download client.jar
    let client_jar = versions_dir()?
        .join(mc_version)
        .join(format!("{}.jar", mc_version));
    if let Some(downloads) = &version_json.downloads {
        if let Some(client_dl) = &downloads.client {
            emit_progress(app, "client", &format!("Verifying client.jar ({})...", mc_version), 10, 100);
            download_file_verified(
                &client,
                &client_dl.url,
                &client_jar,
                client_dl.sha1.as_deref(),
            )
            .await?;
        }
    }

    if !client_jar.exists() {
        return Err(format!("Missing client.jar at {:?}", client_jar));
    }

    // 2. Collect Mojang libraries & natives
    let libs_root = shared_libraries_dir()?;
    let mut library_map: HashMap<String, PathBuf> = HashMap::new();
    let mut ordered_keys: Vec<String> = Vec::new();
    let mut native_jars: Vec<PathBuf> = Vec::new();
    let mut download_tasks: Vec<(String, PathBuf, Option<String>)> = Vec::new();

    let os_key = current_os_name();
    let arch_suffix = if cfg!(target_arch = "aarch64") { "-arm64" } else { "" };

    if let Some(libraries) = &version_json.libraries {
        for lib in libraries {
            if !rules_allow_current_os(&lib.rules) {
                continue;
            }

            if let Some(downloads) = &lib.downloads {
                if let Some(artifact) = &downloads.artifact {
                    let rel = artifact
                        .path
                        .clone()
                        .or_else(|| maven_coord_to_path(&lib.name))
                        .ok_or_else(|| format!("Missing path for library {}", lib.name))?;
                    let dest = libs_root.join(&rel);
                    let key = maven_key(&lib.name);
                    if !library_map.contains_key(&key) {
                        ordered_keys.push(key.clone());
                    }
                    library_map.insert(key, dest.clone());
                    download_tasks.push((artifact.url.clone(), dest, artifact.sha1.clone()));
                }

                if let (Some(natives_map), Some(classifiers)) = (&lib.natives, &downloads.classifiers) {
                    if let Some(classifier_tpl) = natives_map.get(os_key) {
                        let classifier_key = classifier_tpl.replace("${arch}", if cfg!(target_pointer_width = "64") { "64" } else { "32" });
                        let candidate = classifiers
                            .get(&format!("{}{}", classifier_key, arch_suffix))
                            .or_else(|| classifiers.get(&classifier_key));
                        if let Some(native_art) = candidate {
                            let rel = native_art
                                .path
                                .clone()
                                .unwrap_or_else(|| format!("natives/{}-{}.jar", lib.name.replace(':', "_"), classifier_key));
                            let dest = libs_root.join(rel);
                            native_jars.push(dest.clone());
                            download_tasks.push((native_art.url.clone(), dest, native_art.sha1.clone()));
                        }
                    }
                }
            } else if let Some(rel) = maven_coord_to_path(&lib.name) {
                let base = lib.url.as_deref().unwrap_or("https://libraries.minecraft.net/");
                let url = format!("{}{}", base.trim_end_matches('/'), format!("/{}", rel));
                let dest = libs_root.join(&rel);
                let key = maven_key(&lib.name);
                if !library_map.contains_key(&key) {
                    ordered_keys.push(key.clone());
                }
                library_map.insert(key, dest.clone());
                download_tasks.push((url, dest, None));
            }
        }
    }

    // 3. Fabric Loader resolution (if loader == "fabric")
    let mut main_class = version_json
        .main_class
        .clone()
        .unwrap_or_else(|| "net.minecraft.client.main.Main".to_string());
    let mut extra_jvm_args: Vec<String> = Vec::new();

    if profile.loader.eq_ignore_ascii_case("fabric") {
        emit_progress(app, "fabric", &format!("Fetching Fabric Loader profile for {}...", mc_version), 20, 100);
        let fabric_profile = load_or_fetch_fabric_profile(&client, mc_version, profile.loader_version.as_deref()).await?;

        if let Some(mc) = fabric_profile.main_class {
            main_class = mc;
        }
        if let Some(args) = fabric_profile.arguments {
            if let Some(jvm) = args.jvm {
                for val in jvm {
                    if let Some(s) = val.as_str() {
                        extra_jvm_args.push(s.to_string());
                    }
                }
            }
        }

        for flib in fabric_profile.libraries {
            if let Some(rel) = maven_coord_to_path(&flib.name) {
                let base_url = flib.url.as_deref().unwrap_or("https://maven.fabricmc.net/");
                let url = format!("{}/{}", base_url.trim_end_matches('/'), rel);
                let dest = libs_root.join(&rel);
                let key = maven_key(&flib.name);
                if !library_map.contains_key(&key) {
                    ordered_keys.push(key.clone());
                }
                library_map.insert(key, dest.clone());
                download_tasks.push((url, dest, flib.sha1));
            }
        }
    }

    // Download all libraries concurrently
    let total_libs = download_tasks.len() as u64;
    emit_progress(
        app,
        "libraries",
        &format!("Downloading and verifying {} libraries...", total_libs),
        0,
        total_libs.max(1),
    );

    download_batch_concurrent(app, &client, download_tasks, "libraries", "Libraries", 12).await?;

    // 4. Assets index & objects
    let mut asset_index_id = mc_version.clone();
    if let Some(asset_ref) = &version_json.asset_index {
        asset_index_id = asset_ref.id.clone();
        let index_path = shared_assets_dir()?
            .join("indexes")
            .join(format!("{}.json", asset_ref.id));

        emit_progress(app, "assets", "Fetching assets index...", 0, 100);
        download_file_verified(&client, &asset_ref.url, &index_path, asset_ref.sha1.as_deref()).await?;

        let raw_index = tokio::fs::read_to_string(&index_path)
            .await
            .map_err(|e| format!("Failed to read assets index: {}", e))?;
        let parsed_index: AssetIndexFile = serde_json::from_str(&raw_index)
            .map_err(|e| format!("Failed to parse assets index: {}", e))?;

        let objects_dir = shared_assets_dir()?.join("objects");
        let mut seen_hashes = HashSet::new();
        let mut asset_tasks = Vec::new();
        for obj in parsed_index.objects.values() {
            if obj.hash.len() >= 2 && seen_hashes.insert(obj.hash.clone()) {
                let prefix = &obj.hash[..2];
                let url = format!("{}/{}/{}", RESOURCES_BASE_URL, prefix, obj.hash);
                let dest = objects_dir.join(prefix).join(&obj.hash);
                asset_tasks.push((url, dest, Some(obj.hash.clone())));
            }
        }

        download_batch_concurrent(app, &client, asset_tasks, "assets", "Game Assets", 16).await?;
    }

    let mut classpath_jars: Vec<PathBuf> = Vec::new();
    for key in ordered_keys {
        if let Some(p) = library_map.get(&key) {
            if !native_jars.contains(p) {
                classpath_jars.push(p.clone());
            }
        }
    }

    emit_progress(app, "ready", "Game files ready to launch!", 100, 100);

    Ok(InstalledLaunchData {
        main_class,
        classpath_jars,
        native_jars,
        client_jar,
        asset_index_id,
        extra_jvm_args,
    })
}

async fn load_or_fetch_fabric_profile(
    client: &Client,
    mc_version: &str,
    pinned_loader: Option<&str>,
) -> Result<FabricProfileJson, String> {
    let loader_version = if let Some(v) = pinned_loader {
        v.to_string()
    } else {
        let list_url = format!("{}/versions/loader/{}", FABRIC_META_BASE, mc_version);
        match client.get(&list_url).send().await {
            Ok(resp) if resp.status().is_success() => {
                let entries: Vec<FabricLoaderEntry> = resp
                    .json()
                    .await
                    .map_err(|e| format!("Failed to parse Fabric Meta API: {}", e))?;
                entries
                    .iter()
                    .find(|e| e.loader.stable.unwrap_or(false))
                    .or_else(|| entries.first())
                    .map(|e| e.loader.version.clone())
                    .ok_or_else(|| format!("Fabric Loader does not yet support '{}'", mc_version))?
            }
            Ok(resp) => {
                // Check if a cached fabric profile already exists locally
                if let Some(cached) = find_cached_fabric_profile(mc_version) {
                    return Ok(cached);
                }
                return Err(format!(
                    "Fabric Meta API returned HTTP {} for version {}",
                    resp.status(),
                    mc_version
                ));
            }
            Err(err) => {
                if let Some(cached) = find_cached_fabric_profile(mc_version) {
                    return Ok(cached);
                }
                return Err(format!("Fabric Meta API connection error: {}", err));
            }
        }
    };

    let profile_id = format!("fabric-loader-{}-{}", loader_version, mc_version);
    let local_path = versions_dir()?
        .join(&profile_id)
        .join(format!("{}.json", profile_id));
    let profile_url = format!(
        "{}/versions/loader/{}/{}/profile/json",
        FABRIC_META_BASE, mc_version, loader_version
    );

    if !local_path.exists() {
        download_file_verified(client, &profile_url, &local_path, None).await?;
    }

    let raw = tokio::fs::read_to_string(&local_path)
        .await
        .map_err(|e| format!("Failed to read Fabric profile: {}", e))?;
    serde_json::from_str::<FabricProfileJson>(&raw)
        .map_err(|e| format!("Failed to parse Fabric profile: {}", e))
}

fn find_cached_fabric_profile(mc_version: &str) -> Option<FabricProfileJson> {
    let dir = versions_dir().ok()?;
    let entries = fs::read_dir(dir).ok()?;
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        if name.starts_with("fabric-loader-") && name.ends_with(&format!("-{}", mc_version)) {
            let json_path = entry.path().join(format!("{}.json", name));
            if let Ok(raw) = fs::read_to_string(json_path) {
                if let Ok(parsed) = serde_json::from_str::<FabricProfileJson>(&raw) {
                    return Some(parsed);
                }
            }
        }
    }
    None
}

async fn download_batch_concurrent(
    app: &AppHandle,
    client: &Client,
    tasks: Vec<(String, PathBuf, Option<String>)>,
    stage: &str,
    label: &str,
    concurrency: usize,
) -> Result<(), String> {
    let total = tasks.len() as u64;
    if total == 0 {
        emit_progress(app, stage, &format!("{}: up to date", label), 1, 1);
        return Ok(());
    }

    let semaphore = Arc::new(Semaphore::new(concurrency));
    let completed = Arc::new(AtomicU64::new(0));
    let mut handles = Vec::with_capacity(tasks.len());

    for (url, dest, sha1) in tasks {
        let sem = Arc::clone(&semaphore);
        let client = client.clone();
        let app = app.clone();
        let completed = Arc::clone(&completed);
        let stage = stage.to_string();
        let label = label.to_string();

        handles.push(tokio::spawn(async move {
            let _permit = sem.acquire_owned().await.map_err(|e| e.to_string())?;
            download_file_verified(&client, &url, &dest, sha1.as_deref()).await?;
            let done = completed.fetch_add(1, Ordering::Relaxed) + 1;
            if done == 1 || done == total || done % 25 == 0 {
                emit_progress(
                    &app,
                    &stage,
                    &format!("{}: {}/{}", label, done, total),
                    done,
                    total,
                );
            }
            Ok::<(), String>(())
        }));
    }

    for handle in handles {
        handle
            .await
            .map_err(|e| format!("Download worker error: {}", e))??;
    }

    Ok(())
}
