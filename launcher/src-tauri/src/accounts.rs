use crate::config::{accounts_file_path, ensure_launcher_structure, load_config_sync};
use crate::installer::build_http_client;
use serde::{Deserialize, Serialize};
use std::fs;
use uuid::Builder;

const DEFAULT_MS_CLIENT_ID: &str = "c36a9fb6-4f2a-41ff-90bd-ae7cc92031eb";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum AccountType {
    Offline,
    Microsoft,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MinecraftAccount {
    pub id: String,
    pub username: String,
    pub uuid: String,
    pub account_type: AccountType,
    pub access_token: Option<String>,
    pub refresh_token: Option<String>,
    pub skin_url: Option<String>,
    pub slim: bool,
    pub active: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeviceCodeStartResponse {
    pub device_code: String,
    pub user_code: String,
    pub verification_uri: String,
    pub expires_in: u64,
    pub interval: u64,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MicrosoftPollResponse {
    pub status: String, // "pending" | "success" | "error"
    pub message: String,
    pub account: Option<MinecraftAccount>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlayerSkinInfo {
    pub username: String,
    pub uuid: String,
    pub skin_url: Option<String>,
    pub cape_url: Option<String>,
    pub slim: bool,
}

#[derive(Debug, Deserialize)]
struct MsDeviceCodeApi {
    device_code: String,
    user_code: String,
    verification_uri: String,
    expires_in: u64,
    interval: Option<u64>,
    message: Option<String>,
}

#[derive(Debug, Deserialize)]
struct MsTokenApi {
    access_token: Option<String>,
    refresh_token: Option<String>,
    error: Option<String>,
    error_description: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "PascalCase")]
struct XboxAuthResponse {
    token: String,
    display_claims: XboxDisplayClaims,
}

#[derive(Debug, Deserialize)]
struct XboxDisplayClaims {
    xui: Vec<XboxXui>,
}

#[derive(Debug, Deserialize)]
struct XboxXui {
    uhs: String,
}

#[derive(Debug, Deserialize)]
struct McLoginResponse {
    access_token: String,
}

#[derive(Debug, Deserialize)]
struct McProfileResponse {
    id: String,
    name: String,
    skins: Option<Vec<McProfileSkin>>,
}

#[derive(Debug, Deserialize)]
struct McProfileSkin {
    state: Option<String>,
    url: String,
    variant: Option<String>,
}

#[derive(Debug, Deserialize)]
struct AshconUser {
    uuid: String,
    username: String,
    textures: Option<AshconTextures>,
}

#[derive(Debug, Deserialize)]
struct AshconTextures {
    slim: Option<bool>,
    skin: Option<AshconTextureItem>,
    cape: Option<AshconTextureItem>,
}

#[derive(Debug, Deserialize)]
struct AshconTextureItem {
    url: Option<String>,
}

#[derive(Debug, Deserialize)]
struct MojangProfileBasic {
    id: String,
    #[allow(dead_code)]
    name: String,
}

#[derive(Debug, Deserialize)]
struct MojangSessionProfile {
    id: String,
    name: String,
    properties: Option<Vec<MojangSessionProperty>>,
}

#[derive(Debug, Deserialize)]
struct MojangSessionProperty {
    name: String,
    value: String,
}

/// Pure RFC 1321 MD5 digest for deterministic OfflinePlayer UUID v3 generation.
fn md5_digest(input: &[u8]) -> [u8; 16] {
    const S: [u32; 64] = [
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    ];
    const K: [u32; 64] = [
        0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee, 0xf57c0faf, 0x4787c62a, 0xa8304613, 0xfd469501,
        0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be, 0x6b901122, 0xfd987193, 0xa679438e, 0x49b40821,
        0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa, 0xd62f105d, 0x02441453, 0xd8a1e681, 0xe7d3fbc8,
        0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed, 0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a,
        0xfffa3942, 0x8771f681, 0x6d9d6122, 0xfde5380c, 0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70,
        0x289b7ec6, 0xeaa127fa, 0xd4ef3085, 0x04881d05, 0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665,
        0xf4292244, 0x432aff97, 0xab9423a7, 0xfc93a039, 0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
        0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1, 0xf7537e82, 0xbd3af235, 0x2ad7d2bb, 0xeb86d391,
    ];

    let mut msg = input.to_vec();
    let bit_len = (input.len() as u64).wrapping_mul(8);
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_le_bytes());

    let mut a0: u32 = 0x67452301;
    let mut b0: u32 = 0xefcdab89;
    let mut c0: u32 = 0x98badcfe;
    let mut d0: u32 = 0x10325476;

    for chunk in msg.chunks_exact(64) {
        let mut m = [0u32; 16];
        for (i, word) in m.iter_mut().enumerate() {
            let off = i * 4;
            *word = u32::from_le_bytes([chunk[off], chunk[off + 1], chunk[off + 2], chunk[off + 3]]);
        }

        let (mut a, mut b, mut c, mut d) = (a0, b0, c0, d0);
        for i in 0..64 {
            let (f, g) = match i {
                0..=15 => ((b & c) | ((!b) & d), i),
                16..=31 => ((d & b) | ((!d) & c), (5 * i + 1) % 16),
                32..=47 => (b ^ c ^ d, (3 * i + 5) % 16),
                _ => (c ^ (b | (!d)), (7 * i) % 16),
            };
            let temp = d;
            d = c;
            c = b;
            let sum = a.wrapping_add(f).wrapping_add(K[i]).wrapping_add(m[g]);
            b = b.wrapping_add(sum.rotate_left(S[i]));
            a = temp;
        }

        a0 = a0.wrapping_add(a);
        b0 = b0.wrapping_add(b);
        c0 = c0.wrapping_add(c);
        d0 = d0.wrapping_add(d);
    }

    let mut out = [0u8; 16];
    out[0..4].copy_from_slice(&a0.to_le_bytes());
    out[4..8].copy_from_slice(&b0.to_le_bytes());
    out[8..12].copy_from_slice(&c0.to_le_bytes());
    out[12..16].copy_from_slice(&d0.to_le_bytes());
    out
}

pub fn offline_player_uuid(username: &str) -> String {
    let seed = format!("OfflinePlayer:{}", username);
    let digest = md5_digest(seed.as_bytes());
    Builder::from_md5_bytes(digest).into_uuid().to_string()
}

pub fn decode_base64(input: &str) -> Option<Vec<u8>> {
    fn val(b: u8) -> Option<u8> {
        match b {
            b'A'..=b'Z' => Some(b - b'A'),
            b'a'..=b'z' => Some(b - b'a' + 26),
            b'0'..=b'9' => Some(b - b'0' + 52),
            b'+' => Some(62),
            b'/' => Some(63),
            _ => None,
        }
    }

    let cleaned: Vec<u8> = input
        .bytes()
        .filter(|b| !b.is_ascii_whitespace())
        .collect();
    if cleaned.len() % 4 != 0 {
        return None;
    }

    let mut out = Vec::with_capacity((cleaned.len() / 4) * 3);
    for chunk in cleaned.chunks_exact(4) {
        let a = val(chunk[0])?;
        let b = val(chunk[1])?;
        let c = if chunk[2] == b'=' { 0 } else { val(chunk[2])? };
        let d = if chunk[3] == b'=' { 0 } else { val(chunk[3])? };

        let n = ((a as u32) << 18) | ((b as u32) << 12) | ((c as u32) << 6) | (d as u32);
        out.push(((n >> 16) & 0xff) as u8);
        if chunk[2] != b'=' {
            out.push(((n >> 8) & 0xff) as u8);
        }
        if chunk[3] != b'=' {
            out.push((n & 0xff) as u8);
        }
    }
    Some(out)
}

pub fn encode_base64(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(((input.len() + 2) / 3) * 4);
    for chunk in input.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = if chunk.len() > 1 { chunk[1] as u32 } else { 0 };
        let b2 = if chunk.len() > 2 { chunk[2] as u32 } else { 0 };
        let n = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((n >> 18) & 0x3f) as usize] as char);
        out.push(TABLE[((n >> 12) & 0x3f) as usize] as char);
        out.push(if chunk.len() > 1 { TABLE[((n >> 6) & 0x3f) as usize] as char } else { '=' });
        out.push(if chunk.len() > 2 { TABLE[(n & 0x3f) as usize] as char } else { '=' });
    }
    out
}

