package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.compat.OptimizationCompat;
import com.example.client.render.MagneticBlurRenderer;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/**
 * Unified Obsidian Minimalist Liquid Glass renderer for every in-game HUD widget.
 *
 * <ul>
 *   <li>Glass card / pill background (radius 9–12 px), optional real-time blur (respects the per-widget
 *       blur toggle, the global "HUD Widget Background Blur" option and Iris shader packs), 1 px border,
 *       soft top highlight and a discreet accent tick — the same language as the title / options screens.</li>
 *   <li>Typography: muted label + bright value (no legacy {@code [...]} brackets).</li>
 *   <li>Presence (fade + 0.94→1 scale pop) for dynamic widgets, glowing progress bars.</li>
 *   <li>Measured widget sizes for the HUD editor (hit boxes, snap guides).</li>
 * </ul>
 *
 * <p>Everything here is allocation free per frame; text is cached through {@link CachedText}.</p>
 */
public final class HudGlass {
	public static final float RADIUS_PILL = 9.0F;
	public static final float RADIUS_CARD = 12.0F;

	public static final int TINT_BLUR = 0x8608090D;
	public static final int TINT_SOLID = 0xB208090E;
	public static final int BORDER = 0x1FFFFFFF;
	public static final int HIGHLIGHT = 0x2CFFFFFF;
	public static final int LABEL = 0xFF8B8B96;
	public static final int VALUE = MagneticTheme.TEXT_PRIMARY;
	public static final int TRACK = 0x1CFFFFFF;

	public static final float LABEL_SIZE = 6.6F;
	public static final float VALUE_SIZE = 8.2F;
	public static final float PAD_X = 9.0F;
	public static final float PILL_H = 22.0F;

	private static final int MODULE_COUNT = ModuleId.values().length;
	private static final float[] PRESENCE = new float[MODULE_COUNT];
	private static final float[][] MEASURED = new float[MODULE_COUNT][];

	/** Alpha multiplier of the widget currently being drawn (fade in / out). */
	private static float alpha = 1.0F;
	private static boolean glassPushed = false;
	private static long editorPreviewUntilMs = 0L;

	private HudGlass() {
	}

	// ───────────────────────── Fade / presence ─────────────────────────

	/** Called every frame by the HUD editor so hidden dynamic widgets (no potions, combo 0...) stay previewable. */
	public static void markEditorPreview() {
		editorPreviewUntilMs = System.currentTimeMillis() + 250L;
	}

	public static boolean isEditorPreview() {
		return System.currentTimeMillis() < editorPreviewUntilMs;
	}

	/**
	 * Smoothly animated 0..1 visibility of a dynamic widget. Call exactly once per frame per widget.
	 * Appear is quicker than disappear so new information pops in, and old one gracefully leaves.
	 */
	public static float presence(ModuleId id, boolean visible) {
		boolean show = visible || isEditorPreview();
		int i = id.ordinal();
		float cur = PRESENCE[i];
		float target = show ? 1.0F : 0.0F;
		if (cur != target) {
			cur += (target - cur) * MotionEngine.smoothFactor(show ? 16.0F : 11.0F);
			if (Math.abs(target - cur) < 0.004F) {
				cur = target;
			}
			PRESENCE[i] = cur;
		}
		return cur;
	}

	public static float alpha() {
		return alpha;
	}

	/** Nested fade for a sub-element (e.g. one potion pill); returns the previous alpha for {@link #endFade}. */
	public static float beginFade(float rowAlpha) {
		float prev = alpha;
		float a = Mth.clamp(rowAlpha, 0.0F, 1.0F);
		alpha = prev * a;
		Render2D.pushGlassOpacity(a);
		return prev;
	}

	public static void endFade(float previousAlpha) {
		Render2D.popGlassOpacity();
		alpha = previousAlpha;
	}

	/** Applies the current widget fade to an ARGB colour. */
	public static int a(int argb) {
		return alpha >= 0.999F ? argb : Render2D.multiplyAlpha(argb, alpha);
	}

	// ───────────────────────── Placement ─────────────────────────

