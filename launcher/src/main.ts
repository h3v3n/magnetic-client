import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { openUrl } from "@tauri-apps/plugin-opener";
import { applyStaticDomTranslations, isPolish, setUiLanguage, tr } from "./i18n";
import { PanoramaBackgroundController } from "./panorama-bg";
import {
  getClassicSteveAvatarDataUrl,
  SkinStageController,
} from "./skin-stage";
import {
  BridgeState,
  BridgeUiTheme,
  CosmeticCategory,
  CosmeticPreset,
  CosmeticaCatalogItem,
  CosmeticaLoadoutResult,
  CosmeticaSearchResult,
  CustomCapeInfo,
  DeviceCodeStartResponse,
  DownloadProgress,
  GameStatusEvent,
  InstalledMod,
  JavaInstallation,
  LauncherConfig,
  LauncherNotification,
  MicrosoftPollResponse,
  MinecraftAccount,
  ModCategory,
  ModrinthSearchHit,
  ModrinthSearchResult,
  ModsMode,
  Profile,
  SelectedCosmetics,
  SettingsTabId,
  SocialData,
  SocialEntry,
  SyncOptimizationReport,
  ThemePreset,
  VersionFilter,
  ViewId,
} from "./types";

const THEME_PRESETS: ThemePreset[] = [
  { id: "obsidian-white", name: "Obsidian White", accent: "#f4f4f5" },
  { id: "magnetic-crimson", name: "Magnetic Crimson", accent: "#f43f5e" },
  { id: "void-cyan", name: "Void Cyan", accent: "#38bdf8" },
  { id: "emerald-matrix", name: "Emerald Matrix", accent: "#22c55e" },
  { id: "solar-amber", name: "Solar Amber", accent: "#f59e0b" },
];

const MC_VERSIONS = ["26.1.2", "26.3", "1.21.4", "1.21.1", "1.20.4", "1.20.1", "1.19.4"];
const LOADERS = [
  { value: "fabric", label: "Fabric" },
  { value: "vanilla", label: "Vanilla" },
  { value: "quilt", label: "Quilt" },
  { value: "neoforge", label: "NeoForge" },
  { value: "forge", label: "Forge" },
];

interface DropdownOption {
  value: string;
  label: string;
  sub?: string;
}

class AppState {
  activeView: ViewId = "home";
  settingsTab: SettingsTabId = "general";
  versionFilter: VersionFilter = "all";
  versionsSearch = "";
  selectedVersionProfileId = "";

  modsMode: ModsMode = "mods";
  modsCategory: ModCategory = "all";
  modsTargetProfileId = "";
  modsResults: ModrinthSearchHit[] = [];
  modsInstalledInTarget: InstalledMod[] = [];

  cosmeticCategory: CosmeticCategory = "cape";
  cosmetics: SelectedCosmetics = {
    cape: null,
    hat: null,
    wings: null,
    aura: null,
    shoulder: null,
    skin_username: null,
    skin_url: null,
    skin_model: "classic",
  };
  cosmeticPresets: CosmeticPreset[] = [];
  customCapes: CustomCapeInfo[] = [];
  cosmeticaCatalog: CosmeticaCatalogItem[] = [];
  cosmeticaSearchResults: CosmeticaCatalogItem[] = [];
  cosmeticaSearchPage = 1;
  cosmeticaEstimatedPages = 1;
  cosmeticsSearch = "";
  importedLoadout: CosmeticaLoadoutResult | null = null;
  presetIndex = 0;

  config: LauncherConfig = {
    min_ram_mb: 2048,
    max_ram_mb: 4096,
    java_path: "java",
    jvm_args: "",
    close_on_launch: false,
    active_profile_id: "magnetic-26.1.2-fabric",
    ui_language: "en_US",
  };
  profiles: Profile[] = [];
  javaInstalls: JavaInstallation[] = [];
  accounts: MinecraftAccount[] = [];
  uiTheme: BridgeUiTheme = {
    theme_id: "obsidian-white",
    accent_color: "#f4f4f5",
    blur_strength: 18,
    dark_glass: true,
  };

  social: SocialData = { my_friend_code: "#MAG-0000", entries: [], messages: [] };
  friendsTab: "friend" | "group" = "friend";
  selectedChatTargetId: string | null = null;

  notifications: LauncherNotification[] = [];
  isLaunching = false;
  skinWalking = false;
  msPollTimer: number | null = null;
  msVerifyUrl = "";
  promptConfirmHandler: ((value: string) => Promise<void>) | null = null;

  newInstMc = "26.1.2";
  newInstLoader = "fabric";
  editInstMc = "26.1.2";
  editInstLoader = "fabric";
  editInstRenderer: "opengl" | "vulkan" = "opengl";
}

const state = new AppState();
let skinStage: SkinStageController;

const el = <T extends HTMLElement>(id: string): T => document.getElementById(id) as T;

