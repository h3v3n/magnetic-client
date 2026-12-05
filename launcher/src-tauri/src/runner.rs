use crate::accounts::{AccountType, get_active_account_sync};
use crate::config::{
    get_active_profile_sync, load_config_sync, load_profiles_sync, shared_assets_dir,
    shared_libraries_dir, Profile,
};
use crate::cosmetics::selected_cosmetics_path;
use crate::installer::{emit_progress, ensure_minecraft_and_fabric};
use crate::modrinth::{prepare_instance, sync_default_optimization_mods};
use serde::Serialize;
use sha1::{Digest, Sha1};
use std::fs::{self, File};
use std::io;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::time::UNIX_EPOCH;
use tauri::{AppHandle, Emitter, Manager};
use tokio::io::{AsyncBufReadExt, BufReader};
use tokio::process::Command;
use zip::ZipArchive;

#[derive(Debug, Clone, Serialize)]
pub struct GameStatusEvent {
    pub status: String, // "preparing" | "running" | "exited" | "error"
    pub profile_id: String,
    pub exit_code: Option<i32>,
    pub message: String,
}

fn emit_log(app: &AppHandle, line: &str) {
    let _ = app.emit("game-log", line.to_string());
}

fn emit_status(
    app: &AppHandle,
    status: &str,
    profile_id: &str,
    exit_code: Option<i32>,
    message: &str,
) {
    let _ = app.emit(
        "game-status",
        GameStatusEvent {
            status: status.to_string(),
            profile_id: profile_id.to_string(),
            exit_code,
            message: message.to_string(),
        },
    );
}

fn resolve_profile(profile_id: Option<String>) -> Result<Profile, String> {
    if let Some(id) = profile_id {
        let profiles = load_profiles_sync()?;
        profiles
            .into_iter()
            .find(|p| p.id == id)
            .ok_or_else(|| format!("Profile '{}' not found", id))
    } else {
        get_active_profile_sync()
    }
}

fn is_native_library_file(name: &str) -> bool {
    let lower = name.to_lowercase();
    lower.ends_with(".so")
        || lower.contains(".so.")
        || lower.ends_with(".dll")
        || lower.ends_with(".dylib")
        || lower.ends_with(".jnilib")
}

fn extract_natives(jar_paths: &[PathBuf], natives_dir: &Path) -> Result<usize, String> {
    fs::create_dir_all(natives_dir).map_err(|e| e.to_string())?;
    let mut extracted = 0usize;

    for jar in jar_paths {
        if !jar.is_file() {
            continue;
        }
        let file = match File::open(jar) {
            Ok(f) => f,
            Err(_) => continue,
        };
        let mut archive = match ZipArchive::new(file) {
            Ok(a) => a,
            Err(_) => continue,
        };

        for i in 0..archive.len() {
            let mut entry = match archive.by_index(i) {
                Ok(e) => e,
                Err(_) => continue,
            };
            if entry.is_dir() {
                continue;
            }
            let entry_name = entry.name().to_string();
            if entry_name.starts_with("META-INF/") || !is_native_library_file(&entry_name) {
                continue;
            }
            let Some(file_name) = Path::new(&entry_name).file_name() else {
                continue;
            };
            let dest = natives_dir.join(file_name);
            let mut out = File::create(&dest)
                .map_err(|e| format!("Failed to extract native library {:?}: {}", dest, e))?;
            io::copy(&mut entry, &mut out)
                .map_err(|e| format!("Failed to copy native library {:?}: {}", dest, e))?;
            extracted += 1;
        }
    }

    Ok(extracted)
}

fn compute_natives_manifest(jar_paths: &[PathBuf]) -> String {
    let mut entries: Vec<String> = jar_paths
        .iter()
        .filter(|p| p.is_file())
        .map(|p| {
            let meta = fs::metadata(p).ok();
            let len = meta.as_ref().map(|m| m.len()).unwrap_or(0);
            let mtime = meta
                .and_then(|m| m.modified().ok())
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_secs())
                .unwrap_or(0);
            let name = p
                .file_name()
                .map(|n| n.to_string_lossy().to_string())
                .unwrap_or_else(|| p.to_string_lossy().to_string());
            format!("{}:{}:{}", name, len, mtime)
        })
        .collect();
    entries.sort();
    let mut hasher = Sha1::new();
    for e in entries {
        hasher.update(e.as_bytes());
        hasher.update(b"\n");
    }
    format!("{:x}", hasher.finalize())
}

