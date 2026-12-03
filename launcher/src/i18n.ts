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
  "nav.aria": { en: "Main navigation", pl: "Główna nawigacja" },
  "skin.walk": { en: "▶ Walk", pl: "▶ Ruch" },
  "skin.walkTitle": { en: "Toggle walking animation", pl: "Przełącz animację chodzenia" },
  "skin.reset": { en: "⟲ Reset", pl: "⟲ Reset" },
  "skin.resetTitle": { en: "Reset camera", pl: "Resetuj kamerę" },
  "nav.home": { en: "Home", pl: "Home" },
  "nav.versions": { en: "Versions", pl: "Wersje" },
  "nav.mods": { en: "Mods & Pack Creator", pl: "Pobieranie modów i tworzenie zapisków" },
  "nav.cosmetics": { en: "Cosmetics", pl: "Kosmetyki" },
  "nav.settings": { en: "Settings", pl: "Ustawienia" },
  "top.friends": { en: "Friends", pl: "Znajomi" },
  "top.friendsTitle": { en: "Friends & Groups", pl: "Znajomi i Grupy" },
  "top.notifications": { en: "Notifications", pl: "Powiadomienia" },
  "top.notificationsTitle": { en: "Notifications & Downloads", pl: "Powiadomienia i pobierania" },
  "top.notificationsHead": { en: "Notifications & Tasks", pl: "Powiadomienia & Zadania" },
  "top.clear": { en: "Clear", pl: "Wyczyść" },
  "top.accountTitle": { en: "Switch Minecraft Account", pl: "Zmień konto Minecraft" },
  "home.subtitle": {
    en: "Clean Magnetic Reworked ecosystem with native 3D sync, Modrinth mod cart, and real-time bridge.json profile synchronization.",
    pl: "Czysty ekosystem Magnetic Reworked z natywną synchronizacją 3D, koszykiem modów Modrinth oraz szyfrowanym profilem bridge.json.",
  },
  "home.syncOpt": { en: "⚡ Sync Optimization Pack", pl: "⚡ Synchronizuj Pakiet Optymalizacyjny" },
  "home.console": { en: "⌘ Log Console", pl: "⌘ Konsola Logów" },
  "home.consoleHead": { en: "GAME CONSOLE (STDOUT / STDERR)", pl: "KONSOLA GRY (STDOUT / STDERR)" },
  "versions.filterAll": { en: "All", pl: "Wszystkie" },
  "versions.filterMagnetic": { en: "Magnetic Client", pl: "Magnetic Client" },
  "versions.filterCustom": { en: "Custom", pl: "Własne" },
  "versions.filterModpacks": { en: "Modpacks", pl: "Modpacki" },
  "versions.searchPlaceholder": { en: "Search...", pl: "Wyszukiwanie..." },
  "versions.newInstance": { en: "+ New Instance", pl: "+ Nowa Instancja" },
  "versions.defaultSub": {
    en: "Default instance with bundled Magnetic Reworked client.",
    pl: "Domyślna instancja z wbudowanym klientem Magnetic Reworked.",
  },
  "versions.metaGameVersion": { en: "Game Version", pl: "Wersja gry" },
  "versions.metaLoader": { en: "Loader", pl: "Loader" },
  "versions.metaLastPlayed": { en: "Last played", pl: "Ostatnio grane" },
  "versions.metaNever": { en: "Never", pl: "Nigdy" },
  "versions.btnFiles": { en: "📁 Files", pl: "📁 Pliki" },
  "versions.btnSettings": { en: "⚙ Settings", pl: "⚙ Ustawienia" },
  "versions.btnDelete": { en: "Delete", pl: "Usuń" },
  "versions.btnPlay": { en: "▶ PLAY", pl: "▶ GRAJ" },
  "mods.tabMods": { en: "Browse Mods (Modrinth)", pl: "Przeglądaj Mody (Modrinth)" },
  "mods.tabModpacks": { en: "Browse Modpacks", pl: "Przeglądaj Modpacki" },
  "mods.tabCreator": { en: "Pack Creator (Snapshot)", pl: "Stwórz własny zapis (Kreator Paczki)" },
  "mods.installTo": { en: "Install to:", pl: "Instaluj do:" },
  "mods.searchPlaceholder": {
    en: "Search Modrinth mods (e.g. sodium, iris, lithium, zoom)...",
    pl: "Szukaj modów na Modrinth (np. sodium, iris, lithium, zoom)...",
  },
  "mods.catAll": { en: "All", pl: "Wszystkie" },
  "mods.catOpt": { en: "Optimization", pl: "Optymalizacja" },
  "mods.catHud": { en: "PvP / HUD", pl: "PvP / HUD" },
  "mods.catShaders": { en: "Shaders", pl: "Shaders" },
  "mods.catUtility": { en: "Utility", pl: "Utility" },
  "mods.searchBtn": { en: "Search", pl: "Szukaj" },
  "mods.cartTitle": { en: "Instance Mods / Pack Cart", pl: "Twój Zapis / Koszyk Paczki" },
  "mods.cartSubDefault": { en: "0 mods in instance", pl: "0 modów w instancji" },
  "mods.refreshTitle": { en: "Refresh list", pl: "Odśwież listę" },
  "mods.savePackBtn": { en: "💾 Save as New Profile", pl: "💾 Zapisz jako nowy profil" },
  "cosmetics.eyebrow": { en: "COSMETICA • CATEGORIES", pl: "COSMETICA • KATEGORIE" },
  "cosmetics.catCape": { en: "Capes", pl: "Peleryny" },
  "cosmetics.catWings": { en: "Wings", pl: "Skrzydła" },
  "cosmetics.catHat": { en: "Hats", pl: "Nakrycia głowy" },
  "cosmetics.catShoulder": { en: "Accessories", pl: "Dodatki" },
  "cosmetics.clearAll": { en: "Unequip All", pl: "Zdejmij wszystko" },
  "cosmetics.apiSub": { en: "Cosmetica API • synced with bridge.json", pl: "API Cosmetica • synchronizacja z bridge.json" },
  "cosmetics.searchPlaceholder": {
    en: "Search cosmetics or enter a Cosmetica username...",
    pl: "Szukaj kosmetyku lub wpisz nick gracza z Cosmetica...",
  },
  "cosmetics.importBtn": { en: "Import", pl: "Importuj" },
  "cosmetics.copyLoadout": { en: "Copy Loadout", pl: "Kopiuj loadout" },
  "cosmetics.presetPrevTitle": { en: "Previous preset", pl: "Poprzedni preset" },
  "cosmetics.presetNextTitle": { en: "Next preset", pl: "Następny preset" },
  "cosmetics.presetsEyebrow": { en: "Saved cosmetics / outfits", pl: "Zapisane kosmetyki / outfity" },
  "cosmetics.savePreset": { en: "+ Save", pl: "+ Zapisz" },
  "settings.tabGeneral": { en: "General", pl: "Ogólne" },
  "settings.tabJava": { en: "Java & RAM", pl: "Java i RAM" },
  "settings.tabAppearance": { en: "Appearance & Themes", pl: "Wygląd i Motywy" },
  "settings.tabAccounts": { en: "Accounts", pl: "Konta" },
  "settings.languageTitle": { en: "Launcher Language", pl: "Język Launchera" },
  "settings.languageDesc": {
    en: "Switch Magnetic Launcher interface between English and Polish.",
    pl: "Przełącz interfejs Magnetic Launcher między angielskim a polskim.",
  },
  "settings.closeOnLaunchTitle": { en: "Close launcher on game start", pl: "Zamknij launcher po starcie gry" },
  "settings.closeOnLaunchDesc": {
    en: "Hides the Tauri window after starting the Minecraft process.",
    pl: "Ukrywa/zamyka okno Tauri po uruchomieniu procesu Minecrafta.",
  },
  "settings.msClientIdLabel": {
    en: "Microsoft App Client ID (optional for OAuth sign-in)",
    pl: "Client ID aplikacji Microsoft (opcjonalnie dla logowania OAuth)",
  },
  "settings.msClientIdPlaceholder": {
    en: "Custom Azure Client ID (optional)",
    pl: "Własne Azure Client ID (opcjonalnie)",
  },
  "settings.saveGeneral": { en: "Save General", pl: "Zapisz ogólne" },
  "settings.minRam": { en: "Minimum RAM (Xms)", pl: "Minimalny RAM (Xms)" },
  "settings.maxRam": { en: "Maximum RAM (Xmx)", pl: "Maksymalny RAM (Xmx)" },
  "settings.detectedJava": { en: "Detected Java Installation", pl: "Wykryta instalacja Java" },
  "settings.scanJava": { en: "Scan", pl: "Skanuj" },
  "settings.javaPath": { en: "Java Binary Path", pl: "Ścieżka binarki Java" },
  "settings.jvmArgs": { en: "JVM Flags (Aikar / ZGC / G1GC)", pl: "Flagi JVM (Aikar / ZGC / G1GC)" },
  "settings.saveJava": { en: "Save Java & RAM", pl: "Zapisz Java i RAM" },
  "settings.themeLabel": {
    en: "Theme & Accent Color (synced with bridge.json)",
    pl: "Motyw i Kolor Akcentu (synchronizowany z bridge.json)",
  },
  "settings.blurLabel": { en: "Frosted Glass Blur Strength", pl: "Siła rozmycia szkła (Frosted Blur)" },
  "settings.darkGlassTitle": { en: "Deep Obsidian Glass (Dark Glass)", pl: "Głębokie szkło Obsidian (Dark Glass)" },
  "settings.darkGlassDesc": {
    en: "Synchronized live with the Minecraft client menus.",
    pl: "Synchronizowane na żywo z menu klienta Minecrafta.",
  },
  "settings.accountsSub": { en: "Manage Offline & Microsoft accounts", pl: "Zarządzaj kontami Offline i Microsoft" },
  "settings.manageAccountsBtn": { en: "+ Add / Switch Account", pl: "+ Dodaj / Zmień konto" },
  "launch.showAllVersions": { en: "All Versions", pl: "Pokaż wszystkie wersje" },
  "launch.ready": { en: "Ready to launch", pl: "Gotowy do uruchomienia" },
  "friends.tabFriends": { en: "Friends", pl: "Znajomi" },
  "friends.tabGroups": { en: "Groups", pl: "Grupy" },
  "friends.yourCode": { en: "Your friend code", pl: "Twój kod znajomego" },
  "friends.copy": { en: "Copy", pl: "Kopiuj" },
  "friends.addPlaceholder": { en: "Enter #MAG-... code or name", pl: "Wpisz kod #MAG-... lub nazwę" },
  "friends.addBtn": { en: "Add", pl: "Dodaj" },
  "friends.selectChat": { en: "Select a conversation", pl: "Wybierz rozmowę" },
  "friends.inviteBtn": { en: "Invite to Game", pl: "Zaproś do gry" },
  "friends.chatPlaceholder": { en: "Type a message...", pl: "Napisz wiadomość..." },
  "friends.sendBtn": { en: "Send", pl: "Wyślij" },
  "modal.newInstTitle": { en: "New Instance", pl: "Nowa Instancja" },
  "modal.newInstNameLabel": { en: "Profile Name", pl: "Nazwa profilu" },
  "modal.newInstNamePlaceholder": { en: "e.g. PvP 26.1.2 Ultra FPS", pl: "np. PvP 26.1.2 Ultra FPS" },
  "modal.mcVerLabel": { en: "Minecraft Version", pl: "Wersja Minecraft" },
  "modal.loaderLabel": { en: "Mod Loader", pl: "Mod Loader" },
  "modal.cancel": { en: "Cancel", pl: "Anuluj" },
  "modal.createInst": { en: "Create Instance", pl: "Utwórz instancję" },
  "modal.editInstTitle": { en: "Instance Settings", pl: "Ustawienia Instancji" },
  "modal.editInstNameLabel": { en: "Instance Name", pl: "Nazwa instancji" },
  "modal.saveChanges": { en: "Save Changes", pl: "Zapisz zmiany" },
  "modal.accountsTitle": { en: "Minecraft Accounts", pl: "Konta Minecraft" },
  "modal.activeAccountsEyebrow": { en: "ACTIVE ACCOUNTS", pl: "AKTYWNE KONTA" },
  "modal.addAccountEyebrow": { en: "ADD NEW ACCOUNT", pl: "DODAJ NOWE KONTO" },
  "modal.offlineLabel": { en: "Offline Account (Username)", pl: "Konto Offline (Nick)" },
  "modal.offlinePlaceholder": { en: "Enter username...", pl: "Wpisz nick..." },
  "modal.msLabel": { en: "Microsoft Account (Device Code OAuth)", pl: "Konto Microsoft (Device Code OAuth)" },
  "modal.msLoginBtn": { en: "Sign in with Microsoft", pl: "Zaloguj przez Microsoft" },
  "modal.msOpenLink": { en: "Open Link", pl: "Otwórz link" },
  "modal.promptDefaultTitle": { en: "Save as New Profile", pl: "Zapisz jako nowy profil" },
  "modal.promptDefaultLabel": { en: "Name", pl: "Nazwa" },
  "modal.promptPlaceholder": { en: "Enter name...", pl: "Wpisz nazwę..." },
  "modal.save": { en: "Save", pl: "Zapisz" },
};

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
