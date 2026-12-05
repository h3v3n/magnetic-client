package com.example.client.ui;

import com.example.bridge.LauncherBridge;
import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.compat.OptimizationCompat;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * First-run setup wizard (4 steps) in the Obsidian Minimalist Liquid Glass style:
 * accent colour → Hand Glow → recommended HUD widgets → HUD blur + custom crosshair.
 *
 * <p>Every change is applied live (and the accent is synced to {@link MagneticTheme} / bridge.json).
 * "Skip" restores the settings the current step had when it was entered; "Skip All" / "Finish" store
 * {@code onboardingCompleted} and continue to the title screen (or back to the screen that opened the wizard).</p>
 *
 * <p>All drawing happens in a fixed 640×376 design space that is uniformly scaled to the window,
 * so the layout is identical at every GUI scale; mouse input is mapped back into that space.</p>
 */
public class MagneticOnboardingScreen extends Screen {

	/** All visible UI strings (English defaults), kept in one place for future localization. */
	public static final class Text {
		public static final String SCREEN_TITLE = "Magnetic Setup";
		public static final String STEP_OF = "Step %d of %d";
		public static final String PREVIOUS = "Previous";
		public static final String SKIP_ALL = "Skip All";
		public static final String SKIP = "Skip";
		public static final String NEXT = "Next";
		public static final String FINISH = "Finish";
		public static final String ON = "On";
		public static final String OFF = "Off";

		public static final String P1_KICKER = "PICK A COLOR";
		public static final String P1_TITLE = "Choose Your Accent Color";
		public static final String P1_SUB = "Your accent tints every menu, HUD widget and effect. It syncs with the launcher.";
		public static final String P1_CURRENT = "Current accent";
		public static final String P1_CUSTOMIZE = "Customize your own color";
		public static final String P1_PRESETS = "Presets";
		public static final String P1_HUE = "Hue";
		public static final String P1_SATURATION = "Saturation";
		public static final String P1_BRIGHTNESS = "Brightness";
		public static final String P1_HEX = "HEX";

		public static final String P2_KICKER = "VISUAL EFFECT";
		public static final String P2_TITLE = "Hand Glow";
		public static final String P2_SUB = "A soft contour glow around your first-person hand and held item.";
		public static final String P2_ENABLE = "Enable Hand Glow";
		public static final String P2_IMPACT_LOW = "FPS Impact: Low";
		public static final String P2_IMPACT_MEDIUM = "FPS Impact: Medium";
		public static final String P2_VULKAN = "Requires OpenGL (Unavailable on VulkanMod)";
		public static final String P2_DESC = "Traces the outline of your hand and held item with a screen-space glow. "
			+ "Fast camera turns and swings leave a short trail of light smoke behind it. "
			+ "Runs at half resolution and switches itself off with shader packs.";
		public static final String P2_CUSTOMIZE = "Customize";
		public static final String P2_INTENSITY = "Glow Intensity";
		public static final String P2_THICKNESS = "Glow Thickness";
		public static final String P2_SMOKE = "Motion Smoke";
		public static final String P2_SYNC = "Sync with accent color";
		public static final String P2_PREVIEW = "Live preview";

		public static final String P3_KICKER = "HUD";
		public static final String P3_TITLE = "Recommended HUD Modules";
		public static final String P3_SUB = "Toggle the widgets you want. You can move and resize them later in the HUD Editor.";
		public static final String P3_RECOMMENDED = "Enable Recommended";

		public static final String P4_KICKER = "FINISHING TOUCHES";
		public static final String P4_TITLE = "HUD Blur & Custom Crosshair";
		public static final String P4_SUB = "Frosted glass behind HUD widgets and a pixel-perfect crosshair of your own.";
		public static final String P4_BLUR = "HUD Widget Background Blur";
		public static final String P4_IMPACT = "FPS Impact: Medium";
		public static final String P4_BLUR_DESC = "Renders a real-time frosted glass backdrop behind every HUD widget, "
			+ "matching the menus. Disabled automatically with Iris shader packs.";
		public static final String P4_SAMPLE = "Sample widget";
		public static final String P4_CROSSHAIR = "Custom Crosshair";
		public static final String P4_DYNAMIC = "Dynamic Gap";
		public static final String P4_OUTLINE = "Outline";
		public static final String P4_DOT = "Center Dot";
		public static final String P4_DRAW_HINT = "LMB draw  •  RMB erase";
		public static final String P4_PREVIEW = "Preview";
		public static final String P4_CLEAR = "Clear";
		public static final String P4_DEFAULT = "Default";
		public static final String P4_COLOR = "Color";

		private Text() {
		}
	}

	/** HUD widgets offered on step 3: module, title, one-line description, part of the recommended set. */
	private record HudChoice(ModuleId id, String title, String desc, boolean recommended) {
	}

	private static final List<HudChoice> HUD_CHOICES = List.of(
		new HudChoice(ModuleId.CPS, "CPS Counter", "Left / right clicks per second", true),
		new HudChoice(ModuleId.KEYSTROKES, "Keystrokes", "WASD, mouse buttons and space", true),
		new HudChoice(ModuleId.POSITION_HUD, "Coordinates", "X / Y / Z with Nether converter", true),
		new HudChoice(ModuleId.BIOME_HUD, "Biome Display", "The biome you are standing in", false),
		new HudChoice(ModuleId.DAY_COUNTER, "Day Counter", "Days passed in the current world", false),
		new HudChoice(ModuleId.SYSTEM_WIDGETS, "FPS & System", "FPS, CPU, RAM and GPU temperature", true),
		new HudChoice(ModuleId.SERVER_ADDRESS, "Ping & Server", "Server address with live ping", true),
		new HudChoice(ModuleId.ARMOR_STATUS, "Armor Status", "Armor durability and held items", true),
		new HudChoice(ModuleId.POTION_EFFECTS, "Potion Effects", "Active effects with time left", true),
		new HudChoice(ModuleId.CLOCK, "Clock", "Minimal real-time clock", false),
		new HudChoice(ModuleId.DIRECTION_HUD, "Compass", "Direction compass with waypoints", false),
		new HudChoice(ModuleId.COMBO_COUNTER, "Combo Counter", "Consecutive hits in PvP", false)
	);

	/** Accent presets: the shared {@link MagneticTheme#THEMES} followed by extra custom colours. */
	private record ColorChoice(String name, int argb, MagneticTheme.@Nullable ThemePreset preset) {
	}

	private static final List<ColorChoice> COLOR_CHOICES = buildColorChoices();

	private static List<ColorChoice> buildColorChoices() {
		List<ColorChoice> list = new ArrayList<>();
		for (MagneticTheme.ThemePreset p : MagneticTheme.THEMES) {
			list.add(new ColorChoice(p.nameEn(), p.argb(), p));
		}
		list.add(new ColorChoice("Pink", 0xFFEC4899, null));
		list.add(new ColorChoice("Teal", 0xFF14B8A6, null));
		list.add(new ColorChoice("Yellow", 0xFFFACC15, null));
		list.add(new ColorChoice("Indigo", 0xFF6366F1, null));
		list.add(new ColorChoice("Cyan", 0xFF22D3EE, null));
		list.add(new ColorChoice("Lime", 0xFF84CC16, null));
		return List.copyOf(list);
	}

	private static final int[] SMALL_PALETTE = {
		0xFFF4F4F5, 0xFFEF4444, 0xFFF97316, 0xFFFACC15, 0xFF22C55E, 0xFF22D3EE, 0xFF38BDF8, 0xFF6366F1, 0xFFA855F7, 0xFFEC4899
	};

	// ── Layout (design space) ──
	private static final float DW = 640.0F;
	private static final float CARD_H = 336.0F;
	private static final float NAV_GAP = 10.0F;
	private static final float NAV_H = 30.0F;
	private static final float DH = CARD_H + NAV_GAP + NAV_H;
	private static final float PAD = 24.0F;
	private static final float CONTENT_Y = 80.0F;
	private static final float CONTENT_W = DW - PAD * 2.0F;
	private static final float CONTENT_H = CARD_H - CONTENT_Y - 18.0F;
	private static final int STEPS = 4;
	private static final long TRANSITION_NS = 340_000_000L;

	private final @Nullable Screen returnScreen;

	private int step = 0;
	private int prevStep = 0;
	private int dir = 1;
	private long stepChangeNs = 0L;
	private final MotionEngine.TimedValue openAnim = new MotionEngine.TimedValue(0.0F);
	private final MotionEngine.TimedValue progressAnim = new MotionEngine.TimedValue(1.0F);

	// Design-space transform
	private float uiScale = 1.0F;
	private float originX = 0.0F;
	private float originY = 0.0F;
	private float lmx = -1.0F;
	private float lmy = -1.0F;

	// Per-frame draw state
	private float ca = 1.0F;
	private boolean interactive = true;
	private int accent = 0xFFF4F4F5;
	private final List<Zone> zones = new ArrayList<>();
	private final List<Slider> sliders = new ArrayList<>();
	private final Map<String, MotionEngine.ToggleMotion> toggleAnims = new HashMap<>();

