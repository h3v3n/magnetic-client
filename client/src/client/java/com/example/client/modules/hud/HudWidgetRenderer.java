package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.system.MprisMediaController;
import com.example.client.system.SystemTelemetry;
import com.example.client.ui.MagneticI18n;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Central HUD widget dispatcher (Obsidian Minimalist Liquid Glass via {@link HudGlass}) and canonical
 * size table shared with MagneticClickGuiScreen's HUD Editor (real measured sizes take precedence).
 */
public final class HudWidgetRenderer {
	private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static final String[] SMALL_INTS = new String[100];

	static {
		for (int i = 0; i < SMALL_INTS.length; i++) {
			SMALL_INTS[i] = Integer.toString(i);
		}
	}

	private HudWidgetRenderer() {
	}

	private static String smallInt(int v) {
		return v >= 0 && v < SMALL_INTS.length ? SMALL_INTS[v] : Integer.toString(v);
	}

	/** Unscaled widget size: the last really drawn size when known, otherwise a sensible default. */
	public static float[] getBaseSize(ModuleId id) {
		float[] measured = HudGlass.measured(id);
		if (measured != null && measured[0] > 1.0F && measured[1] > 1.0F) {
			return new float[]{measured[0], measured[1]};
		}
		var cfg = MagneticModules.config();
		return switch (id) {
			case ARMOR_STATUS -> new float[]{"BAR".equals(cfg.armorMode) ? 76.0F : ("BOTH".equals(cfg.armorMode) ? 104.0F : 84.0F), 102.0F};
			case POTION_EFFECTS -> new float[]{"COMPACT".equals(cfg.potionMode) ? 80.0F : 142.0F, 51.0F};
			case POSITION_HUD -> new float[]{136.0F, cfg.positionShowNether ? 36.0F : 22.0F};
			case BIOME_HUD -> new float[]{120.0F, 22.0F};
			case BLOCK_ABOVE -> new float[]{138.0F, 22.0F};
			case BOSS_BAR -> ScoreboardAndBossHud.getBossBarSize();
			case COMBO_COUNTER -> new float[]{76.0F, 22.0F};
			case REACH_DISPLAY -> new float[]{104.0F, 22.0F};
			case CPS -> new float[]{92.0F, cfg.cpsShowChart ? 38.0F : 22.0F};
			case CUSTOM_IMAGE -> new float[]{Mth.clamp(cfg.customImageWidth, 32.0F, 240.0F), 56.0F};
			case CUSTOM_TEXT -> new float[]{140.0F, 22.0F};
			case DAY_COUNTER -> new float[]{70.0F, 22.0F};
			case DIRECTION_HUD -> new float[]{220.0F, 26.0F};
			case FACING_HUD -> new float[]{86.0F, 22.0F};
			case ENTITY_COUNTER -> new float[]{96.0F, 22.0F};
			case TNT_COUNTDOWN -> new float[]{80.0F, 22.0F};
			case WEATHER_HUD -> new float[]{96.0F, 22.0F};
			case SPEEDOMETER -> new float[]{112.0F, 22.0F};
			case SATURATION_HUD -> new float[]{100.0F, cfg.saturationShowExhaustion ? 32.0F : 28.0F};
			case SCOREBOARD_HUD -> ScoreboardAndBossHud.getScoreboardSize();
			case SCREENSHOT_PREVIEW -> ScreenshotManager.getSize();
			case SERVER_ADDRESS -> new float[]{142.0F, 22.0F};
			case PLAYER_HEAD -> new float[]{cfg.playerHeadShowName ? 96.0F : 28.0F, 28.0F};
			case PLAYER_SKIN_PREVIEW -> new float[]{56.0F, 76.0F};
			case MOUSE_STROKES -> new float[]{84.0F, 64.0F};
			case SHIELD_STATUS -> new float[]{92.0F, 28.0F};
			case KEYSTROKES -> new float[]{KEYS_W, keystrokesHeight()};
			case SYSTEM_WIDGETS -> new float[]{150.0F, 44.0F};
			case MEDIA_PLAYER -> new float[]{168.0F, 44.0F};
			case CLOCK -> new float[]{86.0F, 24.0F};
			default -> new float[]{100.0F, 28.0F};
		};
	}

