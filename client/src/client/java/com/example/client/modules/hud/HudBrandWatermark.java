package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Top-left Liquid Glass brand pill (logo + "MAGNETIC" | FPS counter).
 * Both halves are independently toggleable in Magnetic Settings ({@code hudShowLogo} / {@code hudShowFps});
 * the pill shrinks to whatever is enabled and disappears when both are off.
 */
public final class HudBrandWatermark {
	private static final float X = 10.0F;
	private static final float Y = 10.0F;
	private static final float H = 22.0F;
	private static final float BRAND_SIZE = 8.4F;
	private static final float VALUE_SIZE = 8.2F;
	private static final String BRAND = "MAGNETIC";
	private static final String FPS_LABEL = "FPS";

	private static int cachedFps = -1;
	private static String cachedFpsStr = "0";
	private static float cachedFpsWidth = -1.0F;

	private HudBrandWatermark() {
	}

	public static void render(Minecraft mc, GuiGraphicsExtractor graphics, int accent) {
		MagneticModules.ConfigData cfg = MagneticModules.config();
		boolean showLogo = cfg.hudShowLogo;
		boolean showFps = cfg.hudShowFps;
		if (!showLogo && !showFps) {
			return;
		}
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();

		float valueW = 0.0F;
		if (showFps) {
			int fps = mc.getFps();
			if (fps != cachedFps || cachedFpsWidth < 0.0F) {
				cachedFps = fps;
				cachedFpsStr = Integer.toString(fps);
				cachedFpsWidth = bold.getWidth(cachedFpsStr, VALUE_SIZE);
			}
			// Reserve at least 3 digits so the pill does not jitter as the value changes
			valueW = Math.max(cachedFpsWidth, bold.getWidth("000", VALUE_SIZE));
		}

		float brandW = showLogo ? bold.getWidth(BRAND, BRAND_SIZE) : 0.0F;
		float labelW = showFps ? regular.getWidth(FPS_LABEL, HudGlass.LABEL_SIZE) : 0.0F;
		float logoBlockW = showLogo ? 22.0F + brandW + 7.0F : 0.0F;
		float fpsBlockW = showFps ? (showLogo ? 8.0F : 9.0F) + labelW + 5.0F + valueW + 9.0F : 2.0F;
		float w = logoBlockW + fpsBlockW;

		boolean blur = MagneticModules.shouldCaptureRealtimeHudBlur() && HudGlass.blurAvailable();
		HudGlass.surface(graphics, X, Y, w, H, 10.0F, accent, HudGlass.BORDER, blur, true);

		if (showLogo) {
			Render2D.drawBlackHoleLogo(graphics, X + 12.0F, Y + H * 0.5F, 7.0F, accent, 1.0F);
			bold.drawString(graphics, BRAND, X + 22.0F, Y + HudGlass.textY(H, BRAND_SIZE), BRAND_SIZE, 0xFFF4F4F5);
		}
		if (showFps) {
			float labelX;
			if (showLogo) {
				float sepX = X + logoBlockW;
				Render2D.drawRoundedRect(graphics, sepX, Y + 6.0F, 1.0F, H - 12.0F, 0.5F, 0x1CFFFFFF);
				labelX = sepX + 8.0F;
			} else {
				labelX = X + 9.0F;
			}
			regular.drawString(graphics, FPS_LABEL, labelX, Y + HudGlass.textY(H, HudGlass.LABEL_SIZE) + 0.6F,
				HudGlass.LABEL_SIZE, HudGlass.LABEL);
			bold.drawString(graphics, cachedFpsStr, X + w - 9.0F - cachedFpsWidth, Y + HudGlass.textY(H, VALUE_SIZE), VALUE_SIZE, 0xFFF4F4F5);
		}
	}
}
