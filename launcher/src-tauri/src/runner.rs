use crate::accounts::{AccountType, get_active_account_sync};
use crate::config::{
    get_active_profile_sync, load_config_sync, load_profiles_sync, shared_assets_dir,
    shared_libraries_dir, Profile,
};
use crate::cosmetics::selected_cosmetics_path;
use crate::installer::{emit_progress, ensure_minecraft_and_fabric};
use crate::modrinth::{prepare_instance, sync_default_optimization_mods};
use serde::Serialize;
use std::fs::{self, File};
use std::io;
use std::path::{Path, PathBuf};
use std::process::Stdio;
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

#[tauri::command]
pub async fn launch_game(app: AppHandle, profile_id: Option<String>) -> Result<String, String> {
    let config = load_config_sync()?;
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
    // 1.5 Ensure bundled Magnetic Reworked client jar is synced by SHA-1 and bridge.json is up to date
    crate::bridge::sync_bridge_from_launcher_state();
    match prepare_instance(&app, &profile) {
        Ok(true) => emit_log(
            &app,
            &format!("[Magnetic] Client magnetic-reworked-{}.jar ready in mods/.", profile.mc_version),
        ),
        Ok(false) => {}
        Err(err) => emit_log(&app, &format!("[Magnetic][WARN] Failed to copy bundled client: {}", err)),
    }

    // 2. Optimization pack sync for Magnetic 26.1.2 / 26.3 Fabric profiles
    let mods_dir = PathBuf::from(&profile.game_dir).join("mods");
    let sync_marker = mods_dir.join(".magnetic-optimization-synced");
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
    emit_progress(&app, "natives", "Extracting LWJGL native libraries...", 92, 100);
    let extracted_count = extract_natives(&native_candidates, &natives_dir)?;
    emit_log(
        &app,
        &format!(
            "[Magnetic] Extracted {} native files to {:?}",
            extracted_count, natives_dir
        ),
    );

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

    for arg in config.jvm_args.split_whitespace() {
        if !arg.is_empty() {
            jvm_args.push(arg.to_string());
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

    let mut std_cmd = std::process::Command::new(&config.java_path);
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
