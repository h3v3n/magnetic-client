package com.example.client.system;

import com.example.client.render.MenuWorldRenderer;
import com.example.client.render.PanoramaManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * In-game F8 360-degree Panorama Exporter:
 * Temporarily hides HUD, sets FOV 90, captures 6 CubeMap faces via Minecraft's native
 * grabPanoramixScreenshot, moves them to ~/.magnetic-client/panoramas/custom/,
 * restores FOV & HUD, and confirms in chat.
 */
public final class PanoramaExporter {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticPanoramaExport");

	private PanoramaExporter() {
	}

	public static void exportCustomPanorama(Minecraft mc) {
		if (mc == null || mc.level == null || mc.player == null) {
			return;
		}
		boolean wasHudHidden = com.example.client.compat.McCompat.isHudHidden(mc);
		int prevFov = mc.options.fov().get();
		try {
			PanoramaManager.ensureDefaultFolders();
			Path tempDir = Files.createTempDirectory("magnetic-panorama-export");

			if (!wasHudHidden) {
				com.example.client.compat.McCompat.toggleHudHidden(mc);
			}
			mc.options.fov().set(90);

			mc.grabPanoramixScreenshot(tempDir.toFile());

			Path screenshotsSubdir = tempDir.resolve("screenshots");
			Path sourceDir = Files.isDirectory(screenshotsSubdir) ? screenshotsSubdir : tempDir;
			Path customDir = PanoramaManager.getPanoramasDir().resolve("custom");
			Files.createDirectories(customDir);

			int moved = 0;
			for (int i = 0; i < 6; i++) {
				String fileName = "panorama_" + i + ".png";
				Path src = sourceDir.resolve(fileName);
				if (Files.isRegularFile(src)) {
					Files.move(src, customDir.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
					moved++;
				}
			}

			// Clean up temp directory
			try {
				if (Files.isDirectory(screenshotsSubdir)) {
					Files.deleteIfExists(screenshotsSubdir);
				}
				Files.deleteIfExists(tempDir);
			} catch (Exception ignored) {
			}

			if (moved == 6) {
				PanoramaManager.getInstance().reload("custom");
				com.example.client.compat.McCompat.addChatMessage(mc,
					Component.literal("[Magnetic] ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
						.append(Component.literal(com.example.client.ui.MagneticI18n.tr(
							"Saved 360° panorama (6 frames) to ",
							"Zapisano panoramę 360° (6 klatek) do "
						)).withStyle(ChatFormatting.GRAY))
						.append(Component.literal("~/.magnetic-client/panoramas/custom/").withStyle(ChatFormatting.WHITE))
				);
			} else {
				com.example.client.compat.McCompat.addChatMessage(mc,
					Component.literal(com.example.client.ui.MagneticI18n.tr(
						"[Magnetic] Failed to export panorama (saved " + moved + "/6 frames).",
						"[Magnetic] Błąd eksportu panoramy (zapisano " + moved + "/6 klatek)."
					))
						.withStyle(ChatFormatting.RED)
				);
			}
		} catch (Throwable t) {
			LOGGER.error("Failed to export 360 panorama", t);
			com.example.client.compat.McCompat.addChatMessage(mc,
				Component.literal(com.example.client.ui.MagneticI18n.tr(
					"[Magnetic] Could not export panorama: ",
					"[Magnetic] Nie udało się wyeksportować panoramy: "
				) + t.getMessage())
					.withStyle(ChatFormatting.RED)
			);
		} finally {
			if (com.example.client.compat.McCompat.isHudHidden(mc) != wasHudHidden) {
				com.example.client.compat.McCompat.toggleHudHidden(mc);
			}
			mc.options.fov().set(prevFov);
		}
	}
}