fn natives_dir_has_extracted_libs(natives_dir: &Path) -> bool {
    let Ok(entries) = fs::read_dir(natives_dir) else {
        return false;
    };
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        if entry.path().is_file() && is_native_library_file(&name) {
            return true;
        }
    }
    false
}

async fn extract_natives_if_needed(
    jar_paths: Vec<PathBuf>,
    natives_dir: PathBuf,
) -> Result<(usize, bool), String> {
    tokio::task::spawn_blocking(move || {
        fs::create_dir_all(&natives_dir).map_err(|e| e.to_string())?;
        let manifest_path = natives_dir.join(".extracted-manifest");
        let expected_manifest = compute_natives_manifest(&jar_paths);

        if manifest_path.is_file() {
            if let Ok(existing) = fs::read_to_string(&manifest_path) {
                if existing.trim() == expected_manifest
                    && (jar_paths.is_empty() || natives_dir_has_extracted_libs(&natives_dir))
                {
                    return Ok((0, true));
                }
            }
        }

        let extracted = extract_natives(&jar_paths, &natives_dir)?;
        let _ = fs::write(&manifest_path, &expected_manifest);
        Ok((extracted, false))
    })
    .await
    .map_err(|e| format!("Natives extraction task failed: {}", e))?
}

#[tauri::command]
pub async fn launch_game(app: AppHandle, profile_id: Option<String>) -> Result<String, String> {
    let mut config = load_config_sync()?;
    let profile = resolve_profile(profile_id)?;
    let account = get_active_account_sync().ok_or_else(|| {
        "No active Minecraft account. Add an Offline or Microsoft account in the Accounts menu."
            .to_string()
    })?;

    emit_status(
        &app,
        "preparing",
        &profile.id,
        None,
        &format!("Preparing {}...", profile.name),
    );
    emit_log(
        &app,
        &format!(
            "[Magnetic] Launching profile '{}' (MC {}, loader: {}) as {}",
            profile.name, profile.mc_version, profile.loader, account.username
        ),
    );

    // 0. Ensure a Java 25+ runtime (auto-downloads a portable Temurin JRE when none is installed)
    if let Err(err) = ensure_java_runtime(&app, &mut config).await {
        emit_status(&app, "error", &profile.id, None, &err);
        emit_log(&app, &format!("[Magnetic][ERROR] {}", err));
        return Err(err);
    }

    // 1. Ensure Minecraft & Fabric files
    let launch_data = match ensure_minecraft_and_fabric(&app, &profile).await {
        Ok(data) => data,
        Err(err) => {
            emit_status(&app, "error", &profile.id, None, &err);
            emit_log(&app, &format!("[Magnetic][ERROR] {}", err));
            return Err(err);
        }
    };

    crate::config::touch_profile_last_played(&profile.id);
    if profile.loader.eq_ignore_ascii_case("fabric") {
        if let Err(err) = crate::config::seed_profile_default_configs(
            Path::new(&profile.game_dir),
            &profile.mc_version,
        ) {
            emit_log(&app, &format!("[Magnetic][WARN] Config seed failed: {}", err));
        }
    }
    // 1.5 Ensure bundled Magnetic Reworked client jar is synced by SHA-1 and bridge.json is up to date
    crate::bridge::sync_bridge_from_launcher_state();
    let app_prep = app.clone();
    let prof_prep = profile.clone();
    match tokio::task::spawn_blocking(move || prepare_instance(&app_prep, &prof_prep))
        .await
        .map_err(|e| format!("Instance preparation task failed: {}", e))?
    {
        Ok(true) => emit_log(
            &app,
            &format!("[Magnetic] Client magnetic-reworked-{}.jar ready in mods/.", profile.mc_version),
        ),
        Ok(false) => {}
        Err(err) => emit_log(&app, &format!("[Magnetic][WARN] Failed to copy bundled client: {}", err)),
    }

    // 2. Optimization pack sync for Magnetic 26.1.2 / 26.3 Fabric profiles
    let is_split_26_1_2 = crate::modrinth::is_split_26_1_2_profile(&profile);
    let mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    let sync_marker = if is_split_26_1_2 {
        crate::modrinth::split_mods_root(&profile).join(".magnetic-optimization-synced")
    } else {
        mods_dir.join(".magnetic-optimization-synced")
    };
    if is_split_26_1_2 {
        let _ = crate::config::seed_profile_default_configs(
            Path::new(&profile.game_dir),
            &profile.mc_version,
        );
    }
    let needs_sync = !sync_marker.exists()
        || !fs::read_to_string(&sync_marker)
            .map(|c| c.contains(crate::modrinth::OPTIMIZATION_PACK_VERSION))
            .unwrap_or(false);
    let is_magnetic_fabric = profile.loader == "fabric"
        && (profile.mc_version == "26.3" || profile.mc_version == "26.1.2")
        && (profile.is_default || profile.custom_client_jar.is_some());
    if is_magnetic_fabric && needs_sync {
        emit_log(
            &app,
            "[Magnetic] Syncing optimization mod pack for profile...",
        );
        match sync_default_optimization_mods(app.clone(), Some(profile.id.clone())).await {
            Ok(report) => {
                emit_log(
                    &app,
                    &format!(
                        "[Magnetic] Synced mods (installed: {}, skipped: {}, Magnetic Reworked client: {})",
                        report.installed.len(),
                        report.skipped.len(),
                        if report.magnetic_client_detected { "detected" } else { "missing .jar" }
                    ),
                );
                for warn in report.warnings {
                    emit_log(&app, &format!("[Magnetic][WARN] {}", warn));
                }
            }
            Err(err) => {
                emit_log(
                    &app,
                    &format!("[Magnetic][WARN] Optimization mod sync partially failed: {}", err),
                );
            }
        }
    }

    // 3. Extract native LWJGL libraries
    let natives_dir = PathBuf::from(&profile.game_dir).join("natives");
    let mut native_candidates = launch_data.native_jars.clone();
    for jar in &launch_data.classpath_jars {
        let name = jar.to_string_lossy().to_lowercase();
        if name.contains("natives") {
            native_candidates.push(jar.clone());
        }
    }
    emit_progress(&app, "natives", "Checking LWJGL native libraries...", 92, 100);
    let (extracted_count, skipped_natives) =
        extract_natives_if_needed(native_candidates, natives_dir.clone()).await?;
    if skipped_natives {
        emit_log(&app, "[Magnetic] LWJGL native libraries up to date (manifest hit).");
    } else {
        emit_log(
            &app,
            &format!(
                "[Magnetic] Extracted {} native files to {:?}",
                extracted_count, natives_dir
            ),
        );
    }

    // 4. Build classpath
    let cp_sep = if cfg!(windows) { ";" } else { ":" };
    let mut cp_entries: Vec<String> = launch_data
        .classpath_jars
        .iter()
        .map(|p| p.to_string_lossy().to_string())
        .collect();
    cp_entries.push(launch_data.client_jar.to_string_lossy().to_string());
    let classpath = cp_entries.join(cp_sep);

    // 5. Build JVM arguments
    let cosmetics_path = selected_cosmetics_path()?;
    let libs_dir = shared_libraries_dir()?;
    let assets_dir = shared_assets_dir()?;

    let mut jvm_args: Vec<String> = vec![
        format!("-Xms{}M", config.min_ram_mb),
        format!("-Xmx{}M", config.max_ram_mb),
        format!("-Djava.library.path={}", natives_dir.to_string_lossy()),
        "-Dmagnetic.launcher=true".to_string(),
        format!("-Dmagnetic.profile={}", profile.id),
        format!("-Dmagnetic.cosmetics={}", cosmetics_path.to_string_lossy()),
    ];

    if is_split_26_1_2 {
        let common_dir = crate::modrinth::split_common_dir(&profile);
        let backend_dir = crate::modrinth::split_backend_dir(&profile, &profile.renderer_backend);
        let add_mods_val = format!(
            "{}{}{}",
            common_dir.to_string_lossy(),
            cp_sep,
            backend_dir.to_string_lossy()
        );
        jvm_args.push(format!("-Dfabric.addMods={}", add_mods_val));
        emit_log(
            &app,
            &format!(
                "[Magnetic] Renderer backend: {} (-Dfabric.addMods={})",
                if profile.renderer_backend == "vulkan" { "Vulkan" } else { "OpenGL" },
                add_mods_val
            ),
        );
    }

    let java_major = crate::config::detect_java_major_for_path(&config.java_path);
    for arg in crate::config::fit_jvm_args(&config.jvm_args, java_major, config.max_ram_mb) {
        if !arg.is_empty() {
            jvm_args.push(arg);
        }
    }

    for extra in &launch_data.extra_jvm_args {
        let resolved = extra
            .replace("${library_directory}", &libs_dir.to_string_lossy())
            .replace("${classpath_separator}", cp_sep)
            .replace("${version_name}", &profile.mc_version);
        if !resolved.is_empty() && !jvm_args.contains(&resolved) {
            jvm_args.push(resolved);
        }
    }

    jvm_args.push("-cp".to_string());
    jvm_args.push(classpath);
    jvm_args.push(launch_data.main_class.clone());

    // 6. Build Minecraft game arguments
    let user_type = match account.account_type {
        AccountType::Microsoft => "msa",
        AccountType::Offline => "legacy",
    };
    let access_token = account.access_token.unwrap_or_else(|| "0".to_string());

    let game_args: Vec<String> = vec![
        "--username".to_string(),
        account.username.clone(),
        "--version".to_string(),
        profile.mc_version.clone(),
        "--gameDir".to_string(),
        profile.game_dir.clone(),
        "--assetsDir".to_string(),
        assets_dir.to_string_lossy().to_string(),
        "--assetIndex".to_string(),
        launch_data.asset_index_id.clone(),
        "--uuid".to_string(),
        account.uuid.clone(),
        "--accessToken".to_string(),
        access_token,
        "--userType".to_string(),
        user_type.to_string(),
        "--versionType".to_string(),
        "Magnetic Reworked".to_string(),
    ];

    emit_progress(&app, "launching", "Starting Java process...", 100, 100);
    emit_log(
        &app,
        &format!("[Magnetic] Java: {} | MainClass: {}", config.java_path, launch_data.main_class),
    );

    let mut std_cmd = {
        #[cfg(target_os = "linux")]
        {
            if let Some(gamemode) = find_gamemoderun() {
                emit_log(
                    &app,
                    &format!("[Magnetic] GameMode enabled ({})", gamemode.display()),
                );
                let mut cmd = std::process::Command::new(gamemode);
                cmd.arg(&config.java_path);
                cmd
            } else {
                std::process::Command::new(&config.java_path)
            }
        }
        #[cfg(not(target_os = "linux"))]
        {
            std::process::Command::new(&config.java_path)
        }
    };
    std_cmd
        .args(&jvm_args)
        .args(&game_args)
        .current_dir(&profile.game_dir)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        std_cmd.creation_flags(0x08000000);
    }
    let mut child = Command::from(std_cmd)
        .spawn()
        .map_err(|e| {
            let msg = format!("Failed to start Java process ({}): {}", config.java_path, e);
            emit_status(&app, "error", &profile.id, None, &msg);
            msg
        })?;

    emit_status(
        &app,
        "running",
        &profile.id,
        None,
        &format!("Game running ({})", profile.name),
    );

    if config.close_on_launch {
        if let Some(win) = app.get_webview_window("main") {
            let _ = win.hide();
        }
    }

    let stdout = child.stdout.take();
    let stderr = child.stderr.take();
    let app_out = app.clone();
    let app_err = app.clone();

    if let Some(out) = stdout {
        tokio::spawn(async move {
            let mut lines = BufReader::new(out).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                emit_log(&app_out, &line);
            }
        });
    }

    if let Some(err) = stderr {
        tokio::spawn(async move {
            let mut lines = BufReader::new(err).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                emit_log(&app_err, &format!("[STDERR] {}", line));
            }
        });
    }

    let app_wait = app.clone();
    let prof_id = profile.id.clone();
    let restore_window = config.close_on_launch;
    tokio::spawn(async move {
        match child.wait().await {
            Ok(status) => {
                let code = status.code();
                emit_log(
                    &app_wait,
                    &format!("[Magnetic] Game process exited (code: {:?})", code),
                );
                emit_status(
                    &app_wait,
                    "exited",
                    &prof_id,
                    code,
                    &format!("Game exited (code {:?})", code),
                );
            }
            Err(e) => {
                emit_status(&app_wait, "error", &prof_id, None, &e.to_string());
            }
        }
        if restore_window {
            if let Some(win) = app_wait.get_webview_window("main") {
                let _ = win.show();
                let _ = win.set_focus();
            }
        }
    });

    Ok("Uruchomiono Minecraft".to_string())
}

