package com.example.client.mixin;

import com.example.client.modules.visual.ArrowTrailRenderer;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reliable Arrow Trails impact detection (client only).
 *
 * <p>Primary: vanilla {@code onHitBlock} – exact block, face and hit location whenever the client simulates the
 * hit. Fallback: the in-ground flag is sampled at the start and end of every tick, so a not-in-ground → in-ground
 * transition that the client never simulated (very fast arrows crossing the surface within one tick, or the
 * server syncing the arrow straight into the block) is still caught; the face is then resolved with a ray cast
 * from the last in-flight position to the stuck position. {@link ArrowTrailRenderer} de-duplicates per entity id,
 * so a wave fires exactly once per impact.</p>
 */
@Mixin(AbstractArrow.class)
public abstract class AbstractArrowImpactMixin {
	@Shadow
	protected abstract boolean isInGround();

	@Unique
	private boolean magnetic$wasInGround = false;
	@Unique
	private Vec3 magnetic$lastFlyPos;
	@Unique
	private Vec3 magnetic$lastFlyVel;

	@Inject(method = "onHitBlock", at = @At("HEAD"))
	private void magnetic$onHitBlock(BlockHitResult hit, CallbackInfo ci) {
		AbstractArrow self = (AbstractArrow) (Object) this;
		if (!self.level().isClientSide()) {
			return;
		}
		Vec3 pos = self.position();
		ArrowTrailRenderer.onArrowImpact(self, hit, this.magnetic$lastFlyPos != null ? this.magnetic$lastFlyPos : pos, pos,
			self.getDeltaMovement());
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void magnetic$tickHead(CallbackInfo ci) {
		magnetic$sampleGroundState();
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void magnetic$tickTail(CallbackInfo ci) {
		magnetic$sampleGroundState();
	}

	@Unique
	private void magnetic$sampleGroundState() {
		AbstractArrow self = (AbstractArrow) (Object) this;
		if (!self.level().isClientSide()) {
			return;
		}
		boolean inGround = this.isInGround();
		Vec3 pos = self.position();
		if (inGround && !this.magnetic$wasInGround && this.magnetic$lastFlyPos != null) {
			ArrowTrailRenderer.onArrowImpact(self, null, this.magnetic$lastFlyPos, pos, this.magnetic$lastFlyVel);
		} else if (!inGround && this.magnetic$wasInGround) {
			ArrowTrailRenderer.onArrowReleased(self.getId());
		}
		if (!inGround) {
			this.magnetic$lastFlyPos = pos;
			Vec3 v = self.getDeltaMovement();
			if (v.lengthSqr() > 1.0E-8) {
				this.magnetic$lastFlyVel = v;
			}
		}
		this.magnetic$wasInGround = inGround;
	}
}
