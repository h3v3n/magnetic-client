package com.example.client.ui;

import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Obsidian Dock Multiplayer panel matching Wireframe 1:
 * - Left vertical action column: Dodaj, Usuń, Od razu połącz, Graj (accented), Refresh
 * - Two top headers: [IP, nazwa, logo] + [Informacje o serwerze]
 * - Main scrollable "Serwery" frosted list with real Base64 FaviconTextures & live ping.
 */
public class MultiplayerOverlay implements OverlayView {
	private enum ModalMode {
		NONE,
		ADD_SERVER,
		DIRECT_CONNECT
	}

	private static final class FaviconEntry {
		final FaviconTexture texture;
		byte[] lastBytes;
		boolean hasCustomIcon;

		FaviconEntry(FaviconTexture texture) {
			this.texture = texture;
		}
	}

	private MagneticTitleScreen parent;
	private ServerList serverList;
	private final ServerStatusPinger pinger = new ServerStatusPinger();
	private final ExecutorService pingPool = Executors.newFixedThreadPool(4, r -> {
		Thread t = new Thread(r, "Magnetic-ServerPing");
		t.setDaemon(true);
		return t;
	});
	private final Map<String, FaviconEntry> faviconCache = new HashMap<>();
	private final List<ClickZone> clickZones = new ArrayList<>();

	private int selectedIndex = -1;
	private long lastClickMs = 0L;
	private int lastClickedIndex = -1;

	private ModalMode modalMode = ModalMode.NONE;
	private SingleLineTextField modalNameField = new SingleLineTextField("Serwer Minecraft", 32);
	private SingleLineTextField modalAddressField = new SingleLineTextField("", 96);
	private int focusedField = 1; // 0 = name, 1 = address

	private float scrollY = 0.0F;
	private float targetScrollY = 0.0F;
	private float maxScrollY = 0.0F;
	private float listBoundsX, listBoundsY, listBoundsW, listBoundsH;

	@Override
	public void onOpen(MagneticTitleScreen parent) {
		this.parent = parent;
		this.modalMode = ModalMode.NONE;
		loadServers();
	}

	@Override
	public void onClose() {
		this.pinger.removeAll();
		for (FaviconEntry entry : this.faviconCache.values()) {
			entry.texture.close();
		}
		this.faviconCache.clear();
	}

	@Override
	public void tick() {
		this.pinger.tick();
	}

	private void loadServers() {
		Minecraft mc = Minecraft.getInstance();
		this.serverList = new ServerList(mc);
		this.serverList.load();
		this.selectedIndex = this.serverList.size() > 0 ? 0 : -1;
		refreshAllServers();
	}

	private void refreshAllServers() {
		if (this.serverList == null) return;
		this.pinger.removeAll();
		Minecraft mc = Minecraft.getInstance();
		EventLoopGroupHolder group = EventLoopGroupHolder.remote(mc.options.useNativeTransport());

		for (int i = 0; i < this.serverList.size(); i++) {
			ServerData data = this.serverList.get(i);
			data.ping = -1L;
			data.motd = net.minecraft.network.chat.Component.literal(MagneticI18n.tr("Connecting to server...", "Łączenie z serwerem..."));
			this.pingPool.submit(() -> {
				try {
					this.pinger.pingServer(
						data,
						() -> mc.execute(() -> {
							if (this.serverList != null) this.serverList.save();
						}),
						() -> {
						},
						group
					);
				} catch (Throwable t) {
					data.ping = -2L;
					data.motd = net.minecraft.network.chat.Component.literal(MagneticI18n.tr("Can't connect to server", "Brak odpowiedzi serwera"));
				}
			});
		}
	}

	private ServerData getSelected() {
		if (this.serverList == null || this.selectedIndex < 0 || this.selectedIndex >= this.serverList.size()) {
			return null;
		}
		return this.serverList.get(this.selectedIndex);
	}