#[cfg(target_os = "linux")]
fn find_gamemoderun() -> Option<PathBuf> {
    if let Ok(path_var) = std::env::var("PATH") {
        for dir in std::env::split_paths(&path_var) {
            let candidate = dir.join("gamemoderun");
            if candidate.is_file() {
                return Some(candidate);
            }
        }
    }
    let fallback = PathBuf::from("/usr/bin/gamemoderun");
    if fallback.is_file() {
        Some(fallback)
    } else {
        None
    }
}

// ==================== Portable Java 25 runtime (Eclipse Temurin via Adoptium) ====================

const ADOPTIUM_API: &str = "https://api.adoptium.net/v3";
const JAVA_STAGE: &str = "java";

/// Serializes concurrent launches so the runtime is downloaded at most once.
static JAVA_RUNTIME_LOCK: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

fn adoptium_os() -> Result<&'static str, String> {
    if cfg!(target_os = "windows") {
        Ok("windows")
    } else if cfg!(target_os = "linux") {
        Ok("linux")
    } else {
        Err(format!(
            "Automatic Java {} download is not supported on {} – install Java {} manually.",
            crate::config::REQUIRED_JAVA_MAJOR,
            std::env::consts::OS,
            crate::config::REQUIRED_JAVA_MAJOR
        ))
    }
}

