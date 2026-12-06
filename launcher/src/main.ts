import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { openUrl } from "@tauri-apps/plugin-opener";
import { applyStaticDomTranslations, isPolish, setUiLanguage, tr, translateKey } from "./i18n";
import { PanoramaBackgroundController } from "./panorama-bg";
import { getClassicSteveAvatarDataUrl, SkinStageController } from "./skin-stage";
import {
  BridgeState,
  BridgeUiTheme,
  CosmeticaCatalogItem,
  CosmeticaSearchResult,
  CustomCapeInfo,
  DeviceCodeStartResponse,
  DownloadProgress,
  GameStatusEvent,
  CreateInstanceResult,
  InstalledMod,
  InstanceInfo,
  JavaInstallation,
  LauncherConfig,
  MicrosoftPollResponse,
  MinecraftAccount,
  ModrinthSearchHit,
  ModrinthSearchResult,
  Profile,
  SelectedCosmetics,
  SyncOptimizationReport,
  SystemMemoryInfo,
  ThemePreset,
} from "./types";

// ==================== CONSTANTS ====================
const THEME_PRESETS: ThemePreset[] = [
  { id: "obsidian-white", name: "Obsidian White", accent: "#f4f4f5" },
  { id: "magnetic-crimson", name: "Magnetic Crimson", accent: "#f43f5e" },
  { id: "void-cyan", name: "Void Cyan", accent: "#38bdf8" },
  { id: "emerald-matrix", name: "Emerald Matrix", accent: "#22c55e" },
  { id: "solar-amber", name: "Solar Amber", accent: "#f59e0b" },
];

const DEFAULT_PROFILE_IDS = ["magnetic-26.1.2-fabric", "magnetic-26.3-fabric"];

/** Optimization stack shown as status chips (mirrors modrinth.rs CORE_MOD_SLUGS). */
const OPT_STACK: Array<{ label: string; test: RegExp; vulkanOnly?: boolean; openglOnly?: boolean }> = [
  { label: "Fabric API", test: /^fabric-api/ },
  { label: "Sodium", test: /^sodium(?!-extra)/, openglOnly: true },
  { label: "VulkanMod", test: /^vulkanmod/, vulkanOnly: true },
  { label: "Sodium Extra", test: /^sodium-extra/, openglOnly: true },
  { label: "Reese's Options", test: /^reese/, openglOnly: true },
  { label: "Lithium", test: /^lithium/ },
  { label: "FerriteCore", test: /^ferrite-?core/ },
  { label: "ImmediatelyFast", test: /^immediately-?fast/ },
  { label: "EntityCulling", test: /^entity-?culling/ },
  { label: "MoreCulling", test: /^more-?culling/ },
  { label: "Dynamic FPS", test: /^dynamic-?fps/ },
  { label: "BadOptimizations", test: /^bad-?optimizations/ },
  { label: "Iris", test: /^iris/, openglOnly: true },
  { label: "Mod Menu", test: /^mod-?menu/ },
];

type OverlayId = "cosmetics" | "versions" | "settings";
type ToastStatus = "active" | "done" | "error";

interface DropdownOption {
  value: string;
  label: string;
  sub?: string;
}

// ==================== STATE ====================
const state = {
  config: {
    min_ram_mb: 2048,
    max_ram_mb: 4096,
    java_path: "java",
    jvm_args: "",
    close_on_launch: false,
    active_profile_id: DEFAULT_PROFILE_IDS[0],
    ui_language: "en_US",
  } as LauncherConfig,
  profiles: [] as Profile[],
  accounts: [] as MinecraftAccount[],
  javaInstalls: [] as JavaInstallation[],
  memory: null as SystemMemoryInfo | null,
  uiTheme: {
    theme_id: "obsidian-white",
    accent_color: "#f4f4f5",
    blur_strength: 18,
    dark_glass: true,
  } as BridgeUiTheme,
  cosmetics: {
    cape: null,
    hat: null,
    wings: null,
    aura: null,
    shoulder: null,
    skin_username: null,
    skin_url: null,
    skin_model: "classic",
  } as SelectedCosmetics,
  customCapes: [] as CustomCapeInfo[],
  cosmeticaCatalog: [] as CosmeticaCatalogItem[],
  cosmeticaResults: [] as CosmeticaCatalogItem[],
  cosmeticaPage: 1,
  cosmeticaPages: 1,
  cosmeticsSearch: "",
  capeSource: "cosmetica" as "cosmetica" | "local",
  installedMods: [] as InstalledMod[],
  isLaunching: false,
  msPollTimer: 0,
  msVerifyUrl: "",
  bridgeLastSync: 0,
};

let skinStage: SkinStageController;
let panoramaBg: PanoramaBackgroundController;
let openOverlayId: OverlayId | null = null;
let lastAppliedAccent = "#f4f4f5";

const el = <T extends HTMLElement = HTMLElement>(id: string): T => document.getElementById(id) as T;

// ==================== HELPERS ====================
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

function formatDownloads(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`;
  return String(n);
}

function formatGb(mb: number): string {
  const gb = mb / 1024;
  return `${gb >= 10 || Number.isInteger(gb) ? gb.toFixed(0) : gb.toFixed(1)} GB`;
}

function setRangeFill(input: HTMLInputElement): void {
  const min = Number(input.min) || 0;
  const max = Number(input.max) || 100;
  const pct = ((Number(input.value) - min) / Math.max(1, max - min)) * 100;
  input.style.setProperty("--fill", `${Math.max(0, Math.min(100, pct))}%`);
}

function readFileAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = () => reject(reader.error || new Error("read failed"));
    reader.readAsDataURL(file);
  });
}

function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error("invalid image"));
    img.src = src;
  });
}

/** Activates one `[data-<attr>=value]` button inside a container (seg controls, tab bars). */
function setSegActive(container: HTMLElement | null, attr: string, value: string): void {
  container?.querySelectorAll<HTMLElement>(`[data-${attr}]`).forEach((b) => {
    b.classList.toggle("is-active", b.getAttribute(`data-${attr}`) === value);
  });
}

/** Wires a tab bar (`data-<tabAttr>`) to panes (`data-<paneAttr>`) inside `scope`. */
function wireTabs(scope: HTMLElement, barId: string, tabAttr: string, paneAttr: string, onChange?: (tab: string) => void): void {
  const bar = el(barId);
  bar.addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>(`[data-${tabAttr}]`);
    if (!btn) return;
    const tab = btn.getAttribute(`data-${tabAttr}`) || "";
    setSegActive(bar, tabAttr, tab);
    scope.querySelectorAll<HTMLElement>(`[data-${paneAttr}]`).forEach((p) => {
      p.classList.toggle("is-active", p.getAttribute(`data-${paneAttr}`) === tab);
    });
    onChange?.(tab);
  });
}

function getActiveProfile(): Profile | undefined {
  return state.profiles.find((p) => p.id === state.config.active_profile_id) || state.profiles[0];
}

function getActiveAccount(): MinecraftAccount | undefined {
  return state.accounts.find((a) => a.active) || state.accounts[0];
}

// ==================== CUSTOM DROPDOWN ====================
function renderCustomDropdown(
  host: HTMLElement,
  options: DropdownOption[],
  selectedValue: string,
  onSelect: (val: string) => void,
  placeholder: string
): void {
  const current = options.find((o) => o.value === selectedValue);
  const label = current ? current.label : placeholder;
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
        </button>`
        )
        .join("")}
    </div>`;
  const menu = host.querySelector<HTMLElement>(".cd-menu")!;
  host.querySelector<HTMLElement>(".cd-trigger")!.addEventListener("click", (e) => {
    e.stopPropagation();
    const wasHidden = menu.classList.contains("is-hidden");
    closeDropdowns();
    if (wasHidden && options.length > 0) menu.classList.remove("is-hidden");
  });
  menu.addEventListener("click", (e) => {
    const opt = (e.target as HTMLElement).closest<HTMLElement>(".cd-option");
    if (!opt) return;
    e.stopPropagation();
    menu.classList.add("is-hidden");
    onSelect(opt.dataset.val || "");
  });
}

function closeDropdowns(): void {
  document.querySelectorAll(".cd-menu").forEach((m) => m.classList.add("is-hidden"));
}

// ==================== TOASTS ====================
const toastTimers = new Map<string, number>();

function toast(title: string, detail = "", status: ToastStatus = "done", id?: string, percent?: number): void {
  const stack = el("toast-stack");
  const tid = id || `t-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
  let node = stack.querySelector<HTMLElement>(`[data-toast-id="${CSS.escape(tid)}"]`);
  if (!node) {
    node = document.createElement("div");
    node.className = "toast";
    node.dataset.toastId = tid;
    node.innerHTML = `<strong></strong><span></span><div class="toast-progress is-hidden"><i></i></div>`;
    stack.appendChild(node);
    while (stack.children.length > 4) stack.firstElementChild?.remove();
  }
  const toastNode = node;
  toastNode.classList.remove("is-leaving");
  toastNode.dataset.status = status;
  toastNode.querySelector("strong")!.textContent = title;
  const detailEl = toastNode.querySelector("span")!;
  detailEl.textContent = detail;
  detailEl.classList.toggle("is-hidden", !detail);
  const prog = toastNode.querySelector<HTMLElement>(".toast-progress")!;
  const showProgress = status === "active" && typeof percent === "number";
  prog.classList.toggle("is-hidden", !showProgress);
  if (showProgress) {
    prog.querySelector<HTMLElement>("i")!.style.transform = `scaleX(${Math.max(0, Math.min(100, percent!)) / 100})`;
  }

  const prev = toastTimers.get(tid);
  if (prev) window.clearTimeout(prev);
  const ttl = status === "active" ? 30000 : status === "error" ? 7000 : 3800;
  toastTimers.set(
    tid,
    window.setTimeout(() => {
      toastTimers.delete(tid);
      toastNode.classList.add("is-leaving");
      window.setTimeout(() => toastNode.remove(), 200);
    }, ttl)
  );
}

// ==================== TOOLTIP ====================
function setupTooltips(): void {
  const tip = el("tooltip");
  let current: HTMLElement | null = null;
  let showTimer = 0;

  const hide = () => {
    window.clearTimeout(showTimer);
    current = null;
    tip.classList.remove("is-visible");
  };

  document.addEventListener("pointerover", (e) => {
    const target = (e.target as HTMLElement).closest<HTMLElement>("[data-tip-i18n]");
    if (target === current) return;
    hide();
    if (!target) return;
    current = target;
    showTimer = window.setTimeout(() => {
      if (current !== target) return;
      if (target.closest(".account-anchor.is-open")) return;
      tip.textContent = translateKey(target.dataset.tipI18n || "");
      const r = target.getBoundingClientRect();
      const tw = tip.offsetWidth;
      const th = tip.offsetHeight;
      let x = r.left + r.width / 2 - tw / 2;
      x = Math.max(8, Math.min(window.innerWidth - tw - 8, x));
      let y = r.bottom + 8;
      if (y + th > window.innerHeight - 8) y = r.top - th - 8;
      tip.style.transform = `translate3d(${Math.round(x)}px, ${Math.round(y)}px, 0)`;
      tip.classList.add("is-visible");
    }, 350);
  });
  document.addEventListener("pointerdown", hide, true);
  window.addEventListener("blur", hide);
}

