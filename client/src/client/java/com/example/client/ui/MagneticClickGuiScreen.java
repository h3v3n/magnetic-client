package com.example.client.ui;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.MagneticKeybinds;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.hud.CustomImageManager;
import com.example.client.modules.hud.HudWidgetRenderer;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * In-game Magnetic Client ClickGUI (Right Shift) in Obsidian Minimalist style:
 * - Dark #0F1117 frosted shell + #161922 cards, 1px borders, Dual-Kawase real-time blur
 * - 180 ms Hyprland MotionEngine animations
 * - Spacious scrollable list of all 53 modules + full-height scrollable Gear Configurator
 */
public class MagneticClickGuiScreen extends Screen {
	public enum Tab {
		MODS("Modules", "Moduły"),
		HUD_EDITOR("HUD Editor", "Edytor HUD"),
		COSMETICS("Cosmetics", "Kosmetyki"),
		SETTINGS("Settings", "Ustawienia");

		private final String enLabel;
		private final String plLabel;

		Tab(String enLabel, String plLabel) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
		}

		public String label() {
			return MagneticI18n.tr(this.enLabel, this.plLabel);
		}
	}

	public enum ModSubCategory {
		ALL("All", "Wszystkie", null),
		HUD("HUD", "HUD", MagneticModules.Category.HUD),
		VISUAL("Visual", "Wizualne", MagneticModules.Category.VISUAL),
		PVP("PvP", "PvP", MagneticModules.Category.PVP),
		QOL("QoL", "QoL", MagneticModules.Category.QOL);

		private final String enLabel;
		private final String plLabel;
		public final MagneticModules.Category category;

		ModSubCategory(String enLabel, String plLabel, MagneticModules.Category category) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
			this.category = category;
		}

		public String label() {
			return MagneticI18n.tr(this.enLabel, this.plLabel);
		}
	}

	private record ClickZone(float x, float y, float w, float h, Runnable action) {
	}

	private static final int OBSIDIAN_SHELL = MagneticTheme.GLASS_TINT;
	private static final int OBSIDIAN_SIDEBAR = MagneticTheme.GLASS_TINT;
	private static final int OBSIDIAN_CARD = MagneticTheme.ITEM_BG;
	private static final int OBSIDIAN_CARD_HOVER = MagneticTheme.ITEM_BG_HOVER;
	private static final int OBSIDIAN_BORDER = MagneticTheme.GLASS_BORDER;
	private static final int[] COLOR_SWATCHES = {
		0xFF38BDF8, 0xFF4ADE80, 0xFFFACC15, 0xFFF97316, 0xFFFB7185, 0xFFC084FC, 0xFFF4F4F5
	};

	private final List<ClickZone> clickZones = new ArrayList<>();
	private final List<ClickZone> viewClickZones = new ArrayList<>();
	private final SingleLineTextField searchField = new SingleLineTextField("", 32);
	private boolean searchFocused = false;

	private final MotionEngine.TimedValue openAnim = new MotionEngine.TimedValue(0.0F);
	private final MotionEngine.TimedValue hudEditorCollapseAnim = new MotionEngine.TimedValue(1.0F);
	private final MotionEngine.DockPillTrack sidebarPill = new MotionEngine.DockPillTrack();
	private final MotionEngine.MomentumScroller scroller = new MotionEngine.MomentumScroller();
	private final MotionEngine.MomentumScroller configScroller = new MotionEngine.MomentumScroller();
	private final Map<MagneticModules.ModuleId, MotionEngine.ToggleMotion> toggleMotions = new EnumMap<>(MagneticModules.ModuleId.class);
	private final CosmeticsOverlay cosmeticsOverlay = new CosmeticsOverlay();

	private Tab activeTab = Tab.MODS;
	private ModSubCategory activeSub = ModSubCategory.ALL;
	private MagneticModules.ModuleId configModule = null;
	private boolean closing = false;
	private net.minecraft.client.gui.screens.@org.jspecify.annotations.Nullable Screen returnScreen = null;

	/** Screen to return to when the ClickGUI closes (e.g. the pause menu); {@code null} resumes the game. */
	public MagneticClickGuiScreen withReturnScreen(net.minecraft.client.gui.screens.@org.jspecify.annotations.Nullable Screen screen) {
		this.returnScreen = screen;
		return this;
	}

	private float panelX, panelY, panelW, panelH;
	private float viewX, viewY, viewW, viewH;

	// Scrollbar drag state
	private boolean draggingScrollbar = false;
	private float scrollbarTrackY = 0.0F;
	private float scrollbarTrackH = 1.0F;
	private float scrollbarMax = 0.0F;

	// Config view state
	private MagneticModules.SliderDef draggingSlider = null;
	private float draggingSliderX = 0.0F;
	private float draggingSliderW = 1.0F;
	private final Map<String, SingleLineTextField> configTextFields = new HashMap<>();
	private final Map<String, Consumer<String>> configTextCommitters = new HashMap<>();
	private String focusedTextKey = null;
	private float lastFrameDt = 0.016F;
	private final Map<MagneticModules.ToggleDef, MotionEngine.ToggleMotion> settingToggleMotions = new java.util.IdentityHashMap<>();
	private final Map<MagneticModules.SliderDef, Float> sliderVisualNorms = new java.util.IdentityHashMap<>();

	// Crosshair 15x15 pixel editor drag state (0=none, 1=paint, 2=erase)
	private int crosshairDragMode = 0;
	private float chGridX = 0.0F, chGridY = 0.0F, chCellSize = 11.0F;
	private Consumer<Integer> listeningKeySetter = null;
	private String listeningKeyLabel = null;

	// HUD Editor drag state
	private MagneticModules.ModuleId draggingHudId = null;
	private float dragOffsetX = 0.0F;
	private float dragOffsetY = 0.0F;
	/** Magnetic snap guidelines shown while dragging a HUD widget (screen centre, margins, other widgets' edges). */
	private record SnapGuide(boolean vertical, float pos, float from, float to, boolean screenLevel) {
	}

	private static final float SNAP_THRESHOLD = 5.0F;
	private final List<SnapGuide> snapGuides = new ArrayList<>();
	private MagneticModules.ModuleId selectedHudId = null;
	private final MotionEngine.DockPillTrack hudSelectTrack = new MotionEngine.DockPillTrack();
	private final MotionEngine.TimedValue hudSelectAlpha = new MotionEngine.TimedValue(0.0F);

	private MagneticModules.ModuleId initialConfigModule = null;

	public MagneticClickGuiScreen() {
		super(Component.literal("Magnetic ClickGUI"));
	}

	public MagneticClickGuiScreen(Tab initialTab, MagneticModules.ModuleId initialConfigModule) {
		super(Component.literal("Magnetic ClickGUI"));
		if (initialTab != null) {
			this.activeTab = initialTab;
		}
		this.initialConfigModule = initialConfigModule;
	}

	@Override
	protected void init() {
		super.init();
		Render2D.warmup();
		SmoothFontRenderer.warmup();
		MagneticModules.ensureLoaded();
		this.closing = false;
		closeConfigView();
		this.openAnim.snap(0.0F);
		this.openAnim.setTarget(1.0F);
		this.hudEditorCollapseAnim.snap(this.activeTab == Tab.HUD_EDITOR ? 0.0F : 1.0F);
		this.sidebarPill.reset();
		this.scroller.reset();
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			this.toggleMotions.put(id, new MotionEngine.ToggleMotion(MagneticModules.isEnabled(id)));
		}
		if (this.activeTab == Tab.COSMETICS) {
			this.cosmeticsOverlay.onOpen(null);
		}
		if (this.initialConfigModule != null && this.activeTab == Tab.MODS) {
			openConfigView(this.initialConfigModule);
			this.initialConfigModule = null;
		}
	}

	@Override
	public void removed() {
		commitAllConfigTexts();
		this.searchFocused = false;
		this.searchField.setFocused(false);
		this.cosmeticsOverlay.onClose();
		MagneticModules.save();
		super.removed();
	}

	@Override
	public void onClose() {
		if (!this.closing) {
			commitAllConfigTexts();
			this.closing = true;
			this.searchFocused = false;
			this.searchField.setFocused(false);
			closeConfigView();
			this.openAnim.setTarget(0.0F);
		}
	}

	private void openConfigView(MagneticModules.ModuleId id) {
		commitAllConfigTexts();
		this.configModule = id;
		this.draggingSlider = null;
		this.focusedTextKey = null;
		this.listeningKeySetter = null;
		this.listeningKeyLabel = null;
		this.configTextFields.clear();
		this.configTextCommitters.clear();
		this.configScroller.reset();
	}

	private void closeConfigView() {
		commitAllConfigTexts();
		this.configModule = null;
		this.draggingSlider = null;
		this.focusedTextKey = null;
		this.listeningKeySetter = null;
		this.listeningKeyLabel = null;
		this.configTextFields.clear();
		this.configTextCommitters.clear();
	}

	private void commitAllConfigTexts() {
		for (var e : this.configTextCommitters.entrySet()) {
			SingleLineTextField f = this.configTextFields.get(e.getKey());
			if (f != null) {
				e.getValue().accept(f.getText());
			}
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		float dt = MotionEngine.beginFrame();
		this.lastFrameDt = dt;
		Render2D.setCursorPos(mouseX, mouseY);
		float morph = this.openAnim.get();
		if (this.closing && morph <= 0.02F) {
			if (this.minecraft != null) {
				MagneticModules.save();
				com.example.client.compat.McCompat.setScreen(this.minecraft, this.returnScreen);
			}
			return;
		}

		this.clickZones.clear();
		this.viewClickZones.clear();
		int accent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());

		graphics.nextStratum();
		if (this.activeTab != Tab.HUD_EDITOR || this.hudEditorCollapseAnim.get() > 0.1F) {
			graphics.blurBeforeThisStratum();
			int bgAlpha = Math.round(morph * (this.activeTab == Tab.HUD_EDITOR ? 28.0F : 88.0F));
			graphics.fill(0, 0, this.width, this.height, (bgAlpha << 24) | 0x05060A);
			graphics.nextStratum();
		}

		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();

		if (this.activeTab == Tab.HUD_EDITOR) {
			renderHudEditorMode(graphics, regular, bold, mouseX, mouseY, accent);
		}

		float collapseT = this.hudEditorCollapseAnim.get();
		if (collapseT <= 0.03F) {
			return;
		}

		float combined = morph * collapseT;
		boolean compact = this.height < 410 || this.width < 680;
		this.panelW = Math.min(this.width - (compact ? 20.0F : 40.0F), 790.0F);
		this.panelH = Math.min(this.height - (compact ? 20.0F : 40.0F), 490.0F);
		this.panelX = (this.width - this.panelW) * 0.5F;
		this.panelY = (this.height - this.panelH) * 0.5F;

		float panelScale = Mth.lerp(combined, 0.95F, 1.0F);
		float slideY = (1.0F - combined) * 8.0F;
		float panelCx = this.width * 0.5F;
		float panelCy = this.height * 0.5F;
		graphics.pose().pushMatrix();
		graphics.pose().translate(panelCx, panelCy + slideY);
		graphics.pose().scale(panelScale, panelScale);
		graphics.pose().translate(-panelCx, -panelCy);

		// ── Exact Main-Menu / Singleplayer / Multiplayer Floating Frosted Glass Layout ──
		float railW = compact ? 124.0F : 138.0F;
		float gap = 8.0F;
		float topH = 44.0F;
		float mainX = this.panelX + railW + gap;
		float mainW = Math.max(240.0F, this.panelW - railW - gap);
		float bodyY = this.panelY + topH + gap;
		float bodyH = Math.max(140.0F, this.panelH - topH - gap);

		// ── Top-Left Floating Brand Card (44px, radius 9px — matches Singleplayer/Multiplayer top bar) ──
		Render2D.drawFrostedGlassPanel(graphics, this.panelX, this.panelY, railW, topH, 9.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		Render2D.drawBlackHoleLogo(graphics, this.panelX + 19.0F, this.panelY + 22.0F, 8.2F, accent, 1.0F);
		bold.drawString(graphics, "MAGNETIC", this.panelX + 33.0F, this.panelY + 11.5F, 10.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, MagneticModules.ModuleId.values().length + MagneticI18n.tr(" modules", " modułów"), this.panelX + 33.0F, this.panelY + 25.0F,
			7.2F, MagneticTheme.TEXT_SECONDARY);

		// ── Left Vertical Category Filter Card + Detached Glass Action Buttons (Singleplayer style) ──
		ModSubCategory[] subs = ModSubCategory.values();
		Tab[] tools = {Tab.HUD_EDITOR, Tab.COSMETICS, Tab.SETTINGS};
		float toolBtnH = 26.0F;
		float toolGap = 5.0F;
		float toolsTotalH = (tools.length + 1) * toolBtnH + tools.length * toolGap;
		float filterCardH = Math.max(110.0F, bodyH - toolsTotalH - gap);

		Render2D.drawFrostedGlassPanel(graphics, this.panelX, bodyY, railW, filterCardH, 12.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);

		float navY = bodyY + 8.0F;
		float navH = Math.min(26.0F, (filterCardH - 16.0F - (subs.length - 1) * 4.0F) / subs.length);
		float navGap = 4.0F;
		if (this.activeTab == Tab.MODS) {
			float actY = navY + this.activeSub.ordinal() * (navH + navGap);
			this.sidebarPill.setTarget(this.panelX + 7.0F, actY, railW - 14.0F, navH);
			float px = this.sidebarPill.x();
			float py = this.sidebarPill.y();
			float pw = this.sidebarPill.w();
			float ph = this.sidebarPill.h();
			Render2D.drawRoundedPanel(graphics, px, py, pw, ph, 7.0F,
				MagneticTheme.withAlpha(accent, 46), MagneticTheme.withAlpha(accent, 155));
			float indW = Math.max(14.0F, pw * 0.45F);
			Render2D.drawRoundedRect(graphics, px + (pw - indW) * 0.5F, py + ph - 2.5F, indW, 2.0F, 1.0F, accent);
		}

		for (int i = 0; i < subs.length; i++) {
			ModSubCategory sub = subs[i];
			float by = navY + i * (navH + navGap);
			boolean act = this.activeTab == Tab.MODS && this.activeSub == sub;
			boolean hov = hit(mouseX, mouseY, this.panelX + 7.0F, by, railW - 14.0F, navH);
			if (!act && hov) {
				Render2D.drawRoundedRect(graphics, this.panelX + 7.0F, by, railW - 14.0F, navH, 7.0F, 0x1EFFFFFF);
			}
			Render2D.drawCursorRevealGlow(graphics, this.panelX + 7.0F, by, railW - 14.0F, navH, 7.0F, mouseX, mouseY, hov ? 0.9F : 0.35F);
			String countStr = String.valueOf(countModules(sub));
			SmoothFontRenderer f = act ? bold : regular;
			f.drawString(graphics, sub.label(), this.panelX + 14.0F, by + (navH - 8.5F) * 0.5F, 8.5F,
				act ? MagneticTheme.TEXT_PRIMARY : (hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY));
			regular.drawString(graphics, countStr, this.panelX + railW - 14.0F - regular.getWidth(countStr, 7.2F),
				by + (navH - 7.2F) * 0.5F, 7.2F, act ? accent : MagneticTheme.TEXT_MUTED);
			this.clickZones.add(new ClickZone(this.panelX + 7.0F, by, railW - 14.0F, navH, () -> {
				closeConfigView();
				selectTab(Tab.MODS);
				if (this.activeSub != sub) {
					this.activeSub = sub;
					this.scroller.reset();
				}
			}));
		}

		// Detached frosted glass action buttons under filters (like Stwórz/Usuń/Edytuj/Graj)
		float toolStartY = bodyY + filterCardH + gap;
		for (int i = 0; i < tools.length; i++) {
			Tab tool = tools[i];
			float ty = toolStartY + i * (toolBtnH + toolGap);
			boolean act = this.activeTab == tool;
			boolean hov = hit(mouseX, mouseY, this.panelX, ty, railW, toolBtnH);
			int fill = act ? MagneticTheme.withAlpha(accent, 46) : (hov ? 0xAA161820 : 0x860D0E14);
			int border = act ? MagneticTheme.withAlpha(accent, 165) : (hov ? 0x30FFFFFF : 0x18FFFFFF);
			Render2D.drawFrostedGlassPanel(graphics, this.panelX, ty, railW, toolBtnH, 7.0F, fill, border);
			SmoothFontRenderer tf = act ? bold : regular;
			float tw = tf.getWidth(tool.label(), 8.6F);
			tf.drawString(graphics, tool.label(), this.panelX + (railW - tw) * 0.5F, ty + (toolBtnH - 8.6F) * 0.5F, 8.6F,
				act ? MagneticTheme.TEXT_PRIMARY : (hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY));
			this.clickZones.add(new ClickZone(this.panelX, ty, railW, toolBtnH, () -> selectTab(tool)));
		}

		float closeY = toolStartY + tools.length * (toolBtnH + toolGap);
		boolean hovClose = hit(mouseX, mouseY, this.panelX, closeY, railW, toolBtnH);
		Render2D.drawFrostedGlassPanel(graphics, this.panelX, closeY, railW, toolBtnH, 7.0F,
			hovClose ? 0x38EF4444 : 0x860D0E14, hovClose ? 0xAAEF4444 : 0x18FFFFFF);
		String closeLbl = MagneticI18n.tr("Close (Esc)", "Zamknij (Esc)");
		float clw = regular.getWidth(closeLbl, 8.4F);
		regular.drawString(graphics, closeLbl, this.panelX + (railW - clw) * 0.5F, closeY + (toolBtnH - 8.4F) * 0.5F, 8.4F,
			hovClose ? 0xFFFCA5A5 : MagneticTheme.TEXT_SECONDARY);
		this.clickZones.add(new ClickZone(this.panelX, closeY, railW, toolBtnH, this::onClose));

		// ── Top Split Header Cards Above Main Content Card (Multiplayer/Singleplayer style) ──
		List<MagneticModules.ModuleId> filtered = this.activeTab == Tab.MODS && this.configModule == null
			? collectFilteredModules()
			: List.of();

		float hdr1W = (mainW - gap) * 0.58F;
		float hdr2W = mainW - gap - hdr1W;
		float hdr2X = mainX + hdr1W + gap;
		Render2D.drawFrostedGlassPanel(graphics, mainX, this.panelY, hdr1W, topH, 9.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		Render2D.drawFrostedGlassPanel(graphics, hdr2X, this.panelY, hdr2W, topH, 9.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);

		if (this.activeTab == Tab.MODS && this.configModule != null) {
			float backW = 66.0F;
			boolean hovBack = hit(mouseX, mouseY, mainX + 8.0F, this.panelY + 9.0F, backW, 26.0F);
			Render2D.drawRoundedPanel(graphics, mainX + 8.0F, this.panelY + 9.0F, backW, 26.0F, 6.0F,
				hovBack ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG,
				hovBack ? MagneticTheme.withAlpha(accent, 180) : MagneticTheme.GLASS_BORDER);
			bold.drawString(graphics, MagneticI18n.tr("< Back", "< Wróć"), mainX + 20.0F, this.panelY + 17.5F, 8.2F, MagneticTheme.TEXT_PRIMARY);
			this.clickZones.add(new ClickZone(mainX + 8.0F, this.panelY + 9.0F, backW, 26.0F, this::closeConfigView));

			float tx = mainX + 82.0F;
			float maxTw = hdr1W - 92.0F;
			bold.drawString(graphics, clip(bold, this.configModule.displayName(), 10.5F, maxTw), tx, this.panelY + 10.0F, 10.5F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, clip(regular, this.configModule.description(), 7.5F, maxTw), tx, this.panelY + 26.0F, 7.5F, MagneticTheme.TEXT_SECONDARY);

			regular.drawString(graphics, MagneticI18n.tr("Module Configurator", "Konfigurator modułu"), hdr2X + 12.0F, this.panelY + 10.5F, 8.5F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Click an option or drag a slider", "Kliknij opcję lub przeciągnij suwak"), hdr2X + 12.0F, this.panelY + 25.0F, 7.2F, MagneticTheme.TEXT_SECONDARY);
		} else if (this.activeTab == Tab.COSMETICS) {
			bold.drawString(graphics, MagneticI18n.tr("3D Cosmetics", "Kosmetyki 3D"), mainX + 12.0F, this.panelY + 10.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Capes, wings and hats synced with launcher", "Peleryny, skrzydła i czapki połączone z launcherem"), mainX + 12.0F, this.panelY + 26.0F, 7.5F, MagneticTheme.TEXT_SECONDARY);
			regular.drawString(graphics, "Cosmetica • Magnetic", hdr2X + 12.0F, this.panelY + 17.5F, 8.5F, MagneticTheme.TEXT_SECONDARY);
		} else {
			bold.drawString(graphics, MagneticI18n.tr("Modules — ", "Moduły — ") + this.activeSub.label(), mainX + 12.0F, this.panelY + 10.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Showing: ", "Pokazano: ") + filtered.size() + " / " + MagneticModules.ModuleId.values().length + MagneticI18n.tr(" modules", " modułów"),
				mainX + 12.0F, this.panelY + 26.0F, 7.6F, MagneticTheme.TEXT_SECONDARY);

			float sw = hdr2W - 18.0F;
			float sx = hdr2X + 9.0F;
			float sy = this.panelY + 10.0F;
			Render2D.drawRoundedPanel(graphics, sx, sy, sw, 24.0F, 6.0F, 0x7A09090B,
				this.searchFocused ? MagneticTheme.withAlpha(accent, 185) : MagneticTheme.GLASS_BORDER);
			this.searchField.render(graphics, regular, sx + 8.0F, sy + 7.5F, sw - 16.0F, 8.2F,
				MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, MagneticI18n.tr("Search modules...", "Szukaj modułów..."), this.searchFocused);
			this.clickZones.add(new ClickZone(sx, sy, sw, 24.0F, () -> {
				this.searchFocused = true;
				this.searchField.setFocused(true);
			}));
		}

		// ── Main Content Frosted Glass Card (14px radius — matches Singleplayer/Multiplayer main list card) ──
		Render2D.drawFrostedGlassPanel(graphics, mainX, bodyY, mainW, bodyH, 14.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);

		this.viewX = mainX + 12.0F;
		this.viewY = bodyY + 12.0F;
		this.viewW = mainW - 24.0F;
		this.viewH = bodyH - 24.0F;

		if (this.activeTab == Tab.MODS && this.configModule != null) {
			float scrollY = this.configScroller.update(dt);
			Render2D.pushScissor(graphics, this.viewX, this.viewY, this.viewW, this.viewH);
			renderModuleConfigView(graphics, regular, bold, mouseX, mouseY, scrollY, accent);
			Render2D.popScissor(graphics);
		} else if (this.activeTab == Tab.MODS) {
			float scrollY = this.scroller.update(dt);
			Render2D.pushScissor(graphics, this.viewX, this.viewY, this.viewW, this.viewH);
			renderModsGrid(graphics, regular, bold, mouseX, mouseY, scrollY, filtered, accent);
			Render2D.popScissor(graphics);
		} else if (this.activeTab == Tab.COSMETICS) {
			this.cosmeticsOverlay.render(graphics, mouseX, mouseY, dt, partialTicks, combined,
				this.viewX, this.viewY, this.viewW, this.viewH, accent);
		}
		graphics.pose().popMatrix();
	}

	private void renderModsHeader(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								  float x, float y, float w, int visibleCount, int accent) {
		float searchW = Math.min(280.0F, w - 120.0F);
		Render2D.drawRoundedPanel(graphics, x, y + 2.0F, searchW, 28.0F, 7.0F,
			OBSIDIAN_CARD, this.searchFocused ? MagneticTheme.withAlpha(accent, 195) : OBSIDIAN_BORDER);
		this.searchField.render(graphics, regular, x + 10.0F, y + 11.0F, searchW - 20.0F, 8.5F,
			MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, MagneticI18n.tr("Search modules...", "Szukaj modułów..."), this.searchFocused);
		this.clickZones.add(new ClickZone(x, y + 2.0F, searchW, 28.0F, () -> {
			this.searchFocused = true;
			this.searchField.setFocused(true);
		}));

		String countText = MagneticI18n.tr("Showing: ", "Pokazano: ") + visibleCount + " / " + MagneticModules.ModuleId.values().length;
		float cw = regular.getWidth(countText, 8.2F);
		regular.drawString(graphics, countText, x + w - cw, y + 11.5F, 8.2F, MagneticTheme.TEXT_SECONDARY);
		Render2D.drawRoundedRect(graphics, x, y + 36.0F, w, 1.0F, 0.0F, OBSIDIAN_BORDER);
	}

	private void renderConfigHeader(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									float x, float y, float w, int accent, float mouseX, float mouseY) {
		float backW = 74.0F;
		boolean hovBack = hit(mouseX, mouseY, x, y + 2.0F, backW, 28.0F);
		Render2D.drawRoundedPanel(graphics, x, y + 2.0F, backW, 28.0F, 7.0F,
			hovBack ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, hovBack ? accent : OBSIDIAN_BORDER);
		bold.drawString(graphics, MagneticI18n.tr("< Back", "< Wróć"), x + 16.0F, y + 11.0F, 8.5F, MagneticTheme.TEXT_PRIMARY);
		this.clickZones.add(new ClickZone(x, y + 2.0F, backW, 28.0F, this::closeConfigView));

		float tx = x + backW + 12.0F;
		float maxTw = w - backW - 14.0F;
		bold.drawString(graphics, clip(bold, this.configModule.displayName(), 11.0F, maxTw), tx, y + 3.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, clip(regular, this.configModule.description(), 7.8F, maxTw), tx, y + 18.0F, 7.8F, MagneticTheme.TEXT_SECONDARY);
		Render2D.drawRoundedRect(graphics, x, y + 36.0F, w, 1.0F, 0.0F, OBSIDIAN_BORDER);
	}

	private List<MagneticModules.ModuleId> collectFilteredModules() {
		String q = this.searchField.getText().trim().toLowerCase(Locale.ROOT);
		List<MagneticModules.ModuleId> list = new ArrayList<>();
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			if (!matchesSubCategory(id, this.activeSub)) continue;
			if (q.isEmpty() || id.displayName().toLowerCase(Locale.ROOT).contains(q)
				|| id.description().toLowerCase(Locale.ROOT).contains(q)
				|| id.category.label().toLowerCase(Locale.ROOT).contains(q)) {
				list.add(id);
			}
		}
		return list;
	}

	private int countModules(ModSubCategory sub) {
		int c = 0;
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			if (matchesSubCategory(id, sub)) c++;
		}
		return c;
	}

	private void renderModsGrid(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								float mouseX, float mouseY, float scrollY, List<MagneticModules.ModuleId> list, int accent) {
		float contentW = this.viewW - 12.0F;
		int cols = contentW >= 370.0F ? 2 : 1;
		float gap = 8.0F;
		float cardW = (contentW - (cols - 1) * gap) / cols;
		float cardH = 54.0F;
		int rows = (list.size() + cols - 1) / cols;
		float contentHeight = rows * (cardH + gap) + 4.0F;
		this.scroller.setMaxScroll(contentHeight - this.viewH);

		if (list.isEmpty()) {
			regular.drawString(graphics, MagneticI18n.tr("No modules matching the filter.", "Brak modułów pasujących do filtra."), this.viewX + 6.0F, this.viewY + 12.0F, 9.0F, MagneticTheme.TEXT_MUTED);
		}

		for (int i = 0; i < list.size(); i++) {
			MagneticModules.ModuleId id = list.get(i);
			int row = i / cols;
			int col = i % cols;
			float cx = this.viewX + col * (cardW + gap);
			float cy = this.viewY - scrollY + row * (cardH + gap);
			if (cy + cardH < this.viewY || cy > this.viewY + this.viewH) {
				continue;
			}

			boolean on = MagneticModules.isEnabled(id);
			MotionEngine.ToggleMotion tm = this.toggleMotions.get(id);
			if (tm != null) {
				tm.set(on);
			}
			float prog = tm != null ? tm.progress() : (on ? 1.0F : 0.0F);
			float stretch = tm != null ? tm.stretchFactor() : 1.0F;

			boolean inView = mouseY >= this.viewY && mouseY <= this.viewY + this.viewH;
			boolean hov = inView && hit(mouseX, mouseY, cx, cy, cardW, cardH);

			int fill = on ? MagneticTheme.lerpArgb(OBSIDIAN_CARD, MagneticTheme.withAlpha(accent, 44), 0.72F)
				: (hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD);
			int border = on ? MagneticTheme.withAlpha(accent, 165) : (hov ? MagneticTheme.GLASS_BORDER_BRIGHT : OBSIDIAN_BORDER);
			Render2D.drawRoundedPanel(graphics, cx, cy, cardW, cardH, 8.0F, fill, border);
			Render2D.drawCursorRevealGlow(graphics, cx, cy, cardW, cardH, 8.0F, mouseX, mouseY, hov ? 1.05F : 0.45F);

			float textMaxW = cardW - 88.0F;
			bold.drawString(graphics, clip(bold, id.displayName(), 9.2F, textMaxW), cx + 10.0F, cy + 10.0F, 9.2F,
				on ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
			regular.drawString(graphics, clip(regular, id.description(), 7.0F, textMaxW), cx + 10.0F, cy + 27.0F, 7.0F,
				MagneticTheme.TEXT_MUTED);

			float gearX = cx + cardW - 68.0F;
			float gearY = cy + (cardH - 22.0F) * 0.5F;
			boolean hovGear = inView && hit(mouseX, mouseY, gearX, gearY, 22.0F, 22.0F);
			Render2D.drawRoundedPanel(graphics, gearX, gearY, 22.0F, 22.0F, 6.0F,
				hovGear ? 0x30FFFFFF : 0x16FFFFFF, OBSIDIAN_BORDER);
			regular.drawString(graphics, "⚙", gearX + 6.5F, gearY + 5.5F, 9.5F, MagneticTheme.TEXT_PRIMARY);

			float swW = 36.0F;
			float swH = 18.0F;
			float swX = cx + cardW - swW - 8.0F;
			float swY = cy + (cardH - swH) * 0.5F;
			MagneticTheme.drawToggleSwitch(graphics, swX, swY, swW, swH, prog, stretch, hov, accent);

			addClippedZone(gearX, gearY, 22.0F, 22.0F, () -> openConfigView(id));
			addClippedZone(cx, cy, cardW - 72.0F, cardH, () -> MagneticModules.toggle(id));
			addClippedZone(swX - 2.0F, cy, swW + 6.0F, cardH, () -> MagneticModules.toggle(id));
		}

		// Interactive vertical scrollbar
		this.scrollbarTrackY = this.viewY + 2.0F;
		this.scrollbarTrackH = this.viewH - 4.0F;
		this.scrollbarMax = this.scroller.max();
		float trackX = this.viewX + this.viewW - 5.0F;
		Render2D.drawScrollbar(graphics, trackX, this.scrollbarTrackY, this.scrollbarTrackH,
			scrollY, this.scrollbarMax, this.viewH, accent, this.draggingScrollbar);
	}

	private void renderModuleConfigView(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										float mouseX, float mouseY, float scrollY, int accent) {
		float contentW = this.viewW - 12.0F;
		float curY = this.viewY - scrollY;
		float startCursorY = curY;

		List<MagneticModules.SettingDef> defs = MagneticModules.settingsFor(this.configModule);
		for (int i = 0; i < defs.size(); i++) {
			MagneticModules.SettingDef def = defs.get(i);
			float itemH = settingRowHeight(def);
			if (curY + itemH >= this.viewY && curY <= this.viewY + this.viewH) {
				drawSettingRow(graphics, regular, bold, mouseX, mouseY, this.viewX, curY, contentW, def, i, accent);
			}
			curY += itemH + 6.0F;
		}

		if (this.configModule == MagneticModules.ModuleId.WAYPOINTS) {
			float btnH = 30.0F;
			if (curY + btnH >= this.viewY && curY <= this.viewY + this.viewH) {
				boolean hov = hit(mouseX, mouseY, this.viewX, curY, contentW, btnH);
				MagneticTheme.drawPillButton(graphics, bold, this.viewX, curY, contentW, btnH,
					MagneticI18n.tr("Manage Waypoints (Client Settings)", "Zarządzaj Waypointami (Ustawienia klienta)"), 8.8F, false, hov, true, accent);
				addClippedZone(this.viewX, curY, contentW, btnH, () -> {
					if (this.minecraft != null) {
						com.example.client.compat.McCompat.setScreen(this.minecraft, MagneticOptionsScreen.openWaypoints(this));
					}
				});
			}
			curY += btnH + 6.0F;
		} else if (this.configModule == MagneticModules.ModuleId.CUSTOM_IMAGE) {
			List<String> pngs = CustomImageManager.listAvailablePngs();
			float chipH = 22.0F;
			if (!pngs.isEmpty()) {
				if (curY + 14.0F >= this.viewY && curY <= this.viewY + this.viewH) {
					regular.drawString(graphics, MagneticI18n.tr("Files in ~/.magnetic-client/hud-images/:", "Pliki w ~/.magnetic-client/hud-images/:"), this.viewX, curY + 2.0F, 7.8F, MagneticTheme.TEXT_SECONDARY);
				}
				curY += 16.0F;
				float cx = this.viewX;
				for (String name : pngs) {
					float cw = Math.min(contentW, regular.getWidth(name, 7.6F) + 16.0F);
					if (cx + cw > this.viewX + contentW) {
						cx = this.viewX;
						curY += chipH + 4.0F;
					}
					if (curY + chipH >= this.viewY && curY <= this.viewY + this.viewH) {
						boolean sel = name.equals(MagneticModules.config().customImageFile);
						boolean hov = hit(mouseX, mouseY, cx, curY, cw, chipH);
						Render2D.drawRoundedPanel(graphics, cx, curY, cw, chipH, 6.0F,
							sel ? MagneticTheme.withAlpha(accent, 65) : (hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD),
							sel ? accent : OBSIDIAN_BORDER);
						regular.drawString(graphics, name, cx + 8.0F, curY + 6.5F, 7.6F, MagneticTheme.TEXT_PRIMARY);
						final String pick = name;
						addClippedZone(cx, curY, cw, chipH, () -> {
							MagneticModules.config().customImageFile = pick;
							for (var e : this.configTextFields.values()) {
								e.setText(pick);
							}
							MagneticModules.save();
						});
					}
					cx += cw + 5.0F;
				}
				curY += chipH + 6.0F;
			}
		} else if (this.configModule == MagneticModules.ModuleId.AUTOTEXT) {
			curY = renderAutotextEditor(graphics, regular, bold, mouseX, mouseY, this.viewX, curY, contentW, accent);
		}

		float contentHeight = curY - startCursorY + 4.0F;
		this.configScroller.setMaxScroll(contentHeight - this.viewH);

		this.scrollbarTrackY = this.viewY + 2.0F;
		this.scrollbarTrackH = this.viewH - 4.0F;
		this.scrollbarMax = this.configScroller.max();
		float trackX = this.viewX + this.viewW - 5.0F;
		Render2D.drawScrollbar(graphics, trackX, this.scrollbarTrackY, this.scrollbarTrackH,
			scrollY, this.scrollbarMax, this.viewH, accent, this.draggingScrollbar);
	}

	private float renderAutotextEditor(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   float mouseX, float mouseY, float x, float curY, float w, int accent) {
		var macros = MagneticModules.config().autotexts;
		for (int i = 0; i < macros.size(); i++) {
			final int idx = i;
			MagneticModules.AutotextEntry m = macros.get(i);
			float rowH = 58.0F;
			if (curY + rowH >= this.viewY && curY <= this.viewY + this.viewH) {
				Render2D.drawRoundedPanel(graphics, x, curY, w, rowH, 8.0F, OBSIDIAN_CARD, OBSIDIAN_BORDER);

				String key = "macro_msg_" + i;
				SingleLineTextField tf = this.configTextFields.computeIfAbsent(key, k -> new SingleLineTextField(m.message, 96));
				this.configTextCommitters.put(key, txt -> { m.message = txt; MagneticModules.save(); });
				boolean foc = key.equals(this.focusedTextKey);
				float fw = w - 106.0F;
				Render2D.drawRoundedPanel(graphics, x + 8.0F, curY + 7.0F, fw, 20.0F, 5.0F,
					foc ? 0x34FFFFFF : 0x26080A10, foc ? accent : OBSIDIAN_BORDER);
				tf.render(graphics, regular, x + 14.0F, curY + 12.0F, fw - 12.0F, 7.8F,
					MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, MagneticI18n.tr("Enter message or /command...", "Wpisz tekst lub /komenda..."), foc);
				addClippedZone(x + 8.0F, curY + 7.0F, fw, 20.0F, () -> focusConfigText(key, tf));

				float swX = x + w - 42.0F;
				MagneticTheme.drawToggleSwitch(graphics, swX, curY + 8.0F, 34.0F, 18.0F, m.enabled ? 1.0F : 0.0F, 1.0F, false, accent);
				addClippedZone(swX, curY + 5.0F, 36.0F, 22.0F, () -> {
					m.enabled = !m.enabled;
					MagneticModules.save();
				});

				float delX = swX - 48.0F;
				boolean hovDel = hit(mouseX, mouseY, delX, curY + 7.0F, 42.0F, 19.0F);
				MagneticTheme.drawPillButton(graphics, bold, delX, curY + 7.0F, 42.0F, 19.0F, MagneticI18n.tr("Delete", "Usuń"), 7.2F, false, hovDel, false, 0xFFEF4444);
				addClippedZone(delX, curY + 7.0F, 42.0F, 19.0F, () -> {
					macros.remove(idx);
					MagneticModules.save();
				});

				String kTag = "autotext_" + idx;
				boolean listening = kTag.equals(this.listeningKeyLabel);
				String keyName = listening
					? MagneticI18n.tr("Press a key...", "Naciśnij klawisz...")
					: (MagneticI18n.tr("Key: ", "Klawisz: ") + formatKeyName(m.keyCode));
				float kw = Math.max(96.0F, regular.getWidth(keyName, 7.5F) + 18.0F);
				boolean hovKey = hit(mouseX, mouseY, x + 8.0F, curY + 32.0F, kw, 20.0F);
				MagneticTheme.drawPillButton(graphics, bold, x + 8.0F, curY + 32.0F, kw, 20.0F, keyName, 7.5F,
					listening, hovKey, false, accent);
				addClippedZone(x + 8.0F, curY + 32.0F, kw, 20.0F, () -> {
					this.focusedTextKey = null;
					this.listeningKeyLabel = kTag;
					this.listeningKeySetter = code -> { m.keyCode = code; MagneticModules.save(); };
				});
			}
			curY += rowH + 6.0F;
		}
		float addH = 28.0F;
		if (curY + addH >= this.viewY && curY <= this.viewY + this.viewH) {
			boolean hovAdd = hit(mouseX, mouseY, x, curY, w, addH);
			MagneticTheme.drawPillButton(graphics, bold, x, curY, w, addH,
				MagneticI18n.tr("+ Add New Autotext Macro", "+ Dodaj nowe makro Autotext"), 8.5F, false, hovAdd, false, accent);
			addClippedZone(x, curY, w, addH, () -> {
				MagneticModules.AutotextEntry e = new MagneticModules.AutotextEntry();
				e.label = MagneticI18n.tr("Macro #", "Makro #") + (macros.size() + 1);
				e.message = "gg";
				e.keyCode = 0;
				e.enabled = true;
				macros.add(e);
				MagneticModules.save();
			});
		}
		return curY + addH + 6.0F;
	}

	private static float settingRowHeight(MagneticModules.SettingDef def) {
		return switch (def) {
			case MagneticModules.CrosshairEditorDef ced -> 208.0F;
			case MagneticModules.SliderDef s -> 42.0F;
			case MagneticModules.TextDef t -> 46.0F;
			case MagneticModules.ColorDef c -> 36.0F;
			default -> 30.0F;
		};
	}

	private void drawSettingRow(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								float mouseX, float mouseY, float x, float y, float w,
								MagneticModules.SettingDef def, int idx, int accent) {
		boolean inView = mouseY >= this.viewY && mouseY <= this.viewY + this.viewH;
		switch (def) {
			case MagneticModules.ToggleDef td -> {
				boolean on = td.getter().getAsBoolean();
				MotionEngine.ToggleMotion stm = this.settingToggleMotions.computeIfAbsent(td, k -> new MotionEngine.ToggleMotion(on));
				stm.set(on);
				boolean hov = inView && hit(mouseX, mouseY, x, y, w, 30.0F);
				Render2D.drawRoundedPanel(graphics, x, y, w, 30.0F, 7.0F, hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, OBSIDIAN_BORDER);
				Render2D.drawCursorRevealGlow(graphics, x, y, w, 30.0F, 7.0F, mouseX, mouseY, hov ? 1.0F : 0.4F);
				regular.drawString(graphics, clip(regular, td.label(), 8.4F, w - 54.0F), x + 10.0F, y + 10.0F, 8.4F, MagneticTheme.TEXT_PRIMARY);
				MagneticTheme.drawToggleSwitch(graphics, x + w - 42.0F, y + 6.0F, 34.0F, 18.0F, stm.progress(), stm.stretchFactor(), hov, accent);
				addClippedZone(x, y, w, 30.0F, () -> td.setter().accept(!td.getter().getAsBoolean()));
			}
			case MagneticModules.SliderDef sd -> {
				boolean hov = inView && hit(mouseX, mouseY, x, y, w, 42.0F);
				Render2D.drawRoundedPanel(graphics, x, y, w, 42.0F, 7.0F, hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, OBSIDIAN_BORDER);
				Render2D.drawCursorRevealGlow(graphics, x, y, w, 42.0F, 7.0F, mouseX, mouseY, hov ? 1.0F : 0.4F);
				double val = sd.getter().getAsDouble();
				String vStr = sd.step() >= 1.0F && Math.abs(val - Math.round(val)) < 0.05
					? (Math.round(val) + sd.suffix())
					: (String.format(Locale.US, "%.2f", val).replaceAll("\\.?0+$", "") + sd.suffix());
				regular.drawString(graphics, sd.label(), x + 10.0F, y + 7.0F, 8.2F, MagneticTheme.TEXT_PRIMARY);
				bold.drawString(graphics, vStr, x + w - bold.getWidth(vStr, 8.2F) - 10.0F, y + 7.0F, 8.2F, accent);

				float sx = x + 12.0F;
				float sw = w - 24.0F;
				float sy = y + 28.0F;
				float targetNorm = (float) Mth.clamp((val - sd.min()) / Math.max(0.0001F, sd.max() - sd.min()), 0.0, 1.0);
				float prevNorm = this.sliderVisualNorms.getOrDefault(sd, targetNorm);
				float norm = Mth.lerp(1.0F - (float) Math.exp(-22.0F * Math.max(0.001F, this.lastFrameDt)), prevNorm, targetNorm);
				this.sliderVisualNorms.put(sd, norm);
				Render2D.drawRoundedRect(graphics, sx, sy, sw, 4.5F, 2.25F, 0x32FFFFFF);
				Render2D.drawRoundedRect(graphics, sx, sy, Math.max(4.5F, sw * norm), 4.5F, 2.25F, accent);
				Render2D.drawRoundedRect(graphics, sx + sw * norm - 4.5F, sy - 3.25F, 9.0F, 11.0F, 4.5F, 0xFFFFFFFF);
				addClippedZone(sx - 4.0F, sy - 8.0F, sw + 8.0F, 18.0F, () -> {
					this.draggingSlider = sd;
					this.draggingSliderX = sx;
					this.draggingSliderW = sw;
					updateDraggedSlider(mouseX);
				});
			}
			case MagneticModules.ChoiceDef cd -> {
				boolean hov = inView && hit(mouseX, mouseY, x, y, w, 30.0F);
				Render2D.drawRoundedPanel(graphics, x, y, w, 30.0F, 7.0F, hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, OBSIDIAN_BORDER);
				Render2D.drawCursorRevealGlow(graphics, x, y, w, 30.0F, 7.0F, mouseX, mouseY, hov ? 1.0F : 0.4F);
				regular.drawString(graphics, clip(regular, cd.label(), 8.2F, w * 0.5F), x + 10.0F, y + 10.0F, 8.2F, MagneticTheme.TEXT_PRIMARY);
				String cur = cd.getter().get();
				int cIdx = Math.max(0, cd.keys().indexOf(cur));
				String disp = cIdx < cd.names().size() ? cd.names().get(cIdx) : cur;
				float pillW = Math.min(w * 0.48F, bold.getWidth(disp, 7.8F) + 20.0F);
				Render2D.drawRoundedPanel(graphics, x + w - pillW - 8.0F, y + 5.0F, pillW, 20.0F, 6.0F,
					MagneticTheme.withAlpha(accent, 48), MagneticTheme.withAlpha(accent, 145));
				bold.drawString(graphics, clip(bold, disp, 7.8F, pillW - 12.0F), x + w - pillW + 2.0F, y + 10.0F, 7.8F, MagneticTheme.TEXT_PRIMARY);
				addClippedZone(x, y, w, 30.0F, () -> {
					int next = (cIdx + 1) % cd.keys().size();
					cd.setter().accept(cd.keys().get(next));
				});
			}
			case MagneticModules.TextDef td -> {
				Render2D.drawRoundedPanel(graphics, x, y, w, 46.0F, 7.0F, OBSIDIAN_CARD, OBSIDIAN_BORDER);
				regular.drawString(graphics, clip(regular, td.label(), 7.6F, w - 20.0F), x + 10.0F, y + 6.0F, 7.6F, MagneticTheme.TEXT_SECONDARY);
				String key = "text_" + idx;
				SingleLineTextField tf = this.configTextFields.computeIfAbsent(key, k -> new SingleLineTextField(td.getter().get(), td.maxLen()));
				this.configTextCommitters.put(key, td.setter());
				boolean foc = key.equals(this.focusedTextKey);
				Render2D.drawRoundedPanel(graphics, x + 8.0F, y + 19.0F, w - 16.0F, 21.0F, 5.0F,
					foc ? 0x32FFFFFF : 0x26080A10, foc ? accent : OBSIDIAN_BORDER);
				tf.render(graphics, regular, x + 14.0F, y + 24.5F, w - 28.0F, 8.0F,
					MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, "Wpisz tekst...", foc);
				addClippedZone(x + 8.0F, y + 19.0F, w - 16.0F, 21.0F, () -> focusConfigText(key, tf));
			}
			case MagneticModules.ColorDef col -> {
				Render2D.drawRoundedPanel(graphics, x, y, w, 36.0F, 7.0F, OBSIDIAN_CARD, OBSIDIAN_BORDER);
				regular.drawString(graphics, clip(regular, col.label(), 8.2F, w - 175.0F), x + 10.0F, y + 13.0F, 8.2F, MagneticTheme.TEXT_PRIMARY);
				int cur = col.getter().getAsInt();
				float sx = x + w - 16.0F;
				if (col.allowZeroInherit()) {
					boolean sel = (cur & 0x00FFFFFF) == 0;
					float bw = 44.0F;
					sx -= bw + 4.0F;
					Render2D.drawRoundedPanel(graphics, sx, y + 8.5F, bw, 19.0F, 5.0F,
						sel ? MagneticTheme.withAlpha(accent, 75) : 0x1CFFFFFF, sel ? accent : OBSIDIAN_BORDER);
					regular.drawString(graphics, "Motyw", sx + 7.5F, y + 13.0F, 7.2F, MagneticTheme.TEXT_PRIMARY);
					addClippedZone(sx, y + 8.5F, bw, 19.0F, () -> col.setter().accept(0));
					sx -= 14.0F;
				}
				for (int i = COLOR_SWATCHES.length - 1; i >= 0; i--) {
					int swCol = COLOR_SWATCHES[i];
					boolean sel = (cur & 0x00FFFFFF) == (swCol & 0x00FFFFFF) && (!col.allowZeroInherit() || cur != 0);
					float swSize = 14.0F;
					float swX = sx - swSize * 0.5F;
					float swY = y + (36.0F - swSize) * 0.5F;
					boolean hovSw = inView && hit(mouseX, mouseY, swX, swY, swSize, swSize);
					Render2D.drawRoundedPanel(graphics, swX, swY, swSize, swSize, 4.0F,
						0xFF000000 | swCol,
						sel ? 0xFFFFFFFF : (hovSw ? MagneticTheme.GLASS_BORDER_BRIGHT : OBSIDIAN_BORDER));
					addClippedZone(swX, swY, swSize, swSize, () -> col.setter().accept(swCol));
					sx -= 17.0F;
				}
			}
			case MagneticModules.KeybindDef kd -> {
				boolean listening = kd.label().equals(this.listeningKeyLabel);
				boolean hov = inView && hit(mouseX, mouseY, x, y, w, 30.0F);
				Render2D.drawRoundedPanel(graphics, x, y, w, 30.0F, 7.0F, hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, OBSIDIAN_BORDER);
				regular.drawString(graphics, clip(regular, kd.label(), 8.2F, w - 124.0F), x + 10.0F, y + 10.0F, 8.2F, MagneticTheme.TEXT_PRIMARY);
				String kText = listening ? MagneticI18n.tr("Press...", "Naciśnij...") : formatKeyName(kd.getter().getAsInt());
				float kw = Math.max(76.0F, bold.getWidth(kText, 7.8F) + 18.0F);
				MagneticTheme.drawPillButton(graphics, bold, x + w - kw - 8.0F, y + 5.0F, kw, 20.0F, kText, 7.8F, listening, hov, false, accent);
				addClippedZone(x, y, w, 30.0F, () -> {
					this.focusedTextKey = null;
					this.listeningKeyLabel = kd.label();
					this.listeningKeySetter = kd.setter()::accept;
				});
			}
			case MagneticModules.CrosshairEditorDef ced -> {
				float rowH = 208.0F;
				Render2D.drawRoundedPanel(graphics, x, y, w, rowH, 8.0F, OBSIDIAN_CARD, OBSIDIAN_BORDER);
				bold.drawString(graphics, ced.label(), x + 10.0F, y + 8.0F, 8.6F, MagneticTheme.TEXT_PRIMARY);
				regular.drawString(graphics, MagneticI18n.tr("LMB: draw  •  RMB: erase", "LPM: maluj  •  PPM: wymazuj"), x + 10.0F, y + 21.0F, 7.0F, MagneticTheme.TEXT_SECONDARY);

				int gridN = MagneticModules.CROSSHAIR_GRID_SIZE;
				float cell = 11.0F;
				float gridPx = gridN * cell;
				float gx = x + 14.0F;
				float gy = y + 34.0F;
				this.chGridX = gx;
				this.chGridY = gy;
				this.chCellSize = cell;

				Render2D.drawRoundedPanel(graphics, gx - 2.0F, gy - 2.0F, gridPx + 4.0F, gridPx + 4.0F, 4.0F, 0xCC06070B, OBSIDIAN_BORDER);
				int chColor = 0xFF000000 | (MagneticModules.config().crosshairColor & 0x00FFFFFF);
				int mid = gridN / 2;
				for (int py = 0; py < gridN; py++) {
					for (int px = 0; px < gridN; px++) {
						float cx0 = gx + px * cell;
						float cy0 = gy + py * cell;
						boolean active = MagneticModules.getCrosshairPixel(px, py);
						boolean isCenter = (px == mid && py == mid);
						boolean hovCell = inView && hit(mouseX, mouseY, cx0, cy0, cell, cell);
						int fill = active ? chColor : (hovCell ? 0x38FFFFFF : (isCenter ? 0x1AFFFFFF : 0x0DFFFFFF));
						Render2D.drawRoundedRect(graphics, cx0 + 0.5F, cy0 + 0.5F, cell - 1.0F, cell - 1.0F, 1.0F, fill);
					}
				}

				// Action buttons & live 1:1 preview on the right side of the card
				float sideX = gx + gridPx + 18.0F;
				float sideW = Math.max(82.0F, x + w - sideX - 12.0F);
				Render2D.drawRoundedPanel(graphics, sideX, gy, sideW, 64.0F, 6.0F, 0x9906070B, OBSIDIAN_BORDER);
				regular.drawString(graphics, MagneticI18n.tr("Preview", "Podgląd"), sideX + 8.0F, gy + 6.0F, 7.0F, MagneticTheme.TEXT_MUTED);
				float prevCx = sideX + sideW * 0.5F;
				float prevCy = gy + 38.0F;
				float prevScale = Mth.clamp(MagneticModules.config().crosshairPixelScale, 0.75F, 2.5F);
				for (int py = 0; py < gridN; py++) {
					for (int px = 0; px < gridN; px++) {
						if (!MagneticModules.getCrosshairPixel(px, py)) continue;
						float rx0 = prevCx + (px - mid - 0.5F) * prevScale;
						float ry0 = prevCy + (py - mid - 0.5F) * prevScale;
						Render2D.drawRoundedRect(graphics, rx0, ry0, prevScale, prevScale, 0.0F, chColor);
					}
				}

				float clrY = gy + 74.0F;
				boolean hovClr = inView && hit(mouseX, mouseY, sideX, clrY, sideW, 24.0F);
				MagneticTheme.drawPillButton(graphics, bold, sideX, clrY, sideW, 24.0F, MagneticI18n.tr("Clear", "Wyczyść"), 8.0F, false, hovClr, false, accent);
				addClippedZone(sideX, clrY, sideW, 24.0F, MagneticModules::clearCrosshairPixels);

				float defY = clrY + 30.0F;
				boolean hovDef = inView && hit(mouseX, mouseY, sideX, defY, sideW, 24.0F);
				MagneticTheme.drawPillButton(graphics, regular, sideX, defY, sideW, 24.0F, MagneticI18n.tr("Default", "Domyślny"), 8.0F, false, hovDef, false, accent);
				addClippedZone(sideX, defY, sideW, 24.0F, MagneticModules::resetCrosshairPixels);
			}
			case MagneticModules.ActionDef ad -> {
				boolean hov = inView && hit(mouseX, mouseY, x, y, w, 30.0F);
				MagneticTheme.drawPillButton(graphics, bold, x, y, w, 30.0F, ad.label(), 8.4F, false, hov, false, accent);
				addClippedZone(x, y, w, 30.0F, ad.action());
			}
		}
	}

	private void addClippedZone(float x, float y, float w, float h, Runnable action) {
		float y0 = Math.max(y, this.viewY);
		float y1 = Math.min(y + h, this.viewY + this.viewH);
		if (y1 > y0) {
			this.viewClickZones.add(new ClickZone(x, y0, w, y1 - y0, action));
		}
	}

	private void focusConfigText(String key, SingleLineTextField tf) {
		this.listeningKeyLabel = null;
		this.listeningKeySetter = null;
		for (var e : this.configTextFields.entrySet()) {
			e.getValue().setFocused(e.getKey().equals(key));
		}
		this.focusedTextKey = key;
		tf.setFocused(true);
	}

	private void updateDraggedSlider(float mouseX) {
		if (this.draggingSlider == null) return;
		float n = Mth.clamp((mouseX - this.draggingSliderX) / Math.max(1.0F, this.draggingSliderW), 0.0F, 1.0F);
		float step = Math.max(0.0001F, this.draggingSlider.step());
		double raw = this.draggingSlider.min() + n * (this.draggingSlider.max() - this.draggingSlider.min());
		double snapped = Math.round(raw / step) * step;
		this.draggingSlider.setter().accept(Mth.clamp((float) snapped, this.draggingSlider.min(), this.draggingSlider.max()));
	}

	private float[] hudEditorRect(MagneticModules.ModuleId id) {
		MagneticModules.ModuleState st = MagneticModules.state(id);
		float[] size = HudWidgetRenderer.getScaledSize(id);
		float wx = Mth.clamp(st.hudX, 4.0F, Math.max(4.0F, this.width - size[0] - 4.0F));
		float wy = Mth.clamp(st.hudY, 4.0F, Math.max(4.0F, this.height - size[1] - 4.0F));
		return new float[]{wx, wy, size[0], size[1]};
	}

	private void renderHudEditorMode(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									 float mouseX, float mouseY, int accent) {
		// Keeps dynamic widgets (no potions, combo 0, media paused...) visible for positioning
		com.example.client.modules.hud.HudGlass.markEditorPreview();

		// Snap guides: soft glow + 1 px accent hairline
		for (SnapGuide g : this.snapGuides) {
			int core = MagneticTheme.withAlpha(accent, g.screenLevel() ? 150 : 210);
			int glow = MagneticTheme.withAlpha(accent, 38);
			if (g.vertical()) {
				Render2D.drawRoundedRect(graphics, g.pos() - 1.5F, g.from(), 3.0F, g.to() - g.from(), 1.5F, glow);
				Render2D.drawRoundedRect(graphics, g.pos() - 0.5F, g.from(), 1.0F, g.to() - g.from(), 0.0F, core);
			} else {
				Render2D.drawRoundedRect(graphics, g.from(), g.pos() - 1.5F, g.to() - g.from(), 3.0F, 1.5F, glow);
				Render2D.drawRoundedRect(graphics, g.from(), g.pos() - 0.5F, g.to() - g.from(), 1.0F, 0.0F, core);
			}
		}

		float bw = 148.0F;
		float bx = (this.width - bw) * 0.5F;
		float by = 12.0F;
		boolean hovBack = hit(mouseX, mouseY, bx, by, bw, 28.0F);
		MagneticTheme.drawPillButton(graphics, bold, bx, by, bw, 28.0F, MagneticI18n.tr("Back to ClickGUI", "Powrót do ClickGUI"), 9.0F, false, hovBack, true, accent);
		this.clickZones.add(new ClickZone(bx, by, bw, 28.0F, () -> selectTab(Tab.MODS)));
		String hint = MagneticI18n.tr("Drag to move  •  Shift: free move (no snapping)", "Przeciągnij, aby przesunąć  •  Shift: bez przyciągania");
		float hintW = regular.getWidth(hint, 7.0F);
		regular.drawString(graphics, hint, (this.width - hintW) * 0.5F, by + 33.0F, 7.0F, 0x99A1A1AA);

		float[] selRect = null;
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			if (!id.hasHudWidget || !MagneticModules.isEnabled(id)) {
				continue;
			}
			float[] r = hudEditorRect(id);
			float wx = r[0], wy = r[1], ww = r[2], wh = r[3];
			boolean drag = this.draggingHudId == id;
			boolean sel = this.selectedHudId == id;
			boolean hov = hit(mouseX, mouseY, wx, wy, ww, wh);
			if (sel || drag) {
				selRect = r;
			}
			// Light placeholder: the real Liquid Glass widget is rendered underneath by the HUD
			int fill = drag ? MagneticTheme.withAlpha(accent, 30) : (hov ? 0x16FFFFFF : 0x0AFFFFFF);
			int border = (sel || drag) ? 0x00FFFFFF : (hov ? 0x66FFFFFF : 0x30FFFFFF);
			Render2D.drawRoundedPanel(graphics, wx - 1.0F, wy - 1.0F, ww + 2.0F, wh + 2.0F, 9.0F, fill, border);
			if (hov || sel || drag) {
				String name = clip(bold, id.displayName(), 7.0F, Math.max(40.0F, ww + 40.0F));
				float nw = bold.getWidth(name, 7.0F) + 12.0F;
				float ny = wy - 15.0F >= 2.0F ? wy - 15.0F : wy + wh + 3.0F;
				Render2D.drawRoundedPanel(graphics, wx, ny, nw, 12.0F, 6.0F,
					(sel || drag) ? MagneticTheme.withAlpha(accent, 220) : 0xD00D0E14, (sel || drag) ? 0x00FFFFFF : 0x24FFFFFF);
				bold.drawString(graphics, name, wx + 6.0F, ny + 2.5F, 7.0F,
					(sel || drag) ? MagneticTheme.contrastTextOn(accent) : MagneticTheme.TEXT_PRIMARY);
			}
		}

		// Animated selection highlight (accent ring + soft outer glow) gliding between widgets
		if (selRect != null) {
			this.hudSelectTrack.setTarget(selRect[0], selRect[1], selRect[2], selRect[3]);
			this.hudSelectAlpha.setTarget(1.0F);
		} else {
			this.hudSelectAlpha.setTarget(0.0F);
		}
		float sa = this.hudSelectAlpha.get();
		if (sa > 0.01F && this.hudSelectTrack.isReady()) {
			float sx = this.hudSelectTrack.x(), sy = this.hudSelectTrack.y(), sw2 = this.hudSelectTrack.w(), sh2 = this.hudSelectTrack.h();
			Render2D.drawRoundedPanel(graphics, sx - 4.0F, sy - 4.0F, sw2 + 8.0F, sh2 + 8.0F, 13.0F,
				0x00000000, MagneticTheme.withAlpha(accent, Math.round(46.0F * sa)));
			Render2D.drawRoundedOutline(graphics, sx - 1.5F, sy - 1.5F, sw2 + 3.0F, sh2 + 3.0F, 10.5F, 1.25F,
				MagneticTheme.withAlpha(accent, Math.round(230.0F * sa)));
		}
	}

	/** Applies magnetic snapping to a proposed widget position; fills {@link #snapGuides}. */
	private float[] applyHudSnapping(MagneticModules.ModuleId dragged, float nx, float ny, float w, float h) {
		this.snapGuides.clear();
		if (this.minecraft != null && this.minecraft.hasShiftDown()) {
			return new float[]{nx, ny};
		}
		List<float[]> others = new ArrayList<>();
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			if (id == dragged || !id.hasHudWidget || !MagneticModules.isEnabled(id)) continue;
			others.add(hudEditorRect(id));
		}
		float[] offs = {0.0F, w * 0.5F, w};
		float[] offsY = {0.0F, h * 0.5F, h};

		// ── X axis ──
		float bestDx = Float.MAX_VALUE;
		float snapX = nx;
		float[] screenX = {4.0F, this.width * 0.5F, this.width - 4.0F};
		for (float off : offs) {
			for (float t : screenX) {
				float d = Math.abs(nx + off - t);
				if (d < SNAP_THRESHOLD && d < bestDx) { bestDx = d; snapX = t - off; }
			}
			for (float[] o : others) {
				for (float t : new float[]{o[0], o[0] + o[2] * 0.5F, o[0] + o[2]}) {
					float d = Math.abs(nx + off - t);
					if (d < SNAP_THRESHOLD && d < bestDx) { bestDx = d; snapX = t - off; }
				}
			}
		}
		// ── Y axis ──
		float bestDy = Float.MAX_VALUE;
		float snapY = ny;
		float[] screenY = {4.0F, this.height * 0.5F, this.height - 4.0F};
		for (float off : offsY) {
			for (float t : screenY) {
				float d = Math.abs(ny + off - t);
				if (d < SNAP_THRESHOLD && d < bestDy) { bestDy = d; snapY = t - off; }
			}
			for (float[] o : others) {
				for (float t : new float[]{o[1], o[1] + o[3] * 0.5F, o[1] + o[3]}) {
					float d = Math.abs(ny + off - t);
					if (d < SNAP_THRESHOLD && d < bestDy) { bestDy = d; snapY = t - off; }
				}
			}
		}
		nx = snapX;
		ny = snapY;

		// ── Guides for every line the widget is now aligned with ──
		for (float off : offs) {
			float lx = nx + off;
			if (Math.abs(lx - this.width * 0.5F) < 0.5F) {
				this.snapGuides.add(new SnapGuide(true, this.width * 0.5F, 0.0F, this.height, true));
			}
			for (float[] o : others) {
				for (float t : new float[]{o[0], o[0] + o[2] * 0.5F, o[0] + o[2]}) {
					if (Math.abs(lx - t) < 0.5F) {
						float from = Math.min(ny, o[1]) - 6.0F;
						float to = Math.max(ny + h, o[1] + o[3]) + 6.0F;
						this.snapGuides.add(new SnapGuide(true, t, from, to, false));
					}
				}
			}
		}
		for (float off : offsY) {
			float ly = ny + off;
			if (Math.abs(ly - this.height * 0.5F) < 0.5F) {
				this.snapGuides.add(new SnapGuide(false, this.height * 0.5F, 0.0F, this.width, true));
			}
			for (float[] o : others) {
				for (float t : new float[]{o[1], o[1] + o[3] * 0.5F, o[1] + o[3]}) {
					if (Math.abs(ly - t) < 0.5F) {
						float from = Math.min(nx, o[0]) - 6.0F;
						float to = Math.max(nx + w, o[0] + o[2]) + 6.0F;
						this.snapGuides.add(new SnapGuide(false, t, from, to, false));
					}
				}
			}
		}
		return new float[]{nx, ny};
	}

	private void selectTab(Tab t) {
		if (t == Tab.SETTINGS) {
			if (this.minecraft != null) {
				com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticOptionsScreen(this));
			}
			return;
		}
		this.searchFocused = false;
		this.searchField.setFocused(false);
		closeConfigView();
		this.activeTab = t;
		this.hudEditorCollapseAnim.setTarget(t == Tab.HUD_EDITOR ? 0.0F : 1.0F);
		if (t == Tab.COSMETICS) {
			this.cosmeticsOverlay.onOpen(null);
		}
	}

	private static boolean matchesSubCategory(MagneticModules.ModuleId id, ModSubCategory sub) {
		return sub.category == null || id.category == sub.category;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		float mx = (float) event.x();
		float my = (float) event.y();
		int btn = event.button();

		if (this.activeTab == Tab.HUD_EDITOR && MagneticTheme.isLeftClick(btn)) {
			for (int i = this.clickZones.size() - 1; i >= 0; i--) {
				ClickZone cz = this.clickZones.get(i);
				if (hit(mx, my, cz.x, cz.y, cz.w, cz.h)) {
					cz.action.run();
					return true;
				}
			}
			for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
				if (!id.hasHudWidget || !MagneticModules.isEnabled(id)) continue;
				MagneticModules.ModuleState st = MagneticModules.state(id);
				float[] size = HudWidgetRenderer.getScaledSize(id);
				float wx = Mth.clamp(st.hudX, 4.0F, Math.max(4.0F, this.width - size[0] - 4.0F));
				float wy = Mth.clamp(st.hudY, 4.0F, Math.max(4.0F, this.height - size[1] - 4.0F));
				if (hit(mx, my, wx, wy, size[0], size[1])) {
					this.draggingHudId = id;
					this.selectedHudId = id;
					this.dragOffsetX = mx - wx;
					this.dragOffsetY = my - wy;
					return true;
				}
			}
			this.selectedHudId = null;
			return true;
		}

		if (this.activeTab == Tab.COSMETICS) {
			for (int i = this.clickZones.size() - 1; i >= 0; i--) {
				ClickZone cz = this.clickZones.get(i);
				if (hit(mx, my, cz.x, cz.y, cz.w, cz.h)) {
					cz.action.run();
					return true;
				}
			}
			if (this.cosmeticsOverlay.mouseClicked(mx, my, btn)) {
				return true;
			}
		}

		if (this.activeTab == Tab.MODS && this.configModule == MagneticModules.ModuleId.CUSTOM_CROSSHAIR
			&& (MagneticTheme.isLeftClick(btn) || MagneticTheme.isRightClick(btn))) {
			float gridPx = MagneticModules.CROSSHAIR_GRID_SIZE * this.chCellSize;
			if (hit(mx, my, this.chGridX, this.chGridY, gridPx, gridPx) && hit(mx, my, this.viewX, this.viewY, this.viewW, this.viewH)) {
				this.crosshairDragMode = MagneticTheme.isLeftClick(btn) ? 1 : 2;
				paintCrosshairCellAt(mx, my, this.crosshairDragMode == 1);
				return true;
			}
		}

		if (!MagneticTheme.isLeftClick(btn)) {
			return super.mouseClicked(event, doubleClick);
		}

		this.searchFocused = false;
		this.searchField.setFocused(false);
		this.focusedTextKey = null;
		for (SingleLineTextField tf : this.configTextFields.values()) {
			tf.setFocused(false);
		}

		// Scrollbar hit check
		if (this.activeTab == Tab.MODS && this.scrollbarMax > 0.5F
			&& hit(mx, my, this.viewX + this.viewW - 12.0F, this.viewY, 14.0F, this.viewH)) {
			this.draggingScrollbar = true;
			updateScrollbarFromMouse(my);
			return true;
		}

		for (int i = this.viewClickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.viewClickZones.get(i);
			if (hit(mx, my, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				return true;
			}
		}
		for (int i = this.clickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.clickZones.get(i);
			if (hit(mx, my, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				return true;
			}
		}
		return true;
	}

	private void updateScrollbarFromMouse(float mouseY) {
		float ratio = Mth.clamp((mouseY - this.scrollbarTrackY) / Math.max(1.0F, this.scrollbarTrackH), 0.0F, 1.0F);
		MotionEngine.MomentumScroller active = this.configModule != null ? this.configScroller : this.scroller;
		active.scrollTo(ratio * this.scrollbarMax);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		this.crosshairDragMode = 0;
		this.draggingScrollbar = false;
		if (this.draggingSlider != null) {
			this.draggingSlider = null;
			MagneticModules.save();
			return true;
		}
		if (this.draggingHudId != null) {
			this.draggingHudId = null;
			this.snapGuides.clear();
			MagneticModules.save();
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (this.crosshairDragMode != 0 && this.configModule == MagneticModules.ModuleId.CUSTOM_CROSSHAIR) {
			paintCrosshairCellAt((float) event.x(), (float) event.y(), this.crosshairDragMode == 1);
			return true;
		}
		if (this.draggingScrollbar) {
			float ratio = Mth.clamp(((float) event.y() - this.scrollbarTrackY) / Math.max(1.0F, this.scrollbarTrackH), 0.0F, 1.0F);
			MotionEngine.MomentumScroller active = this.configModule != null ? this.configScroller : this.scroller;
			active.scrollTo(ratio * this.scrollbarMax);
			return true;
		}
		if (this.draggingSlider != null && this.configModule != null) {
			updateDraggedSlider((float) event.x());
			return true;
		}
		if (this.draggingHudId != null && this.activeTab == Tab.HUD_EDITOR) {
			float[] size = HudWidgetRenderer.getScaledSize(this.draggingHudId);
			float nx = Mth.clamp((float) event.x() - this.dragOffsetX, 4.0F, Math.max(4.0F, this.width - size[0] - 4.0F));
			float ny = Mth.clamp((float) event.y() - this.dragOffsetY, 4.0F, Math.max(4.0F, this.height - size[1] - 4.0F));
			if (MagneticModules.config().snapHudToGrid) {
				nx = Math.round(nx / 8.0F) * 8.0F;
				ny = Math.round(ny / 8.0F) * 8.0F;
			}
			float[] snapped = applyHudSnapping(this.draggingHudId, nx, ny, size[0], size[1]);
			nx = Mth.clamp(snapped[0], 4.0F, Math.max(4.0F, this.width - size[0] - 4.0F));
			ny = Mth.clamp(snapped[1], 4.0F, Math.max(4.0F, this.height - size[1] - 4.0F));
			MagneticModules.setHudPos(this.draggingHudId, nx, ny);
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (this.activeTab == Tab.COSMETICS && this.cosmeticsOverlay.mouseScrolled((float) mouseX, (float) mouseY, scrollX, scrollY)) {
			return true;
		}
		if (this.activeTab == Tab.MODS && hit((float) mouseX, (float) mouseY, this.panelX, this.panelY, this.panelW, this.panelH)) {
			if (this.configModule != null) {
				this.configScroller.onScroll(scrollY);
			} else {
				this.scroller.onScroll(scrollY);
			}
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (this.configModule != null) {
			if (this.listeningKeySetter != null) {
				return true;
			}
			if (this.focusedTextKey != null) {
				SingleLineTextField tf = this.configTextFields.get(this.focusedTextKey);
				if (tf != null) {
					boolean handled = tf.charTyped(event);
					Consumer<String> commit = this.configTextCommitters.get(this.focusedTextKey);
					if (commit != null) commit.accept(tf.getText());
					return handled;
				}
			}
			return true;
		}
		if (this.activeTab == Tab.COSMETICS && this.cosmeticsOverlay.charTyped(event)) {
			return true;
		}
		if (this.activeTab == Tab.MODS && this.searchFocused) {
			this.scroller.scrollToTop();
			return this.searchField.charTyped(event);
		}
		return super.charTyped(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (this.configModule != null) {
			if (this.listeningKeySetter != null) {
				this.listeningKeySetter.accept(event.key() == InputConstants.KEY_ESCAPE ? 0 : event.key());
				this.listeningKeySetter = null;
				this.listeningKeyLabel = null;
				return true;
			}
			if (this.focusedTextKey != null) {
				SingleLineTextField tf = this.configTextFields.get(this.focusedTextKey);
				if (tf != null) {
					if (event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_RETURN) {
						Consumer<String> commit = this.configTextCommitters.get(this.focusedTextKey);
						if (commit != null) commit.accept(tf.getText());
						this.focusedTextKey = null;
						tf.setFocused(false);
						return true;
					}
					boolean handled = tf.keyPressed(event);
					Consumer<String> commit = this.configTextCommitters.get(this.focusedTextKey);
					if (commit != null) commit.accept(tf.getText());
					return handled;
				}
			}
			if (event.key() == InputConstants.KEY_ESCAPE) {
				closeConfigView();
				return true;
			}
			return true;
		}
		if (this.activeTab == Tab.COSMETICS && this.cosmeticsOverlay.keyPressed(event)) {
			return true;
		}
		if (this.activeTab == Tab.MODS && this.searchFocused) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.searchFocused = false;
				this.searchField.setFocused(false);
				return true;
			}
			this.scroller.scrollToTop();
			return this.searchField.keyPressed(event);
		}
		int activeClickGuiCode = MagneticKeybinds.resolveClickGuiKeyCode();
		if (event.key() == InputConstants.KEY_ESCAPE || event.key() == activeClickGuiCode) {
			if (this.activeTab == Tab.HUD_EDITOR) {
				selectTab(Tab.MODS);
				return true;
			}
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private void paintCrosshairCellAt(float mx, float my, boolean paintOn) {
		int gx = (int) Math.floor((mx - this.chGridX) / Math.max(1.0F, this.chCellSize));
		int gy = (int) Math.floor((my - this.chGridY) / Math.max(1.0F, this.chCellSize));
		if (gx >= 0 && gx < MagneticModules.CROSSHAIR_GRID_SIZE && gy >= 0 && gy < MagneticModules.CROSSHAIR_GRID_SIZE) {
			MagneticModules.setCrosshairPixel(gx, gy, paintOn);
		}
	}

	private static String formatKeyName(int keyCode) {
		if (keyCode <= 0) {
			return MagneticI18n.tr("None", "Brak");
		}
		return com.example.client.compat.McCompat.keyType().getOrCreate(keyCode).getDisplayName().getString().toUpperCase(Locale.ROOT);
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
}
