package com.example.client.modules;

import com.example.bridge.LauncherBridge;
import com.example.client.system.CustomMusicManager;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Central registry, persistent configuration (~/.magnetic-client/modules.json),
 * and declarative settings descriptor API for all 53 client-side modules in Magnetic Client.
 */
public final class MagneticModules {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticModules");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path CONFIG_FILE = Path.of(System.getProperty("user.home"), ".magnetic-client", "modules.json");

	private static String tr(String en, String pl) {
		return com.example.client.ui.MagneticI18n.tr(en, pl);
	}

	public enum Category {
		HUD("HUD", "HUD"),
		VISUAL("Visual", "Wizualne"),
		PVP("PvP", "PvP"),
		QOL("QoL", "QoL");

		private final String enLabel;
		private final String plLabel;

		Category(String enLabel, String plLabel) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
		}

		public String label() {
			return tr(this.enLabel, this.plLabel);
		}
	}

	public enum ModuleId {
		// ---- 24+ HUD Widgets ----
		ARMOR_STATUS("armor_status", "Armor Status", "Armor Status",
			"Helmet, armor, held items and durability bar / percentage",
			"Hełm, zbroja, ręce oraz pasek/procent trwałości", Category.HUD, true, false, 12.0F, 268.0F),
		POTION_EFFECTS("potion_effects", "Potion Effects", "Potion Effects",
			"Active potion effects with remaining time and icon",
			"Aktywne efekty mikstur z czasem i ikoną", Category.HUD, true, false, 12.0F, 360.0F),
		POSITION_HUD("position_hud", "Position HUD", "Position HUD",
			"X/Y/Z coordinates and Nether / Overworld converter",
			"Współrzędne X/Y/Z oraz przelicznik Nether/Overworld", Category.HUD, true, false, 12.0F, 44.0F),
		BIOME_HUD("biome_hud", "Biome", "Biome",
			"Name of the biome you are currently standing in",
			"Nazwa aktualnego biomu w którym stoi gracz", Category.HUD, true, false, 12.0F, 92.0F),
		BLOCK_ABOVE("block_above", "Block Above", "Block Above",
			"Ceiling height and block type directly above your head (maxY)",
			"Wysokość sufitu i typ bloku nad głową (maxY)", Category.HUD, true, false, 12.0F, 120.0F),
		BOSS_BAR("boss_bar", "Boss Bar", "Boss Bar",
			"Movable and scalable Boss Bar with background toggle",
			"Przesuwalny i skalowalny pasek Bossa z kontrolą tła", Category.HUD, true, false, 360.0F, 10.0F),
		COMBO_COUNTER("combo_counter", "Combo Counter", "Combo Counter",
			"Counts consecutive hits landed without taking damage",
			"Licznik kolejnych trafień bez otrzymania ciosu", Category.HUD, true, false, 124.0F, 44.0F),
		REACH_DISPLAY("reach_display", "Reach Display", "Wskaźnik zasięgu",
			"Exact hit distance from your eyes to the target's hitbox on every attack",
			"Dokładny dystans ciosu od oczu do hitboxa celu przy każdym uderzeniu", Category.HUD, true, false, 124.0F, 70.0F),
		CPS("cps", "CPS", "CPS",
			"LMB/RMB click counter with live bar histogram",
			"Licznik kliknięć LPM/PPM z wykresem słupkowym na żywo", Category.HUD, true, false, 12.0F, 150.0F),
		CUSTOM_IMAGE("custom_image", "Custom Image", "Custom Image",
			"Custom PNG image loaded from ~/.magnetic-client/hud-images/",
			"Własny obrazek PNG z ~/.magnetic-client/hud-images/", Category.HUD, true, false, 260.0F, 44.0F),
		CUSTOM_TEXT("custom_text", "Custom Text", "Custom Text",
			"Custom label with variables {fps}, {ping}, {x}, {biome}...",
			"Własny napis ze zmiennymi {fps}, {ping}, {x}, {biome}...", Category.HUD, true, false, 124.0F, 76.0F),
		DAY_COUNTER("day_counter", "Day Counter", "Day Counter",
			"Displays the number of days spent in the current world",
			"Licznik dni spędzonych w aktualnym świecie", Category.HUD, true, false, 124.0F, 108.0F),
		DIRECTION_HUD("direction_hud", "Direction Compass", "Direction Compass",
			"Modern top direction compass with waypoint markers",
			"Nowoczesny górny kompas kierunków + znaczniki waypointów", Category.HUD, true, false, 350.0F, 10.0F),
		FACING_HUD("facing_hud", "Facing", "Facing",
			"Compact facing direction indicator (North -Z, etc.)",
			"Kompaktowy wskaźnik kierunku patrzenia (North -Z itp.)", Category.HUD, true, false, 124.0F, 140.0F),
		ENTITY_COUNTER("entity_counter", "Entity Counter", "Entity Counter",
			"Count of visible and total loaded entities",
			"Liczba widocznych oraz wszystkich załadowanych bytów", Category.HUD, true, false, 124.0F, 172.0F),
		TNT_COUNTDOWN("tnt_countdown", "TNT Countdown", "TNT Countdown",
			"Primed TNT fuse timer on HUD and 3D floating label",
			"Licznik czasu wybuchu TNT na HUD oraz etykieta 3D", Category.HUD, true, false, 232.0F, 44.0F),
		WEATHER_HUD("weather_hud", "Weather", "Weather",
			"Current weather state: Clear, Rain, Snow or Thunder",
			"Aktualna pogoda: Słońce, Deszcz lub Burza", Category.HUD, true, false, 232.0F, 76.0F),
		SPEEDOMETER("speedometer", "Speedometer", "Speedometer",
			"Player movement speed in meters per second",
			"Prędkość poruszania się gracza w metrach na sekundę", Category.HUD, true, false, 232.0F, 108.0F),
		SATURATION_HUD("saturation_hud", "Saturation", "Saturation",
			"Current food saturation and exhaustion indicator",
			"Aktualny poziom nasycenia głodu i wyczerpania", Category.HUD, true, false, 232.0F, 140.0F),
		SCOREBOARD_HUD("scoreboard_hud", "Scoreboard", "Scoreboard",
			"Movable blurred Scoreboard with optional red numbers hiding",
			"Przesuwalny Scoreboard z blurem i ukryciem czerwonych liczb", Category.HUD, true, false, 780.0F, 120.0F),
		SCREENSHOT_PREVIEW("screenshot_preview", "Screenshot Preview", "Screenshot Preview",
			"Smooth F2 preview popup (180 ms) with PNG clipboard auto-copy",
			"Miniatura po F2 (180 ms) i opcja auto-kopiowania PNG", Category.HUD, true, true, 680.0F, 18.0F),
		SERVER_ADDRESS("server_address", "Server Address", "Server Address",
			"Server IP / Singleplayer label and connection ping",
			"Adres IP serwera / Singleplayer oraz opóźnienie ping", Category.HUD, true, false, 10.0F, 38.0F),
		PLAYER_HEAD("player_head", "Player Head", "Player Head",
			"2D player head avatar with hat layer",
			"Miniatura głowy 2D gracza z warstwą kapelusza", Category.HUD, true, false, 340.0F, 44.0F),
		PLAYER_SKIN_PREVIEW("player_skin_preview", "Player Skin Preview", "Player Skin Preview",
			"3D player skin model preview on the HUD",
			"Podgląd 3D modelu postaci na HUD", Category.HUD, true, false, 340.0F, 88.0F),
		MOUSE_STROKES("mouse_strokes", "Mouse Strokes", "Mouse Strokes",
			"Live LMB/RMB visualizer and mouse velocity vector",
			"Wizualizacja LPM/PPM oraz wektora ruchu myszy na żywo", Category.HUD, true, false, 124.0F, 206.0F),
		KEYSTROKES("keystrokes", "Keystrokes", "Keystrokes",
			"Displays pressed WASD and Space keys on the HUD",
			"Wyświetlanie wciśniętych klawiszy WASD i Spacji", Category.HUD, true, false, 12.0F, 198.0F),
		SYSTEM_WIDGETS("system_widgets", "System Widgets", "Widgety Sprzętowe",
			"Live FPS, RAM, CPU and GPU temperature monitor on HUD",
			"Podgląd FPS, RAM, CPU i temperatury GPU na HUD", Category.HUD, true, true, 12.0F, 276.0F),
		MEDIA_PLAYER("media_player", "Media Player", "Odtwarzacz Media",
			"Now playing info and controls for Spotify / YouTube / MPRIS",
			"Sterowanie muzyką ze Spotify / YouTube / MPRIS", Category.HUD, true, true, 12.0F, 334.0F),
		CLOCK("clock", "Clock", "Zegar",
			"Minimalist system clock widget on the HUD",
			"Minimalistyczny zegar systemowy na HUD", Category.HUD, true, true, 880.0F, 10.0F),

		// ---- 12 Visual & World Mods + Core Visuals ----
		WAYPOINTS("waypoints", "Waypoints", "Waypoints",
			"Per-world/server waypoints with 3D beacon beams & auto-death point",
			"Punkty nawigacyjne per świat/serwer z wiązką 3D i auto-śmiercią", Category.VISUAL, false, true, 0, 0),
		LOOT_BEAMS("loot_beams", "Loot Beams", "Loot Beams",
			"Colored vertical light beams above valuable dropped items",
			"Kolorowe słupy światła dla wartościowych upuszczonych itemów", Category.VISUAL, false, false, 0, 0),
		HITBOXES("hitboxes", "Hitboxes", "Hitboxes",
			"Clean entity hitboxes (eye height, sight line, hide self)",
			"Czyste hitboxy bytów (linia wzroku, kolory, ukrycie własnego)", Category.VISUAL, false, false, 0, 0),
		BLOCK_HIGHLIGHT("block_highlight", "Block Highlight", "Block Highlight",
			"Smoothly interpolated (180 ms) block outline and face fill",
			"Płynnie animowana (180 ms) ramka i wypełnienie bloku", Category.VISUAL, false, true, 0, 0),
		DYNAMIC_LIGHTS("dynamic_lights", "Dynamic Lights", "Dynamic Lights",
			"Local dynamic light for held and dropped torches or lanterns",
			"Lokalne światło dla pochodni i latarni w ręku i na ziemi", Category.VISUAL, false, false, 0, 0),
		ITEM_PHYSICS("item_physics", "Item Physics & Drops", "Item Physics & Drops",
			"Flat lying item drops, custom scale and floating count labels",
			"Płaskie leżenie przedmiotów na ziemi, skala oraz etykieta", Category.VISUAL, false, false, 0, 0),
		NAMETAGS("nametags", "Nametags", "Nametags",
			"Crisp player nametags, own tag in F5, ping and health readout",
			"Ostre tagi graczy, własny nick w F5, ping oraz HP", Category.VISUAL, false, false, 0, 0),
		OVERLAYS("overlays", "Overlays & Low Fire", "Overlays & Low Fire",
			"Low Fire height (0%-85%) plus water, snow and pumpkin reduction",
			"Niski ogień (0%-85%) oraz redukcja wody, śniegu i dyni", Category.VISUAL, false, false, 0, 0),
		TIME_WEATHER_CHANGER("time_weather", "Time & Weather Changer", "Time & Weather Changer",
			"Client-side time of day (0-24000) and weather override",
			"Lokalna pora dnia (0-24000) oraz pogoda po stronie klienta", Category.VISUAL, false, false, 0, 0),
		FULLBRIGHT("fullbright", "Fullbright & Night Vision", "Fullbright & Night Vision",
			"Boosted gamma lighting and Night Vision without expiry flicker",
			"Wzmocnienie gamma i Night Vision bez migotania na końcu", Category.VISUAL, false, false, 0, 0),
		COLOR_SATURATION("color_saturation", "Color Saturation", "Color Saturation",
			"Smooth screen color saturation adjustment (0%-200%)",
			"Płynna regulacja nasycenia barw obrazu (0%-200%)", Category.VISUAL, false, false, 0, 0),
		PARTICLES("particles", "Particles Multiplier", "Particles Multiplier",
			"Particle multiplier (0x-5x) plus Always Sharpness / Crit hits",
			"Mnożnik cząsteczek (0x-5x) oraz Always Sharpness / Crit", Category.VISUAL, false, false, 0, 0),
		SMOOTH_VISUALS("smooth_visuals", "Smooth Sneak & 1.7", "Smooth Sneak & 1.7",
			"Smooth sneak eye height interpolation and classic 1.7 blockhit",
			"Płynne kucanie kamery i klasyczne animacje miecza 1.7", Category.VISUAL, false, true, 0, 0),
		SPIRIT_WISPS("spirit_wisps", "Spirit Wisps", "Duszki 3D",
			"Glowing 3D wisps orbiting you, all players or your last attacked target",
			"Świetliste duszki 3D krążące wokół Ciebie, graczy lub ostatnio uderzonego celu", Category.VISUAL, false, false, 0, 0),
		KILL_EFFECTS("kill_effects", "Kill Effects", "Efekty zabójstw",
			"Client-side death animations for other players: Angel, Black Hole, Lightning, Soul and more",
			"Klienckie animacje śmierci innych graczy: Anioł, Czarna dziura, Piorun, Dusza i więcej", Category.VISUAL, false, false, 0, 0),
		ARROW_TRAILS("arrow_trails", "Arrow Trails", "Smugi strzał",
			"Clean ribbon trails behind flying arrows with color/fade options and an optional block impact wave",
			"Czyste smugi za lecącymi strzałami z kolorem, zanikaniem i opcjonalną falą przy trafieniu w blok", Category.VISUAL, false, false, 0, 0),
		HAND_GLOW("hand_glow", "Hand Glow", "Hand Glow",
			"Neon contour glow around your first-person hand and item, with motion smoke",
			"Neonowa poświata wokół obrysu ręki i przedmiotu w 1. osobie oraz dym przy ruchu", Category.VISUAL, false, false, 0, 0),
		MODERN_HOTBAR_INV("modern_hotbar_inv", "Modern Hotbar & Inv", "Nowoczesny Hotbar i EQ",
			"Frosted glass hotbar and inventory screen with background blur",
			"Szklany hotbar oraz ekwipunek z rozmyciem tła", Category.VISUAL, false, true, 0, 0),

		// ---- PvP Mods ----
		CUSTOM_CROSSHAIR("custom_crosshair", "Custom Crosshair", "Custom Crosshair",
			"Custom crosshair editor (cross, dot, circle, dynamic spread)",
			"Niestandardowy celownik (krzyżyk, kropka, kółko, dynamika)", Category.PVP, false, false, 0, 0),
		DAMAGE_TINT("damage_tint", "Damage Tint", "Damage Tint",
			"Custom color and intensity for damaged entity hit flash",
			"Własny kolor i intensywność błysku trafionych bytów", Category.PVP, false, false, 0, 0),
		SHIELD_STATUS("shield_status", "Shield Status", "Shield Status",
			"Shield cooldown indicator on HUD and lower first-person shield",
			"Cooldown tarczy na HUD oraz niższy model tarczy w 1. osobie", Category.PVP, true, false, 450.0F, 330.0F),
		FREELOOK("freelook", "Freelook 360°", "Freelook 360°",
			"Free 360° camera rotation without changing movement direction (LAlt)",
			"Swobodny obrót kamery bez zmiany kierunku ruchu (LAlt)", Category.PVP, false, true, 0, 0),
		ZOOM("zoom", "Smooth Zoom", "Smooth Zoom",
			"Smooth 180 ms optical zoom on C with scroll step and sensitivity scale",
			"Płynne 180 ms przybliżenie pod C, scroll i skaler czułości", Category.PVP, false, true, 0, 0),
		FOV_CHANGER("fov_changer", "FOV Changer", "FOV Changer",
			"Custom FOV for standing, sprinting, flying and bow draw or lock",
			"Własny FOV dla stania, sprintu, lotu i łuku lub blokada", Category.PVP, false, false, 0, 0),

		// ---- QoL Mods ----
		TOGGLE_SPRINT("toggle_sprint", "Toggle Sprint", "Toggle Sprint",
			"Automatically maintains sprinting while moving forward",
			"Automatyczny sprint podczas poruszania się do przodu", Category.QOL, false, false, 0, 0),
		CHAT_VISUALS("chat_visuals", "Chat Visuals & Tweaks", "Chat Visuals & Tweaks",
			"Blurred 180 ms chat, [xN] duplicate stacking, history & right-click copy",
			"Rozmyty czat 180 ms, [xN] duplikaty, historia i kopiowanie", Category.QOL, false, true, 0, 0),
		STATUS_EFFECT_BARS("status_effect_bars", "Status Effect Bars", "Status Effect Bars",
			"Minimalist remaining duration progress bars under effect icons",
			"Minimalistyczne paski postępu czasu pod ikonami efektów", Category.QOL, false, false, 0, 0),
		AUTOTEXT("autotext", "Autotext Macros", "Autotext Makra",
			"Send quick chat commands or messages with custom hotkeys",
			"Szybkie komendy i wiadomości na czacie pod własnym skrótem", Category.QOL, false, false, 0, 0),
		CONFIRM_DISCONNECT("confirm_disconnect", "Confirm Disconnect", "Confirm Disconnect",
			"Prevents accidental server disconnects from the pause menu",
			"Ochrona przed przypadkowym wyjściem z serwera w pauzie", Category.QOL, false, true, 0, 0),
		CUSTOM_MUSIC("custom_music", "Custom Music", "Custom Music",
			"Custom .ogg music tracks per biome and dimension with crossfade",
			"Własna muzyka .ogg pod konkretne biomy i wymiary z crossfade", Category.QOL, false, false, 0, 0);

		public final String id;
		private final String enName;
		private final String plName;
		private final String enDescription;
		private final String plDescription;
		public final Category category;
		public final boolean hasHudWidget;
		public final boolean defaultEnabled;
		public final float defaultHudX;
		public final float defaultHudY;

		ModuleId(String id, String enName, String plName, String enDescription, String plDescription,
				 Category category, boolean hasHudWidget, boolean defaultEnabled,
				 float defaultHudX, float defaultHudY) {
			this.id = id;
			this.enName = enName;
			this.plName = plName;
			this.enDescription = enDescription;
			this.plDescription = plDescription;
			this.category = category;
			this.hasHudWidget = hasHudWidget;
			this.defaultEnabled = defaultEnabled;
			this.defaultHudX = defaultHudX;
			this.defaultHudY = defaultHudY;
		}

		public String displayName() {
			return tr(this.enName, this.plName);
		}

		public String description() {
			return tr(this.enDescription, this.plDescription);
		}
	}

	public static final class ModuleState {
		public boolean enabled;
		public float hudX;
		public float hudY;
		public float hudScale = 1.0F;
		public boolean showBackground = true;
		public boolean useBlur = true;
		public int accentColor = 0; // 0 = inherit theme accent

		public ModuleState() {
		}

		public ModuleState(boolean enabled, float hudX, float hudY) {
			this.enabled = enabled;
			this.hudX = hudX;
			this.hudY = hudY;
		}
	}

	public static final class WaypointEntry {
		public String id = "";
		public String worldKey = "";
		public String dimension = "minecraft:overworld";
		public String name = "Waypoint";
		public int x;
		public int y;
		public int z;
		public int color = 0xFF38BDF8;
		public boolean enabled = true;
		public boolean deathPoint = false;
	}

	public static final class AutotextEntry {
		public String label = "GG";
		public String message = "gg";
		public int keyCode = 0;
		public boolean enabled = true;
	}

	public static final class ConfigData {
		// Global keybinds & HUD layout
		public String uiLanguage = "en_US";
		public int clickGuiKeyCode = InputConstants.KEY_RSHIFT;
		public int zoomKeyCode = InputConstants.KEY_C;
		public int freelookKeyCode = InputConstants.KEY_LALT;
		public int waypointsKeyCode = InputConstants.KEY_B;
		public int quickWaypointKeyCode = InputConstants.KEY_N;
		public String clickGuiKeyName;
		public String zoomKeyName;
		public String freelookKeyName;
		public String waypointsKeyName;
		public String quickWaypointKeyName;
		public boolean snapHudToGrid = true;
		// Top-left HUD brand pill
		public boolean hudShowLogo = true;
		public boolean hudShowFps = true;
		public boolean hudRealTimeBlur = true;
		public boolean onboardingCompleted = false;
		// Performance diagnostics
		public boolean perfProfilerOverlay = false;
		public boolean perfLegacyRenderPaths = false;

		// Smooth visuals & Hotbar
		public boolean smoothSneak = true;
		public boolean oldBlockHitVisual = true;
		public boolean modernHotbarBlur = true;
		public boolean modernInventoryBlur = true;

		// Zoom (#41)
		public float zoomFov = 30.0F;
		public float zoomMinFov = 5.0F;
		public boolean zoomScrollEnabled = true;
		public boolean zoomScaleSensitivity = true;

		// HUD Widget specifics (#1 - #24)
		public String armorMode = "BOTH"; // PERCENT, VALUE, BAR, BOTH
		public boolean armorShowHand = true;
		public boolean keystrokesShowMouse = true;
		public String potionMode = "CLASSIC"; // CLASSIC, COMPACT
		public boolean positionShowNether = true;
		public boolean positionShowDirection = true;
		public boolean bossBarHideBackground = false;
		public boolean cpsShowChart = true;
		public String customImageFile = "sample.png";
		public float customImageOpacity = 1.0F;
		public float customImageWidth = 96.0F;
		public String customTextFormat = "{fps} FPS | {ping} ms | {biome}";
		public boolean directionShowWaypoints = true;
		public boolean facingShowAxis = true;
		public boolean tntShow3dLabel = true;
		public String speedometerMode = "HORIZONTAL"; // HORIZONTAL, TOTAL_3D
		public boolean saturationShowExhaustion = true;
		public boolean scoreboardHideNumbers = false;
		public float screenshotDurationSec = 4.5F;
		public boolean screenshotCopyClipboard = true;
		public boolean serverAddressShowPing = true;
		public boolean serverAddressStreamerHide = false;
		public boolean playerHeadShowName = true;
		public float mouseStrokesSensitivity = 1.0F;

		// Visual Mods (#25 - #36)
		public boolean waypointAutoDeath = true;
		public boolean waypointBeaconBeam = true;
		public float waypointMaxDistance = 1200.0F;
		public String lootBeamRarityMode = "ALL_RARE"; // ALL, ALL_RARE, ENCHANTED_ONLY
		public float lootBeamHeight = 3.5F;
		public float lootBeamAlpha = 0.80F;
		public boolean handGlowSyncAccent = true;
		public int handGlowColor = 0xFF7DD3FC;
		public float handGlowThickness = 1.0F;
		public float handGlowIntensity = 1.0F;
		public float handGlowSmokeDensity = 1.0F;
		public String spiritWispsTargetMode = "LOCAL"; // LOCAL, ALL_PLAYERS, ATTACKED
		public boolean spiritWispsSyncAccent = true;
		public int spiritWispsColor = 0xFF7DD3FC;
		public int spiritWispsCount = 4;
		public float spiritWispsSpeed = 1.0F;
		public float spiritWispsGlowSize = 1.0F;
		public float spiritWispsGlowIntensity = 1.0F;
		public float spiritWispsAttackSeconds = 7.0F;
		public boolean spiritWispsTrail = true;
		public boolean spiritWispsHideFirstPerson = true;

		// Kill Effects
		public String killEffectsMode = "ANGEL"; // ANGEL, BLACK_HOLE, LIGHTNING, BLOOD_BURST, SOUL_RISE, SHOCKWAVE, VORTEX
		public boolean killEffectsSyncAccent = true;
		public int killEffectsColor = 0xFFFFE6A8;
		public float killEffectsDuration = 2.0F;
		public boolean killEffectsParticles = true;
		public boolean killEffectsSound = true;

		// Arrow Trails
		public boolean arrowTrailsSyncAccent = true;
		public int arrowTrailsColor = 0xFF7DD3FC;
		public boolean arrowTrailsRainbow = false;
		public float arrowTrailsLength = 0.6F;
		public float arrowTrailsWidth = 0.16F;
		public float arrowTrailsGlow = 1.0F;
		public String arrowTrailsFade = "SMOOTH"; // SMOOTH, LINEAR, TAPER
		public boolean arrowTrailsOnlyOwn = false;
		public boolean arrowTrailsHideInGround = true;
		public boolean arrowTrailsImpactWave = true;
		public String arrowTrailsImpactStyle = "SMOOTH"; // SMOOTH, MINECRAFT
		public int hitboxColor = 0xFF38BDF8;
		public int hitboxSightColor = 0xFFEF4444;
		public boolean hitboxShowSightLine = true;
		public boolean hitboxHideSelf = true;
		public boolean hitboxShowDrops = true;
		public int blockHighlightFillColor = 0x4438BDF8;
		public int blockHighlightOutlineColor = 0xFF7DD3FC;
		public boolean blockHighlightFill = true;
		public boolean blockHighlightOutline = true;
		public float blockHighlightLineWidth = 2.0F;
		public boolean blockHighlightSmooth = true; // legacy (pre-Style); SMOOTH_GLIDE replaces it
		public float blockHighlightOutlineOpacity = 1.0F;
		public float blockHighlightFillOpacity = 0.27F;
		public String blockHighlightStyle = "SMOOTH_GLIDE"; // STATIC, BREATHING, WAVE, SMOOTH_GLIDE, CORNER_BRACKETS
		public boolean blockHighlightMigrated = false;
		public float reachResetSeconds = 3.0F;
		public int reachDecimals = 2;
		public String reachResetMode = "ZERO"; // ZERO ("0.00 blocks"), DASH ("-")
		public boolean dynamicLightsHeld = true;
		public boolean dynamicLightsDrops = true;
		public float dynamicLightsStrength = 1.0F;
		public boolean itemPhysicsFlat = true;
		public float itemPhysicsScale = 1.0F;
		public boolean itemPhysicsLabels = true;
		public boolean nametagShowSelf = true;
		public boolean nametagShowPing = true;
		public boolean nametagShowHealth = true;
		public boolean nametagGlassBg = true;
		public float nametagScale = 1.0F;
		public float overlayLowFire = 0.50F; // 0.0 (hidden) .. 0.85
		public float overlayWaterAlpha = 0.35F;
		public boolean overlayHidePowderSnow = true;
		public boolean overlayHidePumpkin = true;
		public int timePreset = 6000; // 0..24000
		public boolean lockTime = true;
		public String weatherOverride = "CLEAR"; // VANILLA, CLEAR, RAIN, THUNDER
		public float fullbrightGamma = 8.0F;
		public boolean noNightVisionFlicker = true;
		public float colorSaturation = 1.25F; // 0.0..2.0
		public float particleMultiplier = 1.5F; // 0.0..5.0
		public boolean alwaysSharpnessParticles = false;
		public boolean alwaysCritParticles = false;

		// PvP & QoL (#37 - #46)
		public String crosshairPixels = defaultCrosshairPixels();
		public float crosshairPixelScale = 1.5F;
		public boolean crosshairOutline = true;
		public boolean crosshairDynamicSpread = true;
		public boolean crosshairTargetColor = true;
		public int crosshairColor = 0xFFF4F4F5;
		public int crosshairEnemyColor = 0xFFEF4444;
		public int damageTintColor = 0xFFE11D48;
		public float damageTintIntensity = 0.65F;
		public boolean shieldShowHud = true;
		public float shieldLowOffset = 0.22F; // 0.0..0.45
		public boolean freelookServerGuard = true;
		public boolean freelookInvertY = false;
		public boolean fovLockDynamic = false;
		public float fovStanding = 70.0F;
		public float fovSprintOffset = 8.0F;
		public float fovFlyOffset = 10.0F;
		public float fovBowOffset = -12.0F;
		public float fovSpeedOffset = 6.0F;
		public boolean chatGlassBackground = true;
		public boolean chatSlideAnimation = true;
		public boolean chatStackDuplicates = true;
		public boolean chatPreserveHistory = true;
		public boolean chatClickToCopy = true;
		public boolean statusBarsCompact = false;
		public String confirmDisconnectMode = "DOUBLE_CLICK"; // DOUBLE_CLICK, MODAL

		// Custom Music (Biomes & Dimensions)
		public String customMusicMode = CustomMusicManager.MODE_CUSTOM_ONLY;
		public float customMusicVolume = 0.70F;

		public Map<String, ModuleState> modules = new LinkedHashMap<>();
		public List<WaypointEntry> waypoints = new ArrayList<>();
		public List<AutotextEntry> autotexts = new ArrayList<>();
	}

	// ---- Declarative Setting Schema for ClickGUI Gear Modal ----
	public sealed interface SettingDef permits ToggleDef, SliderDef, ChoiceDef, TextDef, ColorDef, KeybindDef, ActionDef, CrosshairEditorDef {
		String label();
	}

	public record ToggleDef(String label, BooleanSupplier getter, Consumer<Boolean> setter) implements SettingDef {}
	public record SliderDef(String label, float min, float max, float step, String suffix, DoubleSupplier getter, DoubleConsumer setter) implements SettingDef {}
	public record ChoiceDef(String label, List<String> keys, List<String> names, Supplier<String> getter, Consumer<String> setter) implements SettingDef {}
	public record TextDef(String label, int maxLen, Supplier<String> getter, Consumer<String> setter) implements SettingDef {}
	public record ColorDef(String label, IntSupplier getter, IntConsumer setter, boolean allowZeroInherit) implements SettingDef {}
	public record KeybindDef(String label, IntSupplier getter, IntConsumer setter) implements SettingDef {}
	public record ActionDef(String label, Runnable action) implements SettingDef {}
	public record CrosshairEditorDef(String label) implements SettingDef {}

	private static ConfigData data = new ConfigData();
	private static boolean loaded = false;
	private static boolean sprintToggled = false;
	private static int comboCount = 0;
	private static long comboLastHitMs = 0L;
	private static int lastAttackedEntityId = -1;
	private static int lastAttackTargetId = -1;
	private static long lastAttackTargetMs = 0L;

	private static final Deque<Long> LEFT_CLICKS = new ArrayDeque<>();
	private static final Deque<Long> RIGHT_CLICKS = new ArrayDeque<>();
	private static final long[] LEFT_HIST_BUCKETS = new long[12];
	private static final long[] RIGHT_HIST_BUCKETS = new long[12];
	private static long lastBucketRollMs = 0L;
	private static final ModuleId[] ALL_MODULES = ModuleId.values();
	private static final ModuleState[] FAST_STATES = new ModuleState[ALL_MODULES.length];

	private MagneticModules() {
	}

	public static synchronized void ensureLoaded() {
		if (loaded) {
			return;
		}
		loaded = true;
		try {
			if (Files.isRegularFile(CONFIG_FILE)) {
				String raw = Files.readString(CONFIG_FILE, StandardCharsets.UTF_8);
				ConfigData parsed = GSON.fromJson(raw, ConfigData.class);
				if (parsed != null) {
					data = parsed;
				}
			}
		} catch (Exception e) {
			LOGGER.warn("Failed to read modules.json: {}", e.getMessage());
		}
		if (data.modules == null) {
			data.modules = new LinkedHashMap<>();
		}
		if (data.waypoints == null) {
			data.waypoints = new ArrayList<>();
		}
		if (data.autotexts == null) {
			data.autotexts = new ArrayList<>();
			AutotextEntry sample1 = new AutotextEntry();
			sample1.label = "GG";
			sample1.message = "gg";
			sample1.keyCode = 0;
			sample1.enabled = true;
			data.autotexts.add(sample1);
			AutotextEntry sample2 = new AutotextEntry();
			sample2.label = "Spawn";
			sample2.message = "/spawn";
			sample2.keyCode = 0;
			sample2.enabled = false;
			data.autotexts.add(sample2);
		}
		for (ModuleId m : ALL_MODULES) {
			ModuleState st = data.modules.computeIfAbsent(m.id, k -> new ModuleState(m.defaultEnabled, m.defaultHudX, m.defaultHudY));
			if (st.hudScale <= 0.1F) {
				st.hudScale = 1.0F;
			}
			FAST_STATES[m.ordinal()] = st;
		}
		if (data.customMusicMode == null || data.customMusicMode.isBlank()) {
			data.customMusicMode = CustomMusicManager.MODE_CUSTOM_ONLY;
		}
		if (Float.isNaN(data.customMusicVolume) || data.customMusicVolume < 0.0F || data.customMusicVolume > 1.0F) {
			data.customMusicVolume = 0.70F;
		}
		if (data.crosshairPixels == null || data.crosshairPixels.length() != CROSSHAIR_GRID_SIZE * CROSSHAIR_GRID_SIZE) {
			data.crosshairPixels = defaultCrosshairPixels();
		}
		if (Float.isNaN(data.crosshairPixelScale) || data.crosshairPixelScale < 0.5F || data.crosshairPixelScale > 4.0F) {
			data.crosshairPixelScale = 1.5F;
		}
		if (data.uiLanguage == null || (!data.uiLanguage.equals("en_US") && !data.uiLanguage.equals("pl_PL"))) {
			data.uiLanguage = "en_US";
		}
		data.clickGuiKeyCode = com.example.client.compat.McCompat.resolveKeyNameOrCode(data.clickGuiKeyName, data.clickGuiKeyCode, InputConstants.KEY_RSHIFT);
		data.zoomKeyCode = com.example.client.compat.McCompat.resolveKeyNameOrCode(data.zoomKeyName, data.zoomKeyCode, InputConstants.KEY_C);
		data.freelookKeyCode = com.example.client.compat.McCompat.resolveKeyNameOrCode(data.freelookKeyName, data.freelookKeyCode, InputConstants.KEY_LALT);
		data.waypointsKeyCode = com.example.client.compat.McCompat.resolveKeyNameOrCode(data.waypointsKeyName, data.waypointsKeyCode, InputConstants.KEY_B);
		data.quickWaypointKeyCode = com.example.client.compat.McCompat.resolveKeyNameOrCode(data.quickWaypointKeyName, data.quickWaypointKeyCode, InputConstants.KEY_N);
		data.clickGuiKeyName = com.example.client.compat.McCompat.keyCodeToName(data.clickGuiKeyCode, "key.keyboard.right.shift");
		data.zoomKeyName = com.example.client.compat.McCompat.keyCodeToName(data.zoomKeyCode, "key.keyboard.c");
		data.freelookKeyName = com.example.client.compat.McCompat.keyCodeToName(data.freelookKeyCode, "key.keyboard.left.alt");
		data.waypointsKeyName = com.example.client.compat.McCompat.keyCodeToName(data.waypointsKeyCode, "key.keyboard.b");
		data.quickWaypointKeyName = com.example.client.compat.McCompat.keyCodeToName(data.quickWaypointKeyCode, "key.keyboard.n");
	}

	public static final int CROSSHAIR_GRID_SIZE = 15;

	public static String defaultCrosshairPixels() {
		StringBuilder sb = new StringBuilder(CROSSHAIR_GRID_SIZE * CROSSHAIR_GRID_SIZE);
		int mid = CROSSHAIR_GRID_SIZE / 2;
		for (int y = 0; y < CROSSHAIR_GRID_SIZE; y++) {
			for (int x = 0; x < CROSSHAIR_GRID_SIZE; x++) {
				boolean on = (x == mid && Math.abs(y - mid) >= 2 && Math.abs(y - mid) <= 5)
					|| (y == mid && Math.abs(x - mid) >= 2 && Math.abs(x - mid) <= 5);
				sb.append(on ? '1' : '0');
			}
		}
		return sb.toString();
	}

	public static boolean getCrosshairPixel(int x, int y) {
		if (x < 0 || x >= CROSSHAIR_GRID_SIZE || y < 0 || y >= CROSSHAIR_GRID_SIZE) return false;
		String px = config().crosshairPixels;
		if (px == null || px.length() != CROSSHAIR_GRID_SIZE * CROSSHAIR_GRID_SIZE) return false;
		return px.charAt(y * CROSSHAIR_GRID_SIZE + x) == '1';
	}

	public static void setCrosshairPixel(int x, int y, boolean on) {
		if (x < 0 || x >= CROSSHAIR_GRID_SIZE || y < 0 || y >= CROSSHAIR_GRID_SIZE) return;
		ConfigData cfg = config();
		if (cfg.crosshairPixels == null || cfg.crosshairPixels.length() != CROSSHAIR_GRID_SIZE * CROSSHAIR_GRID_SIZE) {
			cfg.crosshairPixels = defaultCrosshairPixels();
		}
		int idx = y * CROSSHAIR_GRID_SIZE + x;
		char target = on ? '1' : '0';
		if (cfg.crosshairPixels.charAt(idx) != target) {
			char[] arr = cfg.crosshairPixels.toCharArray();
			arr[idx] = target;
			cfg.crosshairPixels = new String(arr);
			save();
		}
	}

	public static void clearCrosshairPixels() {
		config().crosshairPixels = "0".repeat(CROSSHAIR_GRID_SIZE * CROSSHAIR_GRID_SIZE);
		save();
	}

	public static void resetCrosshairPixels() {
		config().crosshairPixels = defaultCrosshairPixels();
		save();
	}

	public static synchronized void save() {
		ensureLoaded();
		try {
			Files.createDirectories(CONFIG_FILE.getParent());
			Files.writeString(CONFIG_FILE, GSON.toJson(data), StandardCharsets.UTF_8);
		} catch (Exception e) {
			LOGGER.warn("Failed to save modules.json: {}", e.getMessage());
		}
	}

	public static ConfigData config() {
		ensureLoaded();
		return data;
	}

	public static ModuleState state(ModuleId id) {
		ensureLoaded();
		ModuleState st = FAST_STATES[id.ordinal()];
		if (st == null) {
			st = data.modules.computeIfAbsent(id.id, k -> new ModuleState(id.defaultEnabled, id.defaultHudX, id.defaultHudY));
			FAST_STATES[id.ordinal()] = st;
		}
		return st;
	}

	public static boolean isEnabled(ModuleId id) {
		return state(id).enabled;
	}

	public static void setEnabled(ModuleId id, boolean enabled) {
		state(id).enabled = enabled;
		if (id == ModuleId.CUSTOM_MUSIC && !enabled) {
			CustomMusicManager.fadeOutAll();
		}
		save();
	}

	public static void toggle(ModuleId id) {
		ModuleState st = state(id);
		st.enabled = !st.enabled;
		if (id == ModuleId.CUSTOM_MUSIC && !st.enabled) {
			CustomMusicManager.fadeOutAll();
		}
		save();
	}

	public static void setHudPos(ModuleId id, float x, float y) {
		ModuleState st = state(id);
		st.hudX = x;
		st.hudY = y;
	}

	public static float hudScale(ModuleId id) {
		float s = state(id).hudScale;
		return s < 0.5F ? 1.0F : Math.min(2.0F, s);
	}

	public static int resolveWidgetAccent(ModuleId id, int globalAccent) {
		int custom = state(id).accentColor;
		return (custom & 0x00FFFFFF) != 0 ? (0xFF000000 | custom) : globalAccent;
	}

	public static boolean shouldCaptureRealtimeHudBlur() {
		return shouldCaptureRealtimeHudBlur(false);
	}

	public static boolean shouldCaptureRealtimeHudBlur(boolean chatScreenOpen) {
		if (!config().hudRealTimeBlur) {
			return false;
		}
		if (isModernHotbarEnabled() || (chatScreenOpen && isEnabled(ModuleId.CHAT_VISUALS) && config().chatGlassBackground)) {
			return true;
		}
		for (ModuleId m : ALL_MODULES) {
			if (m.hasHudWidget && isEnabled(m)) {
				ModuleState st = state(m);
				if (st.showBackground && st.useBlur) {
					return true;
				}
			}
		}
		return false;
	}

	public static boolean shouldCaptureStrongHudBlur() {
		return shouldCaptureStrongHudBlur(false);
	}

	public static boolean shouldCaptureStrongHudBlur(boolean chatScreenOpen) {
		if (!config().hudRealTimeBlur) {
			return false;
		}
		return (chatScreenOpen && isEnabled(ModuleId.CHAT_VISUALS) && config().chatGlassBackground)
			|| (isEnabled(ModuleId.SCOREBOARD_HUD) && state(ModuleId.SCOREBOARD_HUD).useBlur);
	}

	public static boolean isModernHotbarEnabled() {
		return isEnabled(ModuleId.MODERN_HOTBAR_INV) && config().modernHotbarBlur;
	}

	public static boolean isModernInventoryEnabled() {
		return isEnabled(ModuleId.MODERN_HOTBAR_INV) && config().modernInventoryBlur;
	}

	public static boolean isSprintToggled() {
		return sprintToggled;
	}

	public static void setSprintToggled(boolean sprintToggled) {
		MagneticModules.sprintToggled = sprintToggled;
	}

	// ---- Reach Tracking ----
	private static double lastReach = -1.0;
	private static long lastReachMs = 0L;

	/** Records an attack distance (eye → closest point of the target's hitbox, in blocks). */
	public static void recordReach(double distance) {
		lastReach = distance;
		lastReachMs = System.currentTimeMillis();
	}

	/** Last measured reach, or -1 once the configured reset timeout has elapsed since the last hit. */
	public static double getReach() {
		if (lastReach < 0.0) {
			return -1.0;
		}
		long timeoutMs = Math.round(net.minecraft.util.Mth.clamp(config().reachResetSeconds, 0.5F, 30.0F) * 1000.0F);
		if (System.currentTimeMillis() - lastReachMs > timeoutMs) {
			lastReach = -1.0;
		}
		return lastReach;
	}

	// ---- Combo & CPS Tracking ----
	public static void recordAttackHit(int entityId) {
		long now = System.currentTimeMillis();
		if (lastAttackedEntityId != entityId && now - comboLastHitMs > 3000L) {
			comboCount = 1;
		} else {
			comboCount++;
		}
		lastAttackedEntityId = entityId;
		comboLastHitMs = now;
		lastAttackTargetId = entityId;
		lastAttackTargetMs = now;
	}

	/** Entity id of the last entity attacked by the local player (-1 if none). */
	public static int lastAttackTargetId() {
		return lastAttackTargetId;
	}

	/** Wall-clock time (ms) of the last attack on {@link #lastAttackTargetId()}. */
	public static long lastAttackTargetMs() {
		return lastAttackTargetMs;
	}

	public static void recordDamageTaken() {
		comboCount = 0;
	}

	public static int getComboCount() {
		if (comboCount > 0 && System.currentTimeMillis() - comboLastHitMs > 4500L) {
			comboCount = 0;
		}
		return comboCount;
	}

	public static void recordClick(int button) {
		long now = System.currentTimeMillis();
		rollHistoryBuckets(now);
		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			synchronized (LEFT_CLICKS) {
				LEFT_CLICKS.addLast(now);
				LEFT_HIST_BUCKETS[LEFT_HIST_BUCKETS.length - 1]++;
			}
		} else if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
			synchronized (RIGHT_CLICKS) {
				RIGHT_CLICKS.addLast(now);
				RIGHT_HIST_BUCKETS[RIGHT_HIST_BUCKETS.length - 1]++;
			}
		}
	}

	private static void rollHistoryBuckets(long now) {
		if (lastBucketRollMs == 0L) {
			lastBucketRollMs = now;
			return;
		}
		long steps = (now - lastBucketRollMs) / 160L;
		if (steps <= 0L) {
			return;
		}
		int shift = (int) Math.min(LEFT_HIST_BUCKETS.length, steps);
		synchronized (LEFT_CLICKS) {
			for (int s = 0; s < shift; s++) {
				System.arraycopy(LEFT_HIST_BUCKETS, 1, LEFT_HIST_BUCKETS, 0, LEFT_HIST_BUCKETS.length - 1);
				LEFT_HIST_BUCKETS[LEFT_HIST_BUCKETS.length - 1] = 0L;
				System.arraycopy(RIGHT_HIST_BUCKETS, 1, RIGHT_HIST_BUCKETS, 0, RIGHT_HIST_BUCKETS.length - 1);
				RIGHT_HIST_BUCKETS[RIGHT_HIST_BUCKETS.length - 1] = 0L;
			}
		}
		lastBucketRollMs += steps * 160L;
	}

	public static int[] getCpsHistogramBars() {
		rollHistoryBuckets(System.currentTimeMillis());
		int[] out = new int[LEFT_HIST_BUCKETS.length];
		synchronized (LEFT_CLICKS) {
			for (int i = 0; i < out.length; i++) {
				out[i] = (int) (LEFT_HIST_BUCKETS[i] + RIGHT_HIST_BUCKETS[i]);
			}
		}
		return out;
	}

	public static int getLeftCps() {
		return countRecent(LEFT_CLICKS);
	}

	public static int getRightCps() {
		return countRecent(RIGHT_CLICKS);
	}

	private static int countRecent(Deque<Long> deque) {
		long cutoff = System.currentTimeMillis() - 1000L;
		synchronized (deque) {
			while (!deque.isEmpty() && deque.peekFirst() < cutoff) {
				deque.removeFirst();
			}
			return deque.size();
		}
	}

	// ---- Full Per-Module Gear Settings Descriptor ----
	public static List<SettingDef> settingsFor(ModuleId id) {
		ConfigData cfg = config();
		ModuleState st = state(id);
		List<SettingDef> list = new ArrayList<>();
		list.add(new ToggleDef(tr("Module Enabled", "Moduł aktywny"), () -> st.enabled, val -> { st.enabled = val; save(); }));

		if (id.hasHudWidget) {
			list.add(new ToggleDef(tr("HUD Panel Background", "Tło panelu HUD"), () -> st.showBackground, val -> { st.showBackground = val; save(); }));
			list.add(new ToggleDef(tr("Background Blur", "Rozmycie tła"), () -> st.useBlur, val -> { st.useBlur = val; save(); }));
			list.add(new SliderDef(tr("Widget Scale", "Skala widgetu"), 0.6F, 2.0F, 0.05F, "x", () -> st.hudScale, val -> { st.hudScale = (float) val; save(); }));
			list.add(new ColorDef(tr("Accent Color", "Kolor akcentu"), () -> st.accentColor, col -> { st.accentColor = col; save(); }, true));
		}

		switch (id) {
			case ARMOR_STATUS -> {
				list.add(new ChoiceDef(tr("Durability Format", "Format trwałości"), List.of("BOTH", "PERCENT", "VALUE", "BAR"),
					List.of(tr("Bar + %", "Pasek + %"), tr("Percent", "Procenty"), tr("Value", "Liczba"), tr("Bar Only", "Tylko pasek")),
					() -> cfg.armorMode, v -> { cfg.armorMode = v; save(); }));
				list.add(new ToggleDef(tr("Show Held Item", "Pokazuj przedmiot w ręku"), () -> cfg.armorShowHand, v -> { cfg.armorShowHand = v; save(); }));
			}
			case POTION_EFFECTS -> list.add(new ChoiceDef(tr("Effects Layout", "Układ efektów"), List.of("CLASSIC", "COMPACT"),
				List.of(tr("Classic (name + time)", "Klasyczny (nazwa + czas)"), tr("Compact (icon + time)", "Kompaktowy (ikona + czas)")),
				() -> cfg.potionMode, v -> { cfg.potionMode = v; save(); }));
			case POSITION_HUD -> {
				list.add(new ToggleDef(tr("Nether / Overworld Converter (8x)", "Przelicznik Nether / Overworld (8x)"), () -> cfg.positionShowNether, v -> { cfg.positionShowNether = v; save(); }));
				list.add(new ToggleDef(tr("Show Facing Direction", "Pokazuj kierunek patrzenia"), () -> cfg.positionShowDirection, v -> { cfg.positionShowDirection = v; save(); }));
			}
			case BOSS_BAR -> list.add(new ToggleDef(tr("Hide Boss Bar Background & Border", "Ukryj tło i ramkę paska Bossa"), () -> cfg.bossBarHideBackground, v -> { cfg.bossBarHideBackground = v; save(); }));
			case REACH_DISPLAY -> {
				list.add(new SliderDef(tr("Reset After", "Reset po"), 0.5F, 15.0F, 0.5F, " s",
					() -> cfg.reachResetSeconds, v -> { cfg.reachResetSeconds = (float) v; save(); }));
				list.add(new SliderDef(tr("Decimal Places", "Miejsca po przecinku"), 0.0F, 3.0F, 1.0F, "",
					() -> cfg.reachDecimals, v -> { cfg.reachDecimals = (int) Math.round(v); save(); }));
				list.add(new ChoiceDef(tr("When Reset", "Po resecie"),
					List.of("ZERO", "DASH"),
					List.of(tr("Show 0.00 blocks", "Pokaż 0.00 bloku"), tr("Show -", "Pokaż -")),
					() -> cfg.reachResetMode, v -> { cfg.reachResetMode = v; save(); }));
			}
			case CPS -> list.add(new ToggleDef(tr("Live Mini Bar Chart", "Mini wykres słupkowy na żywo"), () -> cfg.cpsShowChart, v -> { cfg.cpsShowChart = v; save(); }));
			case KEYSTROKES -> list.add(new ToggleDef(tr("LMB / RMB Row with CPS", "Rząd LPM / PPM z CPS"), () -> cfg.keystrokesShowMouse, v -> { cfg.keystrokesShowMouse = v; save(); }));
			case CUSTOM_IMAGE -> {
				list.add(new TextDef(tr("PNG File (~/.magnetic-client/hud-images/)", "Plik PNG (~/.magnetic-client/hud-images/)"), 48, () -> cfg.customImageFile, v -> { cfg.customImageFile = v; save(); }));
				list.add(new SliderDef(tr("Image Width", "Szerokość obrazu"), 32.0F, 240.0F, 4.0F, " px", () -> cfg.customImageWidth, v -> { cfg.customImageWidth = (float) v; save(); }));
				list.add(new SliderDef(tr("Opacity", "Przezroczystość"), 0.1F, 1.0F, 0.05F, "%", () -> cfg.customImageOpacity * 100.0F, v -> { cfg.customImageOpacity = (float) (v / 100.0); save(); }));
			}
			case CUSTOM_TEXT -> list.add(new TextDef(tr("Text ({fps}, {ping}, {x}, {y}, {z}, {biome}, {time}, {speed})", "Tekst ({fps}, {ping}, {x}, {y}, {z}, {biome}, {time}, {speed})"), 96,
				() -> cfg.customTextFormat, v -> { cfg.customTextFormat = v; save(); }));
			case DIRECTION_HUD -> list.add(new ToggleDef(tr("Waypoint Markers on Compass", "Znaczniki Waypointów na kompasie"), () -> cfg.directionShowWaypoints, v -> { cfg.directionShowWaypoints = v; save(); }));
			case FACING_HUD -> list.add(new ToggleDef(tr("Show Axis (+/-X, +/-Z)", "Pokazuj oś (+/-X, +/-Z)"), () -> cfg.facingShowAxis, v -> { cfg.facingShowAxis = v; save(); }));
			case TNT_COUNTDOWN -> list.add(new ToggleDef(tr("Floating 3D Label Above TNT", "Pływająca etykieta 3D nad TNT"), () -> cfg.tntShow3dLabel, v -> { cfg.tntShow3dLabel = v; save(); }));
			case SPEEDOMETER -> list.add(new ChoiceDef(tr("Speed Measurement", "Pomiar prędkości"), List.of("HORIZONTAL", "TOTAL_3D"),
				List.of(tr("Horizontal (XZ m/s)", "Pozioma (XZ m/s)"), tr("Full 3D (XYZ m/s)", "Pełna 3D (XYZ m/s)")),
				() -> cfg.speedometerMode, v -> { cfg.speedometerMode = v; save(); }));
			case SATURATION_HUD -> list.add(new ToggleDef(tr("Show Exhaustion Indicator", "Pokazuj wskaźnik Exhaustion"), () -> cfg.saturationShowExhaustion, v -> { cfg.saturationShowExhaustion = v; save(); }));
			case SCOREBOARD_HUD -> list.add(new ToggleDef(tr("Hide Red Score Numbers", "Ukryj czerwone liczby punktów"), () -> cfg.scoreboardHideNumbers, v -> { cfg.scoreboardHideNumbers = v; save(); }));
			case SCREENSHOT_PREVIEW -> {
				list.add(new SliderDef(tr("Preview Display Duration", "Czas widoczności miniatury"), 2.0F, 10.0F, 0.5F, " s", () -> cfg.screenshotDurationSec, v -> { cfg.screenshotDurationSec = (float) v; save(); }));
				list.add(new ToggleDef(tr("Auto-Copy PNG to Clipboard", "Auto-kopiuj PNG do schowka"), () -> cfg.screenshotCopyClipboard, v -> { cfg.screenshotCopyClipboard = v; save(); }));
			}
			case SERVER_ADDRESS -> {
				list.add(new ToggleDef(tr("Show Ping (ms)", "Pokazuj ping (ms)"), () -> cfg.serverAddressShowPing, v -> { cfg.serverAddressShowPing = v; save(); }));
				list.add(new ToggleDef(tr("Streamer Mode (Hide Server IP)", "Tryb Streamera (ukryj IP serwera)"), () -> cfg.serverAddressStreamerHide, v -> { cfg.serverAddressStreamerHide = v; save(); }));
			}
			case PLAYER_HEAD -> list.add(new ToggleDef(tr("Show Player Name Beside Head", "Wyświetlaj nick obok głowy"), () -> cfg.playerHeadShowName, v -> { cfg.playerHeadShowName = v; save(); }));
			case MOUSE_STROKES -> list.add(new SliderDef(tr("Motion Vector Sensitivity", "Czułość wykresu ruchu"), 0.3F, 3.0F, 0.1F, "x", () -> cfg.mouseStrokesSensitivity, v -> { cfg.mouseStrokesSensitivity = (float) v; save(); }));
			case WAYPOINTS -> {
				list.add(new KeybindDef(tr("Quick Waypoint at Position", "Szybki waypoint w pozycji gracza"), () -> cfg.quickWaypointKeyCode, k -> { cfg.quickWaypointKeyCode = k; cfg.quickWaypointKeyName = com.example.client.compat.McCompat.keyCodeToName(k, "key.keyboard.n"); save(); MagneticKeybinds.syncKeyMappingFromConfig(); }));
				list.add(new ToggleDef(tr("Auto-Waypoint on Death", "Auto-waypoint po śmierci"), () -> cfg.waypointAutoDeath, v -> { cfg.waypointAutoDeath = v; save(); }));
				list.add(new ToggleDef(tr("Vertical 3D Beacon Beam", "Pionowa wiązka światła 3D"), () -> cfg.waypointBeaconBeam, v -> { cfg.waypointBeaconBeam = v; save(); }));
				list.add(new SliderDef(tr("Max Label Distance", "Maks. zasięg etykiet"), 100.0F, 5000.0F, 100.0F, " m", () -> cfg.waypointMaxDistance, v -> { cfg.waypointMaxDistance = (float) v; save(); }));
			}
			case LOOT_BEAMS -> {
				list.add(new ChoiceDef(tr("Item Filter", "Filtr przedmiotów"), List.of("ALL", "ALL_RARE", "ENCHANTED_ONLY"),
					List.of(tr("All Drops", "Wszystkie dropy"), tr("Rare / Armor / Tools / Ores", "Rzadkie / Zbroje / Narzędzia / Surowce"), tr("Enchanted & Epic Only", "Tylko zaklęte i epickie")),
					() -> cfg.lootBeamRarityMode, v -> { cfg.lootBeamRarityMode = v; save(); }));
				list.add(new SliderDef(tr("Beam Height", "Wysokość wiązki"), 1.5F, 8.0F, 0.25F, " m", () -> cfg.lootBeamHeight, v -> { cfg.lootBeamHeight = (float) v; save(); }));
				list.add(new SliderDef(tr("Beam Opacity", "Przezroczystość wiązki"), 20.0F, 100.0F, 5.0F, "%", () -> cfg.lootBeamAlpha * 100.0F, v -> { cfg.lootBeamAlpha = (float) (v / 100.0); save(); }));
			}
			case HITBOXES -> {
				list.add(new ColorDef(tr("Hitbox Color", "Kolor hitboxa"), () -> cfg.hitboxColor, c -> { cfg.hitboxColor = c; save(); }, false));
				list.add(new ColorDef(tr("Sight Line Color", "Kolor linii wzroku"), () -> cfg.hitboxSightColor, c -> { cfg.hitboxSightColor = c; save(); }, false));
				list.add(new ToggleDef(tr("Draw Entity Sight Line", "Rysuj linię wzroku bytu"), () -> cfg.hitboxShowSightLine, v -> { cfg.hitboxShowSightLine = v; save(); }));
				list.add(new ToggleDef(tr("Hide Own Hitbox", "Ukryj własny hitbox"), () -> cfg.hitboxHideSelf, v -> { cfg.hitboxHideSelf = v; save(); }));
				list.add(new ToggleDef(tr("Show Dropped Item Hitboxes", "Pokazuj hitboxy dropów"), () -> cfg.hitboxShowDrops, v -> { cfg.hitboxShowDrops = v; save(); }));
			}
			case BLOCK_HIGHLIGHT -> {
				list.add(new ChoiceDef(tr("Style", "Styl"),
					List.of("STATIC", "BREATHING", "WAVE", "SMOOTH_GLIDE", "CORNER_BRACKETS"),
					List.of(tr("Static", "Statyczny"), tr("Breathing", "Oddychanie"), tr("Wave", "Fala"),
						tr("Smooth Glide", "Płynny poślizg"), tr("Corner Brackets", "Narożniki")),
					() -> cfg.blockHighlightStyle, v -> { cfg.blockHighlightStyle = v; save(); }));
				list.add(new ColorDef(tr("Outline Color", "Kolor ramki"), () -> cfg.blockHighlightOutlineColor, c -> { cfg.blockHighlightOutlineColor = c; save(); }, false));
				list.add(new SliderDef(tr("Outline Opacity", "Krycie ramki"), 0.0F, 100.0F, 1.0F, "%",
					() -> cfg.blockHighlightOutlineOpacity * 100.0F, v -> { cfg.blockHighlightOutlineOpacity = (float) (v / 100.0); save(); }));
				list.add(new ColorDef(tr("Fill Color", "Kolor wypełnienia"), () -> cfg.blockHighlightFillColor, c -> { cfg.blockHighlightFillColor = c; save(); }, false));
				list.add(new SliderDef(tr("Fill Opacity", "Krycie wypełnienia"), 0.0F, 100.0F, 1.0F, "%",
					() -> cfg.blockHighlightFillOpacity * 100.0F, v -> { cfg.blockHighlightFillOpacity = (float) (v / 100.0); save(); }));
				list.add(new SliderDef(tr("Line Thickness", "Grubość linii"), 1.0F, 5.0F, 0.25F, " px", () -> cfg.blockHighlightLineWidth, v -> { cfg.blockHighlightLineWidth = (float) v; save(); }));
			}
			case DYNAMIC_LIGHTS -> {
				list.add(new ToggleDef(tr("Held Light Sources", "Źródła światła w rękach"), () -> cfg.dynamicLightsHeld, v -> { cfg.dynamicLightsHeld = v; save(); }));
				list.add(new ToggleDef(tr("Dropped Torches / Lanterns", "Upuszczone pochodnie / latarnie"), () -> cfg.dynamicLightsDrops, v -> { cfg.dynamicLightsDrops = v; save(); }));
				list.add(new SliderDef(tr("Local Light Strength", "Moc lokalnego światła"), 0.3F, 1.5F, 0.05F, "x", () -> cfg.dynamicLightsStrength, v -> { cfg.dynamicLightsStrength = (float) v; save(); }));
			}
			case ITEM_PHYSICS -> {
				list.add(new ToggleDef(tr("Flat Item Drops", "Płaskie leżenie przedmiotów"), () -> cfg.itemPhysicsFlat, v -> { cfg.itemPhysicsFlat = v; save(); }));
				list.add(new SliderDef(tr("Dropped Item Scale", "Skala dropów na ziemi"), 0.5F, 2.0F, 0.05F, "x", () -> cfg.itemPhysicsScale, v -> { cfg.itemPhysicsScale = (float) v; save(); }));
				list.add(new ToggleDef(tr("Name & Count Labels Above Items", "Etykieta nazwy i ilości nad itemem"), () -> cfg.itemPhysicsLabels, v -> { cfg.itemPhysicsLabels = v; save(); }));
			}
			case NAMETAGS -> {
				list.add(new ToggleDef(tr("Show Own Nametag in F5", "Pokazuj własny nick w F5"), () -> cfg.nametagShowSelf, v -> { cfg.nametagShowSelf = v; save(); }));
				list.add(new ToggleDef(tr("Show Player Ping", "Pokazuj ping gracza"), () -> cfg.nametagShowPing, v -> { cfg.nametagShowPing = v; save(); }));
				list.add(new ToggleDef(tr("Show Health (HP)", "Pokazuj zdrowie (HP)"), () -> cfg.nametagShowHealth, v -> { cfg.nametagShowHealth = v; save(); }));
				list.add(new ToggleDef(tr("Glass Pill Background", "Szklane tło pigułki"), () -> cfg.nametagGlassBg, v -> { cfg.nametagGlassBg = v; save(); }));
				list.add(new SliderDef(tr("Nametag Scale", "Skala nicków"), 0.7F, 1.6F, 0.05F, "x", () -> cfg.nametagScale, v -> { cfg.nametagScale = (float) v; save(); }));
			}
			case OVERLAYS -> {
				list.add(new SliderDef(tr("Fire Overlay Height (Low Fire)", "Wysokość ognia (Low Fire)"), 0.0F, 85.0F, 5.0F, "%", () -> cfg.overlayLowFire * 100.0F, v -> { cfg.overlayLowFire = (float) (v / 100.0); save(); }));
				list.add(new SliderDef(tr("Underwater Overlay Opacity", "Przezroczystość pod wodą"), 0.0F, 100.0F, 5.0F, "%", () -> cfg.overlayWaterAlpha * 100.0F, v -> { cfg.overlayWaterAlpha = (float) (v / 100.0); save(); }));
				list.add(new ToggleDef(tr("Hide Powder Snow Overlay", "Ukryj nakładkę sypkiego śniegu"), () -> cfg.overlayHidePowderSnow, v -> { cfg.overlayHidePowderSnow = v; save(); }));
				list.add(new ToggleDef(tr("Hide Carved Pumpkin Overlay", "Ukryj nakładkę dyni na głowie"), () -> cfg.overlayHidePumpkin, v -> { cfg.overlayHidePumpkin = v; save(); }));
			}
			case TIME_WEATHER_CHANGER -> {
				list.add(new ToggleDef(tr("Lock Time Locally", "Blokuj czas lokalnie"), () -> cfg.lockTime, v -> { cfg.lockTime = v; save(); }));
				list.add(new SliderDef(tr("Time of Day (0-24000)", "Pora dnia (0-24000)"), 0.0F, 24000.0F, 500.0F, "", () -> cfg.timePreset, v -> { cfg.timePreset = (int) Math.round(v); save(); }));
				list.add(new ChoiceDef(tr("Client Weather", "Lokalna pogoda"), List.of("VANILLA", "CLEAR", "RAIN", "THUNDER"),
					List.of(tr("Server Default", "Domyślna z serwera"), tr("Clear Sky", "Czyste niebo"), tr("Rain / Snow", "Deszcz / Śnieg"), tr("Thunder", "Burza")),
					() -> cfg.weatherOverride, v -> { cfg.weatherOverride = v; save(); }));
			}
			case FULLBRIGHT -> {
				list.add(new SliderDef(tr("Fullbright Brightness", "Jasność Fullbright"), 1.0F, 15.0F, 0.5F, "", () -> cfg.fullbrightGamma, v -> { cfg.fullbrightGamma = (float) v; save(); }));
				list.add(new ToggleDef(tr("No Night Vision Flicker (<10s)", "Brak migotania Night Vision (<10s)"), () -> cfg.noNightVisionFlicker, v -> { cfg.noNightVisionFlicker = v; save(); }));
			}
			case COLOR_SATURATION -> list.add(new SliderDef(tr("Color Saturation", "Nasycenie barw"), 0.0F, 200.0F, 5.0F, "%", () -> cfg.colorSaturation * 100.0F, v -> { cfg.colorSaturation = (float) (v / 100.0); save(); }));
			case PARTICLES -> {
				list.add(new SliderDef(tr("Particle Multiplier", "Mnożnik cząsteczek"), 0.0F, 5.0F, 0.5F, "x", () -> cfg.particleMultiplier, v -> { cfg.particleMultiplier = (float) v; save(); }));
				list.add(new ToggleDef(tr("Always Sharpness Particles", "Zawsze cząsteczki Sharpness"), () -> cfg.alwaysSharpnessParticles, v -> { cfg.alwaysSharpnessParticles = v; save(); }));
				list.add(new ToggleDef(tr("Always Crit Particles", "Zawsze cząsteczki Crit"), () -> cfg.alwaysCritParticles, v -> { cfg.alwaysCritParticles = v; save(); }));
			}
			case SMOOTH_VISUALS -> {
				list.add(new ToggleDef(tr("Smooth Camera Sneak (180 ms)", "Płynne kucanie kamery (180 ms)"), () -> cfg.smoothSneak, v -> { cfg.smoothSneak = v; save(); }));
				list.add(new ToggleDef(tr("Classic 1.7 Blockhit Animations", "Klasyczne animacje blokowania 1.7"), () -> cfg.oldBlockHitVisual, v -> { cfg.oldBlockHitVisual = v; save(); }));
			}
			case HAND_GLOW -> {
				list.add(new ToggleDef(tr("Sync With Client Accent", "Synchronizuj z kolorem akcentu"),
					() -> cfg.handGlowSyncAccent, v -> { cfg.handGlowSyncAccent = v; save(); }));
				if (!cfg.handGlowSyncAccent) {
					list.add(new ColorDef(tr("Glow Color", "Kolor poświaty"), () -> cfg.handGlowColor,
						c -> { cfg.handGlowColor = 0xFF000000 | c; save(); }, false));
				}
				list.add(new SliderDef(tr("Contour Thickness", "Grubość obwodu"), 0.25F, 3.0F, 0.05F, "x",
					() -> cfg.handGlowThickness, v -> { cfg.handGlowThickness = (float) v; save(); }));
				list.add(new SliderDef(tr("Contour Intensity", "Intensywność obwodu"), 0.0F, 3.0F, 0.05F, "x",
					() -> cfg.handGlowIntensity, v -> { cfg.handGlowIntensity = (float) v; save(); }));
				list.add(new SliderDef(tr("Motion Smoke Density", "Gęstość dymu przy ruchu"), 0.0F, 3.0F, 0.05F, "x",
					() -> cfg.handGlowSmokeDensity, v -> { cfg.handGlowSmokeDensity = (float) v; save(); }));
			}
			case KILL_EFFECTS -> {
				list.add(new ChoiceDef(tr("Mode", "Tryb"),
					List.of("ANGEL", "BLACK_HOLE", "LIGHTNING", "BLOOD_BURST", "SOUL_RISE", "SHOCKWAVE", "VORTEX"),
					List.of(tr("Angel", "Anioł"), tr("Black Hole", "Czarna dziura"), tr("Lightning Strike", "Uderzenie pioruna"),
						tr("Blood Burst", "Eksplozja krwi"), tr("Soul Rise", "Ulatująca dusza"),
						tr("Explosion Shockwave", "Fala uderzeniowa"), tr("Vortex Swirl", "Wir")),
					() -> cfg.killEffectsMode, v -> { cfg.killEffectsMode = v; save(); }));
				list.add(new ToggleDef(tr("Accent Color Sync", "Synchronizuj z kolorem akcentu"),
					() -> cfg.killEffectsSyncAccent, v -> { cfg.killEffectsSyncAccent = v; save(); }));
				if (!cfg.killEffectsSyncAccent) {
					list.add(new ColorDef(tr("Custom Color", "Własny kolor"), () -> cfg.killEffectsColor,
						c -> { cfg.killEffectsColor = 0xFF000000 | c; save(); }, false));
				}
				list.add(new SliderDef(tr("Duration", "Czas trwania"), 1.0F, 3.0F, 0.1F, " s",
					() -> cfg.killEffectsDuration, v -> { cfg.killEffectsDuration = (float) v; save(); }));
				list.add(new ToggleDef(tr("Particles", "Cząsteczki"),
					() -> cfg.killEffectsParticles, v -> { cfg.killEffectsParticles = v; save(); }));
				list.add(new ToggleDef(tr("Sound Effect", "Efekt dźwiękowy"),
					() -> cfg.killEffectsSound, v -> { cfg.killEffectsSound = v; save(); }));
			}
			case ARROW_TRAILS -> {
				list.add(new ToggleDef(tr("Sync With Client Accent", "Synchronizuj z kolorem akcentu"),
					() -> cfg.arrowTrailsSyncAccent, v -> { cfg.arrowTrailsSyncAccent = v; save(); }));
				if (!cfg.arrowTrailsSyncAccent) {
					list.add(new ColorDef(tr("Trail Color", "Kolor smugi"), () -> cfg.arrowTrailsColor,
						c -> { cfg.arrowTrailsColor = 0xFF000000 | c; save(); }, false));
				}
				list.add(new ToggleDef(tr("Rainbow Gradient", "Tęczowy gradient"),
					() -> cfg.arrowTrailsRainbow, v -> { cfg.arrowTrailsRainbow = v; save(); }));
				list.add(new ChoiceDef(tr("Fade Style", "Styl zanikania"),
					List.of("SMOOTH", "LINEAR", "TAPER"),
					List.of(tr("Smooth", "Płynny"), tr("Linear", "Liniowy"), tr("Taper (thin tail)", "Zwężający (cienki ogon)")),
					() -> cfg.arrowTrailsFade, v -> { cfg.arrowTrailsFade = v; save(); }));
				list.add(new SliderDef(tr("Trail Length", "Długość smugi"), 0.15F, 2.0F, 0.05F, " s",
					() -> cfg.arrowTrailsLength, v -> { cfg.arrowTrailsLength = (float) v; save(); }));
				list.add(new SliderDef(tr("Trail Width", "Szerokość smugi"), 0.04F, 0.4F, 0.01F, "",
					() -> cfg.arrowTrailsWidth, v -> { cfg.arrowTrailsWidth = (float) v; save(); }));
				list.add(new SliderDef(tr("Glow Intensity", "Intensywność poświaty"), 0.2F, 2.0F, 0.05F, "x",
					() -> cfg.arrowTrailsGlow, v -> { cfg.arrowTrailsGlow = (float) v; save(); }));
				list.add(new ToggleDef(tr("Only My Arrows", "Tylko moje strzały"),
					() -> cfg.arrowTrailsOnlyOwn, v -> { cfg.arrowTrailsOnlyOwn = v; save(); }));
				list.add(new ToggleDef(tr("Fade Out When Stuck", "Zanikaj po wbiciu się"),
					() -> cfg.arrowTrailsHideInGround, v -> { cfg.arrowTrailsHideInGround = v; save(); }));
				list.add(new ToggleDef(tr("Block Impact Wave", "Fala przy trafieniu w blok"),
					() -> cfg.arrowTrailsImpactWave, v -> { cfg.arrowTrailsImpactWave = v; save(); }));
				if (cfg.arrowTrailsImpactWave) {
					list.add(new ChoiceDef(tr("Wave Style", "Styl fali"),
						List.of("SMOOTH", "MINECRAFT"),
						List.of(tr("Smooth", "Płynna"), tr("Minecraft (Pixelated)", "Minecraft (pikselowa)")),
						() -> cfg.arrowTrailsImpactStyle, v -> { cfg.arrowTrailsImpactStyle = v; save(); }));
				}
			}
			case SPIRIT_WISPS -> {
				list.add(new ChoiceDef(tr("Target Mode", "Tryb celu"),
					List.of("LOCAL", "ALL_PLAYERS", "ATTACKED"),
					List.of(tr("Local Player", "Tylko gracz"), tr("All Players", "Wszyscy gracze"), tr("Attacked Target", "Ostatnio uderzony cel")),
					() -> cfg.spiritWispsTargetMode, v -> { cfg.spiritWispsTargetMode = v; save(); }));
				if ("ATTACKED".equals(cfg.spiritWispsTargetMode)) {
					list.add(new SliderDef(tr("Follow Target For", "Śledź cel przez"), 3.0F, 15.0F, 0.5F, " s",
						() -> cfg.spiritWispsAttackSeconds, v -> { cfg.spiritWispsAttackSeconds = (float) v; save(); }));
				}
				list.add(new ToggleDef(tr("Sync With Client Accent", "Synchronizuj z kolorem akcentu"),
					() -> cfg.spiritWispsSyncAccent, v -> { cfg.spiritWispsSyncAccent = v; save(); }));
				if (!cfg.spiritWispsSyncAccent) {
					list.add(new ColorDef(tr("Wisp Color", "Kolor duszków"), () -> cfg.spiritWispsColor,
						c -> { cfg.spiritWispsColor = 0xFF000000 | c; save(); }, false));
				}
				list.add(new SliderDef(tr("Wisp Count", "Liczba duszków"), 2.0F, 8.0F, 1.0F, "",
					() -> cfg.spiritWispsCount, v -> { cfg.spiritWispsCount = (int) Math.round(v); save(); }));
				list.add(new SliderDef(tr("Orbit Speed", "Prędkość orbity"), 0.25F, 3.0F, 0.05F, "x",
					() -> cfg.spiritWispsSpeed, v -> { cfg.spiritWispsSpeed = (float) v; save(); }));
				list.add(new SliderDef(tr("Glow Size", "Rozmiar poświaty"), 0.25F, 2.5F, 0.05F, "x",
					() -> cfg.spiritWispsGlowSize, v -> { cfg.spiritWispsGlowSize = (float) v; save(); }));
				list.add(new SliderDef(tr("Glow Intensity", "Intensywność poświaty"), 0.2F, 2.0F, 0.05F, "x",
					() -> cfg.spiritWispsGlowIntensity, v -> { cfg.spiritWispsGlowIntensity = (float) v; save(); }));
				list.add(new ToggleDef(tr("Ribbon Motion Trail", "Smuga ruchu (ribbon trail)"),
					() -> cfg.spiritWispsTrail, v -> { cfg.spiritWispsTrail = v; save(); }));
				list.add(new ToggleDef(tr("Hide Own Wisps In First Person", "Ukryj własne duszki w 1. osobie"),
					() -> cfg.spiritWispsHideFirstPerson, v -> { cfg.spiritWispsHideFirstPerson = v; save(); }));
			}
			case MODERN_HOTBAR_INV -> {
				list.add(new ToggleDef(tr("Modern Glass Hotbar", "Nowoczesny Hotbar"), () -> cfg.modernHotbarBlur, v -> { cfg.modernHotbarBlur = v; save(); }));
				list.add(new ToggleDef(tr("Modern Blurred Inventory (E)", "Nowoczesny Ekwipunek (E) z blurem"), () -> cfg.modernInventoryBlur, v -> { cfg.modernInventoryBlur = v; save(); }));
			}
			case CUSTOM_CROSSHAIR -> {
				list.add(new CrosshairEditorDef(tr("Crosshair Pixel Editor (15×15)", "Edytor pikselowy celownika (15×15)")));
				list.add(new SliderDef(tr("Pixel Size", "Rozmiar piksela"), 1.0F, 3.0F, 0.25F, "x", () -> cfg.crosshairPixelScale, v -> { cfg.crosshairPixelScale = (float) v; save(); }));
				list.add(new ToggleDef(tr("Black Crosshair Outline", "Czarny obrys celownika"), () -> cfg.crosshairOutline, v -> { cfg.crosshairOutline = v; save(); }));
				list.add(new ToggleDef(tr("Dynamic Attack / Sprint Spread", "Dynamiczny rozrzut przy ataku/biegu"), () -> cfg.crosshairDynamicSpread, v -> { cfg.crosshairDynamicSpread = v; save(); }));
				list.add(new ToggleDef(tr("Target Highlight Color on Entity", "Kolor wroga przy namierzeniu bytu"), () -> cfg.crosshairTargetColor, v -> { cfg.crosshairTargetColor = v; save(); }));
				list.add(new ColorDef(tr("Default Color", "Kolor domyślny"), () -> cfg.crosshairColor, c -> { cfg.crosshairColor = c; save(); }, false));
				list.add(new ColorDef(tr("Target Color (Entity)", "Kolor celu (bytu)"), () -> cfg.crosshairEnemyColor, c -> { cfg.crosshairEnemyColor = c; save(); }, false));
			}
			case DAMAGE_TINT -> {
				list.add(new ColorDef(tr("Damage Flash Color", "Kolor podświetlenia ciosu"), () -> cfg.damageTintColor, c -> { cfg.damageTintColor = c; save(); }, false));
				list.add(new SliderDef(tr("Tint Intensity", "Intensywność koloru"), 10.0F, 100.0F, 5.0F, "%", () -> cfg.damageTintIntensity * 100.0F, v -> { cfg.damageTintIntensity = (float) (v / 100.0); save(); }));
			}
			case SHIELD_STATUS -> {
				list.add(new ToggleDef(tr("HUD Cooldown / Ready Indicator", "Wskaźnik gotowości/cooldownu na HUD"), () -> cfg.shieldShowHud, v -> { cfg.shieldShowHud = v; save(); }));
				list.add(new SliderDef(tr("Lower First-Person Shield Offset", "Obniżenie modelu tarczy w 1. osobie"), 0.0F, 0.45F, 0.02F, "", () -> cfg.shieldLowOffset, v -> { cfg.shieldLowOffset = (float) v; save(); }));
			}
			case FREELOOK -> {
				list.add(new KeybindDef(tr("Freelook Key", "Klawisz Freelook"), () -> cfg.freelookKeyCode, k -> { cfg.freelookKeyCode = k; cfg.freelookKeyName = com.example.client.compat.McCompat.keyCodeToName(k, "key.keyboard.left.alt"); save(); MagneticKeybinds.syncKeyMappingFromConfig(); }));
				list.add(new ToggleDef(tr("Disable on restricted servers (Hypixel etc.)", "Blokuj na restrykcyjnych serwerach (Hypixel itp.)"), () -> cfg.freelookServerGuard, v -> { cfg.freelookServerGuard = v; save(); }));
				list.add(new ToggleDef(tr("Invert Y axis in Freelook", "Odwróć oś Y w Freelook"), () -> cfg.freelookInvertY, v -> { cfg.freelookInvertY = v; save(); }));
			}
			case ZOOM -> {
				list.add(new KeybindDef(tr("Zoom Key", "Klawisz przybliżenia"), () -> cfg.zoomKeyCode, k -> { cfg.zoomKeyCode = k; cfg.zoomKeyName = com.example.client.compat.McCompat.keyCodeToName(k, "key.keyboard.c"); save(); MagneticKeybinds.syncKeyMappingFromConfig(); }));
				list.add(new SliderDef(tr("Default Zoom FOV", "Domyślne FOV przybliżenia"), 8.0F, 55.0F, 1.0F, "°", () -> cfg.zoomFov, v -> { cfg.zoomFov = (float) v; save(); }));
				list.add(new ToggleDef(tr("Scroll Wheel Zoom Adjust", "Regulacja przybliżenia kółkiem myszy"), () -> cfg.zoomScrollEnabled, v -> { cfg.zoomScrollEnabled = v; save(); }));
				list.add(new ToggleDef(tr("Scale Mouse Sensitivity While Zooming", "Skalowanie czułości myszy przy zoomie"), () -> cfg.zoomScaleSensitivity, v -> { cfg.zoomScaleSensitivity = v; save(); }));
			}
			case FOV_CHANGER -> {
				list.add(new ToggleDef(tr("Lock Dynamic FOV (Static Field of View)", "Zablokuj dynamiczne FOV (stałe pole widzenia)"), () -> cfg.fovLockDynamic, v -> { cfg.fovLockDynamic = v; save(); }));
				list.add(new SliderDef(tr("Base Standing FOV", "Bazowe FOV stania"), 40.0F, 120.0F, 1.0F, "°", () -> cfg.fovStanding, v -> { cfg.fovStanding = (float) v; save(); }));
				list.add(new SliderDef(tr("Sprint FOV Offset", "Dodatkowe FOV sprintu"), -10.0F, 30.0F, 1.0F, "°", () -> cfg.fovSprintOffset, v -> { cfg.fovSprintOffset = (float) v; save(); }));
				list.add(new SliderDef(tr("Flying FOV Offset", "Dodatkowe FOV latania"), -10.0F, 30.0F, 1.0F, "°", () -> cfg.fovFlyOffset, v -> { cfg.fovFlyOffset = (float) v; save(); }));
				list.add(new SliderDef(tr("Bow Draw FOV Offset", "Zmiana FOV przy łuku"), -30.0F, 10.0F, 1.0F, "°", () -> cfg.fovBowOffset, v -> { cfg.fovBowOffset = (float) v; save(); }));
				list.add(new SliderDef(tr("Speed Potion FOV Offset", "Dodatkowe FOV mikstury szybkości"), -10.0F, 25.0F, 1.0F, "°", () -> cfg.fovSpeedOffset, v -> { cfg.fovSpeedOffset = (float) v; save(); }));
			}
			case CHAT_VISUALS -> {
				list.add(new ToggleDef(tr("Blurred Glass Chat Background", "Rozmyte szklane tło czatu"), () -> cfg.chatGlassBackground, v -> { cfg.chatGlassBackground = v; save(); }));
				list.add(new ToggleDef(tr("Smooth Message Slide-In (180 ms)", "Płynne wjeżdżanie wiadomości (180 ms)"), () -> cfg.chatSlideAnimation, v -> { cfg.chatSlideAnimation = v; save(); }));
				list.add(new ToggleDef(tr("Stack Duplicate Messages [xN]", "Łączenie duplikatów [xN]"), () -> cfg.chatStackDuplicates, v -> { cfg.chatStackDuplicates = v; save(); }));
				list.add(new ToggleDef(tr("Preserve Chat History Between Servers", "Zachowaj historię czatu po wyjściu z serwera"), () -> cfg.chatPreserveHistory, v -> { cfg.chatPreserveHistory = v; save(); }));
				list.add(new ToggleDef(tr("Right-Click Message to Copy Text", "Kliknięcie wiadomości PPM kopiuje tekst"), () -> cfg.chatClickToCopy, v -> { cfg.chatClickToCopy = v; save(); }));
			}
			case STATUS_EFFECT_BARS -> list.add(new ToggleDef(tr("Thin Bar Instead of Border", "Cienki pasek zamiast ramki"), () -> cfg.statusBarsCompact, v -> { cfg.statusBarsCompact = v; save(); }));
			case CONFIRM_DISCONNECT -> list.add(new ChoiceDef(tr("Confirmation Mode", "Tryb zabezpieczenia"), List.of("DOUBLE_CLICK", "MODAL"),
				List.of(tr("Double-Click Disconnect Button", "Podwójne kliknięcie przycisku Rozłącz"), tr("Yes / Cancel Confirmation Modal", "Okno potwierdzenia Tak/Anuluj")),
				() -> cfg.confirmDisconnectMode, v -> { cfg.confirmDisconnectMode = v; save(); }));
			case CUSTOM_MUSIC -> {
				list.add(new ChoiceDef(tr("Playback Mode", "Tryb odtwarzania"),
					List.of(CustomMusicManager.MODE_CUSTOM_ONLY, CustomMusicManager.MODE_MIX_VANILLA),
					List.of(tr("Custom Only", "Tylko Custom"), tr("Mix with Vanilla", "Mix z Vanilla")),
					CustomMusicManager::getMode, CustomMusicManager::setMode));
				list.add(new SliderDef(tr("Custom Music Volume", "Głośność Custom Music"), 0.0F, 100.0F, 2.0F, "%",
					() -> CustomMusicManager.getVolume() * 100.0F,
					v -> CustomMusicManager.setVolume((float) (v / 100.0))));
				list.add(new ActionDef(tr("Refresh Track List", "Odśwież listę utworów"), CustomMusicManager::rescanPlaylists));
				list.add(new ActionDef(tr("Open Music Folder", "Otwórz folder z muzyką"), CustomMusicManager::openMusicFolder));
			}
			case AUTOTEXT, CLOCK, MEDIA_PLAYER, SYSTEM_WIDGETS, ENTITY_COUNTER,
				 BIOME_HUD, BLOCK_ABOVE, COMBO_COUNTER, DAY_COUNTER, WEATHER_HUD, PLAYER_SKIN_PREVIEW, TOGGLE_SPRINT -> {
				// Module uses standard Enable + HUD/Keybind panel + specialized modal widgets (e.g. Autotext macro list)
			}
		}

		if (id.hasHudWidget) {
			list.add(new ActionDef(tr("Reset HUD Position", "Resetuj pozycję na HUD"), () -> {
				setHudPos(id, id.defaultHudX, id.defaultHudY);
				save();
			}));
		}
		return list;
	}
}