fn adoptium_arch() -> Result<&'static str, String> {
    match std::env::consts::ARCH {
        "x86_64" => Ok("x64"),
        "aarch64" => Ok("aarch64"),
        other => Err(format!(
            "Automatic Java download is not supported on CPU architecture '{}'.",
            other
        )),
    }
}

/// Makes sure `config.java_path` points at Java >= 25. Order: current setting → any detected
/// installation → download of a portable Temurin JRE into `~/.magnetic-client/runtime/java-25`.
/// Persists the chosen path in the launcher config.
pub async fn ensure_java_runtime(
    app: &AppHandle,
    config: &mut crate::config::LauncherConfig,
) -> Result<(), String> {
    let required = crate::config::REQUIRED_JAVA_MAJOR;
    let _guard = JAVA_RUNTIME_LOCK.lock().await;

    let current = config.java_path.clone();
    let (current_major, detected) = tokio::task::spawn_blocking(move || {
        let major = crate::config::detect_java_major_for_path(&current);
        let detected = if major.is_some_and(|m| m >= required) {
            Vec::new()
        } else {
            crate::config::detect_java_installations_sync()
        };
        (major, detected)
    })
    .await
    .map_err(|e| format!("Java detection task failed: {}", e))?;

    if current_major.is_some_and(|m| m >= required) {
        return Ok(());
    }

    let new_path = if let Some(found) = crate::config::find_compatible_java(&detected) {
        emit_log(
            app,
            &format!(
                "[Magnetic] Configured Java ({}) is not Java {}+, switching to detected {} {} at {}",
                config.java_path, required, found.vendor, found.version, found.path
            ),
        );
        found.path.clone()
    } else {
        emit_log(
            app,
            &format!(
                "[Magnetic] No Java {}+ installation found – downloading portable Eclipse Temurin JRE {}...",
                required, required
            ),
        );
        let path = download_java_runtime(app).await?;
        path.to_string_lossy().to_string()
    };

    config.java_path = new_path;
    let mut stored = crate::config::load_config_sync().unwrap_or_else(|_| config.clone());
    stored.java_path = config.java_path.clone();
    crate::config::save_config_sync(&stored)?;
    emit_log(app, &format!("[Magnetic] java_path set to {}", config.java_path));
    Ok(())
}