// ==================== THEME & BRIDGE ====================
function applyThemeToCss(theme: BridgeUiTheme): void {
  state.uiTheme = theme;
  const root = document.documentElement;
  const accent = normalizeAccentHex(theme.accent_color);
  const blur = theme.blur_strength || 18;
  lastAppliedAccent = accent;
  root.style.setProperty("--accent", accent);
  root.style.setProperty("--accent-contrast", computeContrastColor(accent));
  root.style.setProperty("--accent-soft", hexToRgba(accent, 0.14));
  root.style.setProperty("--accent-glow", hexToRgba(accent, 0.38));
  root.style.setProperty("--blur-px", `${blur}px`);
  root.style.setProperty("--glass-bg", theme.dark_glass ? "rgba(12, 13, 18, 0.72)" : "rgba(24, 26, 34, 0.56)");

  const blurSlider = el<HTMLInputElement>("set-blur-strength");
  blurSlider.value = String(blur);
  setRangeFill(blurSlider);
  el("val-blur-strength").textContent = `${blur} px`;
  el<HTMLInputElement>("set-dark-glass").checked = Boolean(theme.dark_glass);
  renderThemeSwatches();
}

async function persistUiTheme(): Promise<void> {
  try {
    const updated = await invoke<BridgeState>("save_bridge_theme", { uiTheme: state.uiTheme });
    applyThemeToCss(updated.ui_theme);
    markBridgeSynced();
  } catch (err) {
    toast(tr("Theme error", "Błąd motywu"), String(err), "error");
  }
}

function renderThemeSwatches(): void {
  el("theme-swatches").innerHTML = THEME_PRESETS.map(
    (p) => `
    <button type="button" class="swatch ${state.uiTheme.theme_id === p.id ? "is-active" : ""}" data-theme-id="${p.id}">
      <i style="background:${p.accent}"></i><span>${escapeHtml(p.name)}</span>
    </button>`
  ).join("");
}

function markBridgeSynced(): void {
  state.bridgeLastSync = Date.now();
  renderBridgeStatus(true);
}

function renderBridgeStatus(ok: boolean, error?: string): void {
  const pill = el("bridge-status");
  pill.dataset.state = ok ? "ok" : "error";
  el("bridge-status-text").textContent = ok ? tr("Synced", "Zsynchronizowano") : tr("Error", "Błąd");
  const detail = el("bridge-status-detail");
  if (!ok) {
    detail.textContent = error || "";
    return;
  }
  const time = state.bridgeLastSync
    ? new Date(state.bridgeLastSync).toLocaleTimeString(isPolish() ? "pl-PL" : "en-US")
    : "—";
  const prof = getActiveProfile();
  detail.textContent = `${tr("Last update", "Ostatnia aktualizacja")}: ${time}${prof ? ` · ${prof.name}` : ""}`;
}

async function refreshBridgeStatus(): Promise<void> {
  try {
    const b = await invoke<BridgeState>("get_bridge_state");
    if (!state.bridgeLastSync) state.bridgeLastSync = Date.now();
    if (b?.ui_theme && normalizeAccentHex(b.ui_theme.accent_color) !== lastAppliedAccent) applyThemeToCss(b.ui_theme);
    renderBridgeStatus(true);
  } catch (err) {
    renderBridgeStatus(false, String(err));
  }
}

// ==================== OVERLAYS ====================
function openOverlay(id: OverlayId): void {
  closeAccountPopover();
  if (openOverlayId === id) return;
  if (openOverlayId) closeOverlay();
  openOverlayId = id;
  const node = el(`overlay-${id}`);
  node.classList.add("is-open");
  node.setAttribute("aria-hidden", "false");

  if (id === "cosmetics") {
    document.body.classList.add("cosmetics-open");
    skinStage.syncToSlot(el("cosmetics-skin-slot"));
    renderCosmetics();
    renderSkinPane();
  } else {
    // Opaque modal covers the stage → stop the WebGL loop entirely
    skinStage.setSuspended(true);
    if (id === "versions") {
      openHub();
    } else {
      populateSettings();
      void refreshBridgeStatus();
    }
  }
}

function closeOverlay(): void {
  if (!openOverlayId) return;
  const id = openOverlayId;
  openOverlayId = null;
  const node = el(`overlay-${id}`);
  node.classList.remove("is-open");
  node.setAttribute("aria-hidden", "true");
  closeDropdowns();
  if (id === "cosmetics") {
    document.body.classList.remove("cosmetics-open");
    skinStage.syncToSlot(el("home-skin-slot"));
  } else {
    skinStage.setSuspended(false);
  }
}

// ==================== ACCOUNTS ====================
function toggleAccountPopover(force?: boolean): void {
  const anchor = document.querySelector<HTMLElement>(".account-anchor")!;
  const open = force ?? !anchor.classList.contains("is-open");
  anchor.classList.toggle("is-open", open);
  el("account-popover").setAttribute("aria-hidden", open ? "false" : "true");
  if (open) el("tooltip").classList.remove("is-visible");
}

function closeAccountPopover(): void {
  toggleAccountPopover(false);
}

function avatarUrl(name: string): string {
  return `https://mc-heads.net/avatar/${encodeURIComponent(name)}/32`;
}

function renderAccounts(): void {
  const active = getActiveAccount();
  const avatar = el<HTMLImageElement>("account-avatar");
  avatar.onerror = () => {
    avatar.onerror = null;
    avatar.src = getClassicSteveAvatarDataUrl();
  };
  if (active) {
    el("account-name").textContent = active.username;
    el("account-type").textContent = active.account_type === "microsoft" ? "Microsoft" : "Offline";
    avatar.src = avatarUrl(active.username);
  } else {
    el("account-name").textContent = tr("No account", "Brak konta");
    el("account-type").textContent = tr("Add an account", "Dodaj konto");
    avatar.src = getClassicSteveAvatarDataUrl();
  }

  const list = el("account-list");
  if (state.accounts.length === 0) {
    list.innerHTML = `<div class="empty">${escapeHtml(tr("No saved accounts yet.", "Brak zapisanych kont."))}</div>`;
  } else {
    list.innerHTML = state.accounts
      .map(
        (a) => `
      <div class="account-row ${a.active ? "is-active" : ""}" data-aid="${escapeHtml(a.id)}" role="button" tabindex="0">
        <img src="${avatarUrl(a.username)}" alt="" />
        <span class="account-row-meta">
          <strong>${escapeHtml(a.username)}</strong>
          <span>${a.account_type === "microsoft" ? "Microsoft" : "Offline"}${a.active ? ` · ${escapeHtml(tr("Active", "Aktywne"))}` : ""}</span>
        </span>
        <button class="row-remove" data-remove-aid="${escapeHtml(a.id)}" aria-label="Remove">
          <svg viewBox="0 0 12 12"><path d="m3 3 6 6M9 3 3 9" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg>
        </button>
      </div>`
      )
      .join("");
    const steve = getClassicSteveAvatarDataUrl();
    list.querySelectorAll<HTMLImageElement>("img").forEach((img) => {
      img.addEventListener("error", () => (img.src = steve), { once: true });
    });
  }
  applyCurrentSkin();
}

/** Uploaded skin (data URL) wins; otherwise the active account's skin. */
function applyCurrentSkin(): void {
  const model = state.cosmetics.skin_model === "slim" ? "slim" : "classic";
  if (state.cosmetics.skin_url && state.cosmetics.skin_url.startsWith("data:image/")) {
    void skinStage.applySkin(state.cosmetics.skin_url, model);
    return;
  }
  const acc = getActiveAccount();
  if (acc) void skinStage.applySkin(acc.skin_url, model, acc.username, acc.uuid);
  else void skinStage.applySkin(null, model, null, null);
}

/** On account change without an uploaded skin, follow the account's arm model. */
async function syncModelToAccount(): Promise<void> {
  const acc = getActiveAccount();
  if (!acc || state.cosmetics.skin_url) return;
  const model = acc.slim ? "slim" : "classic";
  if (state.cosmetics.skin_model === model) return;
  state.cosmetics.skin_model = model;
  await saveCosmetics();
}

function stopMsPolling(): void {
  if (state.msPollTimer) window.clearTimeout(state.msPollTimer);
  state.msPollTimer = 0;
}

async function startMicrosoftLogin(): Promise<void> {
  stopMsPolling();
  const btn = el<HTMLButtonElement>("btn-ms-login");
  btn.disabled = true;
  const fail = (detail: string) => {
    stopMsPolling();
    btn.disabled = false;
    el("ms-login-box").classList.add("is-hidden");
    toast(tr("Microsoft login failed", "Logowanie Microsoft nie powiodło się"), detail, "error");
  };
  try {
    const resp = await invoke<DeviceCodeStartResponse>("start_microsoft_login");
    state.msVerifyUrl = resp.verification_uri;
    el("ms-login-box").classList.remove("is-hidden");
    el("ms-user-code").textContent = resp.user_code;
    el("ms-login-msg").textContent = tr(
      `Open ${resp.verification_uri} and enter this code:`,
      `Otwórz ${resp.verification_uri} i wpisz ten kod:`
    );
    const interval = Math.max(2, resp.interval || 5) * 1000;
    const poll = async () => {
      try {
        const res = await invoke<MicrosoftPollResponse>("poll_microsoft_login", { deviceCode: resp.device_code });
        if (res.status === "pending") {
          state.msPollTimer = window.setTimeout(poll, interval);
          return;
        }
        if (res.status !== "success") {
          fail(res.message);
          return;
        }
        stopMsPolling();
        btn.disabled = false;
        el("ms-login-box").classList.add("is-hidden");
        state.accounts = await invoke<MinecraftAccount[]>("get_accounts");
        await syncModelToAccount();
        renderAccounts();
        toast(tr("Signed in", "Zalogowano"), res.account?.username || "");
      } catch (err) {
        fail(String(err));
      }
    };
    state.msPollTimer = window.setTimeout(poll, interval);
  } catch (err) {
    fail(String(err));
  }
}

async function addOfflineAccount(): Promise<void> {
  const input = el<HTMLInputElement>("offline-username-input");
  const username = input.value.trim();
  if (!/^[A-Za-z0-9_]{3,16}$/.test(username)) {
    toast(
      tr("Invalid username", "Nieprawidłowa nazwa"),
      tr("3–16 characters: letters, digits, _", "3–16 znaków: litery, cyfry, _"),
      "error"
    );
    return;
  }
  try {
    state.accounts = await invoke<MinecraftAccount[]>("add_offline_account", { username });
    input.value = "";
    await syncModelToAccount();
    renderAccounts();
  } catch (err) {
    toast(tr("Could not add account", "Nie udało się dodać konta"), String(err), "error");
  }
}

