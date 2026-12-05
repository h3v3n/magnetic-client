package com.example.client.modules.visual;

/**
 * Per-clone pose / material overrides read by the Kill Effects mixins
 * ({@code PlayerModel.setupAnim}, {@code LivingEntityRenderer.getRenderType / getModelTint},
 * {@code AvatarRenderer.shouldRenderLayers}). One instance per pooled effect – never allocated per frame.
 */
public final class KillEffectPose {
	/** Arms raised sideways (radians, applied as ±zRot). */
	public float armRoll;
	/** Forward / backward arm swing (radians). */
	public float armPitch;
	/** Head pitch override (radians, negative = looking up). */
	public float headPitch;
	/** Legs drawn together / dangling (radians). */
	public float legPitch;
	public float legClose;
	/** Whole-model opacity 0..1 (applied through a translucent render type). */
	public float alpha = 1.0F;
	public boolean translucent;
	/** Hide armor / cape / held items / cosmetics layers (used for the final fade). */
	public boolean hideLayers;

	public void reset() {
		this.armRoll = 0.0F;
		this.armPitch = 0.0F;
		this.headPitch = 0.0F;
		this.legPitch = 0.0F;
		this.legClose = 0.0F;
		this.alpha = 1.0F;
		this.translucent = false;
		this.hideLayers = false;
	}
}