/// Optional SHA-256 of the latest GA JRE package, from the Adoptium assets API.
async fn fetch_adoptium_checksum(client: &reqwest::Client, os: &str, arch: &str) -> Option<String> {
    let url = format!(
        "{}/assets/latest/{}/hotspot?architecture={}&image_type=jre&os={}&vendor=eclipse",
        ADOPTIUM_API,
        crate::config::REQUIRED_JAVA_MAJOR,
        arch,
        os
    );
    let resp = client.get(&url).send().await.ok()?.error_for_status().ok()?;
    let json: serde_json::Value = resp.json().await.ok()?;
    json.as_array()?
        .iter()
        .find_map(|a| a.pointer("/binary/package/checksum")?.as_str().map(|s| s.to_lowercase()))
}

async fn download_java_runtime(app: &AppHandle) -> Result<PathBuf, String> {
    use futures_util::StreamExt;
    use sha2::{Digest as _, Sha256};
    use tokio::io::AsyncWriteExt;

    let required = crate::config::REQUIRED_JAVA_MAJOR;
    let os = adoptium_os()?;
    let arch = adoptium_arch()?;
    let target_dir = crate::config::java_runtime_dir()?;
    let runtime_root = target_dir
        .parent()
        .map(Path::to_path_buf)
        .ok_or_else(|| "Invalid runtime directory".to_string())?;
    tokio::fs::create_dir_all(&runtime_root)
        .await
        .map_err(|e| format!("Failed to create {:?}: {}", runtime_root, e))?;

    let is_zip = os == "windows";
    let archive_path = runtime_root.join(if is_zip { ".java-25-download.zip" } else { ".java-25-download.tar.gz" });
    let url = format!(
        "{}/binary/latest/{}/ga/{}/{}/jre/hotspot/normal/eclipse",
        ADOPTIUM_API, required, os, arch
    );

    let client = crate::installer::build_http_client()?;
    let expected_sha256 = fetch_adoptium_checksum(&client, os, arch).await;

    emit_progress(app, JAVA_STAGE, &format!("Downloading Java {} ({}/{})...", required, os, arch), 0, 100);
    let response = client
        .get(&url)
        .send()
        .await
        .and_then(|r| r.error_for_status())
        .map_err(|e| format!("Java {} download failed ({}): {}", required, url, e))?;
    let total = response.content_length().unwrap_or(0);

    let mut file = tokio::fs::File::create(&archive_path)
        .await
        .map_err(|e| format!("Failed to create {:?}: {}", archive_path, e))?;
    let mut hasher = Sha256::new();
    let mut written: u64 = 0;
    let mut last_percent: u64 = u64::MAX;
    let mut stream = response.bytes_stream();
    loop {
        let next = match tokio::time::timeout(std::time::Duration::from_secs(30), stream.next()).await {
            Ok(n) => n,
            Err(_) => {
                drop(file);
                let _ = tokio::fs::remove_file(&archive_path).await;
                return Err(format!("Java {} download stalled (no data for 30 s)", required));
            }
        };
        let Some(chunk) = next else { break };
        let chunk = match chunk {
            Ok(c) => c,
            Err(e) => {
                drop(file);
                let _ = tokio::fs::remove_file(&archive_path).await;
                return Err(format!("Java {} download interrupted: {}", required, e));
            }
        };
        hasher.update(&chunk);
        if let Err(e) = file.write_all(&chunk).await {
            drop(file);
            let _ = tokio::fs::remove_file(&archive_path).await;
            return Err(format!("Failed to write Java archive: {}", e));
        }
        written += chunk.len() as u64;
        if total > 0 {
            // Download = 0..90 %, extraction = 90..100 %
            let percent = written * 90 / total;
            if percent != last_percent {
                last_percent = percent;
                emit_progress(
                    app,
                    JAVA_STAGE,
                    &format!(
                        "Downloading Java {}: {:.1} / {:.1} MB",
                        required,
                        written as f64 / 1_048_576.0,
                        total as f64 / 1_048_576.0
                    ),
                    percent,
                    100,
                );
            }
        }
    }
    file.flush().await.map_err(|e| format!("Failed to write Java archive: {}", e))?;
    drop(file);

    let actual = hasher
        .finalize()
        .iter()
        .map(|b| format!("{:02x}", b))
        .collect::<String>();
    match &expected_sha256 {
        Some(expected) if *expected != actual => {
            let _ = tokio::fs::remove_file(&archive_path).await;
            return Err(format!(
                "Java {} archive checksum mismatch (expected {}, got {}). Try again later.",
                required, expected, actual
            ));
        }
        Some(_) => emit_log(app, "[Magnetic] Java archive SHA-256 verified."),
        None => emit_log(app, "[Magnetic][WARN] Could not fetch Adoptium checksum – skipping SHA-256 verification."),
    }

    emit_progress(app, JAVA_STAGE, &format!("Extracting Java {}...", required), 92, 100);
    let archive = archive_path.clone();
    let target = target_dir.clone();
    let extract_result = tokio::task::spawn_blocking(move || install_java_archive(&archive, &target, is_zip))
        .await
        .map_err(|e| format!("Java extraction task failed: {}", e))?;
    let _ = tokio::fs::remove_file(&archive_path).await;
    let java_bin = extract_result?;

    let bin = java_bin.clone();
    let major = tokio::task::spawn_blocking(move || {
        crate::config::detect_java_major_for_path(&bin.to_string_lossy())
    })
    .await
    .ok()
    .flatten();
    if !major.is_some_and(|m| m >= required) {
        return Err(format!(
            "Downloaded Java runtime at {:?} did not report Java {}+ (got {:?}).",
            java_bin, required, major
        ));
    }

    emit_progress(app, JAVA_STAGE, &format!("Java {} ready", required), 100, 100);
    emit_log(app, &format!("[Magnetic] Portable Java {} installed: {:?}", required, java_bin));
    Ok(java_bin)
}

