package com.example.client.mixin;

import com.example.client.cosmetics.CosmeticaFeatureRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents vanilla CapeLayer from overlapping MagneticCosmeticsLayer when a Magnetic cape is equipped.
 */
@Mixin(value = CapeLayer.class, priority = 1100)
public class CapeLayerMixin {
	@Inject(method = "submit", at = @At("HEAD"), cancellable = true)
	private void magnetic$suppressVanillaCapeWhenCustomActive(
		PoseStack poseStack,
		SubmitNodeCollector submitNodeCollector,
		int lightCoords,
		AvatarRenderState state,
		float yRot,
		float xRot,
		CallbackInfo ci
	) {
		if (CosmeticaFeatureRenderer.shouldSuppressVanillaCape(state)) {
			ci.cancel();
		}
	}
}