	private void connectTo(ServerData data) {
		if (data == null || data.ip == null || data.ip.isBlank()) return;
		Minecraft mc = Minecraft.getInstance();
		this.pinger.removeAll();
		Runnable connectAction = () -> ConnectScreen.startConnecting(
			this.parent, mc, ServerAddress.parseString(data.ip), data, false, null
		);
		if (this.parent != null) {
			this.parent.startLaunchTransition(connectAction);
		} else {
			connectAction.run();
		}
	}

	private void removeSelected() {
		ServerData sel = getSelected();
		if (sel == null || this.serverList == null) return;
		this.serverList.remove(sel);
		this.serverList.save();
		if (this.selectedIndex >= this.serverList.size()) {
			this.selectedIndex = this.serverList.size() - 1;
		}
	}

	@Override
	public void render(GuiGraphicsExtractor graphics, float mouseX, float mouseY, float dtSeconds, float animStep,
					   float morphProgress, float panelX, float panelY, float panelW, float panelH, int accentColor) {
		this.clickZones.clear();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();

		float railW = Math.min(92.0F, Math.max(80.0F, panelW * 0.22F));
		float gap = 8.0F;
		float railX = panelX;
		float mainX = panelX + railW + gap;
		float mainW = Math.max(220.0F, panelW - railW - gap);

		float topH = 54.0F;
		float listY = panelY + topH + 8.0F;
		float listH = Math.max(120.0F, panelH - topH - 8.0F);

		this.listBoundsX = mainX;
		this.listBoundsY = listY + 32.0F;
		this.listBoundsW = mainW;
		this.listBoundsH = listH - 38.0F;
		this.scrollY += (this.targetScrollY - this.scrollY) * Math.min(1.0F, dtSeconds * 14.0F);

		ServerData selected = getSelected();

		// ── Top Headers: [IP, nazwa, logo] + [Informacje o serwerze] ──
		float hdr1W = (mainW - 8.0F) * 0.56F;
		float hdr2W = mainW - 8.0F - hdr1W;
		float hdr2X = mainX + hdr1W + 8.0F;

		Render2D.drawFrostedGlassPanel(graphics, mainX, panelY, hdr1W, topH, 9.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		Render2D.drawFrostedGlassPanel(graphics, hdr2X, panelY, hdr2W, topH, 9.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);

		if (selected != null) {
			renderServerFavicon(graphics, selected, mainX + 9.0F, panelY + 9.0F, 36.0F, bold);
			float tx = mainX + 52.0F;
			float tw = hdr1W - 60.0F;
			bold.drawString(graphics, clip(bold, selected.name, 11.0F, tw), tx, panelY + 10.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, clip(regular, selected.ip, 8.5F, tw), tx, panelY + 28.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);

			String pingText = selected.ping >= 0L ? (selected.ping + " ms")
				: (selected.ping == -1L ? MagneticI18n.tr("Pinging...", "Pingowanie...") : "Offline");
			int pingCol = selected.ping >= 0L ? (selected.ping < 120L ? MagneticTheme.SUCCESS : MagneticTheme.WARNING)
				: (selected.ping == -1L ? MagneticTheme.TEXT_SECONDARY : MagneticTheme.DANGER);
			String playersStr = selected.players != null
				? (selected.players.online() + "/" + selected.players.max() + MagneticI18n.tr(" players", " graczy"))
				: "---";
			bold.drawString(graphics, clip(bold, pingText + " • " + playersStr, 9.0F, hdr2W - 18.0F), hdr2X + 10.0F, panelY + 10.0F, 9.0F, pingCol);
			String motdStr = selected.motd != null
				? selected.motd.getString().replace('\n', ' ')
				: MagneticI18n.tr("Server Info", "Informacje o serwerze");
			regular.drawString(graphics, clip(regular, motdStr, 7.5F, hdr2W - 18.0F), hdr2X + 10.0F, panelY + 28.0F, 7.5F, MagneticTheme.TEXT_SECONDARY);
		} else {
			bold.drawString(graphics, MagneticI18n.tr("IP, name, icon", "IP, nazwa, logo"), mainX + 12.0F, panelY + 18.0F, 10.0F, MagneticTheme.TEXT_SECONDARY);
			bold.drawString(graphics, MagneticI18n.tr("Server Info", "Informacje o serwerze"), hdr2X + 12.0F, panelY + 18.0F, 9.5F, MagneticTheme.TEXT_SECONDARY);
		}

		// ── Left Vertical Action Column: Add, Delete, Direct Connect, Join, Refresh ──
		String[] railLabels = {
			MagneticI18n.tr("Add", "Dodaj"),
			MagneticI18n.tr("Delete", "Usuń"),
			MagneticI18n.tr("Direct Connect", "Od razu połącz"),
			MagneticI18n.tr("Join", "Graj"),
			MagneticI18n.tr("Refresh", "Odśwież")
		};
		float btnGap = 5.0F;
		float curBy = listY;
		for (int i = 0; i < railLabels.length; i++) {
			boolean isPlay = i == 3;
			float btnH = isPlay ? 30.0F : Math.min(28.0F, (listH - 4 * 5.0F) / 5.0F);
			float by = curBy;
			curBy += btnH + btnGap;
			boolean isDel = i == 1;
			boolean disabled = (i == 1 || i == 3) && selected == null;
			boolean hov = !disabled && this.modalMode == ModalMode.NONE && hit(mouseX, mouseY, railX, by, railW, btnH);

			int fill = isPlay
				? (disabled ? 0x33FFFFFF : (hov ? MagneticTheme.withAlpha(accentColor, 245) : MagneticTheme.withAlpha(accentColor, 215)))
				: (isDel && hov ? 0x38EF4444 : (hov ? 0xAA161820 : 0x860D0E14));
			int border = isPlay ? MagneticTheme.withAlpha(0xFFFFFFFF, hov ? 75 : 32)
				: (isDel && hov ? 0xAAEF4444 : (hov ? 0x30FFFFFF : 0x12FFFFFF));
			int textCol = isPlay ? (disabled ? MagneticTheme.TEXT_MUTED : MagneticTheme.contrastTextOn(accentColor))
				: (disabled ? MagneticTheme.TEXT_MUTED : (isDel && hov ? 0xFFFCA5A5 : MagneticTheme.TEXT_PRIMARY));

			Render2D.drawFrostedGlassPanel(graphics, railX, by, railW, btnH, 7.0F, fill, border);
			float fsz = i == 2 ? 8.5F : 9.5F;
			float tw = (isPlay ? bold : regular).getWidth(railLabels[i], fsz);
			(isPlay ? bold : regular).drawString(graphics, railLabels[i], railX + (railW - tw) * 0.5F, by + (btnH - 11.0F) * 0.5F, fsz, textCol);

			if (!disabled) {
				final int actIdx = i;
				this.clickZones.add(new ClickZone(railX, by, railW, btnH, () -> {
					switch (actIdx) {
						case 0 -> {
							this.modalNameField = new SingleLineTextField(MagneticI18n.tr("New Server", "Nowy serwer"), 32);
							this.modalAddressField = new SingleLineTextField("", 96);
							this.focusedField = 1;
							this.modalMode = ModalMode.ADD_SERVER;
						}
						case 1 -> removeSelected();
						case 2 -> {
							this.modalAddressField = new SingleLineTextField("", 96);
							this.focusedField = 1;
							this.modalMode = ModalMode.DIRECT_CONNECT;
						}
						case 3 -> connectTo(selected);
						case 4 -> refreshAllServers();
					}
				}));
			}
		}

		// ── Main Card: "Servers" ──
		Render2D.drawFrostedGlassPanel(graphics, mainX, listY, mainW, listH, 14.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		bold.drawString(graphics, MagneticI18n.tr("Servers", "Serwery"), mainX + 12.0F, listY + 10.0F, 12.0F, MagneticTheme.TEXT_PRIMARY);
		int srvCount = this.serverList != null ? this.serverList.size() : 0;
		regular.drawString(graphics, srvCount + MagneticI18n.tr(" saved", " zapisanych"), mainX + mainW - 74.0F, listY + 12.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);
		Render2D.drawRoundedRect(graphics, mainX + 12.0F, listY + 28.0F, mainW - 24.0F, 1.0F, 0.5F, 0x16FFFFFF);

		Render2D.pushScissor(graphics, mainX + 6.0F, this.listBoundsY, mainW - 12.0F, this.listBoundsH);
		if (srvCount == 0) {
			regular.drawString(graphics, MagneticI18n.tr("No servers added. Click 'Add' or 'Direct Connect'.", "Brak serwerów. Kliknij 'Dodaj' lub 'Od razu połącz'."), mainX + 14.0F, this.listBoundsY + 14.0F, 9.5F, MagneticTheme.TEXT_SECONDARY);
			this.maxScrollY = 0.0F;
		} else {
			float rowH = 50.0F;
			float rowGap = 6.0F;
			this.maxScrollY = Math.max(0.0F, srvCount * (rowH + rowGap) - this.listBoundsH + 6.0F);
			this.targetScrollY = Mth.clamp(this.targetScrollY, 0.0F, this.maxScrollY);

			for (int i = 0; i < srvCount; i++) {
				ServerData data = this.serverList.get(i);
				float sy = this.listBoundsY - this.scrollY + i * (rowH + rowGap);
				if (sy + rowH < this.listBoundsY || sy > this.listBoundsY + this.listBoundsH) {
					continue;
				}
				boolean sel = i == this.selectedIndex;
				boolean inView = mouseY >= this.listBoundsY && mouseY <= this.listBoundsY + this.listBoundsH;
				boolean hov = this.modalMode == ModalMode.NONE && inView && hit(mouseX, mouseY, mainX + 10.0F, sy, mainW - 20.0F, rowH);

				int fill = sel ? MagneticTheme.withAlpha(accentColor, 42) : (hov ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG);
				int border = sel ? MagneticTheme.withAlpha(accentColor, 195) : (hov ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER);
				Render2D.drawRoundedPanel(graphics, mainX + 10.0F, sy, mainW - 20.0F, rowH, 8.0F, fill, border);

				renderServerFavicon(graphics, data, mainX + 18.0F, sy + 7.0F, 36.0F, bold);

				float tx = mainX + 62.0F;
				float rightInfoW = 66.0F;
				float maxTw = mainW - 62.0F - rightInfoW - 20.0F;
				bold.drawString(graphics, clip(bold, data.name, 10.5F, maxTw), tx, sy + 9.0F, 10.5F,
					sel ? accentColor : MagneticTheme.TEXT_PRIMARY);
				String motd = data.motd != null ? data.motd.getString().replace('\n', ' ') : data.ip;
				regular.drawString(graphics, clip(regular, motd, 8.0F, maxTw), tx, sy + 25.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);

				String latency = data.ping >= 0L ? (data.ping + "ms") : (data.ping == -1L ? "..." : "OFF");
				int pCol = data.ping >= 0L ? (data.ping < 120L ? MagneticTheme.SUCCESS : MagneticTheme.WARNING) : MagneticTheme.TEXT_MUTED;
				bold.drawString(graphics, latency, mainX + mainW - rightInfoW + 6.0F, sy + 10.0F, 8.5F, pCol);
				if (data.players != null) {
					regular.drawString(graphics, data.players.online() + "/" + data.players.max(),
						mainX + mainW - rightInfoW + 6.0F, sy + 25.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);
				}

				final int rowIdx = i;
				this.clickZones.add(new ClickZone(mainX + 10.0F, sy, mainW - 20.0F, rowH, () -> {
					long now = System.currentTimeMillis();
					if (this.lastClickedIndex == rowIdx && now - this.lastClickMs < 380L) {
						this.selectedIndex = rowIdx;
						connectTo(this.serverList.get(rowIdx));
					} else {
						this.selectedIndex = rowIdx;
						this.lastClickedIndex = rowIdx;
						this.lastClickMs = now;
					}
				}));
			}
		}
		Render2D.popScissor(graphics);

		if (this.modalMode != ModalMode.NONE) {
			renderModal(graphics, regular, bold, mouseX, mouseY, mainX, listY, mainW, listH, accentColor);
		}
	}

	private void renderModal(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
							 float mouseX, float mouseY, float px, float py, float pw, float ph, int accentColor) {
		Render2D.drawRoundedRect(graphics, px, py, pw, ph, 10.0F, 0xAA040508);
		boolean add = this.modalMode == ModalMode.ADD_SERVER;
		float mw = Math.min(280.0F, pw - 18.0F);
		float mh = add ? 156.0F : 118.0F;
		float mx = px + (pw - mw) * 0.5F;
		float my = py + (ph - mh) * 0.5F;
		Render2D.drawFrostedGlassPanel(graphics, mx, my, mw, mh, 10.0F, 0xE00E1016, MagneticTheme.GLASS_BORDER_BRIGHT);
		bold.drawString(graphics, add
			? MagneticI18n.tr("Add New Server", "Dodaj nowy serwer")
			: MagneticI18n.tr("Direct Connect (IP)", "Od razu połącz (IP)"), mx + 14.0F, my + 12.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);

		float fx = mx + 14.0F;
		float fw = mw - 28.0F;
		float addrY = add ? my + 74.0F : my + 38.0F;

		this.clickZones.clear();
		if (add) {
			float ny = my + 38.0F;
			Render2D.drawRoundedPanel(graphics, fx, ny, fw, 26.0F, 6.0F, 0xCC09090B,
				this.focusedField == 0 ? MagneticTheme.withAlpha(accentColor, 185) : MagneticTheme.GLASS_BORDER);
			this.modalNameField.render(graphics, regular, fx + 8.0F, ny + 7.0F, fw - 16.0F, 9.5F,
				MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor, MagneticI18n.tr("Server name...", "Nazwa serwera..."), this.focusedField == 0);
			this.clickZones.add(new ClickZone(fx, ny, fw, 26.0F, () -> this.focusedField = 0));
		}

		Render2D.drawRoundedPanel(graphics, fx, addrY, fw, 26.0F, 6.0F, 0xCC09090B,
			this.focusedField == 1 ? MagneticTheme.withAlpha(accentColor, 185) : MagneticTheme.GLASS_BORDER);
		this.modalAddressField.render(graphics, regular, fx + 8.0F, addrY + 7.0F, fw - 16.0F, 9.5F,
			MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor, MagneticI18n.tr("Server IP (e.g. mc.hypixel.net)", "Adres IP (np. mc.hypixel.net)"), this.focusedField == 1);
		this.clickZones.add(new ClickZone(fx, addrY, fw, 26.0F, () -> this.focusedField = 1));

		float bw = (fw - 8.0F) * 0.5F;
		float by = my + mh - 36.0F;
		boolean hovCancel = hit(mouseX, mouseY, fx, by, bw, 25.0F);
		boolean hovOk = hit(mouseX, mouseY, fx + bw + 8.0F, by, bw, 25.0F);
		MagneticTheme.drawPillButton(graphics, regular, fx, by, bw, 25.0F, MagneticI18n.tr("Cancel", "Anuluj"), 9.5F, false, hovCancel, false, accentColor);
		MagneticTheme.drawPillButton(graphics, bold, fx + bw + 8.0F, by, bw, 25.0F,
			add ? MagneticI18n.tr("Save", "Zapisz") : MagneticI18n.tr("Join", "Połącz"), 9.5F, false, hovOk, true, accentColor);

		this.clickZones.add(new ClickZone(fx, by, bw, 25.0F, () -> this.modalMode = ModalMode.NONE));
		this.clickZones.add(new ClickZone(fx + bw + 8.0F, by, bw, 25.0F, this::submitModal));
	}

	private void submitModal() {
		String ip = this.modalAddressField.getText().trim();
		if (ip.isEmpty()) return;
		if (this.modalMode == ModalMode.ADD_SERVER) {
			String name = this.modalNameField.getText().trim();
			if (name.isEmpty()) name = MagneticI18n.tr("Minecraft Server", "Serwer Minecraft");
			ServerData added = new ServerData(name, ip, ServerData.Type.OTHER);
			this.serverList.add(added, false);
			this.serverList.save();
			this.selectedIndex = this.serverList.size() - 1;
			this.modalMode = ModalMode.NONE;
			refreshAllServers();
		} else if (this.modalMode == ModalMode.DIRECT_CONNECT) {
			ServerData quick = new ServerData("Direct Connect", ip, ServerData.Type.OTHER);
			this.modalMode = ModalMode.NONE;
			connectTo(quick);
		}
	}

	private void renderServerFavicon(GuiGraphicsExtractor graphics, ServerData data, float x, float y, float size, SmoothFontRenderer bold) {
		Minecraft mc = Minecraft.getInstance();
		String key = data.ip != null ? data.ip : data.name;
		FaviconEntry entry = this.faviconCache.computeIfAbsent(key,
			k -> new FaviconEntry(FaviconTexture.forServer(mc.getTextureManager(), k)));

		byte[] iconBytes = data.getIconBytes();
		if (iconBytes != null && iconBytes.length > 0 && !Arrays.equals(iconBytes, entry.lastBytes)) {
			try {
				NativeImage raw = NativeImage.read(iconBytes);
				NativeImage target64;
				if (raw.getWidth() == 64 && raw.getHeight() == 64) {
					target64 = raw;
				} else {
					target64 = new NativeImage(64, 64, false);
					raw.resizeSubRectTo(0, 0, raw.getWidth(), raw.getHeight(), target64);
					raw.close();
				}
				entry.texture.upload(target64);
				entry.lastBytes = Arrays.copyOf(iconBytes, iconBytes.length);
				entry.hasCustomIcon = true;
			} catch (Throwable ignored) {
				entry.hasCustomIcon = false;
			}
		}

		if (entry.hasCustomIcon) {
			graphics.blit(
				RenderPipelines.GUI_TEXTURED,
				entry.texture.textureLocation(),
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
			String initial = (data.name == null || data.name.isEmpty()) ? "S" : data.name.substring(0, 1).toUpperCase(Locale.ROOT);
			float iw = bold.getWidth(initial, 13.0F);
			bold.drawString(graphics, initial, x + (size - iw) * 0.5F, y + size * 9.0F, 13.0F, MagneticTheme.TEXT_PRIMARY);
		}
	}

	@Override
	public boolean mouseClicked(float vMouseX, float vMouseY, int button) {
		if (!MagneticTheme.isLeftClick(button)) {
			return false;
		}
		for (int i = this.clickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.clickZones.get(i);
			if (hit(vMouseX, vMouseY, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				return true;
			}
		}
		return this.modalMode != ModalMode.NONE;
	}

	@Override
	public boolean mouseScrolled(float vMouseX, float vMouseY, double horizontal, double vertical) {
		if (this.modalMode == ModalMode.NONE && hit(vMouseX, vMouseY, this.listBoundsX, this.listBoundsY, this.listBoundsW, this.listBoundsH)) {
			this.targetScrollY = Mth.clamp(this.targetScrollY - (float) vertical * 24.0F, 0.0F, this.maxScrollY);
			return true;
		}
		return false;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (this.modalMode == ModalMode.NONE) return false;
		if (this.modalMode == ModalMode.ADD_SERVER && this.focusedField == 0) {
			return this.modalNameField.charTyped(event);
		}
		return this.modalAddressField.charTyped(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (this.modalMode != ModalMode.NONE) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.modalMode = ModalMode.NONE;
				return true;
			}
			if (event.key() == InputConstants.KEY_TAB && this.modalMode == ModalMode.ADD_SERVER) {
				this.focusedField = this.focusedField == 0 ? 1 : 0;
				return true;
			}
			if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
				submitModal();
				return true;
			}
			return (this.modalMode == ModalMode.ADD_SERVER && this.focusedField == 0)
				? this.modalNameField.keyPressed(event)
				: this.modalAddressField.keyPressed(event);
		}
		if ((event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) && getSelected() != null) {
			connectTo(getSelected());
			return true;
		}
		return false;
	}

	@Override
	public boolean hasActiveModal() {
		return this.modalMode != ModalMode.NONE;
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
