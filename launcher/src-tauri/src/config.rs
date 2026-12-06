use directories::BaseDirs;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{SystemTime, UNIX_EPOCH};
use sysinfo::{MemoryRefreshKind, RefreshKind, System};

pub const DEFAULT_PROFILE_ID: &str = "magnetic-26.1.2-fabric";
pub const PROFILE_26_3_ID: &str = "magnetic-26.3-fabric";
pub const DEFAULT_MC_VERSION: &str = "26.1.2";
/// Minimum Java major version required by Minecraft 26.x / Magnetic Reworked.
pub const REQUIRED_JAVA_MAJOR: u32 = 25;

#[allow(dead_code)]
pub fn default_jvm_args() -> String {
    let (_, max_ram_mb) = compute_dynamic_ram_bounds();
    default_jvm_args_for_java(Some(25), max_ram_mb)
}

pub fn legacy_default_jvm_args() -> String {
    [
        "-XX:+UseG1GC",
        "-XX:+ParallelRefProcEnabled",
        "-XX:MaxGCPauseMillis=50",
        "-XX:+UnlockExperimentalVMOptions",
        "-XX:+DisableExplicitGC",
        "-XX:+AlwaysPreTouch",
        "-XX:G1NewSizePercent=30",
        "-XX:G1MaxNewSizePercent=40",
        "-XX:G1HeapRegionSize=8M",
        "-XX:G1ReservePercent=20",
        "-XX:G1HeapWastePercent=5",
        "-XX:G1MixedGCCountTarget=4",
        "-XX:InitiatingHeapOccupancyPercent=15",
        "-XX:G1MixedGCLiveThresholdPercent=90",
        "-XX:G1RSetUpdatingPauseTimePercent=5",
        "-XX:SurvivorRatio=32",
        "-XX:+PerfDisableSharedMem",
        "-XX:MaxTenuringThreshold=1",
    ]
    .join(" ")
}

/// Computes safe (min_ram_mb, max_ram_mb) bounds from host physical/available RAM via sysinfo.
pub fn compute_dynamic_ram_bounds() -> (u32, u32) {
    let sys = System::new_with_specifics(
        RefreshKind::nothing().with_memory(MemoryRefreshKind::everything()),
    );
    let total_mb = (sys.total_memory() / (1024 * 1024)) as u32;
    let avail_mb = (sys.available_memory() / (1024 * 1024)) as u32;

    if total_mb == 0 {
        return (1024, 4096);
    }

    let os_reserve = (total_mb / 4).max(2048);
    let igpu_reserve = if total_mb <= 16384 { 1024 } else { 0 };

    let wanted_mb: u32 = if total_mb >= 16384 {
        4096
    } else if total_mb >= 10240 {
        3072
    } else {
        2048
    };

    let by_total = total_mb
        .saturating_sub(os_reserve)
        .saturating_sub(igpu_reserve)
        .max(1536);
    let by_avail = if avail_mb > 0 {
        (avail_mb.saturating_mul(3) / 4).max(1536)
    } else {
        by_total
    };

    let raw_max = wanted_mb.min(by_total).min(by_avail).clamp(1536, 8192);
    let max_ram_mb = ((raw_max / 256) * 256).max(1536);
    let min_ram_mb = (max_ram_mb / 2).clamp(1024, 2048).min(max_ram_mb);
    (min_ram_mb, max_ram_mb)
}

/// Generates JVM GC flags tailored to Java major version (Generational ZGC for JDK 21+, G1GC fallback for older).
pub fn default_jvm_args_for_java(java_major: Option<u32>, max_ram_mb: u32) -> String {
    let major = java_major.unwrap_or(25);
    let mut flags: Vec<String> = Vec::new();

    if major >= 21 && max_ram_mb >= 2048 {
        flags.push("-XX:+UseZGC".to_string());
        if (21..=22).contains(&major) {
            flags.push("-XX:+ZGenerational".to_string());
        }
        flags.push("-XX:+AlwaysPreTouch".to_string());
        flags.push("-XX:+DisableExplicitGC".to_string());
        flags.push("-XX:+PerfDisableSharedMem".to_string());
    } else {
        flags.extend(
            [
                "-XX:+UseG1GC",
                "-XX:+ParallelRefProcEnabled",
                "-XX:MaxGCPauseMillis=50",
                "-XX:+UnlockExperimentalVMOptions",
                "-XX:+DisableExplicitGC",
                "-XX:G1NewSizePercent=30",
                "-XX:G1MaxNewSizePercent=40",
                "-XX:G1HeapRegionSize=8M",
                "-XX:G1ReservePercent=20",
                "-XX:G1HeapWastePercent=5",
                "-XX:G1MixedGCCountTarget=4",
                "-XX:InitiatingHeapOccupancyPercent=15",
                "-XX:G1MixedGCLiveThresholdPercent=90",
                "-XX:G1RSetUpdatingPauseTimePercent=5",
                "-XX:SurvivorRatio=32",
                "-XX:+PerfDisableSharedMem",
                "-XX:MaxTenuringThreshold=1",
            ]
            .into_iter()
            .map(String::from),
        );
        if major > 8 {
            flags.push("-XX:+AlwaysPreTouch".to_string());
        }
    }

    if max_ram_mb >= 4096 {
        flags.push("-XX:ReservedCodeCacheSize=400M".to_string());
    }

    flags.join(" ")
}

