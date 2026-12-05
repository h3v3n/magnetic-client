package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Custom movable/scalable Obsidian renderers for Scoreboard (blur + hide red numbers)
 * and Boss Bar (hide background + move/scale).
 */
public final class ScoreboardAndBossHud {
	private static final Comparator<PlayerScoreEntry> SCORE_DISPLAY_ORDER = Comparator
		.comparingInt(PlayerScoreEntry::value)
		.reversed()
		.thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER);

	private static float lastScoreboardW = 148.0F;
	private static float lastScoreboardH = 92.0F;
	private static float lastBossBarW = 198.0F;
	private static float lastBossBarH = 34.0F;

	private ScoreboardAndBossHud() {
	}

	public static float[] getScoreboardSize() {
		return new float[]{lastScoreboardW, lastScoreboardH};
	}

	public static float[] getBossBarSize() {
		return new float[]{lastBossBarW, lastBossBarH};
	}

	public static boolean renderScoreboard(Minecraft mc, GuiGraphicsExtractor graphics, Objective objective, int globalAccent) {
		if (!MagneticModules.isEnabled(MagneticModules.ModuleId.SCOREBOARD_HUD)) {
			return false;
		}
		if (objective == null || mc == null) {
			return false;
		}
		Scoreboard scoreboard = objective.getScoreboard();
		NumberFormat scoreFmt = objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
		boolean hideNumbers = MagneticModules.config().scoreboardHideNumbers;
		Font font = mc.font;

		record Entry(Component name, Component score, int scoreW) {
		}
		List<PlayerScoreEntry> raw = scoreboard.listPlayerScores(objective).stream()
			.filter(i -> !i.isHidden())
			.sorted(SCORE_DISPLAY_ORDER)
			.limit(15L)
			.toList();
		List<Entry> entries = new ArrayList<>(raw.size());

		Component title = objective.getDisplayName();
		int maxW = font.width(title) + 12;
		int spacer = font.width(": ");
		for (PlayerScoreEntry s : raw) {
			PlayerTeam team = scoreboard.getPlayersTeam(s.owner());
			Component name = PlayerTeam.formatNameForTeam(team, s.ownerName());
			Component scoreComp = hideNumbers ? Component.empty() : s.formatValue(scoreFmt);
			int scoreW = hideNumbers ? 0 : font.width(scoreComp);
			int rowW = font.width(name) + (scoreW > 0 ? spacer + scoreW : 0) + 12;
			maxW = Math.max(maxW, rowW);
			entries.add(new Entry(name, scoreComp, scoreW));
		}

		float padX = 10.0F;
		float headerH = 22.0F;
		float rowH = 10.5F;
		float boxW = Math.max(110.0F, maxW + padX * 2.0F - 4.0F);
		float boxH = headerH + entries.size() * rowH + 8.0F;
		lastScoreboardW = boxW;
		lastScoreboardH = boxH;

		int accent = MagneticModules.resolveWidgetAccent(MagneticModules.ModuleId.SCOREBOARD_HUD, globalAccent);
		float sw = graphics.guiWidth();
		float sh = graphics.guiHeight();
		if (!HudGlass.begin(graphics, MagneticModules.ModuleId.SCOREBOARD_HUD, boxW, boxH, sw, sh, 1.0F)) {
			return true;
		}
		HudGlass.background(graphics, MagneticModules.ModuleId.SCOREBOARD_HUD, 0.0F, 0.0F, boxW, boxH, HudGlass.RADIUS_CARD, accent);

		// Title + hairline separator fading out to both sides (accent in the middle)
		int titleW = font.width(title);
		graphics.text(font, title, Math.round((boxW - titleW) * 0.5F), 7, 0xFFFFFFFF, false);
		float sepY = headerH - 4.0F;
		float sepHalf = (boxW - padX * 2.0F) * 0.5F;
		Render2D.fillGradientHorizontal(graphics, padX, sepY, sepHalf, 1.0F, 0x00FFFFFF, Render2D.withAlpha(accent, 120));
		Render2D.fillGradientHorizontal(graphics, padX + sepHalf, sepY, sepHalf, 1.0F, Render2D.withAlpha(accent, 120), 0x00FFFFFF);

		float rowY = headerH;
		for (Entry e : entries) {
			graphics.text(font, e.name(), Math.round(padX), Math.round(rowY), 0xFFE4E4E7, false);
			if (!hideNumbers && e.scoreW() > 0) {
				graphics.text(font, e.score(), Math.round(boxW - e.scoreW() - padX), Math.round(rowY), 0xFFF87171, false);
			}
			rowY += rowH;
		}

		HudGlass.end(graphics);
		return true;
	}

	/** Smoothed displayed progress per boss bar (value glides instead of jumping on damage). */
	private static final Map<UUID, float[]> BOSS_SMOOTH = new HashMap<>();

	public static boolean renderBossBars(Minecraft mc, GuiGraphicsExtractor graphics, Map<UUID, LerpingBossEvent> events, int globalAccent) {
		if (!MagneticModules.isEnabled(MagneticModules.ModuleId.BOSS_BAR)) {
			return false;
		}
		if (events == null || events.isEmpty() || mc == null) {
			BOSS_SMOOTH.clear();
			return true; // Suppress vanilla while nothing to draw
		}
		BOSS_SMOOTH.keySet().retainAll(events.keySet());

		int accent = MagneticModules.resolveWidgetAccent(MagneticModules.ModuleId.BOSS_BAR, globalAccent);
		boolean hideBg = MagneticModules.config().bossBarHideBackground;

		int count = Math.min(3, events.size());
		float cardW = 196.0F;
		float rowH = 20.0F;
		float totalH = 8.0F + count * rowH;
		lastBossBarW = cardW;
		lastBossBarH = totalH;

		float sw = graphics.guiWidth();
		float sh = graphics.guiHeight();
		if (!HudGlass.begin(graphics, MagneticModules.ModuleId.BOSS_BAR, cardW, totalH, sw, sh, 1.0F)) {
			return true;
		}
		if (!hideBg) {
			HudGlass.background(graphics, MagneticModules.ModuleId.BOSS_BAR, 0.0F, 0.0F, cardW, totalH, HudGlass.RADIUS_CARD, accent);
		}

		float yOff = 5.5F;
		int drawn = 0;
		for (Map.Entry<UUID, LerpingBossEvent> me : events.entrySet()) {
			if (drawn >= count) {
				break;
			}
			LerpingBossEvent event = me.getValue();
			Component msg = event.getName();
			int textW = mc.font.width(msg);
			graphics.text(mc.font, msg, Math.round((cardW - textW) * 0.5F), Math.round(yOff), 0xFFF4F4F5, hideBg);

			float target = Mth.clamp(event.getProgress(), 0.0F, 1.0F);
			float[] sm = BOSS_SMOOTH.computeIfAbsent(me.getKey(), k -> new float[]{target});
			sm[0] += (target - sm[0]) * MotionEngine.smoothFactor(7.0F);
			if (Math.abs(target - sm[0]) < 0.0005F) sm[0] = target;

			float barX = 12.0F;
			float barY = yOff + 11.0F;
			float barW = cardW - 24.0F;
			HudGlass.bar(graphics, barX, barY, barW, 3.0F, sm[0], mapBossColor(event.getColor(), accent));
			yOff += rowH;
			drawn++;
		}

		HudGlass.end(graphics);
		return true;
	}

	private static int mapBossColor(BossEvent.BossBarColor c, int fallbackAccent) {
		return switch (c) {
			case PINK -> 0xFFF472B6;
			case BLUE -> 0xFF38BDF8;
			case RED -> 0xFFEF4444;
			case GREEN -> 0xFF4ADE80;
			case YELLOW -> 0xFFFACC15;
			case PURPLE -> 0xFFC084FC;
			case WHITE -> fallbackAccent;
		};
	}

	public static SmoothFontRenderer fontOrFallback() {
		return SmoothFontRenderer.bold();
	}
}
