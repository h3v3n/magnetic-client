package com.example.client.modules.hud;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Loads and caches PNG images from ~/.magnetic-client/hud-images/ as GPU DynamicTextures.
 */
public final class CustomImageManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("CustomImageManager");
	public static final Path HUD_IMAGES_DIR = Path.of(System.getProperty("user.home"), ".magnetic-client", "hud-images");
	private static final Identifier TEX_ID = Identifier.fromNamespaceAndPath("magnetic-client", "hud/custom_image");

	private static String loadedFileName = "";
	private static long loadedModifiedMs = -1L;
	private static @Nullable DynamicTexture texture;
	private static int imgWidth = 1;
	private static int imgHeight = 1;
	private static boolean ensureAttempted = false;

	private CustomImageManager() {
	}

	public static void ensureFolderAndSample() {
		if (ensureAttempted) {
			return;
		}
		ensureAttempted = true;
		try {
			Files.createDirectories(HUD_IMAGES_DIR);
		} catch (Exception ignored) {
		}
	}

	public static List<String> listAvailablePngs() {
		ensureFolderAndSample();
		List<String> out = new ArrayList<>();
		try (var stream = Files.list(HUD_IMAGES_DIR)) {
			stream.filter(Files::isRegularFile)
				.map(p -> p.getFileName().toString())
				.filter(name -> name.toLowerCase(Locale.ROOT).endsWith(".png"))
				.sorted(Comparator.naturalOrder())
				.forEach(out::add);
		} catch (Exception ignored) {
		}
		return out;
	}

	public record LoadedImage(@Nullable DynamicTexture texture, int width, int height) {
	}

	public static LoadedImage resolve(String fileName) {
		ensureFolderAndSample();
		if (fileName == null || fileName.isBlank()) {
			return new LoadedImage(null, 1, 1);
		}
		String safeName = Path.of(fileName.trim()).getFileName().toString();
		Path path = HUD_IMAGES_DIR.resolve(safeName);
		if (!Files.isRegularFile(path)) {
			// Fallback to first PNG in directory if sample doesn't exist
			List<String> list = listAvailablePngs();
			if (list.isEmpty()) {
				return new LoadedImage(null, 1, 1);
			}
			safeName = list.get(0);
			path = HUD_IMAGES_DIR.resolve(safeName);
		}

		long modMs = 0L;
		try {
			modMs = Files.getLastModifiedTime(path).toMillis();
		} catch (Exception ignored) {
		}

		if (texture != null && safeName.equals(loadedFileName) && modMs == loadedModifiedMs) {
			return new LoadedImage(texture, imgWidth, imgHeight);
		}

		Minecraft mc = Minecraft.getInstance();
		if (mc == null || !mc.isSameThread()) {
			return new LoadedImage(texture, imgWidth, imgHeight);
		}

		try (InputStream in = Files.newInputStream(path)) {
			NativeImage img = NativeImage.read(in);
			if (texture != null) {
				texture.close();
			}
			imgWidth = Math.max(1, img.getWidth());
			imgHeight = Math.max(1, img.getHeight());
			texture = new DynamicTexture(() -> "magnetic_custom_hud_image", img);
			mc.getTextureManager().register(TEX_ID, texture);
			loadedFileName = safeName;
			loadedModifiedMs = modMs;
			return new LoadedImage(texture, imgWidth, imgHeight);
		} catch (Exception e) {
			LOGGER.warn("Failed to load HUD image {}: {}", path, e.getMessage());
			loadedFileName = safeName;
			loadedModifiedMs = modMs;
			return new LoadedImage(null, 1, 1);
		}
	}
}
