package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.client.ClientClockManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Overrides client clock time-of-day when Time & Weather Changer (#33) is enabled,
 * preserving total day count while pinning visual sun/moon time.
 */
@Mixin(value = ClientClockManager.ClientClockInstance.class, priority = 1100)
public class TimeWeatherClockMixin {
	@Shadow
	private long totalTicks;

	@Inject(method = "totalTicks", at = @At("HEAD"), cancellable = true)
	private void magnetic$overrideTotalTicks(CallbackInfoReturnable<Long> cir) {
		if (MagneticModules.isEnabled(ModuleId.TIME_WEATHER_CHANGER) && MagneticModules.config().lockTime) {
			long days = Math.max(0L, this.totalTicks / 24000L);
			long preset = Math.floorMod(MagneticModules.config().timePreset, 24000L);
			cir.setReturnValue(days * 24000L + preset);
		}
	}

	@Inject(method = "partialTick", at = @At("HEAD"), cancellable = true)
	private void magnetic$overridePartialTick(CallbackInfoReturnable<Float> cir) {
		if (MagneticModules.isEnabled(ModuleId.TIME_WEATHER_CHANGER) && MagneticModules.config().lockTime) {
			cir.setReturnValue(0.0F);
		}
	}
}