// ==================== LAUNCH ====================
type LaunchUiState = "ready" | "busy" | "running" | "error";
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
    case "modpack":
      return tr("Installing modpack", "Instalowanie modpacka");
    case "instance":
      return tr("Preparing instance", "Przygotowywanie instancji");
    default:
      return null;
  }
}

function setLaunchStatus(status: LaunchStatusKey, rawMessage?: string): void {
  lastLaunchStatus = status;
  const btn = el<HTMLButtonElement>("btn-play");
  const text = el("launch-status-text");
  const bar = el("launch-progress-bar");

  let label: string;
  let ui: LaunchUiState;
  let percent: number | null = null;
  switch (status.kind) {
    case "ready":
      label = tr("Ready", "Gotowy");
      ui = "ready";
      percent = 0;
      break;
    case "launching":
      label = tr("Launching...", "Uruchamianie...");
      ui = "busy";
      break;
    case "stage": {
      const base = downloadStageLabel(status.stage) ?? (rawMessage || tr("Preparing...", "Przygotowywanie..."));
      const pct = status.percent > 0 && status.percent < 100 ? ` · ${Math.round(status.percent)}%` : "";
      label = base + pct;
      ui = "busy";
      percent = status.percent;
      break;
    }
    case "running":
      label = tr("Running", "Gra działa");
      ui = "running";
      percent = 100;
      break;
    case "exited":
      if (status.code === 0 || status.code === null) {
        label = tr("Ready", "Gotowy");
        ui = "ready";
      } else {
        label = tr(`Crashed (code ${status.code})`, `Awaria (kod ${status.code})`);
        ui = "error";
      }
      percent = 0;
      break;
    case "error":
      label = tr("Launch failed", "Błąd uruchamiania");
      ui = "error";
      percent = 0;
      break;
  }

  btn.dataset.state = ui;
  btn.disabled = ui === "busy" || ui === "running";
  text.textContent = label;
  text.title = ui === "error" ? (status.kind === "error" ? status.detail : rawMessage || "") : "";
  if (percent !== null) {
    bar.style.transform = `scaleX(${Math.max(0, Math.min(100, percent)) / 100})`;
  }
}

async function launchGame(): Promise<void> {
  if (state.isLaunching) return;
  if (state.accounts.length === 0) {
    toggleAccountPopover(true);
    toast(tr("No account", "Brak konta"), tr("Add an account before playing.", "Dodaj konto przed grą."), "error");
    return;
  }
  state.isLaunching = true;
  setLaunchStatus({ kind: "launching" });
  try {
    await invoke<string>("launch_game", { profileId: state.config.active_profile_id });
    state.profiles = await invoke<Profile[]>("get_profiles");
  } catch (err) {
    state.isLaunching = false;
    setLaunchStatus({ kind: "error", detail: String(err) });
    toast(tr("Launch error", "Błąd uruchamiania"), String(err), "error");
  }
}

// ==================== HUB: INSTANCES / MODS / MODPACKS ====================
type HubTab = "instances" | "installed" | "browse" | "modpacks";
type BrowseKind = "mod" | "modpack";

interface BrowseCategory {
  id: string;
  en: string;
  pl: string;
  cats: string[];
  hint?: string;
}

const MOD_CATEGORIES: BrowseCategory[] = [
  { id: "all", en: "All", pl: "Wszystkie", cats: [] },
  { id: "optimization", en: "Optimization", pl: "Optymalizacja", cats: ["optimization"] },
  { id: "pvp", en: "PvP & Utility", pl: "PvP i narzędzia", cats: ["utility", "equipment"] },
  { id: "visual", en: "Visuals & HUD", pl: "Grafika i HUD", cats: ["decoration"] },
  { id: "audio", en: "Audio", pl: "Dźwięk", cats: [], hint: "sound" },
  { id: "world", en: "World & Gameplay", pl: "Świat i rozgrywka", cats: ["worldgen", "game-mechanics", "adventure", "mobs"] },
  { id: "library", en: "Libraries", pl: "Biblioteki", cats: ["library"] },
];

const PACK_CATEGORIES: BrowseCategory[] = [
  { id: "all", en: "All Packs", pl: "Wszystkie paczki", cats: [] },
  { id: "fps", en: "FPS & Performance", pl: "FPS i wydajność", cats: ["optimization"] },
  { id: "pvp", en: "PvP & Competitive", pl: "PvP i rywalizacja", cats: ["combat"] },
  { id: "vanillaplus", en: "Vanilla+", pl: "Vanilla+", cats: [], hint: "vanilla" },
  { id: "visual", en: "Shaders & Visuals", pl: "Shadery i grafika", cats: [], hint: "shaders" },
  { id: "adventure", en: "Adventure & RPG", pl: "Przygoda i RPG", cats: ["adventure", "quests", "magic"] },
  { id: "light", en: "Lightweight", pl: "Lekkie", cats: ["lightweight"] },
];

const SORTS: Array<{ id: string; en: string; pl: string }> = [
  { id: "downloads", en: "Downloads", pl: "Pobrania" },
  { id: "relevance", en: "Relevance", pl: "Trafność" },
  { id: "newest", en: "Newest", pl: "Najnowsze" },
  { id: "updated", en: "Updated", pl: "Aktualizowane" },
];

const PAGE_SIZE = 20;

const PRESET_ICONS: Record<string, string> = {
  cube: '<path d="M12 3 4 7.5v9L12 21l8-4.5v-9L12 3Z"/><path d="M4 7.5 12 12l8-4.5M12 12v9"/>',
  bolt: '<path d="M13 2.5 5 13.5h6l-1 8 8-11h-6l1-8Z"/>',
  sword: '<path d="M14.5 3.5H20.5V9.5L10 20l-6-6L14.5 3.5Z"/><path d="m7 13 4 4M3.5 20.5l3-3"/>',
  shield: '<path d="M12 3 5 6v5.5c0 4.2 3 7.8 7 9.5 4-1.7 7-5.3 7-9.5V6l-7-3Z"/>',
  leaf: '<path d="M5 19c0-8 5-13 15-14-1 10-6 15-14 15"/><path d="M5 19 13 11"/>',
  flame: '<path d="M12 21c-4 0-6.5-2.7-6.5-6.2C5.5 10 10 8 10 3c3 1.8 8.5 6 8.5 11.8 0 3.5-2.5 6.2-6.5 6.2Z"/><path d="M12 21c-1.7 0-2.8-1.2-2.8-2.7 0-2 2.8-3.3 2.8-5.3 1.4 1 2.8 2.8 2.8 5.3 0 1.5-1.1 2.7-2.8 2.7Z"/>',
  star: '<path d="m12 3 2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9L12 3Z"/>',
  gem: '<path d="M7 4h10l4 5-9 11L3 9l4-5Z"/><path d="M3 9h18M12 20 8.5 9 12 4l3.5 5L12 20"/>',
  hole: '<circle cx="12" cy="12" r="3.2"/><ellipse cx="12" cy="12" rx="9.5" ry="3.6"/><path d="M12 5.2c2.4 0 4.6 1.2 5.8 3"/>',
};

const hub = {
  tab: "instances" as HubTab,
  instances: [] as InstanceInfo[],
  targetId: "",
  installedFilter: "",
  niIcon: "preset:cube",
  niVersion: "26.1.2",
  installedProjects: new Set<string>(),
  installingProjects: new Set<string>(),
  packInstalling: "" as string,
  cache: new Map<string, ModrinthSearchResult>(),
  browse: {
    mod: { query: "", category: "all", sort: "downloads", page: 1, total: 0, hits: [] as ModrinthSearchHit[], loading: false, seq: 0, loaded: false },
    modpack: { query: "", category: "all", sort: "downloads", page: 1, total: 0, hits: [] as ModrinthSearchHit[], loading: false, seq: 0, loaded: false },
  },
};
let browseTimers: Record<BrowseKind, number> = { mod: 0, modpack: 0 };

function iconHtml(icon: string | null | undefined, name: string, cls = "inst-icon"): string {
  if (icon && icon.startsWith("preset:")) {
    const svg = PRESET_ICONS[icon.slice(7)] || PRESET_ICONS.cube;
    return `<span class="${cls}"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round" stroke-linecap="round">${svg}</svg></span>`;
  }
  if (icon && (icon.startsWith("data:image/") || icon.startsWith("https://"))) {
    return `<span class="${cls}"><img src="${escapeHtml(icon)}" alt="" loading="lazy" decoding="async" /></span>`;
  }
  return `<span class="${cls}">${escapeHtml((name.trim()[0] || "?").toUpperCase())}</span>`;
}

function hubTarget(): Profile | undefined {
  return state.profiles.find((p) => p.id === hub.targetId) || getActiveProfile();
}

/** Two-click confirmation for destructive buttons (no blocking native dialogs). */
function confirmClick(btn: HTMLElement): boolean {
  if (btn.dataset.confirm === "1") return true;
  btn.dataset.confirm = "1";
  btn.classList.add("is-confirming");
  toast(tr("Click again to confirm", "Kliknij ponownie, aby potwierdzić"), "", "done", "confirm-hint");
  window.setTimeout(() => {
    delete btn.dataset.confirm;
    btn.classList.remove("is-confirming");
  }, 2600);
  return false;
}

function renderActiveVersionLabel(): void {
  const prof = getActiveProfile();
  el("active-version-label").textContent = prof ? prof.mc_version : "—";
  el("active-instance-label").textContent =
    prof && !prof.is_default ? prof.name : tr("Version", "Wersja");
  el("hub-active-name").textContent = prof ? `${prof.name} · ${prof.mc_version}` : "—";
}

async function refreshInstances(): Promise<void> {
  try {
    hub.instances = await invoke<InstanceInfo[]>("list_instances");
    state.profiles = hub.instances;
  } catch (err) {
    toast(tr("Could not load instances", "Nie udało się wczytać instancji"), String(err), "error");
  }
  if (!state.profiles.some((p) => p.id === hub.targetId)) hub.targetId = state.config.active_profile_id;
  renderActiveVersionLabel();
  renderInstances();
}

function openHub(): void {
  hub.targetId = state.config.active_profile_id;
  renderActiveVersionLabel();
  void refreshInstances().then(() => renderHubTab());
}

function switchHubTab(tab: HubTab): void {
  hub.tab = tab;
  setSegActive(el("hub-tabs"), "hubtab", tab);
  el("overlay-versions")
    .querySelectorAll<HTMLElement>("[data-hubpane]")
    .forEach((p) => p.classList.toggle("is-active", p.dataset.hubpane === tab));
  renderHubTab();
}

function renderHubTab(): void {
  switch (hub.tab) {
    case "instances":
      renderInstances();
      break;
    case "installed":
      renderInstalledPicker();
      void refreshInstalledMods();
      break;
    case "browse":
      renderBrowseChrome("mod");
      if (!hub.browse.mod.loaded) void runBrowse("mod");
      else renderBrowseResults("mod");
      break;
    case "modpacks":
      renderBrowseChrome("modpack");
      if (!hub.browse.modpack.loaded) void runBrowse("modpack");
      else renderBrowseResults("modpack");
      break;
  }
}

