package com.example.client.ui;

import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.EditWorldScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Obsidian Dock Singleplayer panel matching Wireframe 5:
 * - Left vertical action column glued outside left edge: Stwórz, Usuń, Edytuj, Graj (accented)
 * - Top bar: "Informacje o zaznaczonym świecie"
 * - Main scrollable card: "Wszystkie światy" with world icons, search, and double-click launch.
 */
public class SingleplayerOverlay implements OverlayView {
	private static final Pattern ADV_DONE_PATTERN = Pattern.compile("\"done\"\\s*:\\s*true");
	private static final SimpleDateFormat DATE_FMT = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("pl-PL"));

	private record WorldEntry(LevelSummary summary, String dimension, String difficulty, int advancements) {
	}

	private MagneticTitleScreen parent;
	private final List<WorldEntry> worlds = new ArrayList<>();
	private final List<ClickZone> clickZones = new ArrayList<>();
	private final Map<String, FaviconTexture> worldIcons = new HashMap<>();
	private final SingleLineTextField searchField = new SingleLineTextField("", 48);

	private boolean searchFocused = false;
	private int selectedIndex = -1;
	private long lastClickMs = 0L;
	private int lastClickedIndex = -1;
	private boolean confirmDeleteModal = false;
	private boolean loading = true;

	private float scrollY = 0.0F;
	private float targetScrollY = 0.0F;
	private float maxScrollY = 0.0F;
	private float listBoundsX, listBoundsY, listBoundsW, listBoundsH;

	@Override
	public void onOpen(MagneticTitleScreen parent) {
		this.parent = parent;
		this.confirmDeleteModal = false;
		this.searchFocused = false;
		this.searchField.setFocused(false);
		loadWorlds();
	}

	@Override
	public void onClose() {
		clearIcons();
	}

	private void clearIcons() {
		for (FaviconTexture tex : this.worldIcons.values()) {
			tex.close();
		}
		this.worldIcons.clear();
	}

	private void loadWorlds() {
		Minecraft mc = Minecraft.getInstance();
		this.worlds.clear();
		clearIcons();
		this.loading = true;
		try {
			LevelStorageSource source = mc.getLevelSource();
			LevelStorageSource.LevelCandidates candidates = source.findLevelCandidates();
			CompletableFuture<List<LevelSummary>> future = source.loadLevelSummaries(candidates);
			List<LevelSummary> summaries = future.join();
			if (summaries != null) {
				List<LevelSummary> sorted = new ArrayList<>(summaries);
				Collections.sort(sorted);
				for (LevelSummary summary : sorted) {
					this.worlds.add(readWorldEntry(source, summary));
				}
			}
		} catch (Throwable ignored) {
		}
		this.loading = false;
		this.selectedIndex = this.worlds.isEmpty() ? -1 : 0;
		this.scrollY = 0.0F;
		this.targetScrollY = 0.0F;
	}

	private WorldEntry readWorldEntry(LevelStorageSource source, LevelSummary summary) {
		String dimension = "Overworld";
		String difficulty = formatDifficulty(summary.getSettings().difficultySettings().difficulty().name());
		int advancements = 0;

		try (LevelStorageSource.LevelStorageAccess access = source.createAccess(summary.getLevelId())) {
			Path levelDat = access.getLevelPath(LevelResource.LEVEL_DATA_FILE);
			if (Files.exists(levelDat)) {
				CompoundTag root = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
				CompoundTag data = root.getCompound("Data").orElse(root);
				if (data.getInt("Difficulty").isPresent()) {
					int diffId = data.getInt("Difficulty").get();
					difficulty = switch (diffId) {
						case 0 -> MagneticI18n.tr("Peaceful", "Pokojowy");
						case 1 -> MagneticI18n.tr("Easy", "Łatwy");
						case 2 -> MagneticI18n.tr("Normal", "Normalny");
						case 3 -> MagneticI18n.tr("Hard", "Trudny");
						default -> difficulty;
					};
				}
				CompoundTag player = data.getCompound("Player").orElse(null);
				if (player != null && player.getString("Dimension").isPresent()) {
					dimension = formatDimension(player.getString("Dimension").get());
				}
			}

			Path worldRoot = access.getLevelPath(LevelResource.ROOT);
			Path advDir = worldRoot.resolve("advancements");
			if (Files.isDirectory(advDir)) {
				try (Stream<Path> files = Files.list(advDir)) {
					for (Path file : files.filter(p -> p.toString().endsWith(".json")).toList()) {
						String json = Files.readString(file, StandardCharsets.UTF_8);
						Matcher m = ADV_DONE_PATTERN.matcher(json);
						while (m.find()) {
							advancements++;
						}
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return new WorldEntry(summary, dimension, difficulty, advancements);
	}

	private void launchSelected() {
		WorldEntry entry = getSelected();
		if (entry == null) return;
		Minecraft mc = Minecraft.getInstance();
		Runnable openAction = () -> mc.createWorldOpenFlows().openWorld(
			entry.summary.getLevelId(),
			() -> com.example.client.compat.McCompat.setScreen(mc, this.parent)
		);
		if (this.parent != null) {
			this.parent.startLaunchTransition(openAction);
		} else {
			openAction.run();
		}
	}

	private void editSelected() {
		WorldEntry entry = getSelected();
		if (entry == null) return;
		Minecraft mc = Minecraft.getInstance();
		try {
			LevelStorageSource.LevelStorageAccess access = mc.getLevelSource().createAccess(entry.summary.getLevelId());
			EditWorldScreen editScreen = EditWorldScreen.create(mc, access, edited -> {
				try {
					access.close();
				} catch (IOException ignored) {
				}
				com.example.client.compat.McCompat.setScreen(mc, this.parent);
			});
			com.example.client.compat.McCompat.setScreen(mc, editScreen);
		} catch (Throwable ignored) {
		}
	}

	private void deleteSelected() {
		WorldEntry entry = getSelected();
		this.confirmDeleteModal = false;
		if (entry == null) return;
		Minecraft mc = Minecraft.getInstance();
		try (LevelStorageSource.LevelStorageAccess access = mc.getLevelSource().createAccess(entry.summary.getLevelId())) {
			access.deleteLevel();
		} catch (Throwable ignored) {
		}
		loadWorlds();
	}

	private List<WorldEntry> getFilteredWorlds() {
		String q = this.searchField.getText().trim().toLowerCase(Locale.ROOT);
		if (q.isEmpty()) {
			return this.worlds;
		}
		List<WorldEntry> out = new ArrayList<>();
		for (WorldEntry w : this.worlds) {
			String name = w.summary.getLevelName().toLowerCase(Locale.ROOT);
			String id = w.summary.getLevelId().toLowerCase(Locale.ROOT);
			if (name.contains(q) || id.contains(q)) {
				out.add(w);
			}
		}
		return out;
	}

	private WorldEntry getSelected() {
		return (this.selectedIndex >= 0 && this.selectedIndex < this.worlds.size()) ? this.worlds.get(this.selectedIndex) : null;
	}

	@Override
	public void render(GuiGraphicsExtractor graphics, float mouseX, float mouseY, float dtSeconds, float animStep,
					   float morphProgress, float panelX, float panelY, float panelW, float panelH, int accentColor) {
		this.clickZones.clear();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();

		float railW = Math.min(82.0F, Math.max(70.0F, panelW * 0.21F));
		float gap = 8.0F;
		float railX = panelX;
		float cardX = panelX + railW + gap;
		float cardW = Math.max(210.0F, panelW - railW - gap);

		float infoH = 48.0F;
		float listY = panelY + infoH + 8.0F;
		float listH = Math.max(120.0F, panelH - infoH - 8.0F);

		this.listBoundsX = cardX;
		this.listBoundsY = listY + 34.0F;
		this.listBoundsW = cardW;
		this.listBoundsH = listH - 40.0F;
		this.scrollY += (this.targetScrollY - this.scrollY) * Math.min(1.0F, dtSeconds * 14.0F);

		WorldEntry selected = getSelected();

		// ── Top Bar: "Informacje o zaznaczonym świecie" ──
		Render2D.drawFrostedGlassPanel(graphics, cardX, panelY, cardW, infoH, 9.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		if (selected != null) {
			LevelSummary s = selected.summary;
			float iconS = 32.0F;
			renderWorldIcon(graphics, s, cardX + 9.0F, panelY + 8.0F, iconS, bold);
			float tx = cardX + 49.0F;
			float maxTw = cardW - 60.0F;
			bold.drawString(graphics, clip(bold, s.getLevelName(), 11.0F, maxTw), tx, panelY + 9.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
			String meta = formatGameMode(s.getGameMode(), s.isHardcore())
				+ " • " + selected.dimension()
				+ " • " + selected.difficulty()
				+ (s.getLastPlayed() > 0 ? (" • " + DATE_FMT.format(new Date(s.getLastPlayed()))) : "");
			regular.drawString(graphics, clip(regular, meta, 8.0F, maxTw), tx, panelY + 26.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);
		} else {
			bold.drawString(graphics, MagneticI18n.tr("Selected World Info", "Informacje o zaznaczonym świecie"), cardX + 12.0F, panelY + 10.0F, 10.5F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Select a world below or create a new one", "Wybierz świat z listy poniżej lub stwórz nowy"), cardX + 12.0F, panelY + 26.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);
		}

		// ── Left Vertical Action Column (Create, Delete, Edit: 28px; Play: 30px) ──
		float btnGap = 6.0F;
		float ry = listY;
		String[] labels = {
			MagneticI18n.tr("Create", "Stwórz"),
			MagneticI18n.tr("Delete", "Usuń"),
			MagneticI18n.tr("Edit", "Edytuj"),
			MagneticI18n.tr("Play", "Graj")
		};
		for (int i = 0; i < labels.length; i++) {
			boolean isPlay = i == 3;
			float btnH = isPlay ? 30.0F : 28.0F;
			float by = ry;
			ry += btnH + btnGap;
			boolean isDel = i == 1;
			boolean disabled = (i > 0 && selected == null);
			boolean hov = !disabled && !this.confirmDeleteModal && hit(mouseX, mouseY, railX, by, railW, btnH);
			int fill = isPlay
				? (disabled ? 0x33FFFFFF : (hov ? MagneticTheme.withAlpha(accentColor, 245) : MagneticTheme.withAlpha(accentColor, 215)))
				: (isDel && hov ? 0x38EF4444 : (hov ? 0xAA161820 : 0x860D0E14));
			int border = isPlay ? MagneticTheme.withAlpha(0xFFFFFFFF, hov ? 75 : 32)
				: (isDel && hov ? 0xAAEF4444 : (hov ? 0x30FFFFFF : 0x12FFFFFF));
			int textCol = isPlay ? (disabled ? MagneticTheme.TEXT_MUTED : MagneticTheme.contrastTextOn(accentColor))
				: (disabled ? MagneticTheme.TEXT_MUTED : (isDel && hov ? 0xFFFCA5A5 : MagneticTheme.TEXT_PRIMARY));

			Render2D.drawFrostedGlassPanel(graphics, railX, by, railW, btnH, 7.0F, fill, border);
			float tw = (isPlay ? bold : regular).getWidth(labels[i], 10.0F);
			(isPlay ? bold : regular).drawString(graphics, labels[i], railX + (railW - tw) * 0.5F, by + (btnH - 11.0F) * 0.5F, 10.0F, textCol);

			if (!disabled) {
				final int idx = i;
				this.clickZones.add(new ClickZone(railX, by, railW, btnH, () -> {
					switch (idx) {
						case 0 -> {
							Minecraft mc = Minecraft.getInstance();
							CreateWorldScreen.openFresh(mc, () -> com.example.client.compat.McCompat.setScreen(mc, this.parent));
						}
						case 1 -> this.confirmDeleteModal = true;
						case 2 -> editSelected();
						case 3 -> launchSelected();
					}
				}));
			}
		}

		// ── Main Card: "All Worlds" ──
		Render2D.drawFrostedGlassPanel(graphics, cardX, listY, cardW, listH, 14.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		bold.drawString(graphics, MagneticI18n.tr("All Worlds", "Wszystkie światy"), cardX + 12.0F, listY + 10.0F, 12.0F, MagneticTheme.TEXT_PRIMARY);

		// Compact search field in header
		float sw = Math.min(132.0F, cardW * 0.42F);
		float sx = cardX + cardW - sw - 10.0F;
		float sy = listY + 7.0F;
		Render2D.drawRoundedPanel(graphics, sx, sy, sw, 20.0F, 6.0F, 0x7A09090B,
			this.searchFocused ? MagneticTheme.withAlpha(accentColor, 180) : MagneticTheme.GLASS_BORDER);
		this.searchField.render(graphics, regular, sx + 7.0F, sy + 5.0F, sw - 14.0F, 8.5F,
			MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor, MagneticI18n.tr("Search worlds...", "Szukaj świata..."), this.searchFocused);
		this.clickZones.add(new ClickZone(sx, sy, sw, 20.0F, () -> {
			this.searchFocused = true;
			this.searchField.setFocused(true);
		}));

		Render2D.drawRoundedRect(graphics, cardX + 12.0F, listY + 30.0F, cardW - 24.0F, 1.0F, 0.5F, 0x16FFFFFF);

		List<WorldEntry> filtered = getFilteredWorlds();
		Render2D.pushScissor(graphics, cardX + 6.0F, this.listBoundsY, cardW - 12.0F, this.listBoundsH);
		if (filtered.isEmpty()) {
			String emptyMsg = this.loading
				? MagneticI18n.tr("Loading worlds...", "Wczytywanie światów...")
				: MagneticI18n.tr("No saved worlds", "Brak zapisanych światów");
			regular.drawString(graphics, emptyMsg, cardX + 14.0F, this.listBoundsY + 14.0F, 10.0F, MagneticTheme.TEXT_SECONDARY);
			this.maxScrollY = 0.0F;
		} else {
			float rowH = 52.0F;
			float rowGap = 6.0F;
			float totalH = filtered.size() * (rowH + rowGap);
			this.maxScrollY = Math.max(0.0F, totalH - this.listBoundsH + 6.0F);
			this.targetScrollY = Mth.clamp(this.targetScrollY, 0.0F, this.maxScrollY);

			for (int i = 0; i < filtered.size(); i++) {
				WorldEntry w = filtered.get(i);
				int origIndex = this.worlds.indexOf(w);
				float wy = this.listBoundsY - this.scrollY + i * (rowH + rowGap);
				if (wy + rowH < this.listBoundsY || wy > this.listBoundsY + this.listBoundsH) {
					continue;
				}
				boolean sel = origIndex == this.selectedIndex;
				boolean inView = mouseY >= this.listBoundsY && mouseY <= this.listBoundsY + this.listBoundsH;
				boolean hov = !this.confirmDeleteModal && inView && hit(mouseX, mouseY, cardX + 10.0F, wy, cardW - 20.0F, rowH);

				int fill = sel ? MagneticTheme.withAlpha(accentColor, 42) : (hov ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG);
				int border = sel ? MagneticTheme.withAlpha(accentColor, 195) : (hov ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER);
				Render2D.drawRoundedPanel(graphics, cardX + 10.0F, wy, cardW - 20.0F, rowH, 8.0F, fill, border);

				renderWorldIcon(graphics, w.summary, cardX + 18.0F, wy + 8.0F, 36.0F, bold);
				float tx = cardX + 62.0F;
				float maxTw = cardW - 84.0F;
				bold.drawString(graphics, clip(bold, w.summary.getLevelName(), 11.0F, maxTw), tx, wy + 9.0F, 11.0F,
					sel ? accentColor : MagneticTheme.TEXT_PRIMARY);
				String sub = formatGameMode(w.summary.getGameMode(), w.summary.isHardcore()) + " • " + w.dimension();
				regular.drawString(graphics, clip(regular, sub, 8.5F, maxTw), tx, wy + 24.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);
				String stats = w.summary.getWorldVersionName().getString() + MagneticI18n.tr(" • Advancements: ", " • Postępy: ") + w.advancements();
				regular.drawString(graphics, clip(regular, stats, 7.0F, maxTw), tx, wy + 36.0F, 7.0F, MagneticTheme.TEXT_MUTED);

				float cy0 = Math.max(wy, this.listBoundsY);
				float cy1 = Math.min(wy + rowH, this.listBoundsY + this.listBoundsH);
				if (cy1 > cy0) {
					this.clickZones.add(new ClickZone(cardX + 10.0F, cy0, cardW - 20.0F, cy1 - cy0, () -> {
						this.searchFocused = false;
		this.searchField.setFocused(false);
						this.searchField.setFocused(false);
						long now = System.currentTimeMillis();
						if (this.lastClickedIndex == origIndex && now - this.lastClickMs < 380L) {
							this.selectedIndex = origIndex;
							launchSelected();
						} else {
							this.selectedIndex = origIndex;
							this.lastClickedIndex = origIndex;
							this.lastClickMs = now;
						}
					}));
				}
			}
		}
		Render2D.popScissor(graphics);

		if (this.confirmDeleteModal && selected != null) {
			renderDeleteModal(graphics, regular, bold, mouseX, mouseY, cardX, listY, cardW, listH, selected, accentColor);
		}
	}

	private void renderDeleteModal(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								   float mouseX, float mouseY, float px, float py, float pw, float ph,
								   WorldEntry selected, int accentColor) {
		Render2D.drawRoundedRect(graphics, px, py, pw, ph, 10.0F, 0xAA040508);
		float mw = Math.min(258.0F, pw - 20.0F);
		float mh = 114.0F;
		float mx = px + (pw - mw) * 0.5F;
		float my = py + (ph - mh) * 0.5F;
		Render2D.drawFrostedGlassPanel(graphics, mx, my, mw, mh, 10.0F, 0xDC0E1016, 0x88EF4444);
		bold.drawString(graphics, MagneticI18n.tr("Delete world permanently?", "Usunąć świat na stałe?"), mx + 14.0F, my + 14.0F, 11.5F, 0xFFFCA5A5);
		regular.drawString(graphics, clip(regular, selected.summary.getLevelName(), 9.5F, mw - 28.0F), mx + 14.0F, my + 34.0F, 9.5F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, MagneticI18n.tr("This action cannot be undone.", "Tej operacji nie można cofnąć."), mx + 14.0F, my + 50.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);

		float bw = (mw - 36.0F) * 0.5F;
		float by = my + mh - 36.0F;
		boolean hovCancel = hit(mouseX, mouseY, mx + 14.0F, by, bw, 25.0F);
		boolean hovDelete = hit(mouseX, mouseY, mx + 22.0F + bw, by, bw, 25.0F);
		MagneticTheme.drawPillButton(graphics, regular, mx + 14.0F, by, bw, 25.0F, MagneticI18n.tr("Cancel", "Anuluj"), 9.5F, false, hovCancel, false, accentColor);
		Render2D.drawRoundedPanel(graphics, mx + 22.0F + bw, by, bw, 25.0F, 7.0F, hovDelete ? 0xFFDC2626 : 0xCCEF4444, 0x44FFFFFF);
		String delLbl = MagneticI18n.tr("Delete", "Usuń");
		float dw = bold.getWidth(delLbl, 9.5F);
		bold.drawString(graphics, delLbl, mx + 22.0F + bw + (bw - dw) * 0.5F, by + 6.5F, 9.5F, 0xFFFFFFFF);

		this.clickZones.clear();
		this.clickZones.add(new ClickZone(mx + 14.0F, by, bw, 25.0F, () -> this.confirmDeleteModal = false));
		this.clickZones.add(new ClickZone(mx + 22.0F + bw, by, bw, 25.0F, this::deleteSelected));
	}

	private void renderWorldIcon(GuiGraphicsExtractor graphics, LevelSummary summary, float x, float y, float size, SmoothFontRenderer bold) {
		String id = summary.getLevelId();
		FaviconTexture tex = this.worldIcons.get(id);
		if (tex == null) {
			Path iconPath = summary.getIcon();
			if (iconPath != null && Files.isRegularFile(iconPath)) {
				try (InputStream in = Files.newInputStream(iconPath)) {
					NativeImage img = NativeImage.read(in);
					NativeImage target64;
					if (img.getWidth() == 64 && img.getHeight() == 64) {
						target64 = img;
					} else {
						target64 = new NativeImage(64, 64, false);
						img.resizeSubRectTo(0, 0, img.getWidth(), img.getHeight(), target64);
						img.close();
					}
					tex = FaviconTexture.forWorld(Minecraft.getInstance().getTextureManager(), id);
					tex.upload(target64);
					this.worldIcons.put(id, tex);
				} catch (Throwable ignored) {
				}
			}
		}
		if (tex != null) {
			graphics.blit(
				RenderPipelines.GUI_TEXTURED,
				tex.textureLocation(),
				Math.round(x),
				Math.round(y),
				0.0F,
				0.0F,
				Math.round(size),
				Math.round(size),
				Math.round(size),
				Math.round(size)
			);
			Render2D.drawRoundedOutline(graphics, x, y, size, size, 6.0F, 1.0F, 0x28FFFFFF);
		} else {
			Render2D.drawRoundedPanel(graphics, x, y, size, size, 7.0F, 0x4427272A, MagneticTheme.GLASS_BORDER);
			String initial = summary.getLevelName().isEmpty() ? "W" : summary.getLevelName().substring(0, 1).toUpperCase(Locale.ROOT);
			float iw = bold.getWidth(initial, 13.5F);
			bold.drawString(graphics, initial, x + (size - iw) * 0.5F, y + size * 9.0F, 13.5F, MagneticTheme.TEXT_PRIMARY);
		}
	}

	private static String formatGameMode(GameType mode, boolean hardcore) {
		if (hardcore) return "Hardcore";
		if (mode == null) return MagneticI18n.tr("Survival", "Przetrwanie");
		return switch (mode) {
			case SURVIVAL -> MagneticI18n.tr("Survival", "Przetrwanie");
			case CREATIVE -> MagneticI18n.tr("Creative", "Kreatywny");
			case ADVENTURE -> MagneticI18n.tr("Adventure", "Przygoda");
			case SPECTATOR -> MagneticI18n.tr("Spectator", "Widz");
		};
	}

	private static String formatDimension(String raw) {
		if (raw == null) return "Overworld";
		if (raw.contains("the_nether")) return "Nether";
		if (raw.contains("the_end")) return "End";
		return "Overworld";
	}

	private static String formatDifficulty(String raw) {
		if (raw == null) return MagneticI18n.tr("Normal", "Normalny");
		return switch (raw.toUpperCase(Locale.ROOT)) {
			case "PEACEFUL" -> MagneticI18n.tr("Peaceful", "Pokojowy");
			case "EASY" -> MagneticI18n.tr("Easy", "Łatwy");
			case "HARD" -> MagneticI18n.tr("Hard", "Trudny");
			default -> MagneticI18n.tr("Normal", "Normalny");
		};
	}

	@Override
	public boolean mouseClicked(float vMouseX, float vMouseY, int button) {
		if (!MagneticTheme.isLeftClick(button)) {
			return false;
		}
		this.searchFocused = false;
		this.searchField.setFocused(false);
		for (int i = this.clickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.clickZones.get(i);
			if (hit(vMouseX, vMouseY, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				return true;
			}
		}
		return this.confirmDeleteModal;
	}

	@Override
	public boolean mouseScrolled(float vMouseX, float vMouseY, double horizontal, double vertical) {
		if (!this.confirmDeleteModal && hit(vMouseX, vMouseY, this.listBoundsX, this.listBoundsY, this.listBoundsW, this.listBoundsH)) {
			this.targetScrollY = Mth.clamp(this.targetScrollY - (float) vertical * 24.0F, 0.0F, this.maxScrollY);
			return true;
		}
		return false;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (this.searchFocused) {
			return this.searchField.charTyped(event);
		}
		return false;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (this.confirmDeleteModal && event.key() == InputConstants.KEY_ESCAPE) {
			this.confirmDeleteModal = false;
			return true;
		}
		if (this.searchFocused) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.searchFocused = false;
		this.searchField.setFocused(false);
				return true;
			}
			return this.searchField.keyPressed(event);
		}
		if ((event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) && getSelected() != null) {
			launchSelected();
			return true;
		}
		return false;
	}

	@Override
	public boolean hasActiveModal() {
		return this.confirmDeleteModal || this.searchFocused;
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