fn normalize_skin_url(url: Option<String>) -> Option<String> {
    url.map(|u| {
        if let Some(rest) = u.strip_prefix("http://") {
            format!("https://{}", rest)
        } else {
            u
        }
    })
}

fn format_uuid_dashed(raw: &str) -> String {
    let clean: String = raw.chars().filter(|c| *c != '-').collect();
    if clean.len() == 32 {
        format!(
            "{}-{}-{}-{}-{}",
            &clean[0..8],
            &clean[8..12],
            &clean[12..16],
            &clean[16..20],
            &clean[20..32]
        )
    } else {
        raw.to_string()
    }
}

pub fn load_accounts_sync() -> Result<Vec<MinecraftAccount>, String> {
    ensure_launcher_structure()?;
    let raw = fs::read_to_string(accounts_file_path()?).map_err(|e| e.to_string())?;
    let accounts: Vec<MinecraftAccount> = serde_json::from_str(&raw).unwrap_or_default();
    Ok(accounts)
}

pub fn save_accounts_sync(accounts: &[MinecraftAccount]) -> Result<(), String> {
    ensure_launcher_structure()?;
    let json = serde_json::to_string_pretty(accounts).map_err(|e| e.to_string())?;
    fs::write(accounts_file_path()?, json).map_err(|e| e.to_string())?;
    Ok(())
}

