package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Overrides client-side weather visibility (Clear / Rain / Thunder)
 * when Time & Weather Changer (#33) is active, never affecting server worlds.
 */
@Mixin(value = Level.class, priority = 1100)
public abstract class ClientLevelWeatherMixin {
	@Shadow
	public abstract boolean isClientSide();

	@Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
	private void magnetic$overrideRainLevel(float partialTicks, CallbackInfoReturnable<Float> cir) {
		if (!this.isClientSide() || !MagneticModules.isEnabled(ModuleId.TIME_WEATHER_CHANGER)) {
			return;
		}
		String ov = MagneticModules.config().weatherOverride;
		if ("CLEAR".equals(ov)) {
			cir.setReturnValue(0.0F);
		} else if ("RAIN".equals(ov) || "THUNDER".equals(ov)) {
			cir.setReturnValue(1.0F);
		}
	}

	@Inject(method = "getThunderLevel", at = @At("HEAD"), cancellable = true)
	private void magnetic$overrideThunderLevel(float partialTicks, CallbackInfoReturnable<Float> cir) {
		if (!this.isClientSide() || !MagneticModules.isEnabled(ModuleId.TIME_WEATHER_CHANGER)) {
			return;
		}
		String ov = MagneticModules.config().weatherOverride;
		if ("CLEAR".equals(ov) || "RAIN".equals(ov)) {
			cir.setReturnValue(0.0F);
		} else if ("THUNDER".equals(ov)) {
			cir.setReturnValue(1.0F);
		}
	}
}
