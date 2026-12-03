package com.example.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Bidirectional file-based bridge (~/.magnetic-client/bridge.json) connecting
 * Magnetic Reworked (Minecraft 26.3 Fabric) with Magnetic Launcher (Tauri/Rust).
 */
public final class LauncherBridge {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticBridge");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

	private static final Path BRIDGE_DIR = Path.of(System.getProperty("user.home"), ".magnetic-client");
	private static final Path BRIDGE_FILE = BRIDGE_DIR.resolve("bridge.json");

	private static BridgeState cachedState = new BridgeState();
	private static long lastModifiedMillis = -1L;

	private LauncherBridge() {
	}

	public static boolean isConnectedToLauncher() {
		return "true".equalsIgnoreCase(System.getProperty("magnetic.launcher"));
	}

	public static Path getBridgeFilePath() {
		return BRIDGE_FILE;
	}

	public static synchronized BridgeState getCachedState() {
		return cachedState.copy();
	}

	public static synchronized BridgeState load() {
		try {
			if (!Files.exists(BRIDGE_FILE)) {
				if (cachedState == null) {
					cachedState = new BridgeState();
				}
				return cachedState.copy();
			}
			long mtime = Files.getLastModifiedTime(BRIDGE_FILE).toMillis();
			String raw = Files.readString(BRIDGE_FILE, StandardCharsets.UTF_8);
			if (raw != null && !raw.isBlank()) {
				BridgeState parsed = GSON.fromJson(raw, BridgeState.class);
				if (parsed != null) {
					parsed.ensureDefaults();
					cachedState = parsed;
					lastModifiedMillis = mtime;
				}
			}
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie odczytac bridge.json: {}", e.getMessage());
		}
		return cachedState.copy();
	}

	public static synchronized boolean reloadIfChanged() {
		try {
			if (!Files.exists(BRIDGE_FILE)) {
				return false;
			}
			long mtime = Files.getLastModifiedTime(BRIDGE_FILE).toMillis();
			if (mtime != lastModifiedMillis) {
				load();
				return true;
			}
		} catch (IOException ignored) {
		}
		return false;
	}

