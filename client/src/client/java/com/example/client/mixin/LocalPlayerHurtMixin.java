package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Resets Combo Counter whenever the local player receives damage animation.
 */
@Mixin(value = LivingEntity.class, priority = 1100)
public class LocalPlayerHurtMixin {
	@Inject(method = "animateHurt", at = @At("HEAD"))
	private void magnetic$onHurt(float yaw, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && (Object) this == mc.player) {
			MagneticModules.recordDamageTaken();
		}
	}
}
