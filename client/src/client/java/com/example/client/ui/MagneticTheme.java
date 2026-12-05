package com.example.client.ui;

import com.example.bridge.LauncherBridge;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.system.MprisMediaController;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

import java.util.List;

/**
 * Shared Obsidian Minimalist Frosted Glass design tokens,
 * synchronized color themes, 180ms cubic-bezier(0.16, 1, 0.3, 1) easing,
 * and crisp geometric vector icons for all Magnetic Client UI screens.
 */
public final class MagneticTheme {
	public static final float ANIM_DURATION_SEC = 0.180F;
	public static final int GLASS_TINT = 0xB80A0A0E;           // rgba(10, 10, 14, 0.72)
	public static final int GLASS_TINT_HOVER = 0xCA121218;
	public static final int GLASS_TINT_DARK = 0xD808080C;
	public static final int GLASS_BORDER = 0x1EFFFFFF;         // rgba(255, 255, 255, 0.12)
	public static final int GLASS_BORDER_BRIGHT = 0x3DFFFFFF;
	public static final int ITEM_BG = 0x8A0E0E14;
	public static final int ITEM_BG_HOVER = 0xB2181822;
	public static final int TEXT_PRIMARY = 0xFFF4F4F5;
	public static final int TEXT_SECONDARY = 0xFFA1A1AA;
	public static final int TEXT_MUTED = 0xFF71717A;
	public static final int DANGER = 0xFFEF4444;
	public static final int SUCCESS = 0xFF22C55E;
	public static final int WARNING = 0xFFF59E0B;

	public record ThemePreset(String id, String nameEn, String namePl, int argb, String hex) {
		public String name() {
			return MagneticI18n.tr(nameEn, namePl);
		}
	}

	public static final List<ThemePreset> THEMES = List.of(
		new ThemePreset("obsidian-white", "White", "Biały", 0xFFF4F4F5, "#F4F4F5"),
		new ThemePreset("magnetic-blue", "Blue", "Niebieski", 0xFF38BDF8, "#38BDF8"),
		new ThemePreset("magnetic-red", "Red", "Czerwony", 0xFFEF4444, "#EF4444"),
		new ThemePreset("magnetic-green", "Green", "Zielony", 0xFF22C55E, "#22C55E"),
		new ThemePreset("magnetic-purple", "Purple", "Fioletowy", 0xFFA855F7, "#A855F7"),
		new ThemePreset("magnetic-orange", "Orange", "Pomarańczowy", 0xFFF97316, "#F97316")
	);

	private MagneticTheme() {
	}

	public static boolean isLeftClick(int button) {
		return button == InputConstants.MOUSE_BUTTON_LEFT;
	}

	public static boolean isRightClick(int button) {
		return button == InputConstants.MOUSE_BUTTON_RIGHT;
	}

	/**
	 * Exact cubic-bezier(0.16, 1, 0.3, 1) easing curve matched across client & launcher (220ms).
	 */
	public static float easeOutQuintExpo(float t) {
		float x = Mth.clamp(t, 0.0F, 1.0F);
		if (x <= 0.0F) {
			return 0.0F;
		}
		if (x >= 1.0F) {
			return 1.0F;
		}
		// Solve cubic-bezier X(u) = x with P1x = 0.16, P2x = 0.3 via Newton-Raphson
		float u = x;
		for (int i = 0; i < 4; i++) {
			float inv = 1.0F - u;
			float bx = 3.0F * inv * inv * u * 0.16F + 3.0F * inv * u * u * 0.30F + u * u * u;
			float dbx = 3.0F * inv * inv * 0.16F + 6.0F * inv * u * (0.30F - 0.16F) + 3.0F * u * u * (1.0F - 0.30F);
			if (Math.abs(dbx) < 1e-5F) {
				break;
			}
			u = Mth.clamp(u - (bx - x) / dbx, 0.0F, 1.0F);
		}
		// Y(u) with P1y = 1.0, P2y = 1.0
		float inv = 1.0F - u;
		return 3.0F * inv * inv * u + 3.0F * inv * u * u + u * u * u;
	}

	public static int resolveAccentColor(LauncherBridge.BridgeState bridge) {
		if (bridge != null && bridge.ui_theme != null) {
			for (ThemePreset preset : THEMES) {
				if (preset.id().equalsIgnoreCase(bridge.ui_theme.theme_id)) {
					return preset.argb();
				}
			}
			if (bridge.ui_theme.accent_color != null && !bridge.ui_theme.accent_color.isBlank()) {
				return 0xFF000000 | (LauncherBridge.parseAccentArgb(bridge.ui_theme.accent_color, 0xFFF4F4F5) & 0x00FFFFFF);
			}
		}
		return 0xFFF4F4F5;
	}

	public static String resolveThemeName(LauncherBridge.BridgeState bridge) {
		if (bridge != null && bridge.ui_theme != null) {
			for (ThemePreset preset : THEMES) {
				if (preset.id().equalsIgnoreCase(bridge.ui_theme.theme_id)) {
					return preset.name();
				}
			}
			if ("custom".equalsIgnoreCase(bridge.ui_theme.theme_id)) {
				return MagneticI18n.tr("Custom Color", "Własny kolor");
			}
		}
		return MagneticI18n.tr("White", "Biały");
	}

