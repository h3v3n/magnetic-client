package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.render.MotionEngine;
import com.example.client.render.PanoramaManager;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticCustomInputScreen;
import com.example.client.ui.MagneticI18n;
import com.example.client.ui.MagneticTheme;
import com.example.client.ui.SingleLineTextField;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Replaces vanilla CreateWorldScreen UI with a Liquid Glass screen matching SingleplayerOverlay,
 * bound directly to Mojang's native WorldCreationUiState and world creation pipeline.
 */
@Mixin(value = CreateWorldScreen.class, priority = 1100)
public abstract class CreateWorldScreenMixin extends Screen implements MagneticCustomInputScreen {
	@Shadow
	@Final
	private WorldCreationUiState uiState;

	@Shadow
	protected abstract void onCreate();

	@Shadow
	public abstract void popScreen();

	@Unique
	private record CwClickZone(float x, float y, float w, float h, Runnable action) {}

	@Unique
	private final List<CwClickZone> magnetic$zones = new ArrayList<>();
	@Unique
	private final SingleLineTextField magnetic$nameField = new SingleLineTextField("New World", 32);
	@Unique
	private final SingleLineTextField magnetic$seedField = new SingleLineTextField("", 48);
	@Unique
	private boolean magnetic$nameFocused = false;
	@Unique
	private boolean magnetic$seedFocused = false;
	@Unique
	private int magnetic$activeTab = 0; // 0=Gra, 1=Świat
	@Unique
	private final MotionEngine.TimedValue magnetic$openAnim = new MotionEngine.TimedValue(0.0F);
	@Unique
	private boolean magnetic$fieldsSynced = false;

