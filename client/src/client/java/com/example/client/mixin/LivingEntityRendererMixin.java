package com.example.client.mixin;

import com.example.client.modules.pvp.DamageTintController;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import com.example.client.modules.visual.KillEffectPose;
import com.example.client.modules.visual.KillEffectStateAccess;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks LivingEntityRenderer for Damage Tint (#38): replaces vanilla red hit overlay
 * with customizable hit tint color & intensity.
 */
@Mixin(value = LivingEntityRenderer.class, priority = 1100)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, S extends LivingEntityRenderState, M extends EntityModel<? super S>> {
	@Shadow
	public abstract Identifier getTextureLocation(S state);

	@Inject(method = "getModelTint", at = @At("RETURN"), cancellable = true)
	private void magnetic$customDamageTint(S state, CallbackInfoReturnable<Integer> cir) {
		if (DamageTintController.isCustomDamageTintActive() && state.hasRedOverlay) {
			cir.setReturnValue(DamageTintController.resolveTintColor());
		}
		// Kill Effects death clone: fade the whole model
		KillEffectPose pose = magnetic$killPose(state);
		if (pose != null && pose.alpha < 0.999F) {
			int c = cir.getReturnValueI();
			int a = Math.round(((c >>> 24) & 0xFF) * Math.max(0.0F, pose.alpha));
			cir.setReturnValue((a << 24) | (c & 0x00FFFFFF));
		}
	}

	/** Kill Effects: the clone uses a translucent render type so it can fade out (works with Sodium & Iris). */
	@Inject(method = "getRenderType", at = @At("RETURN"), cancellable = true)
	private void magnetic$killEffectRenderType(S state, boolean isBodyVisible, boolean forceTransparent, boolean appearGlowing,
											   CallbackInfoReturnable<RenderType> cir) {
		KillEffectPose pose = magnetic$killPose(state);
		if (pose != null && pose.translucent && cir.getReturnValue() != null) {
			cir.setReturnValue(RenderTypes.entityTranslucent(this.getTextureLocation(state)));
		}
	}

	private static KillEffectPose magnetic$killPose(LivingEntityRenderState state) {
		return state instanceof AvatarRenderState ? ((KillEffectStateAccess) state).magnetic$getKillPose() : null;
	}

	@Inject(method = "getOverlayCoords", at = @At("HEAD"), cancellable = true)
	private static void magnetic$suppressVanillaRedOverlay(LivingEntityRenderState state, float whiteOverlayProgress, CallbackInfoReturnable<Integer> cir) {
		if (DamageTintController.isCustomDamageTintActive() && state.hasRedOverlay) {
			cir.setReturnValue(OverlayTexture.pack(OverlayTexture.u(whiteOverlayProgress), 10));
		}
	}
}