/// Reconciles configured JVM arguments against the active Java major version and host memory bounds.
pub fn fit_jvm_args(raw_args: &str, java_major: Option<u32>, max_ram_mb: u32) -> Vec<String> {
    let trimmed = raw_args.trim();
    let effective = if trimmed.is_empty() || trimmed == legacy_default_jvm_args() {
        default_jvm_args_for_java(java_major, max_ram_mb)
    } else {
        trimmed.to_string()
    };

    let major = java_major.unwrap_or(25);
    let tokens: Vec<String> = effective.split_whitespace().map(String::from).collect();

    let is_gc_selector = |flag: &str| -> bool {
        matches!(
            flag,
            "-XX:+UseZGC"
                | "-XX:+UseG1GC"
                | "-XX:+UseParallelGC"
                | "-XX:+UseSerialGC"
                | "-XX:+UseShenandoahGC"
        )
    };
    let last_gc_idx = tokens.iter().rposition(|t| is_gc_selector(t));

    let mut out = Vec::new();
    for (idx, tok) in tokens.into_iter().enumerate() {
        if is_gc_selector(&tok) && Some(idx) != last_gc_idx {
            continue;
        }
        if tok == "-XX:+ZGenerational" && !(21..=22).contains(&major) {
            continue;
        }
        if tok == "-XX:+UseZGC" && major < 15 {
            continue;
        }
        if tok == "-XX:+AlwaysPreTouch" && major <= 8 {
            continue;
        }
        if !out.contains(&tok) {
            out.push(tok);
        }
    }

    if !out.iter().any(|t| t == "-XX:+IgnoreUnrecognizedVMOptions") {
        out.insert(0, "-XX:+IgnoreUnrecognizedVMOptions".to_string());
    }

    out
}

pub fn detect_java_major_for_path(java_path: &str) -> Option<u32> {
    let p = Path::new(java_path);
    if let Some(info) = inspect_java_binary(p) {
        return info.major_version;
    }
    detect_java_installations_sync()
        .into_iter()
        .find(|j| j.path == java_path)
        .and_then(|j| j.major_version)
}

fn default_ui_language() -> String {
    "en_US".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct LauncherConfig {
    pub min_ram_mb: u32,
    pub max_ram_mb: u32,
    pub java_path: String,
    pub jvm_args: String,
    pub close_on_launch: bool,
    pub active_profile_id: String,
    pub ms_client_id: Option<String>,
    #[serde(default = "default_ui_language")]
    pub ui_language: String,
}

impl Default for LauncherConfig {
    fn default() -> Self {
        let detected = detect_java_installations_sync();
        let best_java_info = detected
            .iter()
            .find(|j| j.major_version == Some(REQUIRED_JAVA_MAJOR))
            .or_else(|| find_compatible_java(&detected))
            .or_else(|| detected.first());
        let java_major = best_java_info.and_then(|j| j.major_version).or(Some(25));
        let best_java = best_java_info
            .map(|j| j.path.clone())
            .unwrap_or_else(|| {
                if cfg!(windows) {
                    "java.exe".to_string()
                } else {
                    "java".to_string()
                }
            });

        let (min_ram_mb, max_ram_mb) = compute_dynamic_ram_bounds();

        Self {
            min_ram_mb,
            max_ram_mb,
            java_path: best_java,
            jvm_args: default_jvm_args_for_java(java_major, max_ram_mb),
            close_on_launch: false,
            active_profile_id: DEFAULT_PROFILE_ID.to_string(),
            ms_client_id: None,
            ui_language: default_ui_language(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct JavaInstallation {
    pub path: String,
    pub version: String,
    pub major_version: Option<u32>,
    pub vendor: String,
    pub is_recommended: bool,
}

fn default_renderer_backend() -> String {
    "opengl".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Profile {
    pub id: String,
    pub name: String,
    pub mc_version: String,
    pub loader: String,
    pub loader_version: Option<String>,
    pub game_dir: String,
    pub is_default: bool,
    pub created_at: u64,
    pub custom_client_jar: Option<String>,
    #[serde(default)]
    pub last_played: Option<u64>,
    #[serde(default = "default_renderer_backend")]
    pub renderer_backend: String,
    /// Preset icon id (e.g. "preset:bolt"), image data URL or remote URL (modpacks).
    #[serde(default)]
    pub icon: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct SocialEntry {
    pub id: String,
    pub name: String,
    pub kind: String, // "friend" | "group"
    pub status: String,
    pub note: String,
    pub friend_code: String,
    pub online: bool,
}

impl Default for SocialEntry {
    fn default() -> Self {
        Self {
            id: String::new(),
            name: String::new(),
            kind: "friend".to_string(),
            status: "Offline".to_string(),
            note: String::new(),
            friend_code: String::new(),
            online: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct SocialMessage {
    pub id: String,
    pub target_id: String,
    pub sender: String,
    pub text: String,
    pub timestamp: u64,
    pub is_invite: bool,
}

impl Default for SocialMessage {
    fn default() -> Self {
        Self {
            id: String::new(),
            target_id: String::new(),
            sender: String::new(),
            text: String::new(),
            timestamp: 0,
            is_invite: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct SocialData {
    pub my_friend_code: String,
    pub entries: Vec<SocialEntry>,
    pub messages: Vec<SocialMessage>,
}

pub fn compute_friend_code(username: &str, uuid: &str) -> String {
    let seed = format!("{}:{}", username.trim(), uuid.trim().to_lowercase());
    let mut h: u32 = 0x811c9dc5;
    for b in seed.as_bytes() {
        h ^= *b as u32;
        h = h.wrapping_mul(0x01000193);
    }
    const ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    let mut out = String::from("#MAG-");
    for i in 0..4 {
        let idx = ((h >> (i * 5)) & 31) as usize;
        out.push(ALPHABET[idx] as char);
    }
    out
}

pub fn base_dir() -> Result<PathBuf, String> {
    let dirs = BaseDirs::new().ok_or_else(|| "Unable to determine user home directory".to_string())?;
    Ok(dirs.home_dir().join(".magnetic-client"))
}

/// `~/.magnetic-client/runtime/java-25` – portable Temurin JRE managed by the launcher.
pub fn java_runtime_dir() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("runtime").join("java-25"))
}

/// `java` binary inside the managed runtime (may not exist yet).
pub fn managed_java_binary() -> Result<PathBuf, String> {
    let bin = if cfg!(windows) { "java.exe" } else { "java" };
    Ok(java_runtime_dir()?.join("bin").join(bin))
}

/// First detected installation satisfying [`REQUIRED_JAVA_MAJOR`] (Java 25 preferred, then newest).
pub fn find_compatible_java(installs: &[JavaInstallation]) -> Option<&JavaInstallation> {
    installs
        .iter()
        .find(|j| j.major_version.is_some_and(|m| m >= REQUIRED_JAVA_MAJOR))
}

pub fn profiles_dir() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("profiles"))
}

pub fn shared_assets_dir() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("shared").join("assets"))
}

pub fn shared_libraries_dir() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("shared").join("libraries"))
}

pub fn versions_dir() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("versions"))
}

pub fn cosmetics_dir() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("cosmetics"))
}

pub fn config_file_path() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("launcher_config.json"))
}

