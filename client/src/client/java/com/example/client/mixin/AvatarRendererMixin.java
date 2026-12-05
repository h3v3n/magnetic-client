package com.example.client.mixin;

import com.example.client.cosmetics.CosmeticaFeatureRenderer;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.render.MotionEngine;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientAvatarEntity;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.WeakHashMap;

/**
 * Registers CosmeticaFeatureRenderer onto AvatarRenderer and powers Nametags Obsidian (#31):
 * self-nametag in F5, HP + Ping indicators, and configurable tag scaling.
 */
@Mixin(value = AvatarRenderer.class, priority = 1100)
public abstract class AvatarRendererMixin<AvatarlikeEntity extends Avatar & ClientAvatarEntity>
	extends LivingEntityRenderer<AvatarlikeEntity, AvatarRenderState, PlayerModel> {

	@Unique
	private static final class CapeMotionState {
		float flap;
		float lean;
		float lean2;
		float speed;
		long lastNanos;

		CapeMotionState(float flap, float lean, float lean2, float speed, long lastNanos) {
			this.flap = flap;
			this.lean = lean;
			this.lean2 = lean2;
			this.speed = speed;
			this.lastNanos = lastNanos;
		}
	}

	@Unique
	private static final WeakHashMap<Entity, CapeMotionState> magnetic$capeSmoothCache = new WeakHashMap<>();

	protected AvatarRendererMixin(EntityRendererProvider.Context context, PlayerModel model, float shadowRadius) {
		super(context, model, shadowRadius);
	}

	/** Kill Effects: drop armor / cape / cosmetics layers during the clone's final fade. */
	@Inject(method = "shouldRenderLayers(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)Z", at = @At("RETURN"), cancellable = true)
	private void magnetic$killEffectLayers(AvatarRenderState state, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		com.example.client.modules.visual.KillEffectPose pose = ((com.example.client.modules.visual.KillEffectStateAccess) state).magnetic$getKillPose();
		if (pose != null && pose.hideLayers) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void magnetic$attachCosmeticsLayer(EntityRendererProvider.Context context, boolean slimSteve, CallbackInfo ci) {
		@SuppressWarnings("unchecked")
		RenderLayer<AvatarRenderState, PlayerModel> layer = new CosmeticaFeatureRenderer(this);
		this.addLayer(layer);
	}

	@Inject(method = "shouldShowName(Lnet/minecraft/world/entity/Avatar;D)Z", at = @At("HEAD"), cancellable = true)
	private void magnetic$showSelfNametag(AvatarlikeEntity entity, double distanceSq, CallbackInfoReturnable<Boolean> cir) {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && entity == mc.player && MagneticModules.isEnabled(ModuleId.NAMETAGS)
			&& MagneticModules.config().nametagShowSelf && !mc.options.getCameraType().isFirstPerson()
			&& !entity.isSpectator() && !entity.isInvisible()) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("RETURN"))
	private void magnetic$enrichNametag(AvatarlikeEntity entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
		magnetic$smoothCapePhysics(entity, state);
		if (!MagneticModules.isEnabled(ModuleId.NAMETAGS) || state.nameTag == null) {
			return;
		}
		var cfg = MagneticModules.config();
		MutableComponent enriched = state.nameTag.copy();

		if (cfg.nametagShowHealth && entity instanceof Player player) {
			float hp = Math.max(0.0F, player.getHealth() + player.getAbsorptionAmount());
			int hpInt = Math.round(hp);
			ChatFormatting col = hp >= 14.0F ? ChatFormatting.GREEN : (hp >= 7.0F ? ChatFormatting.YELLOW : ChatFormatting.RED);
			enriched.append(Component.literal(" " + hpInt + "❤").withStyle(col));
		}

		if (cfg.nametagShowPing && entity instanceof Player player) {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.getConnection() != null) {
				PlayerInfo info = mc.getConnection().getPlayerInfo(player.getUUID());
				if (info != null) {
					int latency = info.getLatency();
					ChatFormatting pCol = latency < 80 ? ChatFormatting.AQUA : (latency < 160 ? ChatFormatting.YELLOW : ChatFormatting.RED);
					enriched.append(Component.literal(" " + latency + "ms").withStyle(pCol));
				}
			}
		}
		state.nameTag = enriched;
	}

	@Inject(
		method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
		at = @At("HEAD")
	)
	private void magnetic$scaleNametagHead(AvatarRenderState state, PoseStack poseStack,
										   SubmitNodeCollector submitNodeCollector, CameraRenderState camera, CallbackInfo ci) {
		if (MagneticModules.isEnabled(ModuleId.NAMETAGS)) {
			float s = Mth.clamp(MagneticModules.config().nametagScale, 0.65F, 1.8F);
			double dist = Math.sqrt(Math.max(0.0, state.distanceToCameraSq));
			float distBoost = dist > 12.0 ? (float) Math.min(1.85, 1.0 + (dist - 12.0) * 0.025) : 1.0F;
			float finalScale = s * distBoost;
			poseStack.scale(finalScale, finalScale, finalScale);
		}
	}

	@Unique
	private static void magnetic$smoothCapePhysics(Entity entity, AvatarRenderState state) {
		long now = System.nanoTime();
		// Compute clean vertical lift from actual entity Y velocity (avoids vanilla's +-32 deg walkDistance sine bounce)
		float targetFlap = (float) Mth.clamp(-entity.getDeltaMovement().y * 18.0, -4.0, 22.0);
		float targetLean = Mth.clamp(state.capeLean, 0.0F, 90.0F);
		float targetLean2 = Mth.clamp(state.capeLean2, -22.0F, 22.0F);
		float targetSpeed = Mth.clamp(state.walkAnimationSpeed, 0.0F, 1.25F);

		CapeMotionState prev = magnetic$capeSmoothCache.get(entity);
		if (prev == null || (now - prev.lastNanos) > 150_000_000L) {
			magnetic$capeSmoothCache.put(entity, new CapeMotionState(targetFlap, targetLean, targetLean2, targetSpeed, now));
			state.capeFlap = targetFlap;
			state.capeLean = targetLean;
			state.capeLean2 = targetLean2;
			state.walkAnimationSpeed = targetSpeed;
			return;
		}
		float minDt = 1.0F / Math.max(240.0F, MotionEngine.monitorRefreshHz() * 4.0F);
		float dt = Mth.clamp((now - prev.lastNanos) / 1_000_000_000.0F, minDt, 0.05F);
		prev.lastNanos = now;

		float flapAlpha = 1.0F - (float) Math.exp(-6.5F * dt);
		float leanAlpha = 1.0F - (float) Math.exp(-7.5F * dt);
		float sideAlpha = 1.0F - (float) Math.exp(-8.5F * dt);
		float speedAlpha = 1.0F - (float) Math.exp(-8.5F * dt);

		prev.flap += (targetFlap - prev.flap) * flapAlpha;
		prev.lean += (targetLean - prev.lean) * leanAlpha;
		prev.lean2 += (targetLean2 - prev.lean2) * sideAlpha;
		prev.speed += (targetSpeed - prev.speed) * speedAlpha;

		state.capeFlap = prev.flap;
		state.capeLean = prev.lean;
		state.capeLean2 = prev.lean2;
		state.walkAnimationSpeed = prev.speed;
	}
}
