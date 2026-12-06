export type UiLanguage = "en_US" | "pl_PL";

let currentLanguage: UiLanguage = "en_US";

export function normalizeLanguage(raw?: string | null): UiLanguage {
  if (raw && (raw.toLowerCase() === "pl_pl" || raw.toLowerCase() === "pl")) {
    return "pl_PL";
  }
  return "en_US";
}

export function getUiLanguage(): UiLanguage {
  return currentLanguage;
}

export function isPolish(): boolean {
  return currentLanguage === "pl_PL";
}

export function setUiLanguage(lang?: string | null): UiLanguage {
  currentLanguage = normalizeLanguage(lang);
  return currentLanguage;
}

export function tr(en: string, pl: string): string {
  return currentLanguage === "pl_PL" ? pl : en;
}

const STATIC_DICTIONARY: Record<string, { en: string; pl: string }> = {
  "skin.walkTitle": { en: "Toggle walking animation", pl: "Przełącz animację chodzenia" },
  "skin.resetTitle": { en: "Reset camera", pl: "Resetuj kamerę" },

  "home.settingsTip": { en: "Settings", pl: "Ustawienia" },
  "home.accountTip": { en: "Switch account", pl: "Zmień konto" },
  "home.cosmetics": { en: "Cosmetics", pl: "Kosmetyki" },
  "home.versions": { en: "Version", pl: "Wersja" },
  "home.versionsTip": { en: "Instances, mods & modpacks", pl: "Instancje, mody i modpacki" },
  "home.play": { en: "Play", pl: "Graj" },

  "acc.title": { en: "Accounts", pl: "Konta" },
  "acc.microsoft": { en: "Microsoft", pl: "Microsoft" },
  "acc.offline": { en: "Offline", pl: "Offline" },
  "acc.msLogin": { en: "Sign in with Microsoft", pl: "Zaloguj przez Microsoft" },
  "acc.copy": { en: "Copy", pl: "Kopiuj" },
  "acc.openLink": { en: "Open link", pl: "Otwórz link" },
  "acc.offlinePlaceholder": { en: "Username", pl: "Nazwa gracza" },
  "acc.add": { en: "Add", pl: "Dodaj" },

  "cos.title": { en: "Cosmetics", pl: "Kosmetyki" },
  "cos.capes": { en: "Capes", pl: "Peleryny" },
  "cos.skinModel": { en: "Skin Model", pl: "Model skina" },
  "cos.myCapes": { en: "My Capes", pl: "Moje peleryny" },
  "cos.unequip": { en: "Unequip", pl: "Zdejmij" },
  "cos.searchPlaceholder": { en: "Search Cosmetica capes...", pl: "Szukaj peleryn Cosmetica..." },
  "cos.importCape": { en: "Import cape (.png)", pl: "Importuj pelerynę (.png)" },
  "cos.armModel": { en: "Arm model", pl: "Model rąk" },
  "cos.classic": { en: "Classic", pl: "Klasyczny" },
  "cos.slim": { en: "Slim", pl: "Smukły" },
  "cos.skinFile": { en: "Skin", pl: "Skin" },
  "cos.uploadSkin": { en: "Upload skin (.png)", pl: "Wgraj skina (.png)" },
  "cos.resetSkin": { en: "Reset", pl: "Resetuj" },

  "ver.renderer": { en: "Renderer", pl: "Renderer" },
  "ver.openFolder": { en: "Open game folder", pl: "Otwórz folder gry" },
  "ver.optTitle": { en: "Optimization stack", pl: "Pakiet optymalizacji" },
  "ver.installed": { en: "Installed mods", pl: "Zainstalowane mody" },
  "ver.modrinthPlaceholder": {
    en: "Search Modrinth (zoom, waypoints, shaders...)",
    pl: "Szukaj na Modrinth (zoom, waypointy, shadery...)",
  },

  "hub.title": { en: "Instances", pl: "Instancje" },
  "hub.tabInstances": { en: "Instances", pl: "Instancje" },
  "hub.tabInstalled": { en: "Installed Mods", pl: "Zainstalowane mody" },
  "hub.tabBrowse": { en: "Browse Mods", pl: "Przeglądaj mody" },
  "hub.tabModpacks": { en: "Modpacks", pl: "Modpacki" },
  "hub.activeTip": { en: "Active instance", pl: "Aktywna instancja" },
  "hub.newInstance": { en: "+ New Instance", pl: "+ Nowa instancja" },
  "hub.newInstanceTitle": { en: "New instance", pl: "Nowa instancja" },
  "hub.back": { en: "← Back", pl: "← Wróć" },
  "hub.cancel": { en: "Cancel", pl: "Anuluj" },
  "hub.create": { en: "Create instance", pl: "Utwórz instancję" },
  "hub.instName": { en: "Instance name", pl: "Nazwa instancji" },
  "hub.instNamePlaceholder": { en: "My PvP setup", pl: "Mój zestaw PvP" },
  "hub.instIcon": { en: "Icon", pl: "Ikona" },
  "hub.iconUpload": { en: "Image…", pl: "Obraz…" },
  "hub.instVersion": { en: "Minecraft version", pl: "Wersja Minecrafta" },
  "hub.injectClient": { en: "Inject Magnetic Client", pl: "Wstrzyknij Magnetic Client" },
  "hub.injectClientDesc": { en: "Copies the bundled Magnetic jar into the instance.", pl: "Kopiuje wbudowany plik Magnetic do instancji." },
  "hub.installOpt": { en: "Install curated optimization stack", pl: "Zainstaluj pakiet optymalizacji" },
  "hub.installOptDesc": { en: "Sodium, Iris, Lithium, FerriteCore, ImmediatelyFast, EntityCulling and more.", pl: "Sodium, Iris, Lithium, FerriteCore, ImmediatelyFast, EntityCulling i inne." },
  "hub.filterMods": { en: "Filter installed mods...", pl: "Filtruj zainstalowane mody..." },
  "hub.openMods": { en: "Open mods folder", pl: "Otwórz folder modów" },
  "hub.syncOpt": { en: "Sync optimization stack", pl: "Synchronizuj optymalizację" },
  "hub.installTarget": { en: "Installing into", pl: "Instalacja do" },
  "hub.allVersions": { en: "All versions", pl: "Wszystkie wersje" },
  "hub.packsPlaceholder": { en: "Search Modrinth modpacks...", pl: "Szukaj modpacków na Modrinth..." },
  "hub.injectWhenCompatible": { en: "Inject Magnetic Client when compatible", pl: "Wstrzyknij Magnetic Client, jeśli zgodny" },
  "hub.onlyMagnetic": { en: "Only 26.1.2 / 26.3", pl: "Tylko 26.1.2 / 26.3" },
  "hub.tipMods": { en: "Manage mods", pl: "Zarządzaj modami" },
  "hub.tipDuplicate": { en: "Duplicate", pl: "Duplikuj" },
  "hub.tipExport": { en: "Export snapshot (.mrpack)", pl: "Eksportuj snapshot (.mrpack)" },
  "hub.tipDelete": { en: "Delete instance", pl: "Usuń instancję" },

  "set.title": { en: "Settings", pl: "Ustawienia" },
  "set.general": { en: "General", pl: "Ogólne" },
  "set.java": { en: "Java & RAM", pl: "Java i RAM" },
  "set.sync": { en: "Launcher & Sync", pl: "Launcher i synchronizacja" },
  "set.language": { en: "Language", pl: "Język" },
  "set.languageDesc": { en: "Launcher interface language.", pl: "Język interfejsu launchera." },
  "set.onLaunch": { en: "When the game starts", pl: "Po uruchomieniu gry" },
  "set.onLaunchDesc": {
    en: "What the launcher window does after Minecraft starts.",
    pl: "Co robi okno launchera po starcie Minecrafta.",
  },
  "set.keepOpen": { en: "Keep open", pl: "Zostaw otwarte" },
  "set.hide": { en: "Hide", pl: "Ukryj" },
  "set.accent": { en: "Accent colour", pl: "Kolor akcentu" },
  "set.accentDesc": {
    en: "Shared live with the Magnetic client through bridge.json.",
    pl: "Synchronizowany na żywo z klientem Magnetic przez bridge.json.",
  },
  "set.ram": { en: "Memory (RAM)", pl: "Pamięć (RAM)" },
  "set.javaRuntime": { en: "Java runtime", pl: "Środowisko Java" },
  "set.browse": { en: "Browse", pl: "Przeglądaj" },
  "set.refreshTip": { en: "Re-scan Java installations", pl: "Wyszukaj ponownie instalacje Javy" },
  "set.jvmArgs": { en: "JVM arguments", pl: "Argumenty JVM" },
  "set.bridge": { en: "Client sync (bridge.json)", pl: "Synchronizacja z klientem (bridge.json)" },
  "set.blur": { en: "Glass blur", pl: "Rozmycie szkła" },
  "set.blurDesc": {
    en: "Backdrop blur strength, shared with the client.",
    pl: "Siła rozmycia tła, wspólna z klientem.",
  },
  "set.darkGlass": { en: "Deep obsidian glass", pl: "Głębokie obsydianowe szkło" },
  "set.darkGlassDesc": { en: "Darker, more opaque panels.", pl: "Ciemniejsze, mniej przezroczyste panele." },
  "set.msClientId": { en: "Microsoft app client ID (optional)", pl: "Client ID aplikacji Microsoft (opcjonalnie)" },
  "set.msClientIdPlaceholder": { en: "Default Magnetic client ID", pl: "Domyślny client ID Magnetic" },
  "set.console": { en: "Game log", pl: "Log gry" },
  "set.clear": { en: "Clear", pl: "Wyczyść" },
};

