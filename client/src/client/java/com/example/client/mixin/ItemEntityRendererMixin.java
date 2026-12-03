package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.ChatFormatting;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks ItemEntityRenderer for Item Physics & Dropped Item Tweaks (#30):
 * flat ground placement without upright bobbing, custom scale, and item name/count billboard label.
 */
@Mixin(value = ItemEntityRenderer.class, priority = 1100)
public abstract class ItemEntityRendererMixin extends EntityRenderer<ItemEntity, ItemEntityRenderState> {
	@Shadow
	@Final
	private RandomSource random;

	protected ItemEntityRendererMixin(EntityRendererProvider.Context context) {
		super(context);
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void magnetic$extractDropLabel(ItemEntity entity, ItemEntityRenderState state, float partialTicks, CallbackInfo ci) {
		if (!MagneticModules.isEnabled(ModuleId.ITEM_PHYSICS) || !MagneticModules.config().itemPhysicsLabels) {
			return;
		}
		ItemStack stack = entity.getItem();
		if (stack.isEmpty() || state.distanceToCameraSq > 26.0 * 26.0) {
			return;
		}
		MutableComponent comp = stack.getHoverName().copy();
		if (stack.getCount() > 1) {
			comp.append(Component.literal(" x" + stack.getCount()).withStyle(ChatFormatting.GRAY));
		}
		state.nameTag = comp;
		state.nameTagAttachment = new Vec3(0.0, 0.35, 0.0);
	}

	@Inject(method = "submit", at = @At("HEAD"), cancellable = true)
	private void magnetic$renderItemPhysics(ItemEntityRenderState state, PoseStack poseStack,
											SubmitNodeCollector submitNodeCollector, CameraRenderState camera, CallbackInfo ci) {
		if (!MagneticModules.isEnabled(ModuleId.ITEM_PHYSICS) || state.item.isEmpty()) {
			return;
		}
		var cfg = MagneticModules.config();
		float scale = Mth.clamp(cfg.itemPhysicsScale, 0.45F, 2.2F);

		poseStack.pushPose();
		AABB bb = state.item.getModelBoundingBox();
		if (cfg.itemPhysicsFlat) {
			float rotY = (state.seed % 360) * ((float) Math.PI / 180.0F);
			poseStack.translate(0.0F, 0.045F * scale, 0.0F);
			poseStack.scale(scale, scale, scale);
			poseStack.last().rotate(Axis.YP.rotation(rotY));
			poseStack.last().rotate(Axis.XP.rotation((float) (Math.PI * 0.5)));
		} else {
			float minOffsetY = -((float) bb.minY) + 0.0625F;
			float bob = Mth.sin(state.ageInTicks / 10.0F + state.bobOffset) * 0.1F + 0.1F;
			poseStack.translate(0.0F, (bob + minOffsetY) * scale, 0.0F);
			poseStack.scale(scale, scale, scale);
			poseStack.last().rotate(Axis.YP.rotation(ItemEntity.getSpin(state.ageInTicks, state.bobOffset)));
		}
		ItemEntityRenderer.submitMultipleFromCount(poseStack, submitNodeCollector, state.lightCoords, state, this.random, bb);
		poseStack.popPose();
		super.submit(state, poseStack, submitNodeCollector, camera);
		ci.cancel();
	}
}