	public static void reportSize(ModuleId id, float baseW, float baseH) {
		float[] m = MEASURED[id.ordinal()];
		if (m == null) {
			MEASURED[id.ordinal()] = new float[]{baseW, baseH};
		} else {
			m[0] = baseW;
			m[1] = baseH;
		}
	}

	/** Last real (unscaled) size the widget was drawn with, or {@code null} if it was never drawn. */
	public static float[] measured(ModuleId id) {
		return MEASURED[id.ordinal()];
	}

	/**
	 * Pushes the widget transform (position from the HUD layout, per-widget scale) plus, while fading,
	 * a 0.94→1 pop around the widget centre and a 4 px rise. Returns {@code false} (nothing pushed) when invisible.
	 */
	public static boolean begin(GuiGraphicsExtractor graphics, ModuleId id, float w, float h, float sw, float sh, float presence) {
		reportSize(id, w, h);
		if (presence <= 0.003F) {
			return false;
		}
		MagneticModules.ModuleState st = MagneticModules.state(id);
		float scale = MagneticModules.hudScale(id);
		float wx = Mth.clamp(st.hudX, 4.0F, Math.max(4.0F, sw - w * scale - 4.0F));
		float wy = Mth.clamp(st.hudY, 4.0F, Math.max(4.0F, sh - h * scale - 4.0F));
		graphics.pose().pushMatrix();
		graphics.pose().translate(wx, wy);
		graphics.pose().scale(scale, scale);
		if (presence < 0.999F) {
			float e = MotionEngine.easeHyprland(presence);
			float pop = 0.94F + 0.06F * e;
			graphics.pose().translate(w * 0.5F, h * 0.5F + (1.0F - e) * 4.0F);
			graphics.pose().scale(pop, pop);
			graphics.pose().translate(-w * 0.5F, -h * 0.5F);
			alpha = Mth.clamp(presence, 0.0F, 1.0F);
			Render2D.pushGlassOpacity(alpha);
			glassPushed = true;
		} else {
			alpha = 1.0F;
		}
		return true;
	}

	public static void end(GuiGraphicsExtractor graphics) {
		graphics.pose().popMatrix();
		if (glassPushed) {
			Render2D.popGlassOpacity();
			glassPushed = false;
		}
		alpha = 1.0F;
	}

	// ───────────────────────── Glass surfaces ─────────────────────────

	public static boolean canBlur(MagneticModules.ModuleState st) {
		return st.useBlur && blurAvailable();
	}

	/** Real-time blur is usable: global option on, no Iris shader pack and the blurred frame was captured. */
	public static boolean blurAvailable() {
		return MagneticModules.config().hudRealTimeBlur
			&& !OptimizationCompat.isIrisShaderActive()
			&& MagneticBlurRenderer.getInstance().getBlurTextureView(false) != null;
	}

	/** Widget background honouring the module's Background / Blur / custom accent settings. */
	public static void background(GuiGraphicsExtractor graphics, ModuleId id, float x, float y, float w, float h,
								  float radius, int accent) {
		MagneticModules.ModuleState st = MagneticModules.state(id);
		if (!st.showBackground) {
			return;
		}
		boolean customAccent = (st.accentColor & 0x00FFFFFF) != 0;
		int border = customAccent ? Render2D.withAlpha(accent, 84) : BORDER;
		surface(graphics, x, y, w, h, radius, accent, border, canBlur(st), true);
	}

