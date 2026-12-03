package com.example.client.mixin;

import com.example.client.modules.pvp.DamageTintController;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks LivingEntityRenderer for Damage Tint (#38): replaces vanilla red hit overlay
 * with customizable hit tint color & intensity.
 */
@Mixin(value = LivingEntityRenderer.class, priority = 1100)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, S extends LivingEntityRenderState, M extends EntityModel<? super S>> {
	@Inject(method = "getModelTint", at = @At("RETURN"), cancellable = true)
	private void magnetic$customDamageTint(S state, CallbackInfoReturnable<Integer> cir) {
		if (DamageTintController.isCustomDamageTintActive() && state.hasRedOverlay) {
			cir.setReturnValue(DamageTintController.resolveTintColor());
		}
	}

	@Inject(method = "getOverlayCoords", at = @At("HEAD"), cancellable = true)
	private static void magnetic$suppressVanillaRedOverlay(LivingEntityRenderState state, float whiteOverlayProgress, CallbackInfoReturnable<Integer> cir) {
		if (DamageTintController.isCustomDamageTintActive() && state.hasRedOverlay) {
			cir.setReturnValue(OverlayTexture.pack(OverlayTexture.u(whiteOverlayProgress), 10));
		}
	}
}
