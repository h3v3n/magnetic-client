package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.visual.DynamicLightsManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks LightmapRenderStateExtractor (MC 26.3):
 * - Fullbright & Better Night Vision (#34): forces full cave/night visibility independently of vanilla gamma
 * - Dynamic Lights (#29): smooth local held/dropped torch ambient lift for terrain under Vanilla & Sodium
 */
@Mixin(value = LightmapRenderStateExtractor.class, priority = 1100)
public class LightmapExtractorMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	private boolean needsUpdate;

	@Unique
	private boolean magnetic$wasFullbright = false;

	@Inject(method = "extract", at = @At("HEAD"))
	private void magnetic$forceLightmapRefreshOnToggle(LightmapRenderState renderState, float partialTicks, CallbackInfo ci) {
		boolean fb = MagneticModules.isEnabled(ModuleId.FULLBRIGHT);
		if (fb != this.magnetic$wasFullbright) {
			this.magnetic$wasFullbright = fb;
			this.needsUpdate = true;
		}
	}

	@Inject(method = "extract", at = @At("RETURN"))
	private void magnetic$enhanceLightmap(LightmapRenderState renderState, float partialTicks, CallbackInfo ci) {
		if (renderState == null) {
			return;
		}
		if (MagneticModules.isEnabled(ModuleId.FULLBRIGHT)) {
			var cfg = MagneticModules.config();
			float boost = Mth.clamp((cfg.fullbrightGamma - 1.0F) / 7.0F, 0.25F, 1.0F);
			renderState.needsUpdate = true;
			renderState.brightness = Math.max(renderState.brightness, 15.0F * boost);
			renderState.nightVisionEffectIntensity = Math.max(renderState.nightVisionEffectIntensity, boost);
			renderState.skyFactor = Math.max(renderState.skyFactor, boost);
			renderState.blockFactor = Math.max(renderState.blockFactor, 1.4F + boost);
			renderState.ambientColor = new Vector3f(
				Mth.lerp(boost, renderState.ambientColor.x(), 1.0F),
				Mth.lerp(boost, renderState.ambientColor.y(), 1.0F),
				Mth.lerp(boost, renderState.ambientColor.z(), 1.0F)
			);
			if (cfg.noNightVisionFlicker && this.minecraft.player != null
				&& this.minecraft.player.hasEffect(MobEffects.NIGHT_VISION)) {
				renderState.nightVisionEffectIntensity = 1.0F;
			}
			renderState.darknessEffectScale = 0.0F;
		}

		float dynBoost = DynamicLightsManager.getLocalLightmapBoost();
		if (dynBoost > 0.01F) {
			renderState.needsUpdate = true;
			renderState.brightness = Math.max(renderState.brightness, dynBoost);
			renderState.blockFactor = Math.max(renderState.blockFactor, 1.4F + dynBoost * 0.45F);
		}
	}
}
