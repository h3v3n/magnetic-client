package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;

/**
 * Manages Screenshot Preview HUD (180 ms Hyprland pop-in/out card after F2)
 * and automatic PNG clipboard copy (Wayland wl-copy / X11 xclip / AWT fallback).
 */
public final class ScreenshotManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("ScreenshotManager");
	private static final Identifier TEX_ID = Identifier.fromNamespaceAndPath("magnetic-client", "hud/screenshot_preview");

	private static @Nullable DynamicTexture previewTex;
	private static @Nullable NativeImage pendingImage;
	private static int imgWidth = 16;
	private static int imgHeight = 9;
	private static String lastFileName = "";
	private static boolean clipboardSuccess = false;
	private static long captureTimeNanos = 0L;

	private static MotionEngine.TimedValue slideAnim;

	private ScreenshotManager() {
	}

	/**
	 * Called from ScreenshotMixin once a screenshot PNG has been saved to disk.
	 */
	public static void onScreenshotSaved(File file, NativeImage imageCopy) {
		if (!MagneticModules.isEnabled(MagneticModules.ModuleId.SCREENSHOT_PREVIEW)) {
			imageCopy.close();
			return;
		}
		final NativeImage copyForUi = imageCopy;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null) {
			mc.execute(() -> {
				if (pendingImage != null) {
					pendingImage.close();
				}
				pendingImage = copyForUi;
				lastFileName = file != null ? file.getName() : "screenshot.png";
				captureTimeNanos = System.nanoTime();
				clipboardSuccess = false;
			});
		} else {
			copyForUi.close();
		}

		if (MagneticModules.config().screenshotCopyClipboard && file != null) {
			CompletableFuture.runAsync(() -> {
				boolean ok = copyPngToClipboard(file);
				clipboardSuccess = ok;
			});
		}
	}

	private static boolean copyPngToClipboard(File file) {
		if (file == null || !file.isFile()) {
			return false;
		}
		String path = file.getAbsolutePath();
		// Try Wayland wl-copy first
		if (System.getenv("WAYLAND_DISPLAY") != null && tryCommandCopy(new String[]{"wl-copy", "--type", "image/png"}, file)) {
			return true;
		}
		// Try X11 xclip / xsel
		if (tryCommandCopy(new String[]{"xclip", "-selection", "clipboard", "-t", "image/png", "-i", path}, null)) {
			return true;
		}
		// Fallback AWT Toolkit (works when not headless)
		try {
			if (!java.awt.GraphicsEnvironment.isHeadless()) {
				BufferedImage bi = ImageIO.read(file);
				if (bi != null) {
					Transferable t = new Transferable() {
						@Override
						public DataFlavor[] getTransferDataFlavors() {
							return new DataFlavor[]{DataFlavor.imageFlavor};
						}
						@Override
						public boolean isDataFlavorSupported(DataFlavor flavor) {
							return DataFlavor.imageFlavor.equals(flavor);
						}
						@Override
						public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
							if (!DataFlavor.imageFlavor.equals(flavor)) {
								throw new UnsupportedFlavorException(flavor);
							}
							return bi;
						}
					};
					Toolkit.getDefaultToolkit().getSystemClipboard().setContents(t, null);
					return true;
				}
			}
		} catch (Throwable ignored) {
		}
		return false;
	}

	private static boolean tryCommandCopy(String[] cmd, @Nullable File stdinFile) {
		try {
			ProcessBuilder pb = new ProcessBuilder(cmd);
			if (stdinFile != null) {
				pb.redirectInput(stdinFile);
			}
			Process p = pb.start();
			int code = p.waitFor();
			return code == 0;
		} catch (Exception e) {
			return false;
		}
	}

	public static float[] getSize() {
		return new float[]{168.0F, 114.0F};
	}

	public static void render(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
							  float sw, float sh, int globalAccent) {
		if (!MagneticModules.isEnabled(MagneticModules.ModuleId.SCREENSHOT_PREVIEW)) {
			return;
		}
		if (pendingImage != null) {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.isSameThread()) {
				try {
					if (previewTex != null) {
						previewTex.close();
					}
					imgWidth = Math.max(1, pendingImage.getWidth());
					imgHeight = Math.max(1, pendingImage.getHeight());
					previewTex = new DynamicTexture(() -> "magnetic_screenshot_preview", pendingImage);
					mc.getTextureManager().register(TEX_ID, previewTex);
				} catch (Exception e) {
					LOGGER.warn("Failed to upload screenshot preview texture", e);
					pendingImage.close();
				}
				pendingImage = null;
			}
		}

		long durationNs = Math.round(Mth.clamp(MagneticModules.config().screenshotDurationSec, 1.5F, 12.0F) * 1_000_000_000.0);
		long elapsedNs = captureTimeNanos > 0L ? (System.nanoTime() - captureTimeNanos) : Long.MAX_VALUE;
		boolean active = previewTex != null && elapsedNs >= 0L && elapsedNs <= durationNs;

		if (slideAnim == null) {
			slideAnim = new MotionEngine.TimedValue(0.0F);
		}
		slideAnim.setTarget(active ? 1.0F : 0.0F);
		float t = slideAnim.get();
		if (t <= 0.01F || previewTex == null) {
			return;
		}

		MagneticModules.ModuleState st = MagneticModules.state(MagneticModules.ModuleId.SCREENSHOT_PREVIEW);
		float scale = MagneticModules.hudScale(MagneticModules.ModuleId.SCREENSHOT_PREVIEW);
		int accent = MagneticModules.resolveWidgetAccent(MagneticModules.ModuleId.SCREENSHOT_PREVIEW, globalAccent);
		float[] sz = getSize();
		float bx = Mth.clamp(st.hudX, 4.0F, Math.max(4.0F, sw - sz[0] * scale - 4.0F));
		float by = Mth.clamp(st.hudY, 4.0F, Math.max(4.0F, sh - sz[1] * scale - 4.0F));

		// 180 ms Hyprland pop-in slide & fade from above/right
		float yOffset = (1.0F - t) * -14.0F;

		graphics.pose().pushMatrix();
		graphics.pose().translate(bx, by + yOffset);
		graphics.pose().scale(scale, scale);

		Render2D.drawHudWidgetBackground(graphics, MagneticModules.ModuleId.SCREENSHOT_PREVIEW,
			0.0F, 0.0F, sz[0], sz[1], 10.0F, accent);

		float imgW = sz[0] - 12.0F;
		float imgH = 74.0F;
		int col = ((int) Math.round(Mth.clamp(t, 0.0F, 1.0F) * 255.0F) << 24) | 0x00FFFFFF;
		if (Render2D.drawTexture(graphics, previewTex, 6.0F, 6.0F, imgW, imgH, col)) {
			Render2D.drawRoundedOutline(graphics, 6.0F, 6.0F, imgW, imgH, 4.0F, 1.0F, 0x28FFFFFF);
		}

		bold.drawString(graphics, com.example.client.ui.MagneticI18n.tr("Screenshot Saved", "Zrzut ekranu zapisany"), 8.0F, 85.0F, 8.0F,
			Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, t));
		String sub = clipboardSuccess
			? com.example.client.ui.MagneticI18n.tr("Copied PNG to clipboard", "Skopiowano PNG do schowka")
			: (lastFileName.length() > 26 ? lastFileName.substring(0, 25) + "…" : lastFileName);
		regular.drawString(graphics, sub, 8.0F, 97.5F, 7.0F,
			Render2D.multiplyAlpha(clipboardSuccess ? accent : MagneticTheme.TEXT_SECONDARY, t));

		graphics.pose().popMatrix();
	}
}