	public static synchronized void save(BridgeState state) {
		if (state == null) {
			return;
		}
		state.ensureDefaults();
		try {
			Files.createDirectories(BRIDGE_DIR);
			Path tmpFile = BRIDGE_DIR.resolve("bridge.json.tmp");
			String json = GSON.toJson(state);
			Files.writeString(tmpFile, json, StandardCharsets.UTF_8);
			try {
				Files.move(tmpFile, BRIDGE_FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException ex) {
				Files.move(tmpFile, BRIDGE_FILE, StandardCopyOption.REPLACE_EXISTING);
			}
			cachedState = state.copy();
			lastModifiedMillis = Files.getLastModifiedTime(BRIDGE_FILE).toMillis();
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie zapisac bridge.json: {}", e.getMessage());
		}
	}

	public static synchronized void updateUiTheme(String themeId, String accentColor, int blurStrength, boolean darkGlass) {
		BridgeState state = load();
		state.ui_theme.theme_id = themeId != null && !themeId.isBlank() ? themeId : "obsidian-white";
		state.ui_theme.accent_color = accentColor;
		state.ui_theme.blur_strength = Math.max(0, Math.min(40, blurStrength));
		state.ui_theme.dark_glass = darkGlass;
		save(state);
	}

	public static synchronized void updateBackgroundScene(String sceneId) {
		BridgeState state = load();
		state.ui_theme.background_scene = (sceneId != null && !sceneId.isBlank()) ? sceneId : "winter_village";
		save(state);
	}

	public static synchronized void updateActiveAccount(String username, String uuid, String accountType, String skinUrl) {
		BridgeState state = load();
		if (state.active_account == null) {
			state.active_account = new ActiveAccount();
		}
		state.active_account.username = username != null ? username : "";
		state.active_account.uuid = uuid != null ? uuid : "";
		state.active_account.account_type = accountType != null ? accountType : "offline";
		state.active_account.skin_url = skinUrl;
		save(state);
	}

	public static synchronized void bumpSocialRevision() {
		BridgeState state = load();
		state.social_revision = state.social_revision + 1L;
		save(state);
	}

	public static String computeFriendCode(String username, String uuid) {
		String u = username == null ? "" : username.trim();
		String id = uuid == null ? "" : uuid.trim().toLowerCase();
		String seed = u + ":" + id;
		long h = 0x811c9dc5L;
		for (byte b : seed.getBytes(StandardCharsets.UTF_8)) {
			h ^= (b & 0xFFL);
			h = (h * 0x01000193L) & 0xFFFFFFFFL;
		}
		String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
		StringBuilder sb = new StringBuilder("#MAG-");
		for (int i = 0; i < 4; i++) {
			sb.append(alphabet.charAt((int) ((h >> (i * 5)) & 31L)));
		}
		return sb.toString();
	}

	public static synchronized void updateCosmetics(String cape, String hat, String wings, String aura) {
		BridgeState state = load();
		updateCosmetics(cape, hat, wings, aura, state.cosmetics != null ? state.cosmetics.shoulder : null);
	}

	public static synchronized void updateCosmetics(String cape, String hat, String wings, String aura, String shoulder) {
		BridgeState state = load();
		state.cosmetics.cape = cape;
		state.cosmetics.hat = hat;
		state.cosmetics.wings = wings;
		state.cosmetics.aura = aura;
		state.cosmetics.shoulder = shoulder;
		save(state);
	}

	public static synchronized void triggerLauncherAction(String action) {
		BridgeState state = load();
		state.launcher_action = action;
		save(state);
	}

	public static int parseAccentArgb(String hex, int fallbackArgb) {
		if (hex == null || hex.isBlank()) {
			return fallbackArgb;
		}
		String clean = hex.trim();
		if (clean.startsWith("#")) {
			clean = clean.substring(1);
		}
		try {
			if (clean.length() == 6) {
				int rgb = Integer.parseInt(clean, 16) & 0x00FFFFFF;
				return 0x99000000 | rgb;
			}
			if (clean.length() == 8) {
				return (int) Long.parseLong(clean, 16);
			}
		} catch (NumberFormatException ignored) {
		}
		return fallbackArgb;
	}

	public static String formatRgbHex(int argb) {
		return String.format("#%06X", argb & 0x00FFFFFF);
	}

	public static final class BridgeState {
		public String active_profile = "magnetic-26.3-fabric";
		public ActiveAccount active_account = new ActiveAccount();
		public Cosmetics cosmetics = new Cosmetics();
		public UiTheme ui_theme = new UiTheme();
		public String launcher_action = null;
		public long social_revision = 0L;

		public void ensureDefaults() {
			if (this.active_profile == null || this.active_profile.isBlank()) {
				this.active_profile = "magnetic-26.3-fabric";
			}
			if (this.cosmetics == null) {
				this.cosmetics = new Cosmetics();
			}
			if (this.ui_theme == null) {
				this.ui_theme = new UiTheme();
			}
			if (this.ui_theme.theme_id == null || this.ui_theme.theme_id.isBlank()) {
				this.ui_theme.theme_id = "obsidian-white";
			}
			if (this.ui_theme.accent_color == null || this.ui_theme.accent_color.isBlank()) {
				this.ui_theme.accent_color = "#F4F4F5";
			}
		}

		public BridgeState copy() {
			BridgeState c = new BridgeState();
			c.active_profile = this.active_profile;
			c.active_account = this.active_account != null ? this.active_account.copy() : null;
			c.cosmetics = this.cosmetics != null ? this.cosmetics.copy() : new Cosmetics();
			c.ui_theme = this.ui_theme != null ? this.ui_theme.copy() : new UiTheme();
			c.launcher_action = this.launcher_action;
			c.social_revision = this.social_revision;
			return c;
		}
	}

	public static final class ActiveAccount {
		public String username = "";
		public String uuid = "";
		public String account_type = "offline";
		public String skin_url = null;

		public ActiveAccount copy() {
			ActiveAccount a = new ActiveAccount();
			a.username = this.username;
			a.uuid = this.uuid;
			a.account_type = this.account_type;
			a.skin_url = this.skin_url;
			return a;
		}
	}

	public static final class Cosmetics {
		public String cape = null;
		public String hat = null;
		public String wings = null;
		public String aura = null;
		public String shoulder = null;

		public Cosmetics copy() {
			Cosmetics c = new Cosmetics();
			c.cape = this.cape;
			c.hat = this.hat;
			c.wings = this.wings;
			c.aura = this.aura;
			c.shoulder = this.shoulder;
			return c;
		}
	}

	public static final class UiTheme {
		public String theme_id = "obsidian-white";
		public String accent_color = "#F4F4F5";
		public int blur_strength = 16;
		public boolean dark_glass = true;
		public String background_scene = "winter_village";

		public UiTheme copy() {
			UiTheme t = new UiTheme();
			t.theme_id = this.theme_id;
			t.accent_color = this.accent_color;
			t.blur_strength = this.blur_strength;
			t.dark_glass = this.dark_glass;
			t.background_scene = this.background_scene;
			return t;
		}
	}
}