/// Strips the archive's top-level folder (e.g. `jdk-25.0.1+8-jre/`) and rejects unsafe paths.
fn strip_top_component(path: &Path) -> Option<PathBuf> {
    use std::path::Component;
    let mut comps = path.components();
    match comps.next()? {
        Component::Normal(_) => {}
        _ => return None,
    }
    let mut out = PathBuf::new();
    for c in comps {
        match c {
            Component::Normal(part) => out.push(part),
            Component::CurDir => {}
            _ => return None,
        }
    }
    Some(out)
}

/// Extracts into a staging dir next to `target`, then atomically swaps it in. Returns `bin/java`.
fn install_java_archive(archive: &Path, target: &Path, is_zip: bool) -> Result<PathBuf, String> {
    let parent = target.parent().ok_or_else(|| "Invalid runtime directory".to_string())?;
    let staging = parent.join(".java-25-staging");
    if staging.exists() {
        fs::remove_dir_all(&staging).map_err(|e| format!("Failed to clean {:?}: {}", staging, e))?;
    }
    fs::create_dir_all(&staging).map_err(|e| format!("Failed to create {:?}: {}", staging, e))?;

    let result = if is_zip {
        extract_java_zip(archive, &staging)
    } else {
        extract_java_tar_gz(archive, &staging)
    };
    if let Err(e) = result {
        let _ = fs::remove_dir_all(&staging);
        return Err(e);
    }

    let bin_name = if cfg!(windows) { "java.exe" } else { "java" };
    if !staging.join("bin").join(bin_name).is_file() {
        let _ = fs::remove_dir_all(&staging);
        return Err("Downloaded Java archive has no bin/java – unexpected layout.".to_string());
    }

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        if let Ok(entries) = fs::read_dir(staging.join("bin")) {
            for entry in entries.flatten() {
                let p = entry.path();
                if p.is_file() {
                    if let Ok(meta) = fs::metadata(&p) {
                        let mut perms = meta.permissions();
                        perms.set_mode(perms.mode() | 0o755);
                        let _ = fs::set_permissions(&p, perms);
                    }
                }
            }
        }
        // jspawnhelper is required by ProcessBuilder on Linux
        let helper = staging.join("lib").join("jspawnhelper");
        if let Ok(meta) = fs::metadata(&helper) {
            let mut perms = meta.permissions();
            perms.set_mode(perms.mode() | 0o755);
            let _ = fs::set_permissions(&helper, perms);
        }
    }

    if target.exists() {
        fs::remove_dir_all(target).map_err(|e| format!("Failed to replace old runtime {:?}: {}", target, e))?;
    }
    fs::rename(&staging, target).map_err(|e| format!("Failed to move Java runtime into {:?}: {}", target, e))?;
    Ok(target.join("bin").join(bin_name))
}

