use crate::config::{cosmetics_dir, ensure_launcher_structure};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::{Arc, OnceLock};
use std::time::Duration;
use tokio::sync::Semaphore;

static HTTP_SEMAPHORE: OnceLock<Arc<Semaphore>> = OnceLock::new();

fn http_semaphore() -> Arc<Semaphore> {
    HTTP_SEMAPHORE
        .get_or_init(|| Arc::new(Semaphore::new(4)))
        .clone()
}

fn build_http_client() -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .user_agent("MagneticLauncher/0.1.0")
        .build()
        .map_err(|e| e.to_string())
}

async fn http_get_bytes_retry(client: &reqwest::Client, url: &str) -> Result<Vec<u8>, String> {
    let sem = http_semaphore();
    for attempt in 0..3u64 {
        let _permit = sem.acquire().await.map_err(|e| e.to_string())?;
        let resp = client.get(url).send().await.map_err(|e| e.to_string())?;
        if resp.status().as_u16() == 429 {
            drop(_permit);
            tokio::time::sleep(Duration::from_millis(650 * (attempt + 1))).await;
            continue;
        }
        if !resp.status().is_success() {
            return Err(format!("HTTP {} for {}", resp.status(), url));
        }
        return resp.bytes().await.map(|b| b.to_vec()).map_err(|e| e.to_string());
    }
    Err(format!("HTTP 429 rate limit exceeded for {}", url))
}

async fn http_get_text_retry(client: &reqwest::Client, url: &str) -> Result<String, String> {
    let bytes = http_get_bytes_retry(client, url).await?;
    String::from_utf8(bytes).map_err(|e| e.to_string())
}

