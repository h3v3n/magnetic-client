package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overlays & Low Fire (#32): lowers/cancels first-person fire overlay and scales water overlay opacity.
 */
@Mixin(value = ScreenEffectRenderer.class, priority = 1100)
public class ScreenEffectRendererMixin {
	@Inject(method = "submitFire", at = @At("HEAD"), cancellable = true)
	private static void magnetic$lowFireHead(PoseStack poseStack, SubmitNodeCollector collector,
											 TextureAtlasSprite sprite, CallbackInfo ci) {
		if (!MagneticModules.isEnabled(ModuleId.OVERLAYS)) {
			return;
		}
		float h = Mth.clamp(MagneticModules.config().overlayLowFire, 0.0F, 0.9F);
		if (h <= 0.01F) {
			ci.cancel();
			return;
		}
		// Shift fire sprite downwards proportional to reduced height
		float shiftDown = (1.0F - h) * -0.45F;
		poseStack.pushPose();
		poseStack.translate(0.0F, shiftDown, 0.0F);
	}

	@Inject(method = "submitFire", at = @At("RETURN"))
	private static void magnetic$lowFireTail(PoseStack poseStack, SubmitNodeCollector collector,
											 TextureAtlasSprite sprite, CallbackInfo ci) {
		if (MagneticModules.isEnabled(ModuleId.OVERLAYS) && MagneticModules.config().overlayLowFire > 0.01F) {
			poseStack.popPose();
		}
	}

	@ModifyVariable(method = "submitWater", at = @At("HEAD"), argsOnly = true)
	private static PlayerRenderState.WaterOverlay magnetic$waterOverlayAlpha(PlayerRenderState.WaterOverlay original) {
		if (original == null || !MagneticModules.isEnabled(ModuleId.OVERLAYS)) {
			return original;
		}
		float factor = Mth.clamp(MagneticModules.config().overlayWaterAlpha, 0.0F, 1.0F);
		int baseAlpha = ARGB.alpha(original.color());
		int scaledAlpha = Math.round(baseAlpha * factor);
		int newCol = ARGB.color(scaledAlpha, original.color());
		return new PlayerRenderState.WaterOverlay(newCol, original.uOffset(), original.vOffset());
	}
}
