use crate::accounts::encode_base64;
use crate::config::{base_dir, shared_assets_dir, versions_dir};
use serde_json::Value;
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use zip::ZipArchive;

const FACE_FILES: [&str; 6] = [
    "panorama_0.png",
    "panorama_1.png",
    "panorama_2.png",
    "panorama_3.png",
    "panorama_4.png",
    "panorama_5.png",
];

fn encode_png_data_url(bytes: &[u8]) -> String {
    format!("data:image/png;base64,{}", encode_base64(bytes))
}

fn load_six_from_dir(dir: &Path) -> Option<Vec<String>> {
    let mut out = Vec::with_capacity(6);
    for name in FACE_FILES {
        let p = dir.join(name);
        let meta = fs::metadata(&p).ok()?;
        if !meta.is_file() || meta.len() < 500 {
            return None;
        }
        let bytes = fs::read(&p).ok()?;
        out.push(encode_png_data_url(&bytes));
    }
    Some(out)
}

fn active_client_panorama_folder(base: &Path) -> String {
    let prefs = base.join("menu-prefs.json");
    if let Ok(raw) = fs::read_to_string(prefs) {
        if let Ok(val) = serde_json::from_str::<Value>(&raw) {
            if let Some(folder) = val.get("panoramaFolder").and_then(|v| v.as_str()) {
                let clean = folder.trim();
                if !clean.is_empty() && !clean.contains("..") && !clean.contains('/') && !clean.contains('\\') {
                    return clean.to_string();
                }
            }
        }
    }
    "winter_village".to_string()
}

fn load_from_asset_index() -> Option<Vec<String>> {
    let assets_dir = shared_assets_dir().ok()?;
    let indexes_dir = assets_dir.join("indexes");
    let objects_dir = assets_dir.join("objects");
    let entries = fs::read_dir(&indexes_dir).ok()?;

    let mut index_paths: Vec<PathBuf> = entries
        .filter_map(|e| e.ok().map(|x| x.path()))
        .filter(|p| p.extension().and_then(|s| s.to_str()) == Some("json"))
        .collect();
    index_paths.sort();
    index_paths.reverse();

    for idx_path in index_paths {
        let Ok(raw) = fs::read_to_string(&idx_path) else {
            continue;
        };
        let Ok(parsed) = serde_json::from_str::<Value>(&raw) else {
            continue;
        };
        let Some(objs) = parsed.get("objects").and_then(|v| v.as_object()) else {
            continue;
        };

        let mut faces = Vec::with_capacity(6);
        let mut ok = true;
        for name in FACE_FILES {
            let key = format!("minecraft/textures/gui/title/background/{}", name);
            let Some(hash) = objs.get(&key).and_then(|v| v.get("hash")).and_then(|h| h.as_str()) else {
                ok = false;
                break;
            };
            if hash.len() < 2 {
                ok = false;
                break;
            }
            let obj_path = objects_dir.join(&hash[0..2]).join(hash);
            let Ok(bytes) = fs::read(&obj_path) else {
                ok = false;
                break;
            };
            if bytes.len() < 500 {
                ok = false;
                break;
            }
            faces.push(encode_png_data_url(&bytes));
        }
        if ok && faces.len() == 6 {
            return Some(faces);
        }
    }
    None
}

fn load_from_minecraft_jars() -> Option<Vec<String>> {
    let vdir = versions_dir().ok()?;
    let entries = fs::read_dir(&vdir).ok()?;
    let mut jars: Vec<PathBuf> = Vec::new();
    for entry in entries.filter_map(|e| e.ok()) {
        let p = entry.path();
        if p.is_dir() {
            if let Some(name) = p.file_name().and_then(|n| n.to_str()) {
                let jar = p.join(format!("{}.jar", name));
                if jar.is_file() {
                    jars.push(jar);
                }
            }
        }
    }
    jars.sort();
    jars.reverse();

    for jar in jars {
        let Ok(file) = File::open(&jar) else {
            continue;
        };
        let Ok(mut archive) = ZipArchive::new(file) else {
            continue;
        };
        let mut faces = Vec::with_capacity(6);
        let mut ok = true;
        for name in FACE_FILES {
            let entry_name = format!("assets/minecraft/textures/gui/title/background/{}", name);
            let Ok(mut entry) = archive.by_name(&entry_name) else {
                ok = false;
                break;
            };
            if entry.size() < 500 {
                ok = false;
                break;
            }
            let mut buf = Vec::with_capacity(entry.size() as usize);
            if entry.read_to_end(&mut buf).is_err() {
                ok = false;
                break;
            }
            faces.push(encode_png_data_url(&buf));
        }
        if ok && faces.len() == 6 {
            return Some(faces);
        }
    }
    None
}

#[tauri::command]
pub fn get_panorama_faces() -> Result<Vec<String>, String> {
    if let Ok(base) = base_dir() {
        let active_folder = active_client_panorama_folder(&base);
        let custom_dir = base.join("panoramas").join(active_folder);
        if let Some(faces) = load_six_from_dir(&custom_dir) {
            return Ok(faces);
        }
    }

    let manifest_assets = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join("assets")
        .join("panorama");
    if let Some(faces) = load_six_from_dir(&manifest_assets) {
        return Ok(faces);
    }

    if let Some(faces) = load_from_asset_index() {
        return Ok(faces);
    }

    if let Some(faces) = load_from_minecraft_jars() {
        return Ok(faces);
    }

    Err("Missing panorama textures (panorama_0..5.png)".to_string())
}
