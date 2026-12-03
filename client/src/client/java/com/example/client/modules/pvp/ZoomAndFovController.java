package com.example.client.modules.pvp;

import com.example.client.modules.MagneticKeybinds;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.render.MotionEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;

/**
 * Handles Smooth Zoom (180 ms MotionEngine + scroll zoom + sensitivity scaling, #41)
 * and custom FOV Changer (standing/sprint/flying/bow/speed or locked dynamic FOV, #42).
 */
public final class ZoomAndFovController {
	private static MotionEngine.TimedValue zoomProgress;
	private static MotionEngine.TimedValue fovOffsetAnim;
	private static float currentTargetZoomFov = -1.0F;
	private static boolean wasZooming = false;

	private ZoomAndFovController() {
	}

	public static boolean isZooming() {
		Minecraft mc = Minecraft.getInstance();
		return mc != null && com.example.client.compat.McCompat.screen(mc) == null && mc.player != null
			&& MagneticModules.isEnabled(ModuleId.ZOOM)
			&& MagneticKeybinds.isZoomDown();
	}

	public static boolean onMouseScroll(double scrollY) {
		if (!isZooming() || !MagneticModules.config().zoomScrollEnabled || scrollY == 0.0) {
			return false;
		}
		ensureZoomInit();
		float step = (float) (-scrollY * 3.5);
		currentTargetZoomFov = Mth.clamp(currentTargetZoomFov + step,
			MagneticModules.config().zoomMinFov, 60.0F);
		return true;
	}

	private static void ensureZoomInit() {
		if (currentTargetZoomFov < 0.0F) {
			currentTargetZoomFov = MagneticModules.config().zoomFov;
		}
		if (zoomProgress == null) {
			zoomProgress = new MotionEngine.TimedValue(0.0F);
		}
		if (fovOffsetAnim == null) {
			fovOffsetAnim = new MotionEngine.TimedValue(0.0F);
		}
	}

	public static float modifyFov(Minecraft mc, float vanillaFov) {
		if (mc == null || mc.player == null) {
			return vanillaFov;
		}
		ensureZoomInit();
		var cfg = MagneticModules.config();

		float workingFov = vanillaFov;
		if (MagneticModules.isEnabled(ModuleId.FOV_CHANGER)) {
			float targetExtra = 0.0F;
			if (!cfg.fovLockDynamic) {
				if (mc.player.getAbilities().flying) {
					targetExtra += cfg.fovFlyOffset;
				} else if (mc.player.isSprinting()) {
					targetExtra += cfg.fovSprintOffset;
				}
				if (mc.player.hasEffect(MobEffects.SPEED)) {
					targetExtra += cfg.fovSpeedOffset;
				}
				if (mc.player.isUsingItem()) {
					ItemStack used = mc.player.getUseItem();
					if (used.getItem() instanceof BowItem || used.getItem() instanceof CrossbowItem) {
						float pull = Mth.clamp(mc.player.getTicksUsingItem() / 20.0F, 0.0F, 1.0F);
						targetExtra += cfg.fovBowOffset * pull;
					}
				}
			}
			fovOffsetAnim.setTarget(targetExtra);
			workingFov = Mth.clamp(cfg.fovStanding + fovOffsetAnim.get(), 30.0F, 145.0F);
		}

		boolean zooming = isZooming();
		if (zooming && !wasZooming) {
			currentTargetZoomFov = cfg.zoomFov;
		}
		wasZooming = zooming;
		zoomProgress.setTarget(zooming ? 1.0F : 0.0F);

		float zt = zoomProgress.get();
		if (zt > 0.002F) {
			float targetFov = Mth.clamp(currentTargetZoomFov, 4.0F, workingFov);
			workingFov = Mth.lerp(zt, workingFov, targetFov);
		}
		return workingFov;
	}

	public static double getMouseSensitivityScale(Minecraft mc) {
		if (!MagneticModules.config().zoomScaleSensitivity || zoomProgress == null || zoomProgress.get() <= 0.01F) {
			return 1.0;
		}
		float base = mc.options.fov().get().floatValue();
		if (MagneticModules.isEnabled(ModuleId.FOV_CHANGER)) {
			base = MagneticModules.config().fovStanding;
		}
		float cur = Mth.lerp(zoomProgress.get(), base, currentTargetZoomFov);
		return Mth.clamp(cur / Math.max(10.0F, base), 0.12, 1.0);
	}
}
