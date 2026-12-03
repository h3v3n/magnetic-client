package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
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

		float boxW = Math.max(106.0F, maxW + 10.0F);
		float boxH = 18.0F + entries.size() * 10.5F + 6.0F;
		lastScoreboardW = boxW;
		lastScoreboardH = boxH;

		MagneticModules.ModuleState st = MagneticModules.state(MagneticModules.ModuleId.SCOREBOARD_HUD);
		float scale = MagneticModules.hudScale(MagneticModules.ModuleId.SCOREBOARD_HUD);
		int accent = MagneticModules.resolveWidgetAccent(MagneticModules.ModuleId.SCOREBOARD_HUD, globalAccent);
		float sw = graphics.guiWidth();
		float sh = graphics.guiHeight();
		float x = Mth.clamp(st.hudX, 4.0F, Math.max(4.0F, sw - boxW * scale - 4.0F));
		float y = Mth.clamp(st.hudY, 4.0F, Math.max(4.0F, sh - boxH * scale - 4.0F));

		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(scale, scale);

		Render2D.drawHudWidgetBackground(graphics, MagneticModules.ModuleId.SCOREBOARD_HUD, 0.0F, 0.0F, boxW, boxH, 9.0F, accent);

		// Title bar accent underline
		int titleW = font.width(title);
		graphics.text(font, title, Math.round((boxW - titleW) * 0.5F), 6, 0xFFFFFFFF, true);
		Render2D.drawRoundedRect(graphics, 8.0F, 17.5F, boxW - 16.0F, 1.0F, 0.5F, Render2D.withAlpha(accent, 110));

		float rowY = 21.0F;
		for (Entry e : entries) {
			graphics.text(font, e.name(), 8, Math.round(rowY), 0xFFE4E4E7, false);
			if (!hideNumbers && e.scoreW() > 0) {
				graphics.text(font, e.score(), Math.round(boxW - e.scoreW() - 8.0F), Math.round(rowY), 0xFFF87171, false);
			}
			rowY += 10.5F;
		}

		graphics.pose().popMatrix();
		return true;
	}

	public static boolean renderBossBars(Minecraft mc, GuiGraphicsExtractor graphics, Map<UUID, LerpingBossEvent> events, int globalAccent) {
		if (!MagneticModules.isEnabled(MagneticModules.ModuleId.BOSS_BAR)) {
			return false;
		}
		if (events == null || events.isEmpty() || mc == null) {
			return true; // Suppress vanilla while nothing to draw
		}

		MagneticModules.ModuleState st = MagneticModules.state(MagneticModules.ModuleId.BOSS_BAR);
		float scale = MagneticModules.hudScale(MagneticModules.ModuleId.BOSS_BAR);
		int accent = MagneticModules.resolveWidgetAccent(MagneticModules.ModuleId.BOSS_BAR, globalAccent);
		boolean hideBg = MagneticModules.config().bossBarHideBackground;

		int count = Math.min(3, events.size());
		float cardW = 198.0F;
		float rowH = 22.0F;
		float totalH = 10.0F + count * rowH;
		lastBossBarW = cardW;
		lastBossBarH = totalH;

		float sw = graphics.guiWidth();
		float sh = graphics.guiHeight();
		float bx = Mth.clamp(st.hudX, 4.0F, Math.max(4.0F, sw - cardW * scale - 4.0F));
		float by = Mth.clamp(st.hudY, 4.0F, Math.max(4.0F, sh - totalH * scale - 4.0F));

		graphics.pose().pushMatrix();
		graphics.pose().translate(bx, by);
		graphics.pose().scale(scale, scale);

		if (!hideBg) {
			Render2D.drawHudWidgetBackground(graphics, MagneticModules.ModuleId.BOSS_BAR, 0.0F, 0.0F, cardW, totalH, 9.0F, accent);
		}

		float yOff = 6.0F;
		int drawn = 0;
		for (LerpingBossEvent event : events.values()) {
			if (drawn >= count) {
				break;
			}
			Component msg = event.getName();
			int textW = mc.font.width(msg);
			graphics.text(mc.font, msg, Math.round((cardW - textW) * 0.5F), Math.round(yOff), 0xFFF4F4F5, true);

			float barX = 10.0F;
			float barY = yOff + 11.0F;
			float barW = cardW - 20.0F;
			int barColor = mapBossColor(event.getColor(), accent);
			if (!hideBg) {
				Render2D.drawRoundedRect(graphics, barX, barY, barW, 5.0F, 2.5F, 0x80101218);
			}
			float progW = Math.max(2.0F, barW * Mth.clamp(event.getProgress(), 0.0F, 1.0F));
			Render2D.drawRoundedRect(graphics, barX, barY, progW, 5.0F, 2.5F, barColor);
			yOff += rowH;
			drawn++;
		}

		graphics.pose().popMatrix();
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
