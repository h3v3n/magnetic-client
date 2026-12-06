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
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * In-game Magnetic Client ClickGUI (Right Shift) in Obsidian Minimalist style, laid out as 7 zones:
 * <pre>
 *  [Back]              [breadcrumb ............ Search]
 *  [Subcategories]     [Modules                       ]
 *  [Magnetic Settings] [HUD] [Categories              ]
 * </pre>
 * Frosted glass panels with Dual-Kawase blur, 180 ms MotionEngine animations (gliding selection pills,
 * toggle springs, momentum scrolling), PNG icons ({@link MagneticIcons}) and text that is scaled-to-fit
 * and ellipsized so it never leaves its bounds.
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

	/** Primary module categories shown in the bottom-right Categories bar. */
	public enum MainCategory {
		ALL("All", "Wszystkie", MagneticIcons.CAT_ALL, null),
		HUD("HUD", "HUD", MagneticIcons.CAT_HUD, MagneticModules.Category.HUD),
		VISUAL("Visual", "Wizualne", MagneticIcons.CAT_VISUAL, MagneticModules.Category.VISUAL),
		PVP("PvP", "PvP", MagneticIcons.CAT_PVP, MagneticModules.Category.PVP),
		QOL("QoL", "QoL", MagneticIcons.CAT_QOL, MagneticModules.Category.QOL),
		COSMETICS("Cosmetics", "Kosmetyki", MagneticIcons.CAT_COSMETICS, null);

		private final String enLabel;
		private final String plLabel;
		public final Identifier icon;
		public final MagneticModules.Category category;

		MainCategory(String enLabel, String plLabel, Identifier icon, MagneticModules.Category category) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
			this.icon = icon;
			this.category = category;
		}

		public String label() {
			return MagneticI18n.tr(this.enLabel, this.plLabel);
		}

		public boolean contains(MagneticModules.ModuleId id) {
			return this == ALL || (this.category != null && id.category == this.category);
		}
	}

	/** Subcategory of a {@link MainCategory}, listed in the left Subcategories panel. */
	private record SubCategory(String enLabel, String plLabel, Predicate<MagneticModules.ModuleId> filter) {
		String label() {
			return MagneticI18n.tr(this.enLabel, this.plLabel);
		}

		static SubCategory of(String en, String pl, MagneticModules.ModuleId... ids) {
			EnumSet<MagneticModules.ModuleId> set = EnumSet.noneOf(MagneticModules.ModuleId.class);
			set.addAll(Arrays.asList(ids));
			return new SubCategory(en, pl, set::contains);
		}
	}

	private static final Map<MainCategory, List<SubCategory>> SUBCATEGORIES = new EnumMap<>(MainCategory.class);

	static {
		SubCategory all = new SubCategory("All", "Wszystkie", id -> true);
		SUBCATEGORIES.put(MainCategory.ALL, List.of(
			all,
			new SubCategory("Enabled", "Włączone", MagneticModules::isEnabled),
			new SubCategory("Disabled", "Wyłączone", id -> !MagneticModules.isEnabled(id)),
			new SubCategory("HUD Widgets", "Widgety HUD", id -> id.hasHudWidget)));
		SUBCATEGORIES.put(MainCategory.HUD, List.of(
			all,
			SubCategory.of("Combat", "Walka",
				MagneticModules.ModuleId.ARMOR_STATUS, MagneticModules.ModuleId.POTION_EFFECTS, MagneticModules.ModuleId.COMBO_COUNTER,
				MagneticModules.ModuleId.REACH_DISPLAY,
				MagneticModules.ModuleId.CPS, MagneticModules.ModuleId.KEYSTROKES, MagneticModules.ModuleId.MOUSE_STROKES,
				MagneticModules.ModuleId.SATURATION_HUD),
			SubCategory.of("World", "Świat",
				MagneticModules.ModuleId.POSITION_HUD, MagneticModules.ModuleId.BIOME_HUD, MagneticModules.ModuleId.BLOCK_ABOVE,
				MagneticModules.ModuleId.DIRECTION_HUD, MagneticModules.ModuleId.FACING_HUD, MagneticModules.ModuleId.DAY_COUNTER,
				MagneticModules.ModuleId.ENTITY_COUNTER, MagneticModules.ModuleId.TNT_COUNTDOWN, MagneticModules.ModuleId.WEATHER_HUD,
				MagneticModules.ModuleId.SPEEDOMETER),
			SubCategory.of("Player", "Gracz",
				MagneticModules.ModuleId.PLAYER_HEAD, MagneticModules.ModuleId.PLAYER_SKIN_PREVIEW),
			SubCategory.of("Info & Media", "Info i media",
				MagneticModules.ModuleId.SYSTEM_WIDGETS, MagneticModules.ModuleId.MEDIA_PLAYER, MagneticModules.ModuleId.CLOCK,
				MagneticModules.ModuleId.SERVER_ADDRESS, MagneticModules.ModuleId.SCREENSHOT_PREVIEW),
			SubCategory.of("Overlays & Custom", "Nakładki i własne",
				MagneticModules.ModuleId.CUSTOM_IMAGE, MagneticModules.ModuleId.CUSTOM_TEXT, MagneticModules.ModuleId.BOSS_BAR,
				MagneticModules.ModuleId.SCOREBOARD_HUD)));
		SUBCATEGORIES.put(MainCategory.VISUAL, List.of(
			all,
			SubCategory.of("World", "Świat",
				MagneticModules.ModuleId.WAYPOINTS, MagneticModules.ModuleId.LOOT_BEAMS, MagneticModules.ModuleId.HITBOXES,
				MagneticModules.ModuleId.BLOCK_HIGHLIGHT, MagneticModules.ModuleId.DYNAMIC_LIGHTS, MagneticModules.ModuleId.ITEM_PHYSICS,
				MagneticModules.ModuleId.NAMETAGS, MagneticModules.ModuleId.TIME_WEATHER_CHANGER),
			SubCategory.of("Effects & Animations", "Efekty i animacje",
				MagneticModules.ModuleId.KILL_EFFECTS, MagneticModules.ModuleId.ARROW_TRAILS, MagneticModules.ModuleId.SPIRIT_WISPS,
				MagneticModules.ModuleId.HAND_GLOW, MagneticModules.ModuleId.PARTICLES, MagneticModules.ModuleId.SMOOTH_VISUALS),
			SubCategory.of("Screen", "Ekran",
				MagneticModules.ModuleId.OVERLAYS, MagneticModules.ModuleId.FULLBRIGHT, MagneticModules.ModuleId.COLOR_SATURATION,
				MagneticModules.ModuleId.MODERN_HOTBAR_INV)));
		SUBCATEGORIES.put(MainCategory.PVP, List.of(
			all,
			SubCategory.of("Combat", "Walka",
				MagneticModules.ModuleId.CUSTOM_CROSSHAIR, MagneticModules.ModuleId.DAMAGE_TINT, MagneticModules.ModuleId.SHIELD_STATUS),
			SubCategory.of("Camera", "Kamera",
				MagneticModules.ModuleId.FREELOOK, MagneticModules.ModuleId.ZOOM, MagneticModules.ModuleId.FOV_CHANGER)));
		SUBCATEGORIES.put(MainCategory.QOL, List.of(
			all,
			SubCategory.of("Gameplay", "Rozgrywka",
				MagneticModules.ModuleId.TOGGLE_SPRINT, MagneticModules.ModuleId.STATUS_EFFECT_BARS, MagneticModules.ModuleId.CONFIRM_DISCONNECT),
			SubCategory.of("Chat", "Czat",
				MagneticModules.ModuleId.CHAT_VISUALS, MagneticModules.ModuleId.AUTOTEXT),
			SubCategory.of("Audio", "Dźwięk",
				MagneticModules.ModuleId.CUSTOM_MUSIC)));
		SUBCATEGORIES.put(MainCategory.COSMETICS, List.of(all));
	}

	private static List<SubCategory> subsFor(MainCategory cat) {
		return SUBCATEGORIES.getOrDefault(cat, List.of());
	}

	private record ClickZone(float x, float y, float w, float h, Runnable action) {
	}

	private record Tooltip(String text, float anchorX, float anchorY, float anchorW) {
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
	/** Remembered across openings so the GUI reopens where the user left it. */
	private static MainCategory activeCategory = MainCategory.ALL;
	private static int activeSubIndex = 0;
	private final MotionEngine.DockPillTrack categoryPill = new MotionEngine.DockPillTrack();
	private Tooltip pendingTooltip = null;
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
		this.categoryPill.reset();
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
		this.panelW = Math.min(this.width - (compact ? 16.0F : 40.0F), 820.0F);
		this.panelH = Math.min(this.height - (compact ? 16.0F : 40.0F), 500.0F);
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

		// ── 7-zone layout ──
		//  [Back]          [breadcrumb ............ Search]
		//  [Subcategories] [Modules                       ]
		//  [Magnetic Set.] [HUD] [Categories              ]
		this.pendingTooltip = null;
		float gap = compact ? 6.0F : 8.0F;
		float railW = Mth.clamp(this.panelW * 0.2F, 112.0F, 150.0F);
		float topH = compact ? 28.0F : 32.0F;
		float bottomH = compact ? 30.0F : 34.0F;
		float mainX = this.panelX + railW + gap;
		float mainW = Math.max(200.0F, this.panelW - railW - gap);
		float bodyY = this.panelY + topH + gap;
		float bodyH = Math.max(110.0F, this.panelH - topH - bottomH - gap * 2.0F);
		float bottomY = bodyY + bodyH + gap;
		boolean cosmetics = this.activeTab == Tab.COSMETICS;

		List<MagneticModules.ModuleId> filtered = this.activeTab == Tab.MODS && this.configModule == null
			? collectFilteredModules()
			: List.of();

		renderBackButton(graphics, regular, bold, mouseX, mouseY, this.panelX, this.panelY, railW, topH, accent);
		renderTopBar(graphics, regular, bold, mouseX, mouseY, mainX, this.panelY, mainW, topH, filtered.size(), accent);

		if (cosmetics) {
			// The Cosmetics overlay brings its own category sidebar, which takes the Subcategories slot
			this.viewX = this.panelX;
			this.viewY = bodyY;
			this.viewW = this.panelW;
			this.viewH = bodyH;
			this.cosmeticsOverlay.render(graphics, mouseX, mouseY, dt, partialTicks, combined,
				this.panelX, bodyY, this.panelW, bodyH, accent);
		} else {
			renderSubcategoryPanel(graphics, regular, bold, mouseX, mouseY, this.panelX, bodyY, railW, bodyH, accent);

			Render2D.drawFrostedGlassPanel(graphics, mainX, bodyY, mainW, bodyH, 14.0F,
				MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
			float inset = compact ? 8.0F : 10.0F;
			float headerH = 0.0F;
			if (this.configModule != null) {
				headerH = renderConfigPanelHeader(graphics, regular, bold, mouseX, mouseY, mainX + inset, bodyY + inset, mainW - inset * 2.0F, accent);
			}
			this.viewX = mainX + inset;
			this.viewY = bodyY + inset + headerH;
			this.viewW = mainW - inset * 2.0F;
			this.viewH = Math.max(20.0F, bodyH - inset * 2.0F - headerH);

			if (this.configModule != null) {
				float scrollY = this.configScroller.update(dt);
				Render2D.pushScissor(graphics, this.viewX, this.viewY, this.viewW, this.viewH);
				renderModuleConfigView(graphics, regular, bold, mouseX, mouseY, scrollY, accent);
				Render2D.popScissor(graphics);
			} else {
				float scrollY = this.scroller.update(dt);
				Render2D.pushScissor(graphics, this.viewX, this.viewY, this.viewW, this.viewH);
				renderModsGrid(graphics, regular, bold, mouseX, mouseY, scrollY, filtered, accent);
				Render2D.popScissor(graphics);
			}
		}

		renderSettingsButton(graphics, regular, bold, mouseX, mouseY, this.panelX, bottomY, railW, bottomH, accent);
		float hudW = compact || mainW < 420.0F ? bottomH : Math.min(96.0F, 34.0F + bold.getWidth("HUD", 8.4F) + 12.0F);
		renderHudEditorButton(graphics, bold, mouseX, mouseY, mainX, bottomY, hudW, bottomH, accent);
		renderCategoriesBar(graphics, regular, bold, mouseX, mouseY, mainX + hudW + gap, bottomY, mainW - hudW - gap, bottomH, accent);

		renderTooltip(graphics, regular, accent);
		graphics.pose().popMatrix();
	}

	// ───────────────────────────── Layout zones ─────────────────────────────

	/** Zone 1 (top-left): context-aware Back – closes the configurator / search / cosmetics, then the GUI. */
	private void renderBackButton(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								  float mouseX, float mouseY, float x, float y, float w, float h, int accent) {
		boolean closes = isTopLevel();
		boolean hov = hit(mouseX, mouseY, x, y, w, h);
		int fill = hov ? (closes ? 0x38EF4444 : MagneticTheme.GLASS_TINT_HOVER) : MagneticTheme.GLASS_TINT;
		int border = hov ? (closes ? 0xAAEF4444 : MagneticTheme.withAlpha(accent, 170)) : MagneticTheme.GLASS_BORDER;
		Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, 9.0F, fill, border);
		Render2D.drawCursorRevealGlow(graphics, x, y, w, h, 9.0F, mouseX, mouseY, hov ? 0.9F : 0.3F);
		float iconSize = Math.min(14.0F, h - 14.0F);
		int fg = hov ? (closes ? 0xFFFCA5A5 : MagneticTheme.TEXT_PRIMARY) : MagneticTheme.TEXT_SECONDARY;
		MagneticIcons.draw(graphics, closes ? MagneticIcons.CLOSE : MagneticIcons.BACK, x + 10.0F, y + (h - iconSize) * 0.5F, iconSize, fg);
		String label = closes ? MagneticI18n.tr("Close", "Zamknij") : MagneticI18n.tr("Back", "Powrót");
		float textX = x + 10.0F + iconSize + 7.0F;
		float size = fitSize(bold, label, 8.8F, 7.0F, x + w - 10.0F - textX);
		bold.drawString(graphics, clip(bold, label, size, x + w - 10.0F - textX), textX, y + (h - size) * 0.5F, size, fg);
		String hint = "Esc";
		float hintW = regular.getWidth(hint, 6.8F);
		if (textX + bold.getWidth(label, size) + 8.0F + hintW < x + w - 9.0F) {
			regular.drawString(graphics, hint, x + w - 9.0F - hintW, y + (h - 6.8F) * 0.5F, 6.8F, MagneticTheme.TEXT_MUTED);
		}
		this.clickZones.add(new ClickZone(x, y, w, h, this::goBack));
	}

	/** Zone 2 (top-right): breadcrumb on the left, real-time module search box on the right. */
	private void renderTopBar(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
							  float mouseX, float mouseY, float x, float y, float w, float h, int shown, int accent) {
		boolean cosmetics = this.activeTab == Tab.COSMETICS;
		float searchW = cosmetics ? 0.0F : Mth.clamp(w * 0.42F, 130.0F, 260.0F);
		float searchX = x + w - searchW;
		float crumbMaxW = w - searchW - (cosmetics ? 0.0F : 12.0F) - 4.0F;

		// Breadcrumb: Category › Subcategory (› Module), with a muted count line under it
		String crumb;
		String sub;
		if (cosmetics) {
			crumb = MainCategory.COSMETICS.label();
			sub = MagneticI18n.tr("Capes, wings and hats synced with the launcher", "Peleryny, skrzydła i czapki z launchera");
		} else if (this.configModule != null) {
			String parent = isSearching() ? MagneticI18n.tr("Search", "Szukaj") : activeCategory.label() + "  ›  " + currentSub().label();
			crumb = parent + "  ›  " + this.configModule.displayName();
			sub = MagneticI18n.tr("Module configurator", "Konfigurator modułu");
		} else if (isSearching()) {
			crumb = MagneticI18n.tr("Search results", "Wyniki wyszukiwania");
			sub = shown + MagneticI18n.tr(" matching modules", " pasujących modułów");
		} else {
			crumb = activeCategory.label() + "  ›  " + currentSub().label();
			sub = MagneticI18n.tr("Showing ", "Pokazano ") + shown + " / " + MagneticModules.ModuleId.values().length;
		}
		float crumbSize = fitSize(bold, crumb, 10.5F, 8.2F, crumbMaxW);
		bold.drawString(graphics, clip(bold, crumb, crumbSize, crumbMaxW), x + 4.0F, y + h * 0.5F - crumbSize - 0.5F, crumbSize, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, clip(regular, sub, 7.2F, crumbMaxW), x + 4.0F, y + h * 0.5F + 2.0F, 7.2F, MagneticTheme.TEXT_SECONDARY);

		if (cosmetics) {
			return;
		}
		boolean hov = hit(mouseX, mouseY, searchX, y, searchW, h);
		Render2D.drawFrostedGlassPanel(graphics, searchX, y, searchW, h, 9.0F,
			hov || this.searchFocused ? MagneticTheme.GLASS_TINT_HOVER : MagneticTheme.GLASS_TINT,
			this.searchFocused ? MagneticTheme.withAlpha(accent, 190) : (hov ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER));
		float iconSize = Math.min(12.0F, h - 14.0F);
		MagneticIcons.draw(graphics, MagneticIcons.SEARCH, searchX + 10.0F, y + (h - iconSize) * 0.5F, iconSize,
			this.searchFocused ? accent : MagneticTheme.TEXT_MUTED);
		boolean hasText = !this.searchField.getText().isEmpty();
		float clearSize = 10.0F;
		float fieldX = searchX + 10.0F + iconSize + 7.0F;
		float fieldW = searchW - (fieldX - searchX) - (hasText ? clearSize + 16.0F : 10.0F);
		this.searchField.render(graphics, regular, fieldX, y + (h - 8.2F) * 0.5F, fieldW, 8.2F,
			MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, MagneticI18n.tr("Search modules...", "Szukaj modułów..."), this.searchFocused);
		this.clickZones.add(new ClickZone(searchX, y, searchW, h, () -> {
			this.searchFocused = true;
			this.searchField.setFocused(true);
		}));
		if (hasText) {
			float cx = searchX + searchW - 10.0F - clearSize;
			float cy = y + (h - clearSize) * 0.5F;
			boolean hovClear = hit(mouseX, mouseY, cx - 4.0F, cy - 4.0F, clearSize + 8.0F, clearSize + 8.0F);
			MagneticIcons.draw(graphics, MagneticIcons.CLOSE, cx, cy, clearSize, hovClear ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_MUTED);
			this.clickZones.add(new ClickZone(cx - 4.0F, cy - 4.0F, clearSize + 8.0F, clearSize + 8.0F, this::clearSearch));
		}
	}

	/** Zone 3 (middle-left): subcategories of the active main category with a gliding selection pill. */
	private void renderSubcategoryPanel(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										float mouseX, float mouseY, float x, float y, float w, float h, int accent) {
		Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, 12.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		MainCategory cat = activeCategory;
		float pad = 7.0F;
		float headY = y + 9.0F;
		MagneticIcons.draw(graphics, cat.icon, x + pad + 3.0F, headY, 12.0F, accent);
		float headMax = w - pad * 2.0F - 20.0F;
		float headSize = fitSize(bold, cat.label(), 9.6F, 7.6F, headMax);
		bold.drawString(graphics, clip(bold, cat.label(), headSize, headMax), x + pad + 21.0F, headY + (12.0F - headSize) * 0.5F, headSize, MagneticTheme.TEXT_PRIMARY);
		Render2D.drawRoundedRect(graphics, x + pad + 2.0F, y + 28.0F, w - pad * 2.0F - 4.0F, 1.0F, 0.5F, 0x16FFFFFF);

		List<SubCategory> subs = subsFor(cat);
		boolean searching = isSearching();
		float listY = y + 34.0F;
		float itemGap = 3.0F;
		float itemH = Mth.clamp((h - 34.0F - pad - (subs.size() - 1) * itemGap) / Math.max(1, subs.size()), 16.0F, 24.0F);
		float itemW = w - pad * 2.0F;
		int selected = Mth.clamp(activeSubIndex, 0, Math.max(0, subs.size() - 1));
		if (!searching && !subs.isEmpty()) {
			this.sidebarPill.setTarget(x + pad, listY + selected * (itemH + itemGap), itemW, itemH);
			Render2D.drawRoundedPanel(graphics, this.sidebarPill.x(), this.sidebarPill.y(), this.sidebarPill.w(), this.sidebarPill.h(), 7.0F,
				MagneticTheme.withAlpha(accent, 44), MagneticTheme.withAlpha(accent, 150));
			Render2D.drawRoundedRect(graphics, this.sidebarPill.x() + 1.5F, this.sidebarPill.y() + 5.0F, 2.0F, this.sidebarPill.h() - 10.0F, 1.0F, accent);
		}
		Render2D.pushScissor(graphics, x, listY - 1.0F, w, h - (listY - y) - pad + 2.0F);
		for (int i = 0; i < subs.size(); i++) {
			SubCategory sub = subs.get(i);
			float iy = listY + i * (itemH + itemGap);
			if (iy + itemH > y + h - 2.0F) {
				break;
			}
			boolean act = !searching && i == selected;
			boolean hov = hit(mouseX, mouseY, x + pad, iy, itemW, itemH);
			if (!act && hov) {
				Render2D.drawRoundedRect(graphics, x + pad, iy, itemW, itemH, 7.0F, 0x1AFFFFFF);
			}
			String count = String.valueOf(countModules(cat, sub));
			float countW = regular.getWidth(count, 7.0F);
			float labelMax = itemW - 20.0F - countW - 6.0F;
			SmoothFontRenderer f = act ? bold : regular;
			float size = fitSize(f, sub.label(), 8.4F, 7.0F, labelMax);
			f.drawString(graphics, clip(f, sub.label(), size, labelMax), x + pad + 10.0F, iy + (itemH - size) * 0.5F, size,
				act || hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
			regular.drawString(graphics, count, x + pad + itemW - 8.0F - countW, iy + (itemH - 7.0F) * 0.5F, 7.0F,
				act ? accent : MagneticTheme.TEXT_MUTED);
			final int idx = i;
			this.clickZones.add(new ClickZone(x + pad, iy, itemW, itemH, () -> selectSubcategory(idx)));
		}
		Render2D.popScissor(graphics);
	}

	/** Header inside the Modules panel while a module's configurator is open (name, description, master toggle). */
	private float renderConfigPanelHeader(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										  float mouseX, float mouseY, float x, float y, float w, int accent) {
		float h = 30.0F;
		MagneticModules.ModuleId id = this.configModule;
		boolean on = MagneticModules.isEnabled(id);
		MotionEngine.ToggleMotion tm = this.toggleMotions.computeIfAbsent(id, k -> new MotionEngine.ToggleMotion(on));
		tm.set(on);
		float swW = 34.0F;
		float swH = 18.0F;
		float swX = x + w - swW - 4.0F;
		boolean hovSw = hit(mouseX, mouseY, swX - 4.0F, y, swW + 8.0F, h);
		MagneticTheme.drawToggleSwitch(graphics, swX, y + (h - swH) * 0.5F - 3.0F, swW, swH, tm.progress(), tm.stretchFactor(), hovSw, accent);
		this.clickZones.add(new ClickZone(swX - 4.0F, y, swW + 8.0F, h, () -> MagneticModules.toggle(id)));
		float maxTw = w - swW - 20.0F;
		float nameSize = fitSize(bold, id.displayName(), 11.0F, 8.5F, maxTw);
		bold.drawString(graphics, clip(bold, id.displayName(), nameSize, maxTw), x + 2.0F, y + 1.0F, nameSize, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, clip(regular, id.description(), 7.4F, maxTw), x + 2.0F, y + 15.0F, 7.4F, MagneticTheme.TEXT_SECONDARY);
		Render2D.drawRoundedRect(graphics, x, y + h, w, 1.0F, 0.5F, 0x16FFFFFF);
		return h + 7.0F;
	}

	/** Zone 5 (bottom-left): opens the global Magnetic client settings. */
	private void renderSettingsButton(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									  float mouseX, float mouseY, float x, float y, float w, float h, int accent) {
		boolean hov = hit(mouseX, mouseY, x, y, w, h);
		Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, 9.0F,
			hov ? MagneticTheme.GLASS_TINT_HOVER : MagneticTheme.GLASS_TINT,
			hov ? MagneticTheme.withAlpha(accent, 170) : MagneticTheme.GLASS_BORDER);
		Render2D.drawCursorRevealGlow(graphics, x, y, w, h, 9.0F, mouseX, mouseY, hov ? 0.9F : 0.3F);
		float iconSize = Math.min(14.0F, h - 14.0F);
		MagneticIcons.draw(graphics, MagneticIcons.SETTINGS, x + 10.0F, y + (h - iconSize) * 0.5F, iconSize,
			hov ? accent : MagneticTheme.TEXT_SECONDARY);
		String label = MagneticI18n.tr("Magnetic Settings", "Ustawienia Magnetic");
		float textX = x + 10.0F + iconSize + 7.0F;
		float maxW = x + w - 8.0F - textX;
		float size = fitSize(bold, label, 8.6F, 6.8F, maxW);
		bold.drawString(graphics, clip(bold, label, size, maxW), textX, y + (h - size) * 0.5F, size,
			hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
		if (hov && bold.getWidth(label, size) > maxW) {
			this.pendingTooltip = new Tooltip(label, x, y, w);
		}
		this.clickZones.add(new ClickZone(x, y, w, h, () -> selectTab(Tab.SETTINGS)));
	}

	/** Zone 6 (bottom, between Settings and Categories): compact HUD positioning button with tooltip. */
	private void renderHudEditorButton(GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
									   float mouseX, float mouseY, float x, float y, float w, float h, int accent) {
		boolean hov = hit(mouseX, mouseY, x, y, w, h);
		Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, 9.0F,
			hov ? MagneticTheme.withAlpha(accent, 40) : MagneticTheme.GLASS_TINT,
			hov ? MagneticTheme.withAlpha(accent, 175) : MagneticTheme.GLASS_BORDER);
		Render2D.drawCursorRevealGlow(graphics, x, y, w, h, 9.0F, mouseX, mouseY, hov ? 0.9F : 0.3F);
		float iconSize = Math.min(14.0F, h - 14.0F);
		int fg = hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY;
		boolean withLabel = w > h + 10.0F;
		if (withLabel) {
			MagneticIcons.draw(graphics, MagneticIcons.HUD_EDITOR, x + 10.0F, y + (h - iconSize) * 0.5F, iconSize, hov ? accent : fg);
			float textX = x + 10.0F + iconSize + 6.0F;
			float maxW = x + w - 8.0F - textX;
			bold.drawString(graphics, clip(bold, "HUD", 8.4F, maxW), textX, y + (h - 8.4F) * 0.5F, 8.4F, fg);
		} else {
			MagneticIcons.drawCentered(graphics, MagneticIcons.HUD_EDITOR, x + w * 0.5F, y + h * 0.5F, iconSize, hov ? accent : fg);
		}
		if (hov) {
			this.pendingTooltip = new Tooltip(MagneticI18n.tr("HUD Editor – rearrange HUD modules", "Edytor HUD – rozmieść moduły HUD"), x, y, w);
		}
		this.clickZones.add(new ClickZone(x, y, w, h, () -> selectTab(Tab.HUD_EDITOR)));
	}

	/** Zone 7 (bottom-right): primary category switcher (PNG icon + label, icon-only when narrow). */
	private void renderCategoriesBar(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									 float mouseX, float mouseY, float x, float y, float w, float h, int accent) {
		Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, 9.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		MainCategory[] cats = MainCategory.values();
		float pad = 4.0F;
		float itemW = (w - pad * 2.0F) / cats.length;
		float itemH = h - pad * 2.0F;
		MainCategory current = this.activeTab == Tab.COSMETICS ? MainCategory.COSMETICS : activeCategory;
		float iconSize = Math.min(13.0F, itemH - 10.0F);
		float labelSize = 8.0F;
		// One shared decision so every item looks the same: labels only if the widest one fits
		float widest = 0.0F;
		for (MainCategory c : cats) {
			widest = Math.max(widest, bold.getWidth(c.label(), labelSize));
		}
		boolean showLabels = iconSize + 5.0F + widest + 14.0F <= itemW;

		this.categoryPill.setTarget(x + pad + current.ordinal() * itemW, y + pad, itemW, itemH);
		Render2D.drawRoundedPanel(graphics, this.categoryPill.x() + 1.0F, this.categoryPill.y(), this.categoryPill.w() - 2.0F, this.categoryPill.h(), 6.5F,
			MagneticTheme.withAlpha(accent, 46), MagneticTheme.withAlpha(accent, 150));
		float indW = Math.max(12.0F, this.categoryPill.w() * 0.36F);
		Render2D.drawRoundedRect(graphics, this.categoryPill.x() + (this.categoryPill.w() - indW) * 0.5F, this.categoryPill.y() + itemH - 2.5F, indW, 2.0F, 1.0F, accent);

		for (int i = 0; i < cats.length; i++) {
			MainCategory c = cats[i];
			float ix = x + pad + i * itemW;
			boolean act = c == current;
			boolean hov = hit(mouseX, mouseY, ix, y + pad, itemW, itemH);
			if (hov && !act) {
				Render2D.drawRoundedRect(graphics, ix + 1.0F, y + pad, itemW - 2.0F, itemH, 6.5F, 0x16FFFFFF);
			}
			int fg = act ? MagneticTheme.TEXT_PRIMARY : (hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
			int iconCol = act ? accent : fg;
			if (showLabels) {
				float lw = bold.getWidth(c.label(), labelSize);
				float total = iconSize + 5.0F + lw;
				float sx = ix + (itemW - total) * 0.5F;
				MagneticIcons.draw(graphics, c.icon, sx, y + (h - iconSize) * 0.5F, iconSize, iconCol);
				(act ? bold : regular).drawString(graphics, c.label(), sx + iconSize + 5.0F, y + (h - labelSize) * 0.5F, labelSize, fg);
			} else {
				MagneticIcons.drawCentered(graphics, c.icon, ix + itemW * 0.5F, y + h * 0.5F, iconSize, iconCol);
				if (hov) {
					this.pendingTooltip = new Tooltip(c.label(), ix, y, itemW);
				}
			}
			this.clickZones.add(new ClickZone(ix, y + pad, itemW, itemH, () -> selectCategory(c)));
		}
	}

	/** Small tooltip pill drawn above its anchor (clamped to the screen). */
	private void renderTooltip(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, int accent) {
		Tooltip tip = this.pendingTooltip;
		if (tip == null) {
			return;
		}
		float size = 7.6F;
		float tw = Math.min(regular.getWidth(tip.text(), size), this.width - 24.0F);
		float w = tw + 16.0F;
		float h = 18.0F;
		float x = Mth.clamp(tip.anchorX() + (tip.anchorW() - w) * 0.5F, 4.0F, this.width - w - 4.0F);
		float y = tip.anchorY() - h - 5.0F;
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 6.0F, 0xF00D0E14, MagneticTheme.withAlpha(accent, 120));
		regular.drawString(graphics, clip(regular, tip.text(), size, tw), x + 8.0F, y + (h - size) * 0.5F, size, MagneticTheme.TEXT_PRIMARY);
	}

	// ───────────────────────────── Navigation ─────────────────────────────

	private boolean isSearching() {
		return this.activeTab == Tab.MODS && !this.searchField.getText().trim().isEmpty();
	}

	/** True when Back has nothing left to step out of and will close the GUI. */
	private boolean isTopLevel() {
		return this.configModule == null && this.activeTab == Tab.MODS && !isSearching() && activeSubIndex == 0;
	}

	private void goBack() {
		if (this.configModule != null) {
			closeConfigView();
		} else if (this.activeTab == Tab.COSMETICS) {
			selectCategory(MainCategory.ALL);
		} else if (isSearching()) {
			clearSearch();
		} else if (activeSubIndex != 0) {
			selectSubcategory(0);
		} else {
			onClose();
		}
	}

	private void clearSearch() {
		this.searchField.setText("");
		this.searchFocused = false;
		this.searchField.setFocused(false);
		this.scroller.reset();
	}

	private void selectCategory(MainCategory c) {
		closeConfigView();
		if (c == MainCategory.COSMETICS) {
			if (this.activeTab != Tab.COSMETICS) {
				selectTab(Tab.COSMETICS);
			}
			return;
		}
		if (activeCategory != c) {
			activeCategory = c;
			activeSubIndex = 0;
			this.sidebarPill.reset();
		}
		this.scroller.reset();
		if (this.activeTab != Tab.MODS) {
			selectTab(Tab.MODS);
		}
	}

	private void selectSubcategory(int idx) {
		closeConfigView();
		if (this.activeTab != Tab.MODS) {
			selectTab(Tab.MODS);
		}
		if (activeSubIndex != idx) {
			activeSubIndex = idx;
			this.scroller.reset();
		}
		if (isSearching()) {
			clearSearch();
		}
	}

	private static SubCategory currentSub() {
		List<SubCategory> subs = subsFor(activeCategory);
		return subs.get(Mth.clamp(activeSubIndex, 0, subs.size() - 1));
	}

	private List<MagneticModules.ModuleId> collectFilteredModules() {
		String q = this.searchField.getText().trim().toLowerCase(Locale.ROOT);
		List<MagneticModules.ModuleId> list = new ArrayList<>();
		SubCategory sub = currentSub();
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			if (!q.isEmpty()) {
				// Search is global: it ignores the selected category so nothing is ever "hidden"
				if (id.displayName().toLowerCase(Locale.ROOT).contains(q)
					|| id.description().toLowerCase(Locale.ROOT).contains(q)
					|| id.category.label().toLowerCase(Locale.ROOT).contains(q)) {
					list.add(id);
				}
			} else if (activeCategory.contains(id) && sub.filter().test(id)) {
				list.add(id);
			}
		}
		return list;
	}

	private static int countModules(MainCategory cat, SubCategory sub) {
		int c = 0;
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			if (cat.contains(id) && sub.filter().test(id)) c++;
		}
		return c;
	}

	/** Largest font size in [minSize, baseSize] at which {@code text} fits {@code maxW} (callers still clip below min). */
	private static float fitSize(SmoothFontRenderer font, String text, float baseSize, float minSize, float maxW) {
		float w = font.getWidth(text, baseSize);
		if (w <= maxW || w <= 0.0F) {
			return baseSize;
		}
		return Math.max(minSize, baseSize * maxW / w);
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
				hovGear ? 0x30FFFFFF : 0x16FFFFFF, hovGear ? MagneticTheme.withAlpha(accent, 160) : OBSIDIAN_BORDER);
			MagneticIcons.drawCentered(graphics, MagneticIcons.SETTINGS, gearX + 11.0F, gearY + 11.0F, 12.0F,
				hovGear ? accent : MagneticTheme.TEXT_SECONDARY);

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
						regular.drawString(graphics, clip(regular, name, 7.6F, cw - 16.0F), cx + 8.0F, curY + 6.5F, 7.6F, MagneticTheme.TEXT_PRIMARY);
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
				float vW = bold.getWidth(vStr, 8.2F);
				regular.drawString(graphics, clip(regular, sd.label(), 8.2F, w - vW - 30.0F), x + 10.0F, y + 7.0F, 8.2F, MagneticTheme.TEXT_PRIMARY);
				bold.drawString(graphics, vStr, x + w - vW - 10.0F, y + 7.0F, 8.2F, accent);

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
					MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, MagneticI18n.tr("Type text...", "Wpisz tekst..."), foc);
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
					String themeLbl = MagneticI18n.tr("Theme", "Motyw");
					regular.drawString(graphics, clip(regular, themeLbl, 7.2F, bw - 8.0F), sx + (bw - Math.min(bw - 8.0F, regular.getWidth(themeLbl, 7.2F))) * 0.5F, y + 13.0F, 7.2F, MagneticTheme.TEXT_PRIMARY);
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