pub fn profiles_file_path() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("profiles.json"))
}

pub fn accounts_file_path() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("accounts.json"))
}

pub fn social_file_path() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("social.json"))
}

pub fn unix_timestamp() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

pub fn ensure_profile_subdirs(profile_dir: &Path) -> Result<(), String> {
    for sub in ["mods", "resourcepacks", "shaderpacks", "natives", "config", "logs"] {
        fs::create_dir_all(profile_dir.join(sub))
            .map_err(|e| format!("Failed to create directory {}: {}", sub, e))?;
    }
    Ok(())
}

fn write_config_if_missing(path: &Path, content: &str) -> Result<(), String> {
    if path.exists() {
        return Ok(());
    }
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("Failed to create config parent {:?}: {}", parent, e))?;
    }
    fs::write(path, content).map_err(|e| format!("Failed to write default config {:?}: {}", path, e))
}

fn parse_mc_major_minor(mc_version: &str) -> (u32, u32) {
    let clean = mc_version.trim();
    let parts: Vec<&str> = clean.split('.').collect();
    let major = parts
        .first()
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(26);
    let minor = parts
        .get(1)
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(1);
    (major, minor)
}

/// Seeds optimized default config/ files and options.txt on first run without overwriting
/// user-modified files and without forcing any `lang:` setting in options.txt.
pub fn seed_profile_default_configs(profile_dir: &Path, mc_version: &str) -> Result<(), String> {
    ensure_profile_subdirs(profile_dir)?;

    let (mc_major, mc_minor) = parse_mc_major_minor(mc_version);
    let is_mc_26_plus = mc_major >= 26;
    let is_mc_1_21_6_plus = is_mc_26_plus || (mc_major == 1 && mc_minor >= 21);

    let mut options_lines = vec![
        "biomeBlendRadius:1",
        "entityDistanceScaling:0.75",
        "entityShadows:false",
        "prioritizeChunkUpdates:0",
        "mipmapLevels:2",
        "textureFiltering:0",
        "particles:1",
        "renderClouds:\"fast\"",
        "renderDistance:8",
        "simulationDistance:8",
        "skipMultiplayerWarning:true",
        "telemetryOptInExtra:false",
        "tutorialStep:none",
        "joinedFirstServer:true",
        "darkMojangStudiosBackground:true",
    ];
    if is_mc_26_plus {
        options_lines.push("graphicsPreset:\"custom\"");
    } else {
        options_lines.push("graphicsMode:1");
    }
    if is_mc_1_21_6_plus {
        options_lines.push("cutoutLeaves:true");
        options_lines.push("cloudRange:32");
        options_lines.push("weatherRadius:5");
    }
    let options_content = format!("{}\n", options_lines.join("\n"));
    write_config_if_missing(&profile_dir.join("options.txt"), &options_content)?;

    let config_dir = profile_dir.join("config");

    write_config_if_missing(
        &config_dir.join("sodium-options.json"),
        r#"{
  "quality": {
    "weather_quality": "FAST",
    "hidden_fluid_culling": true
  },
  "performance": {
    "chunk_builder_threads": 0,
    "chunk_build_defer_mode": "ALWAYS",
    "use_block_face_culling": true,
    "use_fog_occlusion": true,
    "use_entity_culling": true,
    "animate_only_visible_textures": true,
    "use_no_error_g_l_context": true,
    "quad_splitting_mode": "SAFE"
  }
}
"#,
    )?;

    write_config_if_missing(
        &config_dir.join("moreculling.toml"),
        r#"version = 1
enableSodiumMenu = true
dontCull = []
cloudCulling = true
signTextCulling = false
rainCulling = true
useBlockStateCulling = true
useCustomItemFrameRenderer = false
itemFrameMapCulling = true
useItemFrameLOD = true
itemFrameLODRange = 128
useItemFrame3FaceCulling = true
itemFrame3FaceCullingRange = 4.0
paintingCulling = true
leavesCullingMode = "CHECK"
leavesCullingAmount = 2
includeMangroveRoots = true
endGatewayCulling = true
beaconBeamCulling = true
useOnModdedBlocksByDefault = true

[modCompatibility]
minecraft = true
"#,
    )?;

    write_config_if_missing(
        &config_dir.join("moonrise.yml"),
        r#"version: 1
chunk-loading:
  basic:
    player-max-send-rate: -1.0
    player-max-load-rate: -1.0
    player-max-gen-rate: -1.0
    player-chunk-unload-delay: 0t
  advanced:
    auto-config-send-distance: true
    player-max-concurrent-chunk-loads: 0
    player-max-concurrent-chunk-generates: 0
chunk-saving:
  auto-save-interval: 5m
  max-auto-save-chunks-per-tick: 12
  min-chunk-unload-count: 50
  min-chunk-unload-fraction: 0.05
  sync-chunk-writes: false
worker-pool:
  worker-threads: -1
  io-threads: -1
tick-loop:
  catchup-ticks: 5
"#,
    )?;

    write_config_if_missing(
        &config_dir.join("entityculling.json"),
        r#"{
  "configVersion": 9,
  "safeMode": true,
  "renderNametagsThroughWalls": true,
  "tracingDistance": 128,
  "sleepDelay": 10,
  "hitboxLimit": 50,
  "captureRate": 5,
  "tickCulling": true,
  "blockEntityFrustumCulling": true,
  "skipEntityCulling": false,
  "skipBlockEntityCulling": false
}
"#,
    )?;

    write_config_if_missing(
        &config_dir.join("immediatelyfast.json"),
        r#"{
  "enhanced_batching": true,
  "font_atlas_resizing": true,
  "font_atlas_size": 1024,
  "map_atlas_generation": true,
  "map_atlas_size": 2048,
  "skip_text_translucency_sorting": true,
  "fast_text_lookup": true,
  "avoid_redundant_framebuffer_switching": true,
  "batch_animated_item_updates": true,
  "fast_gui_layer_lookup": true,
  "experimental_sign_text_buffering": false
}
"#,
    )?;

    write_config_if_missing(
        &config_dir.join("dynamic_fps.json"),
        r#"{
  "idle": {
    "condition": "none"
  },
  "battery_tracker": {
    "notifications": false
  },
  "download_natives": false,
  "states": {
    "unfocused": {
      "frame_rate_target": 30,
      "run_garbage_collector": false
    },
    "invisible": {
      "frame_rate_target": 0,
      "run_garbage_collector": false
    }
  }
}
"#,
    )?;

    write_config_if_missing(
        &config_dir.join("fastquit.toml"),
        r#"renderSavingScreen = false
showToasts = false
showSavingTime = "FALSE"
allowMultipleServers = false
"#,
    )?;

    write_config_if_missing(
        &config_dir.join("rrls.toml"),
        r#"[global]
hideOverlays = "RELOADING"
blockOverlay = false
miniRender = true
enableScissor = false

[other]
resetResources = true
reInitScreen = true
"#,
    )?;

    if mc_version == "26.1.2" {
        write_config_if_missing(
            &config_dir.join("vulkanmod_settings.json"),
            r#"{
  "advCulling": 2,
  "indirectDraw": true,
  "uniqueOpaqueLayer": true,
  "entityCulling": true,
  "device": -1,
  "useWayland": false,
  "ambientOcclusion": 0,
  "frameQueueSize": 2,
  "builderThreads": 0,
  "backFaceCulling": true,
  "textureAnimations": false
}
"#,
        )?;
    }

    write_config_if_missing(
        &config_dir.join("iris.properties"),
        "disableUpdateMessage=true\nmaxShadowRenderDistance=6\nenableShaders=false\n",
    )?;

    write_config_if_missing(
        &config_dir.join("ferritecore.mixin.properties"),
        "replaceNeighborLookup=true\nreplacePropertyMap=true\nblockstateCacheDeduplication=true\ndataComponentPatch=true\n",
    )?;

    Ok(())
}

