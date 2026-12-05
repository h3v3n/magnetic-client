package com.example.client.mixin;

import com.example.client.modules.visual.KillEffectPose;
import com.example.client.modules.visual.KillEffectStateAccess;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AvatarRenderState.class)
public class KillEffectAvatarStateMixin implements KillEffectStateAccess {
	@Unique
	private @Nullable KillEffectPose magnetic$killPose;

	@Override
	public @Nullable KillEffectPose magnetic$getKillPose() {
		return this.magnetic$killPose;
	}

	@Override
	public void magnetic$setKillPose(@Nullable KillEffectPose pose) {
		this.magnetic$killPose = pose;
	}
}
