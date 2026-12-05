package com.example.client.ui;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.MagneticKeybinds;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.visual.WaypointManager;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.system.CustomMusicManager;
import com.mojang.blaze3d.Blaze3D;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.packs.PackSelectionModel;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.language.LanguageInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.component.ResolvableProfile;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Fullscreen Liquid Glass / Obsidian Minimalist Client Settings Screen:
 * 1) Bottom centered pill dock (main categories) sliding up & stretching from a capsule in 180 ms
 * 2) Left vertical blurred subcategory rail sliding from the left edge
 * 3) Compact blurred search field positioned directly above the top-left corner of the main window
 * 4) Centered blurred main window morphing from a Liquid Glass sphere into a rounded container,
 *    with directional crossfade + slide transitions on category/subcategory changes and full momentum scrolling.
 */
public class MagneticOptionsScreen extends Screen {
	public enum Category {
		GENERAL("General", "Ogólne",
			List.of("Appearance & Glass", "Gameplay & Display", "Sound", "Language & Font", "Resource Packs", "Chat & Accessibility"),
			List.of("Wygląd i Szkło", "Rozgrywka i Ekran", "Dźwięk", "Język i Czcionka", "Paczki Zasobów", "Czat i Dostępność")),
		MODULES("Modules / HUD", "Moduły / HUD",
			List.of("All (" + MagneticModules.ModuleId.values().length + ")", "HUD", "Visual", "PvP", "QoL"),
			List.of("Wszystkie (" + MagneticModules.ModuleId.values().length + ")", "HUD", "Wizualne", "PvP", "QoL")),
		WAYPOINTS("Waypoints", "Waypointy",
			List.of("List & Quick Add", "3D Settings"),
			List.of("Lista i Dodawanie", "Ustawienia 3D")),
		CAPES("Cosmetics", "Peleryny",
			List.of("3D Cosmetics", "Skin Layers"),
			List.of("Kosmetyki 3D", "Warstwy skina")),
		MUSIC("Music", "Muzyka",
			List.of("Custom Music", "Biomes & Folders"),
			List.of("Custom Music", "Biomy i Foldery")),
		OPTIMIZATION("Optimization", "Optymalizacja",
			List.of("Performance & Video", "Sodium & Iris", "Fabric Mods"),
			List.of("Wydajność i Wideo", "Sodium & Iris", "Mody Fabric")),
		KEYS("Controls", "Klawisze",
			List.of("Keybinds", "Mouse & Movement"),
			List.of("Przypisania klawiszy", "Mysz i Ruch"));

		private final String enLabel;
		private final String plLabel;
		private final List<String> enSubCategories;
		private final List<String> plSubCategories;

		Category(String enLabel, String plLabel, List<String> enSubCategories, List<String> plSubCategories) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
			this.enSubCategories = enSubCategories;
			this.plSubCategories = plSubCategories;
		}

		public String label() {
			return MagneticI18n.tr(this.enLabel, this.plLabel);
		}