pub fn ensure_launcher_structure() -> Result<(), String> {
    let root = base_dir()?;
    let dirs = [
        root.clone(),
        profiles_dir()?,
        shared_assets_dir()?.join("indexes"),
        shared_assets_dir()?.join("objects"),
        shared_libraries_dir()?,
        versions_dir()?,
        cosmetics_dir()?,
    ];

    for dir in dirs {
        fs::create_dir_all(&dir)
            .map_err(|e| format!("Unable to create directory {:?}: {}", dir, e))?;
    }

    let default_profile_dir = profiles_dir()?.join(DEFAULT_PROFILE_ID);
    seed_profile_default_configs(&default_profile_dir, DEFAULT_MC_VERSION)?;
    let profile_26_3_dir = profiles_dir()?.join(PROFILE_26_3_ID);
    seed_profile_default_configs(&profile_26_3_dir, "26.3")?;

    let config_path = config_file_path()?;
    if !config_path.exists() {
        let cfg = LauncherConfig::default();
        let json = serde_json::to_string_pretty(&cfg).map_err(|e| e.to_string())?;
        fs::write(&config_path, json).map_err(|e| e.to_string())?;
    }

    let profiles_path = profiles_file_path()?;
    if !profiles_path.exists() {
        let default_profile = Profile {
            id: DEFAULT_PROFILE_ID.to_string(),
            name: "Magnetic 26.1.2 Fabric".to_string(),
            mc_version: DEFAULT_MC_VERSION.to_string(),
            loader: "fabric".to_string(),
            loader_version: None,
            game_dir: default_profile_dir.to_string_lossy().to_string(),
            is_default: true,
            created_at: unix_timestamp(),
            custom_client_jar: Some("magnetic-reworked-26.1.2.jar".to_string()),
            last_played: None,
            renderer_backend: "opengl".to_string(),
            icon: None,
        };
        let profile_26_3 = Profile {
            id: PROFILE_26_3_ID.to_string(),
            name: "Magnetic 26.3 Fabric".to_string(),
            mc_version: "26.3".to_string(),
            loader: "fabric".to_string(),
            loader_version: None,
            game_dir: profile_26_3_dir.to_string_lossy().to_string(),
            is_default: true,
            created_at: unix_timestamp(),
            custom_client_jar: Some("magnetic-reworked-26.3.jar".to_string()),
            last_played: None,
            renderer_backend: "opengl".to_string(),
            icon: None,
        };
        let json = serde_json::to_string_pretty(&vec![default_profile, profile_26_3])
            .map_err(|e| e.to_string())?;
        fs::write(&profiles_path, json).map_err(|e| e.to_string())?;
    } else if let Ok(raw) = fs::read_to_string(&profiles_path) {
        if let Ok(mut existing) = serde_json::from_str::<Vec<Profile>>(&raw) {
            let mut changed = false;
            if !existing.iter().any(|p| p.id == DEFAULT_PROFILE_ID) {
                existing.insert(
                    0,
                    Profile {
                        id: DEFAULT_PROFILE_ID.to_string(),
                        name: "Magnetic 26.1.2 Fabric".to_string(),
                        mc_version: DEFAULT_MC_VERSION.to_string(),
                        loader: "fabric".to_string(),
                        loader_version: None,
                        game_dir: default_profile_dir.to_string_lossy().to_string(),
                        is_default: true,
                        created_at: unix_timestamp(),
                        custom_client_jar: Some("magnetic-reworked-26.1.2.jar".to_string()),
                        last_played: None,
                        renderer_backend: "opengl".to_string(),
                        icon: None,
                    },
                );
                changed = true;
            }
            if !existing.iter().any(|p| p.id == PROFILE_26_3_ID) {
                existing.push(Profile {
                    id: PROFILE_26_3_ID.to_string(),
                    name: "Magnetic 26.3 Fabric".to_string(),
                    mc_version: "26.3".to_string(),
                    loader: "fabric".to_string(),
                    loader_version: None,
                    game_dir: profile_26_3_dir.to_string_lossy().to_string(),
                    is_default: true,
                    created_at: unix_timestamp(),
                    custom_client_jar: Some("magnetic-reworked-26.3.jar".to_string()),
                    last_played: None,
                    renderer_backend: "opengl".to_string(),
                    icon: None,
                });
                changed = true;
            }
            if changed {
                if let Ok(json) = serde_json::to_string_pretty(&existing) {
                    let _ = fs::write(&profiles_path, json);
                }
            }
        }
    }

    let accounts_path = accounts_file_path()?;
    if !accounts_path.exists() {
        fs::write(&accounts_path, "[]").map_err(|e| e.to_string())?;
    }

    let social_path = social_file_path()?;
    if !social_path.exists() {
        let seed = SocialData {
            my_friend_code: compute_friend_code("MagneticPlayer", "00000000-0000-0000-0000-000000000000"),
            entries: vec![
                SocialEntry {
                    id: "group-magnetic".to_string(),
                    name: "Magnetic Reworked Squad".to_string(),
                    kind: "group".to_string(),
                    status: "Online • 26.1.2".to_string(),
                    note: "Main testing squad".to_string(),
                    friend_code: "#MAG-SQUAD".to_string(),
                    online: true,
                },
            ],
            messages: vec![
                SocialMessage {
                    id: "msg-welcome".to_string(),
                    target_id: "group-magnetic".to_string(),
                    sender: "System".to_string(),
                    text: "Welcome to Magnetic Reworked Squad group chat!".to_string(),
                    timestamp: unix_timestamp(),
                    is_invite: false,
                },
            ],
        };
        let json = serde_json::to_string_pretty(&seed).map_err(|e| e.to_string())?;
        fs::write(&social_path, json).map_err(|e| e.to_string())?;
    }

    Ok(())
}