pub fn get_active_account_sync() -> Option<MinecraftAccount> {
    let accounts = load_accounts_sync().ok()?;
    accounts
        .iter()
        .find(|a| a.active)
        .cloned()
        .or_else(|| accounts.into_iter().next())
}

fn resolve_ms_client_id() -> String {
    if let Ok(env_id) = std::env::var("MAGNETIC_MS_CLIENT_ID") {
        if !env_id.trim().is_empty() {
            return env_id.trim().to_string();
        }
    }
    if let Ok(cfg) = load_config_sync() {
        if let Some(id) = cfg.ms_client_id {
            if !id.trim().is_empty() {
                return id.trim().to_string();
            }
        }
    }
    DEFAULT_MS_CLIENT_ID.to_string()
}

#[tauri::command]
pub async fn get_accounts() -> Result<Vec<MinecraftAccount>, String> {
    load_accounts_sync()
}

#[tauri::command]
pub async fn add_offline_account(username: String) -> Result<Vec<MinecraftAccount>, String> {
    let nick = username.trim();
    if nick.len() < 3 || nick.len() > 16 || !nick.chars().all(|c| c.is_ascii_alphanumeric() || c == '_') {
        return Err("Minecraft username must be 3 to 16 characters (letters, digits, _)".to_string());
    }

    let mut accounts = load_accounts_sync()?;
    for acc in &mut accounts {
        acc.active = false;
    }

    let uuid = offline_player_uuid(nick);
    // Try fetching public skin for this nick (best-effort)
    let skin_info = fetch_player_skin(nick.to_string()).await.ok();

    let new_account = MinecraftAccount {
        id: format!("offline-{}", uuid),
        username: nick.to_string(),
        uuid,
        account_type: AccountType::Offline,
        access_token: None,
        refresh_token: None,
        skin_url: skin_info.as_ref().and_then(|s| s.skin_url.clone()),
        slim: skin_info.map(|s| s.slim).unwrap_or(false),
        active: true,
    };

    accounts.retain(|a| a.id != new_account.id);
    accounts.push(new_account);
    save_accounts_sync(&accounts)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(accounts)
}

#[tauri::command]
pub async fn start_microsoft_login() -> Result<DeviceCodeStartResponse, String> {
    let client = build_http_client()?;
    let client_id = resolve_ms_client_id();

    let resp = client
        .post("https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode")
        .form(&[
            ("client_id", client_id.as_str()),
            ("scope", "XboxLive.signin offline_access"),
        ])
        .send()
        .await
        .map_err(|e| format!("Microsoft OAuth connection error: {}", e))?;

    if !resp.status().is_success() {
        let txt = resp.text().await.unwrap_or_default();
        return Err(format!("Microsoft Device Code Flow error: {}", txt));
    }

    let data: MsDeviceCodeApi = resp
        .json()
        .await
        .map_err(|e| format!("Failed to parse Microsoft OAuth response: {}", e))?;

    Ok(DeviceCodeStartResponse {
        device_code: data.device_code,
        user_code: data.user_code.clone(),
        verification_uri: data.verification_uri.clone(),
        expires_in: data.expires_in,
        interval: data.interval.unwrap_or(5),
        message: data.message.unwrap_or_else(|| {
            format!(
                "Open {} and enter code {}",
                data.verification_uri, data.user_code
            )
        }),
    })
}

