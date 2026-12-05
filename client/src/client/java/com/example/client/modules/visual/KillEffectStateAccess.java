package com.example.client.modules.visual;

import org.jspecify.annotations.Nullable;

/** Duck interface mixed into {@code AvatarRenderState}: links a death-clone render state to its pose overrides. */
public interface KillEffectStateAccess {
	@Nullable KillEffectPose magnetic$getKillPose();

	void magnetic$setKillPose(@Nullable KillEffectPose pose);
}
