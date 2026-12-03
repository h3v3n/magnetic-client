package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.system.MprisMediaController;
import com.example.client.system.SystemTelemetry;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * Central HUD widget dispatcher (Obsidian Minimalist + real-time blur / translucency + 180 ms animations)
 * and canonical size table shared with MagneticClickGuiScreen's HUD Editor.
 */
public final class HudWidgetRenderer {
	private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

	private static MotionEngine.TimedValue keyW;
	private static MotionEngine.TimedValue keyA;
	private static MotionEngine.TimedValue keyS;
	private static MotionEngine.TimedValue keyD;
	private static MotionEngine.TimedValue keySpace;

	private static long cachedClockSec = -1L;
	private static String cachedClockStr = "00:00:00";
	private static float cachedClockWidth = -1.0F;

	private static int cachedSysCpu = -1;
	private static float cachedSysRam = -1.0F;
	private static int cachedSysGpuTemp = -1;
	private static int cachedSysCpuTemp = -1;
	private static int cachedSysFps = -1;
	private static String cachedSysLine1 = "";
	private static String cachedSysLine2 = "";

	private static String cachedMediaRawTitle = null;
	private static String cachedMediaRawArtist = null;
	private static String cachedMediaTitle = "";
	private static String cachedMediaArtist = "";

	private HudWidgetRenderer() {
	}