#[tauri::command]
pub async fn poll_microsoft_login(device_code: String) -> Result<MicrosoftPollResponse, String> {
    let client = build_http_client()?;
    let client_id = resolve_ms_client_id();

    let token_resp = client
        .post("https://login.microsoftonline.com/consumers/oauth2/v2.0/token")
        .form(&[
            ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
            ("client_id", client_id.as_str()),
            ("device_code", device_code.as_str()),
        ])
        .send()
        .await
        .map_err(|e| format!("Microsoft token polling error: {}", e))?;

    let token_data: MsTokenApi = token_resp
        .json()
        .await
        .map_err(|e| format!("Failed to parse Microsoft token response: {}", e))?;

    if let Some(err) = token_data.error {
        if err == "authorization_pending" || err == "slow_down" {
            return Ok(MicrosoftPollResponse {
                status: "pending".to_string(),
                message: "Waiting for browser login confirmation...".to_string(),
                account: None,
            });
        }
        return Ok(MicrosoftPollResponse {
            status: "error".to_string(),
            message: token_data
                .error_description
                .unwrap_or_else(|| format!("Microsoft sign-in error: {}", err)),
            account: None,
        });
    }

    let ms_access_token = token_data
        .access_token
        .ok_or_else(|| "Missing access_token from Microsoft OAuth".to_string())?;

    // 1. Xbox Live authenticate
    let xbl_body = serde_json::json!({
        "Properties": {
            "AuthMethod": "RPS",
            "SiteName": "user.auth.xboxlive.com",
            "RpsTicket": format!("d={}", ms_access_token)
        },
        "RelyingParty": "http://auth.xboxlive.com",
        "TokenType": "JWT"
    });

    let xbl_resp: XboxAuthResponse = client
        .post("https://user.auth.xboxlive.com/user/authenticate")
        .json(&xbl_body)
        .send()
        .await
        .map_err(|e| format!("Xbox Live Auth error: {}", e))?
        .json()
        .await
        .map_err(|e| format!("Failed to parse Xbox Live Auth: {}", e))?;

    let uhs = xbl_resp
        .display_claims
        .xui
        .first()
        .map(|x| x.uhs.clone())
        .ok_or_else(|| "Missing UHS in Xbox Live response".to_string())?;

    // 2. XSTS authorize
    let xsts_body = serde_json::json!({
        "Properties": {
            "SandboxId": "RETAIL",
            "UserTokens": [xbl_resp.token]
        },
        "RelyingParty": "rp://api.minecraftservices.com/",
        "TokenType": "JWT"
    });

    let xsts_resp: XboxAuthResponse = client
        .post("https://xsts.auth.xboxlive.com/xsts/authorize")
        .json(&xsts_body)
        .send()
        .await
        .map_err(|e| format!("XSTS Auth error: {}", e))?
        .json()
        .await
        .map_err(|e| format!("Failed to parse XSTS Auth: {}", e))?;

    // 3. Minecraft Services login_with_xbox
    let mc_login_body = serde_json::json!({
        "identityToken": format!("XBL3.0 x={};{}", uhs, xsts_resp.token)
    });

    let mc_login_resp: McLoginResponse = client
        .post("https://api.minecraftservices.com/authentication/login_with_xbox")
        .json(&mc_login_body)
        .send()
        .await
        .map_err(|e| format!("Minecraft Services login error: {}", e))?
        .json()
        .await
        .map_err(|e| format!("Failed to parse Minecraft Services login: {}", e))?;

    // 4. Fetch Minecraft Profile
    let profile_resp = client
        .get("https://api.minecraftservices.com/minecraft/profile")
        .bearer_auth(&mc_login_resp.access_token)
        .send()
        .await
        .map_err(|e| format!("Failed to fetch Minecraft profile: {}", e))?;

    if !profile_resp.status().is_success() {
        return Err("This Microsoft account does not own a Minecraft: Java Edition license".to_string());
    }

    let profile: McProfileResponse = profile_resp
        .json()
        .await
        .map_err(|e| format!("Failed to parse Minecraft profile: {}", e))?;

    let active_skin = profile
        .skins
        .as_ref()
        .and_then(|skins| {
            skins
                .iter()
                .find(|s| s.state.as_deref() == Some("ACTIVE"))
                .or_else(|| skins.first())
        });

    let formatted_uuid = format_uuid_dashed(&profile.id);
    let account = MinecraftAccount {
        id: format!("msa-{}", formatted_uuid),
        username: profile.name,
        uuid: formatted_uuid,
        account_type: AccountType::Microsoft,
        access_token: Some(mc_login_resp.access_token),
        refresh_token: token_data.refresh_token,
        skin_url: normalize_skin_url(active_skin.map(|s| s.url.clone())),
        slim: active_skin
            .and_then(|s| s.variant.as_deref())
            .map(|v| v.eq_ignore_ascii_case("SLIM"))
            .unwrap_or(false),
        active: true,
    };

    let mut accounts = load_accounts_sync()?;
    for acc in &mut accounts {
        acc.active = false;
    }
    accounts.retain(|a| a.id != account.id);
    accounts.push(account.clone());
    save_accounts_sync(&accounts)?;
    crate::bridge::sync_bridge_from_launcher_state();

    Ok(MicrosoftPollResponse {
        status: "success".to_string(),
        message: format!("Zalogowano jako {}", account.username),
        account: Some(account),
    })
}

