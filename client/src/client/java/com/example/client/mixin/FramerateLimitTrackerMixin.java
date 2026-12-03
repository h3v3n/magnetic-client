package com.example.client.mixin;

import com.example.client.ui.MagneticClickGuiScreen;
import com.example.client.ui.MagneticOptionsScreen;
import com.example.client.ui.MagneticTitleScreen;
import com.mojang.blaze3d.platform.FramerateLimitTracker;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Unlocks the hardcoded 60 FPS menu cap when Magnetic screens are active,
 * matching the monitor's native refresh rate (Hz) for silky-smooth animations.
 */
@Mixin(value = FramerateLimitTracker.class, priority = 1100)
public abstract class FramerateLimitTrackerMixin {
	@Shadow
	private int framerateLimit;

	@Shadow
	public abstract FramerateLimitTracker.FramerateThrottleReason getThrottleReason();

	@Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true)
	private void magnetic$unlockMenuRefreshRate(CallbackInfoReturnable<Integer> cir) {
		if (this.getThrottleReason() != FramerateLimitTracker.FramerateThrottleReason.OUT_OF_LEVEL_MENU) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		Screen cur = mc != null ? com.example.client.compat.McCompat.screen(mc) : null;
		if (!(cur instanceof MagneticTitleScreen)
			&& !(cur instanceof MagneticOptionsScreen)
			&& !(cur instanceof MagneticClickGuiScreen)) {
			return;
		}
		Window window = mc.getWindow();
		if (window != null) {
			float hz = com.example.client.compat.McCompat.getMonitorRefreshHz(window);
			if (hz > 0.0F) {
				int monitorHz = Math.round(hz);
				cir.setReturnValue(Math.max(60, monitorHz));
				return;
			}
		}
		cir.setReturnValue(Math.max(60, this.framerateLimit));
	}
}
