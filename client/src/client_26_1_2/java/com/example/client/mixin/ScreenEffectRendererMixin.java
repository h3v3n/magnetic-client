package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overlays & Low Fire (#32) for MC 26.1.2: lowers/cancels first-person fire overlay and water overlay.
 */
@Mixin(value = ScreenEffectRenderer.class, priority = 1100)
public class ScreenEffectRendererMixin {
	@Inject(method = "renderFire", at = @At("HEAD"), cancellable = true)
	private static void magnetic$lowFireHead(PoseStack poseStack, MultiBufferSource bufferSource,
											 TextureAtlasSprite sprite, CallbackInfo ci) {
		if (!MagneticModules.isEnabled(ModuleId.OVERLAYS)) {
			return;
		}
		float h = Mth.clamp(MagneticModules.config().overlayLowFire, 0.0F, 0.9F);
		if (h <= 0.01F) {
			ci.cancel();
			return;
		}
		float shiftDown = (1.0F - h) * -0.45F;
		poseStack.pushPose();
		poseStack.translate(0.0F, shiftDown, 0.0F);
	}

	@Inject(method = "renderFire", at = @At("RETURN"))
	private static void magnetic$lowFireTail(PoseStack poseStack, MultiBufferSource bufferSource,
											 TextureAtlasSprite sprite, CallbackInfo ci) {
		if (MagneticModules.isEnabled(ModuleId.OVERLAYS) && MagneticModules.config().overlayLowFire > 0.01F) {
			poseStack.popPose();
		}
	}

	@Inject(method = "renderWater", at = @At("HEAD"), cancellable = true)
	private static void magnetic$waterOverlay(Minecraft mc, PoseStack poseStack,
											  MultiBufferSource bufferSource, CallbackInfo ci) {
		if (!MagneticModules.isEnabled(ModuleId.OVERLAYS)) {
			return;
		}
		float factor = Mth.clamp(MagneticModules.config().overlayWaterAlpha, 0.0F, 1.0F);
		if (factor <= 0.01F) {
			ci.cancel();
		}
	}
}