// ---------- Tab A: instances ----------
function renderInstances(): void {
  const active = getActiveProfile();
  const showRenderer = Boolean(active && active.mc_version === "26.1.2" && (active.is_default || active.custom_client_jar));
  el("renderer-field").classList.toggle("is-hidden", !showRenderer);
  if (showRenderer) setSegActive(el("renderer-seg"), "renderer", active?.renderer_backend === "vulkan" ? "vulkan" : "opengl");

  const ico = (d: string) =>
    `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">${d}</svg>`;
  const list = hub.instances.length ? hub.instances : (state.profiles as InstanceInfo[]);
  el("instance-grid").innerHTML = list
    .map((p) => {
      const isActive = active?.id === p.id;
      const mods = typeof p.mod_count === "number" ? p.mod_count : null;
      const magnetic = p.has_magnetic ?? (p.is_default || Boolean(p.custom_client_jar));
      return `
      <div class="inst-card ${isActive ? "is-active" : ""}" data-pid="${escapeHtml(p.id)}">
        <div class="inst-top">
          ${iconHtml(p.icon ?? (p.is_default ? "preset:hole" : null), p.name)}
          <div class="inst-meta">
            <strong title="${escapeHtml(p.name)}">${escapeHtml(p.name)}</strong>
            <div class="badges">
              <span class="badge">${escapeHtml(p.mc_version)}</span>
              <span class="badge">${escapeHtml(p.loader === "fabric" ? "Fabric" : p.loader)}</span>
              ${magnetic ? `<span class="badge badge-accent">Magnetic</span>` : ""}
              ${mods !== null ? `<span class="badge">${escapeHtml(tr(`${mods} mods`, `${mods} modów`))}</span>` : ""}
            </div>
          </div>
        </div>
        <div class="inst-actions">
          ${
            isActive
              ? `<button class="btn btn-ghost btn-xs btn-select" disabled>${escapeHtml(tr("Active", "Aktywna"))}</button>`
              : `<button class="btn btn-primary btn-xs btn-select" data-act="select">${escapeHtml(tr("Select", "Wybierz"))}</button>`
          }
          <button class="icon-btn icon-btn-sm" data-act="mods" data-tip-i18n="hub.tipMods">${ico('<path d="M2.5 4h11M2.5 8h11M2.5 12h7"/>')}</button>
          <button class="icon-btn icon-btn-sm" data-act="duplicate" data-tip-i18n="hub.tipDuplicate">${ico('<rect x="5.5" y="5.5" width="8" height="8" rx="1.5"/><path d="M10.5 3.5v-.5A1.5 1.5 0 0 0 9 1.5H3A1.5 1.5 0 0 0 1.5 3v6A1.5 1.5 0 0 0 3 10.5h.5"/>')}</button>
          <button class="icon-btn icon-btn-sm" data-act="export" data-tip-i18n="hub.tipExport">${ico('<path d="M8 2v8M4.5 5.5 8 2l3.5 3.5M2.5 10.5v2A1.5 1.5 0 0 0 4 14h8a1.5 1.5 0 0 0 1.5-1.5v-2"/>')}</button>
          ${
            p.is_default
              ? ""
              : `<button class="icon-btn icon-btn-sm is-danger" data-act="delete" data-tip-i18n="hub.tipDelete">${ico('<path d="M2.5 4.5h11M6 4.5V3a1 1 0 0 1 1-1h2a1 1 0 0 1 1 1v1.5M4 4.5l.7 8.6a1 1 0 0 0 1 .9h4.6a1 1 0 0 0 1-.9l.7-8.6"/>')}</button>`
          }
        </div>
      </div>`;
    })
    .join("");
}

async function selectProfile(profileId: string): Promise<void> {
  if (!profileId || profileId === state.config.active_profile_id) return;
  try {
    state.config = await invoke<LauncherConfig>("set_active_profile", { profileId });
    hub.targetId = profileId;
    renderActiveVersionLabel();
    renderInstances();
    markBridgeSynced();
  } catch (err) {
    toast(tr("Could not switch instance", "Nie udało się zmienić instancji"), String(err), "error");
  }
}

async function setRenderer(backend: "opengl" | "vulkan"): Promise<void> {
  const prof = getActiveProfile();
  if (!prof || (prof.renderer_backend ?? "opengl") === backend) return;
  try {
    const updated = await invoke<Profile>("update_profile_settings", {
      profileId: prof.id,
      name: null,
      mcVersion: null,
      loader: null,
      rendererBackend: backend,
    });
    state.profiles = state.profiles.map((p) => (p.id === updated.id ? { ...p, ...updated } : p));
    hub.instances = hub.instances.map((p) => (p.id === updated.id ? { ...p, ...updated } : p));
    renderInstances();
    toast(
      tr("Renderer changed", "Zmieniono renderer"),
      tr("Sync the optimization stack to swap the mods.", "Zsynchronizuj pakiet optymalizacji, aby podmienić mody.")
    );
  } catch (err) {
    toast(tr("Renderer error", "Błąd renderera"), String(err), "error");
  }
}

async function handleInstanceAction(act: string, profileId: string, btn: HTMLElement): Promise<void> {
  const prof = state.profiles.find((p) => p.id === profileId);
  if (!prof) return;
  try {
    if (act === "select") {
      await selectProfile(profileId);
    } else if (act === "mods") {
      hub.targetId = profileId;
      switchHubTab("installed");
    } else if (act === "duplicate") {
      btn.setAttribute("disabled", "");
      const created = await invoke<Profile>("duplicate_instance", { profileId, newName: null });
      state.config = await invoke<LauncherConfig>("get_config");
      toast(tr("Instance duplicated", "Zduplikowano instancję"), created.name);
      await refreshInstances();
    } else if (act === "export") {
      btn.setAttribute("disabled", "");
      const path = await invoke<string>("export_instance_snapshot", { profileId });
      toast(tr("Snapshot exported", "Wyeksportowano snapshot"), path);
      void invoke("open_exports_folder").catch(() => {});
      btn.removeAttribute("disabled");
    } else if (act === "delete") {
      if (!confirmClick(btn)) return;
      await invoke<Profile[]>("delete_instance", { profileId });
      state.config = await invoke<LauncherConfig>("get_config");
      toast(tr("Instance deleted", "Usunięto instancję"), prof.name);
      await refreshInstances();
    }
  } catch (err) {
    btn.removeAttribute("disabled");
    toast(tr("Instance error", "Błąd instancji"), String(err), "error");
  }
}

// ---------- New instance ----------
function showNewInstance(show: boolean): void {
  el("instances-view").classList.toggle("is-hidden", show);
  el("new-instance-view").classList.toggle("is-hidden", !show);
  if (!show) return;
  hub.niIcon = "preset:cube";
  hub.niVersion = "26.1.2";
  el<HTMLInputElement>("ni-name").value = "";
  el<HTMLInputElement>("ni-inject").checked = true;
  el<HTMLInputElement>("ni-opt").checked = true;
  setSegActive(el("ni-version-seg"), "niversion", hub.niVersion);
  renderIconPicker();
  el("ni-name").focus();
}

function renderIconPicker(): void {
  el("ni-icon-presets").innerHTML = Object.keys(PRESET_ICONS)
    .map(
      (id) =>
        `<button class="icon-preset ${hub.niIcon === `preset:${id}` ? "is-active" : ""}" data-icon="preset:${id}"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round" stroke-linecap="round">${PRESET_ICONS[id]}</svg></button>`
    )
    .join("");
  el("ni-icon-preview").outerHTML = iconHtml(hub.niIcon, el<HTMLInputElement>("ni-name").value || "?", "inst-icon inst-icon-lg").replace(
    "<span ",
    '<span id="ni-icon-preview" '
  );
}

/** Downscales a picked image to a 128×128 cover-cropped PNG so profiles.json stays small. */
async function imageFileToIcon(file: File): Promise<string> {
  const img = await loadImage(await readFileAsDataUrl(file));
  const size = 128;
  const canvas = document.createElement("canvas");
  canvas.width = size;
  canvas.height = size;
  const ctx = canvas.getContext("2d")!;
  const s = Math.min(img.width, img.height);
  ctx.imageSmoothingQuality = "high";
  ctx.drawImage(img, (img.width - s) / 2, (img.height - s) / 2, s, s, 0, 0, size, size);
  return canvas.toDataURL("image/png");
}

async function createInstance(): Promise<void> {
  const name = el<HTMLInputElement>("ni-name").value.trim();
  if (!name) {
    el("ni-name").focus();
    toast(tr("Name required", "Podaj nazwę"), "", "error");
    return;
  }
  const btn = el<HTMLButtonElement>("btn-ni-create");
  btn.disabled = true;
  toast(tr("Creating instance", "Tworzenie instancji"), name, "active", "ni-create", 5);
  try {
    const res = await invoke<CreateInstanceResult>("create_instance", {
      name,
      mcVersion: hub.niVersion,
      icon: hub.niIcon,
      injectClient: el<HTMLInputElement>("ni-inject").checked,
      installOptimization: el<HTMLInputElement>("ni-opt").checked,
    });
    state.config = await invoke<LauncherConfig>("get_config");
    hub.targetId = res.profile.id;
    toast(
      tr("Instance ready", "Instancja gotowa"),
      res.warnings.length ? res.warnings.slice(0, 2).join(" · ") : res.profile.name,
      res.warnings.length ? "error" : "done",
      "ni-create"
    );
    showNewInstance(false);
    await refreshInstances();
    markBridgeSynced();
  } catch (err) {
    toast(tr("Could not create instance", "Nie udało się utworzyć instancji"), String(err), "error", "ni-create");
  } finally {
    btn.disabled = false;
  }
}

// ---------- Tab B: installed mods ----------
function renderInstalledPicker(): void {
  const target = hubTarget();
  renderCustomDropdown(
    el("installed-instance-dropdown"),
    state.profiles.map((p) => ({ value: p.id, label: p.name, sub: p.mc_version })),
    target?.id || "",
    (val) => {
      hub.targetId = val;
      renderInstalledPicker();
      void refreshInstalledMods();
    },
    tr("Instance", "Instancja")
  );
}

async function refreshInstalledMods(): Promise<void> {
  const target = hubTarget();
  try {
    state.installedMods = await invoke<InstalledMod[]>("get_installed_mods", { profileId: target?.id ?? null });
  } catch {
    state.installedMods = [];
  }
  renderInstalledMods();
}

function renderOptChips(): void {
  const prof = hubTarget();
  const vulkan = prof?.mc_version === "26.1.2" && prof?.renderer_backend === "vulkan";
  const stack = OPT_STACK.filter((o) => (vulkan ? !o.openglOnly : !o.vulkanOnly));
  const enabled = state.installedMods.filter((m) => m.enabled).map((m) => m.file_name.toLowerCase().replace(/[_ ]/g, "-"));
  let ok = 0;
  el("opt-chips").innerHTML = stack
    .map((o) => {
      const on = enabled.some((k) => o.test.test(k));
      if (on) ok++;
      return `<span class="chip ${on ? "is-on" : ""}"><span class="dot"></span>${escapeHtml(o.label)}</span>`;
    })
    .join("");
  el("opt-status-text").textContent =
    ok === stack.length
      ? tr(`All ${stack.length} optimizations active.`, `Wszystkie optymalizacje aktywne (${stack.length}).`)
      : tr(`${ok} of ${stack.length} active.`, `${ok} z ${stack.length} aktywnych.`);
}

