package com.example.client.cosmetics;

import com.example.bridge.LauncherBridge;
import com.example.client.compat.McCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Native Minecraft 26.3 RenderLayer (FeatureRenderer) for Cosmetica 3D cosmetics:
 * - 4-segment articulated cape mapped to standard 64x32 vanilla/Cosmetica cape atlas.
 * - Direct custom geometry rendering via SubmitNodeCollector.submitCustomGeometry
 *   using scale(1/16) + 180deg Z rotation to map native Blockbench coordinates
 *   directly onto PlayerModel bones without mirroring.
 * - Uses RenderTypes.entityCutout (no-cull cutout in MC 26.3) for crisp 3D depth sorting.
 */
public class CosmeticaFeatureRenderer extends RenderLayer<AvatarRenderState, PlayerModel> {
	private final MagneticCosmeticsModels.CapeRig customCapeRig = new MagneticCosmeticsModels.CapeRig();

	public CosmeticaFeatureRenderer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer) {
		super(renderer);
	}

	public static boolean shouldSuppressVanillaCape(AvatarRenderState state) {
		if (state.isInvisible || state.isSpectator) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		if (state.id < 0 || (mc.player != null && state.id == mc.player.getId())) {
			return MagneticCosmeticsManager.hasActiveCape();
		}
		if (mc.level != null && state.id >= 0) {
			Entity entity = mc.level.getEntity(state.id);
			if (entity instanceof Player other) {
				CosmeticaClient.CosmeticaUserLoadout remote = CosmeticaClient.getCachedUserLoadout(
					other.getUUID(),
					other.getGameProfile().name()
				);
				return remote != null && remote.cape != null;
			}
		}
		return false;
	}

	@Override
	public void submit(
		PoseStack poseStack,
		SubmitNodeCollector submitNodeCollector,
		int lightCoords,
		AvatarRenderState state,
		float yRot,
		float xRot
	) {
		if (state.isInvisible || state.isSpectator) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		int tickCount = Math.round(state.ageInTicks);
		boolean isLocal = state.id < 0 || (mc.player != null && state.id == mc.player.getId());

		if (isLocal) {
			LauncherBridge.Cosmetics cos = MagneticCosmeticsManager.activeCosmetics();
			renderLocalLoadout(poseStack, submitNodeCollector, lightCoords, state, tickCount, cos);
			return;
		}

		if (mc.level != null && state.id >= 0) {
			Entity entity = mc.level.getEntity(state.id);
			if (entity instanceof Player other) {
				CosmeticaClient.CosmeticaUserLoadout remote = CosmeticaClient.getCachedUserLoadout(
					other.getUUID(),
					other.getGameProfile().name()
				);
				if (remote != null) {
					renderRemoteLoadout(poseStack, submitNodeCollector, lightCoords, state, tickCount, remote);
				}
			}
		}
	}

	private void renderLocalLoadout(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords,
									AvatarRenderState state, int tickCount, LauncherBridge.Cosmetics cos) {
		PlayerModel parent = this.getParentModel();

		if (cos.cape != null && !cos.cape.isBlank() && state.showCape) {
			Identifier capeTex = resolveCapeTexture(cos.cape, tickCount);
			if (capeTex != null) {
				if (cos.cape.startsWith("custom:")) {
					this.customCapeRig.setupAnim(state);
					poseStack.pushPose();
					parent.body.translateAndRotate(poseStack);
					McCompat.submitModelPart(
						collector,
						this.customCapeRig.root,
						poseStack,
						RenderTypes.entityCutout(capeTex),
						lightCoords,
						OverlayTexture.NO_OVERLAY,
						state.outlineColor
					);
					poseStack.popPose();
				} else {
					renderVanillaAtlasCape(poseStack, collector, lightCoords, state, parent.body, capeTex);
				}
			}
		}

		if (cos.wings != null && !cos.wings.isBlank()) {
			CosmeticaClient.CosmeticaItem item = CosmeticaClient.getItem(cos.wings);
			if (item != null) {
				String attachment = resolveAttachment(item.attachment, "body");
				ModelPart bone = resolveBone(parent, attachment);
				renderBlockbenchAccessory(poseStack, collector, lightCoords, state, tickCount, item, bone, attachment, 2, true);
			}
		}

		if (cos.hat != null && !cos.hat.isBlank()) {
			CosmeticaClient.CosmeticaItem item = CosmeticaClient.getItem(cos.hat);
			if (item != null) {
				String attachment = resolveAttachment(item.attachment, "head");
				ModelPart bone = resolveBone(parent, attachment);
				renderBlockbenchAccessory(poseStack, collector, lightCoords, state, tickCount, item, bone, attachment, 3, false);
			}
		}

		if (cos.shoulder != null && !cos.shoulder.isBlank()) {
			CosmeticaClient.CosmeticaItem item = CosmeticaClient.getItem(cos.shoulder);
			if (item != null) {
				String attachment = resolveAttachment(item.attachment, "body");
				ModelPart bone = resolveBone(parent, attachment);
				String slotType = (item.offset != null && item.offset.length >= 3)
					? attachment
					: ((item.offset != null && item.offset.length > 0 && item.offset[0] < 0)
						? "left_shoulder"
						: "right_shoulder");
				renderBlockbenchAccessory(poseStack, collector, lightCoords, state, tickCount, item, bone, slotType, 4, false);
			}
		}
	}

	private void renderRemoteLoadout(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords,
									 AvatarRenderState state, int tickCount, CosmeticaClient.CosmeticaUserLoadout remote) {
		PlayerModel parent = this.getParentModel();
		if (remote.cape != null && remote.cape.textureUrl != null && state.showCape) {
			Identifier tex = CosmeticaClient.getTextureFrame(
				remote.cape.id, remote.cape.textureUrl, remote.cape.frames, remote.cape.ticksPerFrame, tickCount, true
			);
			if (tex != null) {
				renderVanillaAtlasCape(poseStack, collector, lightCoords, state, parent.body, tex);
			}
		}

		int order = 2;
		for (CosmeticaClient.CosmeticaItem acc : remote.accessories) {
			String fallback = "hat".equalsIgnoreCase(acc.category) ? "head" : "body";
			String attachment = resolveAttachment(acc.attachment, fallback);
			ModelPart bone = resolveBone(parent, attachment);
			boolean isWings = "wings".equalsIgnoreCase(acc.category);
			String slotType = ("shoulder".equalsIgnoreCase(acc.category) && (acc.offset == null || acc.offset.length < 3))
				? ((acc.offset != null && acc.offset.length > 0 && acc.offset[0] < 0) ? "left_shoulder" : "right_shoulder")
				: attachment;
			renderBlockbenchAccessory(poseStack, collector, lightCoords, state, tickCount, acc, bone, slotType, order++, isWings);
		}
	}

	private static String resolveAttachment(@Nullable String attachment, String fallback) {
		if (attachment == null || attachment.isBlank()) {
			return fallback;
		}
		return attachment.trim().toLowerCase();
	}

	private static ModelPart resolveBone(PlayerModel parent, String attachment) {
		return switch (attachment) {
			case "head" -> parent.head;
			case "left_arm" -> parent.leftArm;
			case "right_arm" -> parent.rightArm;
			case "left_leg" -> parent.leftLeg;
			case "right_leg" -> parent.rightLeg;
			default -> parent.body;
		};
	}

	private static float resolveBaseY(String attachment) {
		return switch (attachment) {
			// PlayerModel.head origin is at the neck (Y=0 bottom of head, Y=-8 top of head).
			case "head" -> 0.0F;
			// PlayerModel.leftArm/rightArm origin is at shoulder pivot (Y=+10 bottom of arm).
			case "left_arm", "right_arm" -> 10.0F;
			// PlayerModel.body and legs have origin at top (neck/hip Y=0) and base at Y=+12 (waist/foot).
			default -> 12.0F;
		};
	}

	/**
	 * Renders a 4-segment articulated cape mapped to the standard 64x32 cape atlas.
	 */
	private static void renderVanillaAtlasCape(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords,
											   AvatarRenderState state, ModelPart bodyBone, Identifier capeTex) {
		float speed = Mth.clamp(state.walkAnimationSpeed, 0.0F, 1.25F);
		// Constant angular frequency prevents phase jumps when speed changes
		float wavePhase = state.ageInTicks * 0.14F;

		float baseLeanDeg = 6.0F + Mth.clamp(state.capeLean, 0.0F, 90.0F) * 0.42F + Mth.clamp(state.capeFlap, -4.0F, 22.0F) * 0.40F + speed * 14.0F;
		if (state.isCrouching) {
			baseLeanDeg += 14.0F;
		}
		baseLeanDeg = Mth.clamp(baseLeanDeg, 5.0F, 68.0F);

		float waveAmpDeg = 1.2F + speed * 3.8F;

		float seg0X = baseLeanDeg + Mth.sin(wavePhase) * (waveAmpDeg * 0.35F);
		float seg0Y = state.capeLean2 * 0.25F;
		float seg0Z = state.capeLean2 * 0.35F;
		float[] segX = {
			seg0X,
			Mth.sin(wavePhase - 0.85F) * (waveAmpDeg * 0.75F) + speed * 3.2F,
			Mth.sin(wavePhase - 1.70F) * (waveAmpDeg * 0.90F) + speed * 2.8F,
			Mth.sin(wavePhase - 2.55F) * (waveAmpDeg * 1.05F) + speed * 2.4F
		};

		poseStack.pushPose();
		bodyBone.translateAndRotate(poseStack);
		poseStack.translate(0.0F, 0.0F, 2.0F / 16.0F);
		collector.order(1).submitCustomGeometry(
			poseStack,
			RenderTypes.entityCutout(capeTex),
			(rootPose, consumer) -> {
				PoseStack local = LOCAL_POSE_STACK.get();
				local.last().set(rootPose);
				local.scale(1.0F / 16.0F, 1.0F / 16.0F, 1.0F / 16.0F);

				for (int seg = 0; seg < 4; seg++) {
					if (seg == 0) {
						if (Math.abs(seg0Z) > 0.001F) local.last().rotate(Axis.ZP.rotationDegrees(seg0Z));
						if (Math.abs(seg0Y) > 0.001F) local.last().rotate(Axis.YP.rotationDegrees(seg0Y));
					} else {
						local.translate(0.0F, 4.0F, 0.0F);
					}
					local.last().rotate(Axis.XP.rotationDegrees(segX[seg]));

					float x0 = -5.0F, x1 = 5.0F;
					float y0 = 0.0F, y1 = 4.0F;
					float z0 = 0.0F, z1 = 1.0F;
					float v0 = (1.0F + seg * 4.0F) / 32.0F;
					float v1 = (1.0F + (seg + 1) * 4.0F) / 32.0F;
					PoseStack.Pose p = local.last();

					// Outer face (+Z, facing away from player)
					emitQuadRaw(p, consumer, lightCoords,
						x1, y0, z1, x1, y1, z1, x0, y1, z1, x0, y0, z1,
						0.0F, 0.0F, 1.0F, 1.0F / 64.0F, v0, 11.0F / 64.0F, v1);
					// Inner face (-Z, facing player's back)
					emitQuadRaw(p, consumer, lightCoords,
						x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0,
						0.0F, 0.0F, -1.0F, 12.0F / 64.0F, v0, 22.0F / 64.0F, v1);
					// Side edges
					emitQuadRaw(p, consumer, lightCoords,
						x0, y0, z1, x0, y1, z1, x0, y1, z0, x0, y0, z0,
						-1.0F, 0.0F, 0.0F, 0.0F, v0, 1.0F / 64.0F, v1);
					emitQuadRaw(p, consumer, lightCoords,
						x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1,
						1.0F, 0.0F, 0.0F, 11.0F / 64.0F, v0, 12.0F / 64.0F, v1);
					// Top edge on seg 0
					if (seg == 0) {
						emitQuadRaw(p, consumer, lightCoords,
							x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1,
							0.0F, -1.0F, 0.0F, 1.0F / 64.0F, 0.0F, 11.0F / 64.0F, 1.0F / 32.0F);
					}
					// Bottom edge on seg 3
					if (seg == 3) {
						emitQuadRaw(p, consumer, lightCoords,
							x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0,
							0.0F, 1.0F, 0.0F, 11.0F / 64.0F, 0.0F, 21.0F / 64.0F, 1.0F / 32.0F);
					}
				}
			}
		);
		poseStack.popPose();
	}

	private void renderBlockbenchAccessory(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords,
										   AvatarRenderState state, int tickCount, CosmeticaClient.CosmeticaItem item,
										   ModelPart bone, String slotType, int order, boolean animateWings) {
		if (item.modelUrl == null || item.modelUrl.isBlank()) {
			return;
		}
		Identifier tex = CosmeticaClient.getTextureFrame(
			item.id, item.textureUrl, item.frames, item.ticksPerFrame, tickCount, false
		);
		if (tex == null) {
			return;
		}
		BlockbenchModelParser.ParsedModel model = CosmeticaClient.getParsedModel(item.id, item.modelUrl, slotType);
		if (model == null) {
			return;
		}

		poseStack.pushPose();
		bone.translateAndRotate(poseStack);
		if ("left_shoulder".equals(slotType) || "right_shoulder".equals(slotType)) {
			float sx = "left_shoulder".equals(slotType) ? -6.0F / 16.0F : 6.0F / 16.0F;
			float sy = state.isCrouching ? (2.0F / 16.0F) : 0.0F;
			poseStack.translate(sx, sy, 0.0F);
		} else {
			float baseY = resolveBaseY(slotType);
			float ox = (item.offset != null && item.offset.length >= 1) ? (float) item.offset[0] : 0.0F;
			float oy = (item.offset != null && item.offset.length >= 2) ? (float) item.offset[1] : 0.0F;
			float oz = (item.offset != null && item.offset.length >= 3) ? (float) item.offset[2] : 0.0F;
			poseStack.translate(
				ox / 16.0F,
				(baseY - oy) / 16.0F,
				oz / 16.0F
			);
		}
		if (animateWings) {
			float flap = Mth.sin(state.ageInTicks * 0.14F) * 0.06F;
			poseStack.translate(0.0F, flap * 0.25F, 0.0F);
		}

		collector.order(order).submitCustomGeometry(
			poseStack,
			RenderTypes.entityCutout(tex),
			(rootPose, consumer) -> {
				PoseStack local = LOCAL_POSE_STACK.get();
				local.last().set(rootPose);
				local.scale(1.0F / 16.0F, 1.0F / 16.0F, 1.0F / 16.0F);
				local.last().rotate(Axis.ZP.rotationDegrees(180.0F));
				for (BlockbenchModelParser.ElementNode el : model.elements) {
					renderElement(local, consumer, el, model, lightCoords);
				}
			}
		);
		poseStack.popPose();
	}

	private static void renderElement(PoseStack local, VertexConsumer consumer,
									  BlockbenchModelParser.ElementNode el,
									  BlockbenchModelParser.ParsedModel model,
									  int lightCoords) {
		if (el.hasRotation) {
			local.pushPose();
			float ox = el.rotOriginX - model.pivotX;
			float oy = el.rotOriginY - model.pivotY;
			float oz = el.rotOriginZ - model.pivotZ;
			local.translate(ox, oy, oz);
			switch (el.rotAxis) {
				case "x" -> local.last().rotate(Axis.XP.rotationDegrees(el.rotAngleDeg));
				case "y" -> local.last().rotate(Axis.YP.rotationDegrees(el.rotAngleDeg));
				case "z" -> local.last().rotate(Axis.ZP.rotationDegrees(el.rotAngleDeg));
				default -> {}
			}
			local.translate(-ox, -oy, -oz);
		}

		float x0 = Math.min(el.x1, el.x2) - model.pivotX;
		float x1 = Math.max(el.x1, el.x2) - model.pivotX;
		float y0 = Math.min(el.y1, el.y2) - model.pivotY;
		float y1 = Math.max(el.y1, el.y2) - model.pivotY;
		float z0 = Math.min(el.z1, el.z2) - model.pivotZ;
		float z1 = Math.max(el.z1, el.z2) - model.pivotZ;

		float dx = x1 - x0;
		float dy = y1 - y0;
		float dz = z1 - z0;

		PoseStack.Pose pose = local.last();
		for (Map.Entry<String, BlockbenchModelParser.FaceSpec> entry : el.faces.entrySet()) {
			BlockbenchModelParser.FaceSpec f = entry.getValue();
			switch (entry.getKey()) {
				case "north" -> {
					if (dx > 1.0E-4F && dy > 1.0E-4F) {
						emitQuad(pose, consumer, lightCoords,
							x1, y1, z0, x1, y0, z0, x0, y0, z0, x0, y1, z0,
							0.0F, 0.0F, -1.0F, f);
					}
				}
				case "south" -> {
					if (dx > 1.0E-4F && dy > 1.0E-4F) {
						emitQuad(pose, consumer, lightCoords,
							x0, y1, z1, x0, y0, z1, x1, y0, z1, x1, y1, z1,
							0.0F, 0.0F, 1.0F, f);
					}
				}
				case "east" -> {
					if (dy > 1.0E-4F && dz > 1.0E-4F) {
						emitQuad(pose, consumer, lightCoords,
							x1, y1, z1, x1, y0, z1, x1, y0, z0, x1, y1, z0,
							1.0F, 0.0F, 0.0F, f);
					}
				}
				case "west" -> {
					if (dy > 1.0E-4F && dz > 1.0E-4F) {
						emitQuad(pose, consumer, lightCoords,
							x0, y1, z0, x0, y0, z0, x0, y0, z1, x0, y1, z1,
							-1.0F, 0.0F, 0.0F, f);
					}
				}
				case "up" -> {
					if (dx > 1.0E-4F && dz > 1.0E-4F) {
						emitQuad(pose, consumer, lightCoords,
							x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0,
							0.0F, 1.0F, 0.0F, f);
					}
				}
				case "down" -> {
					if (dx > 1.0E-4F && dz > 1.0E-4F) {
						emitQuad(pose, consumer, lightCoords,
							x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1,
							0.0F, -1.0F, 0.0F, f);
					}
				}
				default -> {}
			}
		}

		if (el.hasRotation) {
			local.popPose();
		}
	}

	private static final ThreadLocal<PoseStack> LOCAL_POSE_STACK = ThreadLocal.withInitial(PoseStack::new);

	private static void emitQuad(PoseStack.Pose pose, VertexConsumer consumer, int lightCoords,
								 float x0, float y0, float z0,
								 float x1, float y1, float z1,
								 float x2, float y2, float z2,
								 float x3, float y3, float z3,
								 float nx, float ny, float nz,
								 BlockbenchModelParser.FaceSpec f) {
		float u1 = f.u1(), v1 = f.v1(), u2 = f.u2(), v2 = f.v2();
		float qu0, qv0, qu1, qv1, qu2, qv2, qu3, qv3;
		switch (Math.floorMod(f.rotation() / 90, 4)) {
			case 1 -> { qu0 = u1; qv0 = v2; qu1 = u2; qv1 = v2; qu2 = u2; qv2 = v1; qu3 = u1; qv3 = v1; }
			case 2 -> { qu0 = u2; qv0 = v2; qu1 = u2; qv1 = v1; qu2 = u1; qv2 = v1; qu3 = u1; qv3 = v2; }
			case 3 -> { qu0 = u2; qv0 = v1; qu1 = u1; qv1 = v1; qu2 = u1; qv2 = v2; qu3 = u2; qv3 = v2; }
			default -> { qu0 = u1; qv0 = v1; qu1 = u1; qv1 = v2; qu2 = u2; qv2 = v2; qu3 = u2; qv3 = v1; }
		}

		consumer.addVertex(pose, x0, y0, z0).setColor(255, 255, 255, 255).setUv(qu0, qv0)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
		consumer.addVertex(pose, x1, y1, z1).setColor(255, 255, 255, 255).setUv(qu1, qv1)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
		consumer.addVertex(pose, x2, y2, z2).setColor(255, 255, 255, 255).setUv(qu2, qv2)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
		consumer.addVertex(pose, x3, y3, z3).setColor(255, 255, 255, 255).setUv(qu3, qv3)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
	}

	private static void emitQuadRaw(PoseStack.Pose pose, VertexConsumer consumer, int lightCoords,
									float x0, float y0, float z0,
									float x1, float y1, float z1,
									float x2, float y2, float z2,
									float x3, float y3, float z3,
									float nx, float ny, float nz,
									float u1, float v1, float u2, float v2) {
		consumer.addVertex(pose, x0, y0, z0).setColor(255, 255, 255, 255).setUv(u1, v1)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
		consumer.addVertex(pose, x1, y1, z1).setColor(255, 255, 255, 255).setUv(u1, v2)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
		consumer.addVertex(pose, x2, y2, z2).setColor(255, 255, 255, 255).setUv(u2, v2)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
		consumer.addVertex(pose, x3, y3, z3).setColor(255, 255, 255, 255).setUv(u2, v1)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(lightCoords).setNormal(pose, nx, ny, nz);
	}

	private static @Nullable Identifier resolveCapeTexture(String capeId, int tickCount) {
		if (capeId.startsWith("custom:")) {
			return MagneticCosmeticsManager.getCustomCapeTexture(capeId);
		}
		CosmeticaClient.CosmeticaItem item = CosmeticaClient.getItem(capeId);
		if (item != null && item.textureUrl != null && !item.textureUrl.isBlank()) {
			return CosmeticaClient.getTextureFrame(
				item.id, item.textureUrl, item.frames, item.ticksPerFrame, tickCount, true
			);
		}
		return null;
	}
}
