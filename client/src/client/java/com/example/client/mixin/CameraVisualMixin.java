package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.pvp.FreelookController;
import com.example.client.modules.pvp.ZoomAndFovController;
import com.example.client.render.MotionEngine;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks Camera (MC 26.3):
 * - Smooth Sneak at 240 Hz (SMOOTH_VISUALS)
 * - 360-degree Freelook orbit rotation (FREELOOK)
 * - Smooth Zoom 180 ms + FOV Changer (ZOOM / FOV_CHANGER)
 */
@Mixin(value = Camera.class, priority = 1100)
public abstract class CameraVisualMixin {
	@Shadow
	private @Nullable Entity entity;
	@Shadow
	private boolean detached;
	@Shadow
	private float eyeHeight;
	@Shadow
	private float eyeHeightOld;
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	protected abstract void setRotation(float yRot, float xRot);

	@Unique
	private MotionEngine.TimedValue magnetic$smoothEyeHeight;

	@Inject(method = "alignWithEntity", at = @At("HEAD"))
	private void magnetic$updateSmoothSneak(float partialTicks, CallbackInfo ci) {
		if (this.entity != null && MagneticModules.isEnabled(ModuleId.SMOOTH_VISUALS) && MagneticModules.config().smoothSneak) {
			float targetEye = this.entity.getEyeHeight();
			if (this.magnetic$smoothEyeHeight == null) {
				this.magnetic$smoothEyeHeight = new MotionEngine.TimedValue(targetEye);
			}
			this.magnetic$smoothEyeHeight.setTarget(targetEye);
			float cur = this.magnetic$smoothEyeHeight.get();
			this.eyeHeight = cur;
			this.eyeHeightOld = cur;
		}
	}

	@Inject(
		method = "alignWithEntity",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setRotation(FF)V", shift = At.Shift.AFTER)
	)
	private void magnetic$applyFreelookRotation(float partialTicks, CallbackInfo ci) {
		if (FreelookController.isActive()) {
			this.setRotation(FreelookController.getCameraYaw(), FreelookController.getCameraPitch());
		}
	}

	@Redirect(
		method = "alignWithEntity",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/CameraType;isFirstPerson()Z")
	)
	private boolean magnetic$detachFreelookCamera(CameraType cameraType) {
		if (FreelookController.isActive()) {
			return false;
		}
		return cameraType.isFirstPerson();
	}

	@Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
	private void magnetic$applyZoomAndFov(float partialTicks, CallbackInfoReturnable<Float> cir) {
		float base = cir.getReturnValueF();
		float modified = ZoomAndFovController.modifyFov(this.minecraft, base);
		if (Math.abs(modified - base) > 0.01F) {
			cir.setReturnValue(Mth.clamp(modified, 3.0F, 150.0F));
		}
	}
}
