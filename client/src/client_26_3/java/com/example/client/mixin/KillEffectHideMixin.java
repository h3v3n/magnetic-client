package com.example.client.mixin;

import com.example.client.modules.visual.DeathCloneManager;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Kill Effects: detects the death of another player the first frame it is visible and hides the vanilla
 * corpse (fall-over + red tint); {@link DeathCloneManager} renders the animated clone instead.
 */
@Mixin(EntityRenderer.class)
public abstract class KillEffectHideMixin<T extends Entity> {
	@Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
	private void magnetic$hideDeathClone(T entity, Frustum culler, double camX, double camY, double camZ, float partialTicks, CallbackInfoReturnable<Boolean> cir) {
		if (DeathCloneManager.shouldHide(entity)) {
			cir.setReturnValue(false);
		}
	}
}
