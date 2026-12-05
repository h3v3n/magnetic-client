package com.example.client.mixin;

import com.example.client.modules.visual.KillEffectPose;
import com.example.client.modules.visual.KillEffectStateAccess;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Kill Effects: poses the death clone (arms spread, head tilted up, legs together). Sleeves / pants / hat
 * are children of the limbs in {@link PlayerModel}, so the outer skin layer follows automatically.
 */
@Mixin(PlayerModel.class)
public abstract class KillEffectPlayerModelMixin {
	@Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("RETURN"))
	private void magnetic$killEffectPose(AvatarRenderState state, CallbackInfo ci) {
		KillEffectPose pose = ((KillEffectStateAccess) state).magnetic$getKillPose();
		if (pose == null) {
			return;
		}
		HumanoidModel<?> model = (HumanoidModel<?>) (Object) this;
		model.rightArm.xRot = pose.armPitch;
		model.leftArm.xRot = pose.armPitch;
		model.rightArm.yRot = 0.0F;
		model.leftArm.yRot = 0.0F;
		model.rightArm.zRot = pose.armRoll;
		model.leftArm.zRot = -pose.armRoll;
		model.head.xRot = pose.headPitch;
		model.rightLeg.xRot = pose.legPitch;
		model.leftLeg.xRot = pose.legPitch * 0.55F;
		model.rightLeg.zRot = pose.legClose;
		model.leftLeg.zRot = -pose.legClose;
		model.rightLeg.yRot = 0.0F;
		model.leftLeg.yRot = 0.0F;
	}
}