#[tauri::command]
pub async fn set_active_account(account_id: String) -> Result<Vec<MinecraftAccount>, String> {
    let mut accounts = load_accounts_sync()?;
    if !accounts.iter().any(|a| a.id == account_id) {
        return Err("Nie znaleziono wskazanego konta".to_string());
    }
    for acc in &mut accounts {
        acc.active = acc.id == account_id;
    }
    save_accounts_sync(&accounts)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(accounts)
}

#[tauri::command]
pub async fn remove_account(account_id: String) -> Result<Vec<MinecraftAccount>, String> {
    let mut accounts = load_accounts_sync()?;
    accounts.retain(|a| a.id != account_id);
    if !accounts.is_empty() && !accounts.iter().any(|a| a.active) {
        accounts[0].active = true;
    }
    save_accounts_sync(&accounts)?;
    crate::bridge::sync_bridge_from_launcher_state();
    Ok(accounts)
}

#[tauri::command]
pub async fn fetch_player_skin(username: String) -> Result<PlayerSkinInfo, String> {
    let nick = username.trim();
    if nick.is_empty() {
        return Err("Podaj nick gracza".to_string());
    }

    let client = build_http_client()?;

    // Primary: Ashcon API
    let ashcon_url = format!("https://api.ashcon.app/mojang/v2/user/{}", nick);
    if let Ok(resp) = client.get(&ashcon_url).send().await {
        if resp.status().is_success() {
            if let Ok(user) = resp.json::<AshconUser>().await {
                let skin_url = normalize_skin_url(
                    user.textures
                        .as_ref()
                        .and_then(|t| t.skin.as_ref())
                        .and_then(|s| s.url.clone()),
                );
                let cape_url = normalize_skin_url(
                    user.textures
                        .as_ref()
                        .and_then(|t| t.cape.as_ref())
                        .and_then(|c| c.url.clone()),
                );
                let slim = user
                    .textures
                    .as_ref()
                    .and_then(|t| t.slim)
                    .unwrap_or(false);
                return Ok(PlayerSkinInfo {
                    username: user.username,
                    uuid: format_uuid_dashed(&user.uuid),
                    skin_url,
                    cape_url,
                    slim,
                });
            }
        }
    }

    // Fallback: Official Mojang API + SessionServer
    let mojang_url = format!("https://api.mojang.com/users/profiles/minecraft/{}", nick);
    if let Ok(basic_resp) = client.get(&mojang_url).send().await {
        if basic_resp.status().is_success() {
            if let Ok(basic) = basic_resp.json::<MojangProfileBasic>().await {
                let session_url = format!(
                    "https://sessionserver.mojang.com/session/minecraft/profile/{}",
                    basic.id
                );
                if let Ok(session_resp) = client.get(&session_url).send().await {
                    if session_resp.status().is_success() {
                        if let Ok(session) = session_resp.json::<MojangSessionProfile>().await {
                            let mut skin_url = None;
                            let mut cape_url = None;
                            let mut slim = false;

                            if let Some(props) = session.properties {
                                if let Some(tex_prop) = props.into_iter().find(|p| p.name == "textures") {
                                    if let Some(decoded) = decode_base64(&tex_prop.value) {
                                        if let Ok(json_val) = serde_json::from_slice::<serde_json::Value>(&decoded) {
                                            if let Some(skin) = json_val.pointer("/textures/SKIN") {
                                                skin_url = normalize_skin_url(
                                                    skin.get("url").and_then(|u| u.as_str()).map(|s| s.to_string()),
                                                );
                                                slim = skin
                                                    .pointer("/metadata/model")
                                                    .and_then(|m| m.as_str())
                                                    .map(|m| m == "slim")
                                                    .unwrap_or(false);
                                            }
                                            cape_url = normalize_skin_url(
                                                json_val
                                                    .pointer("/textures/CAPE/url")
                                                    .and_then(|u| u.as_str())
                                                    .map(|s| s.to_string()),
                                            );
                                        }
                                    }
                                }
                            }

                            if skin_url.is_none() {
                                skin_url = Some(format!("https://crafatar.com/skins/{}", basic.id));
                            }

                            return Ok(PlayerSkinInfo {
                                username: session.name,
                                uuid: format_uuid_dashed(&session.id),
                                skin_url,
                                cape_url,
                                slim,
                            });
                        }
                    }
                }
            }
        }
    }

    // Secondary fallback: Minotar direct skin check
    let minotar_url = format!("https://minotar.net/skin/{}", nick);
    if let Ok(resp) = client.get(&minotar_url).send().await {
        if resp.status().is_success() {
            if let Ok(bytes) = resp.bytes().await {
                if bytes.starts_with(b"\x89PNG") {
                    return Ok(PlayerSkinInfo {
                        username: nick.to_string(),
                        uuid: offline_player_uuid(nick),
                        skin_url: Some(minotar_url),
                        cape_url: None,
                        slim: false,
                    });
                }
            }
        }
    }

    Err(format!("Skin not found for '{}' (using default Steve)", nick))
}

