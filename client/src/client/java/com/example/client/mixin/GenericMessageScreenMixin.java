package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.render.MotionEngine;
import com.example.client.render.PanoramaManager;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Styles GenericMessageScreen (saving/joining transitions) in Liquid Glass over the 360° panorama.
 */
@Mixin(value = GenericMessageScreen.class, priority = 1100)
public abstract class GenericMessageScreenMixin extends Screen {
	protected GenericMessageScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "init", at = @At("HEAD"), cancellable = true)
	private void magnetic$skipVanillaTextWidget(CallbackInfo ci) {
		ci.cancel();
	}

	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void magnetic$renderGlassBg(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
		MotionEngine.beginFrame();
		LauncherBridge.BridgeState bridge = LauncherBridge.load();
		PanoramaManager.getInstance().renderPanorama(graphics, this.width, this.height, "winter_village");
		Render2D.drawRoundedRect(graphics, 0.0F, 0.0F, this.width, this.height, 0.0F, 0x6A06070B);

		int accent = MagneticTheme.resolveAccentColor(bridge);
		float cardW = Math.min(360.0F, this.width - 32.0F);
		float cardH = 136.0F;
		float cardX = (this.width - cardW) * 0.5F;
		float cardY = (this.height - cardH) * 0.5F;

		Render2D.drawFrostedGlassPanel(graphics, cardX, cardY, cardW, cardH, 14.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER_BRIGHT);
		Render2D.drawBlackHoleLogo(graphics, this.width * 0.5F, cardY + 38.0F, 16.0F, accent, 1.0F);

		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		String msg = this.title != null ? this.title.getString() : "Wczytywanie...";
		float mw = bold.getWidth(msg, 11.0F);
		bold.drawString(graphics, msg, this.width * 0.5F - mw * 0.5F, cardY + 68.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);

		float barW = cardW - 64.0F;
		float barX = cardX + 32.0F;
		float barY = cardY + 96.0F;
		Render2D.drawRoundedRect(graphics, barX, barY, barW, 4.5F, 2.25F, 0x26FFFFFF);
		float phase = (float) ((System.nanoTime() % 1_500_000_000L) / 1_500_000_000.0);
		float segW = barW * 0.32F;
		float segX = barX + Mth.clamp((phase * 1.35F - 0.17F), 0.0F, 1.0F) * (barW - segW);
		Render2D.drawRoundedRect(graphics, segX, barY, segW, 4.5F, 2.25F, accent);

		ci.cancel();
	}
}