async fn http_post_json_retry(client: &reqwest::Client, url: &str, payload: &Value) -> Result<Value, String> {
    let sem = http_semaphore();
    for attempt in 0..3u64 {
        let _permit = sem.acquire().await.map_err(|e| e.to_string())?;
        let resp = client.post(url).json(payload).send().await.map_err(|e| e.to_string())?;
        if resp.status().as_u16() == 429 {
            drop(_permit);
            tokio::time::sleep(Duration::from_millis(650 * (attempt + 1))).await;
            continue;
        }
        if !resp.status().is_success() {
            return Err(format!("Cosmetica API error: HTTP {}", resp.status()));
        }
        return resp.json::<Value>().await.map_err(|e| e.to_string());
    }
    Err("HTTP 429 rate limit exceeded for Cosmetica API".to_string())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct SelectedCosmetics {
    pub cape: Option<String>,
    pub hat: Option<String>,
    pub wings: Option<String>,
    pub aura: Option<String>,
    pub shoulder: Option<String>,
    pub skin_username: Option<String>,
    pub skin_url: Option<String>,
    pub skin_model: String,
}

impl Default for SelectedCosmetics {
    fn default() -> Self {
        Self {
            cape: None,
            hat: None,
            wings: None,
            aura: None,
            shoulder: None,
            skin_username: None,
            skin_url: None,
            skin_model: "classic".to_string(),
        }
    }
}

pub fn selected_cosmetics_path() -> Result<PathBuf, String> {
    Ok(cosmetics_dir()?.join("selected.json"))
}

pub fn load_cosmetics_sync() -> Result<SelectedCosmetics, String> {
    ensure_launcher_structure()?;
    let path = selected_cosmetics_path()?;
    if !path.exists() {
        let default = SelectedCosmetics::default();
        let json = serde_json::to_string_pretty(&default).map_err(|e| e.to_string())?;
        fs::write(&path, json).map_err(|e| e.to_string())?;
        return Ok(default);
    }
    let raw = fs::read_to_string(&path).map_err(|e| e.to_string())?;
    serde_json::from_str::<SelectedCosmetics>(&raw).map_err(|e| e.to_string())
}

pub fn save_cosmetics_file_only(cosmetics: &SelectedCosmetics) -> Result<(), String> {
    ensure_launcher_structure()?;
    let path = selected_cosmetics_path()?;
    let json = serde_json::to_string_pretty(cosmetics).map_err(|e| e.to_string())?;
    fs::write(&path, json).map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn get_cosmetics() -> Result<SelectedCosmetics, String> {
    load_cosmetics_sync()
}

#[tauri::command]
pub async fn save_cosmetics(cosmetics: SelectedCosmetics) -> Result<SelectedCosmetics, String> {
    save_cosmetics_file_only(&cosmetics)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(cosmetics)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct CosmeticPreset {
    pub id: String,
    pub name: String,
    pub cape: Option<String>,
    pub hat: Option<String>,
    pub wings: Option<String>,
    pub aura: Option<String>,
    pub shoulder: Option<String>,
}

impl Default for CosmeticPreset {
    fn default() -> Self {
        Self {
            id: String::new(),
            name: String::new(),
            cape: None,
            hat: None,
            wings: None,
            aura: None,
            shoulder: None,
        }
    }
}

fn presets_path() -> Result<PathBuf, String> {
    Ok(cosmetics_dir()?.join("presets.json"))
}

fn load_presets_sync() -> Result<Vec<CosmeticPreset>, String> {
    ensure_launcher_structure()?;
    let path = presets_path()?;
    if !path.exists() {
        let defaults: Vec<CosmeticPreset> = Vec::new();
        let json = serde_json::to_string_pretty(&defaults).map_err(|e| e.to_string())?;
        fs::write(&path, json).map_err(|e| e.to_string())?;
        return Ok(defaults);
    }
    let raw = fs::read_to_string(&path).map_err(|e| e.to_string())?;
    serde_json::from_str::<Vec<CosmeticPreset>>(&raw).map_err(|e| e.to_string())
}

fn save_presets_sync(presets: &[CosmeticPreset]) -> Result<(), String> {
    ensure_launcher_structure()?;
    let path = presets_path()?;
    let json = serde_json::to_string_pretty(presets).map_err(|e| e.to_string())?;
    fs::write(&path, json).map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn get_cosmetic_presets() -> Result<Vec<CosmeticPreset>, String> {
    load_presets_sync()
}

#[tauri::command]
pub async fn save_cosmetic_preset(
    name: String,
    cosmetics: SelectedCosmetics,
) -> Result<Vec<CosmeticPreset>, String> {
    let trimmed = name.trim();
    if trimmed.is_empty() {
        return Err("Preset name cannot be empty".to_string());
    }
    let mut presets = load_presets_sync()?;
    let id = format!("preset-{}", uuid::Uuid::new_v4());
    presets.push(CosmeticPreset {
        id,
        name: trimmed.to_string(),
        cape: cosmetics.cape,
        hat: cosmetics.hat,
        wings: cosmetics.wings,
        aura: cosmetics.aura,
        shoulder: cosmetics.shoulder,
    });
    save_presets_sync(&presets)?;
    Ok(presets)
}

#[tauri::command]
pub async fn delete_cosmetic_preset(preset_id: String) -> Result<Vec<CosmeticPreset>, String> {
    let mut presets = load_presets_sync()?;
    presets.retain(|p| p.id != preset_id);
    save_presets_sync(&presets)?;
    Ok(presets)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CustomCapeInfo {
    pub id: String,
    pub name: String,
    pub data_url: String,
}

#[tauri::command]
pub async fn list_custom_capes() -> Result<Vec<CustomCapeInfo>, String> {
    ensure_launcher_structure()?;
    let capes_dir = cosmetics_dir()?.join("capes");
    if !capes_dir.exists() {
        fs::create_dir_all(&capes_dir).map_err(|e| e.to_string())?;
    }
    let mut out = Vec::new();
    let entries = fs::read_dir(&capes_dir).map_err(|e| e.to_string())?;
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let Some(ext) = path.extension().and_then(|e| e.to_str()) else {
            continue;
        };
        if !ext.eq_ignore_ascii_case("png") {
            continue;
        }
        let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else {
            continue;
        };
        if let Ok(bytes) = fs::read(&path) {
            if bytes.len() > 8 && bytes.starts_with(b"\x89PNG") {
                let data_url = format!("data:image/png;base64,{}", crate::accounts::encode_base64(&bytes));
                out.push(CustomCapeInfo {
                    id: format!("custom:{}", stem),
                    name: stem.to_string(),
                    data_url,
                });
            }
        }
    }
    out.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    Ok(out)
}

/// Imports a local PNG cape into `~/.magnetic-client/cosmetics/capes/` (shared with the client's `custom:` capes)
/// and returns the refreshed list. `data_base64` may be a raw base64 string or a `data:image/png;base64,` URL.
#[tauri::command]
pub async fn import_custom_cape(file_name: String, data_base64: String) -> Result<Vec<CustomCapeInfo>, String> {
    ensure_launcher_structure()?;
    let raw = data_base64
        .split_once("base64,")
        .map(|(_, b)| b)
        .unwrap_or(&data_base64)
        .trim();
    let bytes = crate::accounts::decode_base64(raw).ok_or("Invalid image data")?;
    if bytes.len() < 24 || !bytes.starts_with(b"\x89PNG") {
        return Err("Only PNG cape textures are supported".to_string());
    }
    if bytes.len() > 4 * 1024 * 1024 {
        return Err("Cape texture is too large (max 4 MB)".to_string());
    }
    let stem = std::path::Path::new(&file_name)
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("cape");
    let mut safe: String = stem
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '-' || c == '_' { c } else { '_' })
        .collect();
    safe.truncate(48);
    if safe.trim_matches('_').is_empty() {
        safe = "cape".to_string();
    }
    let capes_dir = cosmetics_dir()?.join("capes");
    fs::create_dir_all(&capes_dir).map_err(|e| e.to_string())?;
    let mut target = capes_dir.join(format!("{}.png", safe));
    let mut n = 2;
    while target.exists() {
        target = capes_dir.join(format!("{}_{}.png", safe, n));
        n += 1;
    }
    fs::write(&target, &bytes).map_err(|e| e.to_string())?;
    list_custom_capes().await
}

// ==================== COSMETICA API + USER LIBRARY + ASSET CACHE ====================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CosmeticaCatalogItem {
    pub id: String,
    pub category: String,
    pub name: String,
    pub description: String,
    pub texture_url: Option<String>,
    pub thumbnail_url: Option<String>,
    pub model_url: Option<String>,
    pub attachment: String,
    pub frames: u32,
    pub ticks_per_frame: u32,
    pub offset: Vec<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CosmeticaSearchResult {
    pub items: Vec<CosmeticaCatalogItem>,
    pub page: u32,
    pub estimated_pages: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CosmeticaLoadoutResult {
    pub uuid: String,
    pub username: String,
    pub cape: Option<String>,
    pub hat: Option<String>,
    pub wings: Option<String>,
    pub shoulder: Option<String>,
    pub items: Vec<CosmeticaCatalogItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CosmeticaItemAssets {
    pub id: String,
    pub texture_data_url: Option<String>,
    pub thumbnail_data_url: Option<String>,
    pub model_json: Option<String>,
}

fn cache_dir() -> Result<PathBuf, String> {
    let dir = cosmetics_dir()?.join("cache");
    if !dir.exists() {
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    }
    Ok(dir)
}

fn cache_textures_dir() -> Result<PathBuf, String> {
    let dir = cache_dir()?.join("textures");
    if !dir.exists() {
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    }
    Ok(dir)
}

fn cache_models_dir() -> Result<PathBuf, String> {
    let dir = cache_dir()?.join("models");
    if !dir.exists() {
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    }
    Ok(dir)
}

fn sanitize_id(id: &str) -> String {
    id.chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '_' || c == '-' { c.to_ascii_lowercase() } else { '_' })
        .collect()
}

fn library_path() -> Result<PathBuf, String> {
    ensure_launcher_structure()?;
    Ok(cosmetics_dir()?.join("library.json"))
}

fn load_library_sync() -> Result<Vec<CosmeticaCatalogItem>, String> {
    let path = library_path()?;
    if !path.exists() {
        return Ok(Vec::new());
    }
    let raw = fs::read_to_string(&path).map_err(|e| e.to_string())?;
    let items = serde_json::from_str::<Vec<CosmeticaCatalogItem>>(&raw).unwrap_or_default();
    Ok(items)
}

fn save_library_sync(items: &[CosmeticaCatalogItem]) -> Result<(), String> {
    let path = library_path()?;
    let json = serde_json::to_string_pretty(items).map_err(|e| e.to_string())?;
    fs::write(&path, json).map_err(|e| e.to_string())
}

fn merge_into_library(new_items: &[CosmeticaCatalogItem]) -> Result<Vec<CosmeticaCatalogItem>, String> {
    let existing = load_library_sync().unwrap_or_default();
    let mut map: HashMap<String, CosmeticaCatalogItem> = existing.into_iter().map(|i| (i.id.clone(), i)).collect();
    for item in new_items {
        if !item.id.is_empty() {
            map.insert(item.id.clone(), item.clone());
        }
    }
    let mut merged: Vec<CosmeticaCatalogItem> = map.into_values().collect();
    merged.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    save_library_sync(&merged)?;
    Ok(merged)
}

fn parse_cape_value(cloak: &Value) -> Option<CosmeticaCatalogItem> {
    let id = cloak["id"].as_str()?;
    let tex = cloak["texture"].as_str().or_else(|| cloak["image"].as_str())?;
    Some(CosmeticaCatalogItem {
        id: id.to_string(),
        category: "cape".to_string(),
        name: cloak["name"].as_str().unwrap_or(id).to_string(),
        description: cloak["description"].as_str().unwrap_or("Cosmetica Cape").to_string(),
        texture_url: Some(tex.to_string()),
        thumbnail_url: cloak["thumbnail"].as_str().map(str::to_string),
        model_url: None,
        attachment: "body".to_string(),
        frames: cloak["frames"].as_u64().unwrap_or(1) as u32,
        ticks_per_frame: cloak["ticksPerFrame"].as_u64().unwrap_or(5) as u32,
        offset: vec![0.0, 0.0, 0.0],
    })
}

fn parse_accessory_value(acc: &Value, slot_offset: Option<Vec<f64>>, forced_cat: Option<&str>) -> Option<CosmeticaCatalogItem> {
    let id = acc["id"].as_str()?;
    let name = acc["name"].as_str().unwrap_or(id);
    let attachment = acc["attachment"].as_str().unwrap_or("body");
    let cat = forced_cat
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| classify_accessory(attachment, name));
    let offset = slot_offset.unwrap_or_else(|| {
        acc["offset"]
            .as_array()
            .map(|a| a.iter().filter_map(|v| v.as_f64()).collect())
            .unwrap_or_else(|| vec![0.0, 0.0, 0.0])
    });

    Some(CosmeticaCatalogItem {
        id: id.to_string(),
        category: cat,
        name: name.to_string(),
        description: acc["description"].as_str().unwrap_or("Cosmetica 3D Model").to_string(),
        texture_url: acc["texture"].as_str().map(str::to_string),
        thumbnail_url: acc["thumbnail"].as_str().map(str::to_string),
        model_url: acc["model"].as_str().map(str::to_string),
        attachment: attachment.to_string(),
        frames: acc["frames"].as_u64().unwrap_or(1) as u32,
        ticks_per_frame: acc["ticksPerFrame"].as_u64().unwrap_or(5) as u32,
        offset,
    })
}

async fn search_cosmetica_internal(
    client: &reqwest::Client,
    query: &str,
    category: &str,
    page: u32,
    page_size: u32,
) -> Result<CosmeticaSearchResult, String> {
    let attachments: Vec<&str> = match category {
        "cape" => vec!["cloak"],
        "hat" => vec!["head"],
        "wings" => vec!["body"],
        "shoulder" => vec!["body", "arm", "leg"],
        _ => vec![],
    };

    let mut payload = json!({
        "query": query.trim(),
        "page": page.max(1),
        "pageSize": page_size.clamp(1, 50),
        "sortBy": "most-popular"
    });
    if !attachments.is_empty() {
        payload["attachments"] = json!(attachments);
    }

    let root = http_post_json_retry(client, "https://api.cosmetica.cc/search/cosmetics", &payload).await?;
    let mut items = Vec::new();

    if let Some(arr) = root["results"].as_array() {
        for entry in arr {
            let etype = entry["type"].as_str().unwrap_or("");
            if etype == "animated_texture_cosmetic" {
                if let Some(item) = parse_cape_value(&entry["animatedTextureCosmetic"]) {
                    items.push(item);
                }
            } else if etype == "accessory" {
                if let Some(item) = parse_accessory_value(&entry["accessory"], None, Some(category)) {
                    items.push(item);
                }
            }
        }
    }

    Ok(CosmeticaSearchResult {
        items,
        page: root["page"].as_u64().unwrap_or(page as u64) as u32,
        estimated_pages: root["estimatedPages"].as_u64().unwrap_or(1) as u32,
    })
}

#[tauri::command]
pub async fn cosmetica_search(
    query: String,
    category: String,
    page: Option<u32>,
    page_size: Option<u32>,
) -> Result<CosmeticaSearchResult, String> {
    let client = build_http_client()?;
    search_cosmetica_internal(&client, &query, &category, page.unwrap_or(1), page_size.unwrap_or(24)).await
}

#[tauri::command]
pub async fn cosmetica_get_catalog() -> Result<Vec<CosmeticaCatalogItem>, String> {
    let existing = load_library_sync().unwrap_or_default();
    if !existing.is_empty() {
        return Ok(existing);
    }

    let client = build_http_client()?;
    let mut collected = Vec::new();
    for cat in ["cape", "hat", "wings"] {
        if let Ok(res) = search_cosmetica_internal(&client, "", cat, 1, 16).await {
            collected.extend(res.items);
        }
    }
    if collected.is_empty() {
        return Ok(Vec::new());
    }
    merge_into_library(&collected)
}

#[tauri::command]
pub async fn cosmetica_get_item_assets(
    id: String,
    texture_url: Option<String>,
    thumbnail_url: Option<String>,
    model_url: Option<String>,
) -> Result<CosmeticaItemAssets, String> {
    let safe_id = sanitize_id(&id);
    let tex_dir = cache_textures_dir()?;
    let mod_dir = cache_models_dir()?;
    let client = build_http_client()?;

    let mut texture_data_url: Option<String> = None;
    if let Some(url) = texture_url.as_deref().filter(|s| !s.is_empty()) {
        let tex_path = tex_dir.join(format!("{}.png", safe_id));
        let bytes = if tex_path.is_file() {
            fs::read(&tex_path).ok()
        } else if let Some(b64) = url.strip_prefix("data:image/png;base64,") {
            let decoded = crate::accounts::decode_base64(b64);
            if let Some(ref b) = decoded {
                let _ = fs::write(&tex_path, b);
            }
            decoded
        } else {
            match http_get_bytes_retry(&client, url).await {
                Ok(b) if b.len() > 8 => {
                    let _ = fs::write(&tex_path, &b);
                    Some(b)
                }
                _ => None,
            }
        };
        if let Some(b) = bytes {
            texture_data_url = Some(format!("data:image/png;base64,{}", crate::accounts::encode_base64(&b)));
        }
    }

    let mut thumbnail_data_url: Option<String> = None;
    if let Some(url) = thumbnail_url.as_deref().filter(|s| !s.is_empty()) {
        let is_webp = url.to_ascii_lowercase().ends_with(".webp");
        let ext = if is_webp { "webp" } else { "png" };
        let mime = if is_webp { "image/webp" } else { "image/png" };
        let thumb_path = tex_dir.join(format!("{}_thumb.{}", safe_id, ext));
        let bytes = if thumb_path.is_file() {
            fs::read(&thumb_path).ok()
        } else {
            match http_get_bytes_retry(&client, url).await {
                Ok(b) if b.len() > 8 => {
                    let _ = fs::write(&thumb_path, &b);
                    Some(b)
                }
                _ => None,
            }
        };
        if let Some(b) = bytes {
            thumbnail_data_url = Some(format!("data:{};base64,{}", mime, crate::accounts::encode_base64(&b)));
        }
    }
    if thumbnail_data_url.is_none() {
        thumbnail_data_url = texture_data_url.clone();
    }

    let mut model_json: Option<String> = None;
    if let Some(url) = model_url.as_deref().filter(|s| !s.is_empty()) {
        let model_path = mod_dir.join(format!("{}.json", safe_id));
        if model_path.is_file() {
            model_json = fs::read_to_string(&model_path).ok();
        } else if let Ok(raw) = http_get_text_retry(&client, url).await {
            if !raw.trim().is_empty() {
                let _ = fs::write(&model_path, &raw);
                model_json = Some(raw);
            }
        }
    }

    Ok(CosmeticaItemAssets {
        id,
        texture_data_url,
        thumbnail_data_url,
        model_json,
    })
}

fn format_uuid_32(raw: &str) -> String {
    let clean: String = raw.chars().filter(|c| *c != '-').collect();
    if clean.len() != 32 {
        return raw.to_string();
    }
    format!(
        "{}-{}-{}-{}-{}",
        &clean[0..8],
        &clean[8..12],
        &clean[12..16],
        &clean[16..20],
        &clean[20..32]
    )
    .to_lowercase()
}

fn classify_accessory(attachment: &str, name: &str) -> String {
    if attachment.eq_ignore_ascii_case("head") {
        return "hat".to_string();
    }
    let lower = name.to_lowercase();
    if lower.contains("wing") || lower.contains("skrzyd") || lower.contains("cross") {
        return "wings".to_string();
    }
    "shoulder".to_string()
}

#[tauri::command]
pub async fn cosmetica_lookup_user(query: String) -> Result<CosmeticaLoadoutResult, String> {
    let trimmed = query.trim();
    if trimmed.is_empty() {
        return Err("Wpisz nick lub UUID gracza".to_string());
    }
    let client = build_http_client()?;

    let clean = trimmed.replace('-', "");
    let uuid = if clean.len() == 32 && clean.chars().all(|c| c.is_ascii_hexdigit()) {
        format_uuid_32(&clean)
    } else {
        let mojang_url = format!("https://api.mojang.com/users/profiles/minecraft/{}", trimmed);
        let raw_mojang = http_get_text_retry(&client, &mojang_url)
            .await
            .map_err(|_| format!("Minecraft player not found: {}", trimmed))?;
        let val: Value = serde_json::from_str(&raw_mojang).map_err(|e| e.to_string())?;
        let raw_id = val["id"].as_str().ok_or_else(|| "Missing UUID from Mojang API".to_string())?;
        format_uuid_32(raw_id)
    };

    let users_dir = cache_dir()?.join("users");
    if !users_dir.exists() {
        fs::create_dir_all(&users_dir).map_err(|e| e.to_string())?;
    }
    let cos_url = format!("https://api.cosmetica.cc/users/{}", uuid);
    let raw_json = http_get_text_retry(&client, &cos_url)
        .await
        .map_err(|_| format!("Player {} does not have a Cosmetica profile", trimmed))?;
    let _ = fs::write(users_dir.join(format!("{}.json", uuid)), &raw_json);
    let root: Value = serde_json::from_str(&raw_json).map_err(|e| e.to_string())?;

    let username = root["username"].as_str().unwrap_or(trimmed).to_string();
    let mut items = Vec::new();
    let mut cape_id: Option<String> = None;
    let mut hat_id: Option<String> = None;
    let mut wings_id: Option<String> = None;
    let mut shoulder_id: Option<String> = None;

    let cloak_val = if root["outfit"]["cloak"].is_object() {
        Some(&root["outfit"]["cloak"])
    } else if root["externalCape"].is_object() {
        Some(&root["externalCape"])
    } else {
        None
    };

    if let Some(cloak) = cloak_val {
        if let Some(item) = parse_cape_value(cloak) {
            cape_id = Some(item.id.clone());
            items.push(item);
        }
    }

    if let Some(arr) = root["outfit"]["accessories"].as_array() {
        for slot in arr {
            let slot_offset = slot["rawOffset"]
                .as_array()
                .map(|a| a.iter().filter_map(|v| v.as_f64()).collect());
            if let Some(item) = parse_accessory_value(&slot["accessory"], slot_offset, None) {
                match item.category.as_str() {
                    "hat" if hat_id.is_none() => hat_id = Some(item.id.clone()),
                    "wings" if wings_id.is_none() => wings_id = Some(item.id.clone()),
                    "shoulder" if shoulder_id.is_none() => shoulder_id = Some(item.id.clone()),
                    _ => {}
                }
                items.push(item);
            }
        }
    }

    if !items.is_empty() {
        let _ = merge_into_library(&items);
    }

    Ok(CosmeticaLoadoutResult {
        uuid,
        username,
        cape: cape_id,
        hat: hat_id,
        wings: wings_id,
        shoulder: shoulder_id,
        items,
    })
}