	public static void cycleNextTheme(LauncherBridge.BridgeState current) {
		String curId = current != null && current.ui_theme != null ? current.ui_theme.theme_id : "obsidian-white";
		int idx = 0;
		for (int i = 0; i < THEMES.size(); i++) {
			if (THEMES.get(i).id().equalsIgnoreCase(curId)) {
				idx = (i + 1) % THEMES.size();
				break;
			}
		}
		ThemePreset next = THEMES.get(idx);
		int blur = current != null && current.ui_theme != null ? current.ui_theme.blur_strength : 16;
		boolean dark = current == null || current.ui_theme == null || current.ui_theme.dark_glass;
		LauncherBridge.updateUiTheme(next.id(), next.hex(), blur, dark);
	}

	public static void selectTheme(ThemePreset preset, LauncherBridge.BridgeState current) {
		int blur = current != null && current.ui_theme != null ? current.ui_theme.blur_strength : 16;
		boolean dark = current == null || current.ui_theme == null || current.ui_theme.dark_glass;
		LauncherBridge.updateUiTheme(preset.id(), preset.hex(), blur, dark);
	}

	public static void selectCustomColor(int argb, LauncherBridge.BridgeState current) {
		int blur = current != null && current.ui_theme != null ? current.ui_theme.blur_strength : 16;
		boolean dark = current == null || current.ui_theme == null || current.ui_theme.dark_glass;
		String hex = String.format("#%06X", argb & 0x00FFFFFF);
		LauncherBridge.updateUiTheme("custom", hex, blur, dark);
	}

	public static int withAlpha(int argb, int alpha) {
		return ((Mth.clamp(alpha, 0, 255)) << 24) | (argb & 0x00FFFFFF);
	}

	public static int lerpArgb(int a, int b, float t) {
		float k = Mth.clamp(t, 0.0F, 1.0F);
		int aa = (a >>> 24) & 0xFF, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
		int ba = (b >>> 24) & 0xFF, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
		int ra = Math.round(aa + (ba - aa) * k);
		int rr = Math.round(ar + (br - ar) * k);
		int rg = Math.round(ag + (bg - ag) * k);
		int rb = Math.round(ab + (bb - ab) * k);
		return (ra << 24) | (rr << 16) | (rg << 8) | rb;
	}

	public static int contrastTextOn(int bgArgb) {
		int r = (bgArgb >> 16) & 0xFF;
		int g = (bgArgb >> 8) & 0xFF;
		int b = bgArgb & 0xFF;
		double luma = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
		return luma > 0.62 ? 0xFF09090B : 0xFFFAFAFA;
	}