	protected CreateWorldScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "init", at = @At("HEAD"), cancellable = true)
	private void magnetic$skipVanillaInit(CallbackInfo ci) {
		this.magnetic$openAnim.snap(0.0F);
		this.magnetic$openAnim.setTarget(1.0F);
		if (!this.magnetic$fieldsSynced && this.uiState != null) {
			this.magnetic$fieldsSynced = true;
			String initialName = this.uiState.getName();
			if (initialName != null && !initialName.isBlank()) {
				this.magnetic$nameField.setText(initialName);
			} else {
				this.magnetic$nameField.setText(MagneticI18n.tr("New World", "Nowy świat"));
			}
			String initialSeed = this.uiState.getSeed();
			if (initialSeed != null) {
				this.magnetic$seedField.setText(initialSeed);
			}
		}
		ci.cancel();
	}

	@Inject(method = "repositionElements", at = @At("HEAD"), cancellable = true)
	private void magnetic$skipReposition(CallbackInfo ci) {
		ci.cancel();
	}

	@Inject(method = "extractMenuBackground", at = @At("HEAD"), cancellable = true)
	private void magnetic$skipMenuBg(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		ci.cancel();
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void magnetic$renderLiquidGlassCreateWorld(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
		this.magnetic$zones.clear();
		MotionEngine.beginFrame();
		LauncherBridge.BridgeState bridge = LauncherBridge.load();
		PanoramaManager.getInstance().renderPanorama(graphics, this.width, this.height, "winter_village");
		Render2D.drawRoundedRect(graphics, 0.0F, 0.0F, this.width, this.height, 0.0F, 0x6A06070B);

		int accent = MagneticTheme.resolveAccentColor(bridge);
		float ease = this.magnetic$openAnim.get();
		float slideY = (1.0F - ease) * 14.0F;

		float panelW = Math.min(720.0F, this.width - 36.0F);
		float panelH = Math.min(430.0F, this.height - 48.0F);
		float panelX = (this.width - panelW) * 0.5F;
		float panelY = (this.height - panelH) * 0.5F + slideY;

		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();

		float gap = 8.0F;
		float hdrH = 48.0F;
		float railW = Math.min(116.0F, panelW * 0.23F);
		float bodyY = panelY + hdrH + gap;
		float bodyH = Math.max(140.0F, panelH - hdrH - gap);
		float mainX = panelX + railW + gap;
		float mainW = panelW - railW - gap;

		// Top Header Card 1: Black Hole + Title
		float h1W = Math.max(180.0F, panelW * 0.58F - gap * 0.5F);
		float h2X = panelX + h1W + gap;
		float h2W = panelW - h1W - gap;
		Render2D.drawFrostedGlassPanel(graphics, panelX, panelY, h1W, hdrH, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);
		Render2D.drawFrostedGlassPanel(graphics, h2X, panelY, h2W, hdrH, 10.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);

		Render2D.drawBlackHoleLogo(graphics, panelX + 24.0F, panelY + hdrH * 0.5F, 11.0F, accent, 1.0F);
		bold.drawString(graphics, MagneticI18n.tr("Create New World", "Tworzenie nowego świata"), panelX + 44.0F, panelY + 11.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, MagneticI18n.tr("Singleplayer • World Generation Setup", "Singleplayer • Konfiguracja generowania"), panelX + 44.0F, panelY + 27.0F, 7.6F, MagneticTheme.TEXT_SECONDARY);

		String targetDir = this.uiState != null ? this.uiState.getTargetFolder() : MagneticI18n.tr("New World", "Nowy świat");
		regular.drawString(graphics, MagneticI18n.tr("Save Folder:", "Folder zapisu:"), h2X + 12.0F, panelY + 11.0F, 7.2F, MagneticTheme.TEXT_MUTED);
		bold.drawString(graphics, cwClip(bold, targetDir, 8.8F, h2W - 24.0F), h2X + 12.0F, panelY + 24.0F, 8.8F, accent);

		// Left Rail: Primary Create / Cancel + Tab selectors
		float btnH = 30.0F;
		boolean hovCreate = cwHit(mouseX, mouseY, panelX, bodyY, railW, btnH);
		MagneticTheme.drawPillButton(graphics, bold, panelX, bodyY, railW, btnH, MagneticI18n.tr("Create World", "Stwórz świat"), 8.8F, false, hovCreate, true, accent);
		this.magnetic$zones.add(new CwClickZone(panelX, bodyY, railW, btnH, this::onCreate));

		float cancelY = bodyY + btnH + 6.0F;
		boolean hovCancel = cwHit(mouseX, mouseY, panelX, cancelY, railW, btnH);
		MagneticTheme.drawPillButton(graphics, regular, panelX, cancelY, railW, btnH, MagneticI18n.tr("Cancel", "Anuluj"), 8.5F, false, hovCancel, false, accent);
		this.magnetic$zones.add(new CwClickZone(panelX, cancelY, railW, btnH, this::popScreen));

		float tabsY = cancelY + btnH + 14.0F;
		String[] tabNames = {
			MagneticI18n.tr("Game Settings", "Ustawienia gry"),
			MagneticI18n.tr("World & Seed", "Świat i Ziarno")
		};
		for (int i = 0; i < tabNames.length; i++) {
			float ty = tabsY + i * 32.0F;
			boolean act = this.magnetic$activeTab == i;
			boolean hovTab = cwHit(mouseX, mouseY, panelX, ty, railW, 26.0F);
			MagneticTheme.drawPillButton(graphics, act ? bold : regular, panelX, ty, railW, 26.0F,
				tabNames[i], 8.0F, act, hovTab, false, accent);
			final int tIdx = i;
			this.magnetic$zones.add(new CwClickZone(panelX, ty, railW, 26.0F, () -> {
				this.magnetic$activeTab = tIdx;
				this.magnetic$nameFocused = false;
				this.magnetic$seedFocused = false;
			}));
		}

		// Main 14px Frosted Glass Content Card
		Render2D.drawFrostedGlassPanel(graphics, mainX, bodyY, mainW, bodyH, 14.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER);

		float cx = mainX + 16.0F;
		float cw = mainW - 32.0F;
		float cy = bodyY + 16.0F;

		if (this.magnetic$activeTab == 0) {
			// 1. World Name Field
			bold.drawString(graphics, MagneticI18n.tr("World Name", "Nazwa świata"), cx, cy, 8.8F, MagneticTheme.TEXT_PRIMARY);
			cy += 15.0F;
			Render2D.drawRoundedPanel(graphics, cx, cy, cw, 28.0F, 7.0F, 0x8A0E0E14,
				this.magnetic$nameFocused ? MagneticTheme.withAlpha(accent, 195) : MagneticTheme.GLASS_BORDER);
			this.magnetic$nameField.render(graphics, regular, cx + 10.0F, cy + 9.0F, cw - 20.0F, 8.8F,
				MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, MagneticI18n.tr("Enter world name...", "Wpisz nazwę świata..."), this.magnetic$nameFocused);
			this.magnetic$zones.add(new CwClickZone(cx, cy, cw, 28.0F, () -> {
				this.magnetic$nameFocused = true;
				this.magnetic$nameField.setFocused(true);
				this.magnetic$seedFocused = false;
				this.magnetic$seedField.setFocused(false);
			}));
			cy += 38.0F;

			// 2. Game Mode pills (Survival / Hardcore / Creative)
			bold.drawString(graphics, MagneticI18n.tr("Game Mode", "Tryb gry"), cx, cy, 8.8F, MagneticTheme.TEXT_PRIMARY);
			cy += 15.0F;
			WorldCreationUiState.SelectedGameMode[] modes = {
				WorldCreationUiState.SelectedGameMode.SURVIVAL,
				WorldCreationUiState.SelectedGameMode.HARDCORE,
				WorldCreationUiState.SelectedGameMode.CREATIVE
			};
			String[] modeLabels = {
				MagneticI18n.tr("Survival", "Przetrwanie"),
				"Hardcore",
				MagneticI18n.tr("Creative", "Kreatywny")
			};
			float modeW = (cw - 12.0F) / 3.0F;
			for (int i = 0; i < 3; i++) {
				float mx = cx + i * (modeW + 6.0F);
				boolean act = this.uiState.getGameMode() == modes[i];
				boolean hov = cwHit(mouseX, mouseY, mx, cy, modeW, 28.0F);
				MagneticTheme.drawPillButton(graphics, act ? bold : regular, mx, cy, modeW, 28.0F, modeLabels[i], 8.4F, act, hov, false, accent);
				final WorldCreationUiState.SelectedGameMode m = modes[i];
				this.magnetic$zones.add(new CwClickZone(mx, cy, modeW, 28.0F, () -> this.uiState.setGameMode(m)));
			}
			cy += 38.0F;

			// 3. Difficulty pills
			bold.drawString(graphics, MagneticI18n.tr("Difficulty", "Poziom trudności"), cx, cy, 8.8F, MagneticTheme.TEXT_PRIMARY);
			cy += 15.0F;
			Difficulty[] diffs = {Difficulty.PEACEFUL, Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD};
			String[] diffLabels = {
				MagneticI18n.tr("Peaceful", "Pokojowy"),
				MagneticI18n.tr("Easy", "Łatwy"),
				MagneticI18n.tr("Normal", "Normalny"),
				MagneticI18n.tr("Hard", "Trudny")
			};
			float diffW = (cw - 18.0F) / 4.0F;
			for (int i = 0; i < 4; i++) {
				float dx = cx + i * (diffW + 6.0F);
				boolean act = this.uiState.getDifficulty() == diffs[i];
				boolean hov = cwHit(mouseX, mouseY, dx, cy, diffW, 28.0F);
				MagneticTheme.drawPillButton(graphics, act ? bold : regular, dx, cy, diffW, 28.0F, diffLabels[i], 8.2F, act, hov, false, accent);
				final Difficulty d = diffs[i];
				this.magnetic$zones.add(new CwClickZone(dx, cy, diffW, 28.0F, () -> this.uiState.setDifficulty(d)));
			}
			cy += 40.0F;

			// 4. Allow Commands toggle
			boolean cmds = this.uiState.isAllowCommands();
			boolean hovCmd = cwHit(mouseX, mouseY, cx, cy, cw, 38.0F);
			Render2D.drawRoundedPanel(graphics, cx, cy, cw, 38.0F, 8.0F,
				hovCmd ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG, MagneticTheme.GLASS_BORDER);
			bold.drawString(graphics, MagneticI18n.tr("Allow Commands", "Zezwalaj na komendy"), cx + 12.0F, cy + 8.0F, 8.8F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Enables commands like /gamemode, /tp, /time", "Włącza komendy typu /gamemode, /tp, /time"), cx + 12.0F, cy + 22.0F, 7.2F, MagneticTheme.TEXT_SECONDARY);
			MagneticTheme.drawToggleSwitch(graphics, cx + cw - 46.0F, cy + 10.0F, 34.0F, 18.0F, cmds ? 1.0F : 0.0F, 1.0F, hovCmd, accent);
			this.magnetic$zones.add(new CwClickZone(cx, cy, cw, 38.0F, () -> this.uiState.setAllowCommands(!this.uiState.isAllowCommands())));
		} else {
			// Tab 1: Seed, World Type, Structures, Bonus Chest
			bold.drawString(graphics, MagneticI18n.tr("World Seed", "Ziarno generowania (Seed)"), cx, cy, 8.8F, MagneticTheme.TEXT_PRIMARY);
			cy += 15.0F;
			Render2D.drawRoundedPanel(graphics, cx, cy, cw, 28.0F, 7.0F, 0x8A0E0E14,
				this.magnetic$seedFocused ? MagneticTheme.withAlpha(accent, 195) : MagneticTheme.GLASS_BORDER);
			this.magnetic$seedField.render(graphics, regular, cx + 10.0F, cy + 9.0F, cw - 20.0F, 8.8F,
				MagneticTheme.TEXT_PRIMARY, MagneticTheme.TEXT_MUTED, accent, MagneticI18n.tr("Leave empty for random seed...", "Pozostaw puste dla losowego ziarna..."), this.magnetic$seedFocused);
			this.magnetic$zones.add(new CwClickZone(cx, cy, cw, 28.0F, () -> {
				this.magnetic$seedFocused = true;
				this.magnetic$seedField.setFocused(true);
				this.magnetic$nameFocused = false;
				this.magnetic$nameField.setFocused(false);
			}));
			cy += 40.0F;

			// World Type selector
			List<WorldCreationUiState.WorldTypeEntry> types = this.uiState.getNormalPresetList();
			WorldCreationUiState.WorldTypeEntry curType = this.uiState.getWorldType();
			String typeLabel = curType != null ? curType.describePreset().getString() : MagneticI18n.tr("Default", "Domyślny");
			boolean hovType = cwHit(mouseX, mouseY, cx, cy, cw, 40.0F);
			Render2D.drawRoundedPanel(graphics, cx, cy, cw, 40.0F, 8.0F,
				hovType ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG, MagneticTheme.GLASS_BORDER);
			bold.drawString(graphics, MagneticI18n.tr("World Type", "Typ świata"), cx + 12.0F, cy + 8.0F, 8.8F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Click to cycle generator preset", "Kliknij, aby zmienić preset generatora"), cx + 12.0F, cy + 22.0F, 7.2F, MagneticTheme.TEXT_SECONDARY);
			float tw = Math.max(100.0F, bold.getWidth(typeLabel, 8.2F) + 20.0F);
			MagneticTheme.drawPillButton(graphics, bold, cx + cw - tw - 10.0F, cy + 7.0F, tw, 26.0F, typeLabel, 8.2F, false, hovType, false, accent);
			this.magnetic$zones.add(new CwClickZone(cx, cy, cw, 40.0F, () -> {
				if (!types.isEmpty()) {
					int idx = types.indexOf(curType);
					this.uiState.setWorldType(types.get((idx + 1) % types.size()));
				}
			}));
			cy += 48.0F;

			// Generate structures
			boolean structs = this.uiState.isGenerateStructures();
			boolean hovSt = cwHit(mouseX, mouseY, cx, cy, cw, 38.0F);
			Render2D.drawRoundedPanel(graphics, cx, cy, cw, 38.0F, 8.0F,
				hovSt ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG, MagneticTheme.GLASS_BORDER);
			bold.drawString(graphics, MagneticI18n.tr("Generate Structures", "Generuj budowle"), cx + 12.0F, cy + 8.0F, 8.8F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Villages, dungeons, strongholds, and temples", "Wioski, lochy, fortece i świątynie"), cx + 12.0F, cy + 22.0F, 7.2F, MagneticTheme.TEXT_SECONDARY);
			MagneticTheme.drawToggleSwitch(graphics, cx + cw - 46.0F, cy + 10.0F, 34.0F, 18.0F, structs ? 1.0F : 0.0F, 1.0F, hovSt, accent);
			this.magnetic$zones.add(new CwClickZone(cx, cy, cw, 38.0F, () -> this.uiState.setGenerateStructures(!this.uiState.isGenerateStructures())));
			cy += 46.0F;

			// Bonus chest
			boolean chest = this.uiState.isBonusChest();
			boolean hovCh = cwHit(mouseX, mouseY, cx, cy, cw, 38.0F);
			Render2D.drawRoundedPanel(graphics, cx, cy, cw, 38.0F, 8.0F,
				hovCh ? MagneticTheme.ITEM_BG_HOVER : MagneticTheme.ITEM_BG, MagneticTheme.GLASS_BORDER);
			bold.drawString(graphics, MagneticI18n.tr("Bonus Chest", "Skrzynia bonusowa"), cx + 12.0F, cy + 8.0F, 8.8F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, MagneticI18n.tr("Starter chest with basic supplies", "Startowa skrzynia z podstawowymi zasobami"), cx + 12.0F, cy + 22.0F, 7.2F, MagneticTheme.TEXT_SECONDARY);
			MagneticTheme.drawToggleSwitch(graphics, cx + cw - 46.0F, cy + 10.0F, 34.0F, 18.0F, chest ? 1.0F : 0.0F, 1.0F, hovCh, accent);
			this.magnetic$zones.add(new CwClickZone(cx, cy, cw, 38.0F, () -> this.uiState.setBonusChest(!this.uiState.isBonusChest())));
		}

		ci.cancel();
	}

	@Override
	public boolean magnetic$mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (!MagneticTheme.isLeftClick(event.button())) {
			return false;
		}
		this.magnetic$nameFocused = false;
		this.magnetic$nameField.setFocused(false);
		this.magnetic$seedFocused = false;
		this.magnetic$seedField.setFocused(false);

		float mx = (float) event.x();
		float my = (float) event.y();
		for (int i = this.magnetic$zones.size() - 1; i >= 0; i--) {
			CwClickZone z = this.magnetic$zones.get(i);
			if (cwHit(mx, my, z.x, z.y, z.w, z.h)) {
				z.action.run();
				return true;
			}
		}
		return true;
	}

	@Override
	public boolean magnetic$charTyped(CharacterEvent event) {
		if (this.magnetic$nameFocused) {
			boolean res = this.magnetic$nameField.charTyped(event);
			this.uiState.setName(this.magnetic$nameField.getText());
			return res;
		}
		if (this.magnetic$seedFocused) {
			boolean res = this.magnetic$seedField.charTyped(event);
			this.uiState.setSeed(this.magnetic$seedField.getText());
			return res;
		}
		return false;
	}

	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
	private void magnetic$handleKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (event.key() == InputConstants.KEY_ESCAPE) {
			this.popScreen();
			cir.setReturnValue(true);
			return;
		}
		if (this.magnetic$nameFocused) {
			if (event.isConfirmation()) {
				this.magnetic$nameFocused = false;
				this.magnetic$nameField.setFocused(false);
				cir.setReturnValue(true);
				return;
			}
			boolean handled = this.magnetic$nameField.keyPressed(event);
			this.uiState.setName(this.magnetic$nameField.getText());
			cir.setReturnValue(handled);
			return;
		}
		if (this.magnetic$seedFocused) {
			if (event.isConfirmation()) {
				this.magnetic$seedFocused = false;
				this.magnetic$seedField.setFocused(false);
				cir.setReturnValue(true);
				return;
			}
			boolean handled = this.magnetic$seedField.keyPressed(event);
			this.uiState.setSeed(this.magnetic$seedField.getText());
			cir.setReturnValue(handled);
			return;
		}
		if (event.isConfirmation()) {
			this.onCreate();
			cir.setReturnValue(true);
			return;
		}
		cir.setReturnValue(false);
	}

	private static boolean cwHit(float mx, float my, float x, float y, float w, float h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	private static String cwClip(SmoothFontRenderer font, String s, float scale, float maxW) {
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