function escapeHtml(str: string): string {
  return str
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

/** Accepts #RGB, #RRGGBB and #AARRGGBB (client ARGB) and returns #rrggbb. */
function normalizeAccentHex(hex: string | null | undefined): string {
  let clean = (hex || "").trim().replace("#", "");
  if (clean.length === 3) clean = clean.split("").map((c) => c + c).join("");
  if (clean.length === 8) clean = clean.slice(2);
  return /^[0-9a-fA-F]{6}$/.test(clean) ? `#${clean.toLowerCase()}` : "#f4f4f5";
}

function hexToRgba(hex: string, alpha: number): string {
  const clean = hex.replace("#", "");
  if (clean.length !== 6) return `rgba(244, 244, 245, ${alpha})`;
  const r = parseInt(clean.slice(0, 2), 16);
  const g = parseInt(clean.slice(2, 4), 16);
  const b = parseInt(clean.slice(4, 6), 16);
  return `rgba(${r}, ${g}, ${b}, ${alpha})`;
}

function computeContrastColor(hex: string): string {
  const clean = hex.replace("#", "");
  if (clean.length !== 6) return "#09090b";
  const r = parseInt(clean.slice(0, 2), 16);
  const g = parseInt(clean.slice(2, 4), 16);
  const b = parseInt(clean.slice(4, 6), 16);
  const lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
  return lum > 0.62 ? "#09090b" : "#f4f4f5";
}

function formatLastPlayed(ts?: number | null): string {
  if (!ts) return tr("Never", "Nigdy");
  const d = new Date(ts * 1000);
  return d.toLocaleDateString(isPolish() ? "pl-PL" : "en-US", {
    day: "2-digit",
    month: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  });
}

function formatDownloads(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`;
  return String(n);
}

// ==================== CUSTOM DARK DROPDOWN ====================
function renderCustomDropdown(
  containerId: string,
  options: DropdownOption[],
  selectedValue: string,
  onSelect: (val: string) => void,
  opts: { openUp?: boolean; placeholder?: string } = {}
): void {
  const host = el<HTMLElement>(containerId);
  if (!host) return;
  host.classList.toggle("open-up", Boolean(opts.openUp));

  const current = options.find((o) => o.value === selectedValue) || options[0];
  const label = current ? current.label : opts.placeholder || tr("Select...", "Wybierz...");

  host.innerHTML = `
    <button type="button" class="cd-trigger">
      <span class="cd-label">${escapeHtml(label)}</span>
      <span class="chevron">▾</span>
    </button>
    <div class="cd-menu is-hidden">
      ${options
        .map(
          (o) => `
        <button type="button" class="cd-option ${o.value === selectedValue ? "is-selected" : ""}" data-val="${escapeHtml(o.value)}">
          <span>${escapeHtml(o.label)}</span>
          ${o.sub ? `<span class="cd-opt-sub">${escapeHtml(o.sub)}</span>` : ""}
        </button>
      `
        )
        .join("")}
    </div>
  `;

  const trigger = host.querySelector(".cd-trigger") as HTMLButtonElement;
  const menu = host.querySelector(".cd-menu") as HTMLDivElement;

  trigger.addEventListener("click", (e) => {
    e.stopPropagation();
    const wasHidden = menu.classList.contains("is-hidden");
    document.querySelectorAll(".cd-menu").forEach((m) => m.classList.add("is-hidden"));
    if (wasHidden) menu.classList.remove("is-hidden");
  });

  menu.querySelectorAll(".cd-option").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      const val = (btn as HTMLElement).dataset.val || "";
      menu.classList.add("is-hidden");
      onSelect(val);
    });
  });
}

// ==================== THEME & BRIDGE SYNC ====================
function applyThemeToCss(theme: BridgeUiTheme): void {
  state.uiTheme = theme;
  const root = document.documentElement;
  const accent = normalizeAccentHex(theme.accent_color);
  lastAppliedAccent = accent;
  root.style.setProperty("--accent", accent);
  root.style.setProperty("--accent-contrast", computeContrastColor(accent));
  root.style.setProperty("--accent-soft", hexToRgba(accent, 0.14));
  root.style.setProperty("--accent-glow", hexToRgba(accent, 0.38));
  root.style.setProperty("--blur-px", `${theme.blur_strength || 18}px`);
  root.style.setProperty(
    "--glass-bg",
    theme.dark_glass ? "rgba(12, 13, 18, 0.70)" : "rgba(24, 26, 34, 0.56)"
  );

  const blurSlider = el<HTMLInputElement>("set-blur-strength");
  const blurVal = el<HTMLElement>("val-blur-strength");
  const darkGlass = el<HTMLInputElement>("set-dark-glass");
  if (blurSlider) blurSlider.value = String(theme.blur_strength || 18);
  if (blurVal) blurVal.textContent = `${theme.blur_strength || 18} px`;
  if (darkGlass) darkGlass.checked = Boolean(theme.dark_glass);

  renderThemeSwatches();
}

async function persistUiTheme(): Promise<void> {
  try {
    const updated = await invoke<BridgeState>("save_bridge_theme", { uiTheme: state.uiTheme });
    applyThemeToCss(updated.ui_theme);
  } catch (err) {
    pushNotification(tr("Theme error", "Błąd motywu"), String(err), 100, "error");
  }
}

function renderThemeSwatches(): void {
  const grid = el<HTMLElement>("theme-swatches");
  if (!grid) return;
  grid.innerHTML = THEME_PRESETS.map(
    (p) => `
    <button type="button" class="theme-swatch-btn ${state.uiTheme.theme_id === p.id ? "is-active" : ""}" data-theme-id="${p.id}">
      <span class="swatch-dot" style="background: ${p.accent}"></span>
      <span>${escapeHtml(p.name)}</span>
    </button>
  `
  ).join("");

  grid.querySelectorAll(".theme-swatch-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const id = (btn as HTMLElement).dataset.themeId || "obsidian-white";
      const preset = THEME_PRESETS.find((t) => t.id === id);
      if (!preset) return;
      state.uiTheme = { ...state.uiTheme, theme_id: preset.id, accent_color: preset.accent };
      applyThemeToCss(state.uiTheme);
      void persistUiTheme();
    });
  });
}

// ==================== NOTIFICATIONS ====================
function pushNotification(
  title: string,
  detail: string,
  percent: number,
  status: "active" | "done" | "error",
  id?: string
): void {
  const nid = id || `notif-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
  const idx = state.notifications.findIndex((n) => n.id === nid);
  const item: LauncherNotification = { id: nid, title, detail, percent, status, timestamp: Date.now() };
  if (idx >= 0) {
    state.notifications[idx] = item;
  } else {
    state.notifications.unshift(item);
    if (state.notifications.length > 20) state.notifications.pop();
  }
  renderNotifications();
}

function renderNotifications(): void {
  const list = el<HTMLElement>("notifications-list");
  const dot = el<HTMLElement>("notif-active-dot");
  const hasActive = state.notifications.some((n) => n.status === "active");
  dot.classList.toggle("is-hidden", !hasActive);

  if (state.notifications.length === 0) {
    list.innerHTML = `<div class="muted-sub">${escapeHtml(tr("No active tasks or notifications.", "Brak aktywnych zadań ani powiadomień."))}</div>`;
    return;
  }

  list.innerHTML = state.notifications
    .map(
      (n) => `
    <div class="notif-item">
      <div class="row-gap" style="justify-content:space-between">
        <strong>${escapeHtml(n.title)}</strong>
        <span class="muted-sub">${n.status === "done" ? "✓" : n.status === "error" ? "✕" : `${Math.round(n.percent)}%`}</span>
      </div>
      <div class="muted-sub">${escapeHtml(n.detail)}</div>
      ${
        n.status === "active"
          ? `<div class="progress-track"><div class="progress-fill" style="width:${Math.min(100, n.percent)}%"></div></div>`
          : ""
      }
    </div>
  `
    )
    .join("");
}

// ==================== NAVIGATION & SKIN STAGE ====================
const VIEW_ORDER: ViewId[] = ["home", "versions", "mods", "cosmetics", "settings"];
let lastAppliedAccent = "#f4f4f5";
let viewLeaveTimer = 0;

/** Moves the sliding accent pill under the active top tab. */
function updateNavIndicator(animate = true): void {
  const indicator = document.querySelector<HTMLElement>(".top-nav-indicator");
  const active = document.querySelector<HTMLElement>(".top-tab.is-active");
  if (!indicator || !active) return;
  indicator.classList.toggle("no-anim", !animate);
  indicator.style.width = `${active.offsetWidth}px`;
  indicator.style.height = `${active.offsetHeight}px`;
  indicator.style.transform = `translate3d(${active.offsetLeft}px, ${active.offsetTop}px, 0)`;
  indicator.classList.add("is-ready");
  if (!animate) {
    void indicator.offsetWidth; // flush so the next move animates again
    indicator.classList.remove("no-anim");
  }
}

function switchView(view: ViewId): void {
  const prev = state.activeView;
  state.activeView = view;
  const dir = VIEW_ORDER.indexOf(view) >= VIEW_ORDER.indexOf(prev) ? 1 : -1;
  document.documentElement.style.setProperty("--view-dir", String(dir));
  const indicatorReady = document.querySelector(".top-nav-indicator.is-ready") !== null;
  document.querySelectorAll(".top-tab").forEach((t) => {
    t.classList.toggle("is-active", (t as HTMLElement).dataset.view === view);
  });
  updateNavIndicator(indicatorReady);
  window.clearTimeout(viewLeaveTimer);
  document.querySelectorAll(".view").forEach((v) => {
    const isTarget = (v as HTMLElement).dataset.view === view;
    const wasActive = v.classList.contains("is-active");
    v.classList.toggle("is-leaving", wasActive && !isTarget);
    v.classList.toggle("is-active", isTarget);
  });
  viewLeaveTimer = window.setTimeout(() => {
    document.querySelectorAll(".view.is-leaving").forEach((v) => v.classList.remove("is-leaving"));
  }, 450);

  // Bottom launch bar is present on Home & Ustawienia
  const showLaunchBar = view === "home" || view === "settings";
  el<HTMLElement>("bottom-launch-bar").classList.toggle("is-hidden", !showLaunchBar);

  if (view === "home") {
    skinStage.syncToSlot(el<HTMLElement>("home-skin-slot"));
  } else if (view === "cosmetics") {
    skinStage.syncToSlot(el<HTMLElement>("cosmetics-skin-slot"));
    if (state.cosmeticaCatalog.length === 0) {
      void Promise.all([
        invoke<CustomCapeInfo[]>("list_custom_capes"),
        invoke<CosmeticaCatalogItem[]>("cosmetica_get_catalog"),
      ]).then(([capes, catalog]) => {
        state.customCapes = capes;
        state.cosmeticaCatalog = catalog;
        skinStage.setCustomCapes(capes);
        skinStage.setCosmeticaCatalog(catalog);
        renderCosmeticsView();
      }).catch(() => {});
    } else {
      renderCosmeticsView();
    }
    if (state.cosmeticaSearchResults.length === 0) {
      void searchCosmeticaNow(1);
    }
  } else if (view === "settings") {
    skinStage.syncToSlot(el<HTMLElement>("settings-skin-slot"));
  } else {
    skinStage.syncToSlot(null);
  }

  if (view === "mods") {
    void refreshTargetMods();
    if (state.modsResults.length === 0) void searchModrinthNow();
  } else if (view === "versions") {
    renderVersionsView();
  }
}

// ==================== PROFILES & LAUNCH BAR ====================
function getActiveProfile(): Profile | undefined {
  return state.profiles.find((p) => p.id === state.config.active_profile_id) || state.profiles[0];
}

function renderProfilesEverywhere(): void {
  const active = getActiveProfile();
  if (active) {
    el<HTMLElement>("home-mc-ver").textContent = active.mc_version;
    el<HTMLElement>("home-loader-pill").textContent = active.loader.toUpperCase();
    el<HTMLElement>("home-ram-pill").textContent = `${state.config.max_ram_mb} MB RAM`;
    el<HTMLElement>("home-profile-title").textContent = active.name;
    if (!state.selectedVersionProfileId) state.selectedVersionProfileId = active.id;
    if (!state.modsTargetProfileId) state.modsTargetProfileId = active.id;
  }

  const profileOpts: DropdownOption[] = state.profiles.map((p) => ({
    value: p.id,
    label: p.name,
    sub: `${p.mc_version} • ${p.loader}`,
  }));

  renderCustomDropdown(
    "launch-profile-dropdown",
    profileOpts,
    state.config.active_profile_id,
    async (profileId) => {
      state.config = await invoke<LauncherConfig>("set_active_profile", { profileId });
      renderProfilesEverywhere();
    },
    { openUp: true, placeholder: tr("Select version / profile", "Wybierz wersję / profil") }
  );

  renderCustomDropdown(
    "mods-target-dropdown",
    profileOpts,
    state.modsTargetProfileId,
    (profileId) => {
      state.modsTargetProfileId = profileId;
      renderProfilesEverywhere();
      void refreshTargetMods();
    },
    { placeholder: tr("Select target profile", "Wybierz profil docelowy") }
  );

  renderVersionsView();
}

function renderVersionsView(): void {
  const listEl = el<HTMLElement>("versions-instance-list");
  if (!listEl) return;

  const q = state.versionsSearch.trim().toLowerCase();
  const filtered = state.profiles.filter((p) => {
    if (state.versionFilter === "magnetic" && !p.is_default && !p.custom_client_jar) return false;
    if (state.versionFilter === "custom" && p.is_default) return false;
    if (state.versionFilter === "modpacks" && (p.is_default || p.loader === "vanilla")) return false;
    if (q && !p.name.toLowerCase().includes(q) && !p.mc_version.toLowerCase().includes(q)) return false;
    return true;
  });

  if (!filtered.some((p) => p.id === state.selectedVersionProfileId) && filtered[0]) {
    state.selectedVersionProfileId = filtered[0].id;
  }

  listEl.innerHTML =
    filtered.length === 0
      ? `<div class="muted-sub" style="padding:14px">${escapeHtml(tr("No instances match your filters.", "Brak instancji spełniających kryteria."))}</div>`
      : filtered
          .map(
            (p) => `
      <div class="instance-card ${p.id === state.selectedVersionProfileId ? "is-selected" : ""}" data-pid="${escapeHtml(p.id)}">
        <div>
          <div class="instance-title">${escapeHtml(p.name)}</div>
          <div class="instance-sub">MC ${escapeHtml(p.mc_version)} • ${escapeHtml(p.loader.toUpperCase())}${p.mc_version === "26.1.2" && p.loader === "fabric" ? ` • ${p.renderer_backend === "vulkan" ? "Vulkan" : "OpenGL"}` : ""}</div>
        </div>
        <span class="meta-pill">${p.is_default ? "Magnetic" : tr("Custom", "Własny")}</span>
      </div>
    `
          )
          .join("");

  listEl.querySelectorAll(".instance-card").forEach((card) => {
    card.addEventListener("click", () => {
      state.selectedVersionProfileId = (card as HTMLElement).dataset.pid || "";
      renderVersionsView();
    });
  });

  const sel = state.profiles.find((p) => p.id === state.selectedVersionProfileId) || getActiveProfile();
  if (sel) {
    el<HTMLElement>("version-banner-tag").textContent = sel.is_default ? "MAGNETIC CLIENT" : tr("CUSTOM PROFILE", "PROFIL WŁASNY");
    el<HTMLElement>("version-detail-title").textContent = sel.name;
    el<HTMLElement>("version-detail-sub").textContent = sel.game_dir;
    el<HTMLElement>("version-pill-mc").textContent = sel.mc_version;
    el<HTMLElement>("version-pill-loader").textContent = sel.loader.toUpperCase();
    el<HTMLElement>("version-pill-played").textContent = formatLastPlayed(sel.last_played);
    el<HTMLElement>("btn-version-delete").classList.toggle("is-hidden", sel.is_default);
  }
}

// ==================== ACCOUNTS ====================
function renderAccountsEverywhere(): void {
  const active = state.accounts.find((a) => a.active) || state.accounts[0];
  const avatarEl = el<HTMLImageElement>("top-account-avatar");
  const nameEl = el<HTMLElement>("top-account-name");
  const typeEl = el<HTMLElement>("top-account-type");

  if (active) {
    nameEl.textContent = active.username;
    typeEl.textContent = active.account_type === "microsoft" ? "Microsoft" : "Offline";
    avatarEl.src = `https://mc-heads.net/avatar/${encodeURIComponent(active.username)}/32`;
    avatarEl.onerror = () => {
      avatarEl.src = getClassicSteveAvatarDataUrl();
    };
    void skinStage.applySkin(active.skin_url, active.slim ? "slim" : "classic", active.username, active.uuid);
  } else {
    nameEl.textContent = "Steve";
    typeEl.textContent = tr("No account", "Brak konta");
    avatarEl.src = getClassicSteveAvatarDataUrl();
    void skinStage.applySkin(null, "classic", null, null);
  }

  const renderAccList = (containerId: string) => {
    const box = el<HTMLElement>(containerId);
    if (!box) return;
    if (state.accounts.length === 0) {
      box.innerHTML = `<div class="muted-sub">${escapeHtml(tr("No saved accounts. Add an Offline or Microsoft account.", "Brak zapisanych kont. Dodaj konto Offline lub Microsoft."))}</div>`;
      return;
    }
    box.innerHTML = state.accounts
      .map(
        (acc) => `
      <div class="account-row ${acc.active ? "is-active" : ""}">
        <div>
          <strong>${escapeHtml(acc.username)}</strong>
          <div class="muted-sub">${acc.account_type === "microsoft" ? "Microsoft OAuth" : "Offline"}</div>
        </div>
        <div class="row-gap">
          ${
            acc.active
              ? `<span class="meta-pill is-accent">${escapeHtml(tr("Active", "Aktywne"))}</span>`
              : `<button class="mini-btn btn-use-acc" data-aid="${escapeHtml(acc.id)}">${escapeHtml(tr("Select", "Wybierz"))}</button>`
          }
          <button class="mini-btn btn-del-acc" data-aid="${escapeHtml(acc.id)}">✕</button>
        </div>
      </div>
    `
      )
      .join("");

    box.querySelectorAll(".btn-use-acc").forEach((b) => {
      b.addEventListener("click", async () => {
        state.accounts = await invoke<MinecraftAccount[]>("set_active_account", {
          accountId: (b as HTMLElement).dataset.aid,
        });
        renderAccountsEverywhere();
      });
    });
    box.querySelectorAll(".btn-del-acc").forEach((b) => {
      b.addEventListener("click", async () => {
        state.accounts = await invoke<MinecraftAccount[]>("remove_account", {
          accountId: (b as HTMLElement).dataset.aid,
        });
        renderAccountsEverywhere();
      });
    });
  };

  renderAccList("modal-accounts-list");
  renderAccList("settings-accounts-list");
}

// ==================== MODS & KREATOR PACZKI ====================
async function refreshTargetMods(): Promise<void> {
  const pid = state.modsTargetProfileId || state.config.active_profile_id;
  try {
    state.modsInstalledInTarget = await invoke<InstalledMod[]>("get_installed_mods", { profileId: pid });
    renderModsCart();
    renderModsResults();
  } catch (err) {
    pushNotification(tr("Mod list error", "Błąd listy modów"), String(err), 100, "error");
  }
}

function renderModsCart(): void {
  const list = el<HTMLElement>("mods-cart-list");
  const sub = el<HTMLElement>("mods-cart-subtitle");
  const targetProf = state.profiles.find((p) => p.id === state.modsTargetProfileId);
  sub.textContent = tr(
    `${state.modsInstalledInTarget.length} files in: ${targetProf?.name || "profile"}`,
    `${state.modsInstalledInTarget.length} plików w: ${targetProf?.name || "profil"}`
  );

  if (state.modsInstalledInTarget.length === 0) {
    list.innerHTML = `<div class="muted-sub">${escapeHtml(tr("No mods in this instance. Install mods from the list on the left.", "Brak modów w tej instancji. Zainstaluj mody z listy po lewej."))}</div>`;
    return;
  }

  list.innerHTML = state.modsInstalledInTarget
    .map(
      (m) => `
    <div class="cart-item">
      <div class="cart-item-name" title="${escapeHtml(m.file_name)}">
        ${escapeHtml(m.display_name)}
        ${m.is_magnetic_core ? `<span class="muted-sub"> (Core)</span>` : ""}
      </div>
      <div class="cart-item-actions">
        <label class="toggle-switch" title="${escapeHtml(tr("Enable / Disable mod", "Włącz / Wyłącz mod"))}">
          <input type="checkbox" class="cart-mod-toggle" data-fname="${escapeHtml(m.file_name)}" ${m.enabled ? "checked" : ""} />
          <span class="toggle-slider"></span>
        </label>
        ${
          m.is_magnetic_core
            ? ""
            : `<button class="mini-btn cart-mod-del" data-fname="${escapeHtml(m.file_name)}" title="${escapeHtml(tr("Remove", "Usuń"))}">✕</button>`
        }
      </div>
    </div>
  `
    )
    .join("");

  const pid = state.modsTargetProfileId || state.config.active_profile_id;
  list.querySelectorAll(".cart-mod-toggle").forEach((inp) => {
    inp.addEventListener("change", async () => {
      const fname = (inp as HTMLInputElement).dataset.fname!;
      const enabled = (inp as HTMLInputElement).checked;
      state.modsInstalledInTarget = await invoke<InstalledMod[]>("toggle_mod", {
        profileId: pid,
        fileName: fname,
        enabled,
      });
      renderModsCart();
    });
  });

  list.querySelectorAll(".cart-mod-del").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const fname = (btn as HTMLElement).dataset.fname!;
      state.modsInstalledInTarget = await invoke<InstalledMod[]>("delete_installed_mod", {
        profileId: pid,
        fileName: fname,
      });
      renderModsCart();
      renderModsResults();
    });
  });
}

