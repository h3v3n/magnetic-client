package com.example.client.cosmetics;

import com.example.bridge.LauncherBridge;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Manages active cosmetics state from bridge.json and user-supplied custom PNG capes
 * under ~/.magnetic-client/cosmetics/capes/. Zero fictional/hardcoded palettes.
 */
public final class MagneticCosmeticsManager {
	public static final Path CUSTOM_CAPES_DIR = Path.of(System.getProperty("user.home"), ".magnetic-client", "cosmetics", "capes");
	private static final Map<String, Identifier> CUSTOM_CAPE_TEXTURES = new HashMap<>();

	private MagneticCosmeticsManager() {
	}

	public static LauncherBridge.Cosmetics activeCosmetics() {
		LauncherBridge.BridgeState state = LauncherBridge.getCachedState();
		return state != null && state.cosmetics != null ? state.cosmetics : new LauncherBridge.Cosmetics();
	}

	public static boolean hasActiveCape() {
		String cape = activeCosmetics().cape;
		return cape != null && !cape.isBlank();
	}

	public static void warmup() {
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || !mc.isSameThread()) {
			return;
		}
		LauncherBridge.Cosmetics c = activeCosmetics();
		if (c.cape != null && c.cape.startsWith("custom:")) {
			getCustomCapeTexture(c.cape);
		}
	}

	public static List<String> listCustomCapeIds() {
		List<String> out = new ArrayList<>();
		try {
			Files.createDirectories(CUSTOM_CAPES_DIR);
			try (Stream<Path> stream = Files.list(CUSTOM_CAPES_DIR)) {
				stream.filter(Files::isRegularFile)
					.map(p -> p.getFileName().toString())
					.filter(n -> n.toLowerCase().endsWith(".png"))
					.sorted(String.CASE_INSENSITIVE_ORDER)
					.forEach(n -> out.add("custom:" + n.substring(0, n.length() - 4)));
			}
		} catch (Exception ignored) {
		}
		return out;
	}

	public static synchronized Identifier getCustomCapeTexture(String capeId) {
		if (capeId == null || !capeId.startsWith("custom:")) {
			return null;
		}
		Identifier existing = CUSTOM_CAPE_TEXTURES.get(capeId);
		if (existing != null) {
			return existing;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || !mc.isSameThread()) {
			return null;
		}
		String fileName = capeId.substring("custom:".length()) + ".png";
		Path pngPath = CUSTOM_CAPES_DIR.resolve(fileName);
		if (!Files.isRegularFile(pngPath)) {
			return null;
		}
		try (InputStream in = Files.newInputStream(pngPath)) {
			NativeImage img = NativeImage.read(in);
			String safeName = capeId.toLowerCase().replaceAll("[^a-z0-9_]", "_");
			Identifier id = Identifier.fromNamespaceAndPath("magnetic-client", "textures/cosmetics/cape_" + safeName + ".png");
			DynamicTexture tex = new DynamicTexture(() -> "magnetic_cape_" + safeName, img);
			mc.getTextureManager().register(id, tex);
			CUSTOM_CAPE_TEXTURES.put(capeId, id);
			return id;
		} catch (Exception ignored) {
			return null;
		}
	}
}
