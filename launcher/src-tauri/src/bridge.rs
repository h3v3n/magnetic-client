use crate::accounts::{get_active_account_sync, load_accounts_sync, save_accounts_sync, AccountType};
use crate::config::{base_dir, ensure_launcher_structure, load_config_sync, load_social_data_sync};
use crate::cosmetics::{load_cosmetics_sync, save_cosmetics_file_only};
use notify::{Event, EventKind, RecommendedWatcher, RecursiveMode, Watcher};
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter, Manager};

static LAST_SELF_WRITE: OnceLock<Mutex<(String, Instant)>> = OnceLock::new();

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(default)]
pub struct BridgeAccount {
    pub username: String,
    pub uuid: String,
    pub account_type: String,
    pub skin_url: Option<String>,
}

impl Default for BridgeAccount {
    fn default() -> Self {
        Self {
            username: String::new(),
            uuid: String::new(),
            account_type: "offline".to_string(),
            skin_url: None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(default)]
pub struct BridgeCosmetics {
    pub cape: Option<String>,
    pub hat: Option<String>,
    pub wings: Option<String>,
    pub aura: Option<String>,
    pub shoulder: Option<String>,
}

impl Default for BridgeCosmetics {
    fn default() -> Self {
        Self {
            cape: None,
            hat: None,
            wings: None,
            aura: None,
            shoulder: None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(default)]
pub struct BridgeUiTheme {
    pub theme_id: String,
    pub accent_color: String,
    pub blur_strength: u32,
    pub dark_glass: bool,
}

impl Default for BridgeUiTheme {
    fn default() -> Self {
        Self {
            theme_id: "obsidian-white".to_string(),
            accent_color: "#F4F4F5".to_string(),
            blur_strength: 16,
            dark_glass: true,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(default)]
pub struct BridgeState {
    pub active_profile: String,
    pub active_account: Option<BridgeAccount>,
    pub cosmetics: BridgeCosmetics,
    pub ui_theme: BridgeUiTheme,
    pub launcher_action: Option<String>,
    pub social_revision: u64,
}

impl Default for BridgeState {
    fn default() -> Self {
        Self {
            active_profile: crate::config::DEFAULT_PROFILE_ID.to_string(),
            active_account: None,
            cosmetics: BridgeCosmetics::default(),
            ui_theme: BridgeUiTheme::default(),
            launcher_action: None,
            social_revision: 0,
        }
    }
}

pub fn bridge_file_path() -> Result<PathBuf, String> {
    Ok(base_dir()?.join("bridge.json"))
}

fn record_self_write(json: &str) {
    let lock = LAST_SELF_WRITE.get_or_init(|| Mutex::new((String::new(), Instant::now())));
    if let Ok(mut guard) = lock.lock() {
        *guard = (json.to_string(), Instant::now());
    }
}

fn is_recent_self_write(json: &str) -> bool {
    let lock = LAST_SELF_WRITE.get_or_init(|| Mutex::new((String::new(), Instant::now())));
    if let Ok(guard) = lock.lock() {
        return guard.0 == json && guard.1.elapsed() < Duration::from_millis(600);
    }
    false
}

pub fn load_bridge_sync() -> Result<BridgeState, String> {
    ensure_launcher_structure()?;
    let path = bridge_file_path()?;
    if !path.exists() {
        let initial = build_bridge_from_launcher_state(None)?;
        save_bridge_atomic(&initial)?;
        return Ok(initial);
    }
    let raw = fs::read_to_string(&path).map_err(|e| e.to_string())?;
    if raw.trim().is_empty() {
        let initial = build_bridge_from_launcher_state(None)?;
        return Ok(initial);
    }
    serde_json::from_str::<BridgeState>(&raw).map_err(|e| format!("Failed to parse bridge.json: {}", e))
}

pub fn save_bridge_atomic(state: &BridgeState) -> Result<(), String> {
    ensure_launcher_structure()?;
    let path = bridge_file_path()?;
    let tmp = base_dir()?.join("bridge.json.tmp");
    let json = serde_json::to_string_pretty(state).map_err(|e| e.to_string())?;
    record_self_write(&json);
    fs::write(&tmp, &json).map_err(|e| format!("Failed to write bridge.json.tmp: {}", e))?;
    fs::rename(&tmp, &path).map_err(|e| format!("Failed to replace bridge.json: {}", e))?;
    Ok(())
}

fn build_bridge_from_launcher_state(existing: Option<&BridgeState>) -> Result<BridgeState, String> {
    let cfg = load_config_sync()?;
    let cos = load_cosmetics_sync()?;
    let acc = get_active_account_sync().map(|a| BridgeAccount {
        username: a.username,
        uuid: a.uuid,
        account_type: match a.account_type {
            AccountType::Microsoft => "microsoft".to_string(),
            AccountType::Offline => "offline".to_string(),
        },
        skin_url: a.skin_url,
    });

    Ok(BridgeState {
        active_profile: cfg.active_profile_id,
        active_account: acc,
        cosmetics: BridgeCosmetics {
            cape: cos.cape,
            hat: cos.hat,
            wings: cos.wings,
            aura: cos.aura,
            shoulder: cos.shoulder,
        },
        ui_theme: existing
            .map(|e| e.ui_theme.clone())
            .unwrap_or_default(),
        launcher_action: None,
        social_revision: existing.map(|e| e.social_revision.wrapping_add(1)).unwrap_or(1),
    })
}

pub fn sync_bridge_from_launcher_state() {
    let existing = bridge_file_path()
        .ok()
        .and_then(|p| fs::read_to_string(p).ok())
        .and_then(|raw| serde_json::from_str::<BridgeState>(&raw).ok());

    if let Ok(state) = build_bridge_from_launcher_state(existing.as_ref()) {
        if let Err(err) = save_bridge_atomic(&state) {
            eprintln!("[Bridge] Failed to save bridge.json: {}", err);
        }
    }
}

pub fn ensure_bridge_initialized() {
    if let Err(err) = load_bridge_sync() {
        eprintln!("[Bridge] Initialization warning for bridge.json: {}", err);
    }
    sync_bridge_from_launcher_state();
}

#[tauri::command]
pub async fn get_bridge_state() -> Result<BridgeState, String> {
    load_bridge_sync()
}

#[tauri::command]
pub async fn save_bridge_theme(ui_theme: BridgeUiTheme) -> Result<BridgeState, String> {
    let mut state = load_bridge_sync()?;
    state.ui_theme = ui_theme;
    save_bridge_atomic(&state)?;
    Ok(state)
}

fn handle_bridge_file_change(app: &AppHandle, last_emitted: &mut Option<BridgeState>) {
    let Ok(path) = bridge_file_path() else {
        return;
    };
    if !path.is_file() {
        return;
    }

    // Small retry loop in case non-atomic writer is mid-flush
    let mut parsed: Option<BridgeState> = None;
    let mut raw_text = String::new();
    for attempt in 0..3 {
        if let Ok(raw) = fs::read_to_string(&path) {
            if !raw.trim().is_empty() {
                if let Ok(state) = serde_json::from_str::<BridgeState>(&raw) {
                    raw_text = raw;
                    parsed = Some(state);
                    break;
                }
            }
        }
        if attempt < 2 {
            std::thread::sleep(Duration::from_millis(25));
        }
    }

    let Some(mut state) = parsed else {
        return;
    };

    if is_recent_self_write(&raw_text) && state.launcher_action.is_none() {
        return;
    }

    let action_to_run = state
        .launcher_action
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    if last_emitted.as_ref() == Some(&state) && action_to_run.is_none() {
        return;
    }

    // Persist incoming cosmetics changes from the client back into selected.json
    if let Ok(mut selected) = load_cosmetics_sync() {
        if selected.cape != state.cosmetics.cape
            || selected.hat != state.cosmetics.hat
            || selected.wings != state.cosmetics.wings
            || selected.aura != state.cosmetics.aura
            || selected.shoulder != state.cosmetics.shoulder
        {
            selected.cape = state.cosmetics.cape.clone();
            selected.hat = state.cosmetics.hat.clone();
            selected.wings = state.cosmetics.wings.clone();
            selected.aura = state.cosmetics.aura.clone();
            selected.shoulder = state.cosmetics.shoulder.clone();
            let _ = save_cosmetics_file_only(&selected);
        }
    }

    // Persist incoming active_account switch from the client back into accounts.json
    if let Some(ref bridge_acc) = state.active_account {
        if let Ok(mut accounts) = load_accounts_sync() {
            let currently_active_uuid = accounts
                .iter()
                .find(|a| a.active)
                .map(|a| a.uuid.clone());
            if currently_active_uuid.as_deref() != Some(bridge_acc.uuid.as_str()) {
                let mut matched = false;
                for acc in &mut accounts {
                    let is_target = acc.uuid.eq_ignore_ascii_case(&bridge_acc.uuid)
                        || acc.username.eq_ignore_ascii_case(&bridge_acc.username);
                    acc.active = is_target;
                    if is_target {
                        matched = true;
                    }
                }
                if matched {
                    let _ = save_accounts_sync(&accounts);
                    let _ = app.emit("accounts-updated", &accounts);
                }
            }
        }
    }

    let emit_payload = state.clone();

    if action_to_run.is_some() {
        state.launcher_action = None;
        let _ = save_bridge_atomic(&state);

        if let Some(win) = app.get_webview_window("main") {
            let _ = win.unminimize();
            let _ = win.show();
            let _ = win.set_focus();
        }
    }

    *last_emitted = Some(state);
    let _ = app.emit("bridge-updated", &emit_payload);
}

pub fn start_bridge_watcher(app: AppHandle) {
    ensure_bridge_initialized();

    let Ok(watch_dir) = base_dir() else {
        return;
    };

    std::thread::Builder::new()
        .name("magnetic-bridge-watcher".to_string())
        .spawn(move || {
            let (tx, rx) = std::sync::mpsc::channel::<notify::Result<Event>>();
            let mut watcher: RecommendedWatcher = match notify::recommended_watcher(move |res| {
                let _ = tx.send(res);
            }) {
                Ok(w) => w,
                Err(err) => {
                    eprintln!("[Bridge] Unable to start notify watcher: {}", err);
                    return;
                }
            };

            if let Err(err) = watcher.watch(&watch_dir, RecursiveMode::NonRecursive) {
                eprintln!("[Bridge] Unable to watch {:?}: {}", watch_dir, err);
                return;
            }

            let mut last_emitted: Option<BridgeState> = load_bridge_sync().ok();

            for event_res in rx {
                let Ok(event) = event_res else {
                    continue;
                };
                let is_relevant_kind = matches!(
                    event.kind,
                    EventKind::Create(_) | EventKind::Modify(_) | EventKind::Any
                );
                if !is_relevant_kind {
                    continue;
                }
                let touches_bridge = event.paths.iter().any(|p| {
                    p.file_name()
                        .and_then(|n| n.to_str())
                        .map(|n| n == "bridge.json")
                        .unwrap_or(false)
                });
                let touches_social = event.paths.iter().any(|p| {
                    p.file_name()
                        .and_then(|n| n.to_str())
                        .map(|n| n == "social.json")
                        .unwrap_or(false)
                });
                if touches_bridge {
                    handle_bridge_file_change(&app, &mut last_emitted);
                }
                if touches_social {
                    if let Ok(social) = load_social_data_sync() {
                        let _ = app.emit("social-updated", &social);
                    }
                }
            }
        })
        .ok();
}
