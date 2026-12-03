package com.example.client.mixin;

import com.example.client.modules.visual.DynamicLightsManager;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Injects Dynamic Lights block light level into EntityRenderer.getBlockLightLevel
 * so nearby entities & drops illuminate dynamically.
 */
@Mixin(value = EntityRenderer.class, priority = 1100)
public class EntityRendererVisualMixin<T extends Entity> {
	@Inject(method = "getBlockLightLevel", at = @At("RETURN"), cancellable = true)
	private void magnetic$applyDynamicEntityLight(T entity, BlockPos blockPos, CallbackInfoReturnable<Integer> cir) {
		int dyn = DynamicLightsManager.getDynamicBlockLight(entity.level(), blockPos);
		if (dyn > cir.getReturnValueI()) {
			cir.setReturnValue(Math.min(15, dyn));
		}
	}
}
