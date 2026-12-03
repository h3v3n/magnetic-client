package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.hud.CombatAndWorldHudWidgets;
import com.example.client.modules.pvp.FreelookController;
import com.example.client.modules.pvp.ZoomAndFovController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks MouseHandler (MC 26.3):
 * - Records LMB/RMB clicks for CPS HUD + live bar chart
 * - Intercepts scroll wheel during Zoom for smooth wheel zoom adjustment
 * - Feeds MouseStrokes cursor tracker, Zoom sensitivity scaler, and Freelook 360 rotation
 */
@Mixin(value = MouseHandler.class, priority = 1100)
public class MouseHandlerMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Inject(method = "onButton", at = @At("HEAD"))
	private void magnetic$recordMouseButton(long handle, MouseButtonInfo buttonInfo, int action, CallbackInfo ci) {
		if (action == 1 && com.example.client.compat.McCompat.screen(this.minecraft) == null) {
			MagneticModules.recordClick(buttonInfo.button());
		}
	}

	@Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
	private void magnetic$handleZoomScroll(long handle, double xOffset, double yOffset, CallbackInfo ci) {
		if (com.example.client.compat.McCompat.screen(this.minecraft) == null && ZoomAndFovController.onMouseScroll(yOffset)) {
			ci.cancel();
		}
	}

	@Redirect(
		method = "turnPlayer",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V")
	)
	private void magnetic$interceptPlayerTurn(LocalPlayer player, double yawDelta, double pitchDelta) {
		CombatAndWorldHudWidgets.recordMouseDelta(yawDelta, pitchDelta);
		double sensScale = ZoomAndFovController.getMouseSensitivityScale(this.minecraft);
		double sx = yawDelta * sensScale;
		double sy = pitchDelta * sensScale;

		if (FreelookController.isActive()) {
			FreelookController.onMouseTurn(sx, sy);
			return;
		}
		player.turn(sx, sy);
	}
}