pub fn load_config_sync() -> Result<LauncherConfig, String> {
    ensure_launcher_structure()?;
    let raw = fs::read_to_string(config_file_path()?).map_err(|e| e.to_string())?;
    serde_json::from_str::<LauncherConfig>(&raw).map_err(|e| e.to_string())
}

pub fn save_config_sync(config: &LauncherConfig) -> Result<(), String> {
    ensure_launcher_structure()?;
    let json = serde_json::to_string_pretty(config).map_err(|e| e.to_string())?;
    fs::write(config_file_path()?, json).map_err(|e| e.to_string())
}

pub fn load_profiles_sync() -> Result<Vec<Profile>, String> {
    ensure_launcher_structure()?;
    let raw = fs::read_to_string(profiles_file_path()?).map_err(|e| e.to_string())?;
    let profiles: Vec<Profile> = serde_json::from_str(&raw).map_err(|e| e.to_string())?;
    Ok(profiles)
}

pub fn save_profiles_sync(profiles: &[Profile]) -> Result<(), String> {
    ensure_launcher_structure()?;
    let json = serde_json::to_string_pretty(profiles).map_err(|e| e.to_string())?;
    fs::write(profiles_file_path()?, json).map_err(|e| e.to_string())
}

pub fn get_active_profile_sync() -> Result<Profile, String> {
    let config = load_config_sync()?;
    let profiles = load_profiles_sync()?;
    profiles
        .iter()
        .find(|p| p.id == config.active_profile_id)
        .cloned()
        .or_else(|| profiles.into_iter().next())
        .ok_or_else(|| "No game profiles available".to_string())
}

fn inspect_java_binary(path: &Path) -> Option<JavaInstallation> {
    if !path.is_file() {
        return None;
    }

    let mut cmd = Command::new(path);
    cmd.arg("-version");
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x08000000);
    }
    let output = cmd.output().ok()?;
    let combined = format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    );

    let mut version_str = String::from("Unknown");
    let mut major: Option<u32> = None;
    let mut vendor = String::from("OpenJDK");

    for line in combined.lines() {
        let lower = line.to_lowercase();
        if lower.contains("version") {
            if let Some(start) = line.find('"') {
                if let Some(end) = line[start + 1..].find('"') {
                    version_str = line[start + 1..start + 1 + end].to_string();
                    let parts: Vec<&str> = version_str.split('.').collect();
                    if let Some(first) = parts.first() {
                        if *first == "1" {
                            if let Some(second) = parts.get(1) {
                                major = second.split(|c: char| !c.is_ascii_digit()).next()?.parse().ok();
                            }
                        } else {
                            major = first.split(|c: char| !c.is_ascii_digit()).next()?.parse().ok();
                        }
                    }
                }
            }
        }
        if lower.contains("temurin") || lower.contains("adoptium") {
            vendor = "Eclipse Temurin".to_string();
        } else if lower.contains("zulu") {
            vendor = "Azul Zulu".to_string();
        } else if lower.contains("graal") {
            vendor = "GraalVM".to_string();
        } else if lower.contains("openjdk") {
            vendor = "OpenJDK".to_string();
        }
    }

    Some(JavaInstallation {
        path: path.to_string_lossy().to_string(),
        version: version_str,
        major_version: major,
        vendor,
        is_recommended: major == Some(25),
    })
}