		public List<String> subCategories() {
			return MagneticI18n.isPolish() ? this.plSubCategories : this.enSubCategories;
		}
	}

	private static final int GLASS_DARK_TINT = MagneticTheme.GLASS_TINT;
	private static final int GLASS_DARK_BORDER = MagneticTheme.GLASS_BORDER;
	private static final int OBSIDIAN_CARD = MagneticTheme.ITEM_BG;
	private static final int OBSIDIAN_CARD_HOVER = MagneticTheme.ITEM_BG_HOVER;
	private static final int OBSIDIAN_BORDER = MagneticTheme.GLASS_BORDER;

	private static final int[] WAYPOINT_SWATCHES = {
		0xFF38BDF8, 0xFF4ADE80, 0xFFFACC15, 0xFFF97316, 0xFFFB7185, 0xFFC084FC, 0xFFF4F4F5
	};

	private static final DateTimeFormatter TIME_HM = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter TIME_SEC = DateTimeFormatter.ofPattern(":ss");
	private static final DateTimeFormatter DATE_EN = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.US);
	private static final DateTimeFormatter DATE_PL = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.forLanguageTag("pl-PL"));

	private final Screen lastScreen;
	private final List<ClickZone> clickZones = new ArrayList<>();
	private final List<SliderTrack> sliderTracks = new ArrayList<>();
	private final SingleLineTextField filterField = new SingleLineTextField("", 40);
	private final SingleLineTextField waypointNameField = new SingleLineTextField(MagneticI18n.tr("New Waypoint", "Nowy Punkt"), 28);
	private final Map<String, MotionEngine.ToggleMotion> toggleMotions = new HashMap<>();
	private final Map<String, MotionEngine.TimedValue> sliderMotions = new HashMap<>();
	private final Map<MagneticModules.ModuleId, MotionEngine.ToggleMotion> moduleToggleMotions = new EnumMap<>(MagneticModules.ModuleId.class);

	private Category activeCategory = Category.GENERAL;
	private int activeSubIndex = 0;

	// Directional crossfade + slide transitions (like Singleplayer/Multiplayer)
	private Category outgoingCategory = null;
	private int outgoingSubIndex = 0;
	private float outgoingScrollY = 0.0F;
	private float slideDirX = 1.0F;
	private float slideDirY = 0.0F;
	private final MotionEngine.TimedValue outgoingAnim = new MotionEngine.TimedValue(0.0F);
	private final MotionEngine.TimedValue incomingAnim = new MotionEngine.TimedValue(1.0F);

	// 180 ms Hz-synchronized container animations
	private final MotionEngine.TimedValue openMorphAnim = new MotionEngine.TimedValue(0.0F);
	private final MotionEngine.TimedValue leftRailHeightAnim = new MotionEngine.TimedValue(120.0F);
	private final MotionEngine.DockPillTrack bottomDockPill = new MotionEngine.DockPillTrack();
	private final MotionEngine.DockPillTrack leftDockPill = new MotionEngine.DockPillTrack();
	private final MotionEngine.MomentumScroller scroller = new MotionEngine.MomentumScroller();
	private final MotionEngine.MomentumScroller leftRailScroller = new MotionEngine.MomentumScroller();
	private float scrollY = 0.0F;
	private float leftRailScrollY = 0.0F;
	private boolean closing = false;

	private boolean filterFocused = false;
	private boolean waypointNameFocused = false;
	private int waypointSelectedColor = 0xFF38BDF8;

	// Viewport geometry
	private float wsBoundsX, wsBoundsY, wsBoundsW, wsBoundsH;
	private float leftRailBoundsX, leftRailBoundsY, leftRailBoundsW, leftRailBoundsH;
	private boolean draggingScrollbar = false;
	private float scrollbarTrackY = 0.0F;
	private float scrollbarTrackH = 1.0F;
	private float scrollbarMax = 0.0F;

	private int draggingSliderId = -1;
	private DropdownState openDropdown = null;
	private float openDropdownMenuX, openDropdownMenuY, openDropdownMenuW, openDropdownMenuH;
	private KeyMapping listeningKey = null;
	private boolean listeningClickGuiKey = false;

	// Pack manager state
	private PackSelectionModel packModel;
	private final List<PackSelectionModel.Entry> selectedPacks = new ArrayList<>();
	private final List<PackSelectionModel.Entry> availablePacks = new ArrayList<>();
	private final Map<String, Identifier> packIcons = new HashMap<>();
	private boolean packsDirty = false;

	// Mods & Sodium cache
	private List<ModContainer> allMods = new ArrayList<>();
	private List<SodiumOptionsBridge.BridgedPage> sodiumPages = List.of();

	public MagneticOptionsScreen(Screen lastScreen) {
		this(lastScreen, Category.GENERAL, 0);
	}

	public MagneticOptionsScreen(Screen lastScreen, Category initialCategory) {
		this(lastScreen, initialCategory, 0);
	}

	public MagneticOptionsScreen(Screen lastScreen, Category initialCategory, int initialSubIndex) {
		super(Component.literal(MagneticI18n.tr("Client Settings", "Ustawienia klienta")));
		this.lastScreen = lastScreen;
		this.activeCategory = initialCategory != null ? initialCategory : Category.GENERAL;
		this.activeSubIndex = Mth.clamp(initialSubIndex, 0, Math.max(0, this.activeCategory.subCategories().size() - 1));
	}

	public static MagneticOptionsScreen openWaypoints(Screen parent) {
		return new MagneticOptionsScreen(parent, Category.WAYPOINTS, 0);
	}

	@Override
	protected void init() {
		super.init();
		Render2D.warmup();
		SmoothFontRenderer.warmup();
		MagneticModules.ensureLoaded();
		this.closing = false;
		this.openMorphAnim.snap(0.0F);
		this.openMorphAnim.setTarget(1.0F);
		this.incomingAnim.snap(1.0F);
		this.outgoingAnim.snap(0.0F);
		this.outgoingCategory = null;
		this.bottomDockPill.reset();
		this.leftDockPill.reset();
		this.scroller.reset();
		this.leftRailScroller.reset();
		float initSubH = 16.0F + this.activeCategory.subCategories().size() * 29.0F;
		this.leftRailHeightAnim.snap(initSubH);
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			this.moduleToggleMotions.put(id, new MotionEngine.ToggleMotion(MagneticModules.isEnabled(id)));
		}
		initPackModel();
		this.allMods = new ArrayList<>(FabricLoader.getInstance().getAllMods());
		this.allMods.sort(Comparator.comparing(m -> m.getMetadata().getName().toLowerCase(Locale.ROOT)));
		this.sodiumPages = SodiumOptionsBridge.extractPages();
	}

	private void initPackModel() {
		try {
			this.packModel = new PackSelectionModel(
				entry -> refreshPackLists(),
				this::getPackIcon,
				this.minecraft.getResourcePackRepository(),
				repo -> this.minecraft.options.updateResourcePacks(repo)
			);
			refreshPackLists();
		} catch (Throwable ignored) {
		}
	}

	private Identifier getPackIcon(Pack pack) {
		return this.packIcons.computeIfAbsent(pack.getId(), id -> loadPackIcon(pack));
	}

	private Identifier loadPackIcon(Pack pack) {
		Identifier loaded = com.example.client.compat.McCompat.loadPackIcon(pack, this.minecraft);
		return loaded != null ? loaded : Identifier.withDefaultNamespace("textures/misc/unknown_pack.png");
	}

	private void refreshPackLists() {
		if (this.packModel == null) return;
		this.selectedPacks.clear();
		this.availablePacks.clear();
		this.packModel.getSelected().forEach(this.selectedPacks::add);
		this.packModel.getUnselected().forEach(this.availablePacks::add);
	}

	@Override
	public void removed() {
		this.filterFocused = false;
		this.filterField.setFocused(false);
		this.waypointNameFocused = false;
		this.waypointNameField.setFocused(false);
		if (this.minecraft != null && this.minecraft.options != null) {
			this.minecraft.options.save();
		}
		MagneticModules.save();
		super.removed();
	}

	@Override
	public void onClose() {
		if (!this.closing) {
			this.closing = true;
			this.filterFocused = false;
			this.filterField.setFocused(false);
			this.waypointNameFocused = false;
			this.waypointNameField.setFocused(false);
			this.openDropdown = null;
			this.openMorphAnim.setTarget(0.0F);
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
		float dt = MotionEngine.beginFrame();
		Render2D.setCursorPos(mouseX, mouseY);
		float morph = this.openMorphAnim.get();
		if (this.closing && morph <= 0.02F) {
			if (this.minecraft != null) {
				this.minecraft.options.save();
				MagneticModules.save();
				if (this.packsDirty && this.packModel != null) {
					this.packsDirty = false;
					this.packModel.commit();
				}
				com.example.client.compat.McCompat.setScreen(this.minecraft, this.lastScreen);
			}
			return;
		}

		this.clickZones.clear();
		this.sliderTracks.clear();
		this.scrollbarMax = 0.0F;

		LauncherBridge.BridgeState bridge = LauncherBridge.getCachedState();
		int accentColor = MagneticTheme.resolveAccentColor(bridge);

		// ── 1. Clean 3D Scene / Panorama + Single Blur Capture (zero double blur) ──
		if (this.minecraft.level == null) {
			this.extractPanorama(graphics, partialTicks);
		}
		graphics.nextStratum();
		// Populates subtleTarget & strongTarget cleanly in MagneticBlurRenderer without blurring the full backdrop twice
		graphics.blurBeforeThisStratum();
		int backdropAlpha = Math.round(morph * 94.0F);
		graphics.fill(0, 0, this.width, this.height, (backdropAlpha << 24) | 0x06080E);
		graphics.nextStratum();

		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		boolean compact = this.height < 420 || this.width < 720;
		float margin = compact ? 10.0F : 16.0F;
		float topY = compact ? 8.0F : 12.0F;
		float bottomPad = compact ? 10.0F : 14.0F;

		// Subtle Top-Left < BACK & Top-Right Modern Clock (clean Obsidian cards so 4 glass containers pop cleanly)
		float backW = compact ? 88.0F : 98.0F;
		float backH = compact ? 26.0F : 28.0F;
		boolean hovBack = this.openDropdown == null && hit(mouseX, mouseY, margin, topY, backW, backH);
		Render2D.drawRoundedPanel(graphics, margin, topY, backW, backH, 8.0F,
			hovBack ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD,
			hovBack ? MagneticTheme.withAlpha(accentColor, 175) : OBSIDIAN_BORDER);
		String backTxt = MagneticI18n.tr("< BACK", "< POWRÓT");
		float btw = bold.getWidth(backTxt, 8.8F);
		bold.drawString(graphics, backTxt, margin + (backW - btw) * 0.5F, topY + (backH - 8.8F) * 0.5F, 8.8F,
			hovBack ? accentColor : MagneticTheme.TEXT_PRIMARY);
		this.clickZones.add(new ClickZone(margin, topY, backW, backH, this::onClose));

		float clockW = compact ? 114.0F : 128.0F;
		float clockH = compact ? 34.0F : 38.0F;
		renderClockCard(graphics, regular, bold, this.width - margin - clockW, topY, clockW, clockH, compact, accentColor);

		// ── ELEMENT 1: Bottom Centered Category Pill Dock (slides up + stretches from capsule in 180 ms) ──
		Category[] cats = Category.values();
		float dockH = compact ? 32.0F : 36.0F;
		float dockFsz = compact ? 8.0F : 8.8F;
		float pillGap = 4.0F;
		float[] catW = new float[cats.length];
		float fullDockW = 14.0F;
		for (int i = 0; i < cats.length; i++) {
			catW[i] = bold.getWidth(cats[i].label(), dockFsz) + (compact ? 16.0F : 22.0F);
			fullDockW += catW[i] + (i > 0 ? pillGap : 0.0F);
		}
		float dockScale = Math.min(1.0F, (this.width - margin * 2.0F) / Math.max(1.0F, fullDockW));
		fullDockW *= dockScale;
		float targetDockY = this.height - bottomPad - dockH;
		float curDockW = Mth.lerp(morph, dockH, fullDockW);
		float curDockY = Mth.lerp(morph, this.height + 16.0F, targetDockY);
		float curDockX = (this.width - curDockW) * 0.5F;

		Render2D.drawFrostedGlassPanel(graphics, curDockX, curDockY, curDockW, dockH, dockH * 0.5F,
			GLASS_DARK_TINT, GLASS_DARK_BORDER, true);

		if (morph > 0.35F) {
			Render2D.pushScissor(graphics, curDockX + 4.0F, curDockY, Math.max(0.0F, curDockW - 8.0F), dockH);
			float btnY = curDockY + 4.0F;
			float btnH = dockH - 8.0F;
			float cx = (this.width - fullDockW) * 0.5F + 7.0F * dockScale;

			float ax = cx;
			float aw = catW[0] * dockScale;
			float tmpX = cx;
			for (int i = 0; i < cats.length; i++) {
				float w = catW[i] * dockScale;
				if (cats[i] == this.activeCategory) {
					ax = tmpX;
					aw = w;
					break;
				}
				tmpX += w + pillGap * dockScale;
			}
			this.bottomDockPill.setTarget(ax, btnY, aw, btnH);
			float bx = this.bottomDockPill.x();
			float byPill = this.bottomDockPill.y();
			float bw = this.bottomDockPill.w();
			float bh = this.bottomDockPill.h();
			Render2D.drawRoundedPanel(graphics, bx, byPill, bw, bh, 7.0F,
				MagneticTheme.withAlpha(accentColor, 46), MagneticTheme.withAlpha(accentColor, 155));
			float indW = Math.max(14.0F, bw * 0.45F);
			Render2D.drawRoundedRect(graphics, bx + (bw - indW) * 0.5F, byPill + bh - 2.5F, indW, 2.0F, 1.0F, accentColor);

			for (int i = 0; i < cats.length; i++) {
				Category c = cats[i];
				float w = catW[i] * dockScale;
				boolean act = this.activeCategory == c;
				boolean hov = this.openDropdown == null && hit(mouseX, mouseY, cx, btnY, w, btnH);
				SmoothFontRenderer f = act ? bold : regular;
				float tw = f.getWidth(c.label(), dockFsz);
				float th = f.getLineHeight(dockFsz);
				int col = act ? MagneticTheme.TEXT_PRIMARY : (hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
				f.drawString(graphics, c.label(), cx + (w - tw) * 0.5F, btnY + (btnH - th) * 0.5F - 0.5F, dockFsz,
					Render2D.multiplyAlpha(col, Mth.clamp((morph - 0.35F) / 0.45F, 0.0F, 1.0F)));
				this.clickZones.add(new ClickZone(cx, btnY, w, btnH, () -> switchCategory(c)));
				cx += w + pillGap * dockScale;
			}
			Render2D.popScissor(graphics);
		}

		// ── Shared Screen Targets for Main Window, Top-Left Search Bar & Left Subcategory Rail ──
		float leftRailW = compact ? 132.0F : 154.0F;
		float gapLeft = compact ? 14.0F : 22.0F;
		float searchH = 26.0F;
		float searchGap = 8.0F;

		float topSafe = topY + Math.max(backH, clockH) + 6.0F;
		float bottomSafe = targetDockY - 12.0F;
		float availVert = Math.max(190.0F, bottomSafe - topSafe - searchH - searchGap);
		float targetMainH = Math.min(availVert, compact ? 320.0F : 420.0F);
		float minMainX = margin + leftRailW + gapLeft;
		float availW = Math.max(260.0F, this.width - minMainX - margin);
		float targetMainW = Math.min(availW, compact ? 540.0F : 660.0F);
		float targetMainX = Math.max(minMainX, (this.width - targetMainW) * 0.5F);
		float targetMainY = topSafe + searchH + searchGap + Math.max(0.0F, (availVert - targetMainH) * 0.5F);

		// ── ELEMENT 2: Left Vertical Subcategory Rail (slides in smoothly from left edge) ──
		List<String> subs = this.activeCategory.subCategories();
		float subItemH = compact ? 25.0F : 28.0F;
		float subGap = 4.0F;
		float desiredRailH = Math.min(targetMainH, 16.0F + subs.size() * (subItemH + subGap) - subGap);
		this.leftRailHeightAnim.setTarget(desiredRailH);
		float curRailH = Mth.clamp(this.leftRailHeightAnim.get(), 48.0F, targetMainH);

		float targetRailX = margin;
		float curRailX = Mth.lerp(morph, -leftRailW - 24.0F, targetRailX);
		float curRailY = targetMainY + (targetMainH - curRailH) * 0.5F;

		Render2D.drawFrostedGlassPanel(graphics, curRailX, curRailY, leftRailW, curRailH, 14.0F,
			GLASS_DARK_TINT, GLASS_DARK_BORDER, true);

		this.leftRailBoundsX = curRailX + 7.0F;
		this.leftRailBoundsY = curRailY + 8.0F;
		this.leftRailBoundsW = leftRailW - 14.0F;
		this.leftRailBoundsH = Math.max(24.0F, curRailH - 16.0F);
		float totalRailContent = subs.size() * (subItemH + subGap) - subGap;
		this.leftRailScroller.setMaxScroll(Math.max(0.0F, totalRailContent - this.leftRailBoundsH));
		this.leftRailScrollY = this.leftRailScroller.update(dt);

		if (morph > 0.35F) {
			float subAlpha = Mth.clamp((morph - 0.35F) / 0.45F, 0.0F, 1.0F);
			int safeSubIdx = Mth.clamp(this.activeSubIndex, 0, Math.max(0, subs.size() - 1));
			Render2D.pushScissor(graphics, this.leftRailBoundsX - 2.0F, this.leftRailBoundsY, this.leftRailBoundsW + 4.0F, this.leftRailBoundsH);

			float activeSubY = this.leftRailBoundsY - this.leftRailScrollY + safeSubIdx * (subItemH + subGap);
			this.leftDockPill.setTarget(this.leftRailBoundsX, activeSubY, this.leftRailBoundsW, subItemH);
			Render2D.drawRoundedPanel(graphics, this.leftDockPill.x(), this.leftDockPill.y(),
				this.leftDockPill.w(), this.leftDockPill.h(), 8.0F,
				MagneticTheme.withAlpha(accentColor, Math.round(44 * subAlpha)),
				MagneticTheme.withAlpha(accentColor, Math.round(160 * subAlpha)));

			float subFsz = compact ? 8.0F : 8.5F;
			for (int i = 0; i < subs.size(); i++) {
				float by = this.leftRailBoundsY - this.leftRailScrollY + i * (subItemH + subGap);
				if (by + subItemH < this.leftRailBoundsY || by > this.leftRailBoundsY + this.leftRailBoundsH) continue;
				boolean act = safeSubIdx == i;
				boolean inRail = this.openDropdown == null && hit(mouseX, mouseY, this.leftRailBoundsX, this.leftRailBoundsY, this.leftRailBoundsW, this.leftRailBoundsH);
				boolean hov = inRail && hit(mouseX, mouseY, this.leftRailBoundsX, by, this.leftRailBoundsW, subItemH);
				if (!act && hov) {
					Render2D.drawRoundedRect(graphics, this.leftRailBoundsX, by, this.leftRailBoundsW, subItemH, 8.0F, 0x18FFFFFF);
				}
				SmoothFontRenderer f = act ? bold : regular;
				String lbl = clip(f, subs.get(i), subFsz, this.leftRailBoundsW - 14.0F);
				int col = act ? MagneticTheme.TEXT_PRIMARY : (hov ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
				f.drawString(graphics, lbl, this.leftRailBoundsX + 8.0F, by + (subItemH - subFsz) * 0.5F, subFsz,
					Render2D.multiplyAlpha(col, subAlpha));

				float y0 = Math.max(by, this.leftRailBoundsY);
				float y1 = Math.min(by + subItemH, this.leftRailBoundsY + this.leftRailBoundsH);
				if (y1 > y0) {
					final int targetIdx = i;
					this.clickZones.add(new ClickZone(this.leftRailBoundsX, y0, this.leftRailBoundsW, y1 - y0,
						() -> switchSubCategory(targetIdx)));
				}
			}
			Render2D.popScissor(graphics);
		}

		// ── ELEMENT 3: Compact Search Bar Directly Above Top-Left Corner of Main Window ──
		float targetSearchW = Math.min(246.0F, targetMainW * 0.48F);
		float curSearchW = Mth.lerp(morph, searchH, targetSearchW);
		float targetSearchY = targetMainY - searchH - searchGap;
		float curSearchY = Mth.lerp(morph, targetMainY, targetSearchY);

		Render2D.drawFrostedGlassPanel(graphics, targetMainX, curSearchY, curSearchW, searchH, searchH * 0.5F,
			GLASS_DARK_TINT,
			this.filterFocused ? MagneticTheme.withAlpha(accentColor, 200) : GLASS_DARK_BORDER, true);

		if (morph > 0.45F) {
			String queryTrim = this.filterField.getText().trim();
			float clearReserve = queryTrim.isEmpty() ? 0.0F : 18.0F;
			this.filterField.render(graphics, regular, targetMainX + 12.0F, curSearchY + 7.5F,
				curSearchW - 22.0F - clearReserve, 8.2F,
				MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor,
				MagneticI18n.tr("Search settings...", "Szukaj w opcjach..."), this.filterFocused);
			this.clickZones.add(new ClickZone(targetMainX, curSearchY, curSearchW - clearReserve, searchH, () -> {
				this.openDropdown = null;
				this.waypointNameFocused = false;
				this.waypointNameField.setFocused(false);
				this.filterFocused = true;
				this.filterField.setFocused(true);
			}));
			if (!queryTrim.isEmpty()) {
				float clrX = targetMainX + curSearchW - 20.0F;
				boolean hovClr = hit(mouseX, mouseY, clrX, curSearchY, 20.0F, searchH);
				bold.drawString(graphics, "×", clrX + 5.0F, curSearchY + 7.5F, 9.0F,
					hovClr ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_MUTED);
				this.clickZones.add(new ClickZone(clrX, curSearchY, 20.0F, searchH, () -> {
					this.filterField.setText("");
					this.scroller.scrollToTop();
					this.filterFocused = true;
					this.filterField.setFocused(true);
				}));
			}
		}

		// ── ELEMENT 4: Centered Liquid Glass Morph Main Window (sphere/pill -> rounded rectangle in 180 ms) ──
		float mainCx = targetMainX + targetMainW * 0.5F;
		float mainCy = targetMainY + targetMainH * 0.5F;
		float curMainW = Mth.lerp(morph, 38.0F, targetMainW);
		float curMainH = Mth.lerp(morph, 38.0F, targetMainH);
		float curMainX = mainCx - curMainW * 0.5F;
		float curMainY = mainCy - curMainH * 0.5F;
		float curMainRadius = Mth.lerp(morph, 19.0F, 16.0F);

		Render2D.drawFrostedGlassPanel(graphics, curMainX, curMainY, curMainW, curMainH, curMainRadius,
			GLASS_DARK_TINT, GLASS_DARK_BORDER, true);

		if (morph > 0.45F) {
			// Window header strip
			float hdrH = 30.0F;
			float padX = 14.0F;
			float padY = 10.0F;
			String subName = subs.get(Mth.clamp(this.activeSubIndex, 0, Math.max(0, subs.size() - 1)));
			String q = this.filterField.getText().trim();
			String hdrTitle = q.isEmpty()
				? (this.activeCategory.label() + "  /  " + subName)
				: (MagneticI18n.tr("Search: \"", "Wyszukiwanie: \"") + q + "\"");
			bold.drawString(graphics, clip(bold, hdrTitle, 10.5F, targetMainW - 220.0F),
				targetMainX + padX, targetMainY + padY + 4.0F, 10.5F, MagneticTheme.TEXT_PRIMARY);

			String sig = "Minecraft " + SharedConstants.getCurrentVersion().name() + " • Magnetic Client";
			float sigW = regular.getWidth(sig, 7.2F);
			regular.drawString(graphics, sig, targetMainX + targetMainW - padX - sigW, targetMainY + padY + 6.5F,
				7.2F, MagneticTheme.TEXT_MUTED);
			Render2D.drawRoundedRect(graphics, targetMainX + padX, targetMainY + padY + hdrH - 3.0F,
				targetMainW - padX * 2.0F, 1.0F, 0.0F, OBSIDIAN_BORDER);

			this.wsBoundsX = targetMainX + padX;
			this.wsBoundsY = targetMainY + padY + hdrH + 4.0F;
			this.wsBoundsW = targetMainW - padX * 2.0F;
			this.wsBoundsH = Math.max(60.0F, (targetMainY + targetMainH - 10.0F) - this.wsBoundsY);
			this.scrollY = this.scroller.update(dt);

			Render2D.pushScissor(graphics, this.wsBoundsX, this.wsBoundsY, this.wsBoundsW, this.wsBoundsH);

			// Outgoing slide + fade transition
			float outT = this.outgoingAnim.get();
			if (this.outgoingCategory != null && outT > 0.02F) {
				float travel = 46.0F * (1.0F - outT);
				float ox = -this.slideDirX * travel;
				float oy = -this.slideDirY * travel;
				graphics.pose().pushMatrix();
				graphics.pose().translate(ox, oy);
				renderWorkspaceFor(graphics, regular, bold, mouseX, mouseY, accentColor,
					this.outgoingCategory, this.outgoingSubIndex, this.outgoingScrollY, outT, false);
				graphics.pose().popMatrix();
			} else if (outT <= 0.02F) {
				this.outgoingCategory = null;
			}

			// Incoming slide + fade transition
			float inT = this.incomingAnim.get();
			float inTravel = 46.0F * (1.0F - inT);
			float ix = this.slideDirX * inTravel;
			float iy = this.slideDirY * inTravel;
			graphics.pose().pushMatrix();
			graphics.pose().translate(ix, iy);
			renderWorkspaceFor(graphics, regular, bold, mouseX - ix, mouseY - iy, accentColor,
				this.activeCategory, this.activeSubIndex, this.scrollY, inT, true);
			graphics.pose().popMatrix();

			Render2D.popScissor(graphics);

			if (this.openDropdown != null) {
				renderDropdownMenu(graphics, regular, bold, mouseX, mouseY, accentColor);
			}
		}

		// Compact Player Badge bottom-left (kept clean outside dock bounds on wider viewports)
		if (morph > 0.55F && (curDockX - margin) >= 120.0F) {
			ResolvableProfile activeProfile = buildActiveProfile(bridge);
			String username = getActiveUsername();
			float pH = 26.0F;
			float pY = targetDockY + (dockH - pH) * 0.5F;
			int faceSz = 16;
			float pW = Math.min(curDockX - margin - 10.0F, faceSz + 20.0F + bold.getWidth(username, 8.2F));
			Render2D.drawRoundedPanel(graphics, margin, pY, pW, pH, 8.0F, OBSIDIAN_CARD, OBSIDIAN_BORDER);
			com.example.client.compat.McCompat.extractPlayerFace(this.minecraft, graphics, activeProfile, Math.round(margin + 5.0F), Math.round(pY + 5.0F), faceSz);
			bold.drawString(graphics, clip(bold, username, 8.2F, pW - faceSz - 16.0F),
				margin + faceSz + 10.0F, pY + 8.5F, 8.2F, MagneticTheme.TEXT_PRIMARY);
		}
	}

	private void switchCategory(Category next) {
		if (next == null || next == this.activeCategory) {
			return;
		}
		this.outgoingCategory = this.activeCategory;
		this.outgoingSubIndex = this.activeSubIndex;
		this.outgoingScrollY = this.scrollY;
		this.slideDirX = next.ordinal() > this.activeCategory.ordinal() ? 1.0F : -1.0F;
		this.slideDirY = 0.0F;
		this.outgoingAnim.snap(1.0F);
		this.outgoingAnim.setTarget(0.0F);
		this.incomingAnim.snap(0.0F);
		this.incomingAnim.setTarget(1.0F);

		this.activeCategory = next;
		this.activeSubIndex = 0;
		this.scroller.reset();
		this.leftRailScroller.reset();
		this.leftDockPill.reset();
		this.filterField.setText("");
		this.filterFocused = false;
		this.filterField.setFocused(false);
		this.waypointNameFocused = false;
		this.waypointNameField.setFocused(false);
		this.openDropdown = null;
		this.listeningKey = null;
		this.listeningClickGuiKey = false;
		if (next == Category.GENERAL) {
			initPackModel();
		}
	}

	private void switchSubCategory(int nextSub) {
		int maxSub = Math.max(0, this.activeCategory.subCategories().size() - 1);
		int clamped = Mth.clamp(nextSub, 0, maxSub);
		if (clamped == this.activeSubIndex) {
			return;
		}
		this.outgoingCategory = this.activeCategory;
		this.outgoingSubIndex = this.activeSubIndex;
		this.outgoingScrollY = this.scrollY;
		this.slideDirX = 0.0F;
		this.slideDirY = clamped > this.activeSubIndex ? 1.0F : -1.0F;
		this.outgoingAnim.snap(1.0F);
		this.outgoingAnim.setTarget(0.0F);
		this.incomingAnim.snap(0.0F);
		this.incomingAnim.setTarget(1.0F);

		this.activeSubIndex = clamped;
		this.scroller.reset();
		this.waypointNameFocused = false;
		this.waypointNameField.setFocused(false);
		this.openDropdown = null;
		this.listeningKey = null;
		this.listeningClickGuiKey = false;
		if (this.activeCategory == Category.GENERAL && clamped == 4) {
			initPackModel();
		}
	}

	private void renderWorkspaceFor(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									float mouseX, float mouseY, int accentColor,
									Category cat, int subIdx, float curScrollY, float alpha, boolean registerInputs) {
		if (alpha <= 0.02F) {
			return;
		}
		Options opts = this.minecraft.options;
		String query = this.filterField.getText().trim().toLowerCase(Locale.ROOT);
		if (!query.isEmpty() && registerInputs && cat != Category.MODULES && cat != Category.WAYPOINTS && cat != Category.MUSIC
			&& !(cat == Category.GENERAL && (subIdx == 3 || subIdx == 4))
			&& !(cat == Category.OPTIMIZATION && subIdx == 2)
			&& !(cat == Category.KEYS && subIdx == 0)) {
			List<SettingRow> allRows = new ArrayList<>();
			collectAllSearchableRows(opts, allRows);
			allRows.removeIf(r -> (r instanceof HeaderRow) || !rowLabel(r).toLowerCase(Locale.ROOT).contains(query));
			renderSettingRows(graphics, regular, bold, mouseX, mouseY, accentColor, allRows, curScrollY, alpha, true);
			return;
		}

		List<SettingRow> rows = new ArrayList<>();
		switch (cat) {
			case GENERAL -> {
				switch (subIdx) {
					case 0 -> buildMagneticAndAppearanceRows(rows);
					case 1 -> buildGameplayAndDisplayRows(opts, rows);
					case 2 -> buildAllSoundRows(opts, rows);
					case 3 -> {
						renderLanguageWorkspace(graphics, regular, bold, mouseX, mouseY, accentColor, curScrollY, alpha, registerInputs);
						return;
					}
					case 4 -> {
						renderTexturePackWorkspace(graphics, regular, bold, mouseX, mouseY, accentColor, curScrollY, alpha, registerInputs);
						return;
					}
					default -> buildAllChatAndAccessRows(opts, rows);
				}
			}
			case MODULES -> {
				renderModulesWorkspace(graphics, regular, bold, mouseX, mouseY, accentColor, subIdx, curScrollY, alpha, registerInputs);
				return;
			}
			case WAYPOINTS -> {
				if (subIdx == 0) {
					renderWaypointsWorkspace(graphics, regular, bold, mouseX, mouseY, accentColor, curScrollY, alpha, registerInputs);
					return;
				}
				buildWaypointSettingsRows(rows);
			}
			case CAPES -> {
				if (subIdx == 0) {
					buildCapesCosmeticsRows(rows);
				} else {
					buildSkinLayersRows(opts, rows);
				}
			}
			case MUSIC -> {
				renderMusicWorkspace(graphics, regular, bold, mouseX, mouseY, accentColor, subIdx, curScrollY, alpha, registerInputs);
				return;
			}
			case OPTIMIZATION -> {
				switch (subIdx) {
					case 0 -> buildPerformanceVideoRows(opts, rows);
					case 1 -> buildSodiumIrisRows(rows);
					default -> {
						renderModsWorkspace(graphics, regular, bold, mouseX, mouseY, accentColor, curScrollY, alpha, registerInputs);
						return;
					}
				}
			}
			case KEYS -> {
				if (subIdx == 0) {
					renderKeybindsWorkspace(graphics, regular, bold, mouseX, mouseY, accentColor, curScrollY, alpha, registerInputs);
					return;
				}
				buildAllControlRows(opts, rows);
			}
		}

		renderSettingRows(graphics, regular, bold, mouseX, mouseY, accentColor, rows, curScrollY, alpha, registerInputs);
	}

	private void collectAllSearchableRows(Options o, List<SettingRow> rows) {
		buildMagneticAndAppearanceRows(rows);
		buildGameplayAndDisplayRows(o, rows);
		buildAllSoundRows(o, rows);
		buildAllChatAndAccessRows(o, rows);
		buildWaypointSettingsRows(rows);
		buildCapesCosmeticsRows(rows);
		buildSkinLayersRows(o, rows);
		buildPerformanceVideoRows(o, rows);
		buildSodiumIrisRows(rows);
		buildAllControlRows(o, rows);
		rows.add(new HeaderRow(MagneticI18n.tr("Custom Music (Biomes & Dimensions)", "Custom Music (Biomy i Wymiary)")));
		rows.add(new BoolRow(MagneticI18n.tr("Enable Custom Music", "Włącz Custom Music"),
			CustomMusicManager::isModuleEnabled,
			CustomMusicManager::setModuleEnabled));
		rows.add(new ActionRow(MagneticI18n.tr("Custom Music Mode", "Tryb Custom Music"),
			MagneticI18n.tr("Switch between Custom Only and Mix with Vanilla", "Przełącz między Tylko Custom a Mix z Vanilla"),
			CustomMusicManager.getModeLabel(), accent -> CustomMusicManager.toggleMode()));
		rows.add(new DoubleSliderRow(MagneticI18n.tr("Custom Music Volume", "Głośność Custom Music"),
			CustomMusicManager::getVolume,
			v -> CustomMusicManager.setVolume((float) v),
			0.0, 1.0, v -> Math.round(v * 100.0) + "%"));
	}

	private void buildMagneticAndAppearanceRows(List<SettingRow> rows) {
		rows.add(new HeaderRow(MagneticI18n.tr("Interface & Language", "Interfejs i Język")));
		rows.add(new ActionRow(
			MagneticI18n.tr("Client UI Language", "Język interfejsu klienta"),
			MagneticI18n.tr("Switch Magnetic Client menus between English and Polish", "Przełącz język menu klienta między angielskim a polskim"),
			MagneticI18n.isPolish() ? "Polski (pl_PL)" : "English (en_US)",
			accent -> {
				MagneticI18n.toggleLanguage();
				if ("New Waypoint".equals(this.waypointNameField.getText()) || "Nowy Punkt".equals(this.waypointNameField.getText())) {
					this.waypointNameField.setText(MagneticI18n.tr("New Waypoint", "Nowy Punkt"));
				}
			}));

		rows.add(new ActionRow(
			MagneticI18n.tr("Replay Setup Wizard", "Uruchom ponownie kreator"),
			MagneticI18n.tr("Walk through the first-run setup again (accent, Hand Glow, HUD, crosshair)", "Przejdź ponownie przez konfigurację startową (akcent, Hand Glow, HUD, celownik)"),
			MagneticI18n.tr("Open Wizard", "Otwórz kreator"),
			accent -> com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticOnboardingScreen(this))));
		rows.add(new HeaderRow(MagneticI18n.tr("Performance Diagnostics", "Diagnostyka wydajności")));
		rows.add(new BoolRow(MagneticI18n.tr("Performance Profiler Overlay", "Nakładka profilera wydajności"),
			() -> MagneticModules.config().perfProfilerOverlay,
			val -> { MagneticModules.config().perfProfilerOverlay = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("Legacy Render Paths (A/B compare)", "Stare ścieżki renderowania (porównanie A/B)"),
			() -> MagneticModules.config().perfLegacyRenderPaths,
			val -> { MagneticModules.config().perfLegacyRenderPaths = val; MagneticModules.save(); }));
		rows.add(new HeaderRow(MagneticI18n.tr("Window Style & Blur", "Styl okna i rozmycie tła")));
		rows.add(new BoolRow(MagneticI18n.tr("Modern Translucent Hotbar", "Nowoczesny Hotbar z przezroczystością"),
			() -> MagneticModules.config().modernHotbarBlur,
			val -> { MagneticModules.config().modernHotbarBlur = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("Modern Blurred Inventory (E)", "Nowoczesny Ekwipunek (E) z rozmyciem"),
			() -> MagneticModules.config().modernInventoryBlur,
			val -> { MagneticModules.config().modernInventoryBlur = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("HUD Widget Background Blur", "Rozmycie tła widgetów HUD"),
			() -> MagneticModules.config().hudRealTimeBlur,
			val -> { MagneticModules.config().hudRealTimeBlur = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("HUD Corner Logo (MAGNETIC)", "Logo w rogu HUD (MAGNETIC)"),
			() -> MagneticModules.config().hudShowLogo,
			val -> { MagneticModules.config().hudShowLogo = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("HUD FPS Counter", "Licznik FPS na HUD"),
			() -> MagneticModules.config().hudShowFps,
			val -> { MagneticModules.config().hudShowFps = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("Smooth Sneak (Camera Interpolation)", "Smooth Sneak (płynne kucanie)"),
			() -> MagneticModules.config().smoothSneak,
			val -> { MagneticModules.config().smoothSneak = val; MagneticModules.save(); }));

		rows.add(new HeaderRow(MagneticI18n.tr("Music & Quick Tools", "Muzyka i Szybkie Narzędzia")));
		rows.add(new BoolRow(MagneticI18n.tr("Main Menu Music", "Muzyka w menu głównym"),
			com.example.client.system.ClientMusicPlayer::isEnabled,
			val -> {
				if (val != com.example.client.system.ClientMusicPlayer.isEnabled()) {
					com.example.client.system.ClientMusicPlayer.cycleTrack();
				}
			}));
		rows.add(new ActionRow(
			MagneticI18n.tr("ClickGUI Menu (", "Menu ClickGUI (") + MagneticModules.ModuleId.values().length + MagneticI18n.tr(" modules)", " modułów)"),
			MagneticI18n.tr("Open the full module grid and configurator (Right Shift)", "Otwórz pełną siatkę modułów i konfigurator (Right Shift)"),
			MagneticI18n.tr("Open ClickGUI", "Otwórz ClickGUI"),
			unused -> {
				if (this.minecraft != null) {
					com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticClickGuiScreen());
				}
			}));
	}

	private void buildGameplayAndDisplayRows(Options o, List<SettingRow> rows) {
		rows.add(new HeaderRow(MagneticI18n.tr("Camera & Gameplay", "Kamera i Rozgrywka")));
		rows.add(intSlider(MagneticI18n.tr("Field of View (FOV)", "Pole widzenia (FOV)"), o.fov(), "°"));
		rows.add(doubleSlider(MagneticI18n.tr("FOV Effects Scale", "Efekty FOV"), o.fovEffectScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(boolToggle(MagneticI18n.tr("View Bobbing", "Kołysanie kamery (View Bobbing)"), o.bobView()));
		rows.add(boolToggle("Auto-Jump", o.autoJump()));
		if (this.minecraft != null && this.minecraft.level != null && this.minecraft.hasSingleplayerServer()) {
			rows.add(new ActionRow(MagneticI18n.tr("World Difficulty", "Trudność świata"),
				MagneticI18n.tr("Current: ", "Bieżąca: ") + this.minecraft.level.getDifficulty().getDisplayName().getString(),
				MagneticI18n.tr("Cycle", "Zmień"), unused -> {
				net.minecraft.world.Difficulty cur = this.minecraft.level.getDifficulty();
				net.minecraft.world.Difficulty next = net.minecraft.world.Difficulty.byId((cur.getId() + 1) % 4);
				this.minecraft.getSingleplayerServer().setDifficulty(next, true);
			}));
		}

		rows.add(new HeaderRow(MagneticI18n.tr("Display & Interface", "Ekran i Interfejs")));
		rows.add(boolToggle("Fullscreen", o.fullscreen()));
		rows.add(new DoubleSliderRow(MagneticI18n.tr("GUI Scale", "Skala interfejsu (GUI)"),
			() -> (double) o.guiScale().get(),
			v -> o.guiScale().set(Mth.clamp((int) Math.round(v), 0, 6)),
			0.0, 6.0,
			v -> Math.round(v) == 0 ? "Auto" : (Math.round(v) + "x")));
		rows.add(doubleSlider(MagneticI18n.tr("Brightness (Gamma)", "Jasność (Gamma)"), o.gamma(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(intSlider(MagneticI18n.tr("Menu Background Blur", "Rozmycie tła menu"), o.menuBackgroundBlurriness(), ""));
		rows.add(enumCycle(MagneticI18n.tr("Attack Indicator", "Wskaźnik ataku"), o.attackIndicator()));
	}

	private void buildPerformanceVideoRows(Options o, List<SettingRow> rows) {
		rows.add(new HeaderRow(MagneticI18n.tr("Performance & Framerate", "Wydajność i Klatki")));
		rows.add(intSlider(MagneticI18n.tr("Render Distance (Chunks)", "Zasięg renderowania (Chunki)"), o.renderDistance(), " ch."));
		rows.add(intSlider(MagneticI18n.tr("Simulation Distance", "Dystans symulacji"), o.simulationDistance(), " ch."));
		rows.add(new DoubleSliderRow("Max FPS",
			() -> (double) o.framerateLimit().get(),
			v -> {
				int stepped = Math.round((float) v / 5.0F) * 5;
				o.framerateLimit().set(Mth.clamp(stepped, 10, 260));
			},
			10.0, 260.0,
			v -> Math.round(v) >= 260 ? MagneticI18n.tr("Unlimited", "Bez limitu") : (Math.round(v) + " FPS")));
		rows.add(boolToggle(MagneticI18n.tr("Vertical Sync (VSync)", "Synchronizacja pionowa (VSync)"), o.enableVsync()));
		rows.add(enumCycle(MagneticI18n.tr("Chunk Builder", "Priorytet aktualizacji chunków"), o.prioritizeChunkUpdates()));
		rows.add(enumCycle(MagneticI18n.tr("Reduce FPS When Idle", "Limit FPS w bezczynności"), o.inactivityFpsLimit()));

		rows.add(new HeaderRow(MagneticI18n.tr("Visual Quality", "Jakość obrazu")));
		rows.add(boolToggle(MagneticI18n.tr("Smooth Lighting (AO)", "Gładkie oświetlenie (AO)"), o.ambientOcclusion()));
		rows.add(intSlider(MagneticI18n.tr("Biome Blend", "Mieszanie biomów"), o.biomeBlendRadius(), ""));
		rows.add(enumCycle(MagneticI18n.tr("Clouds", "Chmury"), o.cloudStatus()));
		rows.add(enumCycle(MagneticI18n.tr("Particles", "Cząsteczki"), o.particles()));
		rows.add(intSlider(MagneticI18n.tr("Mipmap Levels", "Poziomy Mipmap"), o.mipmapLevels(), ""));
		rows.add(boolToggle(MagneticI18n.tr("Entity Shadows", "Cienie bytów"), o.entityShadows()));
		rows.add(enumCycle(MagneticI18n.tr("Texture Filtering", "Filtrowanie tekstur"), o.textureFiltering()));
	}

	private void buildSodiumIrisRows(List<SettingRow> rows) {
		boolean hasSodium = FabricLoader.getInstance().isModLoaded("sodium");
		boolean hasIris = FabricLoader.getInstance().isModLoaded("iris");
		boolean hasVulkan = com.example.client.modules.compat.OptimizationCompat.isVulkanModActive();

		rows.add(new HeaderRow(MagneticI18n.tr("Graphics Backend (26.1.2)", "Backend graficzny (26.1.2)")));
		String runningLabel = hasVulkan ? "Vulkan (VulkanMod)" : "OpenGL (Sodium)";
		String configured = com.example.client.modules.compat.OptimizationCompat.readConfiguredRendererBackend();
		String targetBackend = "vulkan".equals(configured) ? "opengl" : "vulkan";
		String pendingNote = !configured.equals(hasVulkan ? "vulkan" : "opengl")
			? MagneticI18n.tr(" — Restart client to apply ", " — Zrestartuj klienta, aby zastosować ") + configured.toUpperCase()
			: "";
		rows.add(new ActionRow(
			MagneticI18n.tr("Renderer: ", "Renderer: ") + runningLabel,
			MagneticI18n.tr("Active: ", "Aktywny: ") + runningLabel + pendingNote,
			"vulkan".equals(targetBackend)
				? MagneticI18n.tr("Switch to Vulkan", "Przełącz na Vulkan")
				: MagneticI18n.tr("Switch to OpenGL", "Przełącz na OpenGL"),
			accent -> {
				com.example.client.modules.compat.OptimizationCompat.setConfiguredRendererBackend(targetBackend);
			}
		));

		rows.add(new HeaderRow(MagneticI18n.tr("Sodium & Shader Screens", "Ekrany Sodium i Shaderów")));
		rows.add(new ActionRow(MagneticI18n.tr("Sodium Video Settings", "Ustawienia graficzne Sodium"),
			hasSodium ? MagneticI18n.tr("Open native Sodium Video Settings screen", "Otwórz natywny ekran Sodium Video Settings")
				: MagneticI18n.tr("Sodium is not currently loaded", "Sodium nie jest obecnie załadowany"),
			hasSodium ? MagneticI18n.tr("Open Sodium", "Otwórz Sodium") : MagneticI18n.tr("Not Loaded", "Brak moda"),
			accent -> {
				if (hasSodium) tryOpenSodiumScreen();
			}));
		rows.add(new ActionRow(MagneticI18n.tr("Shader Packs (Iris)", "Paczki Shaderów (Iris)"),
			hasIris ? (com.example.client.modules.compat.OptimizationCompat.isIrisShaderActive()
				? MagneticI18n.tr("Iris shader ACTIVE — automatic HUD blur guard enabled", "Shader Iris AKTYWNY — automatyczna ochrona blura HUD włączona")
				: MagneticI18n.tr("Choose and configure Iris shaderpacks", "Wybierz i skonfiguruj shadery Iris"))
				: MagneticI18n.tr("Iris Shaders is not currently loaded", "Iris Shaders nie jest obecnie załadowany"),
			hasIris ? MagneticI18n.tr("Open Shaders", "Otwórz Shadery") : MagneticI18n.tr("Not Loaded", "Brak moda"),
			accent -> {
				if (hasIris) tryOpenIrisScreen();
			}));

		if (!this.sodiumPages.isEmpty()) {
			for (SodiumOptionsBridge.BridgedPage page : this.sodiumPages) {
				if (page.options.isEmpty()) continue;
				rows.add(new HeaderRow("Sodium: " + page.title));
				buildSodiumPageRows(page, rows);
			}
		}

		rows.add(new HeaderRow(MagneticI18n.tr("Installed Optimization Mods", "Zainstalowane moduły optymalizacji")));
		for (var km : com.example.client.modules.compat.OptimizationCompat.OPTIMIZATION_MODS) {
			boolean loaded = com.example.client.modules.compat.OptimizationCompat.isModLoaded(km.modId());
			rows.add(new ActionRow(km.displayName(), km.role(),
				loaded ? MagneticI18n.tr("Active", "Aktywny") : MagneticI18n.tr("Missing", "Brak"), accent -> {}));
		}
	}

	private static void buildSodiumPageRows(SodiumOptionsBridge.BridgedPage page, List<SettingRow> rows) {
		for (SodiumOptionsBridge.BridgedOption opt : page.options) {
			switch (opt.kind) {
				case BOOLEAN -> rows.add(new BoolRow(opt.name,
					() -> Boolean.TRUE.equals(opt.getValue()),
					opt::setAndApply));
				case INTEGER -> rows.add(new SodiumIntSliderRow(opt));
				case ENUM -> rows.add(new EnumRow(opt));
			}
		}
	}

	private void buildAllSoundRows(Options o, List<SettingRow> rows) {
		rows.add(new HeaderRow(MagneticI18n.tr("Main Volume & Voice", "Głośność ogólna i komunikacja")));
		rows.add(soundSlider(MagneticI18n.tr("Master Volume", "Głośność główna (Master)"), SoundSource.MASTER, o));
		rows.add(soundSlider(MagneticI18n.tr("Music", "Muzyka"), SoundSource.MUSIC, o));
		rows.add(soundSlider(MagneticI18n.tr("Jukebox / Note Blocks", "Płyty i szafy grające"), SoundSource.RECORDS, o));
		rows.add(soundSlider(MagneticI18n.tr("Players", "Gracze"), SoundSource.PLAYERS, o));
		rows.add(soundSlider("Voice", SoundSource.VOICE, o));

		rows.add(new HeaderRow(MagneticI18n.tr("Environment & Creatures", "Otoczenie i moby")));
		rows.add(soundSlider(MagneticI18n.tr("Blocks", "Bloki"), SoundSource.BLOCKS, o));
		rows.add(soundSlider(MagneticI18n.tr("Hostile Creatures", "Wrogie moby"), SoundSource.HOSTILE, o));
		rows.add(soundSlider(MagneticI18n.tr("Friendly Creatures", "Przyjazne stworzenia"), SoundSource.NEUTRAL, o));
		rows.add(soundSlider(MagneticI18n.tr("Weather", "Pogoda"), SoundSource.WEATHER, o));
		rows.add(soundSlider(MagneticI18n.tr("Ambient / Environment", "Otoczenie / Ambient"), SoundSource.AMBIENT, o));

		rows.add(new HeaderRow(MagneticI18n.tr("Audio Device & Subtitles", "Urządzenie audio i napisy")));
		rows.add(enumCycle(MagneticI18n.tr("Audio Device", "Urządzenie wyjściowe audio"), o.soundDevice()));
		rows.add(boolToggle(MagneticI18n.tr("Show Subtitles", "Pokazuj napisy (Subtitles)"), o.showSubtitles()));
		rows.add(boolToggle(MagneticI18n.tr("Directional Audio (HRTF)", "Dźwięk przestrzenny (Directional Audio)"), o.directionalAudio()));
		rows.add(enumCycle(MagneticI18n.tr("Music Frequency", "Częstotliwość muzyki"), o.musicFrequency()));
		rows.add(enumCycle(MagneticI18n.tr("Music Toast", "Powiadomienia o utworze"), o.musicToast()));
	}

	private void buildAllControlRows(Options o, List<SettingRow> rows) {
		rows.add(new HeaderRow(MagneticI18n.tr("Mouse & Camera", "Mysz i Kamera")));
		rows.add(doubleSlider(MagneticI18n.tr("Mouse Sensitivity", "Czułość myszy"), o.sensitivity(), 0.0, 1.0, v -> Math.round(v * 200) + "%"));
		rows.add(doubleSlider(MagneticI18n.tr("Scroll Sensitivity", "Czułość kółka myszy"), o.mouseWheelSensitivity(), 0.01, 1.0, v -> String.format(Locale.ROOT, "%.2fx", v)));
		rows.add(boolToggle(MagneticI18n.tr("Invert Mouse X", "Odwróć oś X myszy"), o.invertMouseX()));
		rows.add(boolToggle(MagneticI18n.tr("Invert Mouse Y", "Odwróć oś Y myszy"), o.invertMouseY()));

		rows.add(new HeaderRow(MagneticI18n.tr("Movement & Actions", "Ruch i Akcje")));
		rows.add(boolToggle(MagneticI18n.tr("Sprint (Toggle)", "Sprint jako przełącznik (Toggle Sprint)"), o.toggleSprint()));
		rows.add(boolToggle(MagneticI18n.tr("Sneak (Toggle)", "Kucanie jako przełącznik (Toggle Sneak)"), o.toggleCrouch()));
		rows.add(boolToggle("Auto-Jump", o.autoJump()));
	}

	private void buildWaypointSettingsRows(List<SettingRow> rows) {
		var cfg = MagneticModules.config();
		rows.add(new HeaderRow(MagneticI18n.tr("3D Waypoint Settings", "Konfiguracja Waypointów 3D")));
		rows.add(new BoolRow(MagneticI18n.tr("Enable Waypoints Module", "Włącz moduł Waypoints"),
			() -> MagneticModules.isEnabled(MagneticModules.ModuleId.WAYPOINTS),
			val -> { MagneticModules.setEnabled(MagneticModules.ModuleId.WAYPOINTS, val); MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("Auto-Waypoint on Death", "Auto-waypoint po śmierci"),
			() -> cfg.waypointAutoDeath,
			val -> { cfg.waypointAutoDeath = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("Vertical 3D Beacon Beam", "Pionowa wiązka światła 3D"),
			() -> cfg.waypointBeaconBeam,
			val -> { cfg.waypointBeaconBeam = val; MagneticModules.save(); }));
		rows.add(new BoolRow(MagneticI18n.tr("Show on Compass Bar (HUD)", "Pokazuj na pasku kompasu (HUD)"),
			() -> cfg.directionShowWaypoints,
			val -> { cfg.directionShowWaypoints = val; MagneticModules.save(); }));
		rows.add(new DoubleSliderRow(MagneticI18n.tr("Max Label Distance", "Maks. zasięg etykiet"),
			() -> cfg.waypointMaxDistance,
			v -> { cfg.waypointMaxDistance = (float) Math.round(v / 100.0) * 100.0F; MagneticModules.save(); },
			100.0, 5000.0,
			v -> Math.round(v) + " m"));
	}

	private void buildCapesCosmeticsRows(List<SettingRow> rows) {
		LauncherBridge.Cosmetics cos = LauncherBridge.getCachedState().cosmetics;
		rows.add(new HeaderRow(MagneticI18n.tr("Active Capes & 3D Cosmetics", "Aktywne Peleryny i Kosmetyki 3D")));
		rows.add(new ActionRow(MagneticI18n.tr("3D Cosmetics (Magnetic & Cosmetica)", "Kosmetyki 3D Magnetic & Cosmetica"),
			MagneticI18n.tr("Open the full 3D wardrobe to equip capes, wings, hats and auras", "Otwórz pełną garderobę 3D, aby zmieniać peleryny, skrzydła, czapki i aury"),
			MagneticI18n.tr("Open Wardrobe", "Otwórz Garderobę"),
			unused -> {
				if (this.lastScreen instanceof MagneticTitleScreen title) {
					com.example.client.compat.McCompat.setScreen(this.minecraft, title);
					title.switchView(MagneticTitleScreen.ActiveView.COSMETICS);
				} else if (this.minecraft != null) {
					com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticClickGuiScreen(MagneticClickGuiScreen.Tab.COSMETICS, null));
				}
			}));
		String noneStr = MagneticI18n.tr("None", "Brak");
		String activeStr = MagneticI18n.tr("Active", "Aktywna");
		rows.add(new ActionRow(MagneticI18n.tr("Active Cape", "Aktywna Peleryna"),
			cos != null && cos.cape != null && !cos.cape.isBlank() ? cos.cape : MagneticI18n.tr("None (vanilla if unlocked)", "Brak (tylko vanilla jeśli odblokowana)"),
			cos != null && cos.cape != null && !cos.cape.isBlank() ? activeStr : noneStr, unused -> {}));
		rows.add(new ActionRow(MagneticI18n.tr("Active Wings", "Aktywne Skrzydła"),
			cos != null && cos.wings != null && !cos.wings.isBlank() ? cos.wings : noneStr,
			cos != null && cos.wings != null && !cos.wings.isBlank() ? activeStr : noneStr, unused -> {}));
		rows.add(new ActionRow(MagneticI18n.tr("Hat / Head", "Nakrycie głowy"),
			cos != null && cos.hat != null && !cos.hat.isBlank() ? cos.hat : noneStr,
			cos != null && cos.hat != null && !cos.hat.isBlank() ? activeStr : noneStr, unused -> {}));
		String lowerNone = MagneticI18n.tr("none", "brak");
		rows.add(new ActionRow(MagneticI18n.tr("Shoulder Buddy & Aura", "Ozdoba ramienia i Aura"),
			MagneticI18n.tr("Shoulder: ", "Ramię: ") + (cos != null && cos.shoulder != null ? cos.shoulder : lowerNone)
				+ " • Aura: " + (cos != null && cos.aura != null ? cos.aura : lowerNone),
			"Info", unused -> {}));
	}

	private void buildSkinLayersRows(Options o, List<SettingRow> rows) {
		rows.add(new HeaderRow(MagneticI18n.tr("Visible Skin Layers", "Widoczne części skina")));
		for (PlayerModelPart part : PlayerModelPart.values()) {
			rows.add(new BoolRow(
				part.getName().getString(),
				() -> o.isModelPartEnabled(part),
				val -> o.setModelPart(part, val)
			));
		}
		rows.add(new HeaderRow(MagneticI18n.tr("Player Model", "Postać")));
		rows.add(enumCycle("Main Hand", o.mainHand()));
	}

	private void buildAllChatAndAccessRows(Options o, List<SettingRow> rows) {
		rows.add(new HeaderRow(MagneticI18n.tr("Chat: Visibility", "Czat: Widoczność")));
		rows.add(enumCycle(MagneticI18n.tr("Chat Visibility", "Widoczność czatu"), o.chatVisibility()));
		rows.add(boolToggle(MagneticI18n.tr("Chat Colors", "Kolory na czacie"), o.chatColors()));
		rows.add(boolToggle(MagneticI18n.tr("Web Links", "Klikalne linki"), o.chatLinks()));
		rows.add(boolToggle(MagneticI18n.tr("Prompt on Links", "Pytaj przed otwarciem linku"), o.chatLinksPrompt()));
		rows.add(doubleSlider(MagneticI18n.tr("Chat Text Opacity", "Przezroczystość czatu"), o.chatOpacity(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(doubleSlider(MagneticI18n.tr("Text Background Opacity", "Przezroczystość tła tekstu"), o.textBackgroundOpacity(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));

		rows.add(new HeaderRow(MagneticI18n.tr("Chat: Layout & Size", "Czat: Układ i rozmiar")));
		rows.add(doubleSlider(MagneticI18n.tr("Chat Text Size", "Skala czatu"), o.chatScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(doubleSlider(MagneticI18n.tr("Chat Width", "Szerokość czatu"), o.chatWidth(), 0.0, 1.0, v -> Math.round(40 + v * 280) + "px"));
		rows.add(doubleSlider(MagneticI18n.tr("Focused Height", "Wysokość aktywnego czatu"), o.chatHeightFocused(), 0.0, 1.0, v -> Math.round(20 + v * 160) + "px"));
		rows.add(doubleSlider(MagneticI18n.tr("Unfocused Height", "Wysokość zwiniętego czatu"), o.chatHeightUnfocused(), 0.0, 1.0, v -> Math.round(20 + v * 160) + "px"));
		rows.add(doubleSlider(MagneticI18n.tr("Line Spacing", "Odstęp między liniami"), o.chatLineSpacing(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));

		rows.add(new HeaderRow(MagneticI18n.tr("Chat: Behavior", "Czat: Zachowanie")));
		rows.add(boolToggle(MagneticI18n.tr("Command Suggestions", "Podpowiedzi komend"), o.autoSuggestions()));
		rows.add(boolToggle(MagneticI18n.tr("Hide Matched Names", "Ukrywaj pasujące nicki"), o.hideMatchedNames()));
		rows.add(boolToggle(MagneticI18n.tr("Reduced Debug Info (F3)", "Uproszczony ekran F3"), o.reducedDebugInfo()));
		rows.add(boolToggle(MagneticI18n.tr("Only Show Secure Chat", "Tylko zweryfikowane wiadomości"), o.onlyShowSecureChat()));
		rows.add(boolToggle(MagneticI18n.tr("Save Chat Drafts", "Zapisuj szkice czatu"), o.saveChatDrafts()));

		rows.add(new HeaderRow(MagneticI18n.tr("Accessibility", "Dostępność")));
		rows.add(enumCycle("Narrator", o.narrator()));
		rows.add(boolToggle(MagneticI18n.tr("Narrator Hotkey (Ctrl+B)", "Skrót klawiszowy Narratora (Ctrl+B)"), o.narratorHotkey()));
		rows.add(boolToggle(MagneticI18n.tr("High Contrast Block Outline", "Kontrastowe obramowanie bloków"), o.highContrastBlockOutline()));
		rows.add(doubleSlider(MagneticI18n.tr("Distortion Effects", "Efekty zniekształcenia ekranu"), o.screenEffectScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(doubleSlider(MagneticI18n.tr("Darkness Pulsing", "Efekt ciemności"), o.darknessEffectScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(doubleSlider(MagneticI18n.tr("Damage Tilt", "Przechył przy obrażeniach"), o.damageTiltStrength(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(doubleSlider(MagneticI18n.tr("Glint Strength", "Siła połysku (Glint)"), o.glintStrength(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(doubleSlider(MagneticI18n.tr("Glint Speed", "Szybkość połysku"), o.glintSpeed(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
		rows.add(boolToggle(MagneticI18n.tr("Hide Lightning Flashes", "Ukryj błyski piorunów"), o.hideLightningFlash()));
		rows.add(boolToggle(MagneticI18n.tr("Monochrome Logo (Mojang Studios)", "Ciemne tło Mojang Studios"), o.darkMojangStudiosBackground()));
	}

	private static String rowLabel(SettingRow row) {
		if (row instanceof BoolRow b) return b.label;
		if (row instanceof SliderRow s) return s.label();
		if (row instanceof EnumRow e) return e.label;
		if (row instanceof ActionRow a) return a.label();
		if (row instanceof HeaderRow h) return h.title();
		return "";
	}

	private void renderModulesWorkspace(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										float mouseX, float mouseY, int accentColor,
										int subIdx, float curScrollY, float alpha, boolean registerInputs) {
		float contentW = this.wsBoundsW - 12.0F;
		float topBarH = 28.0F;

		float btnGap = 8.0F;
		float hudW = Math.min(148.0F, (contentW - btnGap) * 0.45F);
		float cgW = Math.min(180.0F, contentW - hudW - btnGap - 4.0F);
		boolean hovHud = registerInputs && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, this.wsBoundsY, hudW, topBarH - 2.0F);
		boolean hovCg = registerInputs && hit(mouseX, mouseY, this.wsBoundsX + 2.0F + hudW + btnGap, this.wsBoundsY, cgW, topBarH - 2.0F);
		MagneticTheme.drawPillButton(graphics, bold, this.wsBoundsX + 2.0F, this.wsBoundsY, hudW, topBarH - 2.0F,
			MagneticI18n.tr("HUD Layout Editor", "Edytor układu HUD"), 8.2F, false, hovHud, true, accentColor);
		MagneticTheme.drawPillButton(graphics, regular, this.wsBoundsX + 2.0F + hudW + btnGap, this.wsBoundsY, cgW, topBarH - 2.0F,
			MagneticI18n.tr("Full ClickGUI (Right Shift)", "Pełne ClickGUI (Right Shift)"), 8.0F, false, hovCg, false, accentColor);
		if (registerInputs) {
			this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F, this.wsBoundsY, hudW, topBarH - 2.0F, () -> {
				if (this.minecraft != null) {
					com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticClickGuiScreen(MagneticClickGuiScreen.Tab.HUD_EDITOR, null));
				}
			}));
			this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F + hudW + btnGap, this.wsBoundsY, cgW, topBarH - 2.0F, () -> {
				if (this.minecraft != null) {
					com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticClickGuiScreen(MagneticClickGuiScreen.Tab.MODS, null));
				}
			}));
		}

		MagneticModules.Category filterCat = switch (subIdx) {
			case 1 -> MagneticModules.Category.HUD;
			case 2 -> MagneticModules.Category.VISUAL;
			case 3 -> MagneticModules.Category.PVP;
			case 4 -> MagneticModules.Category.QOL;
			default -> null;
		};
		String q = this.filterField.getText().trim().toLowerCase(Locale.ROOT);
		List<MagneticModules.ModuleId> list = new ArrayList<>();
		for (MagneticModules.ModuleId id : MagneticModules.ModuleId.values()) {
			if (filterCat != null && id.category != filterCat) continue;
			if (q.isEmpty() || id.displayName().toLowerCase(Locale.ROOT).contains(q)
				|| id.description().toLowerCase(Locale.ROOT).contains(q)
				|| id.category.label().toLowerCase(Locale.ROOT).contains(q)) {
				list.add(id);
			}
		}

		float startY = this.wsBoundsY + topBarH + 6.0F;
		float availH = Math.max(40.0F, this.wsBoundsH - topBarH - 6.0F);
		int cols = contentW >= 430.0F ? 2 : 1;
		float gap = 8.0F;
		float cardW = (contentW - 4.0F - (cols - 1) * gap) / cols;
		float cardH = 50.0F;
		int rowCount = (list.size() + cols - 1) / cols;
		float maxScroll = Math.max(0.0F, rowCount * (cardH + gap) + 6.0F - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		if (list.isEmpty()) {
			regular.drawString(graphics, MagneticI18n.tr("No modules matching the filter.", "Brak modułów pasujących do filtra."), this.wsBoundsX + 6.0F, startY + 12.0F,
				8.8F, Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
			return;
		}

		Render2D.pushScissor(graphics, this.wsBoundsX, startY, contentW, availH);
		for (int i = 0; i < list.size(); i++) {
			MagneticModules.ModuleId id = list.get(i);
			int row = i / cols;
			int col = i % cols;
			float cx = this.wsBoundsX + 2.0F + col * (cardW + gap);
			float cy = startY - curScrollY + row * (cardH + gap);
			if (cy + cardH < startY || cy > this.wsBoundsY + this.wsBoundsH) continue;

			boolean on = MagneticModules.isEnabled(id);
			MotionEngine.ToggleMotion tm = this.moduleToggleMotions.computeIfAbsent(id, k -> new MotionEngine.ToggleMotion(on));
			tm.set(on);

			boolean inView = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;
			boolean hov = registerInputs && inView && hit(mouseX, mouseY, cx, cy, cardW, cardH);

			int fill = on
				? MagneticTheme.lerpArgb(OBSIDIAN_CARD, MagneticTheme.withAlpha(accentColor, 44), 0.72F)
				: (hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD);
			int border = on ? MagneticTheme.withAlpha(accentColor, 165) : (hov ? 0xFF343B4F : OBSIDIAN_BORDER);
			Render2D.drawRoundedPanel(graphics, cx, cy, cardW, cardH, 8.0F,
				Render2D.multiplyAlpha(fill, alpha), Render2D.multiplyAlpha(border, alpha));

			float textMaxW = Math.max(70.0F, cardW - 84.0F);
			bold.drawString(graphics, clip(bold, id.displayName(), 9.0F, textMaxW), cx + 10.0F, cy + 9.0F, 9.0F,
				Render2D.multiplyAlpha(on ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY, alpha));
			regular.drawString(graphics, clip(regular, id.description(), 7.0F, textMaxW), cx + 10.0F, cy + 25.0F, 7.0F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha));

			float y0 = Math.max(cy, startY);
			float y1 = Math.min(cy + cardH, this.wsBoundsY + this.wsBoundsH);

			float gearX = cx + cardW - 68.0F;
			float gearY = cy + (cardH - 22.0F) * 0.5F;
			boolean hovGear = registerInputs && inView && hit(mouseX, mouseY, gearX, gearY, 22.0F, 22.0F);
			Render2D.drawRoundedPanel(graphics, gearX, gearY, 22.0F, 22.0F, 6.0F,
				Render2D.multiplyAlpha(hovGear ? 0x32FFFFFF : 0x16FFFFFF, alpha),
				Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
			regular.drawString(graphics, "⚙", gearX + 6.5F, gearY + 5.5F, 9.5F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));

			float togX = cx + cardW - 42.0F;
			float togY = cy + (cardH - 18.0F) * 0.5F;
			MagneticTheme.drawToggleSwitch(graphics, togX, togY, 34.0F, 18.0F, tm.progress(), tm.stretchFactor(), hov,
				Render2D.multiplyAlpha(accentColor, alpha));

			if (registerInputs && y1 > y0) {
				float gy0 = Math.max(gearY, startY);
				float gy1 = Math.min(gearY + 22.0F, this.wsBoundsY + this.wsBoundsH);
				if (gy1 > gy0) {
					this.clickZones.add(new ClickZone(gearX, gy0, 22.0F, gy1 - gy0, () -> {
						if (this.minecraft != null) {
							com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticClickGuiScreen(MagneticClickGuiScreen.Tab.MODS, id));
						}
					}));
				}
				this.clickZones.add(new ClickZone(cx, y0, cardW - 72.0F, y1 - y0, () -> {
					MagneticModules.toggle(id);
					MagneticModules.save();
				}));
				this.clickZones.add(new ClickZone(togX - 4.0F, y0, 42.0F, y1 - y0, () -> {
					MagneticModules.toggle(id);
					MagneticModules.save();
				}));
			}
		}
		Render2D.popScissor(graphics);

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private void renderWaypointsWorkspace(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										  float mouseX, float mouseY, int accentColor,
										  float curScrollY, float alpha, boolean registerInputs) {
		float contentW = this.wsBoundsW - 12.0F;

		// Creation toolbar: [ Name Input ] --10px-- [ 7 Color Swatches ] --10px-- [ + Dodaj tutaj ]
		float barY = this.wsBoundsY;
		float addW = 94.0F;
		float addX = this.wsBoundsX + contentW - addW - 2.0F;
		float swSz = 16.0F;
		float swGap = 4.0F;
		float swatchesTotalW = WAYPOINT_SWATCHES.length * swSz + (WAYPOINT_SWATCHES.length - 1) * swGap;
		float swStartX = addX - 10.0F - swatchesTotalW;
		float fieldX = this.wsBoundsX + 2.0F;
		float fieldW = Math.max(80.0F, swStartX - fieldX - 10.0F);

		Render2D.drawRoundedPanel(graphics, fieldX, barY, fieldW, 26.0F, 7.0F,
			Render2D.multiplyAlpha(OBSIDIAN_CARD, alpha),
			Render2D.multiplyAlpha(this.waypointNameFocused ? MagneticTheme.withAlpha(accentColor, 185) : OBSIDIAN_BORDER, alpha));
		this.waypointNameField.render(graphics, regular, fieldX + 9.0F, barY + 8.0F, fieldW - 18.0F, 8.3F,
			Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha),
			Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha),
			accentColor, MagneticI18n.tr("Waypoint name...", "Nazwa punktu..."), this.waypointNameFocused);
		if (registerInputs) {
			this.clickZones.add(new ClickZone(fieldX, barY, fieldW, 26.0F, () -> {
				this.openDropdown = null;
				this.filterFocused = false;
				this.filterField.setFocused(false);
				this.waypointNameFocused = true;
				this.waypointNameField.setFocused(true);
			}));
		}

		float sx = swStartX;
		for (int c : WAYPOINT_SWATCHES) {
			boolean sel = (c & 0x00FFFFFF) == (this.waypointSelectedColor & 0x00FFFFFF);
			boolean hovSw = registerInputs && hit(mouseX, mouseY, sx, barY + 5.0F, swSz, swSz);
			Render2D.drawRoundedPanel(graphics, sx, barY + 5.0F, swSz, swSz, 4.0F,
				Render2D.multiplyAlpha(0xFF000000 | c, alpha),
				Render2D.multiplyAlpha(sel ? 0xFFFFFFFF : (hovSw ? MagneticTheme.GLASS_BORDER_BRIGHT : OBSIDIAN_BORDER), alpha));
			if (registerInputs) {
				final int chosen = c;
				this.clickZones.add(new ClickZone(sx, barY + 3.0F, swSz, 20.0F, () -> this.waypointSelectedColor = chosen));
			}
			sx += swSz + swGap;
		}

		boolean hovAdd = registerInputs && hit(mouseX, mouseY, addX, barY, addW, 26.0F);
		MagneticTheme.drawPillButton(graphics, bold, addX, barY, addW, 26.0F, MagneticI18n.tr("+ Add Here", "+ Dodaj tutaj"), 8.2F, false, hovAdd, true,
			Render2D.multiplyAlpha(accentColor, alpha));
		if (registerInputs) {
			this.clickZones.add(new ClickZone(addX, barY, addW, 26.0F, () ->
				WaypointManager.addHere(this.minecraft, this.waypointNameField.getText(), this.waypointSelectedColor, false)));
		}

		String q = this.filterField.getText().trim().toLowerCase(Locale.ROOT);
		List<MagneticModules.WaypointEntry> all = WaypointManager.getWaypointsForCurrentWorld(this.minecraft);
		List<MagneticModules.WaypointEntry> filtered = new ArrayList<>();
		for (MagneticModules.WaypointEntry wp : all) {
			if (q.isEmpty() || (wp.name != null && wp.name.toLowerCase(Locale.ROOT).contains(q))) {
				filtered.add(wp);
			}
		}

		float startY = this.wsBoundsY + 34.0F;
		float availH = Math.max(40.0F, this.wsBoundsH - 34.0F);
		float rowH = 42.0F;
		float gap = 5.0F;
		float maxScroll = Math.max(0.0F, filtered.size() * (rowH + gap) + 6.0F - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		if (filtered.isEmpty()) {
			String worldKey = WaypointManager.resolveWorldKey(this.minecraft);
			regular.drawString(graphics, MagneticI18n.tr("No saved waypoints in: ", "Brak zapisanych waypointów w: ") + worldKey,
				this.wsBoundsX + 6.0F, startY + 12.0F, 8.8F, Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
			return;
		}

		for (int i = 0; i < filtered.size(); i++) {
			MagneticModules.WaypointEntry wp = filtered.get(i);
			float ry = startY - curScrollY + i * (rowH + gap);
			if (ry + rowH < startY || ry > this.wsBoundsY + this.wsBoundsH) continue;

			boolean inView = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;
			boolean hovRow = registerInputs && inView && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH);
			Render2D.drawRoundedPanel(graphics, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH, 8.0F,
				Render2D.multiplyAlpha(hovRow ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(wp.enabled ? MagneticTheme.withAlpha(accentColor, 110) : OBSIDIAN_BORDER, alpha));

			float y0 = Math.max(ry, startY);
			float y1 = Math.min(ry + rowH, this.wsBoundsY + this.wsBoundsH);

			float cTileX = this.wsBoundsX + 12.0F;
			float cTileY = ry + 13.0F;
			Render2D.drawRoundedPanel(graphics, cTileX, cTileY, 16.0F, 16.0F, 4.0F,
				Render2D.multiplyAlpha(0xFF000000 | wp.color, alpha), Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
			if (registerInputs && y1 > y0) {
				float cy0 = Math.max(cTileY - 2.0F, startY);
				float cy1 = Math.min(cTileY + 18.0F, this.wsBoundsY + this.wsBoundsH);
				if (cy1 > cy0) {
					this.clickZones.add(new ClickZone(cTileX - 2.0F, cy0, 20.0F, cy1 - cy0,
						() -> WaypointManager.cycleWaypointColor(wp.id)));
				}
			}

			String title = wp.name + (wp.deathPoint ? MagneticI18n.tr(" [Death]", " [Śmierć]") : "");
			bold.drawString(graphics, clip(bold, title, 9.2F, contentW - 160.0F),
				this.wsBoundsX + 36.0F, ry + 8.0F, 9.2F,
				Render2D.multiplyAlpha(wp.enabled ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_MUTED, alpha));
			String coords = String.format(Locale.ROOT, "X %d   Y %d   Z %d", wp.x, wp.y, wp.z);
			regular.drawString(graphics, coords, this.wsBoundsX + 36.0F, ry + 23.0F, 7.6F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));

			float delW = 48.0F;
			float delX = this.wsBoundsX + contentW - delW - 8.0F;
			boolean hovDel = registerInputs && inView && hit(mouseX, mouseY, delX, ry + 9.0F, delW, 24.0F);
			MagneticTheme.drawPillButton(graphics, bold, delX, ry + 9.0F, delW, 24.0F, MagneticI18n.tr("Delete", "Usuń"), 7.8F, false, hovDel, false,
				Render2D.multiplyAlpha(0xFFEF4444, alpha));
			if (registerInputs && y1 > y0) {
				float by0 = Math.max(ry + 9.0F, startY);
				float by1 = Math.min(ry + 33.0F, this.wsBoundsY + this.wsBoundsH);
				if (by1 > by0) {
					this.clickZones.add(new ClickZone(delX, by0, delW, by1 - by0, () -> WaypointManager.removeWaypoint(wp.id)));
				}
			}

			float togX = delX - 44.0F;
			MotionEngine.ToggleMotion wpTm = this.toggleMotions.computeIfAbsent("wp:" + wp.id, k -> new MotionEngine.ToggleMotion(wp.enabled));
			wpTm.set(wp.enabled);
			MagneticTheme.drawToggleSwitch(graphics, togX, ry + 12.0F, 36.0F, 18.0F, wpTm.progress(), wpTm.stretchFactor(), hovRow,
				Render2D.multiplyAlpha(accentColor, alpha));
			if (registerInputs && y1 > y0) {
				float ty0 = Math.max(ry + 8.0F, startY);
				float ty1 = Math.min(ry + 34.0F, this.wsBoundsY + this.wsBoundsH);
				if (ty1 > ty0) {
					this.clickZones.add(new ClickZone(togX, ty0, 38.0F, ty1 - ty0, () -> WaypointManager.toggleWaypoint(wp.id)));
				}
			}
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private void renderKeybindsWorkspace(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										 float mouseX, float mouseY, int accentColor,
										 float curScrollY, float alpha, boolean registerInputs) {
		Options o = this.minecraft.options;
		String q = this.filterField.getText().trim().toLowerCase(Locale.ROOT);
		List<KeyMapping> filtered = new ArrayList<>();
		for (KeyMapping km : o.keyMappings) {
			String label = Component.translatable(km.getName()).getString();
			String catName = translateKeyCategory(km.getCategory());
			if (q.isEmpty() || label.toLowerCase(Locale.ROOT).contains(q)
				|| km.getName().toLowerCase(Locale.ROOT).contains(q)
				|| catName.toLowerCase(Locale.ROOT).contains(q)) {
				filtered.add(km);
			}
		}
		filtered.sort(Comparator.comparing((KeyMapping km) -> km.getCategory().id().getPath())
			.thenComparing(km -> Component.translatable(km.getName()).getString()));

		float contentW = this.wsBoundsW - 12.0F;
		float resetAllW = Math.min(168.0F, contentW * 0.44F);
		boolean hovAll = registerInputs && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, this.wsBoundsY, resetAllW, 26.0F);
		MagneticTheme.drawPillButton(graphics, bold, this.wsBoundsX + 2.0F, this.wsBoundsY, resetAllW, 26.0F,
			MagneticI18n.tr("Reset All Keybinds", "Resetuj wszystkie klawisze"), 8.0F, false, hovAll, false, Render2D.multiplyAlpha(accentColor, alpha));
		if (registerInputs) {
			this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F, this.wsBoundsY, resetAllW, 26.0F, () -> {
				for (KeyMapping km : o.keyMappings) {
					km.setKey(km.getDefaultKey());
				}
				KeyMapping.resetMapping();
				o.save();
			}));
		}

		float cgX = this.wsBoundsX + resetAllW + 10.0F;
		float cgW = Math.max(110.0F, contentW - resetAllW - 14.0F);
		boolean hovCg = registerInputs && hit(mouseX, mouseY, cgX, this.wsBoundsY, cgW, 26.0F);
		int boundClickGui = MagneticKeybinds.resolveClickGuiKeyCode();
		String keyTitle = boundClickGui == InputConstants.KEY_RSHIFT
			? "Right Shift"
			: com.example.client.compat.McCompat.keyType().getOrCreate(boundClickGui).getDisplayName().getString();
		String cgLbl = this.listeningClickGuiKey
			? MagneticI18n.tr("> Press ClickGUI Key <", "> Naciśnij klawisz ClickGUI <")
			: (MagneticI18n.tr("ClickGUI Menu: ", "Menu ClickGUI: ") + keyTitle);
		MagneticTheme.drawPillButton(graphics, bold, cgX, this.wsBoundsY, cgW, 26.0F,
			clip(bold, cgLbl, 8.0F, cgW - 12.0F), 8.0F, this.listeningClickGuiKey, hovCg, false,
			Render2D.multiplyAlpha(accentColor, alpha));
		if (registerInputs) {
			this.clickZones.add(new ClickZone(cgX, this.wsBoundsY, cgW, 26.0F, () -> {
				this.listeningKey = null;
				this.listeningClickGuiKey = true;
			}));
		}

		float startY = this.wsBoundsY + 34.0F;
		float availH = Math.max(40.0F, this.wsBoundsH - 34.0F);
		float rowH = 34.0F;
		float headerH = 22.0F;
		float gap = 5.0F;

		record KeyItem(boolean isHeader, String header, KeyMapping km, float yOff, float h) {}
		List<KeyItem> items = new ArrayList<>();
		float curY = 0.0F;
		String lastCat = null;
		for (KeyMapping km : filtered) {
			String cat = translateKeyCategory(km.getCategory());
			if (!cat.equals(lastCat)) {
				if (curY > 0.0F) curY += 4.0F;
				items.add(new KeyItem(true, cat, null, curY, headerH));
				curY += headerH + 3.0F;
				lastCat = cat;
			}
			items.add(new KeyItem(false, null, km, curY, rowH));
			curY += rowH + gap;
		}
		float maxScroll = Math.max(0.0F, curY + 8.0F - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		for (KeyItem item : items) {
			float ry = startY - curScrollY + item.yOff;
			if (ry + item.h < startY || ry > this.wsBoundsY + this.wsBoundsH) continue;

			if (item.isHeader) {
				bold.drawString(graphics, item.header, this.wsBoundsX + 6.0F, ry + 6.0F, 8.5F,
					Render2D.multiplyAlpha(accentColor, alpha));
				continue;
			}

			KeyMapping km = item.km;
			boolean inView = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;
			boolean hovRow = registerInputs && inView && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH);
			Render2D.drawRoundedPanel(graphics, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH, 7.0F,
				Render2D.multiplyAlpha(hovRow ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));

			String name = Component.translatable(km.getName()).getString();
			bold.drawString(graphics, clip(bold, name, 8.5F, contentW - 190.0F),
				this.wsBoundsX + 10.0F, ry + 12.0F, 8.5F, Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));

			boolean isListening = this.listeningKey == km;
			boolean isDef = km.isDefault();
			float rstW = 54.0F;
			float bindW = 104.0F;
			float rstX = this.wsBoundsX + contentW - rstW - 8.0F;
			float bindX = rstX - bindW - 6.0F;

			String bindTxt = isListening ? MagneticI18n.tr("> Press <", "> Naciśnij <") : km.getTranslatedKeyMessage().getString();
			boolean hovBind = registerInputs && inView && hit(mouseX, mouseY, bindX, ry + 4.0F, bindW, 26.0F);
			MagneticTheme.drawPillButton(graphics, bold, bindX, ry + 4.0F, bindW, 26.0F,
				clip(bold, bindTxt, 8.0F, bindW - 10.0F), 7.0F, isListening, hovBind, false,
				Render2D.multiplyAlpha(accentColor, alpha));

			if (registerInputs) {
				float y0 = Math.max(ry + 4.0F, startY);
				float y1 = Math.min(ry + 30.0F, this.wsBoundsY + this.wsBoundsH);
				if (y1 > y0) {
					this.clickZones.add(new ClickZone(bindX, y0, bindW, y1 - y0, () -> {
						this.listeningClickGuiKey = false;
						this.listeningKey = km;
					}));
					if (!isDef) {
						boolean hovRst = inView && hit(mouseX, mouseY, rstX, ry + 4.0F, rstW, 26.0F);
						MagneticTheme.drawPillButton(graphics, regular, rstX, ry + 4.0F, rstW, 26.0F,
							"Reset", 8.0F, false, hovRst, false, Render2D.multiplyAlpha(accentColor, alpha));
						this.clickZones.add(new ClickZone(rstX, y0, rstW, y1 - y0, () -> {
							km.setKey(km.getDefaultKey());
							KeyMapping.resetMapping();
							o.save();
						}));
					}
				}
			}
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private static String translateKeyCategory(KeyMapping.Category category) {
		if (category == null || category.id() == null) return MagneticI18n.tr("Miscellaneous", "Różne");
		return switch (category.id().getPath()) {
			case "movement" -> MagneticI18n.tr("Movement", "Ruch");
			case "gameplay" -> MagneticI18n.tr("Gameplay", "Rozgrywka");
			case "inventory" -> MagneticI18n.tr("Inventory", "Ekwipunek");
			case "multiplayer" -> "Multiplayer";
			case "creative" -> MagneticI18n.tr("Creative Mode", "Tryb kreatywny");
			case "spectator" -> MagneticI18n.tr("Spectator", "Obserwator");
			case "debug" -> "Debug";
			case "misc" -> MagneticI18n.tr("Miscellaneous", "Różne");
			default -> capitalize(category.id().getPath().replace('_', ' '));
		};
	}

	private void renderLanguageWorkspace(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										 float mouseX, float mouseY, int accentColor,
										 float curScrollY, float alpha, boolean registerInputs) {
		float contentW = this.wsBoundsW - 12.0F;
		float langBarH = 28.0F;
		float topBarH = 28.0F;
		float halfW = (contentW - 10.0F) * 0.5F;

		drawCompactOptionPill(graphics, regular, bold, this.wsBoundsX + 2.0F, this.wsBoundsY, contentW - 4.0F, langBarH,
			MagneticI18n.tr("Magnetic Client UI Language (Click to switch)", "Język interfejsu Magnetic Client (kliknij aby zmienić)"),
			MagneticI18n.isPolish() ? "Polski (pl_PL)" : "English (en_US)",
			MagneticI18n.isPolish(), mouseX, mouseY, accentColor, alpha, registerInputs, () -> {
				MagneticI18n.toggleLanguage();
				if ("New Waypoint".equals(this.waypointNameField.getText()) || "Nowy Punkt".equals(this.waypointNameField.getText())) {
					this.waypointNameField.setText(MagneticI18n.tr("New Waypoint", "Nowy Punkt"));
				}
			});

		float optRowY = this.wsBoundsY + langBarH + 6.0F;
		OptionInstance<Boolean> unicodeOpt = this.minecraft.options.forceUnicodeFont();
		OptionInstance<Boolean> jpOpt = this.minecraft.options.japaneseGlyphVariants();
		drawCompactOptionPill(graphics, regular, bold, this.wsBoundsX + 2.0F, optRowY, halfW, topBarH,
			MagneticI18n.tr("Force Unicode Font", "Czcionka Unicode"), unicodeOpt.get(), mouseX, mouseY, accentColor, alpha, registerInputs, () -> unicodeOpt.set(!unicodeOpt.get()));
		drawCompactOptionPill(graphics, regular, bold, this.wsBoundsX + 8.0F + halfW, optRowY, halfW, topBarH,
			MagneticI18n.tr("Japanese Glyph Variants", "Warianty japońskie"), jpOpt.get(), mouseX, mouseY, accentColor, alpha, registerInputs, () -> jpOpt.set(!jpOpt.get()));

		Map<String, LanguageInfo> langs = this.minecraft.getLanguageManager().getLanguages();
		String selectedCode = this.minecraft.getLanguageManager().getSelected();
		String q = this.filterField.getText().trim().toLowerCase(Locale.ROOT);

		List<Map.Entry<String, LanguageInfo>> filtered = new ArrayList<>();
		for (Map.Entry<String, LanguageInfo> e : langs.entrySet()) {
			String name = e.getValue().name().toLowerCase(Locale.ROOT);
			String region = e.getValue().region().toLowerCase(Locale.ROOT);
			if (q.isEmpty() || name.contains(q) || region.contains(q) || e.getKey().toLowerCase(Locale.ROOT).contains(q)) {
				filtered.add(e);
			}
		}

		float listOff = langBarH + 6.0F + topBarH + 6.0F;
		float startY = this.wsBoundsY + listOff;
		float availH = Math.max(40.0F, this.wsBoundsH - listOff);
		float rowH = 38.0F;
		float gap = 5.0F;
		float maxScroll = Math.max(0.0F, filtered.size() * (rowH + gap) + 6.0F - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		for (int i = 0; i < filtered.size(); i++) {
			Map.Entry<String, LanguageInfo> e = filtered.get(i);
			float ry = startY - curScrollY + i * (rowH + gap);
			if (ry + rowH < startY || ry > this.wsBoundsY + this.wsBoundsH) continue;

			boolean sel = e.getKey().equals(selectedCode);
			boolean inScissor = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;
			boolean hov = registerInputs && inScissor && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH);

			Render2D.drawRoundedPanel(graphics, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH, 8.0F,
				Render2D.multiplyAlpha(sel ? MagneticTheme.withAlpha(accentColor, 40) : (hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD), alpha),
				Render2D.multiplyAlpha(sel ? MagneticTheme.withAlpha(accentColor, 185) : (hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_BORDER), alpha));

			bold.drawString(graphics, clip(bold, e.getValue().name(), 9.2F, contentW - 92.0F),
				this.wsBoundsX + 12.0F, ry + 7.5F, 9.2F,
				Render2D.multiplyAlpha(sel ? accentColor : MagneticTheme.TEXT_PRIMARY, alpha));
			regular.drawString(graphics, e.getValue().region() + " (" + e.getKey() + ")",
				this.wsBoundsX + 12.0F, ry + 21.5F, 7.5F, Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
			if (sel) {
				bold.drawString(graphics, MagneticI18n.tr("ACTIVE", "AKTYWNY"), this.wsBoundsX + contentW - 62.0F, ry + 14.0F, 7.8F,
					Render2D.multiplyAlpha(accentColor, alpha));
			}

			if (registerInputs) {
				float y0 = Math.max(ry, startY);
				float y1 = Math.min(ry + rowH, this.wsBoundsY + this.wsBoundsH);
				if (y1 > y0) {
					this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F, y0, contentW - 4.0F, y1 - y0, () -> {
						if (!e.getKey().equals(this.minecraft.getLanguageManager().getSelected())) {
							this.minecraft.getLanguageManager().setSelected(e.getKey());
							this.minecraft.options.languageCode = e.getKey();
							this.minecraft.options.save();
							this.minecraft.reloadResourcePacks();
						}
					}));
				}
			}
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private void drawCompactOptionPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   float x, float y, float w, float h, String label, boolean state,
									   float mouseX, float mouseY, int accentColor, float alpha, boolean registerInputs, Runnable action) {
		drawCompactOptionPill(graphics, regular, bold, x, y, w, h, label,
			state ? MagneticI18n.tr("ON", "WŁ.") : MagneticI18n.tr("OFF", "WYŁ."),
			state, mouseX, mouseY, accentColor, alpha, registerInputs, action);
	}

	private void drawCompactOptionPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   float x, float y, float w, float h, String label, String stateStr, boolean state,
									   float mouseX, float mouseY, int accentColor, float alpha, boolean registerInputs, Runnable action) {
		boolean hov = registerInputs && hit(mouseX, mouseY, x, y, w, h);
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 7.0F,
			Render2D.multiplyAlpha(hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
			Render2D.multiplyAlpha(state ? MagneticTheme.withAlpha(accentColor, 145) : OBSIDIAN_BORDER, alpha));
		float stateW = regular.getWidth(stateStr, 7.5F);
		bold.drawString(graphics, clip(bold, label, 8.0F, Math.max(40.0F, w - stateW - 22.0F)), x + 10.0F, y + (h - 8.0F) * 0.5F, 8.0F,
			Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
		regular.drawString(graphics, stateStr, x + w - stateW - 10.0F,
			y + (h - 7.5F) * 0.5F, 7.5F, Render2D.multiplyAlpha(state ? accentColor : MagneticTheme.TEXT_MUTED, alpha));
		if (registerInputs) {
			this.clickZones.add(new ClickZone(x, y, w, h, action));
		}
	}

	private void renderTexturePackWorkspace(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											float mouseX, float mouseY, int accentColor,
											float curScrollY, float alpha, boolean registerInputs) {
		float contentW = this.wsBoundsW - 12.0F;
		float topBarH = 30.0F;
		float btnGap = 6.0F;
		float bw1 = Math.min(136.0F, (contentW - btnGap * 2.0F) * 0.36F);
		float bwRef = Math.min(82.0F, (contentW - btnGap * 2.0F) * 0.24F);
		float bw2 = Math.min(144.0F, Math.max(80.0F, contentW - bw1 - bwRef - btnGap * 2.0F - 4.0F));
		boolean hovOpen = registerInputs && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, this.wsBoundsY, bw1, topBarH - 4.0F);
		boolean hovRef = registerInputs && hit(mouseX, mouseY, this.wsBoundsX + 2.0F + bw1 + btnGap, this.wsBoundsY, bwRef, topBarH - 4.0F);
		boolean hovApply = registerInputs && hit(mouseX, mouseY, this.wsBoundsX + 2.0F + bw1 + bwRef + btnGap * 2.0F, this.wsBoundsY, bw2, topBarH - 4.0F);

		MagneticTheme.drawPillButton(graphics, regular, this.wsBoundsX + 2.0F, this.wsBoundsY, bw1, topBarH - 4.0F,
			clip(regular, MagneticI18n.tr("Open Pack Folder", "Otwórz folder paczek"), 8.0F, bw1 - 10.0F), 8.0F, false, hovOpen, false, Render2D.multiplyAlpha(accentColor, alpha));
		MagneticTheme.drawPillButton(graphics, regular, this.wsBoundsX + 2.0F + bw1 + btnGap, this.wsBoundsY, bwRef, topBarH - 4.0F,
			MagneticI18n.tr("Refresh", "Odśwież"), 8.0F, false, hovRef, false, Render2D.multiplyAlpha(accentColor, alpha));
		MagneticTheme.drawPillButton(graphics, bold, this.wsBoundsX + 2.0F + bw1 + bwRef + btnGap * 2.0F, this.wsBoundsY, bw2, topBarH - 4.0F,
			clip(bold, MagneticI18n.tr("Apply & Reload", "Zastosuj i przeładuj"), 8.0F, bw2 - 10.0F), 8.0F, false, hovApply, true, Render2D.multiplyAlpha(accentColor, alpha));

		if (registerInputs) {
			this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F, this.wsBoundsY, bw1, topBarH - 4.0F,
				() -> com.example.client.compat.McCompat.openPath(this.minecraft.getResourcePackDirectory())));
			this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F + bw1 + btnGap, this.wsBoundsY, bwRef, topBarH - 4.0F, () -> {
				if (this.packModel != null) {
					this.packModel.findNewPacks();
				} else {
					initPackModel();
				}
			}));
			this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F + bw1 + bwRef + btnGap * 2.0F, this.wsBoundsY, bw2, topBarH - 4.0F, () -> {
				if (this.packModel != null) {
					this.packsDirty = false;
					this.packModel.commit();
				}
			}));
		}

		String q = this.filterField.getText().trim().toLowerCase(Locale.ROOT);
		record PackRow(boolean isHeader, String header, PackSelectionModel.Entry entry, float yOff, float h) {}
		List<PackRow> rows = new ArrayList<>();
		float curY = 0.0F;
		float rowH = 54.0F;
		float headerH = 22.0F;
		float gap = 5.0F;

		List<PackSelectionModel.Entry> selFiltered = new ArrayList<>();
		for (PackSelectionModel.Entry e : this.selectedPacks) {
			if (q.isEmpty() || e.getTitle().getString().toLowerCase(Locale.ROOT).contains(q)
				|| e.getDescription().getString().toLowerCase(Locale.ROOT).contains(q)) {
				selFiltered.add(e);
			}
		}
		if (!selFiltered.isEmpty()) {
			rows.add(new PackRow(true, MagneticI18n.tr("Selected Packs (", "Aktywne paczki (") + selFiltered.size() + ")", null, curY, headerH));
			curY += headerH + 3.0F;
			for (PackSelectionModel.Entry e : selFiltered) {
				rows.add(new PackRow(false, null, e, curY, rowH));
				curY += rowH + gap;
			}
		}

		List<PackSelectionModel.Entry> availFiltered = new ArrayList<>();
		for (PackSelectionModel.Entry e : this.availablePacks) {
			if (q.isEmpty() || e.getTitle().getString().toLowerCase(Locale.ROOT).contains(q)
				|| e.getDescription().getString().toLowerCase(Locale.ROOT).contains(q)) {
				availFiltered.add(e);
			}
		}
		if (!availFiltered.isEmpty()) {
			if (curY > 0.0F) curY += 4.0F;
			rows.add(new PackRow(true, MagneticI18n.tr("Available Packs (", "Dostępne paczki (") + availFiltered.size() + ")", null, curY, headerH));
			curY += headerH + 3.0F;
			for (PackSelectionModel.Entry e : availFiltered) {
				rows.add(new PackRow(false, null, e, curY, rowH));
				curY += rowH + gap;
			}
		}

		float startY = this.wsBoundsY + topBarH + 4.0F;
		float availH = Math.max(40.0F, this.wsBoundsH - topBarH - 4.0F);
		float maxScroll = Math.max(0.0F, curY + 8.0F - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		if (rows.isEmpty()) {
			regular.drawString(graphics, MagneticI18n.tr("No resource packs found in resourcepacks/", "Brak paczek zasobów w folderze resourcepacks/"),
				this.wsBoundsX + 8.0F, startY + 12.0F, 9.0F, Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
			return;
		}

		for (PackRow item : rows) {
			float ry = startY - curScrollY + item.yOff;
			if (ry + item.h < startY || ry > this.wsBoundsY + this.wsBoundsH) continue;

			if (item.isHeader) {
				bold.drawString(graphics, item.header, this.wsBoundsX + 6.0F, ry + 5.0F, 8.5F,
					Render2D.multiplyAlpha(accentColor, alpha));
				continue;
			}

			PackSelectionModel.Entry entry = item.entry;
			boolean inView = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;
			boolean hov = registerInputs && inView && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH);
			Render2D.drawRoundedPanel(graphics, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH, 8.0F,
				Render2D.multiplyAlpha(hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(entry.isSelected() ? MagneticTheme.withAlpha(accentColor, 155) : OBSIDIAN_BORDER, alpha));

			float iconX = this.wsBoundsX + 10.0F;
			float iconY = ry + 8.0F;
			float iconSz = 38.0F;
			Render2D.drawRoundedPanel(graphics, iconX - 1.0F, iconY - 1.0F, iconSz + 2.0F, iconSz + 2.0F, 6.0F,
				Render2D.multiplyAlpha(0x8007080C, alpha), Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
			try {
				Identifier iconId = entry.getIconTexture();
				if (iconId != null) {
					Render2D.drawTextureId(graphics, this.minecraft, iconId, iconX, iconY, iconSz, iconSz, Render2D.multiplyAlpha(0xFFFFFFFF, alpha));
				}
			} catch (Throwable ignored) {
			}

			float tx = iconX + iconSz + 10.0F;
			float rightReserve = entry.isSelected() && !entry.isRequired() ? 124.0F : 84.0F;
			float maxTw = Math.max(80.0F, contentW - (tx - this.wsBoundsX) - rightReserve);

			String title = entry.getTitle().getString();
			PackCompatibility compat = entry.getCompatibility();
			boolean isCompat = compat.isCompatible();
			String compatText = isCompat
				? MagneticI18n.tr("Compatible", "Kompatybilna")
				: (compat == PackCompatibility.TOO_OLD
					? MagneticI18n.tr("Older version", "Starsza wersja")
					: MagneticI18n.tr("Newer version", "Nowsza wersja"));
			int compatBg = isCompat ? 0x2E22C55E : 0x38F59E0B;
			int compatFg = isCompat ? 0xFF4ADE80 : 0xFFFBBF24;
			float badgeW = regular.getWidth(compatText, 7.0F) + 10.0F;
			float titleW = Math.min(bold.getWidth(title, 9.5F), Math.max(40.0F, maxTw - badgeW - 6.0F));
			bold.drawString(graphics, clip(bold, title, 9.5F, titleW), tx, ry + 8.0F, 9.5F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
			Render2D.drawRoundedRect(graphics, tx + titleW + 6.0F, ry + 7.5F, badgeW, 13.0F, 4.0F, Render2D.multiplyAlpha(compatBg, alpha));
			regular.drawString(graphics, compatText, tx + titleW + 11.0F, ry + 10.0F, 7.0F, Render2D.multiplyAlpha(compatFg, alpha));

			String desc = entry.getDescription().getString().replace('\n', ' ').trim();
			if (desc.isEmpty()) desc = MagneticI18n.tr("No description in pack.mcmeta", "Brak opisu w pack.mcmeta");
			regular.drawString(graphics, clip(regular, desc, 7.5F, maxTw), tx, ry + 26.0F, 7.5F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));

			float y0 = Math.max(ry + 13.0F, startY);
			float y1 = Math.min(ry + 41.0F, this.wsBoundsY + this.wsBoundsH);
			float ax = this.wsBoundsX + contentW - 72.0F;

			if (entry.isSelected() && !entry.isRequired()) {
				float upX = ax - 46.0F;
				float dnX = ax - 24.0F;
				if (entry.canMoveUp()) {
					boolean hovUp = registerInputs && inView && hit(mouseX, mouseY, upX, ry + 15.0F, 20.0F, 24.0F);
					MagneticTheme.drawPillButton(graphics, bold, upX, ry + 15.0F, 20.0F, 24.0F, "▲", 7.5F, false, hovUp, false,
						Render2D.multiplyAlpha(accentColor, alpha));
					if (registerInputs && y1 > y0) this.clickZones.add(new ClickZone(upX, y0, 20.0F, y1 - y0, () -> { entry.moveUp(); this.packsDirty = true; }));
				}
				if (entry.canMoveDown()) {
					boolean hovDn = registerInputs && inView && hit(mouseX, mouseY, dnX, ry + 15.0F, 20.0F, 24.0F);
					MagneticTheme.drawPillButton(graphics, bold, dnX, ry + 15.0F, 20.0F, 24.0F, "▼", 7.5F, false, hovDn, false,
						Render2D.multiplyAlpha(accentColor, alpha));
					if (registerInputs && y1 > y0) this.clickZones.add(new ClickZone(dnX, y0, 20.0F, y1 - y0, () -> { entry.moveDown(); this.packsDirty = true; }));
				}
			}

			if (!entry.isRequired()) {
				String actTxt = entry.isSelected()
					? MagneticI18n.tr("Disable", "Wyłącz")
					: MagneticI18n.tr("Enable", "Włącz");
				boolean hovAct = registerInputs && inView && hit(mouseX, mouseY, ax, ry + 13.0F, 62.0F, 28.0F);
				MagneticTheme.drawPillButton(graphics, bold, ax, ry + 13.0F, 62.0F, 28.0F, actTxt, 8.0F,
					entry.isSelected(), hovAct, !entry.isSelected(), Render2D.multiplyAlpha(accentColor, alpha));
				if (registerInputs && y1 > y0) {
					this.clickZones.add(new ClickZone(ax, y0, 62.0F, y1 - y0, () -> {
						if (entry.canUnselect()) {
							entry.unselect();
							this.packsDirty = true;
						} else if (entry.canSelect()) {
							entry.select();
							this.packsDirty = true;
						}
					}));
				}
			} else {
				regular.drawString(graphics, "Wymagany", ax + 4.0F, ry + 22.0F, 7.5F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha));
			}
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private void renderMusicWorkspace(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									  float mouseX, float mouseY, int accentColor,
									  int subIdx, float curScrollY, float alpha, boolean registerInputs) {
		CustomMusicManager.ensureInitialized();
		if (subIdx == 1) {
			renderMusicFoldersSubtab(graphics, regular, bold, mouseX, mouseY, accentColor, curScrollY, alpha, registerInputs);
			return;
		}

		float contentW = this.wsBoundsW - 12.0F;
		float startY = this.wsBoundsY;
		float availH = this.wsBoundsH;

		boolean enabled = CustomMusicManager.isModuleEnabled();
		CustomMusicManager.MusicZone activeZone = CustomMusicManager.getActiveDetectedZone();
		CustomMusicManager.MusicZone sourceZone = CustomMusicManager.getCurrentSourceZone();
		String currentTrack = CustomMusicManager.getCurrentTrackName();
		String dimName = CustomMusicManager.getDetectedDimensionName();
		String biomeName = CustomMusicManager.getDetectedBiomeName();
		String statusNotice = CustomMusicManager.getStatusNotice();
		int totalTracks = CustomMusicManager.getTotalTrackCount();

		// Precompute scrollable body layout
		float statusH = 68.0F;
		float ctrlRowH = 44.0F;
		float actionBarH = 30.0F;
		float secHdrH = 22.0F;
		float zoneRowH = 36.0F;
		float gap = 7.0F;
		CustomMusicManager.MusicZone[] zones = CustomMusicManager.MusicZone.values();
		int cols = contentW >= 430.0F ? 2 : 1;
		int zoneRows = (zones.length + cols - 1) / cols;
		float totalContentH = statusH + gap + ctrlRowH + gap + ctrlRowH + gap + actionBarH + 10.0F + secHdrH + 4.0F
			+ zoneRows * (zoneRowH + 5.0F) + 8.0F;

		float maxScroll = Math.max(0.0F, totalContentH - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		float y = startY - curScrollY;
		float cardX = this.wsBoundsX + 2.0F;
		float cardW = contentW - 4.0F;
		boolean inView = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;

		// 1) Live Status / Now Playing Card
		if (y + statusH >= startY && y <= this.wsBoundsY + this.wsBoundsH) {
			boolean activePlaying = enabled && sourceZone != null && !"Brak".equals(currentTrack) && !"None".equals(currentTrack);
			int fill = activePlaying
				? MagneticTheme.lerpArgb(OBSIDIAN_CARD, MagneticTheme.withAlpha(accentColor, 46), 0.78F)
				: OBSIDIAN_CARD;
			int border = activePlaying ? MagneticTheme.withAlpha(accentColor, 165) : OBSIDIAN_BORDER;
			Render2D.drawRoundedPanel(graphics, cardX, y, cardW, statusH, 9.0F,
				Render2D.multiplyAlpha(fill, alpha), Render2D.multiplyAlpha(border, alpha));

			String zoneTag = sourceZone != null
				? ("Folder: " + sourceZone.folderName + "/  (" + sourceZone.displayName + ")")
				: (activeZone != null ? (MagneticI18n.tr("Target: ", "Cel: ") + activeZone.folderName + "/") : MagneticI18n.tr("Standby", "Tryb oczekiwania"));
			float skipW = 94.0F;
			float infoMaxW = Math.max(120.0F, cardW - skipW - 28.0F);

			bold.drawString(graphics, clip(bold, activePlaying ? ("♪ " + currentTrack) : MagneticI18n.tr("Nothing playing", "Aktualnie nic nie gra"), 10.0F, infoMaxW),
				cardX + 12.0F, y + 9.5F, 10.0F,
				Render2D.multiplyAlpha(activePlaying ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY, alpha));

			String locText = activeZone != null
				? (MagneticI18n.tr("Dimension: ", "Wymiar: ") + dimName + MagneticI18n.tr("  •  Biome: ", "  •  Biom: ") + biomeName + "  •  " + zoneTag)
				: MagneticI18n.tr("Join a world to auto-detect dimension & biome (or pick a track in Biomes & Folders)", "Dołącz do świata, aby wykrywać wymiar i biom (lub kliknij utwór w Biomy i Foldery)");
			regular.drawString(graphics, clip(regular, locText, 7.6F, infoMaxW),
				cardX + 12.0F, y + 26.0F, 7.6F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));

			String subHint = !statusNotice.isBlank()
				? statusNotice
				: (MagneticI18n.tr("Root: ~/magnetic-ecosystem/music/  •  Found ", "Baza: ~/magnetic-ecosystem/music/  •  Znaleziono ") + totalTracks + MagneticI18n.tr(" tracks (.ogg)", " utworów (.ogg)"));
			regular.drawString(graphics, clip(regular, subHint, 7.2F, cardW - 24.0F),
				cardX + 12.0F, y + 40.5F, 7.2F,
				Render2D.multiplyAlpha(!statusNotice.isBlank() ? MagneticTheme.WARNING : MagneticTheme.TEXT_MUTED, alpha));

			// Smooth crossfade progress bar along bottom edge of status card
			float fadeProg = enabled ? Mth.clamp(CustomMusicManager.getPrimaryFadeProgress(), 0.0F, 1.0F) : 0.0F;
			Render2D.drawRoundedRect(graphics, cardX + 12.0F, y + statusH - 10.0F, cardW - 24.0F, 3.0F, 1.5F,
				Render2D.multiplyAlpha(0x28FFFFFF, alpha));
			if (fadeProg > 0.01F) {
				Render2D.drawRoundedRect(graphics, cardX + 12.0F, y + statusH - 10.0F,
					Math.max(4.0F, (cardW - 24.0F) * fadeProg), 3.0F, 1.5F,
					Render2D.multiplyAlpha(accentColor, alpha));
			}

			float sx = cardX + cardW - skipW - 10.0F;
			float sy = y + 10.0F;
			boolean hovSkip = registerInputs && inView && hit(mouseX, mouseY, sx, sy, skipW, 24.0F);
			MagneticTheme.drawPillButton(graphics, regular, sx, sy, skipW, 24.0F,
				MagneticI18n.tr("Next Track", "Następny utwór"), 7.8F, false, hovSkip, false, Render2D.multiplyAlpha(accentColor, alpha));
			if (registerInputs) {
				float y0 = Math.max(sy, startY);
				float y1 = Math.min(sy + 24.0F, this.wsBoundsY + this.wsBoundsH);
				if (y1 > y0) {
					this.clickZones.add(new ClickZone(sx, y0, skipW, y1 - y0, CustomMusicManager::skipToNextTrack));
				}
			}
		}
		y += statusH + gap;

		// 2) Row 1: Toggle "Włącz Custom Music" & Mode ("Tylko Custom" / "Mix z Vanilla")
		float halfGap = 8.0F;
		float halfW = (cardW - halfGap) * 0.5F;
		if (y + ctrlRowH >= startY && y <= this.wsBoundsY + this.wsBoundsH) {
			// Left card: Enable toggle
			boolean hovEnable = registerInputs && inView && hit(mouseX, mouseY, cardX, y, halfW, ctrlRowH);
			Render2D.drawRoundedPanel(graphics, cardX, y, halfW, ctrlRowH, 8.0F,
				Render2D.multiplyAlpha(hovEnable ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(enabled ? MagneticTheme.withAlpha(accentColor, 150) : OBSIDIAN_BORDER, alpha));
			bold.drawString(graphics, MagneticI18n.tr("Enable Custom Music", "Włącz Custom Music"), cardX + 10.0F, y + 9.0F, 8.8F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
			regular.drawString(graphics, enabled
					? MagneticI18n.tr("Active (auto per biome/dimension)", "Aktywne (auto per biom/wymiar)")
					: MagneticI18n.tr("Disabled", "Wyłączone"),
				cardX + 10.0F, y + 23.5F, 7.0F,
				Render2D.multiplyAlpha(enabled ? accentColor : MagneticTheme.TEXT_MUTED, alpha));

			MotionEngine.ToggleMotion tm = this.toggleMotions.computeIfAbsent("custom_music_enable", k -> new MotionEngine.ToggleMotion(enabled));
			tm.set(enabled);
			MagneticTheme.drawToggleSwitch(graphics, cardX + halfW - 44.0F, y + (ctrlRowH - 18.0F) * 0.5F, 34.0F, 18.0F,
				tm.progress(), tm.stretchFactor(), hovEnable, Render2D.multiplyAlpha(accentColor, alpha));
			if (registerInputs) {
				float y0 = Math.max(y, startY);
				float y1 = Math.min(y + ctrlRowH, this.wsBoundsY + this.wsBoundsH);
				if (y1 > y0) {
					this.clickZones.add(new ClickZone(cardX, y0, halfW, y1 - y0,
						() -> CustomMusicManager.setModuleEnabled(!CustomMusicManager.isModuleEnabled())));
				}
			}

			// Right card: Mode selector (Custom Only / Mix with Vanilla)
			float mxCardX = cardX + halfW + halfGap;
			boolean isCustomOnly = CustomMusicManager.MODE_CUSTOM_ONLY.equals(CustomMusicManager.getMode());
			boolean hovModeCard = registerInputs && inView && hit(mouseX, mouseY, mxCardX, y, halfW, ctrlRowH);
			Render2D.drawRoundedPanel(graphics, mxCardX, y, halfW, ctrlRowH, 8.0F,
				Render2D.multiplyAlpha(hovModeCard ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
			bold.drawString(graphics, MagneticI18n.tr("Playback Mode", "Tryb odtwarzania"), mxCardX + 10.0F, y + 9.0F, 8.8F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
			regular.drawString(graphics, isCustomOnly
					? MagneticI18n.tr("Mutes default Minecraft music", "Wycisza domyślną muzykę gry")
					: MagneticI18n.tr("Plays alongside Minecraft music", "Gra razem z muzyką Minecrafta"),
				mxCardX + 10.0F, y + 23.5F, 7.0F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));

			float pillsW = Math.min(144.0F, halfW * 0.50F);
			float pillW = (pillsW - 4.0F) * 0.5F;
			float pX1 = mxCardX + halfW - pillsW - 8.0F;
			float pX2 = pX1 + pillW + 4.0F;
			float pY = y + 9.0F;
			float pH = 26.0F;
			boolean hovP1 = registerInputs && inView && hit(mouseX, mouseY, pX1, pY, pillW, pH);
			boolean hovP2 = registerInputs && inView && hit(mouseX, mouseY, pX2, pY, pillW, pH);
			MagneticTheme.drawPillButton(graphics, isCustomOnly ? bold : regular, pX1, pY, pillW, pH,
				clip(regular, MagneticI18n.tr("Custom Only", "Tylko Custom"), 7.3F, pillW - 6.0F), 7.3F, isCustomOnly, hovP1, false,
				Render2D.multiplyAlpha(accentColor, alpha));
			MagneticTheme.drawPillButton(graphics, !isCustomOnly ? bold : regular, pX2, pY, pillW, pH,
				clip(regular, MagneticI18n.tr("Mix Vanilla", "Mix z Vanilla"), 7.3F, pillW - 6.0F), 7.3F, !isCustomOnly, hovP2, false,
				Render2D.multiplyAlpha(accentColor, alpha));
			if (registerInputs) {
				float py0 = Math.max(pY, startY);
				float py1 = Math.min(pY + pH, this.wsBoundsY + this.wsBoundsH);
				if (py1 > py0) {
					this.clickZones.add(new ClickZone(pX1, py0, pillW, py1 - py0,
						() -> CustomMusicManager.setMode(CustomMusicManager.MODE_CUSTOM_ONLY)));
					this.clickZones.add(new ClickZone(pX2, py0, pillW, py1 - py0,
						() -> CustomMusicManager.setMode(CustomMusicManager.MODE_MIX_VANILLA)));
				}
			}
		}
		y += ctrlRowH + gap;

		// 3) Row 2: Full-width Volume Slider ("Głośność Custom Music")
		if (y + ctrlRowH >= startY && y <= this.wsBoundsY + this.wsBoundsH) {
			boolean hovVol = registerInputs && inView && hit(mouseX, mouseY, cardX, y, cardW, ctrlRowH);
			Render2D.drawRoundedPanel(graphics, cardX, y, cardW, ctrlRowH, 8.0F,
				Render2D.multiplyAlpha(hovVol ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(hovVol ? MagneticTheme.withAlpha(accentColor, 110) : OBSIDIAN_BORDER, alpha));

			DoubleSliderRow volRow = new DoubleSliderRow(
				MagneticI18n.tr("Custom Music Volume", "Głośność Custom Music"),
				CustomMusicManager::getVolume,
				v -> CustomMusicManager.setVolume((float) v),
				0.0, 1.0,
				v -> Math.round(v * 100.0) + "%");
			float volNorm = Mth.clamp((float) volRow.getNormalized(), 0.0F, 1.0F);
			MotionEngine.TimedValue sm = this.sliderMotions.computeIfAbsent("custom_music_vol", k -> new MotionEngine.TimedValue(volNorm));
			sm.setTarget(volNorm);
			float animNorm = Mth.clamp(sm.get(), 0.0F, 1.0F);
			String valStr = volRow.formatValue();

			bold.drawString(graphics, MagneticI18n.tr("Custom Music Volume", "Głośność Custom Music"), cardX + 10.0F, y + 9.0F, 8.8F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
			regular.drawString(graphics, MagneticI18n.tr("Scaled by Master volume with smooth crossfade", "Skalowana przez głośność główną (Master) i płynne fade-in/fade-out"),
				cardX + 10.0F, y + 23.5F, 7.0F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha));

			float sliderBlockW = Math.min(240.0F, cardW * 0.44F);
			float trackX = cardX + cardW - sliderBlockW - 8.0F;
			float valW = bold.getWidth("100%", 8.2F);
			float trackW = Math.max(70.0F, sliderBlockW - valW - 10.0F);
			float trackY = y + 20.0F;
			Render2D.drawRoundedRect(graphics, trackX, trackY, trackW, 4.5F, 2.25F, Render2D.multiplyAlpha(0x32FFFFFF, alpha));
			Render2D.drawRoundedRect(graphics, trackX, trackY, Math.max(4.5F, trackW * animNorm), 4.5F, 2.25F,
				Render2D.multiplyAlpha(accentColor, alpha));
			Render2D.drawRoundedRect(graphics, trackX + trackW * animNorm - 4.5F, trackY - 3.25F, 9.0F, 11.0F, 4.5F,
				Render2D.multiplyAlpha(0xFFFFFFFF, alpha));
			bold.drawString(graphics, valStr, trackX + trackW + 10.0F, y + 16.5F, 8.2F,
				Render2D.multiplyAlpha(accentColor, alpha));

			if (registerInputs) {
				float sy0 = Math.max(y, startY);
				float sy1 = Math.min(y + ctrlRowH, this.wsBoundsY + this.wsBoundsH);
				if (sy1 > sy0) {
					final int musicSliderId = 9901;
					this.sliderTracks.add(new SliderTrack(musicSliderId, trackX, sy0, trackW, sy1 - sy0, volRow));
					this.clickZones.add(new ClickZone(trackX - 6.0F, sy0, trackW + 12.0F, sy1 - sy0, () -> {
						this.draggingSliderId = musicSliderId;
						volRow.setNormalized(Mth.clamp((mouseX - trackX) / trackW, 0.0F, 1.0F));
					}));
				}
			}
		}
		y += ctrlRowH + gap;

		// 4) Action buttons bar: "Otwórz folder z muzyką" & "Odśwież listę utworów"
		if (y + actionBarH >= startY && y <= this.wsBoundsY + this.wsBoundsH) {
			float openW = Math.min(182.0F, (cardW - 8.0F) * 0.49F);
			float refW = Math.min(182.0F, cardW - openW - 8.0F);
			boolean hovOpen = registerInputs && inView && hit(mouseX, mouseY, cardX, y, openW, actionBarH);
			boolean hovRef = registerInputs && inView && hit(mouseX, mouseY, cardX + openW + 8.0F, y, refW, actionBarH);

			MagneticTheme.drawPillButton(graphics, bold, cardX, y, openW, actionBarH,
				MagneticI18n.tr("Open Music Folder", "Otwórz folder z muzyką"), 8.2F, false, hovOpen, true, Render2D.multiplyAlpha(accentColor, alpha));
			MagneticTheme.drawPillButton(graphics, regular, cardX + openW + 8.0F, y, refW, actionBarH,
				MagneticI18n.tr("Refresh Track List", "Odśwież listę utworów"), 8.2F, false, hovRef, false, Render2D.multiplyAlpha(accentColor, alpha));

			if (registerInputs) {
				float by0 = Math.max(y, startY);
				float by1 = Math.min(y + actionBarH, this.wsBoundsY + this.wsBoundsH);
				if (by1 > by0) {
					this.clickZones.add(new ClickZone(cardX, by0, openW, by1 - by0, CustomMusicManager::openMusicFolder));
					this.clickZones.add(new ClickZone(cardX + openW + 8.0F, by0, refW, by1 - by0, CustomMusicManager::rescanPlaylists));
				}
			}
		}
		y += actionBarH + 10.0F;

		// 5) Folder overview section (shows track counts for all 8 folders + highlights active zone)
		if (y + secHdrH >= startY && y <= this.wsBoundsY + this.wsBoundsH) {
			bold.drawString(graphics, MagneticI18n.tr("BIOME & DIMENSION FOLDERS (.OGG)", "FOLDERY BIOMÓW I WYMIARÓW (.OGG)"), cardX + 2.0F, y + 6.0F, 8.2F,
				Render2D.multiplyAlpha(accentColor, alpha));
			Render2D.drawRoundedRect(graphics, cardX + 2.0F, y + secHdrH - 2.0F, cardW - 4.0F, 1.0F, 0.0F,
				Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
		}
		y += secHdrH + 4.0F;

		float colGap = 8.0F;
		float cellW = cols == 2 ? (cardW - colGap) * 0.5F : cardW;
		for (int i = 0; i < zones.length; i++) {
			int r = i / cols;
			int c = i % cols;
			float zx = cardX + c * (cellW + colGap);
			float zy = y + r * (zoneRowH + 5.0F);
			if (zy + zoneRowH < startY || zy > this.wsBoundsY + this.wsBoundsH) continue;

			CustomMusicManager.MusicZone z = zones[i];
			boolean isTargetOrPlaying = (z == activeZone || z == sourceZone);
			int count = CustomMusicManager.getTracks(z).size();
			boolean hov = registerInputs && inView && hit(mouseX, mouseY, zx, zy, cellW, zoneRowH);

			int fill = isTargetOrPlaying
				? MagneticTheme.lerpArgb(OBSIDIAN_CARD, MagneticTheme.withAlpha(accentColor, 40), 0.72F)
				: (hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD);
			int border = isTargetOrPlaying ? MagneticTheme.withAlpha(accentColor, 160) : OBSIDIAN_BORDER;
			Render2D.drawRoundedPanel(graphics, zx, zy, cellW, zoneRowH, 8.0F,
				Render2D.multiplyAlpha(fill, alpha), Render2D.multiplyAlpha(border, alpha));

			bold.drawString(graphics, z.displayName, zx + 10.0F, zy + 7.5F, 8.5F,
				Render2D.multiplyAlpha(isTargetOrPlaying ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY, alpha));
			regular.drawString(graphics, "music/" + z.folderName + "/", zx + 10.0F, zy + 20.5F, 7.0F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha));

			String cntTxt = count == 0 ? MagneticI18n.tr("Empty", "Pusty") : (count + " .ogg");
			float cw = bold.getWidth(cntTxt, 7.8F);
			bold.drawString(graphics, cntTxt, zx + cellW - cw - 10.0F, zy + 13.5F, 7.8F,
				Render2D.multiplyAlpha(count > 0 ? accentColor : MagneticTheme.TEXT_MUTED, alpha));

			if (registerInputs) {
				float zy0 = Math.max(zy, startY);
				float zy1 = Math.min(zy + zoneRowH, this.wsBoundsY + this.wsBoundsH);
				if (zy1 > zy0) {
					this.clickZones.add(new ClickZone(zx, zy0, cellW, zy1 - zy0, () -> switchSubCategory(1)));
				}
			}
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private void renderMusicFoldersSubtab(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										  float mouseX, float mouseY, int accentColor,
										  float curScrollY, float alpha, boolean registerInputs) {
		float contentW = this.wsBoundsW - 12.0F;
		float cardX = this.wsBoundsX + 2.0F;
		float cardW = contentW - 4.0F;
		float topBarH = 28.0F;

		float openW = Math.min(168.0F, (cardW - 8.0F) * 0.45F);
		float refW = Math.min(164.0F, (cardW - 8.0F) * 0.45F);
		boolean hovOpen = registerInputs && hit(mouseX, mouseY, cardX, this.wsBoundsY, openW, topBarH - 2.0F);
		boolean hovRef = registerInputs && hit(mouseX, mouseY, cardX + openW + 8.0F, this.wsBoundsY, refW, topBarH - 2.0F);
		MagneticTheme.drawPillButton(graphics, bold, cardX, this.wsBoundsY, openW, topBarH - 2.0F,
			MagneticI18n.tr("Open Music Folder", "Otwórz folder z muzyką"), 8.0F, false, hovOpen, true, Render2D.multiplyAlpha(accentColor, alpha));
		MagneticTheme.drawPillButton(graphics, regular, cardX + openW + 8.0F, this.wsBoundsY, refW, topBarH - 2.0F,
			MagneticI18n.tr("Refresh Track List", "Odśwież listę utworów"), 8.0F, false, hovRef, false, Render2D.multiplyAlpha(accentColor, alpha));
		if (registerInputs) {
			this.clickZones.add(new ClickZone(cardX, this.wsBoundsY, openW, topBarH - 2.0F, CustomMusicManager::openMusicFolder));
			this.clickZones.add(new ClickZone(cardX + openW + 8.0F, this.wsBoundsY, refW, topBarH - 2.0F, CustomMusicManager::rescanPlaylists));
		}

		float startY = this.wsBoundsY + topBarH + 6.0F;
		float availH = Math.max(40.0F, this.wsBoundsH - topBarH - 6.0F);
		String q = this.filterField.getText().trim().toLowerCase(Locale.ROOT);
		String currentTrack = CustomMusicManager.getCurrentTrackName();
		CustomMusicManager.MusicZone sourceZone = CustomMusicManager.getCurrentSourceZone();

		record MusicListItem(boolean isHeader, CustomMusicManager.MusicZone zone, java.nio.file.Path track, String emptyMsg, float yOff, float h) {}
		List<MusicListItem> items = new ArrayList<>();
		float curY = 0.0F;
		float hdrH = 22.0F;
		float itemH = 34.0F;
		float gap = 5.0F;

		for (CustomMusicManager.MusicZone z : CustomMusicManager.MusicZone.values()) {
			List<java.nio.file.Path> tracks = CustomMusicManager.getTracks(z);
			List<java.nio.file.Path> matched = new ArrayList<>();
			for (java.nio.file.Path p : tracks) {
				String fname = p.getFileName().toString();
				if (q.isEmpty() || fname.toLowerCase(Locale.ROOT).contains(q)
					|| z.folderName.contains(q) || z.displayName.toLowerCase(Locale.ROOT).contains(q)) {
					matched.add(p);
				}
			}
			if (!q.isEmpty() && matched.isEmpty()) {
				continue;
			}
			items.add(new MusicListItem(true, z, null, null, curY, hdrH));
			curY += hdrH + 3.0F;
			if (matched.isEmpty()) {
				items.add(new MusicListItem(false, z, null,
					MagneticI18n.tr("No .ogg files — place tracks in music/", "Brak plików .ogg — wrzuć utwory do music/") + z.folderName + "/", curY, 28.0F));
				curY += 28.0F + gap;
			} else {
				for (java.nio.file.Path p : matched) {
					items.add(new MusicListItem(false, z, p, null, curY, itemH));
					curY += itemH + gap;
				}
			}
			curY += 4.0F;
		}

		float maxScroll = Math.max(0.0F, curY + 6.0F - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		boolean inView = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;
		for (MusicListItem it : items) {
			float ry = startY - curScrollY + it.yOff;
			if (ry + it.h < startY || ry > this.wsBoundsY + this.wsBoundsH) continue;

			if (it.isHeader) {
				int count = CustomMusicManager.getTracks(it.zone).size();
				String title = it.zone.displayName.toUpperCase(Locale.ROOT) + "  •  music/" + it.zone.folderName + "/  (" + count + ")";
				bold.drawString(graphics, title, cardX + 2.0F, ry + 5.0F, 8.0F, Render2D.multiplyAlpha(accentColor, alpha));
				Render2D.drawRoundedRect(graphics, cardX + 2.0F, ry + hdrH - 2.0F, cardW - 4.0F, 1.0F, 0.0F,
					Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
				continue;
			}

			if (it.track == null) {
				Render2D.drawRoundedPanel(graphics, cardX, ry, cardW, it.h, 7.0F,
					Render2D.multiplyAlpha(0x520B0D12, alpha), Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
				regular.drawString(graphics, it.emptyMsg, cardX + 10.0F, ry + 9.0F, 7.4F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha));
				continue;
			}

			String fname = it.track.getFileName().toString();
			boolean isPlayingThis = it.zone == sourceZone && fname.equals(currentTrack);
			boolean hov = registerInputs && inView && hit(mouseX, mouseY, cardX, ry, cardW, it.h);
			int fill = isPlayingThis
				? MagneticTheme.lerpArgb(OBSIDIAN_CARD, MagneticTheme.withAlpha(accentColor, 42), 0.72F)
				: (hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD);
			int border = isPlayingThis ? MagneticTheme.withAlpha(accentColor, 165) : OBSIDIAN_BORDER;
			Render2D.drawRoundedPanel(graphics, cardX, ry, cardW, it.h, 7.5F,
				Render2D.multiplyAlpha(fill, alpha), Render2D.multiplyAlpha(border, alpha));

			bold.drawString(graphics, clip(bold, (isPlayingThis ? "♪ " : "") + fname, 8.6F, cardW - 108.0F),
				cardX + 10.0F, ry + 11.5F, 8.6F,
				Render2D.multiplyAlpha(isPlayingThis ? accentColor : MagneticTheme.TEXT_PRIMARY, alpha));
			String actionLbl = isPlayingThis ? MagneticI18n.tr("Playing", "Odtwarzane") : MagneticI18n.tr("Play", "Odtwórz");
			float aw = regular.getWidth(actionLbl, 7.6F);
			regular.drawString(graphics, actionLbl, cardX + cardW - aw - 12.0F, ry + 12.0F, 7.6F,
				Render2D.multiplyAlpha(isPlayingThis ? accentColor : MagneticTheme.TEXT_SECONDARY, alpha));

			if (registerInputs) {
				float ry0 = Math.max(ry, startY);
				float ry1 = Math.min(ry + it.h, this.wsBoundsY + this.wsBoundsH);
				if (ry1 > ry0) {
					final CustomMusicManager.MusicZone targetZ = it.zone;
					final java.nio.file.Path targetP = it.track;
					this.clickZones.add(new ClickZone(cardX, ry0, cardW, ry1 - ry0,
						() -> CustomMusicManager.playSpecificTrack(targetZ, targetP)));
				}
			}
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private void renderModsWorkspace(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									 float mouseX, float mouseY, int accentColor,
									 float curScrollY, float alpha, boolean registerInputs) {
		float contentW = this.wsBoundsW - 12.0F;
		boolean modMenuLoaded = FabricLoader.getInstance().isModLoaded("modmenu");
		String q = this.filterField.getText().trim().toLowerCase(Locale.ROOT);
		List<ModContainer> filtered = new ArrayList<>();
		for (ModContainer mcMod : this.allMods) {
			ModMetadata meta = mcMod.getMetadata();
			if (!q.isEmpty() && !meta.getName().toLowerCase(Locale.ROOT).contains(q) && !meta.getId().toLowerCase(Locale.ROOT).contains(q)) {
				continue;
			}
			filtered.add(mcMod);
		}

		float topOff;
		if (modMenuLoaded) {
			float mmW = 166.0F;
			boolean hovMm = registerInputs && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, this.wsBoundsY, mmW, 26.0F);
			MagneticTheme.drawPillButton(graphics, bold, this.wsBoundsX + 2.0F, this.wsBoundsY, mmW, 26.0F,
				MagneticI18n.tr("Open Full ModMenu", "Otwórz pełny ekran ModMenu"), 8.2F, false, hovMm, true, Render2D.multiplyAlpha(accentColor, alpha));
			if (registerInputs) {
				this.clickZones.add(new ClickZone(this.wsBoundsX + 2.0F, this.wsBoundsY, mmW, 26.0F, this::tryOpenModMenuScreen));
			}
			regular.drawString(graphics, MagneticI18n.tr("Loaded ", "Załadowano ") + filtered.size() + MagneticI18n.tr(" mods", " modów"),
				this.wsBoundsX + mmW + 14.0F, this.wsBoundsY + 8.0F, 8.2F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
			topOff = 34.0F;
		} else {
			regular.drawString(graphics, MagneticI18n.tr("Loaded Fabric mods: ", "Załadowane mody Fabric: ") + filtered.size(),
				this.wsBoundsX + 4.0F, this.wsBoundsY + 5.0F, 8.5F,
				Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
			topOff = 24.0F;
		}

		float startY = this.wsBoundsY + topOff;
		float availH = Math.max(40.0F, this.wsBoundsH - topOff);
		float rowH = 42.0F;
		float gap = 5.0F;
		float maxScroll = Math.max(0.0F, filtered.size() * (rowH + gap) + 6.0F - availH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		for (int i = 0; i < filtered.size(); i++) {
			ModMetadata meta = filtered.get(i).getMetadata();
			float ry = startY - curScrollY + i * (rowH + gap);
			if (ry + rowH < startY || ry > this.wsBoundsY + this.wsBoundsH) continue;

			boolean inView = mouseY >= startY && mouseY <= this.wsBoundsY + this.wsBoundsH;
			boolean hov = registerInputs && inView && hit(mouseX, mouseY, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH);
			Render2D.drawRoundedPanel(graphics, this.wsBoundsX + 2.0F, ry, contentW - 4.0F, rowH, 8.0F,
				Render2D.multiplyAlpha(hov ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));

			float tw = contentW - 118.0F;
			bold.drawString(graphics, clip(bold, meta.getName(), 9.2F, tw),
				this.wsBoundsX + 12.0F, ry + 7.5F, 9.2F, Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
			String desc = meta.getDescription().isBlank() ? ("ID: " + meta.getId()) : meta.getDescription().replace('\n', ' ');
			regular.drawString(graphics, clip(regular, desc, 7.0F, tw),
				this.wsBoundsX + 12.0F, ry + 22.5F, 7.0F, Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));

			String ver = "v" + meta.getVersion().getFriendlyString();
			float vw = regular.getWidth(ver, 7.5F);
			regular.drawString(graphics, ver, this.wsBoundsX + contentW - vw - 14.0F, ry + 15.0F, 7.5F,
				Render2D.multiplyAlpha(accentColor, alpha));
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, startY, availH, maxScroll, accentColor);
		}
	}

	private void renderSettingRows(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								   float mouseX, float mouseY, int accentColor, List<SettingRow> rows,
								   float curScrollY, float alpha, boolean registerInputs) {
		float contentW = this.wsBoundsW - 12.0F;
		int cols = contentW >= 430.0F ? 2 : 1;
		float colGap = 10.0F;
		float cellW = cols == 2 ? (contentW - 8.0F - colGap) * 0.5F : (contentW - 8.0F);
		float rowH = 42.0F;
		float rowGap = 6.0F;
		float headerH = 22.0F;

		record PlacedRow(int index, SettingRow row, float xOff, float yOff, float w, float h) {}
		List<PlacedRow> placed = new ArrayList<>(rows.size());
		float curY = 0.0F;
		int col = 0;

		for (int i = 0; i < rows.size(); i++) {
			SettingRow row = rows.get(i);
			if (row instanceof HeaderRow) {
				if (col > 0) {
					curY += rowH + rowGap;
					col = 0;
				}
				if (curY > 0.0F) curY += 6.0F;
				placed.add(new PlacedRow(i, row, 4.0F, curY, contentW - 8.0F, headerH));
				curY += headerH + 4.0F;
			} else {
				float xOff = 4.0F + col * (cellW + colGap);
				placed.add(new PlacedRow(i, row, xOff, curY, cellW, rowH));
				col++;
				if (col >= cols) {
					col = 0;
					curY += rowH + rowGap;
				}
			}
		}
		if (col > 0) {
			curY += rowH + rowGap;
		}

		float maxScroll = Math.max(0.0F, curY + 8.0F - this.wsBoundsH);
		if (registerInputs) {
			this.scroller.setMaxScroll(maxScroll);
		}

		if (placed.isEmpty()) {
			regular.drawString(graphics, MagneticI18n.tr("No matching settings", "Brak pasujących ustawień"), this.wsBoundsX + 8.0F, this.wsBoundsY + 12.0F,
				9.0F, Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
			return;
		}

		for (PlacedRow item : placed) {
			float rx = this.wsBoundsX + item.xOff;
			float ry = this.wsBoundsY - curScrollY + item.yOff;
			if (ry + item.h < this.wsBoundsY || ry > this.wsBoundsY + this.wsBoundsH) continue;

			SettingRow row = item.row;
			if (row instanceof HeaderRow hr) {
				bold.drawString(graphics, hr.title.toUpperCase(Locale.ROOT), rx + 2.0F, ry + 6.0F, 8.2F,
					Render2D.multiplyAlpha(accentColor, alpha));
				Render2D.drawRoundedRect(graphics, rx + 2.0F, ry + headerH - 2.0F, item.w - 4.0F, 1.0F, 0.0F,
					Render2D.multiplyAlpha(OBSIDIAN_BORDER, alpha));
				continue;
			}

			boolean inView = mouseY >= this.wsBoundsY && mouseY <= this.wsBoundsY + this.wsBoundsH;
			boolean hovCell = registerInputs && this.openDropdown == null && inView && hit(mouseX, mouseY, rx, ry, item.w, item.h);
			Render2D.drawRoundedPanel(graphics, rx, ry, item.w, item.h, 8.0F,
				Render2D.multiplyAlpha(hovCell ? OBSIDIAN_CARD_HOVER : OBSIDIAN_CARD, alpha),
				Render2D.multiplyAlpha(hovCell ? MagneticTheme.withAlpha(accentColor, 110) : OBSIDIAN_BORDER, alpha));

			float ctrlW = Math.min(130.0F, item.w * 0.44F);
			float ctrlX = rx + item.w - ctrlW - 8.0F;
			float labelMaxW = Math.max(70.0F, ctrlX - (rx + 10.0F) - 8.0F);
			float y0 = Math.max(ry, this.wsBoundsY);
			float y1 = Math.min(ry + item.h, this.wsBoundsY + this.wsBoundsH);

			if (row instanceof BoolRow br) {
				bold.drawString(graphics, clip(bold, br.label, 8.8F, labelMaxW), rx + 10.0F, ry + 9.0F, 8.8F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
				boolean on = br.getter.getAsBoolean();
				regular.drawString(graphics, on ? MagneticI18n.tr("Enabled", "Włączono") : MagneticI18n.tr("Disabled", "Wyłączono"), rx + 10.0F, ry + 23.0F, 7.0F,
					Render2D.multiplyAlpha(on ? accentColor : MagneticTheme.TEXT_MUTED, alpha));
				MotionEngine.ToggleMotion tm = this.toggleMotions.computeIfAbsent(br.label, k -> new MotionEngine.ToggleMotion(on));
				tm.set(on);
				float swW = 36.0F;
				float swH = 18.0F;
				float swX = ctrlX + ctrlW - swW;
				float swY = ry + (item.h - swH) * 0.5F;
				MagneticTheme.drawToggleSwitch(graphics, swX, swY, swW, swH, tm.progress(), tm.stretchFactor(), hovCell,
					Render2D.multiplyAlpha(accentColor, alpha));
				if (registerInputs && y1 > y0) {
					this.clickZones.add(new ClickZone(rx, y0, item.w, y1 - y0,
						() -> br.setter.accept(!br.getter.getAsBoolean())));
				}
			} else if (row instanceof SliderRow sr) {
				bold.drawString(graphics, clip(bold, sr.label(), 8.8F, labelMaxW), rx + 10.0F, ry + 9.0F, 8.8F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
				String valStr = sr.formatValue();
				regular.drawString(graphics, clip(regular, MagneticI18n.tr("Value: ", "Wartość: ") + valStr, 7.0F, labelMaxW), rx + 10.0F, ry + 23.0F, 7.0F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha));
				float norm = Mth.clamp((float) sr.getNormalized(), 0.0F, 1.0F);
				MotionEngine.TimedValue sm = this.sliderMotions.computeIfAbsent(sr.label(), k -> new MotionEngine.TimedValue(norm));
				sm.setTarget(norm);
				float animNorm = Mth.clamp(sm.get(), 0.0F, 1.0F);
				float valW = regular.getWidth(valStr, 8.0F);
				float trackW = Math.max(52.0F, ctrlW - valW - 10.0F);
				float trackX = ctrlX;
				float trackY = ry + 19.0F;
				Render2D.drawRoundedRect(graphics, trackX, trackY, trackW, 4.5F, 2.25F, Render2D.multiplyAlpha(0x32FFFFFF, alpha));
				Render2D.drawRoundedRect(graphics, trackX, trackY, Math.max(4.5F, trackW * animNorm), 4.5F, 2.25F,
					Render2D.multiplyAlpha(accentColor, alpha));
				Render2D.drawRoundedRect(graphics, trackX + trackW * animNorm - 4.5F, trackY - 3.25F, 9.0F, 11.0F, 4.5F,
					Render2D.multiplyAlpha(0xFFFFFFFF, alpha));
				bold.drawString(graphics, valStr, trackX + trackW + 8.0F, ry + 15.5F, 8.0F,
					Render2D.multiplyAlpha(accentColor, alpha));

				if (registerInputs && y1 > y0) {
					final int sliderId = item.index;
					this.sliderTracks.add(new SliderTrack(sliderId, trackX, y0, trackW, y1 - y0, sr));
					this.clickZones.add(new ClickZone(trackX - 6.0F, y0, trackW + 12.0F, y1 - y0, () -> {
						this.draggingSliderId = sliderId;
						sr.setNormalized(Mth.clamp((mouseX - trackX) / trackW, 0.0F, 1.0F));
					}));
				}
			} else if (row instanceof EnumRow er) {
				bold.drawString(graphics, clip(bold, er.label, 8.8F, labelMaxW), rx + 10.0F, ry + 9.0F, 8.8F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
				regular.drawString(graphics, clip(regular, MagneticI18n.tr("Select option", "Wybierz wariant"), 7.0F, labelMaxW), rx + 10.0F, ry + 23.0F, 7.0F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_MUTED, alpha));
				float dropW = Math.min(128.0F, ctrlW);
				float dropX = ctrlX + ctrlW - dropW;
				float dropY = ry + 8.0F;
				float dropH = 26.0F;
				boolean isOpen = this.openDropdown != null && this.openDropdown.rowIndex == item.index;
				Render2D.drawRoundedPanel(graphics, dropX, dropY, dropW, dropH, 6.0F,
					Render2D.multiplyAlpha(isOpen ? OBSIDIAN_CARD_HOVER : 0xB80B0D12, alpha),
					Render2D.multiplyAlpha(isOpen ? MagneticTheme.withAlpha(accentColor, 200) : OBSIDIAN_BORDER, alpha));
				String curVal = er.currentDisplay();
				regular.drawString(graphics, clip(regular, curVal, 8.0F, dropW - 22.0F), dropX + 8.0F, dropY + 7.5F, 8.0F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
				regular.drawString(graphics, isOpen ? "^" : "v", dropX + dropW - 14.0F, dropY + 7.5F, 7.5F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
				if (registerInputs) {
					final int rIdx = item.index;
					float dy0 = Math.max(dropY, this.wsBoundsY);
					float dy1 = Math.min(dropY + dropH, this.wsBoundsY + this.wsBoundsH);
					if (dy1 > dy0) {
						this.clickZones.add(new ClickZone(dropX, dy0, dropW, dy1 - dy0, () -> {
							if (this.openDropdown != null && this.openDropdown.rowIndex == rIdx) {
								this.openDropdown = null;
							} else {
								this.openDropdown = new DropdownState(rIdx, dropX, dropY + dropH + 4.0F, dropW, er);
							}
						}));
					}
				}
			} else if (row instanceof ActionRow ar) {
				bold.drawString(graphics, clip(bold, ar.label, 8.8F, labelMaxW), rx + 10.0F, ry + 9.0F, 8.8F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
				regular.drawString(graphics, clip(regular, ar.desc, 7.0F, labelMaxW), rx + 10.0F, ry + 23.0F, 7.0F,
					Render2D.multiplyAlpha(MagneticTheme.TEXT_SECONDARY, alpha));
				float btnW = Math.min(104.0F, ctrlW);
				float bx = ctrlX + ctrlW - btnW;
				float by = ry + 8.0F;
				boolean hovBtn = registerInputs && inView && hit(mouseX, mouseY, bx, by, btnW, 26.0F);
				MagneticTheme.drawPillButton(graphics, bold, bx, by, btnW, 26.0F, clip(bold, ar.btnText, 8.0F, btnW - 10.0F),
					7.0F, false, hovBtn, false, Render2D.multiplyAlpha(accentColor, alpha));
				if (registerInputs) {
					float by0 = Math.max(by, this.wsBoundsY);
					float by1 = Math.min(by + 26.0F, this.wsBoundsY + this.wsBoundsH);
					if (by1 > by0) {
						this.clickZones.add(new ClickZone(bx, by0, btnW, by1 - by0, () -> ar.action.accept(accentColor)));
					}
				}
			}
		}

		if (registerInputs) {
			renderWorkspaceScrollbar(graphics, this.wsBoundsY, this.wsBoundsH, maxScroll, accentColor);
		}
	}

	private void renderWorkspaceScrollbar(GuiGraphicsExtractor graphics, float trackY, float trackH,
										  float maxScroll, int accentColor) {
		this.scrollbarTrackY = trackY;
		this.scrollbarTrackH = Math.max(1.0F, trackH);
		this.scrollbarMax = maxScroll;
		if (maxScroll <= 0.5F) return;

		float sbX = this.wsBoundsX + this.wsBoundsW - 6.0F;
		Render2D.drawScrollbar(graphics, sbX, trackY, trackH, this.scrollY, maxScroll, trackH, accentColor, this.draggingScrollbar);
		this.clickZones.add(new ClickZone(sbX - 5.0F, trackY, 15.0F, trackH, () -> this.draggingScrollbar = true));
	}

	private void renderDropdownMenu(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									float mouseX, float mouseY, int accentColor) {
		DropdownState dd = this.openDropdown;
		List<?> values = dd.row.allValues;
		float itemH = 24.0F;
		float mh = Math.min(values.size() * itemH + 8.0F, Math.max(60.0F, this.wsBoundsH - 12.0F));
		float my = Mth.clamp(dd.y, this.wsBoundsY, Math.max(this.wsBoundsY, this.wsBoundsY + this.wsBoundsH - mh));

		this.openDropdownMenuX = dd.x;
		this.openDropdownMenuY = my;
		this.openDropdownMenuW = dd.w;
		this.openDropdownMenuH = mh;

		Render2D.drawRoundedPanel(graphics, dd.x, my, dd.w, mh, 8.0F, 0xF50B0D13, MagneticTheme.withAlpha(accentColor, 185));

		for (int i = 0; i < values.size(); i++) {
			Object v = values.get(i);
			float iy = my + 4.0F + i * itemH;
			if (iy + itemH > my + mh) break;
			boolean selected = v.equals(dd.row.getRaw());
			boolean hov = hit(mouseX, mouseY, dd.x + 4.0F, iy, dd.w - 8.0F, itemH - 2.0F);
			if (selected || hov) {
				Render2D.drawRoundedPanel(graphics, dd.x + 4.0F, iy, dd.w - 8.0F, itemH - 2.0F, 5.0F,
					selected ? MagneticTheme.withAlpha(accentColor, 48) : 0x26FFFFFF,
					selected ? MagneticTheme.withAlpha(accentColor, 175) : 0x00000000);
			}
			String txt = dd.row.format(v);
			(selected ? bold : regular).drawString(graphics, clip(regular, txt, 8.5F, dd.w - 18.0F),
				dd.x + 10.0F, iy + 6.0F, 8.5F, selected ? accentColor : MagneticTheme.TEXT_PRIMARY);
			final int optIdx = i;
			this.clickZones.add(new ClickZone(dd.x + 4.0F, iy, dd.w - 8.0F, itemH - 2.0F, () -> {
				dd.row.selectIndex(optIdx);
				this.openDropdown = null;
			}));
		}
	}

	private void tryOpenSodiumScreen() {
		try {
			Class<?> cls = Class.forName("net.caffeinemc.mods.sodium.client.gui.SodiumOptionsGUI");
			try {
				Method create = cls.getMethod("createScreen", Screen.class);
				com.example.client.compat.McCompat.setScreen(this.minecraft, (Screen) create.invoke(null, this));
				return;
			} catch (NoSuchMethodException ignored) {
			}
			Constructor<?> ctor = cls.getConstructor(Screen.class);
			com.example.client.compat.McCompat.setScreen(this.minecraft, (Screen) ctor.newInstance(this));
		} catch (Throwable ignored) {
		}
	}

	private void tryOpenIrisScreen() {
		try {
			Class<?> cls = Class.forName("net.irisshaders.iris.gui.screen.ShaderPackScreen");
			Constructor<?> ctor = cls.getConstructor(Screen.class);
			com.example.client.compat.McCompat.setScreen(this.minecraft, (Screen) ctor.newInstance(this));
		} catch (Throwable ignored) {
		}
	}

	private void tryOpenModMenuScreen() {
		try {
			Class<?> cls = Class.forName("com.terraformersmc.modmenu.gui.ModsScreen");
			Constructor<?> ctor = cls.getConstructor(Screen.class);
			com.example.client.compat.McCompat.setScreen(this.minecraft, (Screen) ctor.newInstance(this));
		} catch (Throwable ignored) {
		}
	}

	private void renderClockCard(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								 float clockX, float topY, float clockW, float clockH, boolean compact, int accentColor) {
		Render2D.drawRoundedPanel(graphics, clockX, topY, clockW, clockH, 8.0F, OBSIDIAN_CARD, OBSIDIAN_BORDER);
		LocalTime nowTime = LocalTime.now();
		LocalDate nowDate = LocalDate.now();
		String hm = nowTime.format(TIME_HM);
		String sec = nowTime.format(TIME_SEC);
		String dateStr = capitalize(nowDate.format(MagneticI18n.isPolish() ? DATE_PL : DATE_EN));

		float hmSz = compact ? 13.5F : 15.0F;
		float secSz = compact ? 7.5F : 8.2F;
		float hmW = bold.getWidth(hm, hmSz);
		float secW = regular.getWidth(sec, secSz);
		float tx = clockX + (clockW - (hmW + secW + 2.0F)) * 0.5F;
		bold.drawString(graphics, hm, tx, topY + (compact ? 4.5F : 5.5F), hmSz, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, sec, tx + hmW + 2.0F, topY + (compact ? 8.5F : 10.5F), secSz, accentColor);
		float dw = regular.getWidth(dateStr, 7.2F);
		regular.drawString(graphics, dateStr, clockX + (clockW - dw) * 0.5F, topY + clockH - 12.5F, 7.2F, MagneticTheme.TEXT_SECONDARY);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (this.listeningKey != null) {
			this.listeningKey.setKey(InputConstants.Type.MOUSE.getOrCreate(event.button()));
			this.listeningKey = null;
			KeyMapping.resetMapping();
			if (this.minecraft != null && this.minecraft.options != null) {
				this.minecraft.options.save();
			}
			return true;
		}
		float mx = (float) event.x();
		float my = (float) event.y();
		if (MagneticTheme.isRightClick(event.button()) && this.openDropdown != null) {
			this.openDropdown = null;
			return true;
		}
		if (!MagneticTheme.isLeftClick(event.button())) {
			return super.mouseClicked(event, doubleClick);
		}
		if (this.openDropdown != null && !hit(mx, my, this.openDropdownMenuX, this.openDropdownMenuY, this.openDropdownMenuW, this.openDropdownMenuH)) {
			this.openDropdown = null;
			return true;
		}
		this.filterFocused = false;
		this.filterField.setFocused(false);
		this.waypointNameFocused = false;
		this.waypointNameField.setFocused(false);
		for (int i = this.clickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.clickZones.get(i);
			if (hit(mx, my, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				if (this.draggingScrollbar) {
					updateScrollbarFromMouse(my);
				}
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	private void updateScrollbarFromMouse(float mouseY) {
		float ratio = Mth.clamp((mouseY - this.scrollbarTrackY) / Math.max(1.0F, this.scrollbarTrackH), 0.0F, 1.0F);
		this.scroller.scrollTo(ratio * this.scrollbarMax);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		this.draggingSliderId = -1;
		this.draggingScrollbar = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (this.draggingScrollbar) {
			updateScrollbarFromMouse((float) event.y());
			return true;
		}
		if (this.draggingSliderId >= 0) {
			for (SliderTrack st : this.sliderTracks) {
				if (st.id == this.draggingSliderId) {
					st.row.setNormalized(Mth.clamp(((float) event.x() - st.trackX) / st.trackW, 0.0F, 1.0F));
					return true;
				}
			}
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (hit((float) mouseX, (float) mouseY, this.leftRailBoundsX, this.leftRailBoundsY, this.leftRailBoundsW, this.leftRailBoundsH)) {
			this.leftRailScroller.onScroll(scrollY);
			return true;
		}
		if (hit((float) mouseX, (float) mouseY, this.wsBoundsX, this.wsBoundsY, this.wsBoundsW, this.wsBoundsH)) {
			this.openDropdown = null;
			this.scroller.onScroll(scrollY);
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (this.waypointNameFocused) {
			return this.waypointNameField.charTyped(event);
		}
		if (this.filterFocused) {
			this.scroller.scrollToTop();
			return this.filterField.charTyped(event);
		}
		return super.charTyped(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (this.listeningClickGuiKey) {
			if (event.key() != InputConstants.KEY_ESCAPE) {
				InputConstants.Key k = InputConstants.getKey(event);
				int code = (k != null && k.getType() == com.example.client.compat.McCompat.keyType() && k.getValue() > 0)
					? k.getValue()
					: event.key();
				MagneticModules.config().clickGuiKeyCode = code;
				MagneticModules.config().clickGuiKeyName = com.example.client.compat.McCompat.keyCodeToName(code, "key.keyboard.right.shift");
				MagneticModules.save();
				MagneticKeybinds.syncKeyMappingFromConfig();
				if (this.minecraft != null && this.minecraft.options != null) {
					this.minecraft.options.save();
				}
			}
			this.listeningClickGuiKey = false;
			return true;
		}
		if (this.listeningKey != null) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.listeningKey.setKey(InputConstants.UNKNOWN);
			} else {
				this.listeningKey.setKey(InputConstants.getKey(event));
			}
			this.listeningKey = null;
			KeyMapping.resetMapping();
			if (this.minecraft != null && this.minecraft.options != null) {
				this.minecraft.options.save();
			}
			return true;
		}
		if (this.openDropdown != null && event.key() == InputConstants.KEY_ESCAPE) {
			this.openDropdown = null;
			return true;
		}
		if (this.waypointNameFocused) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.waypointNameFocused = false;
				this.waypointNameField.setFocused(false);
				return true;
			}
			return this.waypointNameField.keyPressed(event);
		}
		if (this.filterFocused) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.filterFocused = false;
				this.filterField.setFocused(false);
				return true;
			}
			this.scroller.scrollToTop();
			return this.filterField.keyPressed(event);
		}
		if (event.key() == InputConstants.KEY_ESCAPE) {
			onClose();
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

	// ── Setting Row Builders ──
	private static SettingRow boolToggle(String label, OptionInstance<Boolean> opt) {
		return new BoolRow(label, opt::get, opt::set);
	}

	private static SettingRow intSlider(String label, OptionInstance<Integer> opt, String unit) {
		int[] bounds = com.example.client.compat.McCompat.getIntRangeBounds(opt);
		final int fMin = bounds[0];
		final int fMax = Math.max(fMin + 1, bounds[1]);
		return new IntSliderRow(label, opt::get, opt::set, fMin, fMax, unit);
	}

	private static SettingRow doubleSlider(String label, OptionInstance<Double> opt, double min, double max,
										   java.util.function.DoubleFunction<String> fmt) {
		return new DoubleSliderRow(label, opt::get, opt::set, min, max, fmt);
	}

	private static SettingRow soundSlider(String label, SoundSource src, Options opts) {
		OptionInstance<Double> opt = opts.getSoundSourceOptionInstance(src);
		return doubleSlider(label, opt, 0.0, 1.0, v -> v <= 0.001 ? MagneticI18n.tr("Off", "Wył.") : Math.round(v * 100) + "%");
	}

	private static <T> SettingRow enumCycle(String label, OptionInstance<T> opt) {
		List<T> vals = com.example.client.compat.McCompat.getCycleableValues(opt);
		if (vals.isEmpty()) {
			vals.add(opt.get());
		}
		return new EnumRow(label, opt, vals);
	}

	private interface SettingRow {
	}

	private record HeaderRow(String title) implements SettingRow {
	}

	private static final class BoolRow implements SettingRow {
		final String label;
		final java.util.function.BooleanSupplier getter;
		final it.unimi.dsi.fastutil.booleans.BooleanConsumer setter;

		BoolRow(String label, java.util.function.BooleanSupplier getter, it.unimi.dsi.fastutil.booleans.BooleanConsumer setter) {
			this.label = label;
			this.getter = getter;
			this.setter = setter;
		}
	}

	private interface SliderRow extends SettingRow {
		String label();

		double getNormalized();

		void setNormalized(double n);

		String formatValue();
	}

	private static final class IntSliderRow implements SliderRow {
		final String label;
		final IntSupplier getter;
		final IntConsumer setter;
		final int min, max;
		final String unit;

		IntSliderRow(String label, IntSupplier getter, IntConsumer setter, int min, int max, String unit) {
			this.label = label;
			this.getter = getter;
			this.setter = setter;
			this.min = min;
			this.max = max;
			this.unit = unit;
		}

		@Override
		public String label() {
			return this.label;
		}

		@Override
		public double getNormalized() {
			return (double) (this.getter.getAsInt() - this.min) / (double) Math.max(1, this.max - this.min);
		}

		@Override
		public void setNormalized(double n) {
			int v = (int) Math.round(this.min + n * (this.max - this.min));
			this.setter.accept(Mth.clamp(v, this.min, this.max));
		}

		@Override
		public String formatValue() {
			return this.getter.getAsInt() + this.unit;
		}
	}

	private static final class DoubleSliderRow implements SliderRow {
		final String label;
		final DoubleSupplier getter;
		final DoubleConsumer setter;
		final double min, max;
		final java.util.function.DoubleFunction<String> fmt;

		DoubleSliderRow(String label, DoubleSupplier getter, DoubleConsumer setter, double min, double max,
						java.util.function.DoubleFunction<String> fmt) {
			this.label = label;
			this.getter = getter;
			this.setter = setter;
			this.min = min;
			this.max = max;
			this.fmt = fmt;
		}

		@Override
		public String label() {
			return this.label;
		}

		@Override
		public double getNormalized() {
			return (this.getter.getAsDouble() - this.min) / Math.max(1e-6, this.max - this.min);
		}

		@Override
		public void setNormalized(double n) {
			double v = this.min + n * (this.max - this.min);
			this.setter.accept(Mth.clamp(v, this.min, this.max));
		}

		@Override
		public String formatValue() {
			return this.fmt.apply(this.getter.getAsDouble());
		}
	}

	private static final class SodiumIntSliderRow implements SliderRow {
		final SodiumOptionsBridge.BridgedOption opt;

		SodiumIntSliderRow(SodiumOptionsBridge.BridgedOption opt) {
			this.opt = opt;
		}

		@Override
		public String label() {
			return this.opt.name;
		}

		@Override
		public double getNormalized() {
			Object v = this.opt.getValue();
			int iv = v instanceof Integer i ? i : this.opt.min;
			return (double) (iv - this.opt.min) / (double) Math.max(1, this.opt.max - this.opt.min);
		}

		@Override
		public void setNormalized(double n) {
			int raw = (int) Math.round(this.opt.min + n * (this.opt.max - this.opt.min));
			int stepped = this.opt.min + Math.round((float) (raw - this.opt.min) / this.opt.step) * this.opt.step;
			this.opt.setAndApply(Mth.clamp(stepped, this.opt.min, this.opt.max));
		}

		@Override
		public String formatValue() {
			return this.opt.formatValue(this.opt.getValue());
		}
	}

	private static final class EnumRow implements SettingRow {
		final String label;
		final OptionInstance<?> option;
		final SodiumOptionsBridge.BridgedOption sodiumOption;
		final List<?> allValues;

		EnumRow(String label, OptionInstance<?> option, List<?> allValues) {
			this.label = label;
			this.option = option;
			this.sodiumOption = null;
			this.allValues = allValues;
		}

		EnumRow(SodiumOptionsBridge.BridgedOption sodiumOption) {
			this.label = sodiumOption.name;
			this.option = null;
			this.sodiumOption = sodiumOption;
			List<Object> vals = new ArrayList<>();
			for (SodiumOptionsBridge.EnumChoice ch : sodiumOption.enumChoices) {
				vals.add(ch.value());
			}
			this.allValues = vals;
		}

		Object getRaw() {
			return this.sodiumOption != null ? this.sodiumOption.getValue() : this.option.get();
		}

		String currentDisplay() {
			return format(getRaw());
		}

		String format(Object v) {
			if (this.sodiumOption != null) {
				return this.sodiumOption.formatValue(v);
			}
			if (v == null) return "-";
			String raw = v.toString();
			return switch (raw.toUpperCase(Locale.ROOT)) {
				case "OFF" -> MagneticI18n.tr("Off", "Wyłączone");
				case "FAST" -> MagneticI18n.tr("Fast", "Szybkie");
				case "FANCY" -> MagneticI18n.tr("Fancy", "Dokładne");
				case "ALL" -> MagneticI18n.tr("All", "Wszystkie");
				case "DECREASED" -> MagneticI18n.tr("Decreased", "Zmniejszone");
				case "MINIMAL" -> MagneticI18n.tr("Minimal", "Minimalne");
				case "SHOWN" -> MagneticI18n.tr("Shown", "Widoczny");
				case "SYSTEM" -> MagneticI18n.tr("Commands Only", "Tylko komendy");
				case "HIDDEN" -> MagneticI18n.tr("Hidden", "Ukryty");
				case "LEFT" -> MagneticI18n.tr("Left", "Lewa");
				case "RIGHT" -> MagneticI18n.tr("Right", "Prawa");
				case "NONE" -> MagneticI18n.tr("None", "Brak");
				case "BY_PLAYER" -> MagneticI18n.tr("Other Players", "U innych graczy");
				case "NEARBY" -> MagneticI18n.tr("Nearby", "W pobliżu");
				case "THREADED" -> MagneticI18n.tr("Threaded", "Wielowątkowy");
				case "SEMI_BLOCKING" -> MagneticI18n.tr("Semi-Blocking", "Pół-blokujący");
				case "FULLY_BLOCKING" -> MagneticI18n.tr("Fully Blocking", "Pełny");
				case "CROSSHAIR" -> MagneticI18n.tr("Crosshair", "Celownik");
				case "HOTBAR" -> "Hotbar";
				case "WHEN_PAUSED" -> MagneticI18n.tr("Minimized", "Przy pauzie");
				case "ON_LOSS_FOCUS" -> MagneticI18n.tr("On Focus Loss", "Po utracie fokusu");
				case "DEFAULT" -> MagneticI18n.tr("Default", "Domyślna");
				case "FREQUENT" -> MagneticI18n.tr("Frequent", "Częsta");
				case "CONSTANT" -> MagneticI18n.tr("Constant", "Stała");
				case "NEVER" -> MagneticI18n.tr("Never", "Nigdy");
				default -> capitalize(raw.toLowerCase(Locale.ROOT).replace('_', ' '));
			};
		}

		@SuppressWarnings({"unchecked", "rawtypes"})
		void selectIndex(int idx) {
			if (idx >= 0 && idx < this.allValues.size()) {
				if (this.sodiumOption != null) {
					this.sodiumOption.setAndApply(this.allValues.get(idx));
				} else {
					((OptionInstance) this.option).set(this.allValues.get(idx));
				}
			}
		}
	}

	private record ActionRow(String label, String desc, String btnText, java.util.function.IntConsumer action) implements SettingRow {
	}

	private record SliderTrack(int id, float trackX, float trackY, float trackW, float trackH, SliderRow row) {
	}

	private record DropdownState(int rowIndex, float x, float y, float w, EnumRow row) {
	}

	private record ClickZone(float x, float y, float w, float h, Runnable action) {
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
}
