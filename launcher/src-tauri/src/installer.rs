use crate::config::{
    base_dir, Profile, shared_assets_dir, shared_libraries_dir, versions_dir,
};
use futures_util::StreamExt;
use reqwest::{Client, StatusCode};
use serde::{Deserialize, Serialize};
use sha1::{Digest, Sha1};
use sha2::Sha512;
use std::collections::{HashMap, HashSet};
use std::fs;
use std::io::{BufReader, Read};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Emitter};
use tokio::io::AsyncWriteExt;
use tokio::sync::Notify;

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

static PRIMARY_HTTP_CLIENT: OnceLock<Client> = OnceLock::new();
static SPARE_HTTP_CLIENT: OnceLock<Client> = OnceLock::new();

const MANIFEST_TTL_SECS: u64 = 6 * 3600;
const STALL_TIMEOUT: Duration = Duration::from_secs(10);
const HEDGE_DELAY: Duration = Duration::from_secs(3);
const STREAM_BUF_SIZE: usize = 128 * 1024;

fn create_pooled_client() -> Client {
    Client::builder()
        .user_agent("MagneticLauncher/0.1.0 (https://magnetic-client.local)")
        .connect_timeout(Duration::from_secs(15))
        .pool_idle_timeout(Duration::from_secs(90))
        .tcp_keepalive(Duration::from_secs(20))
        .http2_keep_alive_interval(Duration::from_secs(15))
        .http2_keep_alive_timeout(Duration::from_secs(6))
        .http2_keep_alive_while_idle(true)
        .build()
        .unwrap_or_else(|_| Client::new())
}

pub fn build_http_client() -> Result<Client, String> {
    Ok(PRIMARY_HTTP_CLIENT.get_or_init(create_pooled_client).clone())
}