pub fn detect_java_installations_sync() -> Vec<JavaInstallation> {
    let mut candidates: Vec<PathBuf> = Vec::new();
    let java_bin = if cfg!(windows) { "java.exe" } else { "java" };

    // Launcher-managed portable JRE (downloaded automatically when nothing >= 25 is installed)
    if let Ok(managed) = managed_java_binary() {
        candidates.push(managed);
    }

    if let Ok(java_home) = std::env::var("JAVA_HOME") {
        candidates.push(PathBuf::from(java_home).join("bin").join(java_bin));
    }

    if cfg!(windows) {
        let mut roots: Vec<PathBuf> = vec![
            PathBuf::from(r"C:\Program Files\Java"),
            PathBuf::from(r"C:\Program Files\Eclipse Adoptium"),
            PathBuf::from(r"C:\Program Files\Microsoft"),
            PathBuf::from(r"C:\Program Files\Zulu"),
            PathBuf::from(r"C:\Program Files\BellSoft"),
            PathBuf::from(r"C:\Program Files\Amazon Corretto"),
            PathBuf::from(r"C:\Program Files\Semeru"),
        ];
        if let Ok(local_app_data) = std::env::var("LOCALAPPDATA") {
            roots.push(PathBuf::from(local_app_data).join("Programs").join("Eclipse Adoptium"));
        }
        for root in roots {
            if let Ok(entries) = fs::read_dir(root) {
                for entry in entries.flatten() {
                    candidates.push(entry.path().join("bin").join(java_bin));
                }
            }
        }
    } else {
        candidates.push(PathBuf::from("/usr/lib/jvm/openjdk25/bin/java"));
        candidates.push(PathBuf::from("/usr/lib/jvm/java-25-openjdk/bin/java"));
        candidates.push(PathBuf::from("/usr/bin/java"));

        for jvm_root in ["/usr/lib/jvm", "/usr/lib64/jvm", "/opt/java", "/opt"] {
            if let Ok(entries) = fs::read_dir(jvm_root) {
                for entry in entries.flatten() {
                    let p = entry.path();
                    candidates.push(p.join("bin").join("java"));
                }
            }
        }

        if let Some(dirs) = BaseDirs::new() {
            let sdkman = dirs.home_dir().join(".sdkman/candidates/java");
            if let Ok(entries) = fs::read_dir(sdkman) {
                for entry in entries.flatten() {
                    candidates.push(entry.path().join("bin").join("java"));
                }
            }
        }
    }

    if let Some(path_var) = std::env::var_os("PATH") {
        for dir in std::env::split_paths(&path_var) {
            candidates.push(dir.join(java_bin));
        }
    }

    // Deduplicate canonicalized/raw paths while preserving order
    let mut seen = std::collections::HashSet::new();
    let mut results = Vec::new();

    for candidate in candidates {
        let key = fs::canonicalize(&candidate)
            .unwrap_or_else(|_| candidate.clone())
            .to_string_lossy()
            .to_string();
        if seen.insert(key) {
            if let Some(info) = inspect_java_binary(&candidate) {
                results.push(info);
            }
        }
    }

    // Sort Java 25 first, then highest major version
    results.sort_by(|a, b| {
        b.is_recommended
            .cmp(&a.is_recommended)
            .then_with(|| b.major_version.unwrap_or(0).cmp(&a.major_version.unwrap_or(0)))
    });

    results
}

pub fn slugify(input: &str) -> String {
    let mut out = String::new();
    let mut prev_dash = false;
    for ch in input.trim().to_lowercase().chars() {
        if ch.is_ascii_alphanumeric() || ch == '.' {
            out.push(ch);
            prev_dash = false;
        } else if !prev_dash && !out.is_empty() {
            out.push('-');
            prev_dash = true;
        }
    }
    let trimmed = out.trim_matches('-').to_string();
    if trimmed.is_empty() {
        format!("profile-{}", unix_timestamp())
    } else {
        trimmed
    }
}

#[tauri::command]
pub async fn get_config() -> Result<LauncherConfig, String> {
    load_config_sync()
}

#[tauri::command]
pub async fn save_config(config: LauncherConfig) -> Result<LauncherConfig, String> {
    let mut sanitized = config;
    if sanitized.min_ram_mb < 512 {
        sanitized.min_ram_mb = 512;
    }
    if sanitized.max_ram_mb < sanitized.min_ram_mb {
        sanitized.max_ram_mb = sanitized.min_ram_mb;
    }
    sanitized.ui_language = if sanitized.ui_language.eq_ignore_ascii_case("pl_PL")
        || sanitized.ui_language.eq_ignore_ascii_case("pl")
    {
        "pl_PL".to_string()
    } else {
        "en_US".to_string()
    };
    save_config_sync(&sanitized)?;
    Ok(sanitized)
}

#[tauri::command]
pub async fn detect_java_installations() -> Result<Vec<JavaInstallation>, String> {
    Ok(detect_java_installations_sync())
}

#[tauri::command]
pub async fn get_profiles() -> Result<Vec<Profile>, String> {
    load_profiles_sync()
}

#[tauri::command]
pub async fn create_profile(
    name: String,
    mc_version: String,
    loader: String,
) -> Result<Profile, String> {
    let is_magnetic = loader.trim().eq_ignore_ascii_case("fabric")
        && matches!(mc_version.trim(), "26.3" | "26.1.2");
    create_profile_record(&name, &mc_version, &loader, None, None, is_magnetic, None)
}

/// Creates a new isolated profile (directory tree + profiles.json entry) and makes it active.
/// `inject_client` marks the profile so `prepare_instance` syncs the bundled Magnetic jar into it.
pub fn create_profile_record(
    name: &str,
    mc_version: &str,
    loader: &str,
    loader_version: Option<String>,
    icon: Option<String>,
    inject_client: bool,
    id_hint: Option<&str>,
) -> Result<Profile, String> {
    ensure_launcher_structure()?;
    let trimmed_name = name.trim();
    if trimmed_name.is_empty() {
        return Err("Profile name cannot be empty".to_string());
    }

    let mut profiles = load_profiles_sync()?;
    let base_slug = slugify(id_hint.unwrap_or(trimmed_name));
    let root = profiles_dir()?;
    let mut id = base_slug.clone();
    let mut counter = 2;
    while profiles.iter().any(|p| p.id == id) || root.join(&id).exists() {
        id = format!("{}-{}", base_slug, counter);
        counter += 1;
    }

    let profile_dir = root.join(&id);
    let trimmed_mc = mc_version.trim().to_string();
    let norm_loader = loader.trim().to_lowercase();
    if norm_loader == "fabric" {
        seed_profile_default_configs(&profile_dir, &trimmed_mc)?;
    }
    ensure_profile_subdirs(&profile_dir)?;
    let auto_custom_jar = if inject_client
        && norm_loader == "fabric"
        && (trimmed_mc == "26.3" || trimmed_mc == "26.1.2")
    {
        Some(format!("magnetic-reworked-{}.jar", trimmed_mc))
    } else {
        None
    };

    let new_profile = Profile {
        id: id.clone(),
        name: trimmed_name.to_string(),
        mc_version: trimmed_mc,
        loader: norm_loader,
        loader_version,
        game_dir: profile_dir.to_string_lossy().to_string(),
        is_default: false,
        created_at: unix_timestamp(),
        custom_client_jar: auto_custom_jar,
        last_played: None,
        renderer_backend: "opengl".to_string(),
        icon,
    };

    profiles.push(new_profile.clone());
    save_profiles_sync(&profiles)?;

    let mut cfg = load_config_sync()?;
    cfg.active_profile_id = id;
    save_config_sync(&cfg)?;
    crate::bridge::sync_bridge_from_launcher_state();

    Ok(new_profile)
}