async function searchModrinthNow(): Promise<void> {
  const resultsEl = el<HTMLElement>("mods-results-list");
  resultsEl.innerHTML = `<div class="muted-sub" style="padding:14px">${escapeHtml(tr("Searching Modrinth...", "Wyszukiwanie na Modrinth..."))}</div>`;

  const query = el<HTMLInputElement>("mods-search-input").value.trim();
  const targetProf = state.profiles.find((p) => p.id === state.modsTargetProfileId) || getActiveProfile();

  let projectType = "mod";
  let catFacet: string | null = null;
  if (state.modsMode === "modpacks") {
    projectType = "modpack";
  } else if (state.modsCategory === "shaders") {
    projectType = "shader";
  } else if (state.modsCategory !== "all") {
    catFacet = state.modsCategory === "hud" ? "utility" : state.modsCategory;
  }

  try {
    const res = await invoke<ModrinthSearchResult>("search_modrinth", {
      query,
      mcVersion: targetProf?.mc_version || "26.1.2",
      loader: targetProf?.loader || "fabric",
      projectType,
      category: catFacet,
      sort: "downloads",
      limit: 24,
      offset: 0,
    });
    state.modsResults = res.hits;
    renderModsResults();
  } catch (err) {
    resultsEl.innerHTML = `<div class="muted-sub" style="padding:14px">${escapeHtml(tr("Modrinth error", "Błąd Modrinth"))}: ${escapeHtml(String(err))}</div>`;
  }
}

function renderModsResults(): void {
  const resultsEl = el<HTMLElement>("mods-results-list");
  if (state.modsResults.length === 0) {
    resultsEl.innerHTML = `<div class="muted-sub" style="padding:14px">${escapeHtml(tr("No results. Enter a query or change category.", "Brak wyników. Wpisz frazę lub zmień kategorię."))}</div>`;
    return;
  }

  const installedNames = new Set(state.modsInstalledInTarget.map((m) => m.file_name.toLowerCase()));

  resultsEl.innerHTML = state.modsResults
    .map((hit) => {
      const slugNorm = hit.slug.replace(/-/g, "").toLowerCase();
      const isInstalled = Array.from(installedNames).some((fn) => fn.replace(/-/g, "").includes(slugNorm));
      const mcVer = hit.versions[hit.versions.length - 1] || "26.1.2";
      return `
      <div class="mod-card">
        <div class="mod-card-left">
          <img class="mod-icon" src="${escapeHtml(hit.icon_url || "")}" alt="" onerror="this.style.visibility='hidden'" />
          <div class="mod-meta">
            <div class="mod-title">${escapeHtml(hit.title)}</div>
            <div class="mod-desc">${escapeHtml(hit.description)}</div>
            <div class="mod-stats">${escapeHtml(tr("Author", "Autor"))}: ${escapeHtml(hit.author)} • ${formatDownloads(hit.downloads)} ${escapeHtml(tr("downloads", "pobrań"))} • MC ${escapeHtml(mcVer)}</div>
          </div>
        </div>
        <button class="${isInstalled ? "btn-secondary" : "btn-accent-sm"} btn-install-mod"
                data-pid="${escapeHtml(hit.project_id)}"
                data-ptype="${escapeHtml(hit.project_type)}"
                data-title="${escapeHtml(hit.title)}">
          ${isInstalled ? tr("Installed ✓", "Zainstalowano ✓") : tr("Install", "Zainstaluj")}
        </button>
      </div>
    `;
    })
    .join("");

  resultsEl.querySelectorAll(".btn-install-mod").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const b = btn as HTMLButtonElement;
      const projectId = b.dataset.pid!;
      const projectType = b.dataset.ptype || "mod";
      const title = b.dataset.title || projectId;
      const targetId = state.modsTargetProfileId || state.config.active_profile_id;

      b.disabled = true;
      b.textContent = tr("Downloading...", "Pobieranie...");
      pushNotification(`Modrinth: ${title}`, tr("Downloading to selected instance...", "Pobieranie do wybranej instancji..."), 35, "active", `dl-${projectId}`);

      try {
        await invoke("install_modrinth_project", {
          profileId: targetId,
          projectId,
          projectType,
        });
        pushNotification(`${tr("Installed", "Zainstalowano")}: ${title}`, tr("File saved in mods/ folder", "Plik zapisany w folderze mods/"), 100, "done", `dl-${projectId}`);
        await refreshTargetMods();
      } catch (err) {
        pushNotification(`${tr("Error", "Błąd")}: ${title}`, String(err), 100, "error", `dl-${projectId}`);
        b.disabled = false;
        b.textContent = tr("Install", "Zainstaluj");
      }
    });
  });
}