	public static float[] getBaseSize(ModuleId id) {
		return switch (id) {
			case ARMOR_STATUS -> new float[]{96.0F, 82.0F};
			case POTION_EFFECTS -> new float[]{"COMPACT".equals(MagneticModules.config().potionMode) ? 76.0F : 138.0F, 72.0F};
			case POSITION_HUD -> new float[]{136.0F, MagneticModules.config().positionShowNether ? 44.0F : 30.0F};
			case BIOME_HUD -> new float[]{120.0F, 24.0F};
			case BLOCK_ABOVE -> new float[]{138.0F, 24.0F};
			case BOSS_BAR -> ScoreboardAndBossHud.getBossBarSize();
			case COMBO_COUNTER -> new float[]{88.0F, 24.0F};
			case CPS -> new float[]{96.0F, MagneticModules.config().cpsShowChart ? 40.0F : 24.0F};
			case CUSTOM_IMAGE -> new float[]{Mth.clamp(MagneticModules.config().customImageWidth, 32.0F, 240.0F), 56.0F};
			case CUSTOM_TEXT -> new float[]{140.0F, 24.0F};
			case DAY_COUNTER -> new float[]{82.0F, 24.0F};
			case DIRECTION_HUD -> new float[]{220.0F, 28.0F};
			case FACING_HUD -> new float[]{88.0F, 24.0F};
			case ENTITY_COUNTER -> new float[]{96.0F, 24.0F};
			case TNT_COUNTDOWN -> new float[]{96.0F, 24.0F};
			case WEATHER_HUD -> new float[]{88.0F, 24.0F};
			case SPEEDOMETER -> new float[]{94.0F, 24.0F};
			case SATURATION_HUD -> new float[]{96.0F, MagneticModules.config().saturationShowExhaustion ? 30.0F : 24.0F};
			case SCOREBOARD_HUD -> ScoreboardAndBossHud.getScoreboardSize();
			case SCREENSHOT_PREVIEW -> ScreenshotManager.getSize();
			case SERVER_ADDRESS -> new float[]{142.0F, 24.0F};
			case PLAYER_HEAD -> new float[]{MagneticModules.config().playerHeadShowName ? 96.0F : 28.0F, 28.0F};
			case PLAYER_SKIN_PREVIEW -> new float[]{52.0F, 68.0F};
			case MOUSE_STROKES -> new float[]{84.0F, 64.0F};
			case SHIELD_STATUS -> new float[]{88.0F, 24.0F};
			case KEYSTROKES -> new float[]{72.0F, 68.0F};
			case SYSTEM_WIDGETS -> new float[]{150.0F, 48.0F};
			case MEDIA_PLAYER -> new float[]{164.0F, 42.0F};
			case CLOCK -> new float[]{96.0F, 26.0F};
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
			CombatAndWorldHudWidgets.renderComboCounter(graphics, bold, sw, sh, globalAccent);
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
			CombatAndWorldHudWidgets.renderDayCounter(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.DIRECTION_HUD)) {
			CombatAndWorldHudWidgets.renderDirectionCompass(mc, graphics, regular, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.FACING_HUD)) {
			CombatAndWorldHudWidgets.renderFacingHud(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.ENTITY_COUNTER)) {
			CombatAndWorldHudWidgets.renderEntityCounter(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.TNT_COUNTDOWN)) {
			CombatAndWorldHudWidgets.renderTntCountdownHud(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.WEATHER_HUD)) {
			CombatAndWorldHudWidgets.renderWeatherHud(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.SPEEDOMETER)) {
			CombatAndWorldHudWidgets.renderSpeedometer(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.SATURATION_HUD)) {
			CombatAndWorldHudWidgets.renderSaturationHud(mc, graphics, bold, sw, sh, globalAccent);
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
			CombatAndWorldHudWidgets.renderShieldStatusHud(mc, graphics, bold, sw, sh, globalAccent);
		}
		if (MagneticModules.isEnabled(ModuleId.KEYSTROKES)) {
			renderKeystrokes(mc, graphics, bold, sw, sh, globalAccent);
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

	private static void renderKeystrokes(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										 float sw, float sh, int globalAccent) {
		if (keyW == null) keyW = new MotionEngine.TimedValue(0.0F);
		if (keyA == null) keyA = new MotionEngine.TimedValue(0.0F);
		if (keyS == null) keyS = new MotionEngine.TimedValue(0.0F);
		if (keyD == null) keyD = new MotionEngine.TimedValue(0.0F);
		if (keySpace == null) keySpace = new MotionEngine.TimedValue(0.0F);

		keyW.setTarget(mc.options.keyUp.isDown() ? 1.0F : 0.0F);
		keyA.setTarget(mc.options.keyLeft.isDown() ? 1.0F : 0.0F);
		keyS.setTarget(mc.options.keyDown.isDown() ? 1.0F : 0.0F);
		keyD.setTarget(mc.options.keyRight.isDown() ? 1.0F : 0.0F);
		keySpace.setTarget(mc.options.keyJump.isDown() ? 1.0F : 0.0F);

		int accent = MagneticModules.resolveWidgetAccent(ModuleId.KEYSTROKES, globalAccent);
		float keySz = 22.0F;
		float gap = 3.0F;
		CombatAndWorldHudWidgets.beginWidget(graphics, ModuleId.KEYSTROKES, 72.0F, 68.0F, sw, sh);
		drawKeyBox(graphics, bold, keySz + gap, 0.0F, keySz, keySz, "W", keyW.get(), accent);
		drawKeyBox(graphics, bold, 0.0F, keySz + gap, keySz, keySz, "A", keyA.get(), accent);
		drawKeyBox(graphics, bold, keySz + gap, keySz + gap, keySz, keySz, "S", keyS.get(), accent);
		drawKeyBox(graphics, bold, (keySz + gap) * 2.0F, keySz + gap, keySz, keySz, "D", keyD.get(), accent);
		drawKeyBox(graphics, bold, 0.0F, (keySz + gap) * 2.0F, keySz * 3.0F + gap * 2.0F, 16.0F, "SPACE", keySpace.get(), accent);
		graphics.pose().popMatrix();
	}

	private static void drawKeyBox(GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
								   float x, float y, float w, float h, String label, float activeT, int accent) {
		var st = MagneticModules.state(ModuleId.KEYSTROKES);
		int baseFill = st.showBackground ? 0x9A09090D : 0x00000000;
		int fill = MagneticTheme.lerpArgb(baseFill, MagneticTheme.withAlpha(accent, 195), activeT);
		int border = MagneticTheme.lerpArgb(st.showBackground ? 0x18FFFFFF : 0x00000000, MagneticTheme.withAlpha(accent, 235), activeT);
		int textCol = activeT > 0.55F ? MagneticTheme.contrastTextOn(accent) : MagneticTheme.TEXT_PRIMARY;
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 5.0F, fill, border);
		float tw = bold.getWidth(label, 8.0F);
		bold.drawString(graphics, label, x + (w - tw) * 0.5F, y + (h - 8.5F) * 0.5F, 8.0F, textCol);
	}

	private static void renderSystemWidgets(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											float sw, float sh, int globalAccent) {
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SYSTEM_WIDGETS, globalAccent);
		CombatAndWorldHudWidgets.beginWidget(graphics, ModuleId.SYSTEM_WIDGETS, 150.0F, 48.0F, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.SYSTEM_WIDGETS, 0.0F, 0.0F, 150.0F, 48.0F, 8.0F, accent);
		SystemTelemetry.Snapshot snap = SystemTelemetry.getSnapshot();
		int curFps = mc.getFps();
		if (snap.cpuPercent() != cachedSysCpu || Math.abs(snap.ramUsedGb() - cachedSysRam) > 0.05F
			|| snap.gpuTempC() != cachedSysGpuTemp || snap.cpuTempC() != cachedSysCpuTemp || curFps != cachedSysFps) {
			cachedSysCpu = snap.cpuPercent();
			cachedSysRam = snap.ramUsedGb();
			cachedSysGpuTemp = snap.gpuTempC();
			cachedSysCpuTemp = snap.cpuTempC();
			cachedSysFps = curFps;
			cachedSysLine1 = "CPU " + cachedSysCpu + "%  •  RAM " + String.format("%.1f", cachedSysRam) + " GB";
			String gpuTxt = cachedSysGpuTemp > 0 ? ("GPU " + cachedSysGpuTemp + "°C") : ("FPS " + curFps);
			cachedSysLine2 = gpuTxt + (cachedSysCpuTemp > 0 ? "  •  CPU " + cachedSysCpuTemp + "°C" : "");
		}
		bold.drawString(graphics, cachedSysLine1, 8.0F, 9.0F, 8.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, cachedSysLine2, 8.0F, 26.0F, 7.5F, accent);
		graphics.pose().popMatrix();
	}