#[tauri::command]
pub async fn delete_profile(profile_id: String) -> Result<Vec<Profile>, String> {
    let mut profiles = load_profiles_sync()?;
    let target = profiles
        .iter()
        .find(|p| p.id == profile_id)
        .cloned()
        .ok_or_else(|| "Profile not found".to_string())?;

    if target.is_default {
        return Err("Cannot delete a built-in Magnetic Fabric profile".to_string());
    }

    profiles.retain(|p| p.id != profile_id);
    save_profiles_sync(&profiles)?;

    let dir = PathBuf::from(&target.game_dir);
    if dir.exists() && dir.starts_with(profiles_dir()?) {
        let _ = fs::remove_dir_all(&dir);
    }

    let mut cfg = load_config_sync()?;
    if cfg.active_profile_id == profile_id {
        cfg.active_profile_id = profiles
            .first()
            .map(|p| p.id.clone())
            .unwrap_or_else(|| DEFAULT_PROFILE_ID.to_string());
        save_config_sync(&cfg)?;
    }
    crate::bridge::sync_bridge_from_launcher_state();

    Ok(profiles)
}

#[tauri::command]
pub async fn set_active_profile(profile_id: String) -> Result<LauncherConfig, String> {
    let profiles = load_profiles_sync()?;
    if !profiles.iter().any(|p| p.id == profile_id) {
        return Err(format!("Profile '{}' does not exist", profile_id));
    }
    let mut cfg = load_config_sync()?;
    cfg.active_profile_id = profile_id;
    save_config_sync(&cfg)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(cfg)
}

pub fn load_social_data_sync() -> Result<SocialData, String> {
    ensure_launcher_structure()?;
    let raw = fs::read_to_string(social_file_path()?).map_err(|e| e.to_string())?;
    let mut data: SocialData = serde_json::from_str(&raw).unwrap_or_default();
    if let Some(acc) = crate::accounts::get_active_account_sync() {
        data.my_friend_code = compute_friend_code(&acc.username, &acc.uuid);
    } else if data.my_friend_code.is_empty() {
        data.my_friend_code = compute_friend_code("MagneticPlayer", "00000000-0000-0000-0000-000000000000");
    }
    Ok(data)
}

pub fn save_social_data_atomic(data: &SocialData) -> Result<(), String> {
    ensure_launcher_structure()?;
    let path = social_file_path()?;
    let tmp = base_dir()?.join("social.json.tmp");
    let json = serde_json::to_string_pretty(data).map_err(|e| e.to_string())?;
    fs::write(&tmp, json).map_err(|e| e.to_string())?;
    fs::rename(&tmp, &path).map_err(|e| e.to_string())?;
    Ok(())
}

#[tauri::command]
pub async fn get_social_entries() -> Result<Vec<SocialEntry>, String> {
    Ok(load_social_data_sync()?.entries)
}

#[tauri::command]
pub async fn get_social_data() -> Result<SocialData, String> {
    load_social_data_sync()
}

#[tauri::command]
pub async fn add_social_entry(
    name: String,
    kind: String,
    note: Option<String>,
    friend_code: Option<String>,
) -> Result<Vec<SocialEntry>, String> {
    let trimmed = name.trim();
    let code_trimmed = friend_code.unwrap_or_default().trim().to_uppercase();
    if trimmed.is_empty() && code_trimmed.is_empty() {
        return Err("Friend name or code cannot be empty".to_string());
    }
    let mut data = load_social_data_sync()?;
    let is_group = kind == "group";
    let display_name = if trimmed.is_empty() {
        format!("Player {}", code_trimmed)
    } else {
        trimmed.to_string()
    };
    let final_code = if !code_trimmed.is_empty() {
        if code_trimmed.starts_with("#MAG-") {
            code_trimmed
        } else {
            format!("#MAG-{}", code_trimmed)
        }
    } else if is_group {
        format!("#GRP-{}", &uuid::Uuid::new_v4().to_string()[..4].to_uppercase())
    } else {
        compute_friend_code(&display_name, &display_name)
    };

    let entry = SocialEntry {
        id: format!("{}-{}", if is_group { "group" } else { "friend" }, uuid::Uuid::new_v4()),
        name: display_name,
        kind: if is_group { "group".to_string() } else { "friend".to_string() },
        status: if is_group {
            "Active • Magnetic".to_string()
        } else {
            "Online • In Launcher".to_string()
        },
        note: note.unwrap_or_default(),
        friend_code: final_code,
        online: true,
    };
    data.entries.push(entry);
    save_social_data_atomic(&data)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(data.entries)
}

#[tauri::command]
pub async fn remove_social_entry(entry_id: String) -> Result<Vec<SocialEntry>, String> {
    let mut data = load_social_data_sync()?;
    data.entries.retain(|e| e.id != entry_id);
    data.messages.retain(|m| m.target_id != entry_id);
    save_social_data_atomic(&data)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(data.entries)
}