	public static float[] getScaledSize(ModuleId id) {
		float[] base = getBaseSize(id);
		float s = MagneticModules.hudScale(id);
		return new float[]{base[0] * s, base[1] * s};
	}

	public static void renderAll(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								 float sw, float sh, int globalAccent) {
		if (mc == null || graphics == null) {
			return;
		}
		if (MagneticModules.isEnabled(ModuleId.ARMOR_STATUS)) {
			CombatAndWorldHudWidgets.renderArmorStatus(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.POTION_EFFECTS)) {
			CombatAndWorldHudWidgets.renderPotionEffects(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.POSITION_HUD)) {
			CombatAndWorldHudWidgets.renderPositionHud(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.BIOME_HUD)) {
			CombatAndWorldHudWidgets.renderBiomeHud(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.BLOCK_ABOVE)) {
			CombatAndWorldHudWidgets.renderBlockAbove(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.COMBO_COUNTER)) {
			CombatAndWorldHudWidgets.renderComboCounter(graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.REACH_DISPLAY)) {
			CombatAndWorldHudWidgets.renderReachDisplay(graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.CPS)) {
			CombatAndWorldHudWidgets.renderCpsWidget(graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.CUSTOM_IMAGE)) {
			CombatAndWorldHudWidgets.renderCustomImage(graphics, regular, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.CUSTOM_TEXT)) {
			CombatAndWorldHudWidgets.renderCustomText(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.DAY_COUNTER)) {
			CombatAndWorldHudWidgets.renderDayCounter(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.DIRECTION_HUD)) {
			CombatAndWorldHudWidgets.renderDirectionCompass(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.FACING_HUD)) {
			CombatAndWorldHudWidgets.renderFacingHud(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.ENTITY_COUNTER)) {
			CombatAndWorldHudWidgets.renderEntityCounter(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.TNT_COUNTDOWN)) {
			CombatAndWorldHudWidgets.renderTntCountdownHud(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.WEATHER_HUD)) {
			CombatAndWorldHudWidgets.renderWeatherHud(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.SPEEDOMETER)) {
			CombatAndWorldHudWidgets.renderSpeedometer(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.SATURATION_HUD)) {
			CombatAndWorldHudWidgets.renderSaturationHud(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.SERVER_ADDRESS)) {
			CombatAndWorldHudWidgets.renderServerAddress(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.PLAYER_HEAD)) {
			CombatAndWorldHudWidgets.renderPlayerHead(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.PLAYER_SKIN_PREVIEW)) {
			CombatAndWorldHudWidgets.renderPlayerSkinPreview(mc, graphics, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.MOUSE_STROKES)) {
			CombatAndWorldHudWidgets.renderMouseStrokes(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.SHIELD_STATUS)) {
			CombatAndWorldHudWidgets.renderShieldStatusHud(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.KEYSTROKES)) {
			renderKeystrokes(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.SYSTEM_WIDGETS)) {
			renderSystemWidgets(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.MEDIA_PLAYER)) {
			renderMediaPlayer(graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.CLOCK)) {
			renderClock(graphics, bold, sw, sh, globalAccent);
		}

		ScreenshotManager.render(graphics, regular, bold, sw, sh, globalAccent);
	}

	// ───────────────────────── Keystrokes ─────────────────────────

	private static final float KEYS_W = 72.0F;
	private static final float KEY = 22.0F;
	private static final float KEY_GAP = 3.0F;
	private static final float MOUSE_ROW_H = 21.0F;
	private static final float SPACE_H = 9.0F;

	/** Per-key press spring (scale-down with a hint of overshoot) + 180 ms Hyprland fill fade. */
	private static final class KeyAnim {
		final MotionEngine.Spring press = new MotionEngine.Spring(0.0F, 38.0F, 0.58F);
		final MotionEngine.TimedValue fill = new MotionEngine.TimedValue(0.0F);
		String label = "";
		float labelW;

		void update(boolean down) {
			this.press.setTarget(down ? 1.0F : 0.0F);
			this.press.update();
			this.fill.setTarget(down ? 1.0F : 0.0F);
		}
	}