function renderInstalledMods(): void {
  renderOptChips();
  el("installed-count").textContent = String(state.installedMods.length);
  const list = el("installed-mods");
  const filter = hub.installedFilter.trim().toLowerCase();
  const mods = filter
    ? state.installedMods.filter((m) => m.display_name.toLowerCase().includes(filter) || m.file_name.toLowerCase().includes(filter))
    : state.installedMods;
  if (mods.length === 0) {
    list.innerHTML = `<div class="empty">${escapeHtml(
      filter ? tr("No mods match the filter.", "Żaden mod nie pasuje do filtra.") : tr("No mods installed in this instance.", "Brak modów w tej instancji.")
    )}</div>`;
    return;
  }
  list.innerHTML = mods
    .map(
      (m) => `
    <div class="list-row">
      <div class="list-row-main">
        <strong>${escapeHtml(m.display_name)} ${m.is_magnetic_core ? `<span class="badge badge-core">${escapeHtml(tr("Core Client", "Rdzeń klienta"))}</span>` : ""}</strong>
        <span class="mono">${escapeHtml(m.file_name)} · ${(m.size_bytes / 1048576).toFixed(1)} MB</span>
      </div>
      ${
        m.is_magnetic_core
          ? ""
          : `<label class="switch"><input type="checkbox" data-toggle-mod="${escapeHtml(m.file_name)}" ${m.enabled ? "checked" : ""} /><span class="switch-track"></span></label>`
      }
      <button class="icon-btn icon-btn-sm is-danger" data-delete-mod="${escapeHtml(m.file_name)}" aria-label="Delete">
        <svg viewBox="0 0 12 12"><path d="m3 3 6 6M9 3 3 9" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg>
      </button>
    </div>`
    )
    .join("");
}

async function syncOptimization(): Promise<void> {
  const btn = el<HTMLButtonElement>("btn-sync-opt");
  btn.disabled = true;
  toast(tr("Optimization stack", "Pakiet optymalizacji"), tr("Syncing...", "Synchronizacja..."), "active", "opt-sync", 0);
  try {
    const rep = await invoke<SyncOptimizationReport>("sync_default_optimization_mods", { profileId: hubTarget()?.id ?? null });
    toast(
      tr("Optimization stack synced", "Pakiet optymalizacji zsynchronizowany"),
      tr(
        `Installed ${rep.installed.length}, up to date ${rep.skipped.length}.`,
        `Zainstalowano ${rep.installed.length}, aktualne ${rep.skipped.length}.`
      ),
      "done",
      "opt-sync"
    );
  } catch (err) {
    toast(tr("Sync failed", "Synchronizacja nieudana"), String(err), "error", "opt-sync");
  } finally {
    btn.disabled = false;
    await refreshInstalledMods();
  }
}

// ---------- Tabs C/D: Modrinth browser ----------
function browseIds(kind: BrowseKind) {
  return kind === "mod"
    ? { cats: "mod-cats", sort: "mods-sort", input: "mods-search-input", list: "mods-results-list", pager: "mods-pager" }
    : { cats: "pack-cats", sort: "packs-sort", input: "packs-search-input", list: "packs-results-list", pager: "packs-pager" };
}

function renderBrowseChrome(kind: BrowseKind): void {
  const b = hub.browse[kind];
  const ids = browseIds(kind);
  const cats = kind === "mod" ? MOD_CATEGORIES : PACK_CATEGORIES;
  el(ids.cats).innerHTML = cats
    .map((c) => `<button class="nav-btn ${b.category === c.id ? "is-active" : ""}" data-cat="${c.id}">${escapeHtml(tr(c.en, c.pl))}</button>`)
    .join("");
  el(ids.sort).innerHTML = SORTS.map(
    (s) => `<button class="seg-btn ${b.sort === s.id ? "is-active" : ""}" data-sort="${s.id}">${escapeHtml(tr(s.en, s.pl))}</button>`
  ).join("");
  if (kind === "mod") {
    const t = hubTarget();
    el("browse-target-name").textContent = t ? `${t.name} · ${t.mc_version}` : "—";
  }
}

function scheduleBrowse(kind: BrowseKind, delay = 300): void {
  window.clearTimeout(browseTimers[kind]);
  browseTimers[kind] = window.setTimeout(() => void runBrowse(kind), delay);
}

async function runBrowse(kind: BrowseKind): Promise<void> {
  const b = hub.browse[kind];
  const cat = (kind === "mod" ? MOD_CATEGORIES : PACK_CATEGORIES).find((c) => c.id === b.category) || MOD_CATEGORIES[0];
  const target = hubTarget();
  let gameVersions: string[] = [];
  if (kind === "mod" && !el<HTMLInputElement>("mods-all-versions").checked && target) gameVersions = [target.mc_version];
  if (kind === "modpack" && el<HTMLInputElement>("packs-magnetic-only").checked) gameVersions = ["26.1.2", "26.3"];

  const params = {
    query: [b.query.trim(), cat.hint].filter(Boolean).join(" "),
    mcVersion: null,
    loader: "fabric",
    projectType: kind,
    category: null,
    sort: b.sort,
    limit: PAGE_SIZE,
    offset: (b.page - 1) * PAGE_SIZE,
    categories: cat.cats,
    gameVersions,
  };
  const key = JSON.stringify(params);
  const seq = ++b.seq;
  b.loaded = true;

  const cached = hub.cache.get(key);
  if (cached) {
    b.hits = cached.hits;
    b.total = cached.total_hits;
    b.loading = false;
    renderBrowseResults(kind);
    return;
  }
  b.loading = true;
  renderBrowseResults(kind);
  try {
    const res = await invoke<ModrinthSearchResult>("search_modrinth", params);
    hub.cache.set(key, res);
    if (seq !== b.seq) return;
    b.hits = res.hits;
    b.total = res.total_hits;
  } catch (err) {
    if (seq !== b.seq) return;
    b.hits = [];
    b.total = 0;
    toast("Modrinth", String(err), "error", `browse-${kind}`);
  }
  b.loading = false;
  renderBrowseResults(kind);
}

function renderBrowseResults(kind: BrowseKind): void {
  const b = hub.browse[kind];
  const ids = browseIds(kind);
  const list = el(ids.list);
  const pager = el(ids.pager);
  if (b.loading) {
    list.innerHTML = '<div class="skeleton"></div>'.repeat(6);
    pager.innerHTML = "";
    return;
  }
  if (b.hits.length === 0) {
    list.innerHTML = `<div class="empty">${escapeHtml(tr("Nothing found. Try another category or turn on all versions.", "Nic nie znaleziono. Zmień kategorię lub włącz wszystkie wersje."))}</div>`;
    pager.innerHTML = "";
    return;
  }
  const target = hubTarget();
  list.innerHTML = b.hits
    .map((h) => {
      let action: string;
      if (kind === "mod") {
        const done = hub.installedProjects.has(`${target?.id}:${h.project_id}`);
        const busy = hub.installingProjects.has(h.project_id);
        action = `<button class="btn ${done ? "btn-ghost is-done" : "btn-primary"} btn-xs" data-install="${escapeHtml(h.project_id)}" ${busy || done ? "disabled" : ""}>${escapeHtml(
          done ? tr("Installed", "Zainstalowano") : busy ? tr("Installing...", "Instalowanie...") : tr("Install", "Instaluj")
        )}</button>`;
      } else {
        const busy = hub.packInstalling === h.project_id;
        action = `<button class="btn btn-primary btn-xs" data-install-pack="${escapeHtml(h.project_id)}" ${hub.packInstalling ? "disabled" : ""}>${escapeHtml(
          busy ? tr("Installing...", "Instalowanie...") : tr("Install Modpack", "Zainstaluj modpack")
        )}</button>`;
      }
      const versions = h.versions.filter((v) => /^\d/.test(v));
      const latest = versions.length ? versions[versions.length - 1] : "";
      return `
      <div class="list-row result-row">
        ${h.icon_url ? `<img src="${escapeHtml(h.icon_url)}" alt="" loading="lazy" decoding="async" />` : `<img alt="" />`}
        <div class="list-row-main">
          <strong>${escapeHtml(h.title)} <span class="muted">${escapeHtml(tr("by", "od"))} ${escapeHtml(h.author)}</span></strong>
          <span class="desc">${escapeHtml(h.description)}</span>
          <span class="result-stats">↓ ${formatDownloads(h.downloads)} · ♥ ${formatDownloads(h.follows)}${latest ? ` · MC ${escapeHtml(latest)}` : ""}</span>
        </div>
        ${action}
      </div>`;
    })
    .join("");
  list.scrollTop = 0;

  const pages = Math.max(1, Math.ceil(b.total / PAGE_SIZE));
  pager.innerHTML = `
    <button class="btn btn-ghost btn-xs" data-page="${b.page - 1}" ${b.page <= 1 ? "disabled" : ""}>‹ ${escapeHtml(tr("Prev", "Wstecz"))}</button>
    <span class="muted">${b.page} / ${pages}</span>
    <button class="btn btn-ghost btn-xs" data-page="${b.page + 1}" ${b.page >= pages ? "disabled" : ""}>${escapeHtml(tr("Next", "Dalej"))} ›</button>`;
}

function wireBrowser(kind: BrowseKind): void {
  const b = hub.browse[kind];
  const ids = browseIds(kind);
  el(ids.cats).addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-cat]");
    if (!btn) return;
    b.category = btn.dataset.cat || "all";
    b.page = 1;
    setSegActive(el(ids.cats), "cat", b.category);
    void runBrowse(kind);
  });
  el(ids.sort).addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-sort]");
    if (!btn) return;
    b.sort = btn.dataset.sort || "downloads";
    b.page = 1;
    setSegActive(el(ids.sort), "sort", b.sort);
    void runBrowse(kind);
  });
  el(ids.input).addEventListener("input", (e) => {
    b.query = (e.target as HTMLInputElement).value;
    b.page = 1;
    scheduleBrowse(kind);
  });
  el(ids.pager).addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-page]");
    if (!btn || btn.hasAttribute("disabled")) return;
    b.page = Math.max(1, Number(btn.dataset.page) || 1);
    void runBrowse(kind);
  });
}

async function installMod(projectId: string): Promise<void> {
  const target = hubTarget();
  if (!projectId || !target) return;
  const hit = hub.browse.mod.hits.find((h) => h.project_id === projectId);
  hub.installingProjects.add(projectId);
  renderBrowseResults("mod");
  try {
    await invoke<string>("install_modrinth_project", { profileId: target.id, projectId, projectType: "mod" });
    hub.installedProjects.add(`${target.id}:${projectId}`);
    toast(tr("Installed", "Zainstalowano"), `${hit?.title || projectId} → ${target.name}`);
  } catch (err) {
    toast(tr("Install failed", "Instalacja nieudana"), String(err), "error");
  } finally {
    hub.installingProjects.delete(projectId);
    renderBrowseResults("mod");
  }
}

