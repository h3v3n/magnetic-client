package com.example.client.modules.compat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runtime compatibility & detection registry for performance optimization mods
 * and shader loaders (Sodium, Lithium, ImmediatelyFast, Iris, C2ME, ModernFix, etc.).
 */
public final class OptimizationCompat {
	public record KnownMod(String modId, String displayName, String roleEn, String rolePl) {
		public String role() {
			return com.example.client.ui.MagneticI18n.tr(roleEn, rolePl);
		}
	}

	public static final List<KnownMod> OPTIMIZATION_MODS = List.of(
		new KnownMod("sodium", "Sodium", "Chunk & terrain rendering engine", "Silnik renderowania chunków i terenu"),
		new KnownMod("sodium-extra", "Sodium Extra", "Extra Sodium performance options", "Dodatkowe opcje wydajnościowe Sodium"),
		new KnownMod("reeses-sodium-options", "Reese's Sodium Options", "Extended Sodium video settings pages", "Rozszerzone strony opcji Sodium"),
		new KnownMod("lithium", "Lithium", "Game logic, physics & AI optimizations", "Optymalizacja logiki gry, fizyki i AI"),
		new KnownMod("ferritecore", "FerriteCore", "RAM memory usage reduction", "Redukcja zużycia pamięci RAM"),
		new KnownMod("immediatelyfast", "ImmediatelyFast", "Fast HUD, entity & font batching", "Szybkie buforowanie HUD, bytów i tekstu"),
		new KnownMod("entityculling", "EntityCulling", "Skips rendering occluded entities", "Pomijanie renderowania zasłoniętych bytów"),
		new KnownMod("moreculling", "MoreCulling", "Extra block & leaf face culling", "Dodatkowy culling ścianek bloków i liści"),
		new KnownMod("modernfix", "ModernFix", "Faster startup & memory savings", "Przyspieszenie startu i oszczędność RAM"),
		new KnownMod("c2me", "C2ME", "Multithreaded chunk loading & generation", "Wielowątkowe ładowanie i generacja chunków"),
		new KnownMod("noisium", "Noisium", "Noise & chunk generator optimization", "Optymalizacja generatora szumu i chunków"),
		new KnownMod("badoptimizations", "BadOptimizations", "Client frame micro-optimizations", "Mikro-optymalizacje klatek klienta"),
		new KnownMod("threadtweak", "ThreadTweak", "JVM thread priority tuning", "Strojenie priorytetów wątków JVM"),
		new KnownMod("dynamic_fps", "Dynamic FPS", "Reduces GPU/CPU load when unfocused", "Redukcja użycia GPU/CPU w tle"),
		new KnownMod("notenoughcrashes", "NotEnoughCrashes", "Protection against fatal game crashes", "Ochrona przed krytycznymi crashami"),
		new KnownMod("noxesium", "Noxesium", "Server event protocol compatibility", "Kompatybilność z serwerowymi protokołami eventów"),
		new KnownMod("iris", "Iris Shaders", "PBR shaderpack support", "Obsługa shaderów PBR"),
		new KnownMod("vulkanmod", "VulkanMod", "Vulkan rendering backend (26.1.2)", "Backend renderowania Vulkan (26.1.2)")
	);

	private static final boolean IRIS_MOD_LOADED = FabricLoader.getInstance().isModLoaded("iris");
	private static final boolean VULKAN_MOD_LOADED = FabricLoader.getInstance().isModLoaded("vulkanmod");
	private static boolean irisChecked = false;
	private static Object irisApiInstance = null;
	private static Method irisInUseMethod = null;
	private static long lastIrisCheckMs = 0L;
	private static boolean lastShaderInUse = false;

	private OptimizationCompat() {
	}

	public static boolean isModLoaded(String modId) {
		if ("ferritecore".equals(modId)) {
			return FabricLoader.getInstance().isModLoaded("ferritecore")
				|| FabricLoader.getInstance().isModLoaded("ferrite-core");
		}
		if ("dynamic_fps".equals(modId)) {
			return FabricLoader.getInstance().isModLoaded("dynamic_fps")
				|| FabricLoader.getInstance().isModLoaded("dynamic-fps");
		}
		return FabricLoader.getInstance().isModLoaded(modId);
	}