	private static final KeyAnim K_W = new KeyAnim();
	private static final KeyAnim K_A = new KeyAnim();
	private static final KeyAnim K_S = new KeyAnim();
	private static final KeyAnim K_D = new KeyAnim();
	private static final KeyAnim K_SPACE = new KeyAnim();
	private static final KeyAnim K_LMB = new KeyAnim();
	private static final KeyAnim K_RMB = new KeyAnim();
	private static long keyLabelsRefreshMs = 0L;

	private static float keystrokesHeight() {
		return KEY * 2.0F + KEY_GAP * 2.0F + (MagneticModules.config().keystrokesShowMouse ? MOUSE_ROW_H + KEY_GAP : 0.0F) + SPACE_H;
	}

	private static void refreshKeyLabels(Minecraft mc, SmoothFontRenderer bold) {
		long now = System.currentTimeMillis();
		if (now - keyLabelsRefreshMs < 1000L && !K_W.label.isEmpty()) {
			return;
		}
		keyLabelsRefreshMs = now;
		setKeyLabel(K_W, mc.options.keyUp, "W", bold);
		setKeyLabel(K_A, mc.options.keyLeft, "A", bold);
		setKeyLabel(K_S, mc.options.keyDown, "S", bold);
		setKeyLabel(K_D, mc.options.keyRight, "D", bold);
		String lmb = MagneticI18n.tr("LMB", "LPM");
		String rmb = MagneticI18n.tr("RMB", "PPM");
		K_LMB.label = lmb;
		K_LMB.labelW = bold.getWidth(lmb, 6.4F);
		K_RMB.label = rmb;
		K_RMB.labelW = bold.getWidth(rmb, 6.4F);
	}