#[tauri::command]
pub async fn fetch_skin_data_url(
    skin_url: Option<String>,
    username: Option<String>,
    uuid: Option<String>,
) -> Result<Option<String>, String> {
    let client = build_http_client()?;
    let mut candidates: Vec<String> = Vec::new();
    if let Some(u) = normalize_skin_url(skin_url) {
        if !u.trim().is_empty() {
            candidates.push(u);
        }
    }
    if let Some(nick) = username.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        candidates.push(format!("https://minotar.net/skin/{}", nick));
    }
    if let Some(id) = uuid.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        let clean: String = id.chars().filter(|c| *c != '-').collect();
        if clean.len() == 32 {
            candidates.push(format!("https://crafatar.com/skins/{}", clean));
        }
    }

    for url in candidates {
        if let Ok(resp) = client.get(&url).send().await {
            if resp.status().is_success() {
                if let Ok(bytes) = resp.bytes().await {
                    if bytes.len() > 64 && bytes.starts_with(b"\x89PNG") {
                        return Ok(Some(format!("data:image/png;base64,{}", encode_base64(&bytes))));
                    }
                }
            }
        }
    }

    Ok(None)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_md5_empty_and_offline_uuid() {
        let empty = md5_digest(b"");
        let hex: String = empty.iter().map(|b| format!("{:02x}", b)).collect();
        assert_eq!(hex, "d41d8cd98f00b204e9800998ecf8427e");
        // Verify deterministic offline UUID v3 format
        let u = offline_player_uuid("MagneticPlayer");
        assert_eq!(u.len(), 36);
        assert_eq!(&u[14..15], "3");
    }
}
