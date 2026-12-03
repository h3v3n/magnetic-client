package com.example.client.modules.pvp;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.render.Render2D;
import net.minecraft.util.Mth;

/**
 * Custom Damage Tint helper (#38): provides customizable hit overlay tint & intensity
 * for LivingEntityRenderer without affecting non-hurt entities.
 */
public final class DamageTintController {
	private DamageTintController() {
	}

	public static boolean isCustomDamageTintActive() {
		return MagneticModules.isEnabled(ModuleId.DAMAGE_TINT);
	}

	public static int resolveTintColor() {
		var cfg = MagneticModules.config();
		float intensity = Mth.clamp(cfg.damageTintIntensity, 0.05F, 1.0F);
		int target = 0xFF000000 | (cfg.damageTintColor & 0x00FFFFFF);
		return Render2D.lerpColor(0xFFFFFFFF, target, intensity);
	}
}