#[tauri::command]
pub async fn send_social_message(
    target_id: String,
    text: String,
    is_invite: Option<bool>,
) -> Result<SocialData, String> {
    let msg_text = text.trim();
    if msg_text.is_empty() {
        return Err("Message cannot be empty".to_string());
    }
    let mut data = load_social_data_sync()?;
    let sender = crate::accounts::get_active_account_sync()
        .map(|a| a.username)
        .unwrap_or_else(|| "Player".to_string());
    data.messages.push(SocialMessage {
        id: format!("msg-{}", uuid::Uuid::new_v4()),
        target_id,
        sender,
        text: msg_text.to_string(),
        timestamp: unix_timestamp(),
        is_invite: is_invite.unwrap_or(false),
    });
    if data.messages.len() > 200 {
        let drain = data.messages.len() - 200;
        data.messages.drain(0..drain);
    }
    save_social_data_atomic(&data)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(data)
}

pub fn touch_profile_last_played(profile_id: &str) {
    if let Ok(mut profiles) = load_profiles_sync() {
        if let Some(p) = profiles.iter_mut().find(|p| p.id == profile_id) {
            p.last_played = Some(unix_timestamp());
            let _ = save_profiles_sync(&profiles);
        }
    }
}

#[tauri::command]
pub async fn open_profile_folder(profile_id: String) -> Result<(), String> {
    let profiles = load_profiles_sync()?;
    let profile = profiles
        .into_iter()
        .find(|p| p.id == profile_id)
        .ok_or_else(|| format!("Profile '{}' not found", profile_id))?;
    let path = PathBuf::from(&profile.game_dir);
    fs::create_dir_all(&path).map_err(|e| e.to_string())?;
    #[cfg(target_os = "linux")]
    let status = Command::new("xdg-open").arg(&path).spawn();
    #[cfg(target_os = "macos")]
    let status = Command::new("open").arg(&path).spawn();
    #[cfg(target_os = "windows")]
    let status = Command::new("explorer").arg(&path).spawn();
    status.map_err(|e| format!("Failed to open folder: {}", e))?;
    Ok(())
}

#[tauri::command]
pub async fn update_profile_settings(
    profile_id: String,
    name: Option<String>,
    mc_version: Option<String>,
    loader: Option<String>,
    renderer_backend: Option<String>,
) -> Result<Profile, String> {
    let mut profiles = load_profiles_sync()?;
    let idx = profiles
        .iter()
        .position(|p| p.id == profile_id)
        .ok_or_else(|| format!("Profile '{}' not found", profile_id))?;
    if let Some(n) = name {
        let trimmed = n.trim();
        if !trimmed.is_empty() {
            profiles[idx].name = trimmed.to_string();
        }
    }
    if let Some(v) = mc_version {
        let trimmed = v.trim();
        if !trimmed.is_empty() {
            profiles[idx].mc_version = trimmed.to_string();
        }
    }
    if let Some(l) = loader {
        let trimmed = l.trim().to_lowercase();
        if !trimmed.is_empty() {
            profiles[idx].loader = trimmed;
        }
    }
    if let Some(rb) = renderer_backend {
        let norm = rb.trim().to_lowercase();
        profiles[idx].renderer_backend = if norm == "vulkan" {
            "vulkan".to_string()
        } else {
            "opengl".to_string()
        };
    }
    let updated = profiles[idx].clone();
    save_profiles_sync(&profiles)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(updated)
}

// ==================== SYSTEM INFO & NATIVE FILE PICKER (launcher UI) ====================

#[derive(Debug, Clone, Serialize)]
pub struct SystemMemoryInfo {
    pub total_mb: u32,
    pub available_mb: u32,
    pub recommended_min_mb: u32,
    pub recommended_max_mb: u32,
}

/// Host RAM for the Settings RAM slider (total / available + the same safe recommendation used for new configs).
#[tauri::command]
pub fn get_system_memory() -> SystemMemoryInfo {
    let sys = System::new_with_specifics(
        RefreshKind::nothing().with_memory(MemoryRefreshKind::everything()),
    );
    let (recommended_min_mb, recommended_max_mb) = compute_dynamic_ram_bounds();
    SystemMemoryInfo {
        total_mb: (sys.total_memory() / (1024 * 1024)) as u32,
        available_mb: (sys.available_memory() / (1024 * 1024)) as u32,
        recommended_min_mb,
        recommended_max_mb,
    }
}

/// Opens the platform's native "open file" dialog to pick a Java binary (no extra Tauri plugin needed).
/// Linux: zenity, then kdialog · Windows: PowerShell OpenFileDialog · macOS: osascript.
/// Returns `None` when the user cancels or no picker is available.
#[tauri::command]
pub async fn browse_java_binary() -> Result<Option<String>, String> {
    tokio::task::spawn_blocking(|| {
        let attempts: Vec<(&str, Vec<String>)> = if cfg!(target_os = "windows") {
            vec![(
                "powershell",
                vec![
                    "-NoProfile".into(),
                    "-STA".into(),
                    "-Command".into(),
                    "Add-Type -AssemblyName System.Windows.Forms; $d = New-Object System.Windows.Forms.OpenFileDialog; $d.Title = 'Select java.exe / javaw.exe'; $d.Filter = 'Java (java*.exe)|java*.exe|All files (*.*)|*.*'; if ($d.ShowDialog() -eq 'OK') { $d.FileName }".into(),
                ],
            )]
        } else if cfg!(target_os = "macos") {
            vec![(
                "osascript",
                vec!["-e".into(), "POSIX path of (choose file with prompt \"Select the Java binary\")".into()],
            )]
        } else {
            vec![
                (
                    "zenity",
                    vec!["--file-selection".into(), "--title=Select the Java binary".into()],
                ),
                (
                    "kdialog",
                    vec!["--getopenfilename".into(), "/usr/lib/jvm".into()],
                ),
            ]
        };
        for (bin, args) in attempts {
            let mut cmd = Command::new(bin);
            cmd.args(&args);
            #[cfg(target_os = "windows")]
            {
                use std::os::windows::process::CommandExt;
                cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
            }
            match cmd.output() {
                Ok(out) => {
                    let path = String::from_utf8_lossy(&out.stdout).trim().to_string();
                    return Ok(if out.status.success() && !path.is_empty() { Some(path) } else { None });
                }
                Err(_) => continue, // picker not installed, try the next one
            }
        }
        Err("No native file picker available (install zenity or kdialog), enter the path manually.".to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}