	public static void drawPillButton(GuiGraphicsExtractor graphics, SmoothFontRenderer font, float x, float y, float w, float h,
									  String label, float fontSize, boolean active, boolean hovered, boolean primaryAccent, int accentColor) {
		int fill;
		int border;
		int textCol;
		if (primaryAccent) {
			fill = hovered ? withAlpha(accentColor, 245) : withAlpha(accentColor, 215);
			border = withAlpha(0xFFFFFFFF, hovered ? 75 : 32);
			textCol = contrastTextOn(accentColor);
		} else if (active) {
			fill = withAlpha(accentColor, 44);
			border = withAlpha(accentColor, 145);
			textCol = TEXT_PRIMARY;
		} else if (hovered) {
			fill = 0xAA161820;
			border = 0x30FFFFFF;
			textCol = TEXT_PRIMARY;
		} else {
			fill = 0x860D0E14;
			border = 0x12FFFFFF;
			textCol = TEXT_SECONDARY;
		}
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 7.0F, fill, border);
		Render2D.drawCursorRevealGlow(graphics, x, y, w, h, 7.0F, hovered ? 1.0F : 0.45F);
		float tw = font.getWidth(label, fontSize);
		float th = font.getLineHeight(fontSize);
		font.drawString(graphics, label, x + (w - tw) * 0.5F, y + (h - th) * 0.5F - 0.5F, fontSize, textCol);
	}

	public static void drawToggleSwitch(GuiGraphicsExtractor graphics, float x, float y, float w, float h,
										float progress, float stretch, boolean hovered, int accentColor) {
		int trackOff = hovered ? 0xB0181A22 : 0x99111218;
		int trackOn = withAlpha(accentColor, hovered ? 230 : 200);
		int trackCol = lerpArgb(trackOff, trackOn, progress);
		int borderCol = lerpArgb(hovered ? 0x38FFFFFF : 0x1AFFFFFF, withAlpha(accentColor, 235), progress);
		Render2D.drawRoundedPanel(graphics, x, y, w, h, h * 0.5F, trackCol, borderCol);

		float baseKnob = h - 4.0F;
		float knobW = baseKnob * stretch;
		float maxTravel = w - 4.0F - baseKnob;
		float knobCenterX = x + 2.0F + baseKnob * 0.5F + progress * maxTravel;
		float knobX = Mth.clamp(knobCenterX - knobW * 0.5F, x + 2.0F, x + w - 2.0F - knobW);
		int knobCol = progress > 0.55F ? contrastTextOn(accentColor) : 0xFFF4F4F5;
		Render2D.drawRoundedRect(graphics, knobX, y + 2.0F, knobW, baseKnob, baseKnob * 0.5F, knobCol);
	}

	public static void drawPlayTriangle(GuiGraphicsExtractor graphics, float cx, float cy, float size, int color) {
		float half = size * 0.5F;
		float x0 = cx - half * 0.6F;
		float x1 = cx + half * 0.85F;
		float yTop = cy - half;
		float yBot = cy + half;
		Render2D.QuadBatch b = new Render2D.QuadBatch(1);
		b.triangle(x0, yTop, color, x0, yBot, color, x1, cy, color);
		b.submit(graphics);
	}

	public static void drawPauseBars(GuiGraphicsExtractor graphics, float cx, float cy, float size, int color) {
		float barW = Math.max(1.5F, size * 0.24F);
		float barH = size;
		float gap = barW * 1.15F;
		Render2D.drawRoundedRect(graphics, cx - gap * 0.5F - barW, cy - barH * 0.5F, barW, barH, 1.0F, color);
		Render2D.drawRoundedRect(graphics, cx + gap * 0.5F, cy - barH * 0.5F, barW, barH, 1.0F, color);
	}

	public static void drawPrevIcon(GuiGraphicsExtractor graphics, float cx, float cy, float size, int color) {
		float half = size * 0.5F;
		float barX = cx - half * 0.75F;
		Render2D.drawRoundedRect(graphics, barX, cy - half, Math.max(1.5F, size * 0.18F), size, 0.8F, color);
		Render2D.QuadBatch b = new Render2D.QuadBatch(1);
		float tipX = barX + size * 0.25F;
		float rightX = cx + half * 0.8F;
		b.triangle(tipX, cy, color, rightX, cy + half, color, rightX, cy - half, color);
		b.submit(graphics);
	}

	public static void drawNextIcon(GuiGraphicsExtractor graphics, float cx, float cy, float size, int color) {
		float half = size * 0.5F;
		float barW = Math.max(1.5F, size * 0.18F);
		float barX = cx + half * 0.75F - barW;
		Render2D.drawRoundedRect(graphics, barX, cy - half, barW, size, 0.8F, color);
		Render2D.QuadBatch b = new Render2D.QuadBatch(1);
		float leftX = cx - half * 0.8F;
		float tipX = barX - size * 0.1F;
		b.triangle(leftX, cy - half, color, leftX, cy + half, color, tipX, cy, color);
		b.submit(graphics);
	}

	public static void drawPlusIcon(GuiGraphicsExtractor graphics, float cx, float cy, float size, int color) {
		float thick = Math.max(1.4F, size * 0.2F);
		Render2D.drawRoundedRect(graphics, cx - size * 0.5F, cy - thick * 0.5F, size, thick, 0.7F, color);
		Render2D.drawRoundedRect(graphics, cx - thick * 0.5F, cy - size * 0.5F, thick, size, 0.7F, color);
	}

	public static void drawMediaSourceBadge(GuiGraphicsExtractor graphics, SmoothFontRenderer boldFont,
											  float x, float y, float size, MprisMediaController.SourceType src) {
		switch (src) {
			case YOUTUBE -> {
				Render2D.drawRoundedRect(graphics, x, y + 2.0F, size, size - 4.0F, 4.0F, 0xFFDC2626);
				drawPlayTriangle(graphics, x + size * 0.52F, y + size * 0.5F, size * 0.42F, 0xFFFFFFFF);
			}
			case SPOTIFY -> {
				Render2D.drawRoundedRect(graphics, x, y, size, size, size * 0.5F, 0xFF1DB954);
				float w = size * 0.56F;
				Render2D.drawRoundedRect(graphics, x + (size - w) * 0.5F, y + size * 0.34F, w, 1.6F, 0.8F, 0xFF09090B);
				Render2D.drawRoundedRect(graphics, x + (size - w * 0.84F) * 0.5F, y + size * 0.50F, w * 0.84F, 1.5F, 0.7F, 0xFF09090B);
				Render2D.drawRoundedRect(graphics, x + (size - w * 0.66F) * 0.5F, y + size * 0.65F, w * 0.66F, 1.4F, 0.7F, 0xFF09090B);
			}
			case MPV -> {
				Render2D.drawRoundedRect(graphics, x, y, size, size, size * 0.5F, 0xFF6D28D9);
				drawPlayTriangle(graphics, x + size * 0.53F, y + size * 0.5F, size * 0.40F, 0xFFF4F4F5);
			}
			default -> {
				Render2D.drawRoundedPanel(graphics, x, y, size, size, 5.0F, 0x44FFFFFF, GLASS_BORDER_BRIGHT);
				drawPlayTriangle(graphics, x + size * 0.53F, y + size * 0.5F, size * 0.38F, TEXT_PRIMARY);
			}
		}
	}
}