	// Drags
	private @Nullable Slider dragSlider = null;
	private int crosshairPaintMode = 0; // 0 none, 1 paint, 2 erase
	private float gridX = -1.0F;
	private float gridY = -1.0F;
	private float gridCell = 0.0F;

	// Accent / colour picker
	private int liveAccent;
	private float hue = 0.0F;
	private float sat = 0.0F;
	private float bri = 1.0F;
	private boolean customOpen = false;
	private final MotionEngine.TimedValue customExpand = new MotionEngine.TimedValue(0.0F);
	private boolean accentWritePending = false;
	private long lastAccentWriteMs = 0L;

	// Snapshots for "Skip" (restore the step's settings as they were when it was entered)
	private @Nullable Runnable stepRestore = null;

	public MagneticOnboardingScreen(@Nullable Screen returnScreen) {
		super(Component.literal(Text.SCREEN_TITLE));
		this.returnScreen = returnScreen;
		this.liveAccent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());
		syncHsvFrom(this.liveAccent);
	}

	// ───────────────────────── Entry points ─────────────────────────

	public static boolean isCompleted() {
		return MagneticModules.config().onboardingCompleted;
	}

	/** Title screen, or the setup wizard on the very first launch. */
	public static Screen titleOrOnboarding() {
		return isCompleted() ? new MagneticTitleScreen() : new MagneticOnboardingScreen(null);
	}

	@Override
	protected void init() {
		this.openAnim.snap(0.0F);
		this.openAnim.setTarget(1.0F);
		this.stepChangeNs = System.nanoTime() - TRANSITION_NS;
		this.progressAnim.snap(this.step + 1.0F);
		if (this.stepRestore == null) {
			this.stepRestore = captureStep(this.step);
		}
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		// Drawn manually in extractRenderState (panorama + vignette), no vanilla dim.
	}

	// ───────────────────────── Navigation ─────────────────────────

	private void goTo(int target) {
		target = Mth.clamp(target, 0, STEPS - 1);
		if (target == this.step) {
			return;
		}
		finishPendingInteractions();
		this.prevStep = this.step;
		this.dir = target > this.step ? 1 : -1;
		this.step = target;
		this.stepChangeNs = System.nanoTime();
		this.progressAnim.setTarget(target + 1.0F);
		this.stepRestore = captureStep(target);
	}

	private void next() {
		if (this.step >= STEPS - 1) {
			complete();
		} else {
			goTo(this.step + 1);
		}
	}

	private void skipStep() {
		if (this.stepRestore != null) {
			this.stepRestore.run();
		}
		next();
	}

	private void skipAll() {
		if (this.stepRestore != null) {
			this.stepRestore.run();
		}
		complete();
	}

	private void complete() {
		finishPendingInteractions();
		MagneticModules.config().onboardingCompleted = true;
		MagneticModules.save();
		Screen target = this.returnScreen != null ? this.returnScreen : new MagneticTitleScreen();
		McCompat.setScreen(this.minecraft, target);
	}

	private void finishPendingInteractions() {
		this.dragSlider = null;
		this.crosshairPaintMode = 0;
		flushAccent(true);
	}

	/** Snapshot of everything the given step can change, returned as a restore action. */
	private @Nullable Runnable captureStep(int s) {
		var cfg = MagneticModules.config();
		switch (s) {
			case 0 -> {
				LauncherBridge.BridgeState b = LauncherBridge.getCachedState();
				String themeId = b != null && b.ui_theme != null ? b.ui_theme.theme_id : "obsidian-white";
				String hex = b != null && b.ui_theme != null ? b.ui_theme.accent_color : "#F4F4F5";
				int blur = b != null && b.ui_theme != null ? b.ui_theme.blur_strength : 16;
				boolean dark = b == null || b.ui_theme == null || b.ui_theme.dark_glass;
				int argb = this.liveAccent;
				return () -> {
					this.accentWritePending = false;
					LauncherBridge.updateUiTheme(themeId, hex, blur, dark);
					this.liveAccent = argb;
					syncHsvFrom(argb);
				};
			}
			case 1 -> {
				boolean en = MagneticModules.isEnabled(ModuleId.HAND_GLOW);
				boolean sync = cfg.handGlowSyncAccent;
				int col = cfg.handGlowColor;
				float th = cfg.handGlowThickness, in = cfg.handGlowIntensity, sm = cfg.handGlowSmokeDensity;
				return () -> {
					MagneticModules.state(ModuleId.HAND_GLOW).enabled = en;
					cfg.handGlowSyncAccent = sync;
					cfg.handGlowColor = col;
					cfg.handGlowThickness = th;
					cfg.handGlowIntensity = in;
					cfg.handGlowSmokeDensity = sm;
					MagneticModules.save();
				};
			}
			case 2 -> {
				Map<ModuleId, Boolean> states = new EnumMap<>(ModuleId.class);
				for (HudChoice h : HUD_CHOICES) {
					states.put(h.id(), MagneticModules.isEnabled(h.id()));
				}
				return () -> {
					states.forEach((id, on) -> MagneticModules.state(id).enabled = on);
					MagneticModules.save();
				};
			}
			case 3 -> {
				boolean blur = cfg.hudRealTimeBlur;
				boolean ch = MagneticModules.isEnabled(ModuleId.CUSTOM_CROSSHAIR);
				String px = cfg.crosshairPixels;
				boolean outline = cfg.crosshairOutline, dyn = cfg.crosshairDynamicSpread;
				int color = cfg.crosshairColor;
				return () -> {
					cfg.hudRealTimeBlur = blur;
					MagneticModules.state(ModuleId.CUSTOM_CROSSHAIR).enabled = ch;
					cfg.crosshairPixels = px;
					cfg.crosshairOutline = outline;
					cfg.crosshairDynamicSpread = dyn;
					cfg.crosshairColor = color;
					MagneticModules.save();
				};
			}
			default -> {
				return null;
			}
		}
	}

	// ───────────────────────── Accent handling ─────────────────────────

	private void applyPreset(ColorChoice choice) {
		this.liveAccent = choice.argb();
		syncHsvFrom(choice.argb());
		this.accentWritePending = false;
		LauncherBridge.BridgeState b = LauncherBridge.getCachedState();
		if (choice.preset() != null) {
			MagneticTheme.selectTheme(choice.preset(), b);
		} else {
			MagneticTheme.selectCustomColor(choice.argb(), b);
		}
		this.lastAccentWriteMs = System.currentTimeMillis();
	}

	private void applyHsv() {
		this.liveAccent = hsvToArgb(this.hue, this.sat, this.bri);
		this.accentWritePending = true;
		flushAccent(false);
	}

	/** bridge.json is written at most every 120 ms while dragging, and once more on release. */
	private void flushAccent(boolean force) {
		if (!this.accentWritePending) {
			return;
		}
		long now = System.currentTimeMillis();
		if (force || now - this.lastAccentWriteMs >= 120L) {
			MagneticTheme.selectCustomColor(this.liveAccent, LauncherBridge.getCachedState());
			this.lastAccentWriteMs = now;
			this.accentWritePending = false;
		}
	}

	private void syncHsvFrom(int argb) {
		float r = ((argb >> 16) & 0xFF) / 255.0F;
		float g = ((argb >> 8) & 0xFF) / 255.0F;
		float b = (argb & 0xFF) / 255.0F;
		float max = Math.max(r, Math.max(g, b));
		float min = Math.min(r, Math.min(g, b));
		float d = max - min;
		float h = 0.0F;
		if (d > 1.0E-5F) {
			if (max == r) h = ((g - b) / d) % 6.0F;
			else if (max == g) h = (b - r) / d + 2.0F;
			else h = (r - g) / d + 4.0F;
			h /= 6.0F;
			if (h < 0.0F) h += 1.0F;
		} else {
			h = this.hue; // keep hue for greys
		}
		this.hue = h;
		this.sat = max <= 0.0F ? 0.0F : d / max;
		this.bri = max;
	}

	private static int hsvToArgb(float h, float s, float v) {
		float hh = ((h % 1.0F) + 1.0F) % 1.0F * 6.0F;
		int i = (int) Math.floor(hh);
		float f = hh - i;
		float p = v * (1.0F - s);
		float q = v * (1.0F - s * f);
		float t = v * (1.0F - s * (1.0F - f));
		float r, g, b;
		switch (i) {
			case 0 -> { r = v; g = t; b = p; }
			case 1 -> { r = q; g = v; b = p; }
			case 2 -> { r = p; g = v; b = t; }
			case 3 -> { r = p; g = q; b = v; }
			case 4 -> { r = t; g = p; b = v; }
			default -> { r = v; g = p; b = q; }
		}
		return 0xFF000000 | (Math.round(r * 255.0F) << 16) | (Math.round(g * 255.0F) << 8) | Math.round(b * 255.0F);
	}

	// ───────────────────────── Rendering ─────────────────────────

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		MotionEngine.beginFrame();
		Render2D.setCursorPos(mouseX, mouseY);
		flushAccent(false);
		this.zones.clear();
		this.sliders.clear();
		this.accent = this.liveAccent;
		float open = this.openAnim.get();

		// ── Background: rotating panorama (title screen) or the live world, plus vignette ──
		if (this.minecraft != null && this.minecraft.level == null) {
			this.extractPanorama(graphics, partialTicks);
		}
		drawVignette(graphics, open);
		graphics.nextStratum();
		graphics.blurBeforeThisStratum();

		// ── Design-space transform ──
		this.uiScale = Mth.clamp(Math.min((this.width - 24.0F) / DW, (this.height - 20.0F) / DH), 0.5F, 1.25F);
		this.originX = (this.width - DW * this.uiScale) * 0.5F;
		this.originY = (this.height - DH * this.uiScale) * 0.5F;
		this.lmx = (mouseX - this.originX) / this.uiScale;
		this.lmy = (mouseY - this.originY) / this.uiScale;
		float rise = (1.0F - MotionEngine.easeHyprland(open)) * 12.0F;

		graphics.pose().pushMatrix();
		graphics.pose().translate(this.originX, this.originY + rise * this.uiScale);
		graphics.pose().scale(this.uiScale, this.uiScale);
		if (open < 0.999F) {
			float pop = 0.96F + 0.04F * MotionEngine.easeHyprland(open);
			graphics.pose().translate(DW * 0.5F, DH * 0.5F);
			graphics.pose().scale(pop, pop);
			graphics.pose().translate(-DW * 0.5F, -DH * 0.5F);
		}

		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();

		// ── Glass card ──
		Render2D.pushGlassOpacity(open);
		Render2D.drawFrostedGlassPanel(graphics, 0.0F, 0.0F, DW, CARD_H, 16.0F, 0xB00A0B10, 0x22FFFFFF, false);
		Render2D.popGlassOpacity();
		this.ca = open;
		this.interactive = true;
		float hlW = DW - 40.0F;
		Render2D.fillGradientHorizontal(graphics, 20.0F, 1.0F, hlW * 0.5F, 0.75F, 0x00FFFFFF, c(0x30FFFFFF));
		Render2D.fillGradientHorizontal(graphics, 20.0F + hlW * 0.5F, 1.0F, hlW * 0.5F, 0.75F, c(0x30FFFFFF), 0x00FFFFFF);
		drawProgress(graphics, regular);

		// ── Pages with slide + fade transition ──
		float t = Mth.clamp((System.nanoTime() - this.stepChangeNs) / (float) TRANSITION_NS, 0.0F, 1.0F);
		float e = MotionEngine.easeHyprland(t);
		Render2D.pushScissor(graphics, 2.0F, 18.0F, DW - 4.0F, CARD_H - 20.0F);
		if (t < 1.0F) {
			float outA = Mth.clamp(1.0F - t * 2.2F, 0.0F, 1.0F);
			if (outA > 0.01F) {
				renderPage(graphics, regular, bold, this.prevStep, -this.dir * 30.0F * e, open * outA, false);
			}
			float inA = Mth.clamp((t - 0.18F) / 0.82F, 0.0F, 1.0F);
			renderPage(graphics, regular, bold, this.step, this.dir * 30.0F * (1.0F - e), open * MotionEngine.easeHyprland(inA), inA > 0.5F);
		} else {
			renderPage(graphics, regular, bold, this.step, 0.0F, open, true);
		}
		Render2D.popScissor(graphics);

		// ── Bottom navigation ──
		this.ca = open;
		this.interactive = true;
		drawNav(graphics, bold);
		graphics.pose().popMatrix();
	}

	private void drawVignette(GuiGraphicsExtractor graphics, float open) {
		int vig = Math.round(0x96 * Mth.clamp(open, 0.35F, 1.0F));
		int vigCol = (vig << 24) | 0x05060A;
		float bandV = Math.min(150.0F, this.height * 0.3F);
		float bandH = Math.min(180.0F, this.width * 0.2F);
		graphics.fill(0, 0, this.width, this.height, 0x2A05060A);
		Render2D.fillGradientVertical(graphics, 0, 0, this.width, bandV, vigCol, 0x0005060A);
		Render2D.fillGradientVertical(graphics, 0, this.height - bandV, this.width, bandV, 0x0005060A, vigCol);
		Render2D.fillGradientHorizontal(graphics, 0, 0, bandH, this.height, vigCol, 0x0005060A);
		Render2D.fillGradientHorizontal(graphics, this.width - bandH, 0, bandH, this.height, 0x0005060A, vigCol);
	}

	private void drawProgress(GuiGraphicsExtractor graphics, SmoothFontRenderer regular) {
		float x = PAD;
		float y = 12.0F;
		float gap = 6.0F;
		float segW = (CONTENT_W - gap * (STEPS - 1)) / STEPS;
		float prog = this.progressAnim.get();
		for (int i = 0; i < STEPS; i++) {
			float sx = x + i * (segW + gap);
			Render2D.drawRoundedRect(graphics, sx, y, segW, 3.0F, 1.5F, c(0x22FFFFFF));
			float fill = Mth.clamp(prog - i, 0.0F, 1.0F);
			if (fill > 0.01F) {
				float fw = Math.max(3.0F, segW * fill);
				Render2D.drawRoundedRect(graphics, sx - 1.0F, y - 1.0F, fw + 2.0F, 5.0F, 2.5F, c(MagneticTheme.withAlpha(this.accent, 46)));
				Render2D.drawRoundedRect(graphics, sx, y, fw, 3.0F, 1.5F, c(this.accent));
			}
		}
		String stepTxt = String.format(Locale.ROOT, Text.STEP_OF, this.step + 1, STEPS);
		float sw = regular.getWidth(stepTxt, 7.2F);
		regular.drawString(graphics, stepTxt, DW - PAD - sw, 24.0F, 7.2F, c(MagneticTheme.TEXT_SECONDARY));
	}

	private void drawNav(GuiGraphicsExtractor graphics, SmoothFontRenderer bold) {
		float y = CARD_H + NAV_GAP;
		float bw = 128.0F;
		boolean first = this.step == 0;
		boolean last = this.step == STEPS - 1;

		if (!first) {
			navButton(graphics, bold, 0.0F, y, bw, Text.PREVIOUS, 0, () -> goTo(this.step - 1));
		} else {
			navButton(graphics, bold, 0.0F, y, bw, Text.PREVIOUS, -1, null);
		}
		navButton(graphics, bold, DW * 0.5F - 6.0F - bw, y, bw, Text.SKIP_ALL, 0, this::skipAll);
		navButton(graphics, bold, DW * 0.5F + 6.0F, y, bw, Text.SKIP, 0, this::skipStep);
		navButton(graphics, bold, DW - bw, y, bw, last ? Text.FINISH : Text.NEXT, last ? 2 : 1, this::next);
	}

	/** style: -1 disabled, 0 glass, 1 glass + accent edge, 2 accent filled. */
	private void navButton(GuiGraphicsExtractor graphics, SmoothFontRenderer bold, float x, float y, float w, String label,
						   int style, @Nullable Runnable action) {
		boolean hov = style >= 0 && hov(x, y, w, NAV_H);
		int fill;
		int border;
		int text;
		switch (style) {
			case -1 -> { fill = 0x5A0A0B10; border = 0x10FFFFFF; text = 0x5571717A; }
			case 2 -> {
				fill = MagneticTheme.withAlpha(this.accent, hov ? 250 : 222);
				border = hov ? 0x60FFFFFF : 0x30FFFFFF;
				text = MagneticTheme.contrastTextOn(this.accent);
			}
			case 1 -> {
				fill = hov ? 0xC8161820 : 0xB00C0D12;
				border = MagneticTheme.withAlpha(this.accent, hov ? 200 : 120);
				text = MagneticTheme.TEXT_PRIMARY;
			}
			default -> {
				fill = hov ? 0xC8161820 : 0xB00C0D12;
				border = hov ? 0x40FFFFFF : 0x1CFFFFFF;
				text = hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY;
			}
		}
		if (style == 2) {
			Render2D.drawRoundedRect(graphics, x - 2.0F, y - 2.0F, w + 4.0F, NAV_H + 4.0F, 11.0F, c(MagneticTheme.withAlpha(this.accent, hov ? 70 : 40)));
		}
		if (style != 2) {
			Render2D.pushGlassOpacity(this.ca);
			Render2D.drawFrostedGlassPanel(graphics, x, y, w, NAV_H, 9.0F, fill, border, false);
			Render2D.popGlassOpacity();
		} else {
			Render2D.drawRoundedPanel(graphics, x, y, w, NAV_H, 9.0F, c(fill), c(border));
		}
		float tw = bold.getWidth(label, 8.6F);
		bold.drawString(graphics, label, x + (w - tw) * 0.5F, y + (NAV_H - 8.6F) * 0.5F - 0.5F, 8.6F, c(text));
		if (action != null) {
			zone(x, y, w, NAV_H, action);
		}
	}

	private void renderPage(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
							int page, float offsetX, float alpha, boolean isInteractive) {
		this.ca = alpha;
		this.interactive = isInteractive;
		graphics.pose().pushMatrix();
		graphics.pose().translate(offsetX, 0.0F);
		String kicker;
		String title;
		String sub;
		switch (page) {
			case 0 -> { kicker = Text.P1_KICKER; title = Text.P1_TITLE; sub = Text.P1_SUB; }
			case 1 -> { kicker = Text.P2_KICKER; title = Text.P2_TITLE; sub = Text.P2_SUB; }
			case 2 -> { kicker = Text.P3_KICKER; title = Text.P3_TITLE; sub = Text.P3_SUB; }
			default -> { kicker = Text.P4_KICKER; title = Text.P4_TITLE; sub = Text.P4_SUB; }
		}
		regular.drawString(graphics, kicker, PAD, 24.0F, 7.2F, c(MagneticTheme.withAlpha(this.accent, 230)));
		bold.drawString(graphics, title, PAD, 37.0F, 15.0F, c(MagneticTheme.TEXT_PRIMARY));
		regular.drawString(graphics, sub, PAD, 58.0F, 8.0F, c(MagneticTheme.TEXT_SECONDARY));
		switch (page) {
			case 0 -> renderColorPage(graphics, regular, bold);
			case 1 -> renderHandGlowPage(graphics, regular, bold);
			case 2 -> renderHudPage(graphics, regular, bold);
			default -> renderBlurCrosshairPage(graphics, regular, bold);
		}
		graphics.pose().popMatrix();
		if (!isInteractive) {
			return;
		}
		// Zones/sliders were registered in page-local space; shift them by the slide offset
		if (offsetX != 0.0F) {
			for (int i = 0; i < this.zones.size(); i++) {
				Zone z = this.zones.get(i);
				this.zones.set(i, new Zone(z.x + offsetX, z.y, z.w, z.h, z.action, z.right));
			}
		}
	}

	// ───────────────────────── Page 1: accent colour ─────────────────────────

	private void renderColorPage(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold) {
		float x = PAD;
		float y = CONTENT_Y;
		float leftW = 272.0F;

		// Current accent card
		Render2D.drawRoundedPanel(graphics, x, y, leftW, 52.0F, 11.0F, c(0x66090A0F), c(0x18FFFFFF));
		Render2D.drawCircleFilled(graphics, x + 26.0F, y + 26.0F, 19.0F, c(MagneticTheme.withAlpha(this.accent, 50)));
		Render2D.drawCircleFilled(graphics, x + 26.0F, y + 26.0F, 14.0F, c(this.accent));
		regular.drawString(graphics, Text.P1_CURRENT, x + 50.0F, y + 13.0F, 7.2F, c(MagneticTheme.TEXT_MUTED));
		String hex = String.format(Locale.ROOT, "#%06X", this.accent & 0xFFFFFF);
		bold.drawString(graphics, hex, x + 50.0F, y + 26.0F, 11.0F, c(MagneticTheme.TEXT_PRIMARY));

		// "Customize your own color" expander
		float by = y + 60.0F;
		boolean hovBtn = hov(x, by, leftW, 28.0F);
		Render2D.drawRoundedPanel(graphics, x, by, leftW, 28.0F, 9.0F,
			c(this.customOpen ? MagneticTheme.withAlpha(this.accent, 40) : (hovBtn ? 0xA0161820 : 0x780C0D12)),
			c(this.customOpen ? MagneticTheme.withAlpha(this.accent, 170) : (hovBtn ? 0x40FFFFFF : 0x1CFFFFFF)));
		bold.drawString(graphics, Text.P1_CUSTOMIZE, x + 12.0F, by + 10.0F, 8.4F, c(MagneticTheme.TEXT_PRIMARY));
		drawChevron(graphics, x + leftW - 16.0F, by + 14.0F, this.customExpand.get(), c(MagneticTheme.TEXT_SECONDARY));
		zone(x, by, leftW, 28.0F, () -> {
			this.customOpen = !this.customOpen;
			this.customExpand.setTarget(this.customOpen ? 1.0F : 0.0F);
		});

		// Animated custom picker (height + opacity)
		float expand = this.customExpand.get();
		float fullH = 132.0F;
		float panelH = fullH * MotionEngine.easeHyprland(expand);
		if (panelH > 1.0F) {
			float py = by + 34.0F;
			float saveCa = this.ca;
			boolean saveInteractive = this.interactive;
			this.ca = saveCa * Mth.clamp(expand * 1.4F - 0.2F, 0.0F, 1.0F);
			this.interactive = saveInteractive && expand > 0.95F;
			Render2D.pushScissor(graphics, x - 2.0F, py - 2.0F, leftW + 4.0F, panelH + 4.0F);
			Render2D.drawRoundedPanel(graphics, x, py, leftW, fullH, 11.0F, c(0x66090A0F), c(0x18FFFFFF));
			float sx = x + 12.0F;
			float sw = leftW - 24.0F;
			drawHsvSlider(graphics, regular, bold, 0, sx, py + 10.0F, sw, Text.P1_HUE, Math.round(this.hue * 360.0F) + "°", this.hue,
				v -> { this.hue = v; applyHsv(); });
			drawHsvSlider(graphics, regular, bold, 1, sx, py + 42.0F, sw, Text.P1_SATURATION, Math.round(this.sat * 100.0F) + "%", this.sat,
				v -> { this.sat = v; applyHsv(); });
			drawHsvSlider(graphics, regular, bold, 2, sx, py + 74.0F, sw, Text.P1_BRIGHTNESS, Math.round(this.bri * 100.0F) + "%", this.bri,
				v -> { this.bri = Math.max(0.05F, v); applyHsv(); });
			regular.drawString(graphics, Text.P1_HEX, sx, py + 112.0F, 7.2F, c(MagneticTheme.TEXT_MUTED));
			bold.drawString(graphics, hex, sx + 26.0F, py + 110.5F, 9.0F, c(MagneticTheme.TEXT_PRIMARY));
			Render2D.drawRoundedPanel(graphics, sx + sw - 46.0F, py + 106.0F, 46.0F, 16.0F, 8.0F, c(this.accent), c(0x30FFFFFF));
			Render2D.popScissor(graphics);
			this.ca = saveCa;
			this.interactive = saveInteractive;
		}

		// Preset grid (right)
		float rx = x + leftW + 20.0F;
		float rw = CONTENT_W - leftW - 20.0F;
		regular.drawString(graphics, Text.P1_PRESETS, rx, y, 7.2F, c(MagneticTheme.TEXT_MUTED));
		int cols = 2;
		float gap = 7.0F;
		float tileW = (rw - gap) / cols;
		float tileH = 29.0F;
		float gy = y + 13.0F;
		for (int i = 0; i < COLOR_CHOICES.size(); i++) {
			ColorChoice cc = COLOR_CHOICES.get(i);
			float tx = rx + (i % cols) * (tileW + gap);
			float ty = gy + (i / cols) * (tileH + 6.0F);
			boolean selected = (cc.argb() & 0xFFFFFF) == (this.accent & 0xFFFFFF);
			boolean h = hov(tx, ty, tileW, tileH);
			int fill = selected ? MagneticTheme.withAlpha(cc.argb(), 36) : (h ? 0xA0161820 : 0x700C0D12);
			int border = selected ? MagneticTheme.withAlpha(cc.argb(), 200) : (h ? 0x40FFFFFF : 0x16FFFFFF);
			Render2D.drawRoundedPanel(graphics, tx, ty, tileW, tileH, tileH * 0.5F, c(fill), c(border));
			Render2D.drawCircleFilled(graphics, tx + 15.0F, ty + tileH * 0.5F, 7.5F, c(MagneticTheme.withAlpha(cc.argb(), 60)));
			Render2D.drawCircleFilled(graphics, tx + 15.0F, ty + tileH * 0.5F, 5.5F, c(cc.argb()));
			bold.drawString(graphics, cc.name(), tx + 28.0F, ty + (tileH - 8.2F) * 0.5F - 0.5F, 8.2F,
				c(selected ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY));
			if (selected) {
				drawCheck(graphics, tx + tileW - 16.0F, ty + tileH * 0.5F, c(cc.argb()));
			}
			zone(tx, ty, tileW, tileH, () -> applyPreset(cc));
		}
	}

	private void drawHsvSlider(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold, int kind,
							   float x, float y, float w, String label, String value, float t, Consumer<Float> setter) {
		regular.drawString(graphics, label, x, y, 7.2F, c(MagneticTheme.TEXT_SECONDARY));
		float vw = bold.getWidth(value, 7.6F);
		bold.drawString(graphics, value, x + w - vw, y - 0.3F, 7.6F, c(MagneticTheme.TEXT_PRIMARY));
		float ty = y + 12.0F;
		float th = 8.0F;
		Render2D.drawRoundedRect(graphics, x, ty, w, th, th * 0.5F, c(0xFF101116));
		float ix = x + 1.0F;
		float iw = w - 2.0F;
		switch (kind) {
			case 0 -> {
				for (int i = 0; i < 6; i++) {
					float sx = ix + iw * i / 6.0F;
					Render2D.fillGradientHorizontal(graphics, sx, ty + 1.0F, iw / 6.0F + 0.3F, th - 2.0F,
						c(hsvToArgb(i / 6.0F, 1.0F, 1.0F)), c(hsvToArgb((i + 1) / 6.0F, 1.0F, 1.0F)));
				}
			}
			case 1 -> Render2D.fillGradientHorizontal(graphics, ix, ty + 1.0F, iw, th - 2.0F,
				c(hsvToArgb(this.hue, 0.0F, this.bri)), c(hsvToArgb(this.hue, 1.0F, this.bri)));
			default -> Render2D.fillGradientHorizontal(graphics, ix, ty + 1.0F, iw, th - 2.0F,
				c(0xFF000000), c(hsvToArgb(this.hue, this.sat, 1.0F)));
		}
		float kx = x + Mth.clamp(t, 0.0F, 1.0F) * w;
		Render2D.drawCircleFilled(graphics, kx, ty + th * 0.5F, 6.0F, c(0x66000000));
		Render2D.drawCircleFilled(graphics, kx, ty + th * 0.5F, 5.0F, c(0xFFF4F4F5));
		Render2D.drawCircleFilled(graphics, kx, ty + th * 0.5F, 3.2F, c(this.accent));
		slider(x, ty - 4.0F, w, th + 8.0F, setter);
	}

	// ───────────────────────── Page 2: Hand Glow ─────────────────────────

	private void renderHandGlowPage(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold) {
		var cfg = MagneticModules.config();
		boolean vulkan = OptimizationCompat.isVulkanModActive();
		boolean enabled = MagneticModules.isEnabled(ModuleId.HAND_GLOW) && !vulkan;
		float x = PAD;
		float y = CONTENT_Y;
		float leftW = 260.0F;

		// Left: toggle, impact pill, description
		Render2D.drawRoundedPanel(graphics, x, y, leftW, 40.0F, 11.0F, c(0x66090A0F), c(0x18FFFFFF));
		bold.drawString(graphics, Text.P2_ENABLE, x + 12.0F, y + 15.5F, 9.0F, c(vulkan ? MagneticTheme.TEXT_MUTED : MagneticTheme.TEXT_PRIMARY));
		drawToggle(graphics, "handglow", x + leftW - 46.0F, y + 11.0F, enabled, !vulkan,
			() -> MagneticModules.setEnabled(ModuleId.HAND_GLOW, !MagneticModules.isEnabled(ModuleId.HAND_GLOW)));
		if (vulkan) {
			impactPill(graphics, regular, x, y + 48.0F, Text.P2_VULKAN, 0xFFEF4444, true);
		} else {
			boolean heavy = cfg.handGlowThickness > 1.5F || cfg.handGlowSmokeDensity > 1.5F;
			impactPill(graphics, regular, x, y + 48.0F, heavy ? Text.P2_IMPACT_MEDIUM : Text.P2_IMPACT_LOW,
				heavy ? 0xFFF59E0B : 0xFF22C55E, false);
		}
		drawWrapped(graphics, regular, Text.P2_DESC, x + 2.0F, y + 78.0F, leftW - 4.0F, 8.0F, 12.0F, MagneticTheme.TEXT_SECONDARY);

		// Right: customization + preview
		float rx = x + leftW + 20.0F;
		float rw = CONTENT_W - leftW - 20.0F;
		float saveCa = this.ca;
		boolean saveInteractive = this.interactive;
		if (vulkan) {
			this.ca = saveCa * 0.4F;
			this.interactive = false;
		}
		Render2D.drawRoundedPanel(graphics, rx, y, rw, 118.0F, 11.0F, c(0x66090A0F), c(0x18FFFFFF));
		regular.drawString(graphics, Text.P2_CUSTOMIZE, rx + 12.0F, y + 9.0F, 7.2F, c(MagneticTheme.TEXT_MUTED));
		float sx = rx + 12.0F;
		float sw = rw - 24.0F;
		valueSlider(graphics, regular, bold, sx, y + 22.0F, sw, Text.P2_INTENSITY, cfg.handGlowIntensity, 0.0F, 3.0F, "%.2f×",
			v -> cfg.handGlowIntensity = v);
		valueSlider(graphics, regular, bold, sx, y + 52.0F, sw, Text.P2_THICKNESS, cfg.handGlowThickness, 0.25F, 3.0F, "%.2f×",
			v -> cfg.handGlowThickness = v);
		valueSlider(graphics, regular, bold, sx, y + 82.0F, sw, Text.P2_SMOKE, cfg.handGlowSmokeDensity, 0.0F, 3.0F, "%.2f×",
			v -> cfg.handGlowSmokeDensity = v);

		float ty = y + 124.0F;
		Render2D.drawRoundedPanel(graphics, rx, ty, rw, 26.0F, 9.0F, c(0x66090A0F), c(0x18FFFFFF));
		regular.drawString(graphics, Text.P2_SYNC, rx + 12.0F, ty + 9.5F, 7.8F, c(MagneticTheme.TEXT_PRIMARY));
		if (!cfg.handGlowSyncAccent) {
			float swx = rx + 128.0F;
			for (int i = 0; i < 6; i++) {
				int col = SMALL_PALETTE[i + 4];
				boolean sel = (cfg.handGlowColor & 0xFFFFFF) == (col & 0xFFFFFF);
				float cx = swx + i * 15.0F;
				if (sel) Render2D.drawCircleFilled(graphics, cx, ty + 13.0F, 6.5F, c(0xCCFFFFFF));
				Render2D.drawCircleFilled(graphics, cx, ty + 13.0F, 5.0F, c(col));
				final int pick = col;
				zone(cx - 6.0F, ty + 6.0F, 12.0F, 14.0F, () -> { cfg.handGlowColor = pick; MagneticModules.save(); });
			}
		}
		drawToggle(graphics, "handglow_sync", rx + rw - 44.0F, ty + 5.0F, cfg.handGlowSyncAccent, true,
			() -> { cfg.handGlowSyncAccent = !cfg.handGlowSyncAccent; MagneticModules.save(); });

		// Live (stylised) preview
		float py = ty + 32.0F;
		float ph = CONTENT_Y + CONTENT_H - py;
		drawHandGlowPreview(graphics, regular, rx, py, rw, ph, enabled || vulkan);
		this.ca = saveCa;
		this.interactive = saveInteractive;
	}

	private void drawHandGlowPreview(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, float x, float y, float w, float h, boolean on) {
		var cfg = MagneticModules.config();
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 11.0F, c(0xA006070B), c(0x18FFFFFF));
		Render2D.fillGradientVertical(graphics, x + 1.0F, y + 1.0F, w - 2.0F, h - 2.0F, c(0x18334155), c(0x00000000));
		regular.drawString(graphics, Text.P2_PREVIEW, x + 10.0F, y + 7.0F, 7.0F, c(MagneticTheme.TEXT_MUTED));
		int glow = cfg.handGlowSyncAccent ? this.accent : (0xFF000000 | cfg.handGlowColor);
		float time = (System.nanoTime() % 100_000_000_000L) / 1_000_000_000.0F;
		float sway = Mth.sin(time * 1.6F) * 3.0F;

		Render2D.pushScissor(graphics, x + 1.0F, y + 1.0F, w - 2.0F, h - 2.0F);
		graphics.pose().pushMatrix();
		float px = x + w * 0.62F + sway;
		float py = y + h + 6.0F;
		graphics.pose().translate(px, py);
		graphics.pose().rotate(-0.55F);
		float armW = 26.0F;
		float armH = h * 0.95F;
		float fistW = 36.0F;
		float fistH = 30.0F;
		if (on && MagneticModules.isEnabled(ModuleId.HAND_GLOW)) {
			float inten = Mth.clamp(cfg.handGlowIntensity, 0.0F, 3.0F);
			float thick = Mth.clamp(cfg.handGlowThickness, 0.25F, 3.0F);
			for (int i = 5; i >= 1; i--) {
				float g = i * 1.7F * thick;
				int a = Mth.clamp(Math.round(34.0F * inten / i), 0, 160);
				int col = c(MagneticTheme.withAlpha(glow, a));
				Render2D.drawRoundedRect(graphics, -armW * 0.5F - g, -armH - g, armW + g * 2.0F, armH + g * 2.0F, 10.0F + g, col);
				Render2D.drawRoundedRect(graphics, -fistW * 0.5F - g, -armH - fistH * 0.8F - g, fistW + g * 2.0F, fistH + g * 2.0F, 10.0F + g, col);
			}
		}
		Render2D.drawRoundedRect(graphics, -armW * 0.5F, -armH, armW, armH, 10.0F, c(0xFF23242C));
		Render2D.drawRoundedRect(graphics, -fistW * 0.5F, -armH - fistH * 0.8F, fistW, fistH, 10.0F, c(0xFF2C2D36));
		Render2D.fillGradientHorizontal(graphics, -fistW * 0.5F + 3.0F, -armH - fistH * 0.8F + 3.0F, fistW * 0.4F, fistH - 6.0F,
			c(0x22FFFFFF), 0x00FFFFFF);
		graphics.pose().popMatrix();

		// Motion smoke puffs drifting up and away
		if (on && MagneticModules.isEnabled(ModuleId.HAND_GLOW) && cfg.handGlowSmokeDensity > 0.01F) {
			int puffs = Math.round(3 + 5 * Mth.clamp(cfg.handGlowSmokeDensity / 3.0F, 0.0F, 1.0F));
			for (int i = 0; i < puffs; i++) {
				float life = ((time * 0.45F + i / (float) puffs) % 1.0F);
				float sx = x + w * 0.5F - life * w * 0.32F + Mth.sin(time * 2.0F + i) * 4.0F;
				float sy = y + h * 0.42F - life * h * 0.34F;
				float r = 4.0F + life * 11.0F;
				int a = Math.round(70.0F * (1.0F - life) * Mth.clamp(cfg.handGlowSmokeDensity, 0.0F, 1.5F));
				Render2D.drawCircleFilled(graphics, sx, sy, r, c(MagneticTheme.withAlpha(glow, Mth.clamp(a, 0, 255))));
			}
		}
		Render2D.popScissor(graphics);
	}

	// ───────────────────────── Page 3: HUD modules ─────────────────────────

	private void renderHudPage(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold) {
		float x = PAD;
		float y = CONTENT_Y;
		float bw = 150.0F;
		float bx = x + CONTENT_W - bw;
		boolean hb = hov(bx, y - 2.0F, bw, 24.0F);
		Render2D.drawRoundedRect(graphics, bx - 1.5F, y - 3.5F, bw + 3.0F, 27.0F, 10.0F, c(MagneticTheme.withAlpha(this.accent, hb ? 70 : 36)));
		Render2D.drawRoundedPanel(graphics, bx, y - 2.0F, bw, 24.0F, 9.0F, c(MagneticTheme.withAlpha(this.accent, hb ? 245 : 215)), c(0x30FFFFFF));
		float tw = bold.getWidth(Text.P3_RECOMMENDED, 8.2F);
		bold.drawString(graphics, Text.P3_RECOMMENDED, bx + (bw - tw) * 0.5F, y + 5.5F, 8.2F, c(MagneticTheme.contrastTextOn(this.accent)));
		zone(bx, y - 2.0F, bw, 24.0F, () -> {
			for (HudChoice h : HUD_CHOICES) {
				if (h.recommended()) MagneticModules.state(h.id()).enabled = true;
			}
			MagneticModules.save();
		});
		int on = 0;
		for (HudChoice h : HUD_CHOICES) if (MagneticModules.isEnabled(h.id())) on++;
		regular.drawString(graphics, on + " / " + HUD_CHOICES.size() + " enabled", x, y + 5.0F, 7.6F, c(MagneticTheme.TEXT_MUTED));

		int cols = 3;
		float gap = 7.0F;
		float tileW = (CONTENT_W - gap * (cols - 1)) / cols;
		float tileH = 42.0F;
		float gy = y + 30.0F;
		for (int i = 0; i < HUD_CHOICES.size(); i++) {
			HudChoice h = HUD_CHOICES.get(i);
			float tx = x + (i % cols) * (tileW + gap);
			float ty = gy + (i / cols) * (tileH + gap);
			boolean enabled = MagneticModules.isEnabled(h.id());
			boolean hv = hov(tx, ty, tileW, tileH);
			int fill = enabled ? MagneticTheme.withAlpha(this.accent, 26) : (hv ? 0xA0161820 : 0x700C0D12);
			int border = enabled ? MagneticTheme.withAlpha(this.accent, hv ? 190 : 120) : (hv ? 0x40FFFFFF : 0x16FFFFFF);
			Render2D.drawRoundedPanel(graphics, tx, ty, tileW, tileH, 10.0F, c(fill), c(border));
			bold.drawString(graphics, h.title(), tx + 11.0F, ty + 9.5F, 8.6F, c(MagneticTheme.TEXT_PRIMARY));
			regular.drawString(graphics, clip(regular, h.desc(), 7.0F, tileW - 60.0F), tx + 11.0F, ty + 23.5F, 7.0F, c(MagneticTheme.TEXT_SECONDARY));
			if (h.recommended()) {
				Render2D.drawCircleFilled(graphics, tx + tileW - 52.0F, ty + 13.5F, 2.0F, c(MagneticTheme.withAlpha(this.accent, 200)));
			}
			drawToggle(graphics, "hud_" + h.id().name(), tx + tileW - 42.0F, ty + (tileH - 16.0F) * 0.5F, enabled, true, null);
			zone(tx, ty, tileW, tileH, () -> MagneticModules.setEnabled(h.id(), !MagneticModules.isEnabled(h.id())));
		}
	}

	// ───────────────────────── Page 4: HUD blur + crosshair ─────────────────────────

	private void renderBlurCrosshairPage(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold) {
		var cfg = MagneticModules.config();
		float x = PAD;
		float y = CONTENT_Y;
		float leftW = 236.0F;

		// Left: HUD blur
		Render2D.drawRoundedPanel(graphics, x, y, leftW, 40.0F, 11.0F, c(0x66090A0F), c(0x18FFFFFF));
		bold.drawString(graphics, clip(bold, Text.P4_BLUR, 8.6F, leftW - 66.0F), x + 12.0F, y + 15.5F, 8.6F, c(MagneticTheme.TEXT_PRIMARY));
		drawToggle(graphics, "hud_blur", x + leftW - 46.0F, y + 11.0F, cfg.hudRealTimeBlur, true,
			() -> { cfg.hudRealTimeBlur = !cfg.hudRealTimeBlur; MagneticModules.save(); });
		impactPill(graphics, regular, x, y + 48.0F, Text.P4_IMPACT, 0xFFF59E0B, false);
		float textEnd = drawWrapped(graphics, regular, Text.P4_BLUR_DESC, x + 2.0F, y + 78.0F, leftW - 4.0F, 8.0F, 12.0F, MagneticTheme.TEXT_SECONDARY);

		// Sample widget showing the effect
		float sy = Math.max(textEnd + 10.0F, y + 150.0F);
		regular.drawString(graphics, Text.P4_SAMPLE, x + 2.0F, sy, 7.0F, c(MagneticTheme.TEXT_MUTED));
		float wy = sy + 12.0F;
		Render2D.fillGradientHorizontal(graphics, x, wy, leftW, 34.0F, c(0x6038BDF8), c(0x60A855F7));
		float pw = 120.0F;
		float pxw = x + (leftW - pw) * 0.5F;
		if (cfg.hudRealTimeBlur) {
			Render2D.pushGlassOpacity(this.ca);
			Render2D.drawFrostedGlassPanel(graphics, pxw, wy + 6.0F, pw, 22.0F, 9.0F, 0x8608090D, 0x1FFFFFFF, false);
			Render2D.popGlassOpacity();
		} else {
			Render2D.drawRoundedPanel(graphics, pxw, wy + 6.0F, pw, 22.0F, 9.0F, c(0xB208090E), c(0x1FFFFFFF));
		}
		regular.drawString(graphics, "CPS", pxw + 9.0F, wy + 14.0F, 6.6F, c(0xFF8B8B96));
		bold.drawString(graphics, "12 · 8", pxw + pw - 9.0F - bold.getWidth("12 · 8", 8.2F), wy + 13.0F, 8.2F, c(MagneticTheme.TEXT_PRIMARY));

		// Vertical 1 px separator
		float sepX = x + leftW + 16.0F;
		Render2D.fillGradientVertical(graphics, sepX, y - 4.0F, 1.0F, CONTENT_H * 0.5F + 4.0F, 0x00FFFFFF, c(0x24FFFFFF));
		Render2D.fillGradientVertical(graphics, sepX, y + CONTENT_H * 0.5F, 1.0F, CONTENT_H * 0.5F, c(0x24FFFFFF), 0x00FFFFFF);

		// Right: custom crosshair
		float rx = sepX + 17.0F;
		float rw = x + CONTENT_W - rx;
		boolean chOn = MagneticModules.isEnabled(ModuleId.CUSTOM_CROSSHAIR);
		bold.drawString(graphics, Text.P4_CROSSHAIR, rx, y + 5.0F, 9.0F, c(MagneticTheme.TEXT_PRIMARY));
		drawToggle(graphics, "crosshair", rx + rw - 34.0F, y + 1.0F, chOn, true,
			() -> MagneticModules.setEnabled(ModuleId.CUSTOM_CROSSHAIR, !MagneticModules.isEnabled(ModuleId.CUSTOM_CROSSHAIR)));

		int mid = MagneticModules.CROSSHAIR_GRID_SIZE / 2;
		float cy = y + 24.0F;
		float chipX = rx;
		chipX += chip(graphics, regular, chipX, cy, Text.P4_DYNAMIC, cfg.crosshairDynamicSpread,
			() -> { cfg.crosshairDynamicSpread = !cfg.crosshairDynamicSpread; MagneticModules.save(); }) + 6.0F;
		chipX += chip(graphics, regular, chipX, cy, Text.P4_OUTLINE, cfg.crosshairOutline,
			() -> { cfg.crosshairOutline = !cfg.crosshairOutline; MagneticModules.save(); }) + 6.0F;
		boolean dot = MagneticModules.getCrosshairPixel(mid, mid);
		chip(graphics, regular, chipX, cy, Text.P4_DOT, dot,
			() -> { MagneticModules.setCrosshairPixel(mid, mid, !MagneticModules.getCrosshairPixel(mid, mid)); MagneticModules.save(); });

		// Pixel grid (reuses the shared 15×15 crosshair model from MagneticModules)
		int n = MagneticModules.CROSSHAIR_GRID_SIZE;
		float cell = 8.4F;
		float gx = rx + 2.0F;
		float gy = y + 52.0F;
		float gridPx = n * cell;
		int chColor = 0xFF000000 | (cfg.crosshairColor & 0xFFFFFF);
		Render2D.drawRoundedPanel(graphics, gx - 3.0F, gy - 3.0F, gridPx + 6.0F, gridPx + 6.0F, 6.0F, c(0xCC06070B), c(0x1CFFFFFF));
		for (int py = 0; py < n; py++) {
			for (int px = 0; px < n; px++) {
				float x0 = gx + px * cell;
				float y0 = gy + py * cell;
				boolean active = MagneticModules.getCrosshairPixel(px, py);
				boolean center = px == mid && py == mid;
				boolean hc = hov(x0, y0, cell, cell);
				int fill = active ? chColor : (hc ? 0x38FFFFFF : (center ? 0x1AFFFFFF : 0x0CFFFFFF));
				Render2D.drawRoundedRect(graphics, x0 + 0.5F, y0 + 0.5F, cell - 1.0F, cell - 1.0F, 1.0F, c(fill));
			}
		}
		if (this.interactive) {
			this.gridX = gx;
			this.gridY = gy;
			this.gridCell = cell;
		}
		regular.drawString(graphics, Text.P4_DRAW_HINT, gx, gy + gridPx + 7.0F, 6.8F, c(MagneticTheme.TEXT_MUTED));

		// Preview + actions
		float sideX = gx + gridPx + 14.0F;
		float sideW = rx + rw - sideX;
		Render2D.drawRoundedPanel(graphics, sideX, gy - 3.0F, sideW, 70.0F, 9.0F, c(0x9906070B), c(0x1CFFFFFF));
		Render2D.fillGradientVertical(graphics, sideX + 1.0F, gy - 2.0F, sideW - 2.0F, 68.0F, c(0x3038BDF8), c(0x1022C55E));
		regular.drawString(graphics, Text.P4_PREVIEW, sideX + 8.0F, gy + 3.0F, 6.8F, c(MagneticTheme.TEXT_MUTED));
		float prevCx = sideX + sideW * 0.5F;
		float prevCy = gy + 38.0F;
		float ps = Mth.clamp(cfg.crosshairPixelScale, 0.75F, 2.5F) * 1.2F;
		for (int py = 0; py < n; py++) {
			for (int px = 0; px < n; px++) {
				if (!MagneticModules.getCrosshairPixel(px, py)) continue;
				float rx0 = prevCx + (px - mid - 0.5F) * ps;
				float ry0 = prevCy + (py - mid - 0.5F) * ps;
				if (cfg.crosshairOutline) {
					Render2D.drawRoundedRect(graphics, rx0 - 0.6F, ry0 - 0.6F, ps + 1.2F, ps + 1.2F, 0.0F, c(0xC0000000));
				}
			}
		}
		for (int py = 0; py < n; py++) {
			for (int px = 0; px < n; px++) {
				if (!MagneticModules.getCrosshairPixel(px, py)) continue;
				Render2D.drawRoundedRect(graphics, prevCx + (px - mid - 0.5F) * ps, prevCy + (py - mid - 0.5F) * ps, ps, ps, 0.0F, c(chColor));
			}
		}
		float bh = 22.0F;
		smallButton(graphics, regular, sideX, gy + 74.0F, sideW, bh, Text.P4_CLEAR,
			() -> { MagneticModules.clearCrosshairPixels(); MagneticModules.save(); });
		smallButton(graphics, regular, sideX, gy + 100.0F, sideW, bh, Text.P4_DEFAULT,
			() -> { MagneticModules.resetCrosshairPixels(); MagneticModules.save(); });

		// Colour bar
		float cby = gy + gridPx + 22.0F;
		regular.drawString(graphics, Text.P4_COLOR, rx, cby + 4.5F, 7.2F, c(MagneticTheme.TEXT_SECONDARY));
		float swx = rx + 36.0F;
		float swStep = Math.min(20.0F, (rx + rw - swx) / SMALL_PALETTE.length);
		for (int i = 0; i < SMALL_PALETTE.length; i++) {
			int col = SMALL_PALETTE[i];
			float cx = swx + i * swStep + swStep * 0.5F;
			boolean sel = (cfg.crosshairColor & 0xFFFFFF) == (col & 0xFFFFFF);
			boolean hs = hov(cx - 8.0F, cby, 16.0F, 16.0F);
			if (sel || hs) {
				Render2D.drawCircleFilled(graphics, cx, cby + 8.0F, 8.0F, c(sel ? 0xE0FFFFFF : 0x50FFFFFF));
			}
			Render2D.drawCircleFilled(graphics, cx, cby + 8.0F, 6.2F, c(col));
			final int pick = col;
			zone(cx - 8.0F, cby, 16.0F, 16.0F, () -> { cfg.crosshairColor = pick; MagneticModules.save(); });
		}
	}

	// ───────────────────────── Widgets ─────────────────────────

	private void drawToggle(GuiGraphicsExtractor graphics, String key, float x, float y, boolean on, boolean enabled, @Nullable Runnable action) {
		MotionEngine.ToggleMotion tm = this.toggleAnims.computeIfAbsent(key, k -> new MotionEngine.ToggleMotion(on));
		tm.set(on);
		float w = 34.0F;
		float h = 18.0F;
		boolean hv = enabled && hov(x, y, w, h);
		float p = tm.progress();
		int trackOff = hv ? 0xB0181A22 : 0x99111218;
		int trackOn = MagneticTheme.withAlpha(this.accent, hv ? 230 : 200);
		int track = MagneticTheme.lerpArgb(trackOff, trackOn, p);
		int border = MagneticTheme.lerpArgb(hv ? 0x38FFFFFF : 0x1AFFFFFF, MagneticTheme.withAlpha(this.accent, 235), p);
		if (!enabled) {
			track = 0x66111218;
			border = 0x14FFFFFF;
		}
		Render2D.drawRoundedPanel(graphics, x, y, w, h, h * 0.5F, c(track), c(border));
		float knob = h - 4.0F;
		float kw = knob * tm.stretchFactor();
		float travel = w - 4.0F - knob;
		float kcx = x + 2.0F + knob * 0.5F + p * travel;
		float kx = Mth.clamp(kcx - kw * 0.5F, x + 2.0F, x + w - 2.0F - kw);
		int knobCol = !enabled ? 0xFF52525B : (p > 0.55F ? MagneticTheme.contrastTextOn(this.accent) : 0xFFF4F4F5);
		Render2D.drawRoundedRect(graphics, kx, y + 2.0F, kw, knob, knob * 0.5F, c(knobCol));
		if (enabled && action != null) {
			zone(x - 4.0F, y - 4.0F, w + 8.0F, h + 8.0F, action);
		}
	}

	private void impactPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, float x, float y, String text, int color, boolean lock) {
		float tw = regular.getWidth(text, 7.4F);
		float w = tw + (lock ? 34.0F : 26.0F);
		Render2D.drawRoundedPanel(graphics, x, y, w, 20.0F, 10.0F, c(MagneticTheme.withAlpha(color, 30)), c(MagneticTheme.withAlpha(color, 130)));
		if (lock) {
			// Small padlock glyph
			Render2D.drawRoundedOutline(graphics, x + 9.5F, y + 4.5F, 6.0F, 6.0F, 3.0F, 1.2F, c(color));
			Render2D.drawRoundedRect(graphics, x + 8.0F, y + 8.5F, 9.0F, 7.0F, 1.5F, c(color));
			regular.drawString(graphics, text, x + 24.0F, y + 6.5F, 7.4F, c(MagneticTheme.lerpArgb(color, 0xFFFFFFFF, 0.35F)));
		} else {
			Render2D.drawCircleFilled(graphics, x + 11.0F, y + 10.0F, 3.0F, c(color));
			regular.drawString(graphics, text, x + 19.0F, y + 6.5F, 7.4F, c(MagneticTheme.lerpArgb(color, 0xFFFFFFFF, 0.35F)));
		}
	}

	private float chip(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, float x, float y, String label, boolean on, Runnable action) {
		float w = regular.getWidth(label, 7.4F) + 22.0F;
		boolean hv = hov(x, y, w, 20.0F);
		Render2D.drawRoundedPanel(graphics, x, y, w, 20.0F, 10.0F,
			c(on ? MagneticTheme.withAlpha(this.accent, 44) : (hv ? 0xA0161820 : 0x700C0D12)),
			c(on ? MagneticTheme.withAlpha(this.accent, 180) : (hv ? 0x40FFFFFF : 0x1CFFFFFF)));
		Render2D.drawCircleFilled(graphics, x + 9.0F, y + 10.0F, 2.4F, c(on ? this.accent : 0x5571717A));
		regular.drawString(graphics, label, x + 15.0F, y + 6.5F, 7.4F, c(on ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY));
		zone(x, y, w, 20.0F, action);
		return w;
	}

	private void smallButton(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, float x, float y, float w, float h, String label, Runnable action) {
		boolean hv = hov(x, y, w, h);
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 8.0F, c(hv ? 0xA0161820 : 0x700C0D12), c(hv ? 0x40FFFFFF : 0x1CFFFFFF));
		float tw = regular.getWidth(label, 7.6F);
		regular.drawString(graphics, label, x + (w - tw) * 0.5F, y + (h - 7.6F) * 0.5F - 0.3F, 7.6F, c(MagneticTheme.TEXT_PRIMARY));
		zone(x, y, w, h, action);
	}

	private void valueSlider(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
							 float x, float y, float w, String label, float value, float min, float max, String fmt, Consumer<Float> setter) {
		regular.drawString(graphics, label, x, y, 7.4F, c(MagneticTheme.TEXT_SECONDARY));
		String v = String.format(Locale.ROOT, fmt, value);
		float vw = bold.getWidth(v, 7.6F);
		bold.drawString(graphics, v, x + w - vw, y - 0.3F, 7.6F, c(MagneticTheme.TEXT_PRIMARY));
		float ty = y + 13.0F;
		float t = Mth.clamp((value - min) / (max - min), 0.0F, 1.0F);
		Render2D.drawRoundedRect(graphics, x, ty, w, 4.0F, 2.0F, c(0x22FFFFFF));
		Render2D.drawRoundedRect(graphics, x - 1.0F, ty - 1.0F, Math.max(4.0F, w * t) + 2.0F, 6.0F, 3.0F, c(MagneticTheme.withAlpha(this.accent, 40)));
		Render2D.drawRoundedRect(graphics, x, ty, Math.max(4.0F, w * t), 4.0F, 2.0F, c(this.accent));
		float kx = x + w * t;
		Render2D.drawCircleFilled(graphics, kx, ty + 2.0F, 5.0F, c(0xFFF4F4F5));
		slider(x, ty - 6.0F, w, 16.0F, n -> {
			float raw = min + n * (max - min);
			setter.accept(Math.round(raw / 0.05F) * 0.05F);
		});
	}

	private float drawWrapped(GuiGraphicsExtractor graphics, SmoothFontRenderer font, String text, float x, float y, float maxW,
							  float size, float lineH, int color) {
		String[] words = text.split(" ");
		StringBuilder line = new StringBuilder();
		float cy = y;
		for (String w : words) {
			String candidate = line.isEmpty() ? w : line + " " + w;
			if (font.getWidth(candidate, size) > maxW && !line.isEmpty()) {
				font.drawString(graphics, line.toString(), x, cy, size, c(color));
				cy += lineH;
				line.setLength(0);
				line.append(w);
			} else {
				line.setLength(0);
				line.append(candidate);
			}
		}
		if (!line.isEmpty()) {
			font.drawString(graphics, line.toString(), x, cy, size, c(color));
			cy += lineH;
		}
		return cy;
	}

	private void drawChevron(GuiGraphicsExtractor graphics, float cx, float cy, float openT, int color) {
		float a = Mth.lerp(MotionEngine.easeHyprland(openT), 0.0F, (float) Math.PI);
		graphics.pose().pushMatrix();
		graphics.pose().translate(cx, cy);
		graphics.pose().rotate(a);
		Render2D.drawLine(graphics, -3.5F, -1.5F, 0.0F, 2.0F, 1.4F, color);
		Render2D.drawLine(graphics, 0.0F, 2.0F, 3.5F, -1.5F, 1.4F, color);
		graphics.pose().popMatrix();
	}

	private void drawCheck(GuiGraphicsExtractor graphics, float cx, float cy, int color) {
		Render2D.drawLine(graphics, cx - 4.0F, cy, cx - 1.0F, cy + 3.0F, 1.6F, color);
		Render2D.drawLine(graphics, cx - 1.0F, cy + 3.0F, cx + 4.5F, cy - 3.0F, 1.6F, color);
	}

	// ───────────────────────── Input ─────────────────────────

	private record Zone(float x, float y, float w, float h, Runnable action, boolean right) {
	}

	private record Slider(float x, float y, float w, float h, Consumer<Float> setter) {
	}

	private void zone(float x, float y, float w, float h, Runnable action) {
		if (this.interactive && this.ca > 0.05F) {
			this.zones.add(new Zone(x, y, w, h, action, false));
		}
	}

	private void slider(float x, float y, float w, float h, Consumer<Float> setter) {
		if (this.interactive && this.ca > 0.05F) {
			this.sliders.add(new Slider(x, y, w, h, setter));
		}
	}

	private int c(int argb) {
		return this.ca >= 0.999F ? argb : Render2D.multiplyAlpha(argb, Mth.clamp(this.ca, 0.0F, 1.0F));
	}

	private boolean hov(float x, float y, float w, float h) {
		return this.interactive && hit(this.lmx, this.lmy, x, y, w, h);
	}

	private static boolean hit(float mx, float my, float x, float y, float w, float h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	private float toLocalX(double mx) {
		return (float) ((mx - this.originX) / this.uiScale);
	}

	private float toLocalY(double my) {
		return (float) ((my - this.originY) / this.uiScale);
	}

	private boolean transitionDone() {
		return System.nanoTime() - this.stepChangeNs >= TRANSITION_NS * 6L / 10L;
	}

	private boolean paintCrosshairAt(float lx, float ly, boolean on) {
		if (this.step != 3 || this.gridCell <= 0.0F) {
			return false;
		}
		int gx = (int) Math.floor((lx - this.gridX) / this.gridCell);
		int gy = (int) Math.floor((ly - this.gridY) / this.gridCell);
		int n = MagneticModules.CROSSHAIR_GRID_SIZE;
		if (gx >= 0 && gx < n && gy >= 0 && gy < n) {
			MagneticModules.setCrosshairPixel(gx, gy, on);
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		float lx = toLocalX(event.x());
		float ly = toLocalY(event.y());
		boolean left = MagneticTheme.isLeftClick(event.button());
		boolean right = MagneticTheme.isRightClick(event.button());
		if (!transitionDone()) {
			return true;
		}
		if ((left || right) && this.step == 3 && paintCrosshairAt(lx, ly, left)) {
			this.crosshairPaintMode = left ? 1 : 2;
			return true;
		}
		if (left) {
			for (int i = this.sliders.size() - 1; i >= 0; i--) {
				Slider s = this.sliders.get(i);
				if (hit(lx, ly, s.x, s.y, s.w, s.h)) {
					this.dragSlider = s;
					s.setter.accept(Mth.clamp((lx - s.x) / s.w, 0.0F, 1.0F));
					return true;
				}
			}
			for (int i = this.zones.size() - 1; i >= 0; i--) {
				Zone z = this.zones.get(i);
				if (hit(lx, ly, z.x, z.y, z.w, z.h)) {
					z.action.run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		float lx = toLocalX(event.x());
		float ly = toLocalY(event.y());
		if (this.dragSlider != null) {
			Slider s = this.dragSlider;
			s.setter.accept(Mth.clamp((lx - s.x) / s.w, 0.0F, 1.0F));
			return true;
		}
		if (this.crosshairPaintMode != 0) {
			paintCrosshairAt(lx, ly, this.crosshairPaintMode == 1);
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		boolean had = this.dragSlider != null || this.crosshairPaintMode != 0;
		this.dragSlider = null;
		this.crosshairPaintMode = 0;
		if (had) {
			flushAccent(true);
			MagneticModules.save();
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.key();
		if (key == InputConstants.KEY_ESCAPE) {
			return true; // the wizard is closed only through Skip All / Finish
		}
		if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_RIGHT) {
			next();
			return true;
		}
		if (key == InputConstants.KEY_LEFT && this.step > 0) {
			goTo(this.step - 1);
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void removed() {
		flushAccent(true);
		super.removed();
	}

	private static String clip(SmoothFontRenderer font, String s, float size, float maxW) {
		if (font.getWidth(s, size) <= maxW) return s;
		String cur = s;
		while (cur.length() > 1 && font.getWidth(cur + "…", size) > maxW) {
			cur = cur.substring(0, cur.length() - 1);
		}
		return cur + "…";
	}
}