function setPackProgress(title: string, detail: string, percent: number | null): void {
  el("pack-progress").classList.remove("is-hidden");
  el("pack-progress-title").textContent = title;
  el("pack-progress-detail").textContent = detail;
  el("pack-progress-pct").textContent = percent === null ? "" : `${Math.round(percent)}%`;
  el("pack-progress-fill").style.transform = `scaleX(${Math.max(0, Math.min(100, percent ?? 0)) / 100})`;
}

async function installModpack(projectId: string): Promise<void> {
  if (!projectId || hub.packInstalling) return;
  const hit = hub.browse.modpack.hits.find((h) => h.project_id === projectId);
  hub.packInstalling = projectId;
  renderBrowseResults("modpack");
  setPackProgress(hit?.title || projectId, tr("Resolving modpack...", "Rozwiązywanie modpacka..."), 0);
  try {
    const profile = await invoke<Profile>("install_modpack", {
      projectId,
      injectClient: el<HTMLInputElement>("packs-inject").checked,
    });
    state.config = await invoke<LauncherConfig>("get_config");
    hub.targetId = profile.id;
    setPackProgress(hit?.title || profile.name, tr("Installed — instance selected.", "Zainstalowano — instancja wybrana."), 100);
    toast(tr("Modpack installed", "Zainstalowano modpack"), profile.name);
    await refreshInstances();
    markBridgeSynced();
    window.setTimeout(() => el("pack-progress").classList.add("is-hidden"), 2500);
  } catch (err) {
    setPackProgress(hit?.title || projectId, String(err), null);
    toast(tr("Modpack install failed", "Instalacja modpacka nieudana"), String(err), "error");
  } finally {
    hub.packInstalling = "";
    renderBrowseResults("modpack");
  }
}

function wireHub(): void {
  wireTabs(el("overlay-versions"), "hub-tabs", "hubtab", "hubpane", (tab) => {
    hub.tab = tab as HubTab;
    renderHubTab();
  });
  el("hub-active-badge").addEventListener("click", () => switchHubTab("instances"));

  // Instances
  el("instance-grid").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-act]");
    const card = btn?.closest<HTMLElement>(".inst-card");
    if (btn && card) void handleInstanceAction(btn.dataset.act || "", card.dataset.pid || "", btn);
  });
  el("renderer-seg").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-renderer]");
    if (btn) void setRenderer(btn.dataset.renderer === "vulkan" ? "vulkan" : "opengl");
  });
  el("btn-open-profile-folder").addEventListener("click", () => {
    void invoke("open_profile_folder", { profileId: state.config.active_profile_id }).catch((err) =>
      toast(tr("Could not open folder", "Nie udało się otworzyć folderu"), String(err), "error")
    );
  });

  // New instance
  el("btn-new-instance").addEventListener("click", () => showNewInstance(true));
  el("btn-new-instance-back").addEventListener("click", () => showNewInstance(false));
  el("btn-ni-cancel").addEventListener("click", () => showNewInstance(false));
  el("btn-ni-create").addEventListener("click", () => void createInstance());
  el("ni-name").addEventListener("input", () => {
    if (!hub.niIcon.startsWith("preset:")) return;
    renderIconPicker();
  });
  el("ni-name").addEventListener("keydown", (e) => {
    if (e.key === "Enter") void createInstance();
  });
  el("ni-icon-presets").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-icon]");
    if (!btn) return;
    hub.niIcon = btn.dataset.icon || "preset:cube";
    renderIconPicker();
  });
  el("ni-version-seg").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-niversion]");
    if (!btn) return;
    hub.niVersion = btn.dataset.niversion || "26.1.2";
    setSegActive(el("ni-version-seg"), "niversion", hub.niVersion);
  });
  const iconInput = el<HTMLInputElement>("ni-icon-file");
  el("btn-ni-icon-upload").addEventListener("click", () => iconInput.click());
  iconInput.addEventListener("change", async () => {
    const file = iconInput.files?.[0];
    iconInput.value = "";
    if (!file) return;
    try {
      hub.niIcon = await imageFileToIcon(file);
      renderIconPicker();
    } catch (err) {
      toast(tr("Invalid image", "Nieprawidłowy obraz"), String(err), "error");
    }
  });

  // Installed mods
  el("installed-search").addEventListener("input", (e) => {
    hub.installedFilter = (e.target as HTMLInputElement).value;
    renderInstalledMods();
  });
  el("btn-open-mods-folder").addEventListener("click", () => {
    void invoke("open_mods_folder", { profileId: hubTarget()?.id ?? null }).catch((err) =>
      toast(tr("Could not open folder", "Nie udało się otworzyć folderu"), String(err), "error")
    );
  });
  el("btn-sync-opt").addEventListener("click", () => void syncOptimization());
  el("installed-mods").addEventListener("change", async (e) => {
    const input = (e.target as HTMLElement).closest<HTMLInputElement>("[data-toggle-mod]");
    if (!input) return;
    try {
      state.installedMods = await invoke<InstalledMod[]>("toggle_mod_jar", {
        profileId: hubTarget()?.id ?? null,
        fileName: input.dataset.toggleMod,
        enabled: input.checked,
      });
    } catch (err) {
      toast(tr("Could not toggle mod", "Nie udało się przełączyć moda"), String(err), "error");
    }
    renderInstalledMods();
  });
  el("installed-mods").addEventListener("click", async (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-delete-mod]");
    if (!btn || !confirmClick(btn)) return;
    try {
      state.installedMods = await invoke<InstalledMod[]>("delete_installed_mod", {
        profileId: hubTarget()?.id ?? null,
        fileName: btn.dataset.deleteMod,
      });
    } catch (err) {
      toast(tr("Could not delete mod", "Nie udało się usunąć moda"), String(err), "error");
    }
    renderInstalledMods();
  });

  // Browsers
  wireBrowser("mod");
  wireBrowser("modpack");
  el("mods-all-versions").addEventListener("change", () => {
    hub.browse.mod.page = 1;
    void runBrowse("mod");
  });
  el("packs-magnetic-only").addEventListener("change", () => {
    hub.browse.modpack.page = 1;
    void runBrowse("modpack");
  });
  el("mods-results-list").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-install]");
    if (btn) void installMod(btn.dataset.install || "");
  });
  el("packs-results-list").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-install-pack]");
    if (btn) void installModpack(btn.dataset.installPack || "");
  });
}

// ==================== COSMETICS ====================
let thumbObserver: IntersectionObserver | null = null;
const pendingThumbs = new Map<string, CosmeticaCatalogItem>();
let cosmeticsSearchTimer = 0;

async function saveCosmetics(): Promise<void> {
  try {
    state.cosmetics = await invoke<SelectedCosmetics>("save_cosmetics", { cosmetics: state.cosmetics });
    markBridgeSynced();
  } catch (err) {
    toast(tr("Could not save cosmetics", "Nie udało się zapisać kosmetyków"), String(err), "error");
  }
}

function updateEquippedUi(): void {
  el("cosmetics-grid")
    .querySelectorAll<HTMLElement>(".cos-card")
    .forEach((card) => card.classList.toggle("is-equipped", card.dataset.cid === state.cosmetics.cape));
}

function renderCosmetics(): void {
  const local = state.capeSource === "local";
  el("cape-search-row").classList.toggle("is-hidden", local);
  el("cape-import-row").classList.toggle("is-hidden", !local);

  const cards: Array<{ id: string; name: string; thumb: string | null; raw: CosmeticaCatalogItem | null }> = [];
  if (local) {
    for (const c of state.customCapes) cards.push({ id: c.id, name: c.name, thumb: c.data_url, raw: null });
  } else {
    const source =
      state.cosmeticaResults.length > 0 ? state.cosmeticaResults : state.cosmeticaCatalog.filter((c) => c.category === "cape");
    const seen = new Set<string>();
    for (const item of source) {
      if (seen.has(item.id)) continue;
      seen.add(item.id);
      cards.push({ id: item.id, name: item.name, thumb: skinStage.getCachedAssets(item.id)?.thumbnailDataUrl ?? null, raw: item });
    }
  }

  thumbObserver?.disconnect();
  pendingThumbs.clear();

  const grid = el("cosmetics-grid");
  if (cards.length === 0) {
    grid.innerHTML = `<div class="empty" style="grid-column:1/-1">${escapeHtml(
      local
        ? tr("No imported capes yet. Import a 64×32 cape PNG.", "Brak zaimportowanych peleryn. Zaimportuj plik PNG 64×32.")
        : tr("No capes found.", "Nie znaleziono peleryn.")
    )}</div>`;
    return;
  }

  const check = `<span class="cos-check"><svg viewBox="0 0 12 12"><path d="m2.5 6.2 2.3 2.3 4.7-5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg></span>`;
  const hasMore = !local && state.cosmeticaResults.length > 0 && state.cosmeticaPage < state.cosmeticaPages;
  grid.innerHTML =
    cards
      .map((c) => {
        if (!c.thumb && c.raw && (c.raw.thumbnailUrl || c.raw.textureUrl)) pendingThumbs.set(c.id, c.raw);
        return `
      <button class="cos-card ${state.cosmetics.cape === c.id ? "is-equipped" : ""}" data-cid="${escapeHtml(c.id)}">
        <span class="cos-swatch" data-swatch-id="${escapeHtml(c.id)}">${
          c.thumb ? `<img src="${escapeHtml(c.thumb)}" alt="" loading="lazy" decoding="async" />` : ""
        }</span>
        <span class="cos-name">${escapeHtml(c.name)}</span>
        ${check}
      </button>`;
      })
      .join("") +
    (hasMore ? `<button class="btn btn-ghost btn-xs load-more">${escapeHtml(tr("Load more", "Załaduj więcej"))}</button>` : "");

  if (pendingThumbs.size === 0) return;
  const observer = new IntersectionObserver(
    (entries, obs) => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue;
        const sw = entry.target as HTMLElement;
        obs.unobserve(sw);
        const raw = pendingThumbs.get(sw.dataset.swatchId || "");
        if (!raw) continue;
        pendingThumbs.delete(raw.id);
        void skinStage.fetchItemAssets(raw).then((assets) => {
          if (!assets?.thumbnailDataUrl || !sw.isConnected || sw.childElementCount > 0) return;
          const img = document.createElement("img");
          img.alt = "";
          img.decoding = "async";
          img.src = assets.thumbnailDataUrl;
          sw.appendChild(img);
        });
      }
    },
    { root: grid, rootMargin: "200px 0px" }
  );
  thumbObserver = observer;
  grid.querySelectorAll<HTMLElement>(".cos-swatch").forEach((sw) => {
    if (pendingThumbs.has(sw.dataset.swatchId || "")) observer.observe(sw);
  });
}