// ==================== COSMETICS ====================
let lastCosmeticsGridKey = "";
let cosmeticThumbObserver: IntersectionObserver | null = null;
const pendingThumbItems = new Map<string, CosmeticaCatalogItem>();
let cosmeticsGridDelegated = false;

function updateCosmeticEquippedUi(): void {
  const grid = el<HTMLElement>("cosmetics-grid");
  const equippedId = state.cosmetics[state.cosmeticCategory];
  grid.querySelectorAll<HTMLElement>(".cosmetic-card").forEach((card) => {
    const cid = card.dataset.cid || "";
    const eq = equippedId === cid;
    card.classList.toggle("is-equipped", eq);
    const btn = card.querySelector<HTMLButtonElement>(".btn-equip-cosmetic");
    if (btn) {
      btn.className = `${eq ? "btn-secondary" : "btn-accent-sm"} btn-equip-cosmetic`;
      btn.textContent = eq ? tr("Unequip", "Zdejmij") : tr("Equip", "Wyposaż");
    }
  });
  const curPreset = state.cosmeticPresets[state.presetIndex];
  el<HTMLElement>("preset-current-name").textContent = curPreset ? curPreset.name : tr("Custom Loadout", "Własny zestaw");
}

function ensureCosmeticsGridDelegation(): void {
  if (cosmeticsGridDelegated) return;
  cosmeticsGridDelegated = true;
  const grid = el<HTMLElement>("cosmetics-grid");
  grid.addEventListener("click", async (e) => {
    const target = e.target as HTMLElement | null;
    if (!target) return;
    if (target.closest("#btn-cosmetica-load-more")) {
      void searchCosmeticaNow(state.cosmeticaSearchPage + 1);
      return;
    }
    const btn = target.closest(".btn-equip-cosmetic") as HTMLElement | null;
    if (!btn) return;
    const cid = btn.dataset.cid;
    if (!cid) return;
    const cur = state.cosmetics[state.cosmeticCategory];
    state.cosmetics[state.cosmeticCategory] = cur === cid ? null : cid;
    updateCosmeticEquippedUi();
    state.cosmetics = await invoke<SelectedCosmetics>("save_cosmetics", { cosmetics: state.cosmetics });
    skinStage.applyCosmetics(state.cosmetics);
    updateCosmeticEquippedUi();
  });
}

function renderCosmeticsView(): void {
  ensureCosmeticsGridDelegation();
  const labels: Record<CosmeticCategory, string> = {
    cape: tr("Capes", "Peleryny"),
    wings: tr("Wings", "Skrzydła"),
    hat: tr("Hats", "Nakrycia głowy"),
    shoulder: tr("Accessories", "Dodatki"),
    aura: tr("Auras", "Aury"),
  };
  el<HTMLElement>("cosmetics-cat-title").textContent = labels[state.cosmeticCategory];

  const banner = el<HTMLElement>("cosmetica-import-banner");
  const bannerText = el<HTMLElement>("cosmetica-import-text");
  if (banner && bannerText) {
    if (state.importedLoadout) {
      banner.classList.remove("is-hidden");
      bannerText.textContent = tr(
        `Cosmetica: ${state.importedLoadout.username} (${state.importedLoadout.items.length} items)`,
        `Cosmetica: ${state.importedLoadout.username} (${state.importedLoadout.items.length} elementów)`
      );
    } else {
      banner.classList.add("is-hidden");
    }
  }

  const source =
    state.cosmeticaSearchResults.length > 0
      ? state.cosmeticaSearchResults
      : state.cosmeticaCatalog.filter((c) => c.category === state.cosmeticCategory);

  const filter = state.cosmeticsSearch.trim().toLowerCase();
  const seen = new Set<string>();
  const cards: Array<{ id: string; name: string; desc: string; thumbUrl: string | null; rawItem: CosmeticaCatalogItem | null }> = [];

  for (const item of source) {
    if (seen.has(item.id)) continue;
    seen.add(item.id);
    const cachedThumb = skinStage.getCachedAssets(item.id)?.thumbnailDataUrl ?? null;
    cards.push({
      id: item.id,
      name: item.name,
      desc: item.description || `Cosmetica • ${item.id}`,
      thumbUrl: cachedThumb,
      rawItem: item,
    });
  }

  if (state.cosmeticCategory === "cape") {
    for (const c of state.customCapes) {
      if (filter && !c.name.toLowerCase().includes(filter)) continue;
      cards.push({
        id: c.id,
        name: c.name,
        desc: tr("Custom PNG cape (~/.magnetic-client/cosmetics/capes/)", "Własna peleryna PNG (~/.magnetic-client/cosmetics/capes/)"),
        thumbUrl: c.data_url,
        rawItem: null,
      });
    }
  }

  const hasMore = state.cosmeticaSearchResults.length > 0 && state.cosmeticaSearchPage < state.cosmeticaEstimatedPages;
  const gridKey = `${isPolish() ? "pl" : "en"}|${state.cosmeticCategory}|${filter}|${hasMore ? state.cosmeticaSearchPage : 0}|${cards.map((c) => c.id).join(",")}`;
  if (gridKey === lastCosmeticsGridKey) {
    updateCosmeticEquippedUi();
    return;
  }
  lastCosmeticsGridKey = gridKey;

  const grid = el<HTMLElement>("cosmetics-grid");
  const equippedId = state.cosmetics[state.cosmeticCategory];

  if (cosmeticThumbObserver) {
    cosmeticThumbObserver.disconnect();
  }
  pendingThumbItems.clear();

  const cardsHtml = cards
    .map((item) => {
      const eq = equippedId === item.id;
      if (!item.thumbUrl && item.rawItem && (item.rawItem.thumbnailUrl || item.rawItem.textureUrl)) {
        pendingThumbItems.set(item.id, item.rawItem);
      }
      const imgHtml = item.thumbUrl
        ? `<img class="cosmetic-swatch-img" loading="lazy" decoding="async" src="${escapeHtml(item.thumbUrl)}" alt="" />`
        : "";
      return `
      <div class="cosmetic-card ${eq ? "is-equipped" : ""}" data-cid="${escapeHtml(item.id)}">
        <div>
          <div class="cosmetic-swatch" data-swatch-id="${escapeHtml(item.id)}">${imgHtml}</div>
          <div class="cosmetic-name" style="margin-top:8px">${escapeHtml(item.name)}</div>
          <div class="cosmetic-desc">${escapeHtml(item.desc)}</div>
        </div>
        <button class="${eq ? "btn-secondary" : "btn-accent-sm"} btn-equip-cosmetic" data-cid="${escapeHtml(item.id)}">
          ${eq ? tr("Unequip", "Zdejmij") : tr("Equip", "Wyposaż")}
        </button>
      </div>
    `;
    })
    .join("");

  const moreHtml = hasMore
    ? `<div style="grid-column: 1 / -1; display:flex; justify-content:center; padding-top:6px;">
         <button id="btn-cosmetica-load-more" class="btn-secondary">${escapeHtml(tr(`Load more from Cosmetica (page ${state.cosmeticaSearchPage + 1})`, `Załaduj więcej z Cosmetica (str. ${state.cosmeticaSearchPage + 1})`))}</button>
       </div>`
    : "";

  grid.innerHTML = cardsHtml + moreHtml;

  if (pendingThumbItems.size > 0) {
    const scrollRoot = grid.closest(".cosmetics-grid-wrap");
    cosmeticThumbObserver = new IntersectionObserver(
      (entries, obs) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue;
          const sw = entry.target as HTMLElement;
          obs.unobserve(sw);
          const id = sw.dataset.swatchId;
          if (!id) continue;
          const raw = pendingThumbItems.get(id);
          if (!raw) continue;
          pendingThumbItems.delete(id);
          void skinStage.fetchItemAssets(raw).then((assets) => {
            if (!assets?.thumbnailDataUrl || !sw.isConnected) return;
            if (sw.childElementCount === 0) {
              const img = document.createElement("img");
              img.className = "cosmetic-swatch-img";
              img.loading = "lazy";
              img.decoding = "async";
              img.alt = "";
              img.src = assets.thumbnailDataUrl;
              sw.appendChild(img);
            }
          });
        }
      },
      { root: scrollRoot, rootMargin: "220px 0px" }
    );
    grid.querySelectorAll<HTMLElement>(".cosmetic-swatch").forEach((sw) => {
      const id = sw.dataset.swatchId;
      if (id && pendingThumbItems.has(id)) {
        cosmeticThumbObserver!.observe(sw);
      }
    });
  }

  const curPreset = state.cosmeticPresets[state.presetIndex];
  el<HTMLElement>("preset-current-name").textContent = curPreset ? curPreset.name : tr("Custom Loadout", "Własny zestaw");
}