/** Translates a static dictionary key for the current language (used by dynamic tooltips). */
export function translateKey(key: string): string {
  const entry = STATIC_DICTIONARY[key];
  if (!entry) return key;
  return isPolish() ? entry.pl : entry.en;
}

export function applyStaticDomTranslations(): void {
  document.documentElement.lang = isPolish() ? "pl" : "en";

  document.querySelectorAll<HTMLElement>("[data-i18n]").forEach((node) => {
    const key = node.dataset.i18n;
    const entry = key ? STATIC_DICTIONARY[key] : undefined;
    if (entry) {
      node.textContent = isPolish() ? entry.pl : entry.en;
    }
  });

  document.querySelectorAll<HTMLElement>("[data-i18n-title]").forEach((node) => {
    const key = node.dataset.i18nTitle;
    const entry = key ? STATIC_DICTIONARY[key] : undefined;
    if (entry) {
      node.title = isPolish() ? entry.pl : entry.en;
    }
  });

  document.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>("[data-i18n-placeholder]").forEach((node) => {
    const key = node.dataset.i18nPlaceholder;
    const entry = key ? STATIC_DICTIONARY[key] : undefined;
    if (entry) {
      node.placeholder = isPolish() ? entry.pl : entry.en;
    }
  });

  document.querySelectorAll<HTMLElement>("[data-i18n-aria-label]").forEach((node) => {
    const key = node.dataset.i18nAriaLabel;
    const entry = key ? STATIC_DICTIONARY[key] : undefined;
    if (entry) {
      node.setAttribute("aria-label", isPolish() ? entry.pl : entry.en);
    }
  });

  document.querySelectorAll<HTMLElement>("#launcher-lang-bar .seg-btn").forEach((btn) => {
    btn.classList.toggle("is-active", btn.dataset.lang === currentLanguage);
  });
}
