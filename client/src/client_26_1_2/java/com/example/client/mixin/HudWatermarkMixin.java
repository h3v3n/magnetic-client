package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.hud.ModernHotbarRenderer;
import com.example.client.modules.hud.HudWidgetRenderer;
import com.example.client.modules.hud.ScoreboardAndBossHud;
import com.example.client.modules.pvp.CrosshairRenderer;
import com.example.client.modules.qol.ChatTweaksController;
import com.example.client.render.MagneticBlurRenderer;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.contextualbar.ContextualBarRenderer;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.Objective;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Obsidian Minimalist HUD renderer (priority 1100):
 * - Modern blurred/translucent Hotbar with 180 ms Hyprland sliding slot indicator
 * - Custom Crosshair, Custom Scoreboard, Overlays (pumpkin / powder snow hide),
 * - All 24+ Magnetic HUD widgets + Obsidian watermark
 */
@Mixin(value = Gui.class, priority = 1100)
public abstract class HudWatermarkMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	protected abstract Player getCameraPlayer();

	@Shadow
	protected abstract void extractSlot(GuiGraphicsExtractor graphics, int x, int y, DeltaTracker deltaTracker, Player player, ItemStack itemStack, int seed);

	@Shadow
	protected abstract void extractTextureOverlay(GuiGraphicsExtractor graphics, Identifier texture, float alpha);

	@Unique
	private MotionEngine.TimedValue magnetic$hpAnim;
	@Unique
	private MotionEngine.TimedValue magnetic$absAnim;
	@Unique
	private MotionEngine.TimedValue magnetic$armorAnim;
	@Unique
	private MotionEngine.TimedValue magnetic$foodAnim;
	@Unique
	private MotionEngine.TimedValue magnetic$airAnim;
	@Unique
	private MotionEngine.TimedValue magnetic$xpAnim;

	@Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
	private void magnetic$customCrosshair(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		if (CrosshairRenderer.render(this.minecraft, graphics)) {
			ci.cancel();
		}
	}

	@Inject(method = "displayScoreboardSidebar", at = @At("HEAD"), cancellable = true)
	private void magnetic$customScoreboard(GuiGraphicsExtractor graphics, Objective objective, CallbackInfo ci) {
		int accent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());
		if (ScoreboardAndBossHud.renderScoreboard(this.minecraft, graphics, objective, accent)) {
			ci.cancel();
		}
	}

	@Redirect(
		method = "extractCameraOverlays",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;extractTextureOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/resources/Identifier;F)V")
	)
	private void magnetic$filterCameraOverlays(Gui instance, GuiGraphicsExtractor graphics, Identifier texture, float alpha) {
		if (MagneticModules.isEnabled(MagneticModules.ModuleId.OVERLAYS) && texture != null) {
			String p = texture.getPath();
			if (p.contains("pumpkin") && MagneticModules.config().overlayHidePumpkin) {
				return;
			}
			if (p.contains("powder_snow") && MagneticModules.config().overlayHidePowderSnow) {
				return;
			}
		}
		this.extractTextureOverlay(graphics, texture, alpha);
	}

	@Inject(method = "extractItemHotbar", at = @At("HEAD"), cancellable = true)
	private void magnetic$renderModernHotbar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		if (!MagneticModules.isModernHotbarEnabled()) {
			return;
		}
		Player player = this.getCameraPlayer();
		if (player == null) {
			return;
		}

		MotionEngine.beginFrame();
		Render2D.warmup();
		SmoothFontRenderer.warmup();

		int accent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());
		boolean useBlur = ModernHotbarRenderer.blurAvailable(MagneticBlurRenderer.getInstance().getBlurTextureView(false) != null);
		ModernHotbarRenderer.render(this.minecraft, graphics, player, accent, useBlur,
			(x, y, stack, seed) -> this.extractSlot(graphics, x, y, deltaTracker, player, stack, seed));

		ci.cancel();
	}

	@Inject(method = "extractPlayerHealth", at = @At("HEAD"), cancellable = true)
	private void magnetic$renderModernVitals(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (!MagneticModules.isModernHotbarEnabled()) {
			return;
		}
		Player player = this.getCameraPlayer();
		if (player == null) {
			return;
		}

		int center = graphics.guiWidth() / 2;
		int screenH = graphics.guiHeight();
		float baseY = screenH - 44.0F;
		float barW = 86.0F;
		float leftX = center - 93.0F;
		float rightX = center + 7.0F;

		float maxHp = Math.max(1.0F, player.getMaxHealth());
		float hpFrac = Mth.clamp(player.getHealth() / maxHp, 0.0F, 1.0F);
		float absFrac = Mth.clamp(player.getAbsorptionAmount() / 20.0F, 0.0F, 1.0F);
		float armorFrac = Mth.clamp(player.getArmorValue() / 20.0F, 0.0F, 1.0F);
		float foodFrac = Mth.clamp(player.getFoodData().getFoodLevel() / 20.0F, 0.0F, 1.0F);
		int maxAir = Math.max(1, player.getMaxAirSupply());
		float airFrac = Mth.clamp((float) player.getAirSupply() / maxAir, 0.0F, 1.0F);

		if (this.magnetic$hpAnim == null) this.magnetic$hpAnim = new MotionEngine.TimedValue(hpFrac);
		else this.magnetic$hpAnim.setTarget(hpFrac);
		if (this.magnetic$absAnim == null) this.magnetic$absAnim = new MotionEngine.TimedValue(absFrac);
		else this.magnetic$absAnim.setTarget(absFrac);
		if (this.magnetic$armorAnim == null) this.magnetic$armorAnim = new MotionEngine.TimedValue(armorFrac);
		else this.magnetic$armorAnim.setTarget(armorFrac);
		if (this.magnetic$foodAnim == null) this.magnetic$foodAnim = new MotionEngine.TimedValue(foodFrac);
		else this.magnetic$foodAnim.setTarget(foodFrac);
		if (this.magnetic$airAnim == null) this.magnetic$airAnim = new MotionEngine.TimedValue(airFrac);
		else this.magnetic$airAnim.setTarget(airFrac);

		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		Render2D.drawRoundedPanel(graphics, leftX, baseY, barW, 8.0F, 4.0F, 0xB809090D, 0x1AFFFFFF);
		float hpFillW = (barW - 2.0F) * this.magnetic$hpAnim.get();
		if (hpFillW > 0.5F) {
			Render2D.drawRoundedRect(graphics, leftX + 1.0F, baseY + 1.0F, Math.max(4.0F, hpFillW), 6.0F, 3.0F, 0xFFE11D48);
		}
		if (this.magnetic$absAnim.get() > 0.01F) {
			float abW = (barW - 2.0F) * this.magnetic$absAnim.get();
			Render2D.drawRoundedRect(graphics, leftX + 1.0F, baseY + 1.0F, Math.max(3.0F, abW), 2.5F, 1.25F, 0xFFFACC15);
		}
		bold.drawString(graphics, String.valueOf(Math.round(player.getHealth() + player.getAbsorptionAmount())),
			leftX + 2.0F, baseY - 8.5F, 7.0F, 0xFFFCA5A5);

		if (player.getArmorValue() > 0) {
			float ay = baseY - 17.0F;
			Render2D.drawRoundedPanel(graphics, leftX, ay, barW, 5.0F, 2.5F, 0xB009090D, 0x18FFFFFF);
			float arFill = (barW - 2.0F) * this.magnetic$armorAnim.get();
			if (arFill > 0.5F) {
				Render2D.drawRoundedRect(graphics, leftX + 1.0F, ay + 1.0F, Math.max(2.5F, arFill), 3.0F, 1.5F, 0xFF94A3B8);
			}
		}

		Render2D.drawRoundedPanel(graphics, rightX, baseY, barW, 8.0F, 4.0F, 0xB809090D, 0x1AFFFFFF);
		float foodFillW = (barW - 2.0F) * this.magnetic$foodAnim.get();
		if (foodFillW > 0.5F) {
			Render2D.drawRoundedRect(graphics, rightX + 1.0F + (barW - 2.0F - foodFillW), baseY + 1.0F,
				Math.max(4.0F, foodFillW), 6.0F, 3.0F, 0xFFEA580C);
		}
		String foodTxt = player.getFoodData().getFoodLevel() + "/20";
		float ftw = bold.getWidth(foodTxt, 7.0F);
		bold.drawString(graphics, foodTxt, rightX + barW - ftw - 2.0F, baseY - 8.5F, 7.0F, 0xFFFDBA74);

		if (player.getAirSupply() < maxAir) {
			float oy = baseY - 17.0F;
			Render2D.drawRoundedPanel(graphics, rightX, oy, barW, 5.0F, 2.5F, 0xB009090D, 0x1AFFFFFF);
			float airFill = (barW - 2.0F) * this.magnetic$airAnim.get();
			if (airFill > 0.5F) {
				Render2D.drawRoundedRect(graphics, rightX + 1.0F + (barW - 2.0F - airFill), oy + 1.0F,
					Math.max(2.5F, airFill), 3.0F, 1.5F, 0xFF38BDF8);
			}
		}

		ci.cancel();
	}

	private static Class<?> magnetic$xpBarClass;
	private static Class<?> magnetic$nonXpBarClass;

	private static boolean magnetic$isXpBar(ContextualBarRenderer bar) {
		Class<?> cls = bar.getClass();
		if (cls == magnetic$xpBarClass) return true;
		if (cls == magnetic$nonXpBarClass) return false;
		if (cls.getSimpleName().contains("Experience")) {
			magnetic$xpBarClass = cls;
			return true;
		}
		magnetic$nonXpBarClass = cls;
		return false;
	}

	@Redirect(
		method = "extractHotbarAndDecorations",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V")
	)
	private void magnetic$modernXpBackground(ContextualBarRenderer bar, GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		if (MagneticModules.isModernHotbarEnabled() && magnetic$isXpBar(bar)) {
			Player player = this.getCameraPlayer();
			if (player != null) {
				float prog = Mth.clamp(player.experienceProgress, 0.0F, 1.0F);
				if (this.magnetic$xpAnim == null) this.magnetic$xpAnim = new MotionEngine.TimedValue(prog);
				else this.magnetic$xpAnim.setTarget(prog);

				int accent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());
				int center = graphics.guiWidth() / 2;
				float barX = center - 92.0F;
				float barY = graphics.guiHeight() - 34.0F;
				float barW = 184.0F;
				Render2D.drawRoundedPanel(graphics, barX, barY, barW, 4.0F, 2.0F, 0xB009090D, 0x16FFFFFF);
				float fillW = (barW - 2.0F) * this.magnetic$xpAnim.get();
				if (fillW > 0.5F) {
					Render2D.drawRoundedRect(graphics, barX + 1.0F, barY + 1.0F, Math.max(2.0F, fillW), 2.0F, 1.0F,
						accent == 0xFFF4F4F5 ? 0xFF4ADE80 : accent);
				}
				if (player.experienceLevel > 0) {
					SmoothFontRenderer bold = SmoothFontRenderer.bold();
					String lvl = String.valueOf(player.experienceLevel);
					float lw = bold.getWidth(lvl, 8.0F);
					bold.drawString(graphics, lvl, center - lw * 0.5F, barY - 9.0F, 8.0F, 0xFF86EFAC);
				}
			}
			return;
		}
		bar.extractBackground(graphics, deltaTracker);
	}

	@Redirect(
		method = "extractHotbarAndDecorations",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V")
	)
	private void magnetic$modernXpRender(ContextualBarRenderer bar, GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		if (MagneticModules.isModernHotbarEnabled() && magnetic$isXpBar(bar)) {
			return;
		}
		bar.extractRenderState(graphics, deltaTracker);
	}

	@Redirect(
		method = "extractHotbarAndDecorations",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;extractExperienceLevel(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;I)V")
	)
	private void magnetic$modernXpLevel(GuiGraphicsExtractor graphics, Font font, int level) {
		if (MagneticModules.isModernHotbarEnabled()) {
			return;
		}
		ContextualBarRenderer.extractExperienceLevel(graphics, font, level);
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void magnetic$profileHudBegin(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		com.example.client.render.MagneticProfiler.begin(com.example.client.render.MagneticProfiler.Section.HUD);
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void magnetic$renderHudWatermark(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		boolean drawn;
		try {
			drawn = this.magnetic$renderHudWatermarkBody(graphics);
		} finally {
			com.example.client.render.MagneticProfiler.end(com.example.client.render.MagneticProfiler.Section.HUD);
		}
		if (drawn) {
			com.example.client.render.MagneticProfiler.renderOverlay(this.minecraft, graphics);
		}
	}

	private boolean magnetic$renderHudWatermarkBody(GuiGraphicsExtractor graphics) {
		if (this.minecraft == null || this.minecraft.options.hideGui || this.minecraft.level == null) {
			return false;
		}
		if (this.minecraft.screen instanceof LevelLoadingScreen || this.minecraft.debugEntries.isOverlayVisible()) {
			return false;
		}

		MotionEngine.beginFrame();
		Render2D.warmup();
		SmoothFontRenderer.warmup();

		LauncherBridge.BridgeState bridge = LauncherBridge.getCachedState();
		int accent = MagneticTheme.resolveAccentColor(bridge);

		// Liquid Glass brand / FPS pill (logo and FPS independently toggleable)
		com.example.client.modules.hud.HudBrandWatermark.render(this.minecraft, graphics, accent);
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();

		float sw = graphics.guiWidth();
		float sh = graphics.guiHeight();
		HudWidgetRenderer.renderAll(this.minecraft, graphics, regular, bold, sw, sh, accent);
		ChatTweaksController.renderCopyToast(graphics);
		return true;
	}
}