async function searchCosmeticaNow(page: number): Promise<void> {
  try {
    const res = await invoke<CosmeticaSearchResult>("cosmetica_search", {
      query: state.cosmeticsSearch.trim(),
      category: state.cosmeticCategory,
      page,
      pageSize: 24,
    });
    state.cosmeticaSearchPage = res.page;
    state.cosmeticaEstimatedPages = res.estimated_pages;
    if (page <= 1) {
      state.cosmeticaSearchResults = res.items;
    } else {
      state.cosmeticaSearchResults = [...state.cosmeticaSearchResults, ...res.items];
    }
    const mergedMap = new Map<string, CosmeticaCatalogItem>();
    for (const i of state.cosmeticaCatalog) mergedMap.set(i.id, i);
    for (const i of res.items) mergedMap.set(i.id, i);
    state.cosmeticaCatalog = Array.from(mergedMap.values());
    skinStage.setCosmeticaCatalog(state.cosmeticaCatalog);
    renderCosmeticsView();
  } catch (err) {
    pushNotification("Cosmetica API", String(err), 100, "error");
  }
}

// ==================== SOCIAL / FRIENDS DRAWER ====================
function renderSocialDrawer(): void {
  el<HTMLElement>("my-friend-code").textContent = state.social.my_friend_code || "#MAG-0000";
  const onlineCount = state.social.entries.filter((e) => e.kind === "friend" && e.online).length;
  el<HTMLElement>("online-friends-count").textContent = String(onlineCount);

  const visibleEntries = state.social.entries.filter((e) => e.kind === state.friendsTab);
  const listEl = el<HTMLElement>("friends-list");

  listEl.innerHTML =
    visibleEntries.length === 0
      ? `<div class="muted-sub">${escapeHtml(tr("No entries in this tab.", "Brak wpisów w tej zakładce."))}</div>`
      : visibleEntries
          .map(
            (e) => `
      <div class="friend-row ${state.selectedChatTargetId === e.id ? "is-active" : ""}" data-fid="${escapeHtml(e.id)}">
        <div>
          <strong>${escapeHtml(e.name)}</strong>
          <div class="muted-sub">${escapeHtml(e.status || (e.online ? "Online" : "Offline"))}</div>
        </div>
        <button class="mini-btn btn-del-social" data-fid="${escapeHtml(e.id)}" title="${escapeHtml(tr("Remove", "Usuń"))}">✕</button>
      </div>
    `
          )
          .join("");

  listEl.querySelectorAll(".friend-row").forEach((row) => {
    row.addEventListener("click", (ev) => {
      if ((ev.target as HTMLElement).classList.contains("btn-del-social")) return;
      state.selectedChatTargetId = (row as HTMLElement).dataset.fid || null;
      renderSocialDrawer();
    });
  });

  listEl.querySelectorAll(".btn-del-social").forEach((btn) => {
    btn.addEventListener("click", async (ev) => {
      ev.stopPropagation();
      const entryId = (btn as HTMLElement).dataset.fid!;
      await invoke<SocialEntry[]>("remove_social_entry", { entryId });
      if (state.selectedChatTargetId === entryId) state.selectedChatTargetId = null;
      state.social = await invoke<SocialData>("get_social_data");
      renderSocialDrawer();
    });
  });

  const target = state.social.entries.find((e) => e.id === state.selectedChatTargetId);
  el<HTMLElement>("chat-target-label").textContent = target ? `${tr("Chat", "Czat")}: ${target.name}` : tr("Select a conversation", "Wybierz rozmowę");
  el<HTMLElement>("btn-send-invite").classList.toggle("is-hidden", !target);

  const msgsEl = el<HTMLElement>("social-chat-messages");
  const msgs = state.social.messages.filter((m) => m.target_id === state.selectedChatTargetId);
  msgsEl.innerHTML =
    msgs.length === 0
      ? `<div class="muted-sub">${escapeHtml(target ? tr("No messages yet. Say hello!", "Brak wiadomości. Przywitaj się!") : tr("Click a friend or group above.", "Kliknij znajomego lub grupę powyżej."))}</div>`
      : msgs
          .map(
            (m) => `
      <div class="chat-msg">
        <strong>${escapeHtml(m.sender)}:</strong> ${escapeHtml(m.text)}
      </div>
    `
          )
          .join("");
  msgsEl.scrollTop = msgsEl.scrollHeight;
}

// ==================== SETTINGS VIEW ====================
function populateSettingsInputs(): void {
  el<HTMLInputElement>("set-close-on-launch").checked = state.config.close_on_launch;
  el<HTMLInputElement>("set-ms-client-id").value = state.config.ms_client_id || "";
  el<HTMLInputElement>("set-min-ram").value = String(state.config.min_ram_mb);
  el<HTMLElement>("val-min-ram").textContent = `${state.config.min_ram_mb} MB`;
  el<HTMLInputElement>("set-max-ram").value = String(state.config.max_ram_mb);
  el<HTMLElement>("val-max-ram").textContent = `${state.config.max_ram_mb} MB`;
  el<HTMLInputElement>("set-java-path").value = state.config.java_path;
  el<HTMLTextAreaElement>("set-jvm-args").value = state.config.jvm_args;

  const javaOpts: DropdownOption[] = state.javaInstalls.map((j) => ({
    value: j.path,
    label: `Java ${j.major_version ?? "?"} (${j.vendor})`,
    sub: j.is_recommended ? tr("Recommended", "Zalecana") : j.version,
  }));
  renderCustomDropdown(
    "java-install-dropdown",
    javaOpts,
    state.config.java_path,
    (path) => {
      state.config.java_path = path;
      el<HTMLInputElement>("set-java-path").value = path;
      populateSettingsInputs();
    },
    { placeholder: tr("Select detected Java", "Wybierz wykrytą Javę") }
  );
}

function applyLauncherLanguage(lang?: string | null): void {
  const normalized = setUiLanguage(lang);
  state.config.ui_language = normalized;
  applyStaticDomTranslations();
  setLaunchStatus(lastLaunchStatus);
  requestAnimationFrame(() => updateNavIndicator(false));
  renderProfilesEverywhere();
  renderAccountsEverywhere();
  renderCosmeticsView();
  renderModsResults();
  renderSocialDrawer();
  renderNotifications();
  populateSettingsInputs();
}

// ==================== LAUNCH STATUS (dock center pill) ====================
type LaunchUiState = "ready" | "busy" | "running" | "error" | "idle";
type LaunchStatusKey =
  | { kind: "ready" }
  | { kind: "launching" }
  | { kind: "stage"; stage: string; percent: number }
  | { kind: "running" }
  | { kind: "exited"; code: number | null }
  | { kind: "error"; detail: string };

let lastLaunchStatus: LaunchStatusKey = { kind: "ready" };

function downloadStageLabel(stage: string): string | null {
  switch (stage) {
    case "java":
      return tr("Downloading Java 25", "Pobieranie Javy 25");
    case "manifest":
      return tr("Fetching game manifest", "Pobieranie manifestu gry");
    case "client":
      return tr("Verifying game files", "Weryfikacja plików gry");
    case "fabric":
      return tr("Preparing Fabric loader", "Przygotowywanie Fabric Loadera");
    case "libraries":
      return tr("Downloading libraries", "Pobieranie bibliotek");
    case "assets":
      return tr("Downloading assets", "Pobieranie zasobów");
    case "natives":
      return tr("Checking native libraries", "Sprawdzanie bibliotek natywnych");
    case "launching":
      return tr("Launching client...", "Uruchamianie klienta...");
    case "ready":
      return tr("Game files ready", "Pliki gry gotowe");
    case "optimization":
      return tr("Syncing optimization pack", "Synchronizacja paczki optymalizacji");
    case "modrinth":
      return tr("Installing mods", "Instalowanie modów");
    default:
      return null;
  }
}

/** Renders a clean, user-facing status instead of raw backend strings (e.g. "Game exited (code Some(0))"). */
function setLaunchStatus(status: LaunchStatusKey, rawMessage?: string): void {
  lastLaunchStatus = status;
  const pill = el<HTMLElement>("launch-status-pill");
  const text = el<HTMLElement>("launch-status-text");
  const pct = el<HTMLElement>("launch-percent-text");
  const bar = el<HTMLElement>("launch-progress-bar");
  if (!pill || !text || !pct || !bar) return;

  let label: string;
  let ui: LaunchUiState;
  let percent: number | null = null;
  switch (status.kind) {
    case "ready":
      label = tr("Ready to launch", "Gotowy do uruchomienia");
      ui = "ready";
      percent = 0;
      break;
    case "launching":
      label = tr("Launching client...", "Uruchamianie klienta...");
      ui = "busy";
      break;
    case "stage":
      label = downloadStageLabel(status.stage) ?? (rawMessage || tr("Preparing...", "Przygotowywanie..."));
      ui = "busy";
      percent = status.percent;
      break;
    case "running":
      label = tr("Client running", "Klient działa");
      ui = "running";
      percent = 100;
      break;
    case "exited":
      if (status.code === 0) {
        label = tr("Last session ended cleanly", "Ostatnia sesja zakończona poprawnie");
        ui = "ready";
      } else if (status.code === null) {
        label = tr("Client closed", "Klient zamknięty");
        ui = "ready";
      } else {
        label = tr(`Client crashed (exit code ${status.code})`, `Klient uległ awarii (kod ${status.code})`);
        ui = "error";
      }
      percent = 0;
      break;
    case "error":
      label = tr("Launch failed — see notifications", "Błąd uruchamiania — szczegóły w powiadomieniach");
      ui = "error";
      percent = 0;
      break;
  }

  pill.dataset.state = ui;
  text.textContent = label;
  // Raw backend text only as a tooltip for errors (never "Game exited (code Some(0))")
  text.title = ui === "error" ? (status.kind === "error" ? status.detail : rawMessage || "") : "";
  if (percent !== null) {
    bar.style.width = `${Math.max(0, Math.min(100, percent))}%`;
  }
  pct.textContent = ui === "busy" && percent !== null && percent > 0 && percent < 100 ? `${Math.round(percent)}%` : "";
}