fn extract_java_zip(archive: &Path, dest: &Path) -> Result<(), String> {
    let file = File::open(archive).map_err(|e| format!("Failed to open Java archive: {}", e))?;
    let mut zip = ZipArchive::new(file).map_err(|e| format!("Invalid Java zip archive: {}", e))?;
    for i in 0..zip.len() {
        let mut entry = zip.by_index(i).map_err(|e| format!("Corrupted Java zip archive: {}", e))?;
        let Some(name) = entry.enclosed_name() else { continue };
        let Some(rel) = strip_top_component(&name) else { continue };
        if rel.as_os_str().is_empty() {
            continue;
        }
        let out = dest.join(rel);
        if entry.is_dir() {
            fs::create_dir_all(&out).map_err(|e| format!("Failed to create {:?}: {}", out, e))?;
            continue;
        }
        if let Some(p) = out.parent() {
            fs::create_dir_all(p).map_err(|e| format!("Failed to create {:?}: {}", p, e))?;
        }
        let mut f = File::create(&out).map_err(|e| format!("Failed to write {:?}: {}", out, e))?;
        io::copy(&mut entry, &mut f).map_err(|e| format!("Failed to extract {:?}: {}", out, e))?;
        #[cfg(unix)]
        if let Some(mode) = entry.unix_mode() {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&out, fs::Permissions::from_mode(mode));
        }
    }
    Ok(())
}

fn extract_java_tar_gz(archive: &Path, dest: &Path) -> Result<(), String> {
    let file = File::open(archive).map_err(|e| format!("Failed to open Java archive: {}", e))?;
    let gz = flate2::read::GzDecoder::new(io::BufReader::new(file));
    let mut tar = tar::Archive::new(gz);
    tar.set_preserve_permissions(true);
    let entries = tar.entries().map_err(|e| format!("Invalid Java tar.gz archive: {}", e))?;
    for entry in entries {
        let mut entry = entry.map_err(|e| format!("Corrupted Java tar.gz archive: {}", e))?;
        let path = entry
            .path()
            .map_err(|e| format!("Invalid path in Java archive: {}", e))?
            .into_owned();
        let Some(rel) = strip_top_component(&path) else { continue };
        if rel.as_os_str().is_empty() {
            continue;
        }
        let out = dest.join(&rel);
        if let Some(p) = out.parent() {
            fs::create_dir_all(p).map_err(|e| format!("Failed to create {:?}: {}", p, e))?;
        }
        entry
            .unpack(&out)
            .map_err(|e| format!("Failed to extract {:?}: {}", rel, e))?;
    }
    Ok(())
}
