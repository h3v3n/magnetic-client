package com.example.client.mixin;

import com.example.client.render.MagneticBlurRenderer;
import com.example.client.system.CustomMusicManager;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks GameRenderer for MagneticBlurRenderer (MC 26.3):
 * 1) Captures the 3D world before GuiRenderer renders in-game HUD widgets.
 * 2) Runs Dual-Kawase blur passes during GUI stratum blur without blurring fonts.
 */
@Mixin(value = GameRenderer.class, priority = 1100)
public class MagneticBlurMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	@Final
	private CrossFrameResourcePool resourcePool;

	@Shadow
	@Final
	private RenderTarget mainRenderTarget;

	@Inject(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V")
	)
	private void magnetic$captureHudBlur(CallbackInfo ci) {
		CustomMusicManager.renderFrameUpdate(this.minecraft);
		com.example.client.render.MagneticProfiler.onFrame();
		MagneticBlurRenderer.getInstance().captureWorldForHud(this.minecraft, this.mainRenderTarget, this.resourcePool);
	}

	/**
	 * Hand Glow: runs after the level + first-person hand are rendered and before the depth buffer
	 * is cleared for the GUI, so main depth still holds the exact hand / held-item silhouette.
	 */
	@Inject(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/fog/FogRenderer;endFrame()V", shift = At.Shift.AFTER)
	)
	private void magnetic$renderHandGlow(CallbackInfo ci) {
		com.example.client.render.HandGlowRenderer.render(this.minecraft, this.mainRenderTarget);
	}

	@Inject(method = "processBlurEffect", at = @At("HEAD"), cancellable = true)
	private void magnetic$processGuiKawaseBlur(CallbackInfo ci) {
		if (MagneticBlurRenderer.getInstance().handleGuiBlurPass(this.minecraft, this.mainRenderTarget, this.resourcePool)) {
			ci.cancel();
		}
	}
}