	private static void renderMediaPlayer(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										  float sw, float sh, int globalAccent) {
		MprisMediaController.MediaState media = MprisMediaController.getState();
		if (media == null || !media.active()) {
			return;
		}
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.MEDIA_PLAYER, globalAccent);
		CombatAndWorldHudWidgets.beginWidget(graphics, ModuleId.MEDIA_PLAYER, 164.0F, 42.0F, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.MEDIA_PLAYER, 0.0F, 0.0F, 164.0F, 42.0F, 8.0F, accent);
		MagneticTheme.drawMediaSourceBadge(graphics, bold, 8.0F, 11.0F, 20.0F, media.sourceType());
		String rawTitle = media.title();
		String rawArtist = media.artist();
		if (!java.util.Objects.equals(rawTitle, cachedMediaRawTitle) || !java.util.Objects.equals(rawArtist, cachedMediaRawArtist)) {
			cachedMediaRawTitle = rawTitle;
			cachedMediaRawArtist = rawArtist;
			String t = rawTitle != null && !rawTitle.isBlank() ? rawTitle : com.example.client.ui.MagneticI18n.tr("Playing", "Odtwarzanie");
			if (t.length() > 20) t = t.substring(0, 19) + "…";
			cachedMediaTitle = t;
			String a = rawArtist != null ? rawArtist : "";
			if (a.length() > 22) a = a.substring(0, 21) + "…";
			cachedMediaArtist = a;
		}
		bold.drawString(graphics, cachedMediaTitle, 34.0F, 10.0F, 8.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, cachedMediaArtist, 34.0F, 24.0F, 7.0F, MagneticTheme.TEXT_SECONDARY);
		graphics.pose().popMatrix();
	}

	private static void renderClock(GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
									float sw, float sh, int globalAccent) {
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CLOCK, globalAccent);
		CombatAndWorldHudWidgets.beginWidget(graphics, ModuleId.CLOCK, 96.0F, 26.0F, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.CLOCK, 0.0F, 0.0F, 96.0F, 26.0F, 7.0F, accent);
		long sec = System.currentTimeMillis() / 1000L;
		if (sec != cachedClockSec || cachedClockWidth < 0.0F) {
			cachedClockSec = sec;
			cachedClockStr = LocalTime.now().format(CLOCK_FMT);
			cachedClockWidth = bold.getWidth(cachedClockStr, 9.5F);
		}
		bold.drawString(graphics, cachedClockStr, (96.0F - cachedClockWidth) * 0.5F, 8.0F, 9.5F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}
}
