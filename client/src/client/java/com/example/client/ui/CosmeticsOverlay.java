package com.example.client.ui;

import com.example.bridge.LauncherBridge;
import com.example.client.cosmetics.CosmeticaClient;
import com.example.client.cosmetics.CosmeticsOutfitStore;
import com.example.client.cosmetics.MagneticCosmeticsManager;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * Obsidian Glass Cosmetics panel powered 100% by Cosmetica API (https://api.cosmetica.cc):
 * - Left sidebar: Peleryny, Skrzydła, Nakrycia głowy, Dodatki + Wyczyść
 * - Top bar: Zapisy + Stwórz zapis kosmetyków
 * - Live Cosmetica Search (POST /search/cosmetics) + Player Loadout Import (GET /users/<uuid>)
 * - Real PNG texture thumbnails + interactive 360° 3D player preview on the right.
 */
public class CosmeticsOverlay implements OverlayView {
	public enum Category {
		CAPE("Capes", "Peleryny", "cape"),
		WINGS("Wings", "Skrzydła", "wings"),
		HAT("Hats", "Nakrycia głowy", "hat"),
		SHOULDER("Accessories", "Dodatki", "shoulder");

		private final String enLabel;
		private final String plLabel;
		public final String key;

		Category(String enLabel, String plLabel, String key) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
			this.key = key;
		}

		public String label() {
			return MagneticI18n.tr(this.enLabel, this.plLabel);
		}
	}

	private final List<ClickZone> clickZones = new ArrayList<>();
	private Category activeCategory = Category.CAPE;
	private boolean viewingPresets = false;
	private boolean showSaveModal = false;
	private SingleLineTextField presetNameField;
	private final SingleLineTextField searchField = new SingleLineTextField("", 40);
	private SingleLineTextField activeField = null;
	private boolean searchFocused = false;
	private List<CosmeticsOutfitStore.OutfitPreset> presets = new ArrayList<>();

	private static final int PAGE_SIZE = 24;
	private volatile List<CosmeticaClient.CosmeticaItem> remoteSearchResults = new ArrayList<>();
	private volatile boolean searchInFlight = false;
	private volatile boolean hasMorePages = true;
	private volatile int searchPage = 1;
	private volatile int searchGeneration = 0;
	private String lastQuerySent = null;
	private Category lastCategorySent = null;
	private long lastTypedAtMs = 0L;
	private boolean pendingSearchTrigger = false;

	private volatile CosmeticaClient.CosmeticaUserLoadout importedLoadout = null;
	private volatile String importStatus = "";

	private final MotionEngine.MomentumScroller scroller = new MotionEngine.MomentumScroller();
	private float scrollY = 0.0F;
	private float listBoundsX, listBoundsY, listBoundsW, listBoundsH;

	@Override
	public void onOpen(MagneticTitleScreen parent) {
		LauncherBridge.load();
		CosmeticaClient.init();
		MagneticCosmeticsManager.warmup();
		this.presets = CosmeticsOutfitStore.load();
		this.scroller.reset();
		this.scrollY = 0.0F;
		this.showSaveModal = false;
		focusField(null);
		triggerRemoteSearch(1);
	}

	private void focusField(SingleLineTextField field) {
		this.activeField = field;
		this.searchFocused = (field == this.searchField);
		this.searchField.setFocused(field == this.searchField);
		if (this.presetNameField != null) {
			this.presetNameField.setFocused(field == this.presetNameField);
		}
	}

	@Override
	public void render(GuiGraphicsExtractor graphics, float mouseX, float mouseY, float dtSeconds, float animStep,
					   float morphProgress, float panelX, float panelY, float panelW, float panelH, int accentColor) {
		this.clickZones.clear();
		if (this.pendingSearchTrigger && System.currentTimeMillis() - this.lastTypedAtMs > 280L) {
			this.pendingSearchTrigger = false;
			triggerRemoteSearch(1);
		}

		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();

		float catW = Math.min(126.0F, Math.max(106.0F, panelW * 0.28F));
		float gap = 8.0F;
		float catX = panelX;
		float gridX = panelX + catW + gap;
		float gridW = Math.max(180.0F, panelW - catW - gap);
		float topBarH = 30.0F;
		float actionBarH = 28.0F;
		float gridY = panelY + topBarH + 8.0F;
		float gridH = Math.max(120.0F, panelH - topBarH - 8.0F);

		float searchBarH = 28.0F;
		float bannerH = this.importedLoadout != null && !this.viewingPresets ? 28.0F : 0.0F;
		float headerOffset = this.viewingPresets ? 34.0F : (34.0F + searchBarH + 6.0F + bannerH);

		this.listBoundsX = gridX;
		this.listBoundsY = gridY + headerOffset;
		this.listBoundsW = gridW;
		this.listBoundsH = Math.max(60.0F, gridH - headerOffset - 6.0F);
		this.scrollY = this.scroller.update(dtSeconds);

		// ── Top Buttons Above Main Grid: "Zapisy" (28px) + "+ Stwórz zapis kosmetyków" (30px) ──
		float zapisyW = 92.0F;
		boolean hovZapisy = !this.showSaveModal && hit(mouseX, mouseY, gridX, panelY + 1.0F, zapisyW, actionBarH);
		MagneticTheme.drawPillButton(graphics, bold, gridX, panelY + 1.0F, zapisyW, actionBarH,
			MagneticI18n.tr("Presets (", "Zapisy (") + this.presets.size() + ")", 10.0F, this.viewingPresets, hovZapisy, false, accentColor);
		this.clickZones.add(new ClickZone(gridX, panelY + 1.0F, zapisyW, actionBarH, () -> {
			this.viewingPresets = !this.viewingPresets;
			this.presets = CosmeticsOutfitStore.load();
			this.scroller.reset();
			this.scrollY = 0.0F;
			focusField(null);
		}));

		float createX = gridX + zapisyW + 8.0F;
		float createW = Math.min(182.0F, gridW - zapisyW - 8.0F);
		boolean hovCreate = !this.showSaveModal && hit(mouseX, mouseY, createX, panelY, createW, topBarH);
		MagneticTheme.drawPillButton(graphics, bold, createX, panelY, createW, topBarH,
			MagneticI18n.tr("+ Save Current Outfit", "+ Stwórz zapis kosmetyków"), 9.5F, false, hovCreate, true, accentColor);
		this.clickZones.add(new ClickZone(createX, panelY, createW, topBarH, () -> {
			this.presetNameField = new SingleLineTextField("", 28);
			this.showSaveModal = true;
			focusField(this.presetNameField);
		}));

		// ── Left Sidebar: Kategorie kosmetyków ──
		Render2D.drawFrostedGlassPanel(graphics, catX, gridY, catW, gridH, 14.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		bold.drawString(graphics, "Cosmetica", catX + 10.0F, gridY + 10.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
		bold.drawString(graphics, "api.cosmetica.cc", catX + 10.0F, gridY + 21.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);

		float cy = gridY + 38.0F;
		for (Category cat : Category.values()) {
			float bh = 28.0F;
			boolean isAct = !this.viewingPresets && this.activeCategory == cat;
			boolean hov = !this.showSaveModal && hit(mouseX, mouseY, catX + 7.0F, cy, catW - 14.0F, bh);
			MagneticTheme.drawPillButton(graphics, regular, catX + 7.0F, cy, catW - 14.0F, bh,
				cat.label(), 9.5F, isAct, hov, false, accentColor);
			this.clickZones.add(new ClickZone(catX + 7.0F, cy, catW - 14.0F, bh, () -> {
				this.viewingPresets = false;
				this.activeCategory = cat;
				this.scroller.reset();
				this.scrollY = 0.0F;
				this.remoteSearchResults = List.of();
				triggerRemoteSearch(1);
			}));
			cy += bh + 6.0F;
		}

		float resetY = gridY + gridH - 35.0F;
		boolean hovReset = !this.showSaveModal && hit(mouseX, mouseY, catX + 7.0F, resetY, catW - 14.0F, 28.0F);
		Render2D.drawRoundedPanel(graphics, catX + 7.0F, resetY, catW - 14.0F, 28.0F, 7.0F,
			hovReset ? 0x38EF4444 : 0x20EF4444, hovReset ? 0xAAEF4444 : 0x33EF4444);
		String clearLbl = MagneticI18n.tr("Clear All", "Wyczyść");
		float rw = regular.getWidth(clearLbl, 9.0F);
		regular.drawString(graphics, clearLbl, catX + 7.0F + (catW - 14.0F - rw) * 0.5F, resetY + 8.0F, 9.0F, 0xFFFCA5A5);
		this.clickZones.add(new ClickZone(catX + 7.0F, resetY, catW - 14.0F, 28.0F,
			() -> LauncherBridge.updateCosmetics(null, null, null, null, null)));

		// ── Main Cosmetics Grid Card ──
		Render2D.drawFrostedGlassPanel(graphics, gridX, gridY, gridW, gridH, 14.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		String header = this.viewingPresets
			? MagneticI18n.tr("Saved Outfits", "Zapisy kosmetyków")
			: ("Cosmetica • " + this.activeCategory.label());
		bold.drawString(graphics, header, gridX + 12.0F, gridY + 10.0F, 12.0F, MagneticTheme.TEXT_PRIMARY);
		String status = this.searchInFlight ? MagneticI18n.tr("Searching...", "Szukam...") : this.importStatus;
		if (!status.isBlank() && !this.viewingPresets) {
			float sw = regular.getWidth(status, 8.0F);
			regular.drawString(graphics, status, gridX + gridW - sw - 12.0F, gridY + 12.0F, 8.0F, accentColor);
		}
		Render2D.drawRoundedRect(graphics, gridX + 12.0F, gridY + 29.0F, gridW - 24.0F, 1.0F, 0.5F, 0x16FFFFFF);

		if (!this.viewingPresets) {
			float sx = gridX + 10.0F;
			float sy = gridY + 34.0F;
			float impBtnW = 64.0F;
			float searchBtnW = 54.0F;
			float sfW = Math.max(80.0F, gridW - 20.0F - impBtnW - searchBtnW - 10.0F);
			Render2D.drawRoundedPanel(graphics, sx, sy, sfW, searchBarH, 6.0F, 0xA008090D,
				this.searchFocused ? MagneticTheme.withAlpha(accentColor, 200) : MagneticTheme.GLASS_BORDER);
			this.searchField.render(graphics, regular, sx + 8.0F, sy + 6.5F, sfW - 16.0F, 8.5F,
				MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor,
				MagneticI18n.tr("Search (dragon, halo...) or Cosmetica username", "Szukaj (dragon, halo...) lub nick z Cosmetica"), this.searchFocused);
			this.clickZones.add(new ClickZone(sx, sy, sfW, searchBarH, () -> focusField(this.searchField)));

			float sbX = sx + sfW + 5.0F;
			boolean hovSearch = !this.showSaveModal && hit(mouseX, mouseY, sbX, sy, searchBtnW, searchBarH);
			MagneticTheme.drawPillButton(graphics, bold, sbX, sy, searchBtnW, searchBarH,
				MagneticI18n.tr("Search", "Szukaj"), 8.2F, false, hovSearch, false, accentColor);
			this.clickZones.add(new ClickZone(sbX, sy, searchBtnW, searchBarH, () -> triggerRemoteSearch(1)));

			float ibX = sbX + searchBtnW + 5.0F;
			boolean hovImp = !this.showSaveModal && hit(mouseX, mouseY, ibX, sy - 1.0F, impBtnW, 30.0F);
			MagneticTheme.drawPillButton(graphics, bold, ibX, sy - 1.0F, impBtnW, 30.0F,
				MagneticI18n.tr("Import", "Importuj"), 8.2F, false, hovImp, true, accentColor);
			this.clickZones.add(new ClickZone(ibX, sy - 1.0F, impBtnW, 30.0F, this::triggerPlayerImport));

			if (this.importedLoadout != null) {
				float by = sy + searchBarH + 4.0F;
				float bw = gridW - 20.0F;
				Render2D.drawRoundedPanel(graphics, sx, by, bw, 24.0F, 6.0F,
					MagneticTheme.withAlpha(accentColor, 36), MagneticTheme.withAlpha(accentColor, 150));
				String impTitle = MagneticI18n.tr("Player: ", "Gracz: ") + this.importedLoadout.username;
				bold.drawString(graphics, clip(bold, impTitle, 8.5F, bw - 130.0F), sx + 8.0F, by + 7.0F, 8.5F, MagneticTheme.TEXT_PRIMARY);
				float applyW = 92.0F;
				boolean hovApply = hit(mouseX, mouseY, sx + bw - applyW - 22.0F, by + 3.0F, applyW, 18.0F);
				MagneticTheme.drawPillButton(graphics, bold, sx + bw - applyW - 22.0F, by + 3.0F, applyW, 18.0F,
					MagneticI18n.tr("Copy Loadout", "Kopiuj loadout"), 7.8F, false, hovApply, true, accentColor);
				this.clickZones.add(new ClickZone(sx + bw - applyW - 22.0F, by + 3.0F, applyW, 18.0F, this::applyImportedLoadout));

				boolean hovClr = hit(mouseX, mouseY, sx + bw - 18.0F, by + 3.0F, 16.0F, 18.0F);
				regular.drawString(graphics, "✕", sx + bw - 13.0F, by + 6.5F, 8.5F, hovClr ? 0xFFFCA5A5 : MagneticTheme.TEXT_SECONDARY);
				this.clickZones.add(new ClickZone(sx + bw - 18.0F, by + 3.0F, 16.0F, 18.0F, () -> {
					this.importedLoadout = null;
					this.importStatus = "";
				}));
			}
		}

		LauncherBridge.Cosmetics cur = LauncherBridge.getCachedState().cosmetics;
		Render2D.pushScissor(graphics, gridX + 6.0F, this.listBoundsY, gridW - 12.0F, this.listBoundsH);

		if (this.viewingPresets) {
			renderPresetsList(graphics, regular, bold, mouseX, mouseY, gridX + 10.0F, this.listBoundsY - this.scrollY, gridW - 20.0F, accentColor);
		} else {
			renderCosmeticsGrid(graphics, regular, bold, mouseX, mouseY, gridX + 10.0F, this.listBoundsY - this.scrollY, gridW - 20.0F, cur, accentColor);
		}

		Render2D.popScissor(graphics);

		if (this.showSaveModal) {
			renderSavePresetModal(graphics, regular, bold, mouseX, mouseY, gridX, gridY, gridW, gridH, accentColor);
		}
	}

	private void triggerRemoteSearch(int page) {
		if (page > 1 && (this.searchInFlight || !this.hasMorePages)) {
			return;
		}
		String query = this.searchField.getText().trim();
		if (page == 1 && query.equals(this.lastQuerySent) && this.activeCategory == this.lastCategorySent && !this.remoteSearchResults.isEmpty()) {
			return;
		}
		this.lastQuerySent = query;
		this.lastCategorySent = this.activeCategory;
		this.searchPage = page;
		if (page == 1) {
			this.hasMorePages = true;
		}
		this.searchInFlight = true;
		final int gen = ++this.searchGeneration;
		CosmeticaClient.searchCosmeticsAsync(query, this.activeCategory.key, page, PAGE_SIZE)
			.whenComplete((results, err) -> {
				Minecraft mc = Minecraft.getInstance();
				Runnable apply = () -> {
					if (gen != this.searchGeneration) {
						return;
					}
					try {
						if (err != null || results == null) {
							if (page > 1) {
								this.hasMorePages = false;
							}
							return;
						}
						if (page == 1) {
							this.remoteSearchResults = new ArrayList<>(results);
						} else if (!results.isEmpty()) {
							List<CosmeticaClient.CosmeticaItem> merged = new ArrayList<>(this.remoteSearchResults);
							merged.addAll(results);
							this.remoteSearchResults = merged;
						}
						this.hasMorePages = results.size() >= PAGE_SIZE;
						boolean isCapeCat = this.activeCategory == Category.CAPE;
						for (CosmeticaClient.CosmeticaItem item : results) {
							CosmeticaClient.registerCatalogItem(item);
							if (item.textureUrl != null && !item.textureUrl.isBlank()) {
								CosmeticaClient.getTextureFrame(item.id, item.textureUrl, item.frames, item.ticksPerFrame, 0, isCapeCat);
							}
						}
					} finally {
						this.searchInFlight = false;
					}
				};
				if (mc != null) {
					mc.execute(apply);
				} else {
					apply.run();
				}
			});
	}

	private void triggerPlayerImport() {
		String query = this.searchField.getText().trim();
		if (query.isEmpty()) {
			return;
		}
		this.importStatus = MagneticI18n.tr("Fetching...", "Pobieranie...");
		CosmeticaClient.fetchUserLoadoutAsync(query).thenAccept(loadout -> {
			if (loadout == null) {
				this.importStatus = MagneticI18n.tr("Profile not found", "Brak profilu");
			} else {
				this.importedLoadout = loadout;
				int count = (loadout.cape != null ? 1 : 0) + loadout.accessories.size();
				this.importStatus = MagneticI18n.tr("Imported (", "Zaimportowano (") + count + ")";
				applyImportedLoadout();
			}
		});
	}

	private void applyImportedLoadout() {
		CosmeticaClient.CosmeticaUserLoadout loadout = this.importedLoadout;
		if (loadout == null) {
			return;
		}
		String cape = loadout.cape != null ? loadout.cape.id : null;
		String hat = null;
		String wings = null;
		String shoulder = null;
		for (CosmeticaClient.CosmeticaItem acc : loadout.accessories) {
			if ("hat".equalsIgnoreCase(acc.category) && hat == null) {
				hat = acc.id;
			} else if ("wings".equalsIgnoreCase(acc.category) && wings == null) {
				wings = acc.id;
			} else if (shoulder == null) {
				shoulder = acc.id;
			}
		}
		LauncherBridge.updateCosmetics(cape, hat, wings, null, shoulder);
	}

	private void renderCosmeticsGrid(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									 float mouseX, float mouseY, float x, float startY, float width,
									 LauncherBridge.Cosmetics cur, int accentColor) {
		List<CosmeticaClient.CosmeticaItem> items = new ArrayList<>();
		items.add(new CosmeticaClient.CosmeticaItem("", this.activeCategory.key,
			MagneticI18n.tr("None / Unequip", "Brak / Zdejmij"),
			MagneticI18n.tr("Remove cosmetic from this slot", "Wyłącz kosmetyk z tego slotu"), null, null, null, "body", 1, 5, null));

		List<CosmeticaClient.CosmeticaItem> source = !this.remoteSearchResults.isEmpty()
			? this.remoteSearchResults
			: CosmeticaClient.getLibraryByCategory(this.activeCategory.key);
		items.addAll(source);

		if (this.activeCategory == Category.CAPE) {
			String filter = this.searchField.getText().trim().toLowerCase();
			for (String customId : MagneticCosmeticsManager.listCustomCapeIds()) {
				String title = customId.substring("custom:".length());
				if (filter.isEmpty() || title.toLowerCase().contains(filter)) {
					items.add(new CosmeticaClient.CosmeticaItem(customId, "cape", title, MagneticI18n.tr("Custom PNG cape", "Własna peleryna PNG"), null, null, null, "body", 1, 5, null));
				}
			}
		}

		int cols = width >= 260.0F ? 2 : 1;
		float gap = 8.0F;
		float cardW = (width - gap * (cols - 1)) / cols;
		float cardH = 54.0F;
		String selectedId = getSelectedId(cur, this.activeCategory);

		int rows = (items.size() + cols - 1) / cols;
		float totalH = rows * cardH + Math.max(0, rows - 1) * gap + 34.0F;
		this.scroller.setMaxScroll(totalH - this.listBoundsH + 8.0F);

		Minecraft mc = Minecraft.getInstance();
		int tickCount = (int) ((System.currentTimeMillis() / 50L) & 0x7FFFFFFFL);

		for (int i = 0; i < items.size(); i++) {
			CosmeticaClient.CosmeticaItem opt = items.get(i);
			int row = i / cols;
			int col = i % cols;
			float cx = x + col * (cardW + gap);
			float cy = startY + row * (cardH + gap);

			boolean isNone = opt.id == null || opt.id.isEmpty();
			boolean active = isNone ? (selectedId == null || selectedId.isBlank()) : opt.id.equals(selectedId);
			boolean inScissor = mouseY >= this.listBoundsY && mouseY <= this.listBoundsY + this.listBoundsH;
			boolean hov = !this.showSaveModal && inScissor && hit(mouseX, mouseY, cx, cy, cardW, cardH);

			int fill = active ? MagneticTheme.withAlpha(accentColor, 42) : (hov ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG);
			int border = active ? MagneticTheme.withAlpha(accentColor, 200) : (hov ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER);
			Render2D.drawRoundedPanel(graphics, cx, cy, cardW, cardH, 8.0F, fill, border);

			float swSize = 26.0F;
			int swatchCol = isNone ? 0xFF52525B : accentColor;
			Render2D.drawRoundedPanel(graphics, cx + 9.0F, cy + 14.0F, swSize, swSize, 6.0F,
				MagneticTheme.withAlpha(swatchCol, isNone ? 65 : 95), 0x33FFFFFF);
			if (!isNone && opt.textureUrl != null && mc != null) {
				Identifier texId = CosmeticaClient.getTextureFrame(opt.id, opt.textureUrl, opt.frames, opt.ticksPerFrame, tickCount, this.activeCategory == Category.CAPE);
				if (texId != null) {
					try {
						Render2D.drawTextureId(graphics, mc, texId, cx + 11.0F, cy + 16.0F, swSize - 4.0F, swSize - 4.0F, 0xFFFFFFFF);
					} catch (Exception ignored) {
					}
				}
			}

			float tx = cx + 42.0F;
			float maxTw = cardW - 50.0F;
			bold.drawString(graphics, clip(bold, opt.name, 10.0F, maxTw), tx, cy + 11.0F, 10.0F,
				active ? accentColor : MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, clip(regular, opt.description != null && !opt.description.isBlank() ? opt.description : ("ID: " + opt.id), 8.0F, maxTw),
				tx, cy + 25.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);
			String badge = active
				? MagneticI18n.tr("ACTIVE", "AKTYWNE")
				: (isNone ? MagneticI18n.tr("NONE", "PUSTY") : "COSMETICA");
			regular.drawString(graphics, badge, tx, cy + 37.0F, 7.0F, active ? accentColor : MagneticTheme.TEXT_MUTED);

			addClippedListClickZone(cx, cy, cardW, cardH, () -> {
				if (!isNone) {
					CosmeticaClient.equipAndPersistItem(opt);
				}
				applyCosmetic(this.activeCategory, isNone ? null : opt.id);
			});
		}

		if (!this.remoteSearchResults.isEmpty() && this.hasMorePages) {
			float moreY = startY + rows * (cardH + gap) + 4.0F;
			if (this.searchInFlight && this.searchPage > 1) {
				String loadingText = MagneticI18n.tr("Loading page ", "Ładowanie strony ") + this.searchPage + "...";
				float lw = regular.getWidth(loadingText, 8.5F);
				regular.drawString(graphics, loadingText, x + (width - lw) * 0.5F, moreY + 7.0F, 8.5F, accentColor);
			} else {
				boolean hovMore = !this.showSaveModal && mouseY >= this.listBoundsY && mouseY <= this.listBoundsY + this.listBoundsH
					&& hit(mouseX, mouseY, x, moreY, width, 24.0F);
				MagneticTheme.drawPillButton(graphics, bold, x, moreY, width, 24.0F,
					MagneticI18n.tr("Load more from Cosmetica (p. ", "Załaduj więcej z Cosmetica (str. ") + (this.searchPage + 1) + ")", 8.5F, false, hovMore, false, accentColor);
				addClippedListClickZone(x, moreY, width, 24.0F, () -> triggerRemoteSearch(this.searchPage + 1));
			}
		}
	}

	private void renderPresetsList(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								   float mouseX, float mouseY, float x, float startY, float width, int accentColor) {
		float rowH = 48.0F;
		float gap = 6.0F;
		float totalH = Math.max(1, this.presets.size()) * (rowH + gap);
		this.scroller.setMaxScroll(totalH - this.listBoundsH + 8.0F);

		if (this.presets.isEmpty()) {
			regular.drawString(graphics, MagneticI18n.tr("No saved outfits. Click '+ Save Current Outfit'.", "Brak zapisanych zestawów. Kliknij '+ Stwórz zapis kosmetyków'."), x + 6.0F, startY + 12.0F, 9.5F, MagneticTheme.TEXT_SECONDARY);
			return;
		}

		for (int i = 0; i < this.presets.size(); i++) {
			CosmeticsOutfitStore.OutfitPreset p = this.presets.get(i);
			float ry = startY + i * (rowH + gap);
			boolean inScissor = mouseY >= this.listBoundsY && mouseY <= this.listBoundsY + this.listBoundsH;
			float delW = 24.0F;
			boolean hovDel = !this.showSaveModal && inScissor && hit(mouseX, mouseY, x + width - delW - 8.0F, ry + 12.0F, delW, 24.0F);
			boolean hovRow = !this.showSaveModal && inScissor && !hovDel && hit(mouseX, mouseY, x, ry, width, rowH);

			Render2D.drawRoundedPanel(graphics, x, ry, width, rowH, 8.0F,
				hovRow ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG,
				hovRow ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER);

			bold.drawString(graphics, clip(bold, p.name, 11.0F, width - 60.0F), x + 12.0F, ry + 9.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
			String summary = summarizePreset(p);
			regular.drawString(graphics, clip(regular, summary, 8.0F, width - 60.0F), x + 12.0F, ry + 26.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);

			Render2D.drawRoundedPanel(graphics, x + width - delW - 8.0F, ry + 12.0F, delW, 24.0F, 6.0F,
				hovDel ? 0x44EF4444 : 0x1CEF4444, hovDel ? 0xCCEF4444 : 0x33EF4444);
			float xw = bold.getWidth("✕", 9.0F);
			bold.drawString(graphics, "✕", x + width - delW - 8.0F + (delW - xw) * 0.5F, ry + 17.5F, 9.0F, 0xFFFCA5A5);

			addClippedListClickZone(x + width - delW - 8.0F, ry + 12.0F, delW, 24.0F, () -> {
				CosmeticsOutfitStore.delete(p.id);
				this.presets = CosmeticsOutfitStore.load();
			});
			addClippedListClickZone(x, ry, width - delW - 12.0F, rowH, () ->
				LauncherBridge.updateCosmetics(p.cape, p.hat, p.wings, p.aura));
		}
	}

	private void addClippedListClickZone(float x, float y, float w, float h, Runnable action) {
		float y0 = Math.max(y, this.listBoundsY);
		float y1 = Math.min(y + h, this.listBoundsY + this.listBoundsH);
		if (y1 > y0) {
			this.clickZones.add(new ClickZone(x, y0, w, y1 - y0, action));
		}
	}

	private void renderSavePresetModal(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   float mouseX, float mouseY, float px, float py, float pw, float ph, int accentColor) {
		Render2D.drawRoundedRect(graphics, px, py, pw, ph, 10.0F, 0xAA040508);
		float mw = Math.min(260.0F, pw - 24.0F);
		float mh = 122.0F;
		float mx = px + (pw - mw) * 0.5F;
		float my = py + (ph - mh) * 0.5F;
		Render2D.drawFrostedGlassPanel(graphics, mx, my, mw, mh, 10.0F, 0xDC0E1016, MagneticTheme.GLASS_BORDER_BRIGHT);
		bold.drawString(graphics, MagneticI18n.tr("Outfit Preset Name", "Nazwa zapisu kosmetyków"), mx + 14.0F, my + 12.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);

		float fx = mx + 14.0F;
		float fy = my + 38.0F;
		float fw = mw - 28.0F;
		Render2D.drawRoundedPanel(graphics, fx, fy, fw, 28.0F, 6.0F, 0xCC09090B, MagneticTheme.withAlpha(accentColor, 180));
		this.presetNameField.render(graphics, regular, fx + 8.0F, fy + 8.0F, fw - 16.0F, 10.0F,
			MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor, MagneticI18n.tr("e.g. My Cosmetica Setup...", "Np. Mój zestaw Cosmetica..."), true);

		float bw = (fw - 8.0F) * 0.5F;
		float by = my + mh - 38.0F;
		boolean hovCancel = hit(mouseX, mouseY, fx, by, bw, 26.0F);
		boolean hovSave = hit(mouseX, mouseY, fx + bw + 8.0F, by, bw, 26.0F);
		MagneticTheme.drawPillButton(graphics, regular, fx, by, bw, 26.0F, MagneticI18n.tr("Cancel", "Anuluj"), 9.5F, false, hovCancel, false, accentColor);
		MagneticTheme.drawPillButton(graphics, bold, fx + bw + 8.0F, by, bw, 26.0F, MagneticI18n.tr("Save", "Zapisz"), 9.5F, false, hovSave, true, accentColor);

		this.clickZones.clear();
		this.clickZones.add(new ClickZone(fx, fy, fw, 28.0F, () -> focusField(this.presetNameField)));
		this.clickZones.add(new ClickZone(fx, by, bw, 26.0F, () -> {
			this.showSaveModal = false;
			focusField(null);
		}));
		this.clickZones.add(new ClickZone(fx + bw + 8.0F, by, bw, 26.0F, this::confirmSavePreset));
	}

	private void confirmSavePreset() {
		CosmeticsOutfitStore.saveCurrentAs(this.presetNameField != null ? this.presetNameField.getText() : "");
		this.presets = CosmeticsOutfitStore.load();
		this.viewingPresets = true;
		this.showSaveModal = false;
		focusField(null);
	}

	private static void applyCosmetic(Category cat, String id) {
		LauncherBridge.BridgeState st = LauncherBridge.load();
		String cape = st.cosmetics.cape;
		String hat = st.cosmetics.hat;
		String wings = st.cosmetics.wings;
		String aura = st.cosmetics.aura;
		String shoulder = st.cosmetics.shoulder;
		switch (cat) {
			case CAPE -> cape = id;
			case HAT -> hat = id;
			case WINGS -> wings = id;
			case SHOULDER -> shoulder = id;
		}
		LauncherBridge.updateCosmetics(cape, hat, wings, aura, shoulder);
	}

	private static String getSelectedId(LauncherBridge.Cosmetics cur, Category cat) {
		return switch (cat) {
			case CAPE -> cur.cape;
			case WINGS -> cur.wings;
			case HAT -> cur.hat;
			case SHOULDER -> cur.shoulder;
		};
	}

	private static String summarizePreset(CosmeticsOutfitStore.OutfitPreset p) {
		List<String> parts = new ArrayList<>();
		if (p.cape != null && !p.cape.isBlank()) parts.add(MagneticI18n.tr("Cape", "Peleryna"));
		if (p.wings != null && !p.wings.isBlank()) parts.add(MagneticI18n.tr("Wings", "Skrzydła"));
		if (p.hat != null && !p.hat.isBlank()) parts.add(MagneticI18n.tr("Hat", "Głowa"));
		return parts.isEmpty() ? MagneticI18n.tr("Empty outfit", "Pusty zestaw") : String.join(" • ", parts);
	}

	@Override
	public boolean mouseClicked(float vMouseX, float vMouseY, int button) {
		if (!MagneticTheme.isLeftClick(button)) {
			return false;
		}
		if (!this.showSaveModal) {
			focusField(null);
		}
		for (int i = this.clickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.clickZones.get(i);
			if (hit(vMouseX, vMouseY, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				return true;
			}
		}
		return this.showSaveModal;
	}

	@Override
	public boolean mouseScrolled(float vMouseX, float vMouseY, double horizontal, double vertical) {
		if (!this.showSaveModal && hit(vMouseX, vMouseY, this.listBoundsX, this.listBoundsY, this.listBoundsW, this.listBoundsH)) {
			this.scroller.onScroll(vertical);
			return true;
		}
		return false;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (this.showSaveModal && this.presetNameField != null) {
			return this.presetNameField.charTyped(event);
		}
		if (!this.viewingPresets && (this.activeField == this.searchField || this.searchField.isFocused() || this.searchFocused)) {
			boolean res = this.searchField.charTyped(event);
			this.lastTypedAtMs = System.currentTimeMillis();
			this.pendingSearchTrigger = true;
			return res;
		}
		return false;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (this.showSaveModal && this.presetNameField != null) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.showSaveModal = false;
				focusField(null);
				return true;
			}
			if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
				confirmSavePreset();
				return true;
			}
			return this.presetNameField.keyPressed(event);
		}
		if (!this.viewingPresets && (this.activeField == this.searchField || this.searchField.isFocused() || this.searchFocused)) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				focusField(null);
				return true;
			}
			if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
				this.pendingSearchTrigger = false;
				triggerRemoteSearch(1);
				return true;
			}
			String before = this.searchField.getText();
			boolean res = this.searchField.keyPressed(event);
			if (!before.equals(this.searchField.getText())) {
				this.lastTypedAtMs = System.currentTimeMillis();
				this.pendingSearchTrigger = true;
			}
			return res;
		}
		return false;
	}

	@Override
	public boolean hasActiveModal() {
		return this.showSaveModal;
	}

	@Override
	public void onClose() {
		focusField(null);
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
