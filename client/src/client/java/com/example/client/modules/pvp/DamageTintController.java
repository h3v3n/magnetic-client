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

	/**
	 * Armor / trim / elytra tint while the entity flashes: vanilla submits equipment layers with
	 * {@code OverlayTexture.NO_OVERLAY} and their own dye tint, so the hurt flash never reaches them. Multiplies the
	 * layer's tint by the Damage Tint colour when the owning render state is hurt, otherwise returns it unchanged.
	 */
	public static int tintEquipmentLayer(Object renderState, int layerTint) {
		if (!isCustomDamageTintActive()
			|| !(renderState instanceof net.minecraft.client.renderer.entity.state.LivingEntityRenderState living)
			|| !living.hasRedOverlay) {
			return layerTint;
		}
		int t = resolveTintColor();
		int a = (layerTint >>> 24) & 0xFF;
		int r = (((layerTint >> 16) & 0xFF) * ((t >> 16) & 0xFF)) / 255;
		int g = (((layerTint >> 8) & 0xFF) * ((t >> 8) & 0xFF)) / 255;
		int b = ((layerTint & 0xFF) * (t & 0xFF)) / 255;
		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	public static int resolveTintColor() {
		var cfg = MagneticModules.config();
		float intensity = Mth.clamp(cfg.damageTintIntensity, 0.05F, 1.0F);
		int target = 0xFF000000 | (cfg.damageTintColor & 0x00FFFFFF);
		return Render2D.lerpColor(0xFFFFFFFF, target, intensity);
	}
}