// ==================== LAUNCH GAME ====================
async function launchProfile(profileId?: string): Promise<void> {
  if (state.isLaunching) return;
  state.isLaunching = true;
  el<HTMLButtonElement>("btn-play").disabled = true;
  setLaunchStatus({ kind: "launching" });
  try {
    await invoke<string>("launch_game", { profileId: profileId || state.config.active_profile_id });
    state.profiles = await invoke<Profile[]>("get_profiles");
    renderProfilesEverywhere();
  } catch (err) {
    setLaunchStatus({ kind: "error", detail: String(err) });
    pushNotification(tr("Launch error", "Błąd uruchamiania"), String(err), 100, "error");
    state.isLaunching = false;
    el<HTMLButtonElement>("btn-play").disabled = false;
  }
}

// ==================== MODALS ====================
function openPromptModal(title: string, label: string, defaultVal: string, onConfirm: (v: string) => Promise<void>): void {
  el<HTMLElement>("modal-prompt-title").textContent = title;
  el<HTMLElement>("modal-prompt-label").textContent = label;
  const inp = el<HTMLInputElement>("modal-prompt-input");
  inp.value = defaultVal;
  state.promptConfirmHandler = onConfirm;
  el<HTMLElement>("modal-prompt").classList.remove("is-hidden");
  inp.focus();
}

function openNewInstanceModal(): void {
  el<HTMLInputElement>("new-inst-name").value = "";
  const mcOpts = MC_VERSIONS.map((v) => ({ value: v, label: `Minecraft ${v}` }));
  renderCustomDropdown("new-inst-mc-dropdown", mcOpts, state.newInstMc, (v) => {
    state.newInstMc = v;
    openNewInstanceModal();
  });
  renderCustomDropdown("new-inst-loader-dropdown", LOADERS, state.newInstLoader, (v) => {
    state.newInstLoader = v;
    openNewInstanceModal();
  });
  el<HTMLElement>("modal-new-instance").classList.remove("is-hidden");
}

function openInstanceSettingsModal(prof: Profile): void {
  el<HTMLInputElement>("edit-inst-name").value = prof.name;
  state.editInstMc = prof.mc_version;
  state.editInstLoader = prof.loader;
  state.editInstRenderer = prof.renderer_backend === "vulkan" ? "vulkan" : "opengl";
  const renderModalDropdowns = (): void => {
    const mcOpts = MC_VERSIONS.map((v) => ({ value: v, label: `Minecraft ${v}` }));
    renderCustomDropdown("edit-inst-mc-dropdown", mcOpts, state.editInstMc, (v) => {
      state.editInstMc = v;
      renderModalDropdowns();
    });
    renderCustomDropdown("edit-inst-loader-dropdown", LOADERS, state.editInstLoader, (v) => {
      state.editInstLoader = v;
      renderModalDropdowns();
    });
    const rendererWrap = el<HTMLElement>("edit-inst-renderer-wrap");
    const showRenderer = state.editInstMc === "26.1.2" && state.editInstLoader === "fabric";
    rendererWrap.classList.toggle("is-hidden", !showRenderer);
    if (showRenderer) {
      renderCustomDropdown(
        "edit-inst-renderer-dropdown",
        [
          { value: "opengl", label: "OpenGL (Sodium)" },
          { value: "vulkan", label: "Vulkan (VulkanMod)" },
        ],
        state.editInstRenderer,
        (v) => {
          state.editInstRenderer = v === "vulkan" ? "vulkan" : "opengl";
          renderModalDropdowns();
        }
      );
    }
  };
  renderModalDropdowns();
  el<HTMLElement>("modal-instance-settings").classList.remove("is-hidden");
}