async function searchCosmetica(page: number): Promise<void> {
  const query = state.cosmeticsSearch.trim();
  if (!query && page <= 1) {
    state.cosmeticaResults = [];
    renderCosmetics();
    return;
  }
  try {
    const res = await invoke<CosmeticaSearchResult>("cosmetica_search", { query, category: "cape", page, pageSize: 24 });
    state.cosmeticaPage = res.page;
    state.cosmeticaPages = res.estimated_pages;
    state.cosmeticaResults = page <= 1 ? res.items : [...state.cosmeticaResults, ...res.items];
    const merged = new Map<string, CosmeticaCatalogItem>();
    for (const i of state.cosmeticaCatalog) merged.set(i.id, i);
    for (const i of res.items) merged.set(i.id, i);
    state.cosmeticaCatalog = Array.from(merged.values());
    skinStage.setCosmeticaCatalog(state.cosmeticaCatalog);
    renderCosmetics();
  } catch (err) {
    toast("Cosmetica", String(err), "error");
  }
}

async function equipCape(id: string | null): Promise<void> {
  state.cosmetics.cape = id;
  updateEquippedUi();
  skinStage.applyCosmetics(state.cosmetics);
  await saveCosmetics();
  updateEquippedUi();
}

async function importCape(file: File): Promise<void> {
  try {
    const dataUrl = await readFileAsDataUrl(file);
    const img = await loadImage(dataUrl);
    if (img.width < 64 || img.width !== img.height * 2) {
      throw new Error(tr("Cape must be a 64×32 (or larger 2:1) PNG.", "Peleryna musi być plikiem PNG 64×32 (lub większym 2:1)."));
    }
    const before = new Set(state.customCapes.map((c) => c.id));
    state.customCapes = await invoke<CustomCapeInfo[]>("import_custom_cape", { fileName: file.name, dataBase64: dataUrl });
    skinStage.setCustomCapes(state.customCapes);
    const added = state.customCapes.find((c) => !before.has(c.id));
    renderCosmetics();
    if (added) await equipCape(added.id);
    toast(tr("Cape imported", "Zaimportowano pelerynę"), added?.name || file.name);
  } catch (err) {
    toast(tr("Import failed", "Import nieudany"), err instanceof Error ? err.message : String(err), "error");
  }
}

function renderSkinPane(): void {
  setSegActive(el("skin-model-seg"), "skinmodel", state.cosmetics.skin_model === "slim" ? "slim" : "classic");
  const uploaded = Boolean(state.cosmetics.skin_url && state.cosmetics.skin_url.startsWith("data:image/"));
  el<HTMLButtonElement>("btn-reset-skin").disabled = !uploaded;
  el("skin-source-note").textContent = uploaded
    ? tr("Using an uploaded skin (launcher preview).", "Używany jest wgrany skin (podgląd w launcherze).")
    : tr("Using your account skin.", "Używany jest skin z konta.");
}

async function uploadSkin(file: File): Promise<void> {
  try {
    const dataUrl = await readFileAsDataUrl(file);
    const img = await loadImage(dataUrl);
    if (img.width !== 64 || (img.height !== 64 && img.height !== 32)) {
      throw new Error(tr("Skin must be a 64×64 or 64×32 PNG.", "Skin musi być plikiem PNG 64×64 lub 64×32."));
    }
    state.cosmetics.skin_url = dataUrl;
    await saveCosmetics();
    applyCurrentSkin();
    renderSkinPane();
  } catch (err) {
    toast(tr("Upload failed", "Wgrywanie nieudane"), err instanceof Error ? err.message : String(err), "error");
  }
}

// ==================== SETTINGS ====================
let configSaveTimer = 0;

function scheduleConfigSave(delay: number): void {
  window.clearTimeout(configSaveTimer);
  configSaveTimer = window.setTimeout(() => void saveConfig(), delay);
}

async function saveConfig(): Promise<void> {
  try {
    state.config = await invoke<LauncherConfig>("save_config", { config: state.config });
  } catch (err) {
    toast(tr("Could not save settings", "Nie udało się zapisać ustawień"), String(err), "error");
  }
}

function renderRam(): void {
  const slider = el<HTMLInputElement>("set-max-ram");
  const mem = state.memory;
  const total = mem?.total_mb || 16384;
  const max = Math.max(2048, Math.floor((total - 1024) / 256) * 256);
  slider.max = String(max);
  slider.value = String(Math.min(max, Math.max(1024, state.config.max_ram_mb)));
  setRangeFill(slider);
  el("val-max-ram").textContent = slider.value;
  el("ram-total").textContent = formatGb(max);

  const rec = el("ram-recommended");
  if (mem) {
    const recMb = Math.min(max, mem.recommended_max_mb);
    const pct = ((recMb - 1024) / Math.max(1, max - 1024)) * 100;
    rec.style.setProperty("--rec", `${Math.max(8, Math.min(92, pct))}%`);
    rec.textContent = `▲ ${tr("recommended", "zalecane")} ${formatGb(recMb)}`;
    el("ram-system-note").textContent = tr(
      `System: ${formatGb(mem.total_mb)} total · ${formatGb(mem.available_mb)} free`,
      `System: ${formatGb(mem.total_mb)} łącznie · ${formatGb(mem.available_mb)} wolne`
    );
  } else {
    rec.textContent = "";
    el("ram-system-note").textContent = "";
  }
}

function renderJava(): void {
  const path = state.config.java_path || "";
  el<HTMLInputElement>("set-java-path").value = path;
  const options: DropdownOption[] = state.javaInstalls.map((j) => ({
    value: j.path,
    label: `Java ${j.major_version ?? "?"} · ${j.vendor || j.version}${j.is_recommended ? " ★" : ""}`,
    sub: j.path,
  }));
  renderCustomDropdown(
    el("java-install-dropdown"),
    options,
    path,
    (val) => {
      state.config.java_path = val;
      renderJava();
      void saveConfig();
    },
    options.length ? tr("Custom path", "Własna ścieżka") : tr("No Java installations found", "Nie znaleziono instalacji Javy")
  );
  const found = state.javaInstalls.find((j) => j.path === path);
  const status = el("java-status");
  if (found?.major_version) {
    status.textContent =
      found.major_version >= 25 ? `Java ${found.major_version} ✓` : `Java ${found.major_version} · ${tr("needs 25", "wymagana 25")}`;
  } else {
    status.textContent = path && path !== "java" ? tr("Custom", "Własna") : tr("Auto", "Automatycznie");
  }
}

async function detectJava(): Promise<void> {
  const btn = el<HTMLButtonElement>("btn-detect-java");
  btn.disabled = true;
  try {
    state.javaInstalls = await invoke<JavaInstallation[]>("detect_java_installations");
    renderJava();
  } catch (err) {
    toast("Java", String(err), "error");
  } finally {
    btn.disabled = false;
  }
}

function populateSettings(): void {
  setSegActive(el("launcher-lang-bar"), "lang", isPolish() ? "pl_PL" : "en_US");
  setSegActive(el("close-on-launch-seg"), "closeonlaunch", String(Boolean(state.config.close_on_launch)));
  renderThemeSwatches();
  renderRam();
  renderJava();
  el<HTMLTextAreaElement>("set-jvm-args").value = state.config.jvm_args || "";
  el<HTMLInputElement>("set-ms-client-id").value = state.config.ms_client_id || "";
}

function applyLauncherLanguage(lang?: string | null): void {
  state.config.ui_language = setUiLanguage(lang);
  applyStaticDomTranslations();
  setLaunchStatus(lastLaunchStatus);
  renderAccounts();
  renderActiveVersionLabel();
  populateSettings();
  renderBridgeStatus(el("bridge-status").dataset.state !== "error");
  if (openOverlayId === "versions") {
    renderActiveVersionLabel();
    renderHubTab();
    renderInstalledMods();
  }
  if (openOverlayId === "cosmetics") {
    renderCosmetics();
    renderSkinPane();
  }
}