	private static void setKeyLabel(KeyAnim k, KeyMapping mapping, String fallback, SmoothFontRenderer bold) {
		String s;
		try {
			s = mapping.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT);
		} catch (Throwable t) {
			s = fallback;
		}
		if (s.isBlank()) s = fallback;
		if (s.length() > 3) s = s.substring(0, 3);
		if (!s.equals(k.label)) {
			k.label = s;
			k.labelW = bold.getWidth(s, 8.0F);
		}
	}

	private static void renderKeystrokes(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										 float sw, float sh, int globalAccent) {
		refreshKeyLabels(mc, bold);
		boolean showMouse = MagneticModules.config().keystrokesShowMouse;
		K_W.update(mc.options.keyUp.isDown());
		K_A.update(mc.options.keyLeft.isDown());
		K_S.update(mc.options.keyDown.isDown());
		K_D.update(mc.options.keyRight.isDown());
		K_SPACE.update(mc.options.keyJump.isDown());
		K_LMB.update(mc.mouseHandler.isLeftPressed());
		K_RMB.update(mc.mouseHandler.isRightPressed());

		float h = keystrokesHeight();
		if (!HudGlass.begin(graphics, ModuleId.KEYSTROKES, KEYS_W, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.KEYSTROKES, globalAccent);
		MagneticModules.ModuleState st = MagneticModules.state(ModuleId.KEYSTROKES);
		boolean glass = st.showBackground;
		boolean blur = glass && HudGlass.canBlur(st);

		float row2 = KEY + KEY_GAP;
		drawKey(graphics, bold, K_W, row2, 0.0F, KEY, KEY, accent, glass, blur);
		drawKey(graphics, bold, K_A, 0.0F, row2, KEY, KEY, accent, glass, blur);
		drawKey(graphics, bold, K_S, row2, row2, KEY, KEY, accent, glass, blur);
		drawKey(graphics, bold, K_D, row2 * 2.0F, row2, KEY, KEY, accent, glass, blur);
		float y = row2 * 2.0F;
		if (showMouse) {
			float mw = (KEYS_W - KEY_GAP) * 0.5F;
			drawMouseKey(graphics, regular, bold, K_LMB, 0.0F, y, mw, MOUSE_ROW_H, MagneticModules.getLeftCps(), accent, glass, blur);
			drawMouseKey(graphics, regular, bold, K_RMB, mw + KEY_GAP, y, mw, MOUSE_ROW_H, MagneticModules.getRightCps(), accent, glass, blur);
			y += MOUSE_ROW_H + KEY_GAP;
		}
		drawKeyFrame(graphics, K_SPACE, 0.0F, y, KEYS_W, SPACE_H, 4.5F, accent, glass, blur);
		// Slim space bar glyph
		float fill = K_SPACE.fill.get();
		int glyph = MagneticTheme.lerpArgb(0x66FFFFFF, MagneticTheme.contrastTextOn(accent), fill);
		withKeyScale(graphics, K_SPACE, 0.0F, y, KEYS_W, SPACE_H);
		Render2D.drawRoundedRect(graphics, KEYS_W * 0.5F - 9.0F, y + SPACE_H * 0.5F - 0.75F, 18.0F, 1.5F, 0.75F, glyph);
		graphics.pose().popMatrix();
		HudGlass.end(graphics);
	}

	/** Pushes the spring scale-down (max -7 %) around the key centre; pair with popMatrix. */
	private static void withKeyScale(GuiGraphicsExtractor graphics, KeyAnim k, float x, float y, float w, float h) {
		float s = 1.0F - 0.07F * k.press.get();
		graphics.pose().pushMatrix();
		graphics.pose().translate(x + w * 0.5F, y + h * 0.5F);
		graphics.pose().scale(s, s);
		graphics.pose().translate(-(x + w * 0.5F), -(y + h * 0.5F));
	}

	private static void drawKeyFrame(GuiGraphicsExtractor graphics, KeyAnim k, float x, float y, float w, float h, float r,
									 int accent, boolean glass, boolean blur) {
		float fill = k.fill.get();
		withKeyScale(graphics, k, x, y, w, h);
		if (fill > 0.01F) {
			// Soft accent bloom behind the pressed key
			Render2D.drawRoundedRect(graphics, x - 1.5F, y - 1.5F, w + 3.0F, h + 3.0F, r + 1.5F, Render2D.withAlpha(accent, Math.round(52.0F * fill)));
		}
		if (glass) {
			int border = MagneticTheme.lerpArgb(HudGlass.BORDER, Render2D.withAlpha(accent, 235), fill);
			HudGlass.surface(graphics, x, y, w, h, r, accent, border, blur, false);
		}
		if (fill > 0.01F) {
			Render2D.drawRoundedRect(graphics, x, y, w, h, r, Render2D.withAlpha(accent, Math.round(196.0F * fill)));
		}
		graphics.pose().popMatrix();
	}

	private static void drawKey(GuiGraphicsExtractor graphics, SmoothFontRenderer bold, KeyAnim k,
								float x, float y, float w, float h, int accent, boolean glass, boolean blur) {
		drawKeyFrame(graphics, k, x, y, w, h, 7.0F, accent, glass, blur);
		float fill = k.fill.get();
		int textCol = MagneticTheme.lerpArgb(MagneticTheme.TEXT_PRIMARY, MagneticTheme.contrastTextOn(accent), fill);
		withKeyScale(graphics, k, x, y, w, h);
		bold.drawString(graphics, k.label, x + (w - k.labelW) * 0.5F, y + HudGlass.textY(h, 8.0F), 8.0F, textCol);
		graphics.pose().popMatrix();
	}

	private static void drawMouseKey(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold, KeyAnim k,
									 float x, float y, float w, float h, int cps, int accent, boolean glass, boolean blur) {
		drawKeyFrame(graphics, k, x, y, w, h, 7.0F, accent, glass, blur);
		float fill = k.fill.get();
		int textCol = MagneticTheme.lerpArgb(MagneticTheme.TEXT_PRIMARY, MagneticTheme.contrastTextOn(accent), fill);
		int subCol = MagneticTheme.lerpArgb(HudGlass.LABEL, Render2D.multiplyAlpha(MagneticTheme.contrastTextOn(accent), 0.75F), fill);
		withKeyScale(graphics, k, x, y, w, h);
		bold.drawString(graphics, k.label, x + (w - k.labelW) * 0.5F, y + 3.5F, 6.4F, textCol);
		String c = smallInt(cps);
		float cw = regular.getWidth(c, 6.6F);
		regular.drawString(graphics, c, x + (w - cw) * 0.5F, y + 11.5F, 6.6F, subCol);
		graphics.pose().popMatrix();
	}

	// ───────────────────────── System / media / clock ─────────────────────────

	private static int cachedSysCpu = Integer.MIN_VALUE;
	private static float cachedSysRam = -1.0F;
	private static int cachedSysGpuTemp = Integer.MIN_VALUE;
	private static int cachedSysCpuTemp = Integer.MIN_VALUE;
	private static int cachedSysFps = -1;
	private static final String[] SYS_LABEL = new String[4];
	private static final String[] SYS_VALUE = {"", "", "", ""};
	private static final float[] SYS_VALUE_W = new float[4];

	private static void renderSystemWidgets(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											float sw, float sh, int globalAccent) {
		float w = 150.0F;
		float h = 44.0F;
		SystemTelemetry.Snapshot snap = SystemTelemetry.getSnapshot();
		int curFps = mc.getFps();
		if (snap.cpuPercent() != cachedSysCpu || Math.abs(snap.ramUsedGb() - cachedSysRam) > 0.05F
			|| snap.gpuTempC() != cachedSysGpuTemp || snap.cpuTempC() != cachedSysCpuTemp || curFps != cachedSysFps) {
			cachedSysCpu = snap.cpuPercent();
			cachedSysRam = snap.ramUsedGb();
			cachedSysGpuTemp = snap.gpuTempC();
			cachedSysCpuTemp = snap.cpuTempC();
			cachedSysFps = curFps;
			SYS_LABEL[0] = "CPU";
			SYS_VALUE[0] = cachedSysCpu + "%";
			SYS_LABEL[1] = "RAM";
			SYS_VALUE[1] = String.format(Locale.ROOT, "%.1f GB", cachedSysRam);
			SYS_LABEL[2] = cachedSysGpuTemp > 0 ? "GPU" : "FPS";
			SYS_VALUE[2] = cachedSysGpuTemp > 0 ? cachedSysGpuTemp + "°C" : Integer.toString(curFps);
			SYS_LABEL[3] = cachedSysCpuTemp > 0 ? MagneticI18n.tr("CPU °C", "CPU °C") : "FPS";
			SYS_VALUE[3] = cachedSysCpuTemp > 0 ? cachedSysCpuTemp + "°C" : Integer.toString(curFps);
			if (cachedSysGpuTemp <= 0 && cachedSysCpuTemp <= 0) {
				SYS_LABEL[3] = "";
				SYS_VALUE[3] = "";
			}
			for (int i = 0; i < 4; i++) SYS_VALUE_W[i] = bold.getWidth(SYS_VALUE[i], 7.8F);
		}
		if (!HudGlass.begin(graphics, ModuleId.SYSTEM_WIDGETS, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SYSTEM_WIDGETS, globalAccent);
		HudGlass.background(graphics, ModuleId.SYSTEM_WIDGETS, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD, accent);
		float colW = (w - HudGlass.PAD_X * 2.0F - 8.0F) * 0.5F;
		Render2D.drawRoundedRect(graphics, w * 0.5F - 0.5F, 9.0F, 1.0F, h - 18.0F, 0.5F, 0x12FFFFFF);
		for (int i = 0; i < 4; i++) {
			if (SYS_VALUE[i].isEmpty()) continue;
			float cx = HudGlass.PAD_X + (i % 2) * (colW + 8.0F);
			float cy = i < 2 ? 8.0F : 24.0F;
			regular.drawString(graphics, SYS_LABEL[i], cx, cy + 1.3F, HudGlass.LABEL_SIZE, HudGlass.LABEL);
			bold.drawString(graphics, SYS_VALUE[i], cx + colW - SYS_VALUE_W[i], cy, 7.8F, i == 2 ? accent : HudGlass.VALUE);
		}
		HudGlass.end(graphics);
	}

	private static String cachedMediaRawTitle = null;
	private static String cachedMediaRawArtist = null;
	private static String cachedMediaTitle = "";
	private static String cachedMediaArtist = "";
	private static MprisMediaController.SourceType lastMediaSource = MprisMediaController.SourceType.NONE;
	private static float lastMediaProgress = 0.0F;
	private static boolean lastMediaPlaying = false;

	private static void renderMediaPlayer(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										  float sw, float sh, int globalAccent) {
		MprisMediaController.MediaState media = MprisMediaController.getState();
		boolean active = media != null && media.active();
		if (active) {
			String rawTitle = media.title();
			String rawArtist = media.artist();
			if (!java.util.Objects.equals(rawTitle, cachedMediaRawTitle) || !java.util.Objects.equals(rawArtist, cachedMediaRawArtist)) {
				cachedMediaRawTitle = rawTitle;
				cachedMediaRawArtist = rawArtist;
				String t = rawTitle != null && !rawTitle.isBlank() ? rawTitle : MagneticI18n.tr("Playing", "Odtwarzanie");
				if (t.length() > 22) t = t.substring(0, 21) + "…";
				cachedMediaTitle = t;
				String a = rawArtist != null ? rawArtist : "";
				if (a.length() > 24) a = a.substring(0, 23) + "…";
				cachedMediaArtist = a;
			}
			lastMediaSource = media.sourceType();
			lastMediaProgress += (media.progress() - lastMediaProgress) * MotionEngine.smoothFactor(6.0F);
			lastMediaPlaying = media.playing();
		}
		float presence = HudGlass.presence(ModuleId.MEDIA_PLAYER, active);
		float w = 168.0F;
		float h = 44.0F;
		if (cachedMediaTitle.isEmpty() && !HudGlass.isEditorPreview()) {
			HudGlass.reportSize(ModuleId.MEDIA_PLAYER, w, h);
			return;
		}
		if (!HudGlass.begin(graphics, ModuleId.MEDIA_PLAYER, w, h, sw, sh, presence)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.MEDIA_PLAYER, globalAccent);
		HudGlass.background(graphics, ModuleId.MEDIA_PLAYER, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD, accent);
		MagneticTheme.drawMediaSourceBadge(graphics, bold, 8.0F, 9.0F, 20.0F, lastMediaSource);
		bold.drawString(graphics, cachedMediaTitle, 34.0F, 9.0F, 8.0F, HudGlass.a(HudGlass.VALUE));
		regular.drawString(graphics, cachedMediaArtist, 34.0F, 20.5F, 6.8F, HudGlass.a(HudGlass.LABEL));
		int barCol = lastMediaPlaying ? accent : 0xFF71717A;
		HudGlass.bar(graphics, 34.0F, h - 8.5F, w - 34.0F - HudGlass.PAD_X, 2.0F, lastMediaProgress, barCol);
		HudGlass.end(graphics);
	}

	private static long cachedClockSec = -1L;
	private static String cachedClockStr = "00:00:00";
	private static float cachedClockWidth = -1.0F;

	private static void renderClock(GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
									float sw, float sh, int globalAccent) {
		long sec = System.currentTimeMillis() / 1000L;
		if (sec != cachedClockSec || cachedClockWidth < 0.0F) {
			cachedClockSec = sec;
			cachedClockStr = LocalTime.now().format(CLOCK_FMT);
			cachedClockWidth = bold.getWidth(cachedClockStr, 9.0F);
		}
		float w = Math.max(80.0F, cachedClockWidth + 26.0F);
		float h = 24.0F;
		if (!HudGlass.begin(graphics, ModuleId.CLOCK, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CLOCK, globalAccent);
		HudGlass.background(graphics, ModuleId.CLOCK, 0.0F, 0.0F, w, h, HudGlass.RADIUS_PILL + 1.0F, accent);
		// Accent "live" dot breathing once per second
		float phase = (System.currentTimeMillis() % 1000L) / 1000.0F;
		float breathe = 0.55F + 0.45F * (0.5F + 0.5F * Mth.cos(phase * Mth.TWO_PI));
		Render2D.drawCircleFilled(graphics, 10.0F, h * 0.5F, 2.2F, Render2D.multiplyAlpha(accent, breathe));
		bold.drawString(graphics, cachedClockStr, 16.0F + (w - 16.0F - HudGlass.PAD_X - cachedClockWidth) * 0.5F,
			HudGlass.textY(h, 9.0F), 9.0F, HudGlass.VALUE);
		HudGlass.end(graphics);
	}
}
