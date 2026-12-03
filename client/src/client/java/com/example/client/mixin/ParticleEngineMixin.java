package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Particles Multiplier (#36): scales client particle spawn counts smoothly from 0x to 5x.
 */
@Mixin(value = ParticleEngine.class, priority = 1100)
public abstract class ParticleEngineMixin {
	@Shadow
	public abstract Particle createParticle(ParticleOptions options, double x, double y, double z, double xa, double ya, double za);

	@Unique
	private static final ThreadLocal<Boolean> MAGNETIC_MULTIPLYING = ThreadLocal.withInitial(() -> Boolean.FALSE);

	@Inject(method = "createParticle", at = @At("HEAD"), cancellable = true)
	private void magnetic$multiplyParticles(ParticleOptions options, double x, double y, double z,
											double xa, double ya, double za, CallbackInfoReturnable<Particle> cir) {
		if (MAGNETIC_MULTIPLYING.get() || !MagneticModules.isEnabled(ModuleId.PARTICLES)) {
			return;
		}
		float mult = Mth.clamp(MagneticModules.config().particleMultiplier, 0.0F, 5.0F);
		if (mult <= 0.01F) {
			cir.setReturnValue(null);
			return;
		}
		if (mult < 1.0F && ThreadLocalRandom.current().nextFloat() > mult) {
			cir.setReturnValue(null);
			return;
		}
		if (mult > 1.0F) {
			int extra = (int) Math.floor(mult - 1.0F);
			if (ThreadLocalRandom.current().nextFloat() < (mult - 1.0F - extra)) {
				extra++;
			}
			if (extra > 0) {
				MAGNETIC_MULTIPLYING.set(Boolean.TRUE);
				try {
					for (int i = 0; i < extra; i++) {
						double jx = (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.08;
						double jy = (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.08;
						double jz = (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.08;
						this.createParticle(options, x + jx, y + jy, z + jz, xa, ya, za);
					}
				} finally {
					MAGNETIC_MULTIPLYING.set(Boolean.FALSE);
				}
			}
		}
	}
}
