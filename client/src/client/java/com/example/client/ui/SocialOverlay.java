package com.example.client.ui;

import com.example.bridge.LauncherBridge;
import com.example.bridge.SocialManager;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.util.Mth;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Obsidian Dock Social panel supporting both "Znajomi" (DM, online/offline, #MAG-XXXX codes)
 * and "Grupy" (party chat, invites), plus direct [+] quick-create modals.
 * Syncs live with ~/.magnetic-client/social.json.
 */
public class SocialOverlay implements OverlayView {
	public enum FilterKind {
		FRIENDS("friend", "Friends", "Znajomi", "Add Friend", "Dodaj kolegę", "Friend username...", "Nick znajomego...", "Friend code (#MAG-XXXX)...", "Kod znajomego (#MAG-XXXX)..."),
		GROUPS("group", "Groups", "Grupy", "Create Group", "Stwórz grupę", "Group name...", "Nazwa grupy...", "Group description or goal...", "Opis lub cel grupy...");

		public final String kindKey;
		private final String enTitle;
		private final String plTitle;
		private final String enAddLabel;
		private final String plAddLabel;
		private final String enNameHint;
		private final String plNameHint;
		private final String enCodeHint;
		private final String plCodeHint;

		FilterKind(String kindKey, String enTitle, String plTitle, String enAddLabel, String plAddLabel,
				   String enNameHint, String plNameHint, String enCodeHint, String plCodeHint) {
			this.kindKey = kindKey;
			this.enTitle = enTitle;
			this.plTitle = plTitle;
			this.enAddLabel = enAddLabel;
			this.plAddLabel = plAddLabel;
			this.enNameHint = enNameHint;
			this.plNameHint = plNameHint;
			this.enCodeHint = enCodeHint;
			this.plCodeHint = plCodeHint;
		}

		public String title() {
			return MagneticI18n.tr(this.enTitle, this.plTitle);
		}

		public String addLabel() {
			return MagneticI18n.tr(this.enAddLabel, this.plAddLabel);
		}

		public String nameHint() {
			return MagneticI18n.tr(this.enNameHint, this.plNameHint);
		}

		public String codeHint() {
			return MagneticI18n.tr(this.enCodeHint, this.plCodeHint);
		}
	}

	private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("HH:mm", Locale.ROOT);

	private final List<ClickZone> clickZones = new ArrayList<>();
	private FilterKind filterKind = FilterKind.FRIENDS;
	private String selectedId = null;

	private final SingleLineTextField chatInput = new SingleLineTextField("", 160);
	private boolean chatFocused = false;

	private boolean showAddModal = false;
	private SingleLineTextField modalNameField = new SingleLineTextField("", 32);
	private SingleLineTextField modalCodeField = new SingleLineTextField("", 32);
	private int modalFocus = 0;

	private float listScrollY = 0.0F;
	private float listTargetScrollY = 0.0F;
	private float listMaxScroll = 0.0F;
	private float chatScrollY = 0.0F;
	private float chatTargetScrollY = 0.0F;
	private float chatMaxScroll = 0.0F;
	private float listBx, listBy, listBw, listBh;
	private float chatBx, chatBy, chatBw, chatBh;

	private long lastSyncPollMs = 0L;

	public void configure(FilterKind kind, boolean openAddModal) {
		this.filterKind = kind != null ? kind : FilterKind.FRIENDS;
		ensureValidSelection();
		if (openAddModal) {
			openCreateModal();
		} else {
			this.showAddModal = false;
		}
	}

	public void openCreateModal() {
		this.modalNameField = new SingleLineTextField("", 32);
		this.modalCodeField = new SingleLineTextField("", 32);
		this.modalFocus = 0;
		this.showAddModal = true;
		this.chatFocused = false;
		this.chatInput.setFocused(false);
	}

	@Override
	public void onOpen(MagneticTitleScreen parent) {
		SocialManager.load();
		this.chatFocused = false;
		this.chatInput.setFocused(false);
		this.listScrollY = 0.0F;
		this.listTargetScrollY = 0.0F;
		this.chatScrollY = 0.0F;
		this.chatTargetScrollY = 0.0F;
		ensureValidSelection();
	}

	@Override
	public void tick() {
		long now = System.currentTimeMillis();
		if (now - this.lastSyncPollMs >= 1000L) {
			this.lastSyncPollMs = now;
			if (SocialManager.reloadIfChanged()) {
				ensureValidSelection();
			}
		}
	}

	private List<SocialManager.SocialEntry> filteredEntries() {
		SocialManager.SocialData data = SocialManager.getCached();
		List<SocialManager.SocialEntry> out = new ArrayList<>();
		for (SocialManager.SocialEntry e : data.entries) {
			if (this.filterKind.kindKey.equalsIgnoreCase(e.kind)) {
				out.add(e);
			}
		}
		return out;
	}

	private void ensureValidSelection() {
		List<SocialManager.SocialEntry> list = filteredEntries();
		if (list.isEmpty()) {
			this.selectedId = null;
			return;
		}
		if (this.selectedId != null) {
			for (SocialManager.SocialEntry e : list) {
				if (this.selectedId.equals(e.id)) {
					return;
				}
			}
		}
		this.selectedId = list.get(0).id;
	}

	private SocialManager.SocialEntry getSelected() {
		ensureValidSelection();
		for (SocialManager.SocialEntry e : filteredEntries()) {
			if (e.id.equals(this.selectedId)) {
				return e;
			}
		}
		return null;
	}

	@Override
	public void render(GuiGraphicsExtractor graphics, float mouseX, float mouseY, float dtSeconds, float animStep,
					   float morphProgress, float panelX, float panelY, float panelW, float panelH, int accentColor) {
		this.clickZones.clear();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();

		SocialManager.SocialData data = SocialManager.getCached();
		List<SocialManager.SocialEntry> entries = filteredEntries();
		SocialManager.SocialEntry selected = getSelected();

		float leftW = Math.min(182.0F, Math.max(145.0F, panelW * 0.40F));
		float gap = 8.0F;
		float rightX = panelX + leftW + gap;
		float rightW = Math.max(200.0F, panelW - leftW - gap);

		this.listScrollY += (this.listTargetScrollY - this.listScrollY) * Math.min(1.0F, dtSeconds * 14.0F);
		this.chatScrollY += (this.chatTargetScrollY - this.chatScrollY) * Math.min(1.0F, dtSeconds * 14.0F);

		// ── Left Card: Friends / Groups List + Friend Code ──
		Render2D.drawFrostedGlassPanel(graphics, panelX, panelY, leftW, panelH, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		bold.drawString(graphics, this.filterKind.title(), panelX + 12.0F, panelY + 10.0F, 12.0F, MagneticTheme.TEXT_PRIMARY);

		float addBtnW = 24.0F;
		boolean hovAdd = !this.showAddModal && hit(mouseX, mouseY, panelX + leftW - addBtnW - 9.0F, panelY + 8.0F, addBtnW, 20.0F);
		Render2D.drawRoundedPanel(graphics, panelX + leftW - addBtnW - 9.0F, panelY + 8.0F, addBtnW, 20.0F, 6.0F,
			hovAdd ? MagneticTheme.withAlpha(accentColor, 220) : MagneticTheme.withAlpha(accentColor, 155), MagneticTheme.GLASS_BORDER_BRIGHT);
		MagneticTheme.drawPlusIcon(graphics, panelX + leftW - addBtnW * 0.5F - 9.0F, panelY + 18.0F, 8.0F,
			MagneticTheme.contrastTextOn(accentColor));
		this.clickZones.add(new ClickZone(panelX + leftW - addBtnW - 9.0F, panelY + 8.0F, addBtnW, 20.0F, this::openCreateModal));

		String myCode = computeMyFriendCode();
		regular.drawString(graphics, MagneticI18n.tr("Your code: ", "Twój kod: ") + myCode, panelX + 12.0F, panelY + 26.0F, 8.0F, accentColor);
		Render2D.drawRoundedRect(graphics, panelX + 12.0F, panelY + 38.0F, leftW - 24.0F, 1.0F, 0.5F, 0x16FFFFFF);

		this.listBx = panelX + 6.0F;
		this.listBy = panelY + 42.0F;
		this.listBw = leftW - 12.0F;
		this.listBh = panelH - 48.0F;

		Render2D.pushScissor(graphics, this.listBx, this.listBy, this.listBw, this.listBh);
		if (entries.isEmpty()) {
			regular.drawString(graphics, this.filterKind == FilterKind.FRIENDS
					? MagneticI18n.tr("No friends yet", "Brak znajomych")
					: MagneticI18n.tr("No groups yet", "Brak grup"),
				panelX + 12.0F, this.listBy + 12.0F, 9.0F, MagneticTheme.TEXT_SECONDARY);
			this.listMaxScroll = 0.0F;
		} else {
			float rowH = 42.0F;
			float rowGap = 5.0F;
			this.listMaxScroll = Math.max(0.0F, entries.size() * (rowH + rowGap) - this.listBh + 4.0F);
			this.listTargetScrollY = Mth.clamp(this.listTargetScrollY, 0.0F, this.listMaxScroll);

			for (int i = 0; i < entries.size(); i++) {
				SocialManager.SocialEntry e = entries.get(i);
				float ey = this.listBy - this.listScrollY + i * (rowH + rowGap);
				if (ey + rowH < this.listBy || ey > this.listBy + this.listBh) {
					continue;
				}
				boolean sel = selected != null && selected.id.equals(e.id);
				boolean inView = mouseY >= this.listBy && mouseY <= this.listBy + this.listBh;
				boolean hov = !this.showAddModal && inView && hit(mouseX, mouseY, panelX + 8.0F, ey, leftW - 16.0F, rowH);

				Render2D.drawRoundedPanel(graphics, panelX + 8.0F, ey, leftW - 16.0F, rowH, 7.0F,
					sel ? MagneticTheme.withAlpha(accentColor, 42) : (hov ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG),
					sel ? MagneticTheme.withAlpha(accentColor, 195) : (hov ? MagneticTheme.GLASS_BORDER_BRIGHT : MagneticTheme.GLASS_BORDER));

				int dotCol = e.online ? MagneticTheme.SUCCESS : MagneticTheme.TEXT_MUTED;
				Render2D.drawRoundedRect(graphics, panelX + 16.0F, ey + 15.0F, 7.0F, 7.0F, 3.5F, dotCol);
				bold.drawString(graphics, clip(bold, e.name, 9.5F, leftW - 42.0F), panelX + 28.0F, ey + 9.0F, 9.5F,
					sel ? accentColor : MagneticTheme.TEXT_PRIMARY);
				String sub = (e.online ? "Online" : "Offline") + (e.friend_code != null && !e.friend_code.isBlank() ? (" • " + e.friend_code) : "");
				regular.drawString(graphics, clip(regular, sub, 7.5F, leftW - 42.0F), panelX + 28.0F, ey + 23.0F, 7.5F, MagneticTheme.TEXT_SECONDARY);

				this.clickZones.add(new ClickZone(panelX + 8.0F, ey, leftW - 16.0F, rowH, () -> {
					this.selectedId = e.id;
					this.chatFocused = false;
		this.chatInput.setFocused(false);
					this.chatScrollY = 0.0F;
					this.chatTargetScrollY = 0.0F;
				}));
			}
		}
		Render2D.popScissor(graphics);

		// ── Right Card: Chat & Game Invite ──
		Render2D.drawFrostedGlassPanel(graphics, rightX, panelY, rightW, panelH, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		if (selected == null) {
			bold.drawString(graphics, MagneticI18n.tr("Select a person or group", "Wybierz osobę lub grupę"), rightX + 14.0F, panelY + 14.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Click '+' to add a friend or create a group.", "Kliknij '+' aby dodać znajomego lub utworzyć grupę."), rightX + 14.0F, panelY + 34.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);
		} else {
			bold.drawString(graphics, clip(bold, selected.name, 11.5F, rightW - 110.0F), rightX + 12.0F, panelY + 10.0F, 11.5F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, clip(regular, selected.status != null ? selected.status : (selected.online ? "Online" : "Offline"), 8.0F, rightW - 110.0F),
				rightX + 12.0F, panelY + 26.0F, 8.0F, selected.online ? MagneticTheme.SUCCESS : MagneticTheme.TEXT_SECONDARY);

			float invW = 86.0F;
			boolean hovInv = !this.showAddModal && hit(mouseX, mouseY, rightX + rightW - invW - 10.0F, panelY + 9.0F, invW, 24.0F);
			MagneticTheme.drawPillButton(graphics, bold, rightX + rightW - invW - 10.0F, panelY + 9.0F, invW, 24.0F,
				MagneticI18n.tr("Invite to Game", "Zaproś do gry"), 8.5F, false, hovInv, false, accentColor);
			this.clickZones.add(new ClickZone(rightX + rightW - invW - 10.0F, panelY + 9.0F, invW, 24.0F, () -> {
				sendChatOrInvite(MagneticI18n.tr("Join my game on Magnetic Client!", "Zapraszam do wspólnej gry w Magnetic Client!"), true);
			}));

			Render2D.drawRoundedRect(graphics, rightX + 12.0F, panelY + 38.0F, rightW - 24.0F, 1.0F, 0.5F, 0x16FFFFFF);

			// Messages list
			float inputH = 30.0F;
			this.chatBx = rightX + 8.0F;
			this.chatBy = panelY + 42.0F;
			this.chatBw = rightW - 16.0F;
			this.chatBh = panelH - 42.0F - inputH - 12.0F;

			List<SocialManager.SocialMessage> msgs = new ArrayList<>();
			for (SocialManager.SocialMessage m : data.messages) {
				if (selected.id.equals(m.target_id)) {
					msgs.add(m);
				}
			}

			Render2D.pushScissor(graphics, this.chatBx, this.chatBy, this.chatBw, this.chatBh);
			if (msgs.isEmpty()) {
				regular.drawString(graphics, MagneticI18n.tr("No messages yet. Say hello or send an invite!", "Brak wiadomości. Napisz coś lub wyślij zaproszenie!"),
					this.chatBx + 8.0F, this.chatBy + 12.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);
				this.chatMaxScroll = 0.0F;
			} else {
				float rowH = 34.0F;
				float rowGap = 5.0F;
				float contentH = msgs.size() * (rowH + rowGap);
				this.chatMaxScroll = Math.max(0.0F, contentH - this.chatBh + 4.0F);
				this.chatTargetScrollY = Mth.clamp(this.chatTargetScrollY, 0.0F, this.chatMaxScroll);

				for (int i = 0; i < msgs.size(); i++) {
					SocialManager.SocialMessage m = msgs.get(i);
					float my = this.chatBy - this.chatScrollY + i * (rowH + rowGap);
					if (my + rowH < this.chatBy || my > this.chatBy + this.chatBh) continue;
					boolean mine = "Ty".equalsIgnoreCase(m.sender) || "You".equalsIgnoreCase(m.sender) || getActiveUsername().equalsIgnoreCase(m.sender);
					int bg = m.is_invite ? MagneticTheme.withAlpha(accentColor, 42) : (mine ? 0x5527272A : 0x55141720);
					int bdr = m.is_invite ? MagneticTheme.withAlpha(accentColor, 175) : MagneticTheme.GLASS_BORDER;
					Render2D.drawRoundedPanel(graphics, this.chatBx + 4.0F, my, this.chatBw - 8.0F, rowH, 7.0F, bg, bdr);
					String head = (m.sender != null ? m.sender : MagneticI18n.tr("Player", "Gracz")) + (m.is_invite ? MagneticI18n.tr(" • INVITE", " • ZAPROSZENIE") : "");
					bold.drawString(graphics, head, this.chatBx + 12.0F, my + 6.0F, 8.0F,
						m.is_invite ? accentColor : MagneticTheme.TEXT_PRIMARY);
					String tStr = m.timestamp > 0 ? TIME_FMT.format(new Date(m.timestamp)) : "";
					if (!tStr.isEmpty()) {
						regular.drawString(graphics, tStr, this.chatBx + this.chatBw - 38.0F, my + 6.0F, 7.0F, MagneticTheme.TEXT_MUTED);
					}
					regular.drawString(graphics, clip(regular, m.text, 8.5F, this.chatBw - 28.0F),
						this.chatBx + 12.0F, my + 18.0F, 8.5F, MagneticTheme.TEXT_SECONDARY);
				}
			}
			Render2D.popScissor(graphics);

			// Chat input + Send button
			float iy = panelY + panelH - inputH - 8.0F;
			float sendW = 58.0F;
			float inpW = rightW - 20.0F - sendW - 6.0F;
			Render2D.drawRoundedPanel(graphics, rightX + 10.0F, iy, inpW, inputH, 7.0F, 0x8A09090B,
				this.chatFocused ? MagneticTheme.withAlpha(accentColor, 190) : MagneticTheme.GLASS_BORDER);
			this.chatInput.render(graphics, regular, rightX + 18.0F, iy + 9.0F, inpW - 16.0F, 9.0F,
				MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor, MagneticI18n.tr("Type a message...", "Napisz wiadomość..."), this.chatFocused);
			this.clickZones.add(new ClickZone(rightX + 10.0F, iy, inpW, inputH, () -> {
				this.chatFocused = true;
				this.chatInput.setFocused(true);
			}));

			boolean hovSend = !this.showAddModal && hit(mouseX, mouseY, rightX + 10.0F + inpW + 6.0F, iy, sendW, inputH);
			MagneticTheme.drawPillButton(graphics, bold, rightX + 10.0F + inpW + 6.0F, iy, sendW, inputH,
				MagneticI18n.tr("Send", "Wyślij"), 9.0F, false, hovSend, true, accentColor);
			this.clickZones.add(new ClickZone(rightX + 10.0F + inpW + 6.0F, iy, sendW, inputH, () -> {
				sendChatOrInvite(this.chatInput.getText(), false);
				this.chatInput.setText("");
			}));
		}

		if (this.showAddModal) {
			renderAddModal(graphics, regular, bold, mouseX, mouseY, panelX, panelY, panelW, panelH, accentColor);
		}
	}

	private void renderAddModal(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								float mouseX, float mouseY, float px, float py, float pw, float ph, int accentColor) {
		Render2D.drawRoundedRect(graphics, px, py, pw, ph, 10.0F, 0xAA040508);
		float mw = Math.min(286.0F, pw - 20.0F);
		float mh = 152.0F;
		float mx = px + (pw - mw) * 0.5F;
		float my = py + (ph - mh) * 0.5F;
		Render2D.drawFrostedGlassPanel(graphics, mx, my, mw, mh, 10.0F, 0xE00E1016, MagneticTheme.GLASS_BORDER_BRIGHT);
		bold.drawString(graphics, this.filterKind.addLabel(), mx + 14.0F, my + 12.0F, 11.5F, MagneticTheme.TEXT_PRIMARY);

		float fx = mx + 14.0F;
		float fw = mw - 28.0F;
		this.clickZones.clear();

		Render2D.drawRoundedPanel(graphics, fx, my + 38.0F, fw, 26.0F, 6.0F, 0xCC09090B,
			this.modalFocus == 0 ? MagneticTheme.withAlpha(accentColor, 185) : MagneticTheme.GLASS_BORDER);
		this.modalNameField.render(graphics, regular, fx + 8.0F, my + 45.0F, fw - 16.0F, 9.5F,
			MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor, this.filterKind.nameHint(), this.modalFocus == 0);
		this.clickZones.add(new ClickZone(fx, my + 38.0F, fw, 26.0F, () -> this.modalFocus = 0));

		Render2D.drawRoundedPanel(graphics, fx, my + 72.0F, fw, 26.0F, 6.0F, 0xCC09090B,
			this.modalFocus == 1 ? MagneticTheme.withAlpha(accentColor, 185) : MagneticTheme.GLASS_BORDER);
		this.modalCodeField.render(graphics, regular, fx + 8.0F, my + 79.0F, fw - 16.0F, 9.5F,
			MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accentColor, this.filterKind.codeHint(), this.modalFocus == 1);
		this.clickZones.add(new ClickZone(fx, my + 72.0F, fw, 26.0F, () -> this.modalFocus = 1));

		float bw = (fw - 8.0F) * 0.5F;
		float by = my + mh - 36.0F;
		boolean hovCancel = hit(mouseX, mouseY, fx, by, bw, 25.0F);
		boolean hovAdd = hit(mouseX, mouseY, fx + bw + 8.0F, by, bw, 25.0F);
		MagneticTheme.drawPillButton(graphics, regular, fx, by, bw, 25.0F, MagneticI18n.tr("Cancel", "Anuluj"), 9.5F, false, hovCancel, false, accentColor);
		MagneticTheme.drawPillButton(graphics, bold, fx + bw + 8.0F, by, bw, 25.0F, MagneticI18n.tr("Add", "Dodaj"), 9.5F, false, hovAdd, true, accentColor);

		this.clickZones.add(new ClickZone(fx, by, bw, 25.0F, () -> this.showAddModal = false));
		this.clickZones.add(new ClickZone(fx + bw + 8.0F, by, bw, 25.0F, this::confirmCreate));
	}

	private void confirmCreate() {
		String name = this.modalNameField.getText().trim();
		String extra = this.modalCodeField.getText().trim();
		if (name.isEmpty()) {
			return;
		}
		SocialManager.SocialEntry created = SocialManager.addFriendOrGroup(
			name,
			this.filterKind.kindKey,
			this.filterKind == FilterKind.FRIENDS ? extra : "",
			this.filterKind == FilterKind.GROUPS ? extra : ""
		);
		if (created != null) {
			this.selectedId = created.id;
		}
		this.showAddModal = false;
	}

	private void sendChatOrInvite(String text, boolean isInvite) {
		SocialManager.SocialEntry sel = getSelected();
		if (sel == null || text == null || text.isBlank()) {
			return;
		}
		SocialManager.sendMessage(sel.id, getActiveUsername(), text.trim(), isInvite);
		this.chatTargetScrollY = Float.MAX_VALUE;
	}

	private static String getActiveUsername() {
		Minecraft mc = Minecraft.getInstance();
		return (mc != null && mc.getUser() != null && mc.getUser().getName() != null) ? mc.getUser().getName() : MagneticI18n.tr("Player", "Gracz");
	}

	private static String computeMyFriendCode() {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.getUser() != null) {
			return LauncherBridge.computeFriendCode(mc.getUser().getName(), mc.getUser().getProfileId().toString());
		}
		return "#MAG-0000";
	}

	@Override
	public boolean mouseClicked(float vMouseX, float vMouseY, int button) {
		if (!MagneticTheme.isLeftClick(button)) {
			return false;
		}
		this.chatFocused = false;
		this.chatInput.setFocused(false);
		for (int i = this.clickZones.size() - 1; i >= 0; i--) {
			ClickZone cz = this.clickZones.get(i);
			if (hit(vMouseX, vMouseY, cz.x, cz.y, cz.w, cz.h)) {
				cz.action.run();
				return true;
			}
		}
		return this.showAddModal;
	}

	@Override
	public boolean mouseScrolled(float vMouseX, float vMouseY, double horizontal, double vertical) {
		if (this.showAddModal) return false;
		if (hit(vMouseX, vMouseY, this.listBx, this.listBy, this.listBw, this.listBh)) {
			this.listTargetScrollY = Mth.clamp(this.listTargetScrollY - (float) vertical * 22.0F, 0.0F, this.listMaxScroll);
			return true;
		}
		if (hit(vMouseX, vMouseY, this.chatBx, this.chatBy, this.chatBw, this.chatBh)) {
			this.chatTargetScrollY = Mth.clamp(this.chatTargetScrollY - (float) vertical * 22.0F, 0.0F, this.chatMaxScroll);
			return true;
		}
		return false;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (this.showAddModal) {
			return (this.modalFocus == 0 ? this.modalNameField : this.modalCodeField).charTyped(event);
		}
		if (this.chatFocused) {
			return this.chatInput.charTyped(event);
		}
		return false;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (this.showAddModal) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.showAddModal = false;
				return true;
			}
			if (event.key() == InputConstants.KEY_TAB) {
				this.modalFocus = this.modalFocus == 0 ? 1 : 0;
				return true;
			}
			if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
				confirmCreate();
				return true;
			}
			return (this.modalFocus == 0 ? this.modalNameField : this.modalCodeField).keyPressed(event);
		}
		if (this.chatFocused) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				this.chatFocused = false;
		this.chatInput.setFocused(false);
				return true;
			}
			if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
				sendChatOrInvite(this.chatInput.getText(), false);
				this.chatInput.setText("");
				return true;
			}
			return this.chatInput.keyPressed(event);
		}
		return false;
	}

	@Override
	public boolean hasActiveModal() {
		return this.showAddModal || this.chatFocused;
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
