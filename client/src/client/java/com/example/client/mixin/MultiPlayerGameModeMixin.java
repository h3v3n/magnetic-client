package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks MultiPlayerGameMode.attack for Combo Counter (#7)
 * and client-side Always Sharpness / Always Crit particles (#36).
 */
@Mixin(value = MultiPlayerGameMode.class, priority = 1100)
public class MultiPlayerGameModeMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Inject(method = "attack", at = @At("HEAD"))
	private void magnetic$onAttackEntity(Player player, Entity target, CallbackInfo ci) {
		if (target == null) {
			return;
		}
		MagneticModules.recordAttackHit(target.getId());

		if (MagneticModules.isEnabled(ModuleId.PARTICLES) && this.minecraft != null && this.minecraft.particleEngine != null) {
			var cfg = MagneticModules.config();
			if (cfg.alwaysSharpnessParticles) {
				this.minecraft.particleEngine.createTrackingEmitter(target, ParticleTypes.ENCHANTED_HIT);
			}
			if (cfg.alwaysCritParticles) {
				this.minecraft.particleEngine.createTrackingEmitter(target, ParticleTypes.CRIT);
			}
		}
	}
}