pub fn spare_http_client() -> Client {
    SPARE_HTTP_CLIENT.get_or_init(create_pooled_client).clone()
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

#[derive(Debug, Clone)]
struct BatchDownloadTask {
    url: String,
    dest: PathBuf,
    sha1: Option<String>,
    sha512: Option<String>,
    expected_size: Option<u64>,
    verified_hint: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
struct ManifestValidatorMeta {
    etag: Option<String>,
    last_modified: Option<String>,
    fetched_at: u64,
}

fn now_unix_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn streaming_file_matches_hashes(
    path: &Path,
    expected_sha512: Option<&str>,
    expected_sha1: Option<&str>,
) -> bool {
    let Ok(file) = fs::File::open(path) else {
        return false;
    };
    let mut reader = BufReader::with_capacity(STREAM_BUF_SIZE, file);
    let mut sha1_hasher = expected_sha1.map(|_| Sha1::new());
    let mut sha512_hasher = expected_sha512.map(|_| Sha512::new());
    let mut buf = vec![0u8; STREAM_BUF_SIZE];

    loop {
        let Ok(n) = reader.read(&mut buf) else {
            return false;
        };
        if n == 0 {
            break;
        }
        if let Some(ref mut h) = sha1_hasher {
            h.update(&buf[..n]);
        }
        if let Some(ref mut h) = sha512_hasher {
            h.update(&buf[..n]);
        }
    }

    if let (Some(expected), Some(h)) = (expected_sha512, sha512_hasher) {
        let hex = format!("{:x}", h.finalize());
        if !hex.eq_ignore_ascii_case(expected) {
            return false;
        }
    }
    if let (Some(expected), Some(h)) = (expected_sha1, sha1_hasher) {
        let hex = format!("{:x}", h.finalize());
        if !hex.eq_ignore_ascii_case(expected) {
            return false;
        }
    }
    true
}

async fn file_matches_hashes_async(
    path: PathBuf,
    expected_sha512: Option<String>,
    expected_sha1: Option<String>,
) -> bool {
    tokio::task::spawn_blocking(move || {
        streaming_file_matches_hashes(
            &path,
            expected_sha512.as_deref(),
            expected_sha1.as_deref(),
        )
    })
    .await
    .unwrap_or(false)
}

pub async fn download_file_verified(
    client: &Client,
    url: &str,
    dest: &Path,
    expected_sha1: Option<&str>,
) -> Result<(), String> {
    download_file_verified_full(client, url, dest, None, expected_sha1, None, false, false).await
}

pub async fn download_file_verified_hashes(
    client: &Client,
    url: &str,
    dest: &Path,
    expected_sha512: Option<&str>,
    expected_sha1: Option<&str>,
) -> Result<(), String> {
    download_file_verified_full(
        client,
        url,
        dest,
        expected_sha512,
        expected_sha1,
        None,
        false,
        false,
    )
    .await
}

#[derive(Debug)]
enum TransferError {
    RateLimited(Option<Duration>, String),
    Transient(String),
    Fatal(String),
}

impl TransferError {
    fn message(self) -> String {
        match self {
            Self::RateLimited(_, msg) | Self::Transient(msg) | Self::Fatal(msg) => msg,
        }
    }
}

fn parse_retry_after(headers: &reqwest::header::HeaderMap) -> Option<Duration> {
    headers
        .get(reqwest::header::RETRY_AFTER)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok())
        .map(|secs| Duration::from_secs(secs.clamp(1, 60)))
}

async fn download_once_streaming(
    client: &Client,
    url: &str,
    dest: &Path,
    part_suffix: &str,
    expected_sha512: Option<&str>,
    expected_sha1: Option<&str>,
    expected_size: Option<u64>,
) -> Result<(), TransferError> {
    if let Some(parent) = dest.parent() {
        tokio::fs::create_dir_all(parent)
            .await
            .map_err(|e| TransferError::Fatal(format!("Failed to create directory {:?}: {}", parent, e)))?;
    }

    let response = client
        .get(url)
        .send()
        .await
        .map_err(|e| TransferError::Transient(format!("Failed to download {}: {}", url, e)))?;

    let status = response.status();
    if status == StatusCode::TOO_MANY_REQUESTS || status == StatusCode::SERVICE_UNAVAILABLE {
        let retry_after = parse_retry_after(response.headers());
        return Err(TransferError::RateLimited(
            retry_after,
            format!("HTTP {} while downloading {}", status, url),
        ));
    }
    if status.is_server_error() {
        return Err(TransferError::Transient(format!(
            "HTTP {} while downloading {}",
            status, url
        )));
    }
    if !status.is_success() {
        return Err(TransferError::Fatal(format!(
            "HTTP {} while downloading {}",
            status, url
        )));
    }

    let file_name = dest
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_else(|| "download".to_string());
    let tmp_path = dest.with_file_name(format!(".{}.{}", file_name, part_suffix));
    let mut file = tokio::fs::File::create(&tmp_path)
        .await
        .map_err(|e| TransferError::Fatal(format!("Failed to write file {:?}: {}", tmp_path, e)))?;

    let mut sha1_hasher = Sha1::new();
    let mut sha512_hasher = Sha512::new();
    let mut written_bytes: u64 = 0;
    let mut stream = response.bytes_stream();

    loop {
        let next_chunk = match tokio::time::timeout(STALL_TIMEOUT, stream.next()).await {
            Ok(Some(res)) => res,
            Ok(None) => break,
            Err(_) => {
                let _ = tokio::fs::remove_file(&tmp_path).await;
                return Err(TransferError::Transient(format!(
                    "Stream stalled (>{}s) for {}",
                    STALL_TIMEOUT.as_secs(),
                    url
                )));
            }
        };

        let chunk = match next_chunk {
            Ok(c) => c,
            Err(e) => {
                let _ = tokio::fs::remove_file(&tmp_path).await;
                return Err(TransferError::Transient(format!(
                    "Stream error for {}: {}",
                    url, e
                )));
            }
        };

        sha1_hasher.update(&chunk);
        sha512_hasher.update(&chunk);
        written_bytes += chunk.len() as u64;

        if let Err(e) = file.write_all(&chunk).await {
            let _ = tokio::fs::remove_file(&tmp_path).await;
            return Err(TransferError::Fatal(format!(
                "Failed to write chunk {:?}: {}",
                tmp_path, e
            )));
        }
    }

    file.flush()
        .await
        .map_err(|e| TransferError::Fatal(format!("Failed to flush buffer {:?}: {}", tmp_path, e)))?;
    drop(file);

    if let Some(exp_sz) = expected_size {
        if written_bytes != exp_sz {
            let _ = tokio::fs::remove_file(&tmp_path).await;
            return Err(TransferError::Transient(format!(
                "Size mismatch for {} (expected {}, got {})",
                url, exp_sz, written_bytes
            )));
        }
    }
    if let Some(expected) = expected_sha512 {
        let actual = format!("{:x}", sha512_hasher.finalize());
        if !actual.eq_ignore_ascii_case(expected) {
            let _ = tokio::fs::remove_file(&tmp_path).await;
            return Err(TransferError::Fatal(format!(
                "SHA-512 mismatch for {} (expected {}, got {})",
                url, expected, actual
            )));
        }
    }
    if let Some(expected) = expected_sha1 {
        let actual = format!("{:x}", sha1_hasher.finalize());
        if !actual.eq_ignore_ascii_case(expected) {
            let _ = tokio::fs::remove_file(&tmp_path).await;
            return Err(TransferError::Fatal(format!(
                "SHA-1 mismatch for {} (expected {}, got {})",
                url, expected, actual
            )));
        }
    }

    tokio::fs::rename(&tmp_path, dest)
        .await
        .map_err(|e| TransferError::Fatal(format!("Failed to move {:?} -> {:?}: {}", tmp_path, dest, e)))?;

    Ok(())
}

async fn download_file_verified_full(
    client: &Client,
    url: &str,
    dest: &Path,
    expected_sha512: Option<&str>,
    expected_sha1: Option<&str>,
    expected_size: Option<u64>,
    verified_hint: bool,
    deep_verify: bool,
) -> Result<(), String> {
    if dest.exists() {
        if !deep_verify {
            if let Some(exp_sz) = expected_size {
                if tokio::fs::metadata(dest)
                    .await
                    .map(|m| m.is_file() && m.len() == exp_sz)
                    .unwrap_or(false)
                {
                    return Ok(());
                }
            } else if verified_hint
                && tokio::fs::metadata(dest)
                    .await
                    .map(|m| m.is_file() && m.len() > 0)
                    .unwrap_or(false)
            {
                return Ok(());
            }
        }

        if expected_sha512.is_none() && expected_sha1.is_none() {
            if expected_size.is_none() {
                return Ok(());
            }
        } else if file_matches_hashes_async(
            dest.to_path_buf(),
            expected_sha512.map(String::from),
            expected_sha1.map(String::from),
        )
        .await
        {
            return Ok(());
        }
    }

    download_once_streaming(
        client,
        url,
        dest,
        "part",
        expected_sha512,
        expected_sha1,
        expected_size,
    )
    .await
    .map_err(TransferError::message)
}

async fn fetch_json_cached_conditional(
    client: &Client,
    url: &str,
    dest: &Path,
    ttl_secs: u64,
) -> Result<String, String> {
    let meta_path = dest.with_extension("meta.json");
    let now = now_unix_secs();

    let prev_meta: Option<ManifestValidatorMeta> = if meta_path.is_file() {
        tokio::fs::read_to_string(&meta_path)
            .await
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
    } else {
        None
    };

    if dest.is_file() {
        if let Some(ref m) = prev_meta {
            if now.saturating_sub(m.fetched_at) < ttl_secs {
                if let Ok(raw) = tokio::fs::read_to_string(dest).await {
                    return Ok(raw);
                }
            }
        }
    }

    let mut req = client.get(url);
    if dest.is_file() {
        if let Some(ref m) = prev_meta {
            if let Some(ref etag) = m.etag {
                req = req.header(reqwest::header::IF_NONE_MATCH, etag);
            }
            if let Some(ref lm) = m.last_modified {
                req = req.header(reqwest::header::IF_MODIFIED_SINCE, lm);
            }
        }
    }

    match req.send().await {
        Ok(resp) if resp.status() == StatusCode::NOT_MODIFIED && dest.is_file() => {
            let updated_meta = ManifestValidatorMeta {
                etag: prev_meta.as_ref().and_then(|m| m.etag.clone()),
                last_modified: prev_meta.as_ref().and_then(|m| m.last_modified.clone()),
                fetched_at: now,
            };
            if let Ok(mjson) = serde_json::to_string(&updated_meta) {
                let _ = tokio::fs::write(&meta_path, mjson).await;
            }
            tokio::fs::read_to_string(dest)
                .await
                .map_err(|e| format!("Cannot read cached {:?}: {}", dest, e))
        }
        Ok(resp) if resp.status().is_success() => {
            let etag = resp
                .headers()
                .get(reqwest::header::ETAG)
                .and_then(|v| v.to_str().ok())
                .map(String::from);
            let last_modified = resp
                .headers()
                .get(reqwest::header::LAST_MODIFIED)
                .and_then(|v| v.to_str().ok())
                .map(String::from);
            let body = resp
                .text()
                .await
                .map_err(|e| format!("Failed reading {}: {}", url, e))?;

            if let Some(parent) = dest.parent() {
                let _ = tokio::fs::create_dir_all(parent).await;
            }
            let tmp_path = dest.with_extension("json.part");
            tokio::fs::write(&tmp_path, &body)
                .await
                .map_err(|e| format!("Failed writing {:?}: {}", tmp_path, e))?;
            tokio::fs::rename(&tmp_path, dest)
                .await
                .map_err(|e| format!("Failed moving {:?}: {}", dest, e))?;

            let meta = ManifestValidatorMeta {
                etag,
                last_modified,
                fetched_at: now,
            };
            if let Ok(mjson) = serde_json::to_string(&meta) {
                let _ = tokio::fs::write(&meta_path, mjson).await;
            }
            Ok(body)
        }
        Ok(resp) => {
            if dest.is_file() {
                if let Ok(raw) = tokio::fs::read_to_string(dest).await {
                    return Ok(raw);
                }
            }
            Err(format!("HTTP {} while fetching {}", resp.status(), url))
        }
        Err(err) => {
            if dest.is_file() {
                if let Ok(raw) = tokio::fs::read_to_string(dest).await {
                    return Ok(raw);
                }
            }
            Err(format!("Network error fetching {}: {}", url, err))
        }
    }
}

async fn load_or_fetch_mojang_version_json(
    client: &Client,
    mc_version: &str,
) -> Result<MojangVersionJson, String> {
    let ver_dir = versions_dir()?.join(mc_version);
    let ver_json_path = ver_dir.join(format!("{}.json", mc_version));

    if ver_json_path.is_file() {
        let meta_path = ver_json_path.with_extension("meta.json");
        let is_fresh = tokio::fs::read_to_string(&meta_path)
            .await
            .ok()
            .and_then(|s| serde_json::from_str::<ManifestValidatorMeta>(&s).ok())
            .map(|m| now_unix_secs().saturating_sub(m.fetched_at) < MANIFEST_TTL_SECS)
            .unwrap_or(false);
        if is_fresh {
            if let Ok(raw) = tokio::fs::read_to_string(&ver_json_path).await {
                if let Ok(parsed) = serde_json::from_str::<MojangVersionJson>(&raw) {
                    return Ok(parsed);
                }
            }
        }
    }

    let manifest_cache_path = base_dir()?.join("cache").join("version_manifest_v2.json");
    match fetch_json_cached_conditional(client, MOJANG_MANIFEST_URL, &manifest_cache_path, MANIFEST_TTL_SECS).await {
        Ok(raw_manifest) => {
            let manifest: VersionManifest = serde_json::from_str(&raw_manifest)
                .map_err(|e| format!("Failed to parse Mojang version manifest: {}", e))?;
            if let Some(entry) = manifest.versions.iter().find(|v| v.id == mc_version) {
                download_file_verified_full(
                    client,
                    &entry.url,
                    &ver_json_path,
                    None,
                    entry.sha1.as_deref(),
                    None,
                    false,
                    false,
                )
                .await?;
                let meta = ManifestValidatorMeta {
                    etag: None,
                    last_modified: None,
                    fetched_at: now_unix_secs(),
                };
                if let Ok(mjson) = serde_json::to_string(&meta) {
                    let _ = tokio::fs::write(ver_json_path.with_extension("meta.json"), mjson).await;
                }
            } else if !ver_json_path.exists() {
                return Err(format!(
                    "Minecraft version '{}' not found in Mojang Piston API or locally at {:?}",
                    mc_version, ver_json_path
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

    let version_verified_marker = versions_dir()?.join(mc_version).join(".verified");
    let version_verified_hint = version_verified_marker.is_file();

    // 1. Download client.jar
    let client_jar = versions_dir()?
        .join(mc_version)
        .join(format!("{}.jar", mc_version));
    if let Some(downloads) = &version_json.downloads {
        if let Some(client_dl) = &downloads.client {
            emit_progress(app, "client", &format!("Verifying client.jar ({})...", mc_version), 10, 100);
            download_file_verified_full(
                &client,
                &client_dl.url,
                &client_jar,
                None,
                client_dl.sha1.as_deref(),
                client_dl.size,
                version_verified_hint,
                false,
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
    let mut download_tasks: Vec<BatchDownloadTask> = Vec::new();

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
                    download_tasks.push(BatchDownloadTask {
                        url: artifact.url.clone(),
                        dest,
                        sha1: artifact.sha1.clone(),
                        sha512: None,
                        expected_size: artifact.size,
                        verified_hint: version_verified_hint,
                    });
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
                            download_tasks.push(BatchDownloadTask {
                                url: native_art.url.clone(),
                                dest,
                                sha1: native_art.sha1.clone(),
                                sha512: None,
                                expected_size: native_art.size,
                                verified_hint: version_verified_hint,
                            });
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
                download_tasks.push(BatchDownloadTask {
                    url,
                    dest,
                    sha1: None,
                    sha512: None,
                    expected_size: None,
                    verified_hint: version_verified_hint,
                });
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
                download_tasks.push(BatchDownloadTask {
                    url,
                    dest,
                    sha1: flib.sha1,
                    sha512: None,
                    expected_size: None,
                    verified_hint: version_verified_hint,
                });
            }
        }
    }

    // Download all libraries concurrently with AIMD (16 -> 24)
    let total_libs = download_tasks.len() as u64;
    emit_progress(
        app,
        "libraries",
        &format!("Downloading and verifying {} libraries...", total_libs),
        0,
        total_libs.max(1),
    );

    download_batch_concurrent(app, &client, download_tasks, "libraries", "Libraries", 24).await?;

    // 4. Assets index & objects
    let mut asset_index_id = mc_version.clone();
    if let Some(asset_ref) = &version_json.asset_index {
        asset_index_id = asset_ref.id.clone();
        let index_path = shared_assets_dir()?
            .join("indexes")
            .join(format!("{}.json", asset_ref.id));

        emit_progress(app, "assets", "Fetching assets index...", 0, 100);
        download_file_verified_full(
            &client,
            &asset_ref.url,
            &index_path,
            None,
            asset_ref.sha1.as_deref(),
            None,
            version_verified_hint,
            false,
        )
        .await?;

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
                asset_tasks.push(BatchDownloadTask {
                    url,
                    dest,
                    sha1: Some(obj.hash.clone()),
                    sha512: None,
                    expected_size: Some(obj.size),
                    verified_hint: version_verified_hint,
                });
            }
        }

        download_batch_concurrent(app, &client, asset_tasks, "assets", "Game Assets", 64).await?;
    }

    let _ = tokio::fs::write(&version_verified_marker, now_unix_secs().to_string()).await;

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
        let list_cache_path = base_dir()?
            .join("cache")
            .join(format!("fabric-loader-list-{}.json", mc_version));
        match fetch_json_cached_conditional(client, &list_url, &list_cache_path, MANIFEST_TTL_SECS).await {
            Ok(raw) => {
                let entries: Vec<FabricLoaderEntry> = serde_json::from_str(&raw)
                    .map_err(|e| format!("Failed to parse Fabric Meta API: {}", e))?;
                entries
                    .iter()
                    .find(|e| e.loader.stable.unwrap_or(false))
                    .or_else(|| entries.first())
                    .map(|e| e.loader.version.clone())
                    .ok_or_else(|| format!("Fabric Loader does not yet support '{}'", mc_version))?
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

struct AimdPacer {
    start: usize,
    max: usize,
    limit: AtomicUsize,
    in_flight: AtomicUsize,
    clean_streak: AtomicUsize,
    notify: Notify,
}

impl AimdPacer {
    fn new(start: usize, max: usize) -> Self {
        let s = start.min(max).max(1);
        Self {
            start: s,
            max: max.max(1),
            limit: AtomicUsize::new(s),
            in_flight: AtomicUsize::new(0),
            clean_streak: AtomicUsize::new(0),
            notify: Notify::new(),
        }
    }

    async fn acquire(&self) -> AimdPermit<'_> {
        loop {
            let lim = self.limit.load(Ordering::Relaxed);
            let cur = self.in_flight.load(Ordering::Acquire);
            if cur < lim {
                if self
                    .in_flight
                    .compare_exchange_weak(cur, cur + 1, Ordering::AcqRel, Ordering::Relaxed)
                    .is_ok()
                {
                    return AimdPermit { pacer: self };
                }
                continue;
            }
            self.notify.notified().await;
        }
    }

    fn on_success(&self) {
        let streak = self.clean_streak.fetch_add(1, Ordering::Relaxed) + 1;
        if streak >= 24 {
            self.clean_streak.store(0, Ordering::Relaxed);
            let cur = self.limit.load(Ordering::Relaxed);
            if cur < self.max {
                let next = (cur + 8).min(self.max);
                self.limit.store(next, Ordering::Relaxed);
                self.notify.notify_waiters();
            }
        }
    }

    fn on_pressure(&self) {
        self.clean_streak.store(0, Ordering::Relaxed);
        self.limit.store(self.start, Ordering::Relaxed);
    }
}

struct AimdPermit<'a> {
    pacer: &'a AimdPacer,
}

impl Drop for AimdPermit<'_> {
    fn drop(&mut self) {
        self.pacer.in_flight.fetch_sub(1, Ordering::Release);
        self.pacer.notify.notify_one();
    }
}

struct RetryBudget {
    tokens: Mutex<i64>,
}

impl RetryBudget {
    fn new() -> Self {
        Self {
            tokens: Mutex::new(1000),
        }
    }

    fn refill(&self) {
        if let Ok(mut t) = self.tokens.lock() {
            *t = (*t + 200).min(10000);
        }
    }

    fn try_consume(&self) -> bool {
        if let Ok(mut t) = self.tokens.lock() {
            if *t >= 500 {
                *t -= 500;
                return true;
            }
        }
        false
    }
}

async fn execute_task_with_hedge_and_retries(
    client: &Client,
    task: &BatchDownloadTask,
    pacer: &AimdPacer,
    budget: &RetryBudget,
    remaining_estimate: &AtomicU64,
    tail_threshold: u64,
) -> Result<(), String> {
    // Fast-path check before touching network or retry budget
    if task.dest.exists() {
        if let Some(exp_sz) = task.expected_size {
            if tokio::fs::metadata(&task.dest)
                .await
                .map(|m| m.is_file() && m.len() == exp_sz)
                .unwrap_or(false)
            {
                return Ok(());
            }
        } else if task.verified_hint
            && tokio::fs::metadata(&task.dest)
                .await
                .map(|m| m.is_file() && m.len() > 0)
                .unwrap_or(false)
        {
            return Ok(());
        } else if task.sha1.is_some() || task.sha512.is_some() {
            if file_matches_hashes_async(
                task.dest.clone(),
                task.sha512.clone(),
                task.sha1.clone(),
            )
            .await
            {
                return Ok(());
            }
        } else {
            return Ok(());
        }
    }

    for attempt in 0..3u32 {
        let is_tail = remaining_estimate.load(Ordering::Relaxed) <= tail_threshold;
        let res = if is_tail && attempt == 0 {
            let spare = spare_http_client();
            let primary_fut = download_once_streaming(
                client,
                &task.url,
                &task.dest,
                "part",
                task.sha512.as_deref(),
                task.sha1.as_deref(),
                task.expected_size,
            );
            tokio::pin!(primary_fut);

            tokio::select! {
                r = &mut primary_fut => r,
                _ = tokio::time::sleep(HEDGE_DELAY) => {
                    let hedge_fut = download_once_streaming(
                        &spare,
                        &task.url,
                        &task.dest,
                        "hedge.part",
                        task.sha512.as_deref(),
                        task.sha1.as_deref(),
                        task.expected_size,
                    );
                    tokio::select! {
                        r = &mut primary_fut => r,
                        r = hedge_fut => r,
                    }
                }
            }
        } else {
            download_once_streaming(
                client,
                &task.url,
                &task.dest,
                "part",
                task.sha512.as_deref(),
                task.sha1.as_deref(),
                task.expected_size,
            )
            .await
        };

        match res {
            Ok(()) => {
                pacer.on_success();
                budget.refill();
                return Ok(());
            }
            Err(TransferError::Fatal(msg)) => return Err(msg),
            Err(TransferError::RateLimited(retry_after, msg)) => {
                pacer.on_pressure();
                if attempt == 2 || !budget.try_consume() {
                    return Err(msg);
                }
                let wait = retry_after.unwrap_or_else(|| Duration::from_secs(2u64.pow(attempt + 1)));
                tokio::time::sleep(wait).await;
            }
            Err(TransferError::Transient(msg)) => {
                pacer.on_pressure();
                if attempt == 2 || !budget.try_consume() {
                    return Err(msg);
                }
                tokio::time::sleep(Duration::from_millis(350 * (attempt as u64 + 1))).await;
            }
        }
    }

    Err(format!("Exhausted retries for {}", task.url))
}

async fn download_batch_concurrent(
    app: &AppHandle,
    client: &Client,
    tasks: Vec<BatchDownloadTask>,
    stage: &str,
    label: &str,
    max_concurrency: usize,
) -> Result<(), String> {
    let total = tasks.len() as u64;
    if total == 0 {
        emit_progress(app, stage, &format!("{}: up to date", label), 1, 1);
        return Ok(());
    }

    let pacer = Arc::new(AimdPacer::new(16, max_concurrency));
    let budget = Arc::new(RetryBudget::new());
    let completed = Arc::new(AtomicU64::new(0));
    let remaining = Arc::new(AtomicU64::new(total));
    let tail_threshold = (total / 20).max(1);
    let mut handles = Vec::with_capacity(tasks.len());

    for task in tasks {
        let pacer = Arc::clone(&pacer);
        let budget = Arc::clone(&budget);
        let client = client.clone();
        let app = app.clone();
        let completed = Arc::clone(&completed);
        let remaining = Arc::clone(&remaining);
        let stage = stage.to_string();
        let label = label.to_string();

        handles.push(tokio::spawn(async move {
            let _permit = pacer.acquire().await;
            let res = execute_task_with_hedge_and_retries(
                &client,
                &task,
                &pacer,
                &budget,
                &remaining,
                tail_threshold,
            )
            .await;
            remaining.fetch_sub(1, Ordering::Relaxed);
            res?;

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
