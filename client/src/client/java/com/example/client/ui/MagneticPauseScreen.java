package com.example.client.ui;

import com.example.bridge.LauncherBridge;
import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.qol.ConfirmDisconnectScreen;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.system.MprisMediaController;
import com.example.client.system.SystemTelemetry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.achievement.StatsScreen;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.social.SocialInteractionsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Magnetic in-game pause menu (Obsidian Minimalist Liquid Glass), replacing vanilla {@code PauseScreen}.
 *
 * <ul>
 *   <li>Live world backdrop with a softly faded-in light blur + vignette (no flat vanilla dim).</li>
 *   <li>Top HUD: logo / world-or-server / FPS pill (left), clock + compact MPRIS widget (right),
 *       sliding in from the top with a staggered cascade.</li>
 *   <li>Central glass panel: header (title, mode, session time, live skin preview) and a button grid.</li>
 *   <li>Pop-in via a dt-driven damped spring (scale 0.94→1, +12 px rise, fade); ~130 ms pop-out
 *       before resuming the game.</li>
 * </ul>
 */
public class MagneticPauseScreen extends Screen {
	private static final DateTimeFormatter TIME_HM = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter TIME_SEC = DateTimeFormatter.ofPattern(":ss");
	private static final DateTimeFormatter DATE_EN = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.US);
	private static final DateTimeFormatter DATE_PL = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.forLanguageTag("pl-PL"));

	private static final long CLOSE_DURATION_NS = 130_000_000L;
	private static final float SPRING_OMEGA = 15.0F;
	private static final float SPRING_ZETA = 0.82F;

	// ── Session tracking (survives dimension changes; resets on a new connection) ──
	private static WeakReference<Object> sessionConnection = new WeakReference<>(null);
	private static long sessionStartMs = System.currentTimeMillis();

	private final List<Zone> zones = new ArrayList<>();
	private float openValue = 0.0F;
	private float openVelocity = 0.0F;
	private long openedNs = System.nanoTime();
	private long lastFrameNs = 0L;
	private boolean closing = false;
	private long closeStartNs = 0L;
	private float closeFrom = 1.0F;
	private @Nullable Runnable afterClose = null;
	private long firstDisconnectClickMs = 0L;

	// Current panel transform (to map the mouse into the scaled panel space)
	private float panelCx, panelCy, panelScale = 1.0F, panelOffsetY = 0.0F;

	public MagneticPauseScreen() {
		super(Component.translatable("menu.game"));
	}

	/** Called every client tick to keep the session timer bound to the current connection. */
	public static void trackSession(Minecraft mc) {
		Object conn = mc.getConnection();
		if (conn != null && sessionConnection.get() != conn) {
			sessionConnection = new WeakReference<>(conn);
			sessionStartMs = System.currentTimeMillis();
		}
	}

	@Override
	protected void init() {
		super.init();
		Render2D.warmup();
		SmoothFontRenderer.warmup();
		MprisMediaController.ensureStarted();
		SystemTelemetry.ensureStarted();
		// (Re)play the pop-in every time we come back to the pause menu from a sub-screen
		this.openValue = 0.0F;
		this.openVelocity = 0.0F;
		this.openedNs = System.nanoTime();
		this.lastFrameNs = 0L;
		this.closing = false;
		this.afterClose = null;
	}

	@Override
	public boolean isPauseScreen() {
		return true;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		// No vanilla dim — the live world stays visible underneath.
	}

	// ───────────────────────────── Animation ─────────────────────────────

	private float stepAnimation() {
		long now = System.nanoTime();
		float dt = this.lastFrameNs == 0L ? 0.0F : Mth.clamp((now - this.lastFrameNs) / 1_000_000_000.0F, 0.0F, 0.05F);
		this.lastFrameNs = now;
		if (this.closing) {
			float t = Mth.clamp((now - this.closeStartNs) / (float) CLOSE_DURATION_NS, 0.0F, 1.0F);
			float easeIn = t * t * t;
			this.openValue = this.closeFrom * (1.0F - easeIn);
			return t;
		}
		float remaining = dt;
		while (remaining > 1.0E-6F) {
			float h = Math.min(remaining, 1.0F / 240.0F);
			float accel = -SPRING_OMEGA * SPRING_OMEGA * (this.openValue - 1.0F) - 2.0F * SPRING_ZETA * SPRING_OMEGA * this.openVelocity;
			this.openVelocity += accel * h;
			this.openValue += this.openVelocity * h;
			remaining -= h;
		}
		return 0.0F;
	}

	private void closeThen(@Nullable Runnable action) {
		if (this.closing) {
			return;
		}
		this.closing = true;
		this.closeStartNs = System.nanoTime();
		this.closeFrom = Mth.clamp(this.openValue, 0.0F, 1.0F);
		this.afterClose = action;
	}

	private void resumeGame() {
		closeThen(() -> McCompat.setScreen(this.minecraft, null));
	}

	@Override
	public void onClose() {
		resumeGame();
	}

	// ───────────────────────────── Rendering ─────────────────────────────

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		MotionEngine.beginFrame();
		Render2D.setCursorPos(mouseX, mouseY);
		float closeT = stepAnimation();
		if (this.closing && closeT >= 1.0F) {
			Runnable act = this.afterClose;
			this.afterClose = null;
			if (act != null) {
				act.run();
			}
			return;
		}
		this.zones.clear();

		LauncherBridge.BridgeState bridge = LauncherBridge.getCachedState();
		int accent = MagneticTheme.resolveAccentColor(bridge);
		float p = this.openValue;
		float alpha = Mth.clamp(p, 0.0F, 1.0F);
		float elapsed = (System.nanoTime() - this.openedNs) / 1_000_000_000.0F;

		// ── 1. Live world + light blur + vignette (faded with the menu) ──
		graphics.nextStratum();
		graphics.blurBeforeThisStratum();
		Render2D.pushGlassOpacity(alpha);
		Render2D.drawFrostedGlassPanel(graphics, -2.0F, -2.0F, this.width + 4.0F, this.height + 4.0F, 1.0F,
			0x2406080E, 0x00FFFFFF, false);
		Render2D.popGlassOpacity();
		int vig = Math.round(alpha * 0x7A);
		int vigCol = (vig << 24) | 0x05060A;
		float bandV = Math.min(140.0F, this.height * 0.26F);
		float bandH = Math.min(160.0F, this.width * 0.18F);
		Render2D.fillGradientVertical(graphics, 0, 0, this.width, bandV, vigCol, 0x0005060A);
		Render2D.fillGradientVertical(graphics, 0, this.height - bandV, this.width, bandV, 0x0005060A, vigCol);
		Render2D.fillGradientHorizontal(graphics, 0, 0, bandH, this.height, vigCol, 0x0005060A);
		Render2D.fillGradientHorizontal(graphics, this.width - bandH, 0, bandH, this.height, 0x0005060A, vigCol);
		graphics.nextStratum();

		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		boolean compact = this.height < 420 || this.width < 720;
		float margin = compact ? 10.0F : 16.0F;
		float topY = compact ? 10.0F : 14.0F;

		// ── 2. Top HUD pills with staggered slide-in from the top ──
		float pillLeft = pillProgress(elapsed, 0) * (this.closing ? alpha : 1.0F);
		float pillClock = pillProgress(elapsed, 1) * (this.closing ? alpha : 1.0F);
		float pillMedia = pillProgress(elapsed, 2) * (this.closing ? alpha : 1.0F);
		renderTopLeftPill(graphics, regular, bold, margin, topY - (1.0F - pillLeft) * 22.0F, compact, accent, pillLeft);
		float clockBottom = renderClockPill(graphics, regular, bold, margin, topY - (1.0F - pillClock) * 22.0F, compact, accent, pillClock);
		renderMediaPill(graphics, regular, bold, mouseX, mouseY, margin, clockBottom + 7.0F - (1.0F - pillMedia) * 22.0F, compact, accent, pillMedia);

		// ── 3. Central glass panel ──
		renderMainPanel(graphics, regular, bold, mouseX, mouseY, compact, accent, p, alpha);
	}

	private static float pillProgress(float elapsed, int index) {
		float t = Mth.clamp((elapsed - 0.05F - index * 0.055F) / 0.32F, 0.0F, 1.0F);
		return MotionEngine.easeHyprland(t);
	}

	private void renderTopLeftPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								   float margin, float y, boolean compact, int accent, float a) {
		if (a <= 0.01F) {
			return;
		}
		float pillH = compact ? 34.0F : 40.0F;
		String sub = sessionLabel();
		String fps = SystemTelemetry.getSnapshot().fps() + " FPS";
		float fpsFs = 7.4F;
		float chipW = bold.getWidth(fps, fpsFs) + 14.0F;
		float textW = Math.max(bold.getWidth("MAGNETIC", compact ? 13.0F : 14.5F), Math.min(170.0F, regular.getWidth(sub, 7.0F)));
		float w = 36.0F + textW + 12.0F + chipW + 8.0F;

		Render2D.pushGlassOpacity(a);
		Render2D.drawFrostedGlassPanel(graphics, margin, y, w, pillH, 9.0F,
			MagneticTheme.GLASS_TINT, Render2D.multiplyAlpha(MagneticTheme.GLASS_BORDER, a));
		Render2D.popGlassOpacity();
		Render2D.drawBlackHoleLogo(graphics, margin + 19.0F, y + pillH * 0.5F, compact ? 10.5F : 12.0F, accent, a);
		bold.drawString(graphics, "MAGNETIC", margin + 36.0F, y + (compact ? 6.5F : 8.5F), compact ? 13.0F : 14.5F,
			fade(MagneticTheme.TEXT_PRIMARY, a));
		regular.drawString(graphics, clip(regular, sub, 7.0F, 170.0F), margin + 36.5F, y + (compact ? 20.0F : 23.0F), 7.0F,
			fade(MagneticTheme.TEXT_SECONDARY, a));
		float chipX = margin + w - 8.0F - chipW;
		float chipH = 16.0F;
		float chipY = y + (pillH - chipH) * 0.5F;
		Render2D.drawRoundedPanel(graphics, chipX, chipY, chipW, chipH, 6.0F,
			fade(MagneticTheme.withAlpha(accent, 40), a), fade(MagneticTheme.withAlpha(accent, 150), a));
		bold.drawString(graphics, fps, chipX + 7.0F, chipY + (chipH - bold.getLineHeight(fpsFs)) * 0.5F, fpsFs,
			fade(MagneticTheme.TEXT_PRIMARY, a));
	}

	private float renderClockPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								  float margin, float y, boolean compact, int accent, float a) {
		float clockW = compact ? 124.0F : 140.0F;
		float clockH = compact ? 48.0F : 54.0F;
		float clockX = this.width - margin - clockW;
		if (a > 0.01F) {
			Render2D.pushGlassOpacity(a);
			Render2D.drawFrostedGlassPanel(graphics, clockX, y, clockW, clockH, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
			Render2D.popGlassOpacity();
			LocalTime nowTime = LocalTime.now();
			String hm = nowTime.format(TIME_HM);
			String sec = nowTime.format(TIME_SEC);
			String dateStr = capitalize(LocalDate.now().format(MagneticI18n.isPolish() ? DATE_PL : DATE_EN));
			float hmFs = compact ? 18.0F : 20.0F;
			float secFs = compact ? 9.0F : 10.0F;
			float hmW = bold.getWidth(hm, hmFs);
			float secW = regular.getWidth(sec, secFs);
			float tx = clockX + (clockW - (hmW + secW + 2.0F)) * 0.5F;
			bold.drawString(graphics, hm, tx, y + (compact ? 6.0F : 8.0F), hmFs, fade(MagneticTheme.TEXT_PRIMARY, a));
			regular.drawString(graphics, sec, tx + hmW + 2.0F, y + (compact ? 12.0F : 15.0F), secFs, fade(accent, a));
			float dw = regular.getWidth(dateStr, 8.5F);
			regular.drawString(graphics, dateStr, clockX + (clockW - dw) * 0.5F, y + clockH - 16.0F, 8.5F, fade(MagneticTheme.TEXT_SECONDARY, a));
		}
		return (compact ? 10.0F : 14.0F) + clockH;
	}

	private void renderMediaPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								 float mouseX, float mouseY, float margin, float y, boolean compact, int accent, float a) {
		if (a <= 0.01F) {
			return;
		}
		MprisMediaController.MediaState media = MprisMediaController.getState();
		float w = compact ? 188.0F : 214.0F;
		float h = compact ? 44.0F : 48.0F;
		float x = this.width - margin - w;
		Render2D.pushGlassOpacity(a);
		Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		Render2D.popGlassOpacity();

		float ctrl = 18.0F;
		float ctrlY = y + (h - ctrl) * 0.5F;
		float nextX = x + w - 8.0F - ctrl;
		float playX = nextX - 3.0F - ctrl;
		float prevX = playX - 3.0F - ctrl;
		boolean interactive = !this.closing && a > 0.6F;

		String title = bold.sanitize(media.title() != null ? media.title().replaceAll("§.", "") : "").trim();
		if (title.isEmpty()) {
			title = media.active()
				? MagneticI18n.tr("Playing media", "Odtwarzanie multimediów")
				: MagneticI18n.tr("No active media", "Brak aktywnych mediów");
		}
		String artist = media.artist() != null ? regular.sanitize(media.artist().replaceAll("§.", "")).trim() : "";
		if (artist.isEmpty()) {
			artist = media.sourceLabel();
		}
		float textMax = prevX - (x + 10.0F) - 6.0F;
		bold.drawString(graphics, clip(bold, title, 8.6F, textMax), x + 10.0F, y + (compact ? 9.0F : 10.0F), 8.6F, fade(MagneticTheme.TEXT_PRIMARY, a));
		regular.drawString(graphics, clip(regular, artist, 7.0F, textMax), x + 10.0F, y + (compact ? 22.0F : 24.0F), 7.0F, fade(MagneticTheme.TEXT_SECONDARY, a));
		// Thin progress line
		float prog = media.progress();
		float barX = x + 10.0F;
		float barW = textMax;
		float barY = y + h - 8.0F;
		Render2D.drawRoundedRect(graphics, barX, barY, barW, 2.0F, 1.0F, fade(0x26FFFFFF, a));
		if (prog > 0.01F) {
			Render2D.drawRoundedRect(graphics, barX, barY, Math.max(2.0F, barW * prog), 2.0F, 1.0F, fade(accent, a));
		}

		drawIconChip(graphics, mouseX, mouseY, prevX, ctrlY, ctrl, accent, false, a);
		MagneticTheme.drawPrevIcon(graphics, prevX + ctrl * 0.5F, ctrlY + ctrl * 0.5F, 7.5F, fade(MagneticTheme.TEXT_PRIMARY, a));
		drawIconChip(graphics, mouseX, mouseY, playX, ctrlY, ctrl, accent, media.playing(), a);
		if (media.playing()) {
			MagneticTheme.drawPauseBars(graphics, playX + ctrl * 0.5F, ctrlY + ctrl * 0.5F, 7.5F, fade(MagneticTheme.contrastTextOn(accent), a));
		} else {
			MagneticTheme.drawPlayTriangle(graphics, playX + ctrl * 0.5F, ctrlY + ctrl * 0.5F, 7.5F, fade(MagneticTheme.TEXT_PRIMARY, a));
		}
		drawIconChip(graphics, mouseX, mouseY, nextX, ctrlY, ctrl, accent, false, a);
		MagneticTheme.drawNextIcon(graphics, nextX + ctrl * 0.5F, ctrlY + ctrl * 0.5F, 7.5F, fade(MagneticTheme.TEXT_PRIMARY, a));
		if (interactive) {
			this.zones.add(new Zone(prevX, ctrlY, ctrl, ctrl, false, MprisMediaController::previous));
			this.zones.add(new Zone(playX, ctrlY, ctrl, ctrl, false, MprisMediaController::togglePlayPause));
			this.zones.add(new Zone(nextX, ctrlY, ctrl, ctrl, false, MprisMediaController::next));
		}
	}

	private void renderMainPanel(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								 float mouseX, float mouseY, boolean compact, int accent, float p, float a) {
		float panelW = Math.min(compact ? 300.0F : 344.0F, this.width - 24.0F);
		float headerH = compact ? 56.0F : 64.0F;
		float btnH = compact ? 24.0F : 28.0F;
		float gap = compact ? 5.0F : 6.0F;
		float pad = compact ? 10.0F : 12.0F;
		float gridH = btnH * 5.0F + gap * 4.0F;
		float panelH = pad + headerH + 9.0F + gridH + pad;
		float px = (this.width - panelW) * 0.5F;
		float py = Math.max(compact ? 54.0F : 76.0F, (this.height - panelH) * 0.5F + 6.0F);
		if (py + panelH > this.height - 8.0F) {
			py = Math.max(8.0F, this.height - 8.0F - panelH);
		}

		this.panelCx = px + panelW * 0.5F;
		this.panelCy = py + panelH * 0.5F;
		this.panelScale = 0.94F + 0.06F * p;
		this.panelOffsetY = (1.0F - p) * 12.0F;
		// Mouse in panel-local (unscaled) space
		float lmx = this.panelCx + (mouseX - this.panelCx) / this.panelScale;
		float lmy = this.panelCy + (mouseY - this.panelCy - this.panelOffsetY) / this.panelScale;
		boolean interactive = !this.closing && a > 0.6F;

		graphics.pose().pushMatrix();
		graphics.pose().translate(this.panelCx, this.panelCy + this.panelOffsetY);
		graphics.pose().scale(this.panelScale, this.panelScale);
		graphics.pose().translate(-this.panelCx, -this.panelCy);

		Render2D.pushGlassOpacity(a);
		Render2D.drawFrostedGlassPanel(graphics, px, py, panelW, panelH, 14.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		Render2D.popGlassOpacity();

		// ── Header ──
		float hx = px + pad;
		float hy = py + pad;
		float skinW = compact ? 40.0F : 46.0F;
		float textW = panelW - pad * 2.0F - skinW - 8.0F;
		String title = sessionTitle();
		bold.drawString(graphics, clip(bold, title, compact ? 12.0F : 13.5F, textW), hx, hy + 2.0F, compact ? 12.0F : 13.5F,
			fade(MagneticTheme.TEXT_PRIMARY, a));
		regular.drawString(graphics, clip(regular, sessionLabel(), 7.6F, textW), hx, hy + (compact ? 19.0F : 21.0F), 7.6F,
			fade(MagneticTheme.TEXT_SECONDARY, a));
		String session = MagneticI18n.tr("Session ", "Sesja ") + formatSession(System.currentTimeMillis() - sessionStartMs);
		float chipFs = 7.2F;
		float chipW = regular.getWidth(session, chipFs) + 14.0F;
		float chipY = hy + (compact ? 32.0F : 37.0F);
		Render2D.drawRoundedPanel(graphics, hx, chipY, chipW, 15.0F, 6.0F,
			fade(MagneticTheme.withAlpha(accent, 36), a), fade(MagneticTheme.withAlpha(accent, 130), a));
		Render2D.drawCircleFilled(graphics, hx + 7.0F, chipY + 7.5F, 2.0F, fade(accent, a));
		regular.drawString(graphics, session, hx + 12.0F, chipY + (15.0F - regular.getLineHeight(chipFs)) * 0.5F, chipFs,
			fade(MagneticTheme.TEXT_PRIMARY, a));

		// Skin preview frame (entity is drawn outside the scaled pose once settled)
		float skinX = px + panelW - pad - skinW;
		float skinY = hy - 2.0F;
		float skinH = headerH;
		Render2D.drawRoundedPanel(graphics, skinX, skinY, skinW, skinH, 9.0F, fade(0x14FFFFFF, a), fade(0x1FFFFFFF, a));
		float sepY = py + pad + headerH + 4.0F;
		Render2D.fillGradientHorizontal(graphics, px + pad, sepY, (panelW - pad * 2.0F) * 0.5F, 1.0F, 0x00FFFFFF, fade(0x26FFFFFF, a));
		Render2D.fillGradientHorizontal(graphics, px + panelW * 0.5F, sepY, (panelW - pad * 2.0F) * 0.5F, 1.0F, fade(0x26FFFFFF, a), 0x00FFFFFF);

		// ── Button grid ──
		float gx = px + pad;
		float gw = panelW - pad * 2.0F;
		float colW = (gw - gap) * 0.5F;
		float by = sepY + 5.0F;
		Minecraft mc = this.minecraft;
		boolean singleplayer = mc.hasSingleplayerServer();

		button(graphics, bold, lmx, lmy, gx, by, gw, btnH, MagneticI18n.tr("Back to Game", "Wróć do gry"),
			ButtonStyle.PRIMARY, accent, a, interactive, this::resumeGame);
		by += btnH + gap;
		button(graphics, bold, lmx, lmy, gx, by, colW, btnH, MagneticI18n.tr("Client Settings", "Ustawienia klienta"),
			ButtonStyle.NORMAL, accent, a, interactive, () -> McCompat.setScreen(mc, new MagneticOptionsScreen(this)));
		button(graphics, bold, lmx, lmy, gx + colW + gap, by, colW, btnH, MagneticI18n.tr("ClickGUI (Modules)", "ClickGUI (Moduły)"),
			ButtonStyle.NORMAL, accent, a, interactive, () -> McCompat.setScreen(mc, new MagneticClickGuiScreen().withReturnScreen(this)));
		by += btnH + gap;
		button(graphics, bold, lmx, lmy, gx, by, colW, btnH, MagneticI18n.tr("Advancements", "Postępy"),
			ButtonStyle.NORMAL, accent, a, interactive && mc.player != null && mc.player.connection != null, () -> {
				if (mc.player != null) {
					McCompat.setScreen(mc, new AdvancementsScreen(mc.player.connection.getAdvancements(), this));
				}
			});
		button(graphics, bold, lmx, lmy, gx + colW + gap, by, colW, btnH, MagneticI18n.tr("Statistics", "Statystyki"),
			ButtonStyle.NORMAL, accent, a, interactive && mc.player != null, () -> {
				if (mc.player != null) {
					McCompat.setScreen(mc, new StatsScreen(this, mc.player.getStats()));
				}
			});
		by += btnH + gap;
		button(graphics, bold, lmx, lmy, gx, by, colW, btnH, MagneticI18n.tr("Options...", "Opcje..."),
			ButtonStyle.NORMAL, accent, a, interactive, () -> McCompat.setScreen(mc, McCompat.createOptionsScreen(this, mc)));
		Screen share = singleplayer ? McCompat.createWorldShareScreen(mc, this) : null;
		if (share != null) {
			button(graphics, bold, lmx, lmy, gx + colW + gap, by, colW, btnH, McCompat.worldShareLabel(),
				ButtonStyle.NORMAL, accent, a, interactive, () -> McCompat.setScreen(mc, share));
		} else {
			button(graphics, bold, lmx, lmy, gx + colW + gap, by, colW, btnH, MagneticI18n.tr("Player List", "Lista graczy"),
				ButtonStyle.NORMAL, accent, a, interactive, () -> McCompat.setScreen(mc, new SocialInteractionsScreen(this)));
		}
		by += btnH + gap;
		String quitLabel = this.firstDisconnectClickMs > 0L && System.currentTimeMillis() - this.firstDisconnectClickMs <= 3000L
			? MagneticI18n.tr("Click again to confirm", "Kliknij ponownie, aby potwierdzić")
			: (mc.isLocalServer() ? MagneticI18n.tr("Save & Quit to Title", "Zapisz i wyjdź do menu") : MagneticI18n.tr("Disconnect", "Rozłącz"));
		button(graphics, bold, lmx, lmy, gx, by, gw, btnH, quitLabel, ButtonStyle.DANGER, accent, a, interactive, this::disconnect);

		graphics.pose().popMatrix();

		// Live 3D skin preview (follows the cursor) once the panel has settled
		if (!this.closing && p > 0.92F && mc.player != null) {
			float sx = this.panelCx + (skinX - this.panelCx) * this.panelScale;
			float sy = this.panelCy + this.panelOffsetY + (skinY - this.panelCy) * this.panelScale;
			int x0 = Math.round(sx + 2.0F);
			int y0 = Math.round(sy + 2.0F);
			int x1 = Math.round(sx + skinW * this.panelScale - 2.0F);
			int y1 = Math.round(sy + skinH * this.panelScale - 2.0F);
			int size = Math.round(skinH * this.panelScale * 0.40F);
			InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, x0, y0, x1, y1, size, 0.0625F, mouseX, mouseY, mc.player);
		}
	}

	private enum ButtonStyle { PRIMARY, NORMAL, DANGER }

	private void button(GuiGraphicsExtractor graphics, SmoothFontRenderer bold, float lmx, float lmy,
						float x, float y, float w, float h, String label, ButtonStyle style, int accent, float a,
						boolean enabled, Runnable action) {
		boolean hov = enabled && hit(lmx, lmy, x, y, w, h);
		int fill;
		int border;
		int text;
		switch (style) {
			case PRIMARY -> {
				fill = MagneticTheme.withAlpha(accent, hov ? 200 : 165);
				border = MagneticTheme.withAlpha(accent, 255);
				text = MagneticTheme.contrastTextOn(accent);
			}
			case DANGER -> {
				fill = hov ? 0x40EF4444 : 0x14FFFFFF;
				border = hov ? 0xCCEF4444 : 0x1FFFFFFF;
				text = hov ? 0xFFFCA5A5 : MagneticTheme.TEXT_PRIMARY;
			}
			default -> {
				fill = hov ? 0x26FFFFFF : 0x12FFFFFF;
				border = hov ? MagneticTheme.withAlpha(accent, 150) : 0x1CFFFFFF;
				text = enabled ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_MUTED;
			}
		}
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 8.0F, fade(fill, a), fade(border, a));
		if (enabled) {
			Render2D.drawCursorRevealGlow(graphics, x, y, w, h, 8.0F, lmx, lmy, (hov ? 1.1F : 0.5F) * a);
		}
		float fs = h < 26.0F ? 8.2F : 8.8F;
		String clipped = clip(bold, label, fs, w - 12.0F);
		float tw = bold.getWidth(clipped, fs);
		bold.drawString(graphics, clipped, x + (w - tw) * 0.5F, y + (h - bold.getLineHeight(fs)) * 0.5F, fs, fade(text, a));
		if (enabled) {
			this.zones.add(new Zone(x, y, w, h, true, action));
		}
	}

	private void disconnect() {
		Minecraft mc = this.minecraft;
		if (MagneticModules.isEnabled(ModuleId.CONFIRM_DISCONNECT)) {
			if ("MODAL".equals(MagneticModules.config().confirmDisconnectMode)) {
				McCompat.setScreen(mc, new ConfirmDisconnectScreen(this));
				return;
			}
			long now = System.currentTimeMillis();
			if (now - this.firstDisconnectClickMs > 3000L) {
				this.firstDisconnectClickMs = now;
				return;
			}
		}
		this.firstDisconnectClickMs = 0L;
		mc.getReportingContext().draftReportHandled(mc, this, () -> mc.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE), true);
	}

	private void drawIconChip(GuiGraphicsExtractor graphics, float mouseX, float mouseY, float x, float y, float size,
							  int accent, boolean active, float a) {
		boolean hov = hit(mouseX, mouseY, x, y, size, size);
		int fill = active ? MagneticTheme.withAlpha(accent, 225) : (hov ? 0x34FFFFFF : 0x16FFFFFF);
		int border = active ? MagneticTheme.withAlpha(accent, 255) : (hov ? 0x3FFFFFFF : 0x1AFFFFFF);
		Render2D.drawRoundedPanel(graphics, x, y, size, size, 5.0F, fade(fill, a), fade(border, a));
	}

	// ───────────────────────────── Session info ─────────────────────────────

	private String sessionTitle() {
		Minecraft mc = this.minecraft;
		if (mc.getSingleplayerServer() != null) {
			try {
				String name = mc.getSingleplayerServer().getWorldData().getLevelName();
				if (name != null && !name.isBlank()) {
					return name;
				}
			} catch (Throwable ignored) {
			}
			return "Singleplayer";
		}
		ServerData sd = mc.getCurrentServer();
		if (sd != null) {
			if (sd.name != null && !sd.name.isBlank()) {
				return sd.name;
			}
			return hideIp(sd.ip);
		}
		return "Minecraft";
	}

	private String sessionLabel() {
		Minecraft mc = this.minecraft;
		if (mc.getSingleplayerServer() != null) {
			return "Singleplayer";
		}
		ServerData sd = mc.getCurrentServer();
		if (sd != null) {
			return (sd.isLan() ? "LAN • " : "Multiplayer • ") + hideIp(sd.ip);
		}
		return "Multiplayer";
	}

	private static String hideIp(String ip) {
		if (ip == null || ip.isBlank()) {
			return "?";
		}
		var cfg = MagneticModules.config();
		if (MagneticModules.isEnabled(ModuleId.SERVER_ADDRESS) && cfg.serverAddressStreamerHide) {
			return MagneticI18n.tr("Hidden server", "Ukryty serwer");
		}
		return ip;
	}

	// ───────────────────────────── Input ─────────────────────────────

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (this.closing || !MagneticTheme.isLeftClick(event.button())) {
			return super.mouseClicked(event, doubleClick);
		}
		float mx = (float) event.x();
		float my = (float) event.y();
		float lmx = this.panelCx + (mx - this.panelCx) / this.panelScale;
		float lmy = this.panelCy + (my - this.panelCy - this.panelOffsetY) / this.panelScale;
		for (int i = this.zones.size() - 1; i >= 0; i--) {
			Zone z = this.zones.get(i);
			boolean inside = z.panelSpace ? hit(lmx, lmy, z.x, z.y, z.w, z.h) : hit(mx, my, z.x, z.y, z.w, z.h);
			if (inside) {
				z.action.run();
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
			resumeGame();
			return true;
		}
		int clickGuiKey = MagneticModules.config().clickGuiKeyCode;
		if (clickGuiKey > 0 && event.key() == clickGuiKey && !this.closing) {
			McCompat.setScreen(this.minecraft, new MagneticClickGuiScreen().withReturnScreen(this));
			return true;
		}
		return super.keyPressed(event);
	}

	// ───────────────────────────── Helpers ─────────────────────────────

	private record Zone(float x, float y, float w, float h, boolean panelSpace, Runnable action) {
	}

	private static int fade(int argb, float a) {
		return Render2D.multiplyAlpha(argb, Mth.clamp(a, 0.0F, 1.0F));
	}

	private static boolean hit(float mx, float my, float x, float y, float w, float h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	private static String clip(SmoothFontRenderer font, String s, float scale, float maxW) {
		if (s == null) return "";
		if (font.getWidth(s, scale) <= maxW) return s;
		String ell = "…";
		String cur = s;
		while (cur.length() > 1 && font.getWidth(cur + ell, scale) > maxW) {
			cur = cur.substring(0, cur.length() - 1);
		}
		return cur + ell;
	}

	private static String capitalize(String s) {
		if (s == null || s.isEmpty()) return "";
		return Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	private static String formatSession(long ms) {
		long total = Math.max(0L, ms / 1000L);
		long h = total / 3600L;
		long m = (total % 3600L) / 60L;
		long s = total % 60L;
		return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) : String.format(Locale.ROOT, "%d:%02d", m, s);
	}
}
