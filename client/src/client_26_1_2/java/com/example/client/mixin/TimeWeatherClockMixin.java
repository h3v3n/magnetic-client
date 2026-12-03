package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.client.ClientClockManager;
import net.minecraft.core.Holder;
import net.minecraft.world.clock.WorldClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Overrides client clock time-of-day when Time & Weather Changer (#33) is enabled on MC 26.1.2.
 */
@Mixin(value = ClientClockManager.class, priority = 1100)
public class TimeWeatherClockMixin {
	@Inject(method = "getTotalTicks", at = @At("RETURN"), cancellable = true)
	private void magnetic$overrideTotalTicks(Holder<WorldClock> clock, CallbackInfoReturnable<Long> cir) {
		if (MagneticModules.isEnabled(ModuleId.TIME_WEATHER_CHANGER) && MagneticModules.config().lockTime) {
			long days = Math.max(0L, cir.getReturnValue() / 24000L);
			long preset = Math.floorMod(MagneticModules.config().timePreset, 24000L);
			cir.setReturnValue(days * 24000L + preset);
		}
	}
}