// ==================== BOOTSTRAP ====================
async function bootstrap(): Promise<void> {
  skinStage = new SkinStageController(el<HTMLElement>("skin-stage"), el<HTMLCanvasElement>("skin-canvas"));

  // Close dropdowns on outside click
  document.addEventListener("click", () => {
    document.querySelectorAll(".cd-menu").forEach((m) => m.classList.add("is-hidden"));
  });

  // Top nav tabs
  document.querySelectorAll(".top-tab").forEach((tab) => {
    tab.addEventListener("click", () => switchView((tab as HTMLElement).dataset.view as ViewId));
  });

  // Top bar actions
  el<HTMLElement>("btn-top-friends").addEventListener("click", () => {
    el<HTMLElement>("friends-drawer").classList.toggle("is-open");
  });
  el<HTMLElement>("btn-close-friends").addEventListener("click", () => {
    el<HTMLElement>("friends-drawer").classList.remove("is-open");
  });
  el<HTMLElement>("btn-top-notifications").addEventListener("click", (e) => {
    e.stopPropagation();
    el<HTMLElement>("notifications-popover").classList.toggle("is-hidden");
  });
  el<HTMLElement>("btn-clear-notifications").addEventListener("click", () => {
    state.notifications = state.notifications.filter((n) => n.status === "active");
    renderNotifications();
  });
  el<HTMLElement>("btn-top-account").addEventListener("click", () => {
    el<HTMLElement>("modal-accounts").classList.remove("is-hidden");
  });

  // Skin controls
  el<HTMLElement>("skin-anim-toggle").addEventListener("click", () => {
    const walking = skinStage.toggleWalking();
    state.skinWalking = walking;
    el<HTMLElement>("skin-anim-toggle").classList.toggle("is-on", walking);
  });
  el<HTMLElement>("skin-reset-cam").addEventListener("click", () => skinStage.resetCamera());

  // Home controls & bottom bar
  el<HTMLElement>("btn-show-all-versions").addEventListener("click", () => switchView("versions"));
  el<HTMLElement>("btn-play").addEventListener("click", () => void launchProfile());
  // Cursor-reveal glow on the dock PLAY button
  const playBtn = el<HTMLElement>("btn-play");
  playBtn.addEventListener("pointermove", (e) => {
    const r = playBtn.getBoundingClientRect();
    playBtn.style.setProperty("--mx", `${e.clientX - r.left}px`);
    playBtn.style.setProperty("--my", `${e.clientY - r.top}px`);
  }, { passive: true });
  window.addEventListener("resize", () => updateNavIndicator(false));
  void document.fonts?.ready.then(() => updateNavIndicator(false));
  el<HTMLElement>("btn-toggle-console").addEventListener("click", () => {
    el<HTMLElement>("console-drawer").classList.toggle("is-collapsed");
  });
  el<HTMLElement>("btn-clear-console").addEventListener("click", () => {
    el<HTMLElement>("game-console-output").textContent = "";
  });
  el<HTMLElement>("btn-home-sync-opt").addEventListener("click", async () => {
    pushNotification(
      tr("Optimization", "Optymalizacja"),
      tr("Syncing FPS pack (Sodium/Iris/Lithium)...", "Synchronizuję pakiet FPS (Sodium/Iris/Lithium)..."),
      40,
      "active",
      "sync-opt"
    );
    try {
      const rep = await invoke<SyncOptimizationReport>("sync_default_optimization_mods", {
        profileId: state.config.active_profile_id,
      });
      pushNotification(
        tr("Pack synced", "Pakiet zsynchronizowany"),
        tr(`Installed: ${rep.installed.length}, skipped: ${rep.skipped.length}`, `Zainstalowano: ${rep.installed.length}, pominięto: ${rep.skipped.length}`),
        100,
        "done",
        "sync-opt"
      );
    } catch (err) {
      pushNotification(tr("Sync error", "Błąd synchronizacji"), String(err), 100, "error", "sync-opt");
    }
  });

  // Versions controls
  document.querySelectorAll("#versions-filter-bar .seg-btn").forEach((b) => {
    b.addEventListener("click", () => {
      document.querySelectorAll("#versions-filter-bar .seg-btn").forEach((x) => x.classList.remove("is-active"));
      b.classList.add("is-active");
      state.versionFilter = (b as HTMLElement).dataset.vfilter as VersionFilter;
      renderVersionsView();
    });
  });
  el<HTMLInputElement>("versions-search").addEventListener("input", (e) => {
    state.versionsSearch = (e.target as HTMLInputElement).value;
    renderVersionsView();
  });
  el<HTMLElement>("btn-new-instance").addEventListener("click", openNewInstanceModal);
  el<HTMLElement>("btn-confirm-new-instance").addEventListener("click", async () => {
    const name = el<HTMLInputElement>("new-inst-name").value.trim();
    if (!name) return;
    const created = await invoke<Profile>("create_profile", {
      name,
      mcVersion: state.newInstMc,
      loader: state.newInstLoader,
    });
    state.profiles = await invoke<Profile[]>("get_profiles");
    state.config = await invoke<LauncherConfig>("get_config");
    state.selectedVersionProfileId = created.id;
    el<HTMLElement>("modal-new-instance").classList.add("is-hidden");
    renderProfilesEverywhere();
  });
  el<HTMLElement>("btn-version-play").addEventListener("click", () => void launchProfile(state.selectedVersionProfileId));
  el<HTMLElement>("btn-version-files").addEventListener("click", async () => {
    if (state.selectedVersionProfileId) {
      await invoke("open_profile_folder", { profileId: state.selectedVersionProfileId });
    }
  });
  el<HTMLElement>("btn-version-settings").addEventListener("click", () => {
    const prof = state.profiles.find((p) => p.id === state.selectedVersionProfileId);
    if (prof) openInstanceSettingsModal(prof);
  });
  el<HTMLElement>("btn-save-instance-settings").addEventListener("click", async () => {
    const name = el<HTMLInputElement>("edit-inst-name").value.trim();
    await invoke("update_profile_settings", {
      profileId: state.selectedVersionProfileId,
      name: name || null,
      mcVersion: state.editInstMc,
      loader: state.editInstLoader,
      rendererBackend: state.editInstRenderer,
    });
    state.profiles = await invoke<Profile[]>("get_profiles");
    el<HTMLElement>("modal-instance-settings").classList.add("is-hidden");
    renderProfilesEverywhere();
  });
  el<HTMLElement>("btn-version-delete").addEventListener("click", async () => {
    if (!state.selectedVersionProfileId) return;
    state.profiles = await invoke<Profile[]>("delete_profile", { profileId: state.selectedVersionProfileId });
    state.config = await invoke<LauncherConfig>("get_config");
    state.selectedVersionProfileId = state.config.active_profile_id;
    renderProfilesEverywhere();
  });

  // Mods & Creator controls
  document.querySelectorAll("#mods-mode-bar .seg-btn").forEach((b) => {
    b.addEventListener("click", () => {
      document.querySelectorAll("#mods-mode-bar .seg-btn").forEach((x) => x.classList.remove("is-active"));
      b.classList.add("is-active");
      state.modsMode = (b as HTMLElement).dataset.mmode as ModsMode;
      void searchModrinthNow();
    });
  });
  document.querySelectorAll("#mods-cat-bar .seg-btn").forEach((b) => {
    b.addEventListener("click", () => {
      document.querySelectorAll("#mods-cat-bar .seg-btn").forEach((x) => x.classList.remove("is-active"));
      b.classList.add("is-active");
      state.modsCategory = (b as HTMLElement).dataset.mcat as ModCategory;
      void searchModrinthNow();
    });
  });
  el<HTMLElement>("btn-mods-search").addEventListener("click", () => void searchModrinthNow());
  el<HTMLInputElement>("mods-search-input").addEventListener("keydown", (e) => {
    if (e.key === "Enter") void searchModrinthNow();
  });
  el<HTMLElement>("btn-refresh-cart").addEventListener("click", () => void refreshTargetMods());
  el<HTMLElement>("btn-save-pack-profile").addEventListener("click", () => {
    openPromptModal(
      tr("Save as New Profile", "Zapisz jako nowy profil"),
      tr("New profile / pack name", "Nazwa nowego profilu / paczki"),
      tr("My Pack 26.1.2", "Moja Paczka 26.1.2"),
      async (name) => {
        const created = await invoke<Profile>("save_profile_snapshot", {
          sourceProfileId: state.modsTargetProfileId || state.config.active_profile_id,
          newName: name,
        });
        state.profiles = await invoke<Profile[]>("get_profiles");
        state.config = await invoke<LauncherConfig>("get_config");
        state.modsTargetProfileId = created.id;
        renderProfilesEverywhere();
        pushNotification(
          tr("Profile created", "Utworzono profil"),
          tr(`Saved pack as '${created.name}'`, `Zapisano paczkę jako '${created.name}'`),
          100,
          "done"
        );
      }
    );
  });

  // Cosmetics controls
  document.querySelectorAll(".cat-pill").forEach((p) => {
    p.addEventListener("click", () => {
      document.querySelectorAll(".cat-pill").forEach((x) => x.classList.remove("is-active"));
      p.classList.add("is-active");
      state.cosmeticCategory = (p as HTMLElement).dataset.ccat as CosmeticCategory;
      state.cosmeticaSearchResults = [];
      renderCosmeticsView();
      void searchCosmeticaNow(1);
    });
  });
  el<HTMLElement>("btn-cosmetics-clear").addEventListener("click", async () => {
    state.cosmetics = { ...state.cosmetics, cape: null, hat: null, wings: null, aura: null, shoulder: null };
    state.cosmetics = await invoke<SelectedCosmetics>("save_cosmetics", { cosmetics: state.cosmetics });
    skinStage.applyCosmetics(state.cosmetics);
    renderCosmeticsView();
  });
  const importCosmeticaUser = async () => {
    const query = el<HTMLInputElement>("cosmetics-search-input")?.value.trim() || "";
    if (!query) return;
    try {
      const res = await invoke<CosmeticaLoadoutResult>("cosmetica_lookup_user", { query });
      state.importedLoadout = res;
      state.cosmeticaCatalog = await invoke<CosmeticaCatalogItem[]>("cosmetica_get_catalog");
      skinStage.setCosmeticaCatalog(state.cosmeticaCatalog);
      state.cosmetics = {
        ...state.cosmetics,
        cape: res.cape,
        hat: res.hat,
        wings: res.wings,
        shoulder: res.shoulder,
      };
      state.cosmetics = await invoke<SelectedCosmetics>("save_cosmetics", { cosmetics: state.cosmetics });
      skinStage.applyCosmetics(state.cosmetics);
      renderCosmeticsView();
      pushNotification("Cosmetica API", tr(`Imported profile: ${res.username}`, `Zaimportowano profil: ${res.username}`), 100, "done");
    } catch (err) {
      pushNotification("Cosmetica API", String(err), 100, "error");
    }
  };
  let cosmeticaSearchTimer: number | null = null;
  el<HTMLInputElement>("cosmetics-search-input")?.addEventListener("input", (e) => {
    state.cosmeticsSearch = (e.target as HTMLInputElement).value;
    if (cosmeticaSearchTimer !== null) window.clearTimeout(cosmeticaSearchTimer);
    cosmeticaSearchTimer = window.setTimeout(() => {
      void searchCosmeticaNow(1);
    }, 280);
  });
  el<HTMLInputElement>("cosmetics-search-input")?.addEventListener("keydown", (e) => {
    if (e.key === "Enter") void searchCosmeticaNow(1);
  });
  el<HTMLElement>("btn-cosmetica-import")?.addEventListener("click", () => void importCosmeticaUser());
  el<HTMLElement>("btn-cosmetica-apply-all")?.addEventListener("click", async () => {
    if (!state.importedLoadout) return;
    state.cosmetics = {
      ...state.cosmetics,
      cape: state.importedLoadout.cape,
      hat: state.importedLoadout.hat,
      wings: state.importedLoadout.wings,
      shoulder: state.importedLoadout.shoulder,
    };
    state.cosmetics = await invoke<SelectedCosmetics>("save_cosmetics", { cosmetics: state.cosmetics });
    skinStage.applyCosmetics(state.cosmetics);
    renderCosmeticsView();
  });
  el<HTMLElement>("btn-cosmetica-dismiss")?.addEventListener("click", () => {
    state.importedLoadout = null;
    renderCosmeticsView();
  });
  const applyPresetByIndex = async (idx: number) => {
    if (state.cosmeticPresets.length === 0) return;
    state.presetIndex = (idx + state.cosmeticPresets.length) % state.cosmeticPresets.length;
    const p = state.cosmeticPresets[state.presetIndex];
    state.cosmetics = { ...state.cosmetics, cape: p.cape, hat: p.hat, wings: p.wings, aura: p.aura, shoulder: p.shoulder ?? null };
    state.cosmetics = await invoke<SelectedCosmetics>("save_cosmetics", { cosmetics: state.cosmetics });
    skinStage.applyCosmetics(state.cosmetics);
    renderCosmeticsView();
  };
  el<HTMLElement>("btn-preset-prev").addEventListener("click", () => void applyPresetByIndex(state.presetIndex - 1));
  el<HTMLElement>("btn-preset-next").addEventListener("click", () => void applyPresetByIndex(state.presetIndex + 1));
  el<HTMLElement>("btn-preset-save").addEventListener("click", () => {
    openPromptModal(
      tr("Save Outfit", "Zapisz outfit"),
      tr("Cosmetic preset name", "Nazwa presetu kosmetyków"),
      tr("My Outfit", "Mój Outfit"),
      async (name) => {
        state.cosmeticPresets = await invoke<CosmeticPreset[]>("save_cosmetic_preset", {
          name,
          cosmetics: state.cosmetics,
        });
        state.presetIndex = state.cosmeticPresets.length - 1;
        renderCosmeticsView();
      }
    );
  });

  document.querySelectorAll("#launcher-lang-bar .seg-btn").forEach((b) => {
    b.addEventListener("click", async () => {
      const lang = (b as HTMLElement).dataset.lang || "en_US";
      applyLauncherLanguage(lang);
      state.config = await invoke<LauncherConfig>("save_config", { config: state.config });
    });
  });

  // Settings subtabs & save buttons
  document.querySelectorAll("#settings-subtabs .seg-btn").forEach((b) => {
    b.addEventListener("click", () => {
      const tab = (b as HTMLElement).dataset.stab as SettingsTabId;
      state.settingsTab = tab;
      document.querySelectorAll("#settings-subtabs .seg-btn").forEach((x) => x.classList.remove("is-active"));
      b.classList.add("is-active");
      document.querySelectorAll(".settings-pane").forEach((p) => {
        p.classList.toggle("is-active", (p as HTMLElement).dataset.spane === tab);
      });
    });
  });
  el<HTMLInputElement>("set-min-ram").addEventListener("input", (e) => {
    const v = Number((e.target as HTMLInputElement).value);
    state.config.min_ram_mb = v;
    el<HTMLElement>("val-min-ram").textContent = `${v} MB`;
  });
  el<HTMLInputElement>("set-max-ram").addEventListener("input", (e) => {
    const v = Number((e.target as HTMLInputElement).value);
    state.config.max_ram_mb = v;
    el<HTMLElement>("val-max-ram").textContent = `${v} MB`;
  });
  el<HTMLElement>("btn-detect-java").addEventListener("click", async () => {
    state.javaInstalls = await invoke<JavaInstallation[]>("detect_java_installations");
    populateSettingsInputs();
  });
  const saveLauncherCfg = async () => {
    state.config.close_on_launch = el<HTMLInputElement>("set-close-on-launch").checked;
    state.config.ms_client_id = el<HTMLInputElement>("set-ms-client-id").value.trim() || null;
    state.config.java_path = el<HTMLInputElement>("set-java-path").value.trim() || "java";
    state.config.jvm_args = el<HTMLTextAreaElement>("set-jvm-args").value.trim();
    state.config = await invoke<LauncherConfig>("save_config", { config: state.config });
    renderProfilesEverywhere();
    pushNotification(tr("Settings saved", "Ustawienia zapisane"), tr("Launcher configuration updated.", "Konfiguracja launchera zaktualizowana."), 100, "done");
  };
  el<HTMLElement>("btn-save-general").addEventListener("click", () => void saveLauncherCfg());
  el<HTMLElement>("btn-save-java").addEventListener("click", () => void saveLauncherCfg());

  el<HTMLInputElement>("set-blur-strength").addEventListener("input", (e) => {
    state.uiTheme.blur_strength = Number((e.target as HTMLInputElement).value);
    applyThemeToCss(state.uiTheme);
  });
  el<HTMLInputElement>("set-blur-strength").addEventListener("change", () => void persistUiTheme());
  el<HTMLInputElement>("set-dark-glass").addEventListener("change", (e) => {
    state.uiTheme.dark_glass = (e.target as HTMLInputElement).checked;
    applyThemeToCss(state.uiTheme);
    void persistUiTheme();
  });
  el<HTMLElement>("btn-open-account-modal-from-settings").addEventListener("click", () => {
    el<HTMLElement>("modal-accounts").classList.remove("is-hidden");
  });

  // Social drawer controls
  document.querySelectorAll("#friends-tab-bar .seg-btn").forEach((b) => {
    b.addEventListener("click", () => {
      document.querySelectorAll("#friends-tab-bar .seg-btn").forEach((x) => x.classList.remove("is-active"));
      b.classList.add("is-active");
      state.friendsTab = (b as HTMLElement).dataset.ftab as "friend" | "group";
      renderSocialDrawer();
    });
  });
  el<HTMLElement>("btn-copy-friend-code").addEventListener("click", async () => {
    await navigator.clipboard.writeText(state.social.my_friend_code);
    pushNotification(tr("Code copied", "Skopiowano kod"), state.social.my_friend_code, 100, "done");
  });
  el<HTMLElement>("btn-add-social").addEventListener("click", async () => {
    const inp = el<HTMLInputElement>("friend-add-input");
    const val = inp.value.trim();
    if (!val) return;
    await invoke("add_social_entry", {
      name: val,
      kind: state.friendsTab,
      friendCode: val.startsWith("#") ? val : null,
    });
    inp.value = "";
    state.social = await invoke<SocialData>("get_social_data");
    renderSocialDrawer();
  });
  const sendSocialMsg = async (isInvite = false) => {
    if (!state.selectedChatTargetId) return;
    const inp = el<HTMLInputElement>("social-chat-input");
    const text = isInvite ? tr("Join me in Magnetic Client!", "Zapraszam do wspólnej gry w Magnetic Client!") : inp.value.trim();
    if (!text) return;
    state.social = await invoke<SocialData>("send_social_message", {
      targetId: state.selectedChatTargetId,
      text,
      isInvite,
    });
    if (!isInvite) inp.value = "";
    renderSocialDrawer();
  };
  el<HTMLElement>("btn-send-chat").addEventListener("click", () => void sendSocialMsg(false));
  el<HTMLElement>("social-chat-input").addEventListener("keydown", (e) => {
    if (e.key === "Enter") void sendSocialMsg(false);
  });
  el<HTMLElement>("btn-send-invite").addEventListener("click", () => void sendSocialMsg(true));

  // Accounts modal controls
  el<HTMLElement>("btn-add-offline").addEventListener("click", async () => {
    const inp = el<HTMLInputElement>("offline-username-input");
    const username = inp.value.trim();
    if (!username) return;
    state.accounts = await invoke<MinecraftAccount[]>("add_offline_account", { username });
    inp.value = "";
    renderAccountsEverywhere();
  });
  el<HTMLElement>("btn-ms-login").addEventListener("click", async () => {
    const resp = await invoke<DeviceCodeStartResponse>("start_microsoft_login");
    state.msVerifyUrl = resp.verification_uri;
    el<HTMLElement>("ms-login-box").classList.remove("is-hidden");
    el<HTMLElement>("ms-login-msg").textContent = resp.message;
    el<HTMLElement>("ms-user-code").textContent = resp.user_code;
    if (state.msPollTimer) window.clearInterval(state.msPollTimer);
    state.msPollTimer = window.setInterval(async () => {
      const poll = await invoke<MicrosoftPollResponse>("poll_microsoft_login", { deviceCode: resp.device_code });
      if (poll.status === "success") {
        if (state.msPollTimer) window.clearInterval(state.msPollTimer);
        state.accounts = await invoke<MinecraftAccount[]>("get_accounts");
        el<HTMLElement>("ms-login-box").classList.add("is-hidden");
        renderAccountsEverywhere();
      } else if (poll.status === "error") {
        if (state.msPollTimer) window.clearInterval(state.msPollTimer);
        el<HTMLElement>("ms-login-msg").textContent = poll.message;
      }
    }, Math.max(3, resp.interval) * 1000);
  });
  el<HTMLElement>("btn-ms-open-url").addEventListener("click", () => {
    if (state.msVerifyUrl) void openUrl(state.msVerifyUrl);
  });

  // Modal close & prompt confirm
  document.querySelectorAll("[data-close-modal]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const mid = (btn as HTMLElement).dataset.closeModal!;
      el<HTMLElement>(mid).classList.add("is-hidden");
    });
  });
  el<HTMLElement>("btn-modal-prompt-confirm").addEventListener("click", async () => {
    const val = el<HTMLInputElement>("modal-prompt-input").value.trim();
    if (!val || !state.promptConfirmHandler) return;
    el<HTMLElement>("modal-prompt").classList.add("is-hidden");
    await state.promptConfirmHandler(val);
  });

  const panoramaBg = new PanoramaBackgroundController(el<HTMLCanvasElement>("panorama-canvas"));

  // Tauri live events (Bridge, Download progress, Game logs/status)
  await listen<BridgeState>("bridge://state-changed", (ev) => {
    const b = ev.payload;
    if (b.ui_theme) applyThemeToCss(b.ui_theme);
    if (b.cosmetics) {
      state.cosmetics = { ...state.cosmetics, ...b.cosmetics };
      skinStage.applyCosmetics(state.cosmetics);
      renderCosmeticsView();
    }
    void invoke<SocialData>("get_social_data").then((s) => {
      state.social = s;
      renderSocialDrawer();
    });
  });

  await listen<DownloadProgress>("download-progress", (ev) => {
    const p = ev.payload;
    // Background tasks (optimization pack / mod installs) only drive the dock while nothing is running
    if (lastLaunchStatus.kind !== "running") {
      setLaunchStatus({ kind: "stage", stage: p.stage, percent: p.percent }, p.message);
    }
    pushNotification(`${tr("Downloading", "Pobieranie")}: ${p.stage}`, p.message, p.percent, p.percent >= 100 ? "done" : "active", `dl-${p.stage}`);
  });

  await listen<string>("game-log", (ev) => {
    const out = el<HTMLElement>("game-console-output");
    out.textContent += `${ev.payload}\n`;
    out.scrollTop = out.scrollHeight;
  });

  await listen<GameStatusEvent>("game-status", (ev) => {
    const s = ev.payload;
    if (s.status === "preparing") setLaunchStatus({ kind: "launching" }, s.message);
    else if (s.status === "running") setLaunchStatus({ kind: "running" }, s.message);
    else if (s.status === "exited") setLaunchStatus({ kind: "exited", code: s.exit_code ?? null }, s.message);
    else if (s.status === "error") {
      setLaunchStatus({ kind: "error", detail: s.message }, s.message);
      pushNotification(tr("Launch error", "Błąd uruchamiania"), s.message, 100, "error");
    }
    if (s.status === "preparing" || s.status === "running") {
      panoramaBg.setGameRunning(true);
    }
    if (s.status === "exited" || s.status === "error") {
      panoramaBg.setGameRunning(false);
      state.isLaunching = false;
      el<HTMLButtonElement>("btn-play").disabled = false;
    }
  });

  // Load initial state from Rust backend
  const [cfg, profiles, javaList, accounts, cosmetics, presets, customCapes, cosmeticaCatalog, social, bridge] = await Promise.all([
    invoke<LauncherConfig>("get_config"),
    invoke<Profile[]>("get_profiles"),
    invoke<JavaInstallation[]>("detect_java_installations"),
    invoke<MinecraftAccount[]>("get_accounts"),
    invoke<SelectedCosmetics>("get_cosmetics"),
    invoke<CosmeticPreset[]>("get_cosmetic_presets"),
    invoke<CustomCapeInfo[]>("list_custom_capes"),
    invoke<CosmeticaCatalogItem[]>("cosmetica_get_catalog"),
    invoke<SocialData>("get_social_data"),
    invoke<BridgeState>("get_bridge_state"),
  ]);

  state.config = cfg;
  state.profiles = profiles;
  state.javaInstalls = javaList;
  state.accounts = accounts;
  state.cosmetics = cosmetics;
  state.cosmeticPresets = presets;
  state.customCapes = customCapes;
  state.cosmeticaCatalog = cosmeticaCatalog;
  skinStage.setCustomCapes(customCapes);
  skinStage.setCosmeticaCatalog(cosmeticaCatalog);
  state.social = social;
  if (bridge?.ui_theme) applyThemeToCss(bridge.ui_theme);
  startAccentFallbackPoll();

  applyLauncherLanguage(state.config.ui_language || "en_US");
  skinStage.applyCosmetics(state.cosmetics);
  switchView("home");
}

/**
 * Live accent sync safety net: the Rust watcher emits bridge://state-changed on bridge.json writes,
 * but some editors/filesystems (atomic renames, network homes) can miss inotify events.
 * Re-check the accent every few seconds while the window is visible.
 */
function startAccentFallbackPoll(): void {
  window.setInterval(() => {
    if (document.hidden) return;
    void invoke<BridgeState>("get_bridge_state")
      .then((b) => {
        if (b?.ui_theme && normalizeAccentHex(b.ui_theme.accent_color) !== lastAppliedAccent) {
          applyThemeToCss(b.ui_theme);
        }
      })
      .catch(() => {});
  }, 3000);
}

window.addEventListener("DOMContentLoaded", () => {
  void bootstrap();
});
