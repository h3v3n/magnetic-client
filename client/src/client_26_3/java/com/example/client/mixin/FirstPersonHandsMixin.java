package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks FirstPersonHandsAndItemsRenderer (MC 26.3):
 * - Lowered first-person Shield offset (SHIELD_STATUS #39)
 * - Classic 1.7 swing-during-use block-hit visual (SMOOTH_VISUALS)
 */
@Mixin(value = FirstPersonHandsAndItemsRenderer.class, priority = 1100)
public abstract class FirstPersonHandsMixin {
	@Shadow
	protected abstract void swingArm(float animation, PoseStack poseStack, int invert, HumanoidArm arm);

	@Inject(
		method = "submitArmWithItem",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V",
			ordinal = 1
		)
	)
	private void magnetic$adjustShieldAndBlockHit(PlayerRenderState playerState,
												  FirstPersonHandsAndItemsRenderState state,
												  float partialTicks,
												  float xRot,
												  InteractionHand hand,
												  float attack,
												  ItemStack itemStack,
												  float inverseArmHeight,
												  PoseStack poseStack,
												  SubmitNodeCollector submitNodeCollector,
												  int lightCoords,
												  CallbackInfo ci) {
		if (itemStack != null && itemStack.getItem() instanceof ShieldItem
			&& MagneticModules.isEnabled(ModuleId.SHIELD_STATUS)) {
			float low = Mth.clamp(MagneticModules.config().shieldLowOffset, 0.0F, 0.45F);
			if (low > 0.005F) {
				poseStack.translate(0.0F, -low, 0.0F);
			}
		}
		if (attack > 0.005F && playerState != null && playerState.avatarRenderState != null
			&& playerState.avatarRenderState.isUsingItem
			&& MagneticModules.isEnabled(ModuleId.SMOOTH_VISUALS)
			&& MagneticModules.config().oldBlockHitVisual) {
			HumanoidArm arm = hand == InteractionHand.MAIN_HAND
				? playerState.avatarRenderState.mainArm
				: playerState.avatarRenderState.mainArm.getOpposite();
			int invert = arm == HumanoidArm.RIGHT ? 1 : -1;
			this.swingArm(attack, poseStack, invert, arm);
		}
	}
}