	public static List<KnownMod> listLoadedMods() {
		List<KnownMod> out = new ArrayList<>();
		for (KnownMod km : OPTIMIZATION_MODS) {
			if (isModLoaded(km.modId())) {
				out.add(km);
			}
		}
		return out;
	}

	public static boolean isVulkanModActive() {
		return VULKAN_MOD_LOADED;
	}

	public static String readConfiguredRendererBackend() {
		String fallback = VULKAN_MOD_LOADED ? "vulkan" : "opengl";
		String profileId = System.getProperty("magnetic.profile", "").trim();
		if (profileId.isEmpty()) {
			return fallback;
		}
		try {
			Path profilesPath = Path.of(System.getProperty("user.home"), ".magnetic-client", "profiles.json");
			if (!Files.isRegularFile(profilesPath)) {
				return fallback;
			}
			JsonElement root = JsonParser.parseString(Files.readString(profilesPath, StandardCharsets.UTF_8));
			if (!root.isJsonArray()) {
				return fallback;
			}
			for (JsonElement el : root.getAsJsonArray()) {
				if (!el.isJsonObject()) continue;
				JsonObject obj = el.getAsJsonObject();
				if (obj.has("id") && profileId.equals(obj.get("id").getAsString())) {
					if (obj.has("renderer_backend") && !obj.get("renderer_backend").isJsonNull()) {
						return "vulkan".equalsIgnoreCase(obj.get("renderer_backend").getAsString()) ? "vulkan" : "opengl";
					}
					return fallback;
				}
			}
		} catch (Throwable ignored) {
		}
		return fallback;
	}

	public static boolean setConfiguredRendererBackend(String backend) {
		String norm = "vulkan".equalsIgnoreCase(backend) ? "vulkan" : "opengl";
		String profileId = System.getProperty("magnetic.profile", "").trim();
		if (profileId.isEmpty()) {
			return false;
		}
		try {
			Path profilesPath = Path.of(System.getProperty("user.home"), ".magnetic-client", "profiles.json");
			if (!Files.isRegularFile(profilesPath)) {
				return false;
			}
			JsonElement root = JsonParser.parseString(Files.readString(profilesPath, StandardCharsets.UTF_8));
			if (!root.isJsonArray()) {
				return false;
			}
			JsonArray arr = root.getAsJsonArray();
			boolean updated = false;
			for (JsonElement el : arr) {
				if (!el.isJsonObject()) continue;
				JsonObject obj = el.getAsJsonObject();
				if (obj.has("id") && profileId.equals(obj.get("id").getAsString())) {
					obj.addProperty("renderer_backend", norm);
					updated = true;
					break;
				}
			}
			if (updated) {
				Gson gson = new GsonBuilder().setPrettyPrinting().create();
				Files.writeString(profilesPath, gson.toJson(arr), StandardCharsets.UTF_8);
				return true;
			}
		} catch (Throwable ignored) {
		}
		return false;
	}

	/**
	 * Safely checks via reflection whether Iris Shaders has an active shaderpack enabled,
	 * avoiding framebuffer conflicts in MagneticBlurRenderer.
	 */
	public static boolean isIrisShaderActive() {
		if (!IRIS_MOD_LOADED) {
			return false;
		}
		long now = System.currentTimeMillis();
		if (now - lastIrisCheckMs < 250L && irisChecked) {
			return lastShaderInUse;
		}
		lastIrisCheckMs = now;
		try {
			if (!irisChecked) {
				irisChecked = true;
				Class<?> cls = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
				Method getInst = cls.getMethod("getInstance");
				irisApiInstance = getInst.invoke(null);
				if (irisApiInstance != null) {
					irisInUseMethod = cls.getMethod("isShaderPackInUse");
				}
			}
			if (irisApiInstance != null && irisInUseMethod != null) {
				lastShaderInUse = Boolean.TRUE.equals(irisInUseMethod.invoke(irisApiInstance));
				return lastShaderInUse;
			}
		} catch (Throwable ignored) {
		}
		lastShaderInUse = false;
		return false;
	}
}
