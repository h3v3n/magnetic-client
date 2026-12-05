package com.example.client.ui;

import com.example.bridge.AccountManager;
import com.example.bridge.LauncherBridge;
import com.example.client.mixin.MinecraftAccessor;
import com.example.client.render.MenuWorldRenderer;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.system.ClientMusicPlayer;
import com.example.client.system.MprisMediaController;
import com.example.client.system.SystemTelemetry;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Obsidian Minimalist Dock UI & Frosted Glass Title Screen.
 * Coordinates the live 3D background engine (MenuWorldRenderer), persistent Home HUD
 * (telemetry, MPRIS media widget, modern clock, profile card, bottom dock with diagonal / split),
 * and smooth 180ms cubic-bezier(0.16, 1, 0.3, 1) contextual slide-up panels.
 */
public class MagneticTitleScreen extends Screen {
	public enum ActiveView {
		MAIN,
		SINGLEPLAYER,
		MULTIPLAYER,
		COSMETICS,
		FRIENDS,
		GROUPS
	}

	private enum PopoverMode {
		NONE,
		ACCENT_PICKER,
		ACCOUNT_PICKER
	}

	private static final DateTimeFormatter TIME_HM = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter TIME_SEC = DateTimeFormatter.ofPattern(":ss");
	private static final DateTimeFormatter DATE_EN = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.US);
	private static final DateTimeFormatter DATE_PL = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.forLanguageTag("pl-PL"));

	private final SingleplayerOverlay singleplayerOverlay = new SingleplayerOverlay();
	private final MultiplayerOverlay multiplayerOverlay = new MultiplayerOverlay();
	private final CosmeticsOverlay cosmeticsOverlay = new CosmeticsOverlay();
	private final SocialOverlay socialOverlay = new SocialOverlay();

	private final List<ClickZone> hudClickZones = new ArrayList<>();
	private final List<ClickZone> popoverClickZones = new ArrayList<>();

	private ActiveView activeView = ActiveView.MAIN;
	private PopoverMode popoverMode = PopoverMode.NONE;
	private OverlayView activeOverlay = null;
	private OverlayView outgoingOverlay = null;
	private ActiveView outgoingView = ActiveView.MAIN;
	private final MotionEngine.TimedValue incomingAnim = new MotionEngine.TimedValue(1.0F);
	private final MotionEngine.TimedValue outgoingAnim = new MotionEngine.TimedValue(0.0F);
	private final MotionEngine.DockPillTrack leftDockPill = new MotionEngine.DockPillTrack();
	private final float[] viewAnchorX = new float[ActiveView.values().length];
	private final float[] viewAnchorY = new float[ActiveView.values().length];
	private float panelAnimProgress = 0.0F;
	private float popoverAnimProgress = 0.0F;
	private long lastFrameNs = System.nanoTime();
	private long lastBridgePollMs = 0L;

	private List<AccountManager.StoredAccount> cachedAccounts = new ArrayList<>();
	private List<LevelSummary> cachedSaveWorlds = new ArrayList<>();
	private boolean pickingSingleplayerWorld = false;
	private String transientStatusText = null;
	private long transientStatusUntilMs = 0L;

	// Track active dock button rect for connector tab & popovers
	private float activeDockBtnX, activeDockBtnW;
	private float accentBtnX, accentBtnW, accountBtnX, accountBtnW, dockTopY;
	private boolean rotatingPlayer = false;
	private boolean draggingPlayerModel = false;
	private boolean customColorPickerOpen = false;
	private int customColorR = 56, customColorG = 189, customColorB = 248;
	private int draggingColorSlider = -1;
	private float colorSliderX = 0.0F, colorSliderW = 1.0F;

	// Arched dock: dt-driven damped spring (near-critical when bending up, soft bounce when flattening)
	private static final float ARCH_OPEN_OMEGA = 17.0F;
	private static final float ARCH_OPEN_ZETA = 0.86F;
	private static final float ARCH_CLOSE_OMEGA = 15.0F;
	private static final float ARCH_CLOSE_ZETA = 0.42F;
	private static final float ARCH_PEAK_SPEED = 16.0F;
	private static final int ARCH_MESH_COLS = 48;
	private static final long SETTINGS_ARCH_DELAY_NS = 150_000_000L;
	private float archValue = 0.0F;
	private float archVelocity = 0.0F;
	private float archTargetVal = 0.0F;
	private long archLastNs = System.nanoTime();
	private float archPeakX = -1.0F;
	private float archPeakTargetX = -1.0F;
	private float settingsBtnCenterX = -1.0F;
	private float archFramePeakX = 0.0F;
	private float archFrameHalfSpan = 1.0F;
	private float archFrameAmp = 0.0F;
	private boolean settingsOpenPending = false;
	private boolean settingsArchHeld = false;
	private long settingsOpenNs = 0L;

	// Server / world launch zoom & white vignette transition (520ms)
	private static final long LAUNCH_DURATION_NS = 520_000_000L;
	private boolean launchingTransition = false;
	private long launchStartNs = 0L;
	private Runnable pendingLaunchAction = null;

	public MagneticTitleScreen() {
		super(Component.literal("Magnetic Client"));
	}

	@Override
	protected void init() {
		super.init();
		Render2D.warmup();
		SmoothFontRenderer.warmup();
		LauncherBridge.load();
		SystemTelemetry.ensureStarted();
		MprisMediaController.ensureStarted();
		this.cachedAccounts = AccountManager.loadAccounts();
		this.lastFrameNs = System.nanoTime();
		this.archLastNs = System.nanoTime();
		this.settingsOpenPending = false;
		if (this.settingsArchHeld) {
			// Returning from the settings screen: let the dock spring back to flat with a soft bounce.
			this.settingsArchHeld = false;
			if (this.activeView == ActiveView.MAIN) {
				this.archTargetVal = 0.0F;
			} else if (this.viewAnchorX[this.activeView.ordinal()] > 0.0F) {
				this.archPeakTargetX = this.viewAnchorX[this.activeView.ordinal()];
			}
		}
		if (this.activeOverlay != null) {
			this.activeOverlay.onOpen(this);
		}
	}

	/**
	 * Bends the dock towards the Settings button, then opens the options screen once the arch is visible.
	 */
	private void beginOpenSettings() {
		if (this.settingsOpenPending) {
			return;
		}
		this.popoverMode = PopoverMode.NONE;
		if (this.settingsBtnCenterX > 0.0F) {
			if (this.archValue < 0.05F) {
				this.archPeakX = this.settingsBtnCenterX;
			}
			this.archPeakTargetX = this.settingsBtnCenterX;
		}
		this.archTargetVal = 1.0F;
		this.settingsOpenPending = true;
		this.settingsArchHeld = true;
		this.settingsOpenNs = System.nanoTime();
	}

	/**
	 * Advances the arch spring with real frame delta (sub-stepped for stability at any frame rate)
	 * and eases the peak X towards the clicked dock button.
	 */
	private void stepArchSpring() {
		long now = System.nanoTime();
		float dt = Mth.clamp((now - this.archLastNs) / 1_000_000_000.0F, 0.0F, 0.05F);
		this.archLastNs = now;
		boolean opening = this.archTargetVal > 0.5F;
		float omega = opening ? ARCH_OPEN_OMEGA : ARCH_CLOSE_OMEGA;
		float zeta = opening ? ARCH_OPEN_ZETA : ARCH_CLOSE_ZETA;
		float remaining = dt;
		while (remaining > 1.0E-6F) {
			float h = Math.min(remaining, 1.0F / 240.0F);
			float accel = -omega * omega * (this.archValue - this.archTargetVal) - 2.0F * zeta * omega * this.archVelocity;
			this.archVelocity += accel * h;
			this.archValue += this.archVelocity * h;
			remaining -= h;
		}
		if (Math.abs(this.archValue - this.archTargetVal) < 1.0E-4F && Math.abs(this.archVelocity) < 1.0E-3F) {
			this.archValue = this.archTargetVal;
			this.archVelocity = 0.0F;
		}
		if (this.archPeakTargetX > 0.0F) {
			if (this.archPeakX <= 0.0F) {
				this.archPeakX = this.archPeakTargetX;
			} else {
				float k = 1.0F - (float) Math.exp(-ARCH_PEAK_SPEED * dt);
				this.archPeakX += (this.archPeakTargetX - this.archPeakX) * k;
			}
		}
	}

	@Override
	public void tick() {
		super.tick();
		long now = System.currentTimeMillis();
		if (now - this.lastBridgePollMs > 700L) {
			this.lastBridgePollMs = now;
			LauncherBridge.reloadIfChanged();
		}
		if (this.activeOverlay != null) {
			this.activeOverlay.tick();
		}
		if (this.settingsOpenPending && System.nanoTime() - this.settingsOpenNs >= SETTINGS_ARCH_DELAY_NS) {
			this.settingsOpenPending = false;
			com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticOptionsScreen(this));
		}
	}

	@Override
	public void removed() {
		if (this.activeOverlay != null) {
			this.activeOverlay.onClose();
		}
		super.removed();
	}

	public void startLaunchTransition(Runnable action) {
		if (action == null) {
			return;
		}
		if (this.launchingTransition) {
			return;
		}
		this.popoverMode = PopoverMode.NONE;
		this.launchingTransition = true;
		this.launchStartNs = System.nanoTime();
		this.pendingLaunchAction = action;
	}

	public void switchView(ActiveView next) {
		switchView(next, false);
	}

	public void switchView(ActiveView next, boolean openSocialCreateModal) {
		this.popoverMode = PopoverMode.NONE;
		// Clicking an already-open contextual panel toggles back to MAIN (unless forcing + modal)
		if (next == this.activeView && next != ActiveView.MAIN && !openSocialCreateModal) {
			next = ActiveView.MAIN;
		}
		if (this.activeOverlay != null && (next != this.activeView || next == ActiveView.MAIN)) {
			this.outgoingOverlay = this.activeOverlay;
			this.outgoingView = this.activeView;
			this.outgoingAnim.snap(1.0F);
			this.outgoingAnim.setTarget(0.0F);
			this.activeOverlay.onClose();
			this.activeOverlay = null;
		}
		this.activeView = next;
		this.panelAnimProgress = 0.0F;
		this.archTargetVal = (next != ActiveView.MAIN) ? 1.0F : 0.0F;
		if (next != ActiveView.MAIN) {
			float anchor = this.viewAnchorX[next.ordinal()];
			if (anchor > 0.0F) {
				// Bending up from flat: start the peak directly under the clicked button.
				if (this.archValue < 0.05F) {
					this.archPeakX = anchor;
				}
				this.archPeakTargetX = anchor;
			}
		}
		if (next != ActiveView.MAIN) {
			this.incomingAnim.snap(0.0F);
			this.incomingAnim.setTarget(1.0F);
		} else {
			this.leftDockPill.reset();
		}

		switch (next) {
			case SINGLEPLAYER -> this.activeOverlay = this.singleplayerOverlay;
			case MULTIPLAYER -> this.activeOverlay = this.multiplayerOverlay;
			case COSMETICS -> this.activeOverlay = this.cosmeticsOverlay;
			case FRIENDS -> {
				this.socialOverlay.configure(SocialOverlay.FilterKind.FRIENDS, openSocialCreateModal);
				this.activeOverlay = this.socialOverlay;
			}
			case GROUPS -> {
				this.socialOverlay.configure(SocialOverlay.FilterKind.GROUPS, openSocialCreateModal);
				this.activeOverlay = this.socialOverlay;
			}
			case MAIN -> this.activeOverlay = null;
		}
		if (this.activeOverlay != null) {
			this.activeOverlay.onOpen(this);
		}
	}

	private void showToast(String text) {
		this.transientStatusText = text;
		this.transientStatusUntilMs = System.currentTimeMillis() + 2600L;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		// Native 3D ClientLevel + ClientMannequin is rendered underneath by LevelRenderer;
		// do not let vanilla Screen.extractMenuBackground() paint an opaque backdrop over it.
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		float dt = MotionEngine.beginFrame();
		Render2D.setCursorPos(mouseX, mouseY);
		this.lastFrameNs = System.nanoTime();

		this.hudClickZones.clear();
		this.popoverClickZones.clear();

		float launchRaw = 0.0F;
		float launchEaseIn = 0.0F;
		if (this.launchingTransition) {
			launchRaw = Mth.clamp((this.lastFrameNs - this.launchStartNs) / (float) LAUNCH_DURATION_NS, 0.0F, 1.0F);
			launchEaseIn = launchRaw * launchRaw * launchRaw;
		}

		LauncherBridge.BridgeState bridge = LauncherBridge.getCachedState();
		int accentColor = MagneticTheme.resolveAccentColor(bridge);
		ResolvableProfile activeProfile = buildActiveProfile(bridge);
		PlayerSkin activeSkin = this.minecraft.playerSkinRenderCache().getOrDefault(activeProfile).playerSkin();

		// ── 1. Native Minecraft 360° Panorama + Live 3D Player ──
		if (launchEaseIn > 0.001F) {
			float pScale = 1.0F + launchEaseIn * 0.45F;
			graphics.pose().pushMatrix();
			graphics.pose().translate(this.width * 0.5F, this.height * 0.5F);
			graphics.pose().scale(pScale, pScale);
			graphics.pose().translate(-this.width * 0.5F, -this.height * 0.5F);
			this.extractPanorama(graphics, partialTicks);
			graphics.pose().popMatrix();
		} else {
			this.extractPanorama(graphics, partialTicks);
		}
		MenuWorldRenderer world3d = MenuWorldRenderer.getInstance();
		world3d.updatePointer(mouseX, mouseY, this.width, this.height);
		world3d.setCosmeticsFocus(this.activeView == ActiveView.COSMETICS);
		world3d.renderForegroundPlayer(graphics, this.width, this.height, activeSkin, true, launchEaseIn);
		// Subtle top/bottom ambient legibility gradient vignette
		Render2D.fillGradientVertical(graphics, 0, 0, this.width, Math.min(110.0F, this.height * 0.22F), 0x4205060A, 0x0005060A);
		Render2D.fillGradientVertical(graphics, 0, this.height - Math.min(110.0F, this.height * 0.22F),
			this.width, Math.min(110.0F, this.height * 0.22F), 0x0005060A, 0x5205060A);

		// Push HUD + Panels strictly above the 2.5D background stratum and trigger Dual-Kawase backdrop capture
		graphics.nextStratum();
		graphics.blurBeforeThisStratum();

		if (this.launchingTransition) {
			drawWhiteEdgeVignette(graphics, this.width, this.height, launchEaseIn);
			if (launchRaw < 0.72F) {
				float hudOut = launchEaseIn * 52.0F;
				SmoothFontRenderer regular = SmoothFontRenderer.regular();
				SmoothFontRenderer bold = SmoothFontRenderer.bold();
				boolean compact = this.height < 440 || this.width < 760;
				float margin = compact ? 10.0F : 16.0F;
				float topY = (compact ? 10.0F : 14.0F) - hudOut;

				graphics.pose().pushMatrix();
				graphics.pose().translate(0.0F, -hudOut);
				renderTopLeftHud(graphics, regular, bold, mouseX, mouseY, margin, topY + hudOut, compact, accentColor);
				renderTopRightHud(graphics, regular, bold, margin, topY + hudOut, compact, accentColor);
				graphics.pose().popMatrix();

				graphics.pose().pushMatrix();
				graphics.pose().translate(0.0F, hudOut);
				renderBottomDock(graphics, regular, bold, mouseX, mouseY, margin, compact, activeProfile, bridge, accentColor);
				graphics.pose().popMatrix();
			}
			if (launchRaw >= 1.0F && this.pendingLaunchAction != null) {
				Runnable act = this.pendingLaunchAction;
				this.pendingLaunchAction = null;
				this.launchingTransition = false;
				act.run();
			}
			return;
		}

		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		boolean compact = this.height < 440 || this.width < 760;
		float margin = compact ? 10.0F : 16.0F;
		float topY = compact ? 10.0F : 14.0F;

		// ── 2. Persistent Top-Left HUD (Logo + Telemetry + MPRIS Media Widget) ──
		float topHudBottom = renderTopLeftHud(graphics, regular, bold, mouseX, mouseY, margin, topY, compact, accentColor);

		// ── 3. Persistent Top-Right HUD (Temps/FPS Pill + Modern Clock) ──
		renderTopRightHud(graphics, regular, bold, margin, topY, compact, accentColor);

		// ── 4. Bottom Dock Row (Profile Card + Main Dock with Diagonal '/' + Wyjście) ──
		renderBottomDock(graphics, regular, bold, mouseX, mouseY, margin, compact, activeProfile, bridge, accentColor);

		// ── 5. Contextual Dock Anchor Pop-in / Pop-out (180 ms Hyprland) ──
		float gapAboveDock = 8.0F;
		float availH = Math.max(150.0F, (this.dockTopY - gapAboveDock) - (topHudBottom + 8.0F));
		if (this.outgoingOverlay != null) {
			float outT = this.outgoingAnim.get();
			if (outT <= 0.02F) {
				this.outgoingOverlay = null;
			} else {
				renderAnchoredPanel(graphics, this.outgoingOverlay, this.outgoingView, outT,
					mouseX, mouseY, dt, partialTicks, margin, topHudBottom, availH, gapAboveDock, accentColor);
			}
		}

		if (this.activeView != ActiveView.MAIN && this.activeOverlay != null) {
			float inT = this.incomingAnim.get();
			this.panelAnimProgress = inT;
			renderAnchoredPanel(graphics, this.activeOverlay, this.activeView, inT,
				mouseX, mouseY, dt, partialTicks, margin, topHudBottom, availH, gapAboveDock, accentColor);
		} else {
			this.panelAnimProgress = 0.0F;
		}

		// ── 6. Dock Popovers (Accent Picker / Account Switcher) ──
		if (this.popoverMode != PopoverMode.NONE) {
			this.popoverAnimProgress = Math.min(1.0F, this.popoverAnimProgress + dt / MagneticTheme.ANIM_DURATION_SEC);
			float pEase = MagneticTheme.easeOutQuintExpo(this.popoverAnimProgress);
			renderPopover(graphics, regular, bold, mouseX, mouseY, pEase, margin, bridge, accentColor);
		} else {
			this.popoverAnimProgress = 0.0F;
		}

		// ── 7. Transient Status Pill (scene switch / music change / friend code hint) ──
		if (this.transientStatusText != null && System.currentTimeMillis() < this.transientStatusUntilMs) {
			float tw = regular.getWidth(this.transientStatusText, 9.0F) + 22.0F;
			float tx = (this.width - tw) * 0.5F;
			float ty = topY + 2.0F;
			Render2D.drawFrostedGlassPanel(graphics, tx, ty, tw, 24.0F, 8.0F, MagneticTheme.GLASS_TINT, MagneticTheme.withAlpha(accentColor, 140));
			regular.drawString(graphics, this.transientStatusText, tx + 11.0F, ty + 6.5F, 9.0F, MagneticTheme.TEXT_PRIMARY);
		}
	}

	private float renderTopLeftHud(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								   float mouseX, float mouseY, float margin, float topY, boolean compact, int accentColor) {
		float pillH = compact ? 34.0F : 40.0F;
		float logoW = compact ? 150.0F : 168.0F;

		// Logo Pill
		Render2D.drawFrostedGlassPanel(graphics, margin, topY, logoW, pillH, 9.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		Render2D.drawBlackHoleLogo(graphics, margin + 19.0F, topY + pillH * 0.5F, compact ? 10.5F : 12.0F, accentColor, 1.0F);
		bold.drawString(graphics, "MAGNETIC", margin + 36.0F, topY + (compact ? 6.5F : 8.5F), compact ? 13.0F : 14.5F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, "REWORKED " + net.minecraft.SharedConstants.getCurrentVersion().name(), margin + 36.5F, topY + (compact ? 20.0F : 23.0F), 7.0F, MagneticTheme.TEXT_SECONDARY);

		// RAM / CPU / GPU Telemetry Pill beside logo
		SystemTelemetry.Snapshot tel = SystemTelemetry.getSnapshot();
		float telX = margin + logoW + 8.0F;
		float telW = compact ? 196.0F : 226.0F;
		Render2D.drawFrostedGlassPanel(graphics, telX, topY, telW, pillH, 9.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		float segW = telW / 3.0F;
		drawTelemetryMetric(graphics, regular, bold, telX, topY, segW, pillH, "RAM", tel.ramPercent() + "%", accentColor, compact);
		Render2D.drawRoundedRect(graphics, telX + segW, topY + 8.0F, 1.0F, pillH - 16.0F, 0.5F, 0x1EFFFFFF);
		drawTelemetryMetric(graphics, regular, bold, telX + segW, topY, segW, pillH, "CPU", tel.cpuPercent() + "%", MagneticTheme.TEXT_PRIMARY, compact);
		Render2D.drawRoundedRect(graphics, telX + segW * 2.0F, topY + 8.0F, 1.0F, pillH - 16.0F, 0.5F, 0x1EFFFFFF);
		String gpuVal = tel.gpuPercent() >= 0 ? (tel.gpuPercent() + "%") : "--%";
		drawTelemetryMetric(graphics, regular, bold, telX + segW * 2.0F, topY, segW, pillH, "GPU", gpuVal, MagneticTheme.TEXT_PRIMARY, compact);

		// MPRIS Media Widget right below Logo
		MprisMediaController.MediaState media = MprisMediaController.getState();
		float mediaY = topY + pillH + 7.0F;
		float mediaW = compact ? 216.0F : 242.0F;
		float mediaH = compact ? 68.0F : 76.0F;
		Render2D.drawFrostedGlassPanel(graphics, margin, mediaY, mediaW, mediaH, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);

		float badgeSize = compact ? 16.0F : 18.0F;
		MagneticTheme.drawMediaSourceBadge(graphics, bold, margin + 10.0F, mediaY + 9.0F, badgeSize, media.sourceType());
		bold.drawString(graphics, media.sourceLabel(), margin + 10.0F + badgeSize + 6.0F, mediaY + 10.5F, 8.5F,
			media.active() ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);

		// Transport buttons in top-right of Media Widget: Prev, Play/Pause, Next
		float ctrlSize = 18.0F;
		float ctrlY = mediaY + 8.0F;
		float nextX = margin + mediaW - 9.0F - ctrlSize;
		float playX = nextX - 3.0F - ctrlSize;
		float prevX = playX - 3.0F - ctrlSize;

		drawIconChip(graphics, mouseX, mouseY, prevX, ctrlY, ctrlSize, accentColor, false);
		MagneticTheme.drawPrevIcon(graphics, prevX + ctrlSize * 0.5F, ctrlY + ctrlSize * 0.5F, 7.5F, MagneticTheme.TEXT_PRIMARY);
		this.hudClickZones.add(new ClickZone(prevX, ctrlY, ctrlSize, ctrlSize, MprisMediaController::previous));

		drawIconChip(graphics, mouseX, mouseY, playX, ctrlY, ctrlSize, accentColor, media.playing());
		if (media.playing()) {
			MagneticTheme.drawPauseBars(graphics, playX + ctrlSize * 0.5F, ctrlY + ctrlSize * 0.5F, 7.5F,
				MagneticTheme.contrastTextOn(accentColor));
		} else {
			MagneticTheme.drawPlayTriangle(graphics, playX + ctrlSize * 0.5F, ctrlY + ctrlSize * 0.5F, 7.5F, MagneticTheme.TEXT_PRIMARY);
		}
		this.hudClickZones.add(new ClickZone(playX, ctrlY, ctrlSize, ctrlSize, MprisMediaController::togglePlayPause));

		drawIconChip(graphics, mouseX, mouseY, nextX, ctrlY, ctrlSize, accentColor, false);
		MagneticTheme.drawNextIcon(graphics, nextX + ctrlSize * 0.5F, ctrlY + ctrlSize * 0.5F, 7.5F, MagneticTheme.TEXT_PRIMARY);
		this.hudClickZones.add(new ClickZone(nextX, ctrlY, ctrlSize, ctrlSize, MprisMediaController::next));

		// Track title & artist (stripped of MC codes & unsupported emojis to avoid ??)
		String cleanTitle = bold.sanitize(media.title() != null ? media.title().replaceAll("§.", "") : "").trim();
		if (cleanTitle.isEmpty()) {
			cleanTitle = media.active()
				? MagneticI18n.tr("Playing media", "Odtwarzanie multimediów")
				: MagneticI18n.tr("No active media", "Brak aktywnych mediów");
		}
		bold.drawString(graphics, clip(bold, cleanTitle, 9.5F, mediaW - 20.0F),
			margin + 10.0F, mediaY + (compact ? 29.0F : 32.0F), 9.5F, MagneticTheme.TEXT_PRIMARY);
		String rawArtist = media.artist() != null ? regular.sanitize(media.artist().replaceAll("§.", "")).trim() : "";
		String subLine = !rawArtist.isEmpty() ? rawArtist : (media.active()
			? MagneticI18n.tr("MPRIS Active", "MPRIS Aktywne")
			: MagneticI18n.tr("No player found", "Brak odtwarzacza"));
		regular.drawString(graphics, clip(regular, subLine, 7.0F, mediaW - 76.0F),
			margin + 10.0F, mediaY + (compact ? 41.5F : 45.5F), 7.0F, MagneticTheme.TEXT_SECONDARY);

		// Duration timestamp right-aligned above seek bar
		if (media.active() && media.durationMs() > 0L) {
			String durText = formatDuration(media.positionMs()) + " / " + formatDuration(media.durationMs());
			float dw = regular.getWidth(durText, 7.0F);
			regular.drawString(graphics, durText, margin + mediaW - 10.0F - dw, mediaY + (compact ? 42.0F : 46.0F), 7.0F, MagneticTheme.TEXT_MUTED);
		}

		// Interactive Seekbar
		float barX = margin + 10.0F;
		float barW = mediaW - 20.0F;
		float barY = mediaY + mediaH - 12.0F;
		float barH = 5.0F;
		boolean hovBar = hit(mouseX, mouseY, barX - 2.0F, barY - 4.0F, barW + 4.0F, barH + 8.0F);
		Render2D.drawRoundedRect(graphics, barX, barY, barW, barH, 2.5F, hovBar ? 0x3CFFFFFF : 0x26FFFFFF);
		float prog = media.progress();
		if (prog > 0.01F) {
			float fillW = Math.max(barH, barW * prog);
			Render2D.drawRoundedRect(graphics, barX, barY, fillW, barH, 2.5F, accentColor);
			if (hovBar) {
				Render2D.drawRoundedRect(graphics, barX + fillW - 4.0F, barY - 1.5F, 8.0F, 8.0F, 4.0F, 0xFFFFFFFF);
			}
		}
		if (media.active() && media.durationMs() > 0L) {
			final float seekBarX = barX;
			final float seekBarW = barW;
			this.hudClickZones.add(new ClickZone(barX - 2.0F, barY - 5.0F, barW + 4.0F, barH + 10.0F,
				() -> MprisMediaController.seekFraction((mouseX - seekBarX) / seekBarW)));
		}

		return mediaY + mediaH;
	}

	private void renderTopRightHud(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								   float margin, float topY, boolean compact, int accentColor) {
		float clockW = compact ? 124.0F : 140.0F;
		float clockH = compact ? 48.0F : 54.0F;
		float clockX = this.width - margin - clockW;

		// Far-Right Modern Clock
		Render2D.drawFrostedGlassPanel(graphics, clockX, topY, clockW, clockH, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		LocalTime nowTime = LocalTime.now();
		LocalDate nowDate = LocalDate.now();
		String hm = nowTime.format(TIME_HM);
		String sec = nowTime.format(TIME_SEC);
		String dateStr = capitalize(nowDate.format(MagneticI18n.isPolish() ? DATE_PL : DATE_EN));

		float hmW = bold.getWidth(hm, compact ? 18.0F : 20.0F);
		float secW = regular.getWidth(sec, compact ? 9.0F : 10.0F);
		float totalTimeW = hmW + secW + 2.0F;
		float tx = clockX + (clockW - totalTimeW) * 0.5F;
		bold.drawString(graphics, hm, tx, topY + (compact ? 6.0F : 8.0F), compact ? 18.0F : 20.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, sec, tx + hmW + 2.0F, topY + (compact ? 12.0F : 15.0F), compact ? 9.0F : 10.0F, accentColor);

		float dw = regular.getWidth(dateStr, 8.5F);
		regular.drawString(graphics, dateStr, clockX + (clockW - dw) * 0.5F, topY + clockH - 16.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);

		// CPU Temp, GPU Temp, FPS pill left of Modern Clock
		SystemTelemetry.Snapshot tel = SystemTelemetry.getSnapshot();
		float pillH = compact ? 34.0F : 40.0F;
		float tempW = compact ? 196.0F : 228.0F;
		float tempX = clockX - 8.0F - tempW;
		if (tempX > margin + 390.0F) {
			Render2D.drawFrostedGlassPanel(graphics, tempX, topY, tempW, pillH, 9.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
			float segW = tempW / 3.0F;
			String cpuT = tel.cpuTempC() >= 0 ? (tel.cpuTempC() + "°C") : "--°C";
			String gpuT = tel.gpuTempC() >= 0 ? (tel.gpuTempC() + "°C") : "--°C";
			String fpsStr = tel.fps() + "";
			drawTelemetryMetric(graphics, regular, bold, tempX, topY, segW, pillH, "CPU", cpuT,
				tel.cpuTempC() >= 82 ? MagneticTheme.WARNING : MagneticTheme.TEXT_PRIMARY, compact);
			Render2D.drawRoundedRect(graphics, tempX + segW, topY + 8.0F, 1.0F, pillH - 16.0F, 0.5F, 0x1EFFFFFF);
			drawTelemetryMetric(graphics, regular, bold, tempX + segW, topY, segW, pillH, "GPU", gpuT,
				tel.gpuTempC() >= 82 ? MagneticTheme.WARNING : MagneticTheme.TEXT_PRIMARY, compact);
			Render2D.drawRoundedRect(graphics, tempX + segW * 2.0F, topY + 8.0F, 1.0F, pillH - 16.0F, 0.5F, 0x1EFFFFFF);
			drawTelemetryMetric(graphics, regular, bold, tempX + segW * 2.0F, topY, segW, pillH, "FPS", fpsStr, accentColor, compact);
		}
	}

	private void renderBottomDock(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								  float mouseX, float mouseY, float margin, boolean compact,
								  ResolvableProfile activeProfile, LauncherBridge.BridgeState bridge, int accentColor) {
		float bottomPad = compact ? 10.0F : 14.0F;
		float dockH = compact ? 38.0F : 44.0F;
		float dockY = this.height - bottomPad - dockH;
		this.dockTopY = dockY;

		// ── Arch spring state for this frame (all dock-row elements sample the same curve) ──
		stepArchSpring();
		this.archFramePeakX = this.archPeakX > 0.0F ? this.archPeakX : this.width * 0.5F;
		this.archFrameHalfSpan = Math.max(170.0F, (this.width - margin * 2.0F) * 0.52F);
		this.archFrameAmp = (compact ? 7.0F : 9.0F) * this.archValue;

		// ── Far-Left Outside Dock: Player Skin Face + Name ──
		float profW = compact ? 112.0F : 128.0F;
		float profLift = dockLift(margin + profW * 0.5F);
		boolean hovProf = hit(mouseX, mouseY, margin, dockY - profLift, profW, dockH);
		Render2D.drawFrostedGlassPanelWarped(graphics, margin, dockY, profW, dockH, 10.0F,
			(this.popoverMode == PopoverMode.ACCOUNT_PICKER || hovProf) ? MagneticTheme.GLASS_TINT_HOVER : MagneticTheme.GLASS_TINT,
			this.popoverMode == PopoverMode.ACCOUNT_PICKER ? MagneticTheme.withAlpha(accentColor, 185) : MagneticTheme.GLASS_BORDER,
			archSamples(margin, profW));

		int faceSize = compact ? 22 : 26;
		int faceX = Math.round(margin + 8.0F);
		int faceY = Math.round(dockY + (dockH - faceSize) * 0.5F - dockLift(faceX + faceSize * 0.5F));
		com.example.client.compat.McCompat.extractPlayerFace(this.minecraft, graphics, activeProfile, faceX, faceY, faceSize);
		Render2D.drawRoundedOutline(graphics, faceX - 0.5F, faceY - 0.5F, faceSize + 1.0F, faceSize + 1.0F, 4.0F, 1.0F, 0x35FFFFFF);

		String username = getActiveUsername();
		float textX = faceX + faceSize + 8.0F;
		float maxNameW = profW - (textX - margin) - 8.0F;
		float textLift = dockLift(textX + maxNameW * 0.5F);
		bold.drawString(graphics, clip(bold, username, 9.5F, maxNameW), textX, dockY - textLift + (compact ? 8.0F : 10.0F), 9.5F, MagneticTheme.TEXT_PRIMARY);
		String accType = (bridge.active_account != null && "microsoft".equalsIgnoreCase(bridge.active_account.account_type)) ? "Microsoft" : "Offline";
		regular.drawString(graphics, accType, textX, dockY - textLift + (compact ? 21.0F : 24.0F), 7.0F, MagneticTheme.TEXT_SECONDARY);
		this.hudClickZones.add(new ClickZone(margin, dockY - profLift, profW, dockH, () -> togglePopover(PopoverMode.ACCOUNT_PICKER)));

		// ── Far-Right Outside Dock: Exit ──
		float exitW = compact ? 54.0F : 64.0F;
		float exitX = this.width - margin - exitW;
		float exitLift = dockLift(exitX + exitW * 0.5F);
		boolean hovExit = hit(mouseX, mouseY, exitX, dockY - exitLift, exitW, dockH);
		Render2D.drawFrostedGlassPanelWarped(graphics, exitX, dockY, exitW, dockH, 10.0F,
			hovExit ? 0x52EF4444 : MagneticTheme.GLASS_TINT,
			hovExit ? 0xCCEF4444 : MagneticTheme.GLASS_BORDER,
			archSamples(exitX, exitW));
		String exitLbl = MagneticI18n.tr("Quit", "Wyjście");
		float exFsz = compact ? 8.5F : 9.0F;
		float exTw = bold.getWidth(exitLbl, exFsz);
		bold.drawString(graphics, exitLbl, exitX + (exitW - exTw) * 0.5F, dockY - exitLift + (dockH - bold.getLineHeight(exFsz)) * 0.5F, exFsz,
			hovExit ? 0xFFFCA5A5 : MagneticTheme.TEXT_PRIMARY);
		this.hudClickZones.add(new ClickZone(exitX, dockY - exitLift, exitW, dockH, () -> this.minecraft.stop()));

		// ── Two Separate Floating Bottom Dock Islands (Liquid Glass) ──
		float dockX = margin + profW + 6.0F;
		float dockW = Math.max(320.0F, exitX - 6.0F - dockX);
		float islandGap = 8.0F;

		// Compute proportional left/right widths dynamically from actual localized label widths
		boolean musicOn = ClientMusicPlayer.isEnabled();
		String rLbl1 = MagneticI18n.tr("Accent Color", "Kolor akcentu");
		String rLbl2 = MagneticI18n.tr("Switch Account", "Zmiana konta");
		String rLbl3 = musicOn
			? MagneticI18n.tr("Music: On", "Muzyka: Wł.")
			: MagneticI18n.tr("Music: Off", "Muzyka: Wył.");
		String[] lLbls = {
			MagneticI18n.tr("Settings", "Ustawienia"),
			"Singleplayer",
			"Multiplayer",
			MagneticI18n.tr("Cosmetics", "Kosmetyki"),
			MagneticI18n.tr("Friends", "Znajomi"),
			MagneticI18n.tr("Groups", "Grupy")
		};

		float fsz = compact ? 7.6F : 8.6F;
		float rfs = compact ? 7.4F : 8.3F;
		float gap = compact ? 2.5F : 3.5F;
		float plusSq = compact ? 17.0F : 20.0F;

		float[] lNeed = new float[6];
		float lSum = 0.0F;
		for (int i = 0; i < 6; i++) {
			lNeed[i] = bold.getWidth(lLbls[i], fsz) + 18.0F;
			lSum += lNeed[i];
		}
		float lFixed = 2.0F * (plusSq + 2.0F) + 5.0F * gap + 12.0F;

		float[] rNeed = {
			bold.getWidth(rLbl1, rfs) + 16.0F,
			bold.getWidth(rLbl2, rfs) + 12.0F,
			bold.getWidth(rLbl3, rfs) + 12.0F
		};
		float rSum = rNeed[0] + rNeed[1] + rNeed[2];
		float rFixed = 2.0F * gap + 12.0F;

		float totalAvail = Math.max(260.0F, dockW - islandGap);
		float totalNeed = lSum + lFixed + rSum + rFixed;
		float scaleAll = totalNeed > totalAvail ? Math.max(0.68F, (totalAvail - lFixed - rFixed) / Math.max(1.0F, lSum + rSum)) : 1.0F;
		if (scaleAll < 0.94F) {
			fsz = Math.max(6.6F, fsz * scaleAll);
			rfs = Math.max(6.6F, rfs * scaleAll);
		}

		float rightZoneW = Math.min(totalAvail * 0.44F, (rSum * scaleAll) + rFixed);
		float leftZoneW = totalAvail - rightZoneW;

		// Island 1: Navigation & Social — glass mesh bent along the arch (SDF corners stay intact)
		Render2D.drawFrostedGlassPanelWarped(graphics, dockX, dockY, leftZoneW, dockH, 10.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER, archSamples(dockX, leftZoneW));
		// Island 2: Accent, Account & Music
		float rightDockX = dockX + leftZoneW + islandGap;
		Render2D.drawFrostedGlassPanelWarped(graphics, rightDockX, dockY, rightZoneW, dockH, 10.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER, archSamples(rightDockX, rightZoneW));
		// Diagonal glass separator before Accent / Account / Music section (each endpoint follows the curve)
		float sepX = dockX + leftZoneW + islandGap * 0.5F;
		Render2D.drawLine(graphics, sepX - 1.5F, dockY + 6.0F - dockLift(sepX - 1.5F),
			sepX + 1.5F, dockY + dockH - 6.0F - dockLift(sepX + 1.5F), 1.2F, 0x3CFFFFFF);

		// Left items: Ustawienia | Singleplayer | Multiplayer | Kosmetyki | Znajomi [+] | Grupy [+]
		float lx = dockX + 6.0F;
		float usableLeft = Math.max(120.0F, leftZoneW - 12.0F);
		float flex = Math.max(100.0F, usableLeft - (2.0F * (plusSq + 2.0F) + 5.0F * gap));
		float[] weights = new float[6];
		for (int i = 0; i < 6; i++) {
			weights[i] = lNeed[i] / Math.max(1.0F, lSum);
		}
		float btnY = dockY + 5.0F;
		float btnH = dockH - 10.0F;

		this.activeDockBtnX = dockX;
		this.activeDockBtnW = 0.0F;

		// Precompute left dock rects & anchors so floating pill renders cleanly behind text
		float w0 = flex * weights[0];
		float x0 = lx;
		float w1 = flex * weights[1];
		float x1 = x0 + w0 + gap;
		float w2 = flex * weights[2];
		float x2 = x1 + w1 + gap;
		float w3 = flex * weights[3];
		float x3 = x2 + w2 + gap;
		float w4 = flex * weights[4];
		float x4 = x3 + w3 + gap;
		float plusFrX = x4 + w4 + 2.0F;
		float w5 = flex * weights[5];
		float x5 = plusFrX + plusSq + gap;
		float plusGrX = x5 + w5 + 2.0F;

		this.viewAnchorX[ActiveView.SINGLEPLAYER.ordinal()] = x1 + w1 * 0.5F;
		this.viewAnchorY[ActiveView.SINGLEPLAYER.ordinal()] = btnY + btnH * 0.5F;
		this.viewAnchorX[ActiveView.MULTIPLAYER.ordinal()] = x2 + w2 * 0.5F;
		this.viewAnchorY[ActiveView.MULTIPLAYER.ordinal()] = btnY + btnH * 0.5F;
		this.viewAnchorX[ActiveView.COSMETICS.ordinal()] = x3 + w3 * 0.5F;
		this.viewAnchorY[ActiveView.COSMETICS.ordinal()] = btnY + btnH * 0.5F;
		this.viewAnchorX[ActiveView.FRIENDS.ordinal()] = x4 + w4 * 0.5F;
		this.viewAnchorY[ActiveView.FRIENDS.ordinal()] = btnY + btnH * 0.5F;
		this.viewAnchorX[ActiveView.GROUPS.ordinal()] = x5 + w5 * 0.5F;
		this.viewAnchorY[ActiveView.GROUPS.ordinal()] = btnY + btnH * 0.5F;

		switch (this.activeView) {
			case SINGLEPLAYER -> { this.activeDockBtnX = x1; this.activeDockBtnW = w1; }
			case MULTIPLAYER -> { this.activeDockBtnX = x2; this.activeDockBtnW = w2; }
			case COSMETICS -> { this.activeDockBtnX = x3; this.activeDockBtnW = w3; }
			case FRIENDS -> { this.activeDockBtnX = x4; this.activeDockBtnW = w4; }
			case GROUPS -> { this.activeDockBtnX = x5; this.activeDockBtnW = w5; }
			default -> {}
		}

		this.settingsBtnCenterX = x0 + w0 * 0.5F;
		this.viewAnchorX[ActiveView.MAIN.ordinal()] = this.settingsBtnCenterX;
		if (this.activeView != ActiveView.MAIN && this.activeDockBtnW > 0.0F && !this.settingsOpenPending) {
			// Keep the peak locked on the active button (layout may shift on resize / language change)
			this.archPeakTargetX = this.activeDockBtnX + this.activeDockBtnW * 0.5F;
		}
		float l0 = dockLift(x0 + w0 * 0.5F);
		float l1 = dockLift(x1 + w1 * 0.5F);
		float l2 = dockLift(x2 + w2 * 0.5F);
		float l3 = dockLift(x3 + w3 * 0.5F);
		float l4 = dockLift(x4 + w4 * 0.5F);
		float lPFr = dockLift(plusFrX + plusSq * 0.5F);
		float l5 = dockLift(x5 + w5 * 0.5F);
		float lPGr = dockLift(plusGrX + plusSq * 0.5F);

		this.viewAnchorY[ActiveView.SINGLEPLAYER.ordinal()] = (btnY - l1) + btnH * 0.5F;
		this.viewAnchorY[ActiveView.MULTIPLAYER.ordinal()] = (btnY - l2) + btnH * 0.5F;
		this.viewAnchorY[ActiveView.COSMETICS.ordinal()] = (btnY - l3) + btnH * 0.5F;
		this.viewAnchorY[ActiveView.FRIENDS.ordinal()] = (btnY - l4) + btnH * 0.5F;
		this.viewAnchorY[ActiveView.GROUPS.ordinal()] = (btnY - l5) + btnH * 0.5F;

		if (this.activeView != ActiveView.MAIN && this.activeDockBtnW > 0.0F) {
			// Pill glides in X/W on its own track; Y is resolved from the live arch at its current center
			this.leftDockPill.setTarget(this.activeDockBtnX, btnY, this.activeDockBtnW, btnH);
			float px = this.leftDockPill.x();
			float pw = this.leftDockPill.w();
			float ph = this.leftDockPill.h();
			float py = this.leftDockPill.y() - dockLift(px + pw * 0.5F);
			Render2D.drawRoundedPanel(graphics, px, py, pw, ph, 7.0F,
				MagneticTheme.withAlpha(accentColor, 46), MagneticTheme.withAlpha(accentColor, 155));
			float indW = Math.max(14.0F, pw * 0.45F);
			Render2D.drawRoundedRect(graphics, px + (pw - indW) * 0.5F, py + ph - 2.5F, indW, 2.0F, 1.0F, accentColor);
		}

		// 1. Settings
		drawDockButton(graphics, bold, regular, mouseX, mouseY, x0, btnY - l0, w0, btnH, lLbls[0], fsz, this.settingsOpenPending, accentColor, true);
		this.hudClickZones.add(new ClickZone(x0, btnY - l0, w0, btnH, this::beginOpenSettings));

		// 2. Singleplayer
		boolean actSp = this.activeView == ActiveView.SINGLEPLAYER;
		drawDockButton(graphics, bold, regular, mouseX, mouseY, x1, btnY - l1, w1, btnH, lLbls[1], fsz, actSp, accentColor, false);
		this.hudClickZones.add(new ClickZone(x1, btnY - l1, w1, btnH, () -> switchView(ActiveView.SINGLEPLAYER)));

		// 3. Multiplayer
		boolean actMp = this.activeView == ActiveView.MULTIPLAYER;
		drawDockButton(graphics, bold, regular, mouseX, mouseY, x2, btnY - l2, w2, btnH, lLbls[2], fsz, actMp, accentColor, false);
		this.hudClickZones.add(new ClickZone(x2, btnY - l2, w2, btnH, () -> switchView(ActiveView.MULTIPLAYER)));

		// 4. Cosmetics
		boolean actCos = this.activeView == ActiveView.COSMETICS;
		drawDockButton(graphics, bold, regular, mouseX, mouseY, x3, btnY - l3, w3, btnH, lLbls[3], fsz, actCos, accentColor, false);
		this.hudClickZones.add(new ClickZone(x3, btnY - l3, w3, btnH, () -> switchView(ActiveView.COSMETICS)));

		// 5. Friends + [+]
		boolean actFr = this.activeView == ActiveView.FRIENDS;
		drawDockButton(graphics, bold, regular, mouseX, mouseY, x4, btnY - l4, w4, btnH, lLbls[4], fsz, actFr, accentColor, false);
		this.hudClickZones.add(new ClickZone(x4, btnY - l4, w4, btnH, () -> switchView(ActiveView.FRIENDS)));
		float plusY = dockY + (dockH - plusSq) * 0.5F;
		float plusFrY = plusY - lPFr;
		boolean hovPlusFr = hit(mouseX, mouseY, plusFrX, plusFrY, plusSq, plusSq);
		Render2D.drawRoundedPanel(graphics, plusFrX, plusFrY, plusSq, plusSq, 6.0F,
			hovPlusFr ? MagneticTheme.withAlpha(accentColor, 195) : MagneticTheme.ITEM_BG,
			hovPlusFr ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER);
		Render2D.drawCursorRevealGlow(graphics, plusFrX, plusFrY, plusSq, plusSq, 6.0F, mouseX, mouseY, hovPlusFr ? 1.0F : 0.45F);
		MagneticTheme.drawPlusIcon(graphics, plusFrX + plusSq * 0.5F, plusFrY + plusSq * 0.5F, 7.5F,
			hovPlusFr ? MagneticTheme.contrastTextOn(accentColor) : MagneticTheme.TEXT_PRIMARY);
		this.hudClickZones.add(new ClickZone(plusFrX, plusFrY, plusSq, plusSq, () -> switchView(ActiveView.FRIENDS, true)));

		// 6. Groups + [+]
		boolean actGr = this.activeView == ActiveView.GROUPS;
		drawDockButton(graphics, bold, regular, mouseX, mouseY, x5, btnY - l5, w5, btnH, lLbls[5], fsz, actGr, accentColor, false);
		this.hudClickZones.add(new ClickZone(x5, btnY - l5, w5, btnH, () -> switchView(ActiveView.GROUPS)));
		float plusGrY = plusY - lPGr;
		boolean hovPlusGr = hit(mouseX, mouseY, plusGrX, plusGrY, plusSq, plusSq);
		Render2D.drawRoundedPanel(graphics, plusGrX, plusGrY, plusSq, plusSq, 6.0F,
			hovPlusGr ? MagneticTheme.withAlpha(accentColor, 195) : MagneticTheme.ITEM_BG,
			hovPlusGr ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER);
		Render2D.drawCursorRevealGlow(graphics, plusGrX, plusGrY, plusSq, plusSq, 6.0F, mouseX, mouseY, hovPlusGr ? 1.0F : 0.45F);
		MagneticTheme.drawPlusIcon(graphics, plusGrX + plusSq * 0.5F, plusGrY + plusSq * 0.5F, 7.5F,
			hovPlusGr ? MagneticTheme.contrastTextOn(accentColor) : MagneticTheme.TEXT_PRIMARY);
		this.hudClickZones.add(new ClickZone(plusGrX, plusGrY, plusSq, plusSq, () -> switchView(ActiveView.GROUPS, true)));

		// Right island items: Kolor akcentu | Zmiana konta | Muzyka
		float rx = rightDockX + 6.0F;
		float usableRight = Math.max(110.0F, rightZoneW - 12.0F - 2.0F * gap);
		float[] rWeights = {
			rNeed[0] / Math.max(1.0F, rSum),
			rNeed[1] / Math.max(1.0F, rSum),
			rNeed[2] / Math.max(1.0F, rSum)
		};

		// R1. Kolor akcentu
		float rw1 = usableRight * rWeights[0];
		this.accentBtnX = rx;
		this.accentBtnW = rw1;
		float rl1 = dockLift(rx + rw1 * 0.5F);
		drawDockButton(graphics, bold, regular, mouseX, mouseY, rx, btnY - rl1, rw1, btnH, rLbl1, rfs,
			this.popoverMode == PopoverMode.ACCENT_PICKER, accentColor, true);
		Render2D.drawRoundedRect(graphics, rx + rw1 - 7.5F, btnY - dockLift(rx + rw1 - 5.25F) + 3.5F, 4.5F, 4.5F, 2.2F, accentColor);
		this.hudClickZones.add(new ClickZone(rx, btnY - rl1, rw1, btnH, () -> togglePopover(PopoverMode.ACCENT_PICKER)));
		rx += rw1 + gap;

		// R2. Zmiana konta
		float rw2 = usableRight * rWeights[1];
		this.accountBtnX = rx;
		this.accountBtnW = rw2;
		float rl2 = dockLift(rx + rw2 * 0.5F);
		drawDockButton(graphics, bold, regular, mouseX, mouseY, rx, btnY - rl2, rw2, btnH, rLbl2, rfs,
			this.popoverMode == PopoverMode.ACCOUNT_PICKER, accentColor, true);
		this.hudClickZones.add(new ClickZone(rx, btnY - rl2, rw2, btnH, () -> {
			this.cachedAccounts = AccountManager.loadAccounts();
			togglePopover(PopoverMode.ACCOUNT_PICKER);
		}));
		rx += rw2 + gap;

		// R3. Muzyka
		float rw3 = usableRight * rWeights[2];
		float rl3 = dockLift(rx + rw3 * 0.5F);
		drawDockButton(graphics, bold, regular, mouseX, mouseY, rx, btnY - rl3, rw3, btnH,
			rLbl3, rfs, musicOn, accentColor, true);
		this.hudClickZones.add(new ClickZone(rx, btnY - rl3, rw3, btnH, () -> {
			ClientMusicPlayer.cycleTrack();
			showToast(ClientMusicPlayer.getDockLabel());
		}));
	}

	private void renderPopover(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
							   float mouseX, float mouseY, float ease, float margin,
							   LauncherBridge.BridgeState bridge, int accentColor) {
		float slideY = (1.0F - ease) * 12.0F;
		if (this.popoverMode == PopoverMode.ACCENT_PICKER) {
			float pw = 224.0F;
			float extraPickerH = this.customColorPickerOpen ? 104.0F : 0.0F;
			float ph = 32.0F + (MagneticTheme.THEMES.size() + 1) * 27.0F + extraPickerH + 8.0F;
			float px = Mth.clamp(this.accentBtnX + this.accentBtnW * 0.5F - pw * 0.5F, margin, this.width - margin - pw);
			float py = this.dockTopY - 10.0F - ph + slideY;
			Render2D.drawFrostedGlassPanel(graphics, px, py, pw, ph, 10.0F, 0xCC0E1016, MagneticTheme.GLASS_BORDER_BRIGHT);
			bold.drawString(graphics, MagneticI18n.tr("Accent Color", "Kolor akcentu"), px + 12.0F, py + 10.0F, 10.0F, MagneticTheme.TEXT_PRIMARY);
			String curId = bridge.ui_theme != null ? bridge.ui_theme.theme_id : "obsidian-white";

			float iy = py + 30.0F;
			for (MagneticTheme.ThemePreset preset : MagneticTheme.THEMES) {
				boolean active = preset.id().equalsIgnoreCase(curId);
				boolean hov = hit(mouseX, mouseY, px + 8.0F, iy, pw - 16.0F, 23.0F);
				Render2D.drawRoundedPanel(graphics, px + 8.0F, iy, pw - 16.0F, 23.0F, 6.0F,
					active ? MagneticTheme.withAlpha(preset.argb(), 44) : (hov ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG),
					active ? MagneticTheme.withAlpha(preset.argb(), 190) : MagneticTheme.GLASS_BORDER);
				Render2D.drawRoundedRect(graphics, px + 15.0F, iy + 5.5F, 12.0F, 12.0F, 4.0F, preset.argb());
				regular.drawString(graphics, preset.name(), px + 34.0F, iy + 6.0F, 8.8F, MagneticTheme.TEXT_PRIMARY);
				this.popoverClickZones.add(new ClickZone(px + 8.0F, iy, pw - 16.0F, 23.0F, () -> {
					this.customColorPickerOpen = false;
					MagneticTheme.selectTheme(preset, bridge);
					showToast(MagneticI18n.tr("Accent color: ", "Kolor akcentu: ") + preset.name());
					this.popoverMode = PopoverMode.NONE;
				}));
				iy += 27.0F;
			}

			boolean isCustom = "custom".equalsIgnoreCase(curId);
			boolean hovCustom = hit(mouseX, mouseY, px + 8.0F, iy, pw - 16.0F, 23.0F);
			int previewArgb = 0xFF000000 | (this.customColorR << 16) | (this.customColorG << 8) | this.customColorB;
			Render2D.drawRoundedPanel(graphics, px + 8.0F, iy, pw - 16.0F, 23.0F, 6.0F,
				(isCustom || this.customColorPickerOpen) ? MagneticTheme.withAlpha(accentColor, 44) : (hovCustom ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG),
				(isCustom || this.customColorPickerOpen) ? MagneticTheme.withAlpha(accentColor, 190) : MagneticTheme.GLASS_BORDER);
			Render2D.drawRoundedRect(graphics, px + 15.0F, iy + 5.5F, 12.0F, 12.0F, 4.0F, isCustom ? accentColor : previewArgb);
			bold.drawString(graphics, MagneticI18n.tr("Custom Color", "Własny kolor"), px + 34.0F, iy + 6.0F, 8.8F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, this.customColorPickerOpen ? "v" : ">", px + pw - 22.0F, iy + 6.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);
			this.popoverClickZones.add(new ClickZone(px + 8.0F, iy, pw - 16.0F, 23.0F, () -> {
				this.customColorPickerOpen = !this.customColorPickerOpen;
				if (this.customColorPickerOpen) {
					this.customColorR = (accentColor >> 16) & 0xFF;
					this.customColorG = (accentColor >> 8) & 0xFF;
					this.customColorB = accentColor & 0xFF;
				}
			}));
			iy += 27.0F;

			if (this.customColorPickerOpen) {
				float sx = px + 30.0F;
				float sw = pw - 68.0F;
				this.colorSliderX = sx;
				this.colorSliderW = sw;
				String[] chLbls = {"R", "G", "B"};
				int[] chVals = {this.customColorR, this.customColorG, this.customColorB};
				int[] chCols = {0xFFEF4444, 0xFF22C55E, 0xFF38BDF8};
				for (int c = 0; c < 3; c++) {
					float ry = iy + c * 22.0F;
					bold.drawString(graphics, chLbls[c], px + 13.0F, ry + 5.0F, 8.0F, chCols[c]);
					Render2D.drawRoundedRect(graphics, sx, ry + 7.5F, sw, 4.5F, 2.25F, 0x30FFFFFF);
					float norm = chVals[c] / 255.0F;
					Render2D.drawRoundedRect(graphics, sx, ry + 7.5F, Math.max(4.5F, sw * norm), 4.5F, 2.25F, chCols[c]);
					Render2D.drawRoundedRect(graphics, sx + sw * norm - 4.0F, ry + 5.0F, 8.0F, 9.5F, 4.0F, 0xFFFFFFFF);
					String vStr = String.valueOf(chVals[c]);
					regular.drawString(graphics, vStr, sx + sw + 6.0F, ry + 5.0F, 7.6F, MagneticTheme.TEXT_SECONDARY);
					final int channelIdx = c;
					this.popoverClickZones.add(new ClickZone(sx - 4.0F, ry + 2.0F, sw + 8.0F, 16.0F, () -> {
						this.draggingColorSlider = channelIdx;
						updateCustomColorFromMouse(mouseX);
					}));
				}

				float applyY = iy + 68.0F;
				String hexStr = String.format("#%02X%02X%02X", this.customColorR, this.customColorG, this.customColorB);
				Render2D.drawRoundedPanel(graphics, px + 10.0F, applyY, 78.0F, 24.0F, 6.0F, previewArgb, 0x44FFFFFF);
				bold.drawString(graphics, hexStr, px + 22.0F, applyY + 7.5F, 7.8F, MagneticTheme.contrastTextOn(previewArgb));

				boolean hovApply = hit(mouseX, mouseY, px + 96.0F, applyY, pw - 106.0F, 24.0F);
				MagneticTheme.drawPillButton(graphics, bold, px + 96.0F, applyY, pw - 106.0F, 24.0F,
					MagneticI18n.tr("Apply", "Zastosuj"), 8.2F, false, hovApply, true, previewArgb);
				this.popoverClickZones.add(new ClickZone(px + 96.0F, applyY, pw - 106.0F, 24.0F, () -> {
					MagneticTheme.selectCustomColor(previewArgb, bridge);
					showToast(MagneticI18n.tr("Custom color: ", "Własny kolor: ") + hexStr);
					this.customColorPickerOpen = false;
					this.popoverMode = PopoverMode.NONE;
				}));
			}
		} else if (this.popoverMode == PopoverMode.ACCOUNT_PICKER) {
			float pw = 236.0F;
			int count = Math.max(1, Math.min(6, this.cachedAccounts.size()));
			float ph = 36.0F + count * 34.0F + 10.0F;
			float px = Mth.clamp(this.accountBtnX + this.accountBtnW * 0.5F - pw * 0.5F, margin, this.width - margin - pw);
			float py = this.dockTopY - 10.0F - ph + slideY;
			Render2D.drawFrostedGlassPanel(graphics, px, py, pw, ph, 10.0F, 0xCC0E1016, MagneticTheme.GLASS_BORDER_BRIGHT);
			bold.drawString(graphics, MagneticI18n.tr("Switch Player Account", "Przełącz konto gracza"), px + 12.0F, py + 10.0F, 10.0F, MagneticTheme.TEXT_PRIMARY);

			if (this.cachedAccounts.isEmpty()) {
				regular.drawString(graphics, MagneticI18n.tr("Add accounts in Magnetic Launcher", "Dodaj konta w Magnetic Launcher"), px + 12.0F, py + 38.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);
			} else {
				float iy = py + 34.0F;
				for (int i = 0; i < Math.min(6, this.cachedAccounts.size()); i++) {
					AccountManager.StoredAccount acc = this.cachedAccounts.get(i);
					boolean isCur = acc.username != null && acc.username.equalsIgnoreCase(getActiveUsername());
					boolean hov = hit(mouseX, mouseY, px + 8.0F, iy, pw - 16.0F, 30.0F);
					Render2D.drawRoundedPanel(graphics, px + 8.0F, iy, pw - 16.0F, 30.0F, 6.0F,
						isCur ? MagneticTheme.withAlpha(accentColor, 42) : (hov ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG),
						isCur ? MagneticTheme.withAlpha(accentColor, 190) : MagneticTheme.GLASS_BORDER);
					bold.drawString(graphics, clip(bold, acc.username, 9.5F, pw - 86.0F), px + 16.0F, iy + 5.0F, 9.5F,
						isCur ? accentColor : MagneticTheme.TEXT_PRIMARY);
					regular.drawString(graphics, "microsoft".equalsIgnoreCase(acc.account_type) ? "Microsoft" : "Offline",
						px + 16.0F, iy + 17.0F, 7.0F, MagneticTheme.TEXT_SECONDARY);
					if (isCur) {
						bold.drawString(graphics, MagneticI18n.tr("ACTIVE", "AKTYWNE"), px + pw - 58.0F, iy + 9.0F, 7.0F, accentColor);
					}
					this.popoverClickZones.add(new ClickZone(px + 8.0F, iy, pw - 16.0F, 30.0F, () -> switchToAccount(acc)));
					iy += 34.0F;
				}
			}
		}
	}

	private void switchToAccount(AccountManager.StoredAccount acc) {
		if (acc == null || acc.username == null || acc.username.isBlank()) return;
		AccountManager.StoredAccount updated = AccountManager.switchActiveAccount(acc.id);
		if (updated == null) {
			updated = acc;
		}
		UUID uuid = parseUuidOrOffline(updated.uuid, updated.username);
		String token = updated.access_token != null ? updated.access_token : "0";
		User newUser = new User(updated.username, uuid, token, Optional.empty(), Optional.empty());
		((MinecraftAccessor) this.minecraft).magnetic$setUser(newUser);
		LauncherBridge.updateActiveAccount(updated.username, uuid.toString(), updated.account_type, updated.skin_url);
		this.cachedAccounts = AccountManager.loadAccounts();
		this.popoverMode = PopoverMode.NONE;
		showToast(MagneticI18n.tr("Active account: ", "Aktywne konto: ") + updated.username);
	}

	private void togglePopover(PopoverMode mode) {
		this.popoverAnimProgress = 0.0F;
		this.popoverMode = (this.popoverMode == mode) ? PopoverMode.NONE : mode;
	}

	private void loadSaveWorldsList() {
		this.cachedSaveWorlds.clear();
		try {
			LevelStorageSource source = this.minecraft.getLevelSource();
			List<LevelSummary> list = source.loadLevelSummaries(source.findLevelCandidates()).join();
			if (list != null) {
				this.cachedSaveWorlds.addAll(list);
				Collections.sort(this.cachedSaveWorlds);
			}
		} catch (Throwable ignored) {
		}
	}

	private void renderAnchoredPanel(GuiGraphicsExtractor graphics, OverlayView overlay, ActiveView view, float ease,
									 float mouseX, float mouseY, float dt, float partialTicks,
									 float margin, float topHudBottom, float availH, float gapAboveDock, int accentColor) {
		float panelH = Math.min(availH, view == ActiveView.COSMETICS ? 320.0F : 334.0F);
		float panelY = (this.dockTopY - gapAboveDock) - panelH;
		float panelW;
		float panelX;

		if (view == ActiveView.FRIENDS || view == ActiveView.GROUPS) {
			panelW = Math.min(470.0F, Math.max(340.0F, this.width * 0.49F));
			float centerOnBtn = this.viewAnchorX[view.ordinal()] - panelW * 0.5F;
			panelX = Mth.clamp(centerOnBtn, margin, Math.max(margin, this.width - margin - panelW));
		} else if (view == ActiveView.COSMETICS) {
			panelW = Math.min(490.0F, Math.max(360.0F, this.width * 0.50F));
			panelX = margin;
		} else {
			panelW = Math.min(492.0F, Math.max(360.0F, this.width * 0.51F));
			panelX = margin;
		}

		float targetCx = panelX + panelW * 0.5F;
		float targetCy = panelY + panelH * 0.5F;
		float anchorX = this.viewAnchorX[view.ordinal()] > 0.0F ? this.viewAnchorX[view.ordinal()] : targetCx;
		float anchorY = this.viewAnchorY[view.ordinal()] > 0.0F ? this.viewAnchorY[view.ordinal()] : this.dockTopY;

		float scale = Mth.lerp(ease, 0.12F, 1.0F);
		float curCx = Mth.lerp(ease, anchorX, targetCx);
		float curCy = Mth.lerp(ease, anchorY, targetCy);

		graphics.pose().pushMatrix();
		graphics.pose().translate(curCx, curCy);
		graphics.pose().scale(scale, scale);
		graphics.pose().translate(-targetCx, -targetCy);
		overlay.render(graphics, mouseX, mouseY, dt, partialTicks, ease, panelX, panelY, panelW, panelH, accentColor);
		graphics.pose().popMatrix();
	}

	private void drawDockButton(GuiGraphicsExtractor graphics, SmoothFontRenderer bold, SmoothFontRenderer regular,
								float mouseX, float mouseY, float x, float y, float w, float h,
								String label, float fontSize, boolean active, int accentColor) {
		drawDockButton(graphics, bold, regular, mouseX, mouseY, x, y, w, h, label, fontSize, active, accentColor, true);
	}

	/**
	 * Vertical lift (px, upward) of the dock at a given screen X: a raised-cosine bell centred on the
	 * (smoothed) peak X, scaled by the spring-driven arch amount. Negative while the spring undershoots
	 * on its way back to flat, giving the subtle settle bounce.
	 */
	private float dockLift(float screenX) {
		if (Math.abs(this.archFrameAmp) < 0.01F) {
			return 0.0F;
		}
		float n = (screenX - this.archFramePeakX) / this.archFrameHalfSpan;
		if (n <= -1.0F || n >= 1.0F) {
			return 0.0F;
		}
		return this.archFrameAmp * 0.5F * (1.0F + (float) Math.cos(n * Math.PI));
	}

	/**
	 * Samples the arch across a panel's width for {@link Render2D#drawFrostedGlassPanelWarped}.
	 */
	private float[] archSamples(float x, float w) {
		if (Math.abs(this.archFrameAmp) < 0.01F) {
			return null;
		}
		int cols = Mth.clamp(Math.round(w / 8.0F), 4, ARCH_MESH_COLS);
		float[] out = new float[cols + 1];
		for (int i = 0; i <= cols; i++) {
			out[i] = dockLift(x + w * i / cols);
		}
		return out;
	}

	private static void drawWhiteEdgeVignette(GuiGraphicsExtractor graphics, float w, float h, float progress) {
		if (progress <= 0.01F) {
			return;
		}
		int edgeAlpha = Math.max(0, Math.min(115, Math.round(92.0F * progress)));
		int edgeCol = (edgeAlpha << 24) | 0xFFFFFF;
		float bandH = Math.min(130.0F, h * 0.24F);
		float bandW = Math.min(140.0F, w * 0.16F);
		Render2D.fillGradientVertical(graphics, 0.0F, 0.0F, w, bandH, edgeCol, 0x00FFFFFF);
		Render2D.fillGradientVertical(graphics, 0.0F, h - bandH, w, bandH, 0x00FFFFFF, edgeCol);
		Render2D.fillGradientHorizontal(graphics, 0.0F, 0.0F, bandW, h, edgeCol, 0x00FFFFFF);
		Render2D.fillGradientHorizontal(graphics, w - bandW, 0.0F, bandW, h, 0x00FFFFFF, edgeCol);
	}

	private void drawDockButton(GuiGraphicsExtractor graphics, SmoothFontRenderer bold, SmoothFontRenderer regular,
								float mouseX, float mouseY, float x, float y, float w, float h,
								String label, float fontSize, boolean active, int accentColor, boolean drawActivePill) {
		boolean hov = hit(mouseX, mouseY, x, y, w, h);
		int fill = (active && drawActivePill) ? MagneticTheme.withAlpha(accentColor, 44) : (hov ? 0x22FFFFFF : 0x00000000);
		int border = (active && drawActivePill) ? MagneticTheme.withAlpha(accentColor, 165) : (hov ? 0x22FFFFFF : 0x00000000);
		if (fill != 0 || border != 0) {
			Render2D.drawRoundedPanel(graphics, x, y, w, h, 7.0F, fill, border);
		}
		Render2D.drawCursorRevealGlow(graphics, x, y, w, h, 7.0F, mouseX, mouseY, hov ? 1.1F : 0.55F);
		if (active && drawActivePill) {
			float indW = Math.max(14.0F, w * 0.45F);
			Render2D.drawRoundedRect(graphics, x + (w - indW) * 0.5F, y + h - 2.5F, indW, 2.0F, 1.0F, accentColor);
		}
		SmoothFontRenderer f = active ? bold : regular;
		String clipped = clip(f, label, fontSize, w - 8.0F);
		float tw = f.getWidth(clipped, fontSize);
		float th = f.getLineHeight(fontSize);
		int col = active ? MagneticTheme.TEXT_PRIMARY : (hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
		f.drawString(graphics, clipped, x + (w - tw) * 0.5F, y + (h - th) * 0.5F - 0.5F, fontSize, col);
	}

	private static void drawTelemetryMetric(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											float x, float y, float w, float h, String label, String val, int valColor, boolean compact) {
		float lw = regular.getWidth(label, 7.0F);
		float vw = bold.getWidth(val, compact ? 9.0F : 10.0F);
		regular.drawString(graphics, label, x + (w - lw) * 0.5F, y + (compact ? 5.5F : 7.0F), 7.0F, MagneticTheme.TEXT_MUTED);
		bold.drawString(graphics, val, x + (w - vw) * 0.5F, y + (compact ? 16.5F : 19.0F), compact ? 9.0F : 10.0F, valColor);
	}

	private static void drawIconChip(GuiGraphicsExtractor graphics, float mouseX, float mouseY, float x, float y, float size, int accent, boolean active) {
		boolean hov = hit(mouseX, mouseY, x, y, size, size);
		int fill = active ? MagneticTheme.withAlpha(accent, 225) : (hov ? 0x34FFFFFF : 0x16FFFFFF);
		int border = active ? MagneticTheme.withAlpha(accent, 255) : (hov ? 0x3FFFFFFF : 0x1AFFFFFF);
		Render2D.drawRoundedPanel(graphics, x, y, size, size, 5.0F, fill, border);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		float mx = (float) event.x();
		float my = (float) event.y();
		int btn = event.button();

		if (MagneticTheme.isRightClick(btn)) {
			if (this.popoverMode != PopoverMode.NONE) {
				this.popoverMode = PopoverMode.NONE;
				return true;
			}
			if (this.activeView != ActiveView.MAIN && (this.activeOverlay == null || !this.activeOverlay.hasActiveModal())) {
				switchView(ActiveView.MAIN);
				return true;
			}
		}

		if (!MagneticTheme.isLeftClick(btn)) {
			return super.mouseClicked(event, doubleClick);
		}

		// 1. Popover clicks
		if (this.popoverMode != PopoverMode.NONE) {
			for (int i = this.popoverClickZones.size() - 1; i >= 0; i--) {
				ClickZone cz = this.popoverClickZones.get(i);
				if (hit(mx, my, cz.x, cz.y, cz.w, cz.h)) {
					cz.action.run();
					return true;
				}
			}
		}

		// 2. Active contextual panel clicks
		if (this.activeOverlay != null) {
			if (this.activeOverlay.mouseClicked(mx, my, btn)) {
				this.popoverMode = PopoverMode.NONE;
				return true;
			}
		}

		// 3. Persistent HUD & Dock clicks
		for (int i = this.hudClickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.hudClickZones.get(i);
			if (hit(mx, my, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				return true;
			}
		}

		if (this.popoverMode != PopoverMode.NONE) {
			this.popoverMode = PopoverMode.NONE;
			return true;
		}

		// Drag 3D player model if clicked inside player hitbox; otherwise orbit camera subtly
		if (MenuWorldRenderer.getInstance().isPlayerHit(mx, my)) {
			this.draggingPlayerModel = true;
			MenuWorldRenderer.getInstance().startPlayerDrag();
		} else {
			this.rotatingPlayer = true;
		}
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		this.rotatingPlayer = false;
		if (this.draggingPlayerModel) {
			this.draggingPlayerModel = false;
			MenuWorldRenderer.getInstance().endPlayerDrag();
		}
		this.draggingColorSlider = -1;
		if (this.activeOverlay != null && this.activeOverlay.mouseReleased((float) event.x(), (float) event.y(), event.button())) {
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (this.draggingColorSlider >= 0) {
			updateCustomColorFromMouse((float) event.x());
			return true;
		}
		if (this.activeOverlay != null && this.activeOverlay.mouseDragged((float) event.x(), (float) event.y(), event.button(), dx, dy)) {
			return true;
		}
		if (this.draggingPlayerModel) {
			MenuWorldRenderer.getInstance().dragPlayer((float) dx, (float) dy);
			return true;
		}
		if (this.rotatingPlayer) {
			MenuWorldRenderer.getInstance().rotatePlayer((float) -dx * 0.65F);
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	private void updateCustomColorFromMouse(float mouseX) {
		float norm = Mth.clamp((mouseX - this.colorSliderX) / Math.max(1.0F, this.colorSliderW), 0.0F, 1.0F);
		int val = Math.round(norm * 255.0F);
		switch (this.draggingColorSlider) {
			case 0 -> this.customColorR = val;
			case 1 -> this.customColorG = val;
			case 2 -> this.customColorB = val;
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (this.activeOverlay != null && this.activeOverlay.mouseScrolled((float) mouseX, (float) mouseY, scrollX, scrollY)) {
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (this.activeOverlay != null && this.activeOverlay.charTyped(event)) {
			return true;
		}
		return super.charTyped(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (this.activeOverlay != null && this.activeOverlay.keyPressed(event)) {
			return true;
		}
		if (event.key() == InputConstants.KEY_ESCAPE) {
			if (this.popoverMode != PopoverMode.NONE) {
				this.popoverMode = PopoverMode.NONE;
				return true;
			}
			if (this.activeView != ActiveView.MAIN) {
				switchView(ActiveView.MAIN);
				return true;
			}
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private ResolvableProfile buildActiveProfile(LauncherBridge.BridgeState bridge) {
		String userName = getActiveUsername();
		if (this.minecraft != null && this.minecraft.getUser() != null && this.minecraft.getUser().getProfileId() != null) {
			if (bridge != null && bridge.active_account != null && "microsoft".equalsIgnoreCase(bridge.active_account.account_type)) {
				return ResolvableProfile.createUnresolved(this.minecraft.getUser().getProfileId());
			}
		}
		return ResolvableProfile.createUnresolved(userName);
	}

	private String getActiveUsername() {
		if (this.minecraft != null && this.minecraft.getUser() != null && this.minecraft.getUser().getName() != null) {
			return this.minecraft.getUser().getName();
		}
		return "Player";
	}

	private static UUID parseUuidOrOffline(String rawUuid, String username) {
		if (rawUuid != null && !rawUuid.isBlank()) {
			try {
				return UUID.fromString(rawUuid.trim());
			} catch (Exception ignored) {
			}
		}
		return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	private static String formatDuration(long ms) {
		long totalSec = Math.max(0L, ms / 1000L);
		long mins = totalSec / 60L;
		long secs = totalSec % 60L;
		return mins + ":" + (secs < 10 ? "0" : "") + secs;
	}

	private static String capitalize(String s) {
		if (s == null || s.isEmpty()) return "";
		return Character.toUpperCase(s.charAt(0)) + s.substring(1);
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

	private record ClickZone(float x, float y, float w, float h, Runnable action) {
	}
}
