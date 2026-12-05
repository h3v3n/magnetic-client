package com.example.client.modules.pvp;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

/**
 * Custom Crosshair renderer (#37): renders user-painted 15x15 pixel grid
 * with optional dark outline, dynamic spread on sprint/air/swing, and enemy target tinting.
 */
public final class CrosshairRenderer {
	private static MotionEngine.TimedValue spreadAnim;
	private static MotionEngine.TimedValue enemyAnim;

	private CrosshairRenderer() {
	}

	public static boolean render(Minecraft mc, GuiGraphicsExtractor graphics) {
		if (!MagneticModules.isEnabled(ModuleId.CUSTOM_CROSSHAIR) || mc == null || mc.player == null) {
			return false;
		}
		if (!mc.options.getCameraType().isFirstPerson()) {
			return false;
		}
		var cfg = MagneticModules.config();

		float targetSpread = 0.0F;
		if (cfg.crosshairDynamicSpread) {
			float cooldown = mc.player.getAttackStrengthScale(0.5F);
			if (cooldown < 0.99F) {
				targetSpread += (1.0F - cooldown) * 4.5F;
			}
			if (mc.player.isSprinting()) {
				targetSpread += 2.0F;
			}
			if (!mc.player.onGround()) {
				targetSpread += 2.5F;
			}
		}
		if (spreadAnim == null) {
			spreadAnim = new MotionEngine.TimedValue(targetSpread);
		} else {
			spreadAnim.setTarget(targetSpread);
		}

		boolean onEnemy = cfg.crosshairTargetColor && (mc.crosshairPickEntity instanceof LivingEntity);
		if (enemyAnim == null) {
			enemyAnim = new MotionEngine.TimedValue(onEnemy ? 1.0F : 0.0F);
		} else {
			enemyAnim.setTarget(onEnemy ? 1.0F : 0.0F);
		}

		float cx = graphics.guiWidth() * 0.5F;
		float cy = graphics.guiHeight() * 0.5F;
		float px = Mth.clamp(cfg.crosshairPixelScale, 0.75F, 3.5F);
		float spread = spreadAnim.get();

		int baseCol = 0xFF000000 | (cfg.crosshairColor & 0x00FFFFFF);
		int enemyCol = 0xFF000000 | (cfg.crosshairEnemyColor & 0x00FFFFFF);
		int color = Render2D.lerpColor(baseCol, enemyCol, enemyAnim.get());
		int outlineCol = 0xCC000000;

		int size = MagneticModules.CROSSHAIR_GRID_SIZE;
		int mid = size / 2;

		Render2D.QuadBatch batch = new Render2D.QuadBatch(64);
		if (cfg.crosshairOutline) {
			for (int gy = 0; gy < size; gy++) {
				for (int gx = 0; gx < size; gx++) {
					if (!MagneticModules.getCrosshairPixel(gx, gy)) continue;
					float dx = gx - mid;
					float dy = gy - mid;
					float ox = dx == 0 ? 0.0F : Math.signum(dx) * spread;
					float oy = dy == 0 ? 0.0F : Math.signum(dy) * spread;
					float x0 = cx + (dx - 0.5F) * px + ox;
					float y0 = cy + (dy - 0.5F) * px + oy;
					batch.rect(x0 - 0.75F, y0 - 0.75F, x0 + px + 0.75F, y0 + px + 0.75F, outlineCol);
				}
			}
		}

		for (int gy = 0; gy < size; gy++) {
			for (int gx = 0; gx < size; gx++) {
				if (!MagneticModules.getCrosshairPixel(gx, gy)) continue;
				float dx = gx - mid;
				float dy = gy - mid;
				float ox = dx == 0 ? 0.0F : Math.signum(dx) * spread;
				float oy = dy == 0 ? 0.0F : Math.signum(dy) * spread;
				float x0 = cx + (dx - 0.5F) * px + ox;
				float y0 = cy + (dy - 0.5F) * px + oy;
				batch.rect(x0, y0, x0 + px, y0 + px, color);
			}
		}
		batch.submit(graphics);
		return true;
	}
}