// ==================== WIRING ====================
function wireUi(): void {
  // Global: dismiss popovers / dropdowns; Esc closes the top-most layer
  document.addEventListener("click", (e) => {
    closeDropdowns();
    if (!(e.target as HTMLElement).closest(".account-anchor")) closeAccountPopover();
  });
  document.addEventListener("keydown", (e) => {
    if (e.key !== "Escape") return;
    if (document.querySelector(".account-anchor.is-open")) closeAccountPopover();
    else if (openOverlayId) closeOverlay();
  });
  document.querySelectorAll<HTMLElement>("[data-close-overlay]").forEach((b) => b.addEventListener("click", () => closeOverlay()));
  window.addEventListener("resize", () => skinStage.updatePositionFromSlot());

  // Home
  el("btn-open-settings").addEventListener("click", () => openOverlay("settings"));
  el("btn-open-versions").addEventListener("click", () => openOverlay("versions"));
  el("btn-open-cosmetics").addEventListener("click", () => openOverlay("cosmetics"));
  el("btn-account-pill").addEventListener("click", (e) => {
    e.stopPropagation();
    toggleAccountPopover();
  });
  const playBtn = el<HTMLButtonElement>("btn-play");
  playBtn.addEventListener("click", () => void launchGame());
  playBtn.addEventListener("pointermove", (e) => {
    const r = playBtn.getBoundingClientRect();
    playBtn.style.setProperty("--mx", `${e.clientX - r.left}px`);
    playBtn.style.setProperty("--my", `${e.clientY - r.top}px`);
  });
  el("skin-anim-toggle").addEventListener("click", () => {
    el("skin-anim-toggle").classList.toggle("is-on", skinStage.toggleWalking());
  });
  el("skin-reset-cam").addEventListener("click", () => skinStage.resetCamera());

  // Accounts
  wireTabs(el("account-popover"), "acc-add-tabs", "acctab", "accpane");
  el("account-list").addEventListener("click", async (e) => {
    const target = e.target as HTMLElement;
    const remove = target.closest<HTMLElement>("[data-remove-aid]");
    try {
      if (remove) {
        state.accounts = await invoke<MinecraftAccount[]>("remove_account", { accountId: remove.dataset.removeAid });
      } else {
        const row = target.closest<HTMLElement>(".account-row");
        if (!row || row.classList.contains("is-active")) return;
        state.accounts = await invoke<MinecraftAccount[]>("set_active_account", { accountId: row.dataset.aid });
      }
      await syncModelToAccount();
      renderAccounts();
      markBridgeSynced();
    } catch (err) {
      toast(tr("Account error", "Błąd konta"), String(err), "error");
    }
  });
  el("btn-ms-login").addEventListener("click", () => void startMicrosoftLogin());
  el("btn-ms-copy").addEventListener("click", () => {
    void navigator.clipboard
      .writeText(el("ms-user-code").textContent || "")
      .then(() => toast(tr("Code copied", "Skopiowano kod")))
      .catch(() => {});
  });
  el("btn-ms-open-url").addEventListener("click", () => {
    if (state.msVerifyUrl) void openUrl(state.msVerifyUrl);
  });
  el("btn-add-offline").addEventListener("click", () => void addOfflineAccount());
  el("offline-username-input").addEventListener("keydown", (e) => {
    if (e.key === "Enter") void addOfflineAccount();
  });

  // Cosmetics
  wireTabs(el("overlay-cosmetics"), "cos-tabs", "costab", "cospane", (tab) => {
    if (tab === "skin") renderSkinPane();
  });
  el("cape-source-tabs").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-capesrc]");
    if (!btn) return;
    state.capeSource = btn.dataset.capesrc === "local" ? "local" : "cosmetica";
    setSegActive(el("cape-source-tabs"), "capesrc", state.capeSource);
    renderCosmetics();
  });
  el("cosmetics-search-input").addEventListener("input", (e) => {
    state.cosmeticsSearch = (e.target as HTMLInputElement).value;
    window.clearTimeout(cosmeticsSearchTimer);
    cosmeticsSearchTimer = window.setTimeout(() => void searchCosmetica(1), 350);
  });
  el("cosmetics-grid").addEventListener("click", (e) => {
    const target = e.target as HTMLElement;
    if (target.closest(".load-more")) {
      void searchCosmetica(state.cosmeticaPage + 1);
      return;
    }
    const card = target.closest<HTMLElement>(".cos-card");
    if (!card) return;
    const cid = card.dataset.cid || null;
    void equipCape(state.cosmetics.cape === cid ? null : cid);
  });
  el("btn-cosmetics-unequip").addEventListener("click", () => void equipCape(null));
  const capeInput = el<HTMLInputElement>("cape-file-input");
  el("btn-import-cape").addEventListener("click", () => capeInput.click());
  capeInput.addEventListener("change", () => {
    const file = capeInput.files?.[0];
    capeInput.value = "";
    if (file) void importCape(file);
  });
  el("skin-model-seg").addEventListener("click", async (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-skinmodel]");
    if (!btn) return;
    state.cosmetics.skin_model = btn.dataset.skinmodel === "slim" ? "slim" : "classic";
    renderSkinPane();
    applyCurrentSkin();
    await saveCosmetics();
  });
  const skinInput = el<HTMLInputElement>("skin-file-input");
  el("btn-upload-skin").addEventListener("click", () => skinInput.click());
  skinInput.addEventListener("change", () => {
    const file = skinInput.files?.[0];
    skinInput.value = "";
    if (file) void uploadSkin(file);
  });
  el("btn-reset-skin").addEventListener("click", async () => {
    state.cosmetics.skin_url = null;
    const acc = getActiveAccount();
    if (acc) state.cosmetics.skin_model = acc.slim ? "slim" : "classic";
    await saveCosmetics();
    applyCurrentSkin();
    renderSkinPane();
  });

  // Instances / mods / modpacks hub
  wireHub();

  // Settings
  wireTabs(el("overlay-settings"), "settings-tabs", "settab", "setpane", (tab) => {
    if (tab === "sync") void refreshBridgeStatus();
  });
  el("launcher-lang-bar").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-lang]");
    if (!btn) return;
    applyLauncherLanguage(btn.dataset.lang);
    void saveConfig();
  });
  el("close-on-launch-seg").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-closeonlaunch]");
    if (!btn) return;
    state.config.close_on_launch = btn.dataset.closeonlaunch === "true";
    setSegActive(el("close-on-launch-seg"), "closeonlaunch", String(state.config.close_on_launch));
    void saveConfig();
  });
  el("theme-swatches").addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest<HTMLElement>("[data-theme-id]");
    const preset = THEME_PRESETS.find((t) => t.id === btn?.dataset.themeId);
    if (!preset) return;
    applyThemeToCss({ ...state.uiTheme, theme_id: preset.id, accent_color: preset.accent });
    void persistUiTheme();
  });
  const ram = el<HTMLInputElement>("set-max-ram");
  ram.addEventListener("input", () => {
    setRangeFill(ram);
    el("val-max-ram").textContent = ram.value;
  });
  ram.addEventListener("change", () => {
    const max = Number(ram.value);
    state.config.max_ram_mb = max;
    state.config.min_ram_mb = Math.min(state.config.min_ram_mb || 2048, Math.max(1024, Math.floor(max / 2)));
    void saveConfig();
  });
  el<HTMLInputElement>("set-java-path").addEventListener("change", (e) => {
    state.config.java_path = (e.target as HTMLInputElement).value.trim() || "java";
    renderJava();
    void saveConfig();
  });
  el("btn-browse-java").addEventListener("click", async () => {
    try {
      const picked = await invoke<string | null>("browse_java_binary");
      if (!picked) return;
      state.config.java_path = picked;
      renderJava();
      await saveConfig();
    } catch (err) {
      toast(tr("File picker unavailable", "Okno wyboru pliku niedostępne"), String(err), "error");
    }
  });
  el("btn-detect-java").addEventListener("click", () => void detectJava());
  el<HTMLTextAreaElement>("set-jvm-args").addEventListener("input", (e) => {
    state.config.jvm_args = (e.target as HTMLTextAreaElement).value;
    scheduleConfigSave(600);
  });
  const blur = el<HTMLInputElement>("set-blur-strength");
  blur.addEventListener("input", () => applyThemeToCss({ ...state.uiTheme, blur_strength: Number(blur.value) }));
  blur.addEventListener("change", () => void persistUiTheme());
  el<HTMLInputElement>("set-dark-glass").addEventListener("change", (e) => {
    applyThemeToCss({ ...state.uiTheme, dark_glass: (e.target as HTMLInputElement).checked });
    void persistUiTheme();
  });
  el<HTMLInputElement>("set-ms-client-id").addEventListener("change", (e) => {
    state.config.ms_client_id = (e.target as HTMLInputElement).value.trim() || null;
    void saveConfig();
  });
  el("btn-clear-console").addEventListener("click", () => {
    el("game-console-output").textContent = "";
  });
}

// ==================== LIVE EVENTS ====================
async function wireEvents(): Promise<void> {
  await listen<BridgeState>("bridge://state-changed", (ev) => {
    const b = ev.payload;
    state.bridgeLastSync = Date.now();
    if (b.ui_theme) applyThemeToCss(b.ui_theme);
    if (b.cosmetics) {
      state.cosmetics = { ...state.cosmetics, ...b.cosmetics };
      skinStage.applyCosmetics(state.cosmetics);
      if (openOverlayId === "cosmetics") updateEquippedUi();
    }
    renderBridgeStatus(true);
  });

  await listen<DownloadProgress>("download-progress", (ev) => {
    const p = ev.payload;
    if (p.stage === "modpack" && hub.packInstalling) {
      setPackProgress(el("pack-progress-title").textContent || "", p.message, p.percent);
      return;
    }
    if (lastLaunchStatus.kind !== "running") {
      setLaunchStatus({ kind: "stage", stage: p.stage, percent: p.percent }, p.message);
    }
    toast(
      downloadStageLabel(p.stage) ?? `${tr("Downloading", "Pobieranie")}: ${p.stage}`,
      p.message,
      p.percent >= 100 ? "done" : "active",
      `dl-${p.stage}`,
      p.percent
    );
  });

  const consoleOut = el("game-console-output");
  await listen<string>("game-log", (ev) => {
    let text = (consoleOut.textContent || "") + `${ev.payload}\n`;
    // Keep the log bounded so a long session doesn't bloat the DOM
    if (text.length > 200_000) text = text.slice(-150_000);
    consoleOut.textContent = text;
    consoleOut.scrollTop = consoleOut.scrollHeight;
  });

  await listen<GameStatusEvent>("game-status", (ev) => {
    const s = ev.payload;
    if (s.status === "preparing") setLaunchStatus({ kind: "launching" }, s.message);
    else if (s.status === "running") setLaunchStatus({ kind: "running" }, s.message);
    else if (s.status === "exited") setLaunchStatus({ kind: "exited", code: s.exit_code ?? null }, s.message);
    else if (s.status === "error") {
      setLaunchStatus({ kind: "error", detail: s.message }, s.message);
      toast(tr("Launch error", "Błąd uruchamiania"), s.message, "error");
    }
    if (s.status === "preparing" || s.status === "running") panoramaBg.setGameRunning(true);
    if (s.status === "exited" || s.status === "error") {
      panoramaBg.setGameRunning(false);
      state.isLaunching = false;
    }
  });
}

/**
 * Live accent sync safety net: the Rust watcher emits bridge://state-changed on bridge.json writes,
 * but some filesystems (atomic renames, network homes) can miss inotify events.
 */
function startAccentFallbackPoll(): void {
  window.setInterval(() => {
    if (document.hidden) return;
    void invoke<BridgeState>("get_bridge_state")
      .then((b) => {
        if (b?.ui_theme && normalizeAccentHex(b.ui_theme.accent_color) !== lastAppliedAccent) applyThemeToCss(b.ui_theme);
      })
      .catch(() => {});
  }, 3000);
}

// ==================== BOOTSTRAP ====================
async function bootstrap(): Promise<void> {
  skinStage = new SkinStageController(el("skin-stage"), el<HTMLCanvasElement>("skin-canvas"));
  panoramaBg = new PanoramaBackgroundController(el<HTMLCanvasElement>("panorama-canvas"));
  setupTooltips();
  wireUi();
  await wireEvents();

  const [cfg, profiles, javaList, accounts, cosmetics, customCapes, catalog, bridge, memory] = await Promise.all([
    invoke<LauncherConfig>("get_config"),
    invoke<Profile[]>("get_profiles"),
    invoke<JavaInstallation[]>("detect_java_installations").catch(() => [] as JavaInstallation[]),
    invoke<MinecraftAccount[]>("get_accounts"),
    invoke<SelectedCosmetics>("get_cosmetics"),
    invoke<CustomCapeInfo[]>("list_custom_capes").catch(() => [] as CustomCapeInfo[]),
    invoke<CosmeticaCatalogItem[]>("cosmetica_get_catalog").catch(() => [] as CosmeticaCatalogItem[]),
    invoke<BridgeState>("get_bridge_state").catch(() => null),
    invoke<SystemMemoryInfo>("get_system_memory").catch(() => null),
  ]);

  state.config = cfg;
  state.profiles = profiles;
  state.javaInstalls = javaList;
  state.accounts = accounts;
  state.cosmetics = cosmetics;
  state.customCapes = customCapes;
  state.cosmeticaCatalog = catalog;
  state.memory = memory;
  skinStage.setCustomCapes(customCapes);
  skinStage.setCosmeticaCatalog(catalog);
  if (bridge?.ui_theme) applyThemeToCss(bridge.ui_theme);
  if (bridge) state.bridgeLastSync = Date.now();
  startAccentFallbackPoll();

  applyLauncherLanguage(cfg.ui_language || "en_US");
  skinStage.applyCosmetics(state.cosmetics);
  skinStage.syncToSlot(el("home-skin-slot"));
}

window.addEventListener("DOMContentLoaded", () => {
  void bootstrap().catch((err) => toast(tr("Startup error", "Błąd startu launchera"), String(err), "error"));
});