	/**
	 * Raw glass surface: blurred (frosted) or solid obsidian fill, 1 px border, top highlight and optional accent tick.
	 */
	public static void surface(GuiGraphicsExtractor graphics, float x, float y, float w, float h, float radius,
							   int accent, int border, boolean blur, boolean accentTick) {
		if (w <= 1.0F || h <= 1.0F) {
			return;
		}
		float r = Mth.clamp(radius, 2.0F, Math.min(w, h) * 0.5F);
		if (blur) {
			// Glass opacity (fade) is applied by the shader through pushGlassOpacity()
			Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, r, TINT_BLUR, border, false);
		} else {
			Render2D.drawRoundedPanel(graphics, x, y, w, h, r, a(TINT_SOLID), a(border));
		}
		// Soft top highlight (liquid glass rim light), fading towards the rounded corners
		float hx = x + r * 0.7F;
		float hw = w - r * 1.4F;
		if (hw > 4.0F) {
			float half = hw * 0.5F;
			Render2D.fillGradientHorizontal(graphics, hx, y + 1.0F, half, 0.75F, 0x00FFFFFF, a(HIGHLIGHT));
			Render2D.fillGradientHorizontal(graphics, hx + half, y + 1.0F, half, 0.75F, a(HIGHLIGHT), 0x00FFFFFF);
		}
		if (accentTick && w > r * 2.0F + 14.0F) {
			Render2D.drawRoundedRect(graphics, x + r, y, 12.0F, 1.25F, 0.6F, a(Render2D.withAlpha(accent, 205)));
		}
	}

	// ───────────────────────── Typography ─────────────────────────

	public static float textY(float boxH, float size) {
		return (boxH - size) * 0.5F - 0.25F;
	}

	/** Width of a "LABEL  value" stat pill. */
	public static float statWidth(float labelW, float valueW) {
		return PAD_X + labelW + (labelW > 0.0F ? 6.0F : 0.0F) + valueW + PAD_X;
	}

	/** Muted uppercase label on the left, bright value right-aligned. */
	public static void stat(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
							float w, float h, String label, float labelW, String value, float valueW, int valueColor) {
		if (label != null && !label.isEmpty()) {
			regular.drawString(graphics, label, PAD_X, textY(h, LABEL_SIZE) + 0.6F, LABEL_SIZE, a(LABEL));
		}
		bold.drawString(graphics, value, w - PAD_X - valueW, textY(h, VALUE_SIZE), VALUE_SIZE, a(valueColor));
	}

	// ───────────────────────── Bars ─────────────────────────

	/** Thin progress bar with a soft glow halo around the filled part. */
	public static void bar(GuiGraphicsExtractor graphics, float x, float y, float w, float h, float frac, int color) {
		float r = h * 0.5F;
		Render2D.drawRoundedRect(graphics, x, y, w, h, r, a(TRACK));
		float fw = w * Mth.clamp(frac, 0.0F, 1.0F);
		if (fw < 0.6F) {
			return;
		}
		fw = Math.max(fw, h);
		Render2D.drawRoundedRect(graphics, x - 1.0F, y - 1.0F, fw + 2.0F, h + 2.0F, r + 1.0F, a(Render2D.withAlpha(color, 46)));
		Render2D.drawRoundedRect(graphics, x, y, fw, h, r, a(color));
	}

	/** Durability colour: green → yellow → red, smoothly interpolated. */
	public static int durabilityColor(float frac) {
		float f = Mth.clamp(frac, 0.0F, 1.0F);
		if (f > 0.5F) {
			return MagneticTheme.lerpArgb(0xFFFACC15, 0xFF4ADE80, (f - 0.5F) * 2.0F);
		}
		return MagneticTheme.lerpArgb(0xFFEF4444, 0xFFFACC15, Mth.clamp((f - 0.08F) / 0.42F, 0.0F, 1.0F));
	}

	// ───────────────────────── String cache ─────────────────────────

	/**
	 * Formatted HUD string cache: rebuilt only when its key changes, and at most every {@code minIntervalMs}
	 * for fast-changing values (speed, TNT fuse...). Keeps the per-frame HUD free of String/Formatter garbage.
	 */
	public static final class CachedText {
		private long key = Long.MIN_VALUE;
		private long lastMs = 0L;
		public String text = "";
		public float width = 0.0F;

		/** @return true when the caller should rebuild {@link #text} (then call {@link #set}). */
		public boolean stale(long newKey, long minIntervalMs) {
			if (newKey == this.key) {
				return false;
			}
			long now = System.currentTimeMillis();
			if (this.key != Long.MIN_VALUE && now - this.lastMs < minIntervalMs) {
				return false;
			}
			this.key = newKey;
			this.lastMs = now;
			return true;
		}

		public void set(String text, float width) {
			this.text = text;
			this.width = width;
		}

		public void invalidate() {
			this.key = Long.MIN_VALUE;
		}
	}
}
