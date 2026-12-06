export type ViewId = "home" | "versions" | "mods" | "cosmetics" | "settings";
export type SettingsTabId = "general" | "java" | "appearance" | "accounts";
export type VersionFilter = "all" | "magnetic" | "custom" | "modpacks";
export type ModsMode = "mods" | "modpacks" | "creator";
export type ModCategory = "all" | "optimization" | "utility" | "shaders" | "hud";

export interface LauncherConfig {
  min_ram_mb: number;
  max_ram_mb: number;
  java_path: string;
  jvm_args: string;
  close_on_launch: boolean;
  active_profile_id: string;
  ms_client_id?: string | null;
  ui_language?: string;
}

export interface JavaInstallation {
  path: string;
  version: string;
  major_version: number | null;
  vendor: string;
  is_recommended: boolean;
}

export interface Profile {
  id: string;
  name: string;
  mc_version: string;
  loader: string;
  loader_version: string | null;
  game_dir: string;
  is_default: boolean;
  created_at: number;
  custom_client_jar: string | null;
  last_played?: number | null;
  renderer_backend?: "opengl" | "vulkan";
  icon?: string | null;
}

export interface InstanceInfo extends Profile {
  mod_count: number;
  enabled_mod_count: number;
  has_magnetic: boolean;
}

export interface CreateInstanceResult {
  profile: Profile;
  warnings: string[];
}

export interface CosmeticPreset {
  id: string;
  name: string;
  cape: string | null;
  hat: string | null;
  wings: string | null;
  aura: string | null;
  shoulder: string | null;
}

export interface CustomCapeInfo {
  id: string;
  name: string;
  data_url: string;
}

export interface CosmeticaCatalogItem {
  id: string;
  category: string;
  name: string;
  description: string;
  textureUrl: string | null;
  thumbnailUrl: string | null;
  modelUrl: string | null;
  attachment: string;
  frames: number;
  ticksPerFrame: number;
  offset: number[];
}

export interface CosmeticaLoadoutResult {
  uuid: string;
  username: string;
  cape: string | null;
  hat: string | null;
  wings: string | null;
  shoulder: string | null;
  items: CosmeticaCatalogItem[];
}

export interface CosmeticaSearchResult {
  items: CosmeticaCatalogItem[];
  page: number;
  estimated_pages: number;
}

export interface CosmeticaItemAssets {
  id: string;
  textureDataUrl: string | null;
  thumbnailDataUrl: string | null;
  modelJson: string | null;
}

export interface LauncherNotification {
  id: string;
  title: string;
  detail: string;
  percent: number;
  status: "active" | "done" | "error";
  timestamp: number;
}

export interface MinecraftAccount {
  id: string;
  username: string;
  uuid: string;
  account_type: "offline" | "microsoft";
  access_token: string | null;
  refresh_token: string | null;
  skin_url: string | null;
  slim: boolean;
  active: boolean;
}

export interface PlayerSkinInfo {
  username: string;
  uuid: string;
  skin_url: string | null;
  cape_url: string | null;
  slim: boolean;
}

export interface DeviceCodeStartResponse {
  device_code: string;
  user_code: string;
  verification_uri: string;
  expires_in: number;
  interval: number;
  message: string;
}

export interface MicrosoftPollResponse {
  status: "pending" | "success" | "error";
  message: string;
  account: MinecraftAccount | null;
}

export interface ModrinthSearchHit {
  project_id: string;
  slug: string;
  title: string;
  description: string;
  author: string;
  icon_url: string | null;
  downloads: number;
  follows: number;
  project_type: string;
  categories: string[];
  versions: string[];
  date_modified: string;
}

export interface ModrinthSearchResult {
  hits: ModrinthSearchHit[];
  total_hits: number;
}

export interface InstalledMod {
  file_name: string;
  display_name: string;
  enabled: boolean;
  size_bytes: number;
  modified_at: number;
  is_magnetic_core: boolean;
}

export interface SyncOptimizationReport {
  installed: string[];
  skipped: string[];
  warnings: string[];
  magnetic_client_detected: boolean;
}

export interface SelectedCosmetics {
  cape: string | null;
  hat: string | null;
  wings: string | null;
  aura: string | null;
  shoulder: string | null;
  skin_username: string | null;
  skin_url: string | null;
  skin_model: "classic" | "slim";
}

export interface DownloadProgress {
  stage: string;
  message: string;
  current: number;
  total: number;
  percent: number;
}

export interface GameStatusEvent {
  status: "preparing" | "running" | "exited" | "error";
  profile_id: string;
  exit_code: number | null;
  message: string;
}

export interface SocialEntry {
  id: string;
  name: string;
  kind: "friend" | "group";
  status: string;
  note: string;
  friend_code: string;
  online: boolean;
}

export interface SocialMessage {
  id: string;
  target_id: string;
  sender: string;
  text: string;
  timestamp: number;
  is_invite: boolean;
}

export interface SocialData {
  my_friend_code: string;
  entries: SocialEntry[];
  messages: SocialMessage[];
}

export interface ThemePreset {
  id: string;
  name: string;
  accent: string;
}

export type CosmeticCategory = "cape" | "hat" | "wings" | "shoulder" | "aura";

export interface CosmeticCatalogItem {
  id: string;
  category: CosmeticCategory;
  name: string;
  description: string;
  accent: string;
  secondary: string;
}

export interface BridgeAccount {
  username: string;
  uuid: string;
  account_type: string;
  skin_url: string | null;
}

export interface BridgeCosmetics {
  cape: string | null;
  hat: string | null;
  wings: string | null;
  aura: string | null;
  shoulder: string | null;
}

export interface BridgeUiTheme {
  theme_id: string;
  accent_color: string;
  blur_strength: number;
  dark_glass: boolean;
}

export interface BridgeState {
  active_profile: string;
  active_account: BridgeAccount | null;
  cosmetics: BridgeCosmetics;
  ui_theme: BridgeUiTheme;
  launcher_action: string | null;
  social_revision?: number;
}

export interface SystemMemoryInfo {
  total_mb: number;
  available_mb: number;
  recommended_min_mb: number;
  recommended_max_mb: number;
}
