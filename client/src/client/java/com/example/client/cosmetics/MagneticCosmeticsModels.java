package com.example.client.cosmetics;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;

/**
 * Articulated multi-part 3D models for Magnetic Reworked cosmetics:
 * 4-segment cloth capes, multi-jointed wings, 3D headgear, and orbiting 3D aura particles.
 */
public final class MagneticCosmeticsModels {
	public final CapeRig cape;
	public final WingsRig angelWings;
	public final WingsRig dragonWings;
	public final WingsRig cyberWings;
	public final ModelPart crownHat;
	public final HaloRig haloHat;
	public final ModelPart visorHat;
	public final ModelPart hornsHat;
	public final ModelPart ushankaHat;
	public final AuraRig auraRig;

	public MagneticCosmeticsModels() {
		this.cape = new CapeRig();
		this.angelWings = WingsRig.createAngel();
		this.dragonWings = WingsRig.createDragon();
		this.cyberWings = WingsRig.createCyber();
		this.crownHat = createCrown();
		this.haloHat = new HaloRig();
		this.visorHat = createVisor();
		this.hornsHat = createHorns();
		this.ushankaHat = createUshanka();
		this.auraRig = new AuraRig();
	}

	/**
	 * 4-segment articulated cloth cape mapped to the 128x64 HD texture.
	 */
	public static final class CapeRig {
		public final ModelPart root;
		private final ModelPart seg0;
		private final ModelPart seg1;
		private final ModelPart seg2;
		private final ModelPart seg3;

		public CapeRig() {
			MeshDefinition mesh = new MeshDefinition();
			PartDefinition r = mesh.getRoot();
			// Each 10x4x0.75 cloth segment maps to a 40x15 region on the 128x64 HD texture
			// Using texOffs matching Minecraft's 2x scale (1 model unit = 4 texels here via 128x64 layout)
			PartDefinition p0 = r.addOrReplaceChild("seg0",
				CubeListBuilder.create().texOffs(2, 2).addBox(-5.0F, 0.0F, 0.0F, 10.0F, 4.0F, 0.75F, CubeDeformation.NONE, 4.0F, 3.75F),
				PartPose.offset(0.0F, 0.0F, 2.0F));
			PartDefinition p1 = p0.addOrReplaceChild("seg1",
				CubeListBuilder.create().texOffs(2, 17).addBox(-5.0F, 0.0F, 0.0F, 10.0F, 4.0F, 0.75F, CubeDeformation.NONE, 4.0F, 3.75F),
				PartPose.offset(0.0F, 4.0F, 0.0F));
			PartDefinition p2 = p1.addOrReplaceChild("seg2",
				CubeListBuilder.create().texOffs(2, 32).addBox(-5.0F, 0.0F, 0.0F, 10.0F, 4.0F, 0.75F, CubeDeformation.NONE, 4.0F, 3.75F),
				PartPose.offset(0.0F, 4.0F, 0.0F));
			p2.addOrReplaceChild("seg3",
				CubeListBuilder.create().texOffs(2, 47).addBox(-5.0F, 0.0F, 0.0F, 10.0F, 4.0F, 0.75F, CubeDeformation.NONE, 4.0F, 3.75F),
				PartPose.offset(0.0F, 4.0F, 0.0F));

			this.root = LayerDefinition.create(mesh, 128, 64).bakeRoot();
			this.seg0 = this.root.getChild("seg0");
			this.seg1 = this.seg0.getChild("seg1");
			this.seg2 = this.seg1.getChild("seg2");
			this.seg3 = this.seg2.getChild("seg3");
		}

		public void setupAnim(AvatarRenderState state) {
			this.root.resetPose();
			float speed = Mth.clamp(state.walkAnimationSpeed, 0.0F, 1.25F);
			// Constant angular frequency prevents phase jumps when speed changes
			float wavePhase = state.ageInTicks * 0.14F;

			float baseLeanDeg = 6.0F + Mth.clamp(state.capeLean, 0.0F, 90.0F) * 0.42F + Mth.clamp(state.capeFlap, -4.0F, 22.0F) * 0.40F + speed * 14.0F;
			if (state.isCrouching) {
				baseLeanDeg += 14.0F;
			}
			baseLeanDeg = Mth.clamp(baseLeanDeg, 5.0F, 68.0F);

			float waveAmp = (1.2F + speed * 3.8F) * ((float) Math.PI / 180.0F);

			this.seg0.xRot = baseLeanDeg * ((float) Math.PI / 180.0F) + Mth.sin(wavePhase) * (waveAmp * 0.35F);
			this.seg0.zRot = (state.capeLean2 * 0.35F) * ((float) Math.PI / 180.0F);
			this.seg0.yRot = (state.capeLean2 * 0.25F) * ((float) Math.PI / 180.0F);

			this.seg1.xRot = Mth.sin(wavePhase - 0.85F) * (waveAmp * 0.75F) + speed * 0.056F;
			this.seg2.xRot = Mth.sin(wavePhase - 1.70F) * (waveAmp * 0.90F) + speed * 0.049F;
			this.seg3.xRot = Mth.sin(wavePhase - 2.55F) * (waveAmp * 1.05F) + speed * 0.042F;
		}
	}

	/**
	 * Multi-segment articulated 3D wings (Angel, Dragon, Cyber).
	 */
	public static final class WingsRig {
		public final ModelPart root;
		private final ModelPart leftInner;
		private final ModelPart leftOuter;
		private final ModelPart rightInner;
		private final ModelPart rightOuter;
		private final float restSweepY;
		private final float restTiltZ;

		private WingsRig(ModelPart root, float restSweepY, float restTiltZ) {
			this.root = root;
			this.leftInner = root.getChild("leftInner");
			this.leftOuter = this.leftInner.getChild("leftOuter");
			this.rightInner = root.getChild("rightInner");
			this.rightOuter = this.rightInner.getChild("rightOuter");
			this.restSweepY = restSweepY;
			this.restTiltZ = restTiltZ;
		}

		public static WingsRig createAngel() {
			MeshDefinition mesh = new MeshDefinition();
			PartDefinition r = mesh.getRoot();

			PartDefinition lIn = r.addOrReplaceChild("leftInner",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(0.0F, -1.5F, -0.6F, 7.5F, 2.5F, 1.2F)
					.texOffs(0, 22).addBox(1.0F, 0.8F, -0.35F, 2.2F, 6.8F, 0.7F)
					.texOffs(0, 22).addBox(3.4F, 0.8F, -0.35F, 2.2F, 8.2F, 0.7F)
					.texOffs(0, 44).addBox(5.6F, 0.8F, -0.35F, 2.0F, 9.5F, 0.7F),
				PartPose.offset(1.8F, 2.2F, 2.1F));
			lIn.addOrReplaceChild("leftOuter",
				CubeListBuilder.create()
					.texOffs(0, 44).addBox(0.0F, -1.2F, -0.45F, 8.5F, 2.0F, 0.9F)
					.texOffs(0, 22).addBox(0.8F, 0.5F, -0.3F, 2.1F, 10.2F, 0.6F)
					.texOffs(0, 44).addBox(3.1F, 0.4F, -0.3F, 2.1F, 11.4F, 0.6F)
					.texOffs(0, 44).addBox(5.4F, 0.2F, -0.3F, 2.0F, 9.6F, 0.6F)
					.texOffs(0, 44).addBox(7.2F, 0.0F, -0.25F, 2.4F, 6.2F, 0.5F),
				PartPose.offsetAndRotation(7.2F, -0.4F, 0.0F, 0.0F, -0.22F, -0.18F));

			PartDefinition rIn = r.addOrReplaceChild("rightInner",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(-7.5F, -1.5F, -0.6F, 7.5F, 2.5F, 1.2F)
					.texOffs(0, 22).addBox(-3.2F, 0.8F, -0.35F, 2.2F, 6.8F, 0.7F)
					.texOffs(0, 22).addBox(-5.6F, 0.8F, -0.35F, 2.2F, 8.2F, 0.7F)
					.texOffs(0, 44).addBox(-7.6F, 0.8F, -0.35F, 2.0F, 9.5F, 0.7F),
				PartPose.offset(-1.8F, 2.2F, 2.1F));
			rIn.addOrReplaceChild("rightOuter",
				CubeListBuilder.create()
					.texOffs(0, 44).addBox(-8.5F, -1.2F, -0.45F, 8.5F, 2.0F, 0.9F)
					.texOffs(0, 22).addBox(-2.9F, 0.5F, -0.3F, 2.1F, 10.2F, 0.6F)
					.texOffs(0, 44).addBox(-5.2F, 0.4F, -0.3F, 2.1F, 11.4F, 0.6F)
					.texOffs(0, 44).addBox(-7.4F, 0.2F, -0.3F, 2.0F, 9.6F, 0.6F)
					.texOffs(0, 44).addBox(-9.6F, 0.0F, -0.25F, 2.4F, 6.2F, 0.5F),
				PartPose.offsetAndRotation(-7.2F, -0.4F, 0.0F, 0.0F, 0.22F, 0.18F));

			return new WingsRig(LayerDefinition.create(mesh, 64, 64).bakeRoot(), -0.38F, -0.14F);
		}

		public static WingsRig createDragon() {
			MeshDefinition mesh = new MeshDefinition();
			PartDefinition r = mesh.getRoot();

			PartDefinition lIn = r.addOrReplaceChild("leftInner",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(0.0F, -1.0F, -0.7F, 7.8F, 1.8F, 1.4F)
					.texOffs(0, 22).addBox(0.8F, 0.6F, -0.25F, 6.8F, 7.4F, 0.5F)
					.texOffs(0, 44).addBox(6.8F, -2.0F, -0.6F, 1.2F, 2.4F, 1.2F),
				PartPose.offset(1.6F, 2.5F, 2.1F));
			lIn.addOrReplaceChild("leftOuter",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(0.0F, -0.9F, -0.55F, 9.5F, 1.4F, 1.1F)
					.texOffs(0, 44).addBox(0.5F, 0.2F, -0.5F, 1.1F, 10.5F, 0.9F)
					.texOffs(0, 44).addBox(4.5F, 0.2F, -0.45F, 1.0F, 11.8F, 0.85F)
					.texOffs(0, 22).addBox(0.2F, 0.5F, -0.2F, 8.8F, 9.6F, 0.4F),
				PartPose.offsetAndRotation(7.5F, -0.5F, 0.0F, 0.0F, -0.25F, 0.22F));

			PartDefinition rIn = r.addOrReplaceChild("rightInner",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(-7.8F, -1.0F, -0.7F, 7.8F, 1.8F, 1.4F)
					.texOffs(0, 22).addBox(-7.6F, 0.6F, -0.25F, 6.8F, 7.4F, 0.5F)
					.texOffs(0, 44).addBox(-8.0F, -2.0F, -0.6F, 1.2F, 2.4F, 1.2F),
				PartPose.offset(-1.6F, 2.5F, 2.1F));
			rIn.addOrReplaceChild("rightOuter",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(-9.5F, -0.9F, -0.55F, 9.5F, 1.4F, 1.1F)
					.texOffs(0, 44).addBox(-1.6F, 0.2F, -0.5F, 1.1F, 10.5F, 0.9F)
					.texOffs(0, 44).addBox(-5.5F, 0.2F, -0.45F, 1.0F, 11.8F, 0.85F)
					.texOffs(0, 22).addBox(-9.0F, 0.5F, -0.2F, 8.8F, 9.6F, 0.4F),
				PartPose.offsetAndRotation(-7.5F, -0.5F, 0.0F, 0.0F, 0.25F, -0.22F));

			return new WingsRig(LayerDefinition.create(mesh, 64, 64).bakeRoot(), -0.42F, -0.20F);
		}

		public static WingsRig createCyber() {
			MeshDefinition mesh = new MeshDefinition();
			PartDefinition r = mesh.getRoot();

			PartDefinition lIn = r.addOrReplaceChild("leftInner",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(0.0F, -1.4F, -0.7F, 6.2F, 2.2F, 1.4F)
					.texOffs(0, 44).addBox(1.5F, 1.4F, -0.35F, 5.8F, 1.6F, 0.7F)
					.texOffs(0, 22).addBox(2.2F, 3.8F, -0.35F, 4.6F, 1.5F, 0.7F),
				PartPose.offset(2.0F, 2.0F, 2.2F));
			lIn.addOrReplaceChild("leftOuter",
				CubeListBuilder.create()
					.texOffs(0, 44).addBox(0.4F, -2.2F, -0.35F, 9.2F, 1.8F, 0.7F)
					.texOffs(0, 22).addBox(1.0F, 0.5F, -0.3F, 7.6F, 1.7F, 0.6F)
					.texOffs(0, 44).addBox(1.6F, 3.0F, -0.3F, 5.8F, 1.5F, 0.6F),
				PartPose.offsetAndRotation(6.0F, -0.2F, 0.0F, 0.0F, -0.18F, -0.26F));

			PartDefinition rIn = r.addOrReplaceChild("rightInner",
				CubeListBuilder.create()
					.texOffs(0, 0).addBox(-6.2F, -1.4F, -0.7F, 6.2F, 2.2F, 1.4F)
					.texOffs(0, 44).addBox(-7.3F, 1.4F, -0.35F, 5.8F, 1.6F, 0.7F)
					.texOffs(0, 22).addBox(-6.8F, 3.8F, -0.35F, 4.6F, 1.5F, 0.7F),
				PartPose.offset(-2.0F, 2.0F, 2.2F));
			rIn.addOrReplaceChild("rightOuter",
				CubeListBuilder.create()
					.texOffs(0, 44).addBox(-9.6F, -2.2F, -0.35F, 9.2F, 1.8F, 0.7F)
					.texOffs(0, 22).addBox(-8.6F, 0.5F, -0.3F, 7.6F, 1.7F, 0.6F)
					.texOffs(0, 44).addBox(-7.4F, 3.0F, -0.3F, 5.8F, 1.5F, 0.6F),
				PartPose.offsetAndRotation(-6.0F, -0.2F, 0.0F, 0.0F, 0.18F, 0.26F));

			return new WingsRig(LayerDefinition.create(mesh, 64, 64).bakeRoot(), -0.34F, -0.10F);
		}

		public void setupAnim(AvatarRenderState state) {
			this.root.resetPose();
			this.leftInner.resetPose();
			this.leftOuter.resetPose();
			this.rightInner.resetPose();
			this.rightOuter.resetPose();

			boolean flying = state.pose == Pose.FALL_FLYING || state.fallFlyingTimeInTicks > 0.5F;
			float speed = Mth.clamp(state.walkAnimationSpeed, 0.0F, 1.5F);
			float jumpBoost = Mth.clamp(Math.abs(state.capeFlap) * 0.015F, 0.0F, 0.35F);

			float flapFreq = flying ? 0.42F : (0.12F + speed * 0.18F + jumpBoost * 0.4F);
			float flapAmp = flying ? 0.52F : (0.11F + speed * 0.18F + jumpBoost);
			float flap = Mth.sin(state.ageInTicks * flapFreq) * flapAmp;
			float outerLag = Mth.sin(state.ageInTicks * flapFreq - 0.75F) * (flapAmp * 0.75F);

			this.leftInner.yRot = this.restSweepY + flap;
			this.leftInner.zRot = this.restTiltZ + flap * 0.22F;
			this.leftOuter.yRot = -0.22F + outerLag;

			this.rightInner.yRot = -this.restSweepY - flap;
			this.rightInner.zRot = -this.restTiltZ - flap * 0.22F;
			this.rightOuter.yRot = 0.22F - outerLag;
		}
	}

	public static final class HaloRig {
		public final ModelPart root;

		public HaloRig() {
			MeshDefinition mesh = new MeshDefinition();
			PartDefinition r = mesh.getRoot();
			PartDefinition ring = r.addOrReplaceChild("ring", CubeListBuilder.create(), PartPose.offset(0.0F, -11.2F, 0.0F));
			int segments = 8;
			float radius = 4.8F;
			for (int i = 0; i < segments; i++) {
				float angle = (float) (i * (Math.PI * 2.0 / segments));
				float x = Mth.cos(angle) * radius;
				float z = Mth.sin(angle) * radius;
				ring.addOrReplaceChild("seg_" + i,
					CubeListBuilder.create().texOffs(0, 44).addBox(-1.6F, -0.45F, -0.45F, 3.2F, 0.9F, 0.9F),
					PartPose.offsetAndRotation(x, 0.0F, z, 0.0F, -angle + (float) (Math.PI * 0.5), 0.0F));
			}
			this.root = LayerDefinition.create(mesh, 64, 64).bakeRoot();
		}

		public void setupAnim(AvatarRenderState state) {
			this.root.resetPose();
			this.root.y = Mth.sin(state.ageInTicks * 0.08F) * 0.45F;
			this.root.yRot = state.ageInTicks * 0.045F;
			this.root.zRot = Mth.sin(state.ageInTicks * 0.05F) * 0.06F;
		}
	}

	public static final class AuraRig {
		public final ModelPart root;
		private final ModelPart[] orbs = new ModelPart[8];

		public AuraRig() {
			MeshDefinition mesh = new MeshDefinition();
			PartDefinition r = mesh.getRoot();
			for (int i = 0; i < 8; i++) {
				int texY = (i % 2 == 0) ? 0 : 22;
				r.addOrReplaceChild("orb_" + i,
					CubeListBuilder.create().texOffs(0, texY).addBox(-0.85F, -0.85F, -0.85F, 1.7F, 1.7F, 1.7F),
					PartPose.ZERO);
			}
			this.root = LayerDefinition.create(mesh, 64, 64).bakeRoot();
			for (int i = 0; i < 8; i++) {
				this.orbs[i] = this.root.getChild("orb_" + i);
			}
		}

		public void setupAnim(AvatarRenderState state) {
			float t = state.ageInTicks;
			float speedBoost = 1.0F + Mth.clamp(state.walkAnimationSpeed, 0.0F, 1.5F) * 0.6F;
			for (int i = 0; i < 8; i++) {
				boolean lowerRing = i < 4;
				float baseAngle = (float) ((i % 4) * (Math.PI * 0.5));
				float dir = lowerRing ? 1.0F : -1.25F;
				float angle = baseAngle + t * 0.075F * dir * speedBoost;
				float radius = lowerRing ? 11.2F : 9.4F;
				float baseY = lowerRing ? 20.5F : 8.5F;

				ModelPart orb = this.orbs[i];
				orb.resetPose();
				orb.x = Mth.cos(angle) * radius;
				orb.z = Mth.sin(angle) * radius;
				orb.y = baseY + Mth.sin(t * 0.12F + i * 1.1F) * 1.8F;
				orb.yRot = angle * 1.5F;
				orb.xRot = t * 0.08F + i;
			}
		}
	}

	private static ModelPart createCrown() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();
		PartDefinition crown = r.addOrReplaceChild("crown",
			CubeListBuilder.create()
				.texOffs(0, 0).addBox(-4.4F, -9.2F, -4.4F, 8.8F, 1.8F, 8.8F)
				// Front 3 spikes
				.texOffs(0, 22).addBox(-4.2F, -11.4F, -4.3F, 1.6F, 2.2F, 1.4F)
				.texOffs(0, 44).addBox(-1.0F, -12.4F, -4.5F, 2.0F, 3.2F, 1.5F)
				.texOffs(0, 22).addBox(2.6F, -11.4F, -4.3F, 1.6F, 2.2F, 1.4F)
				// Side & back spikes
				.texOffs(0, 22).addBox(-4.3F, -11.2F, -0.8F, 1.4F, 2.0F, 1.6F)
				.texOffs(0, 22).addBox(2.9F, -11.2F, -0.8F, 1.4F, 2.0F, 1.6F)
				.texOffs(0, 22).addBox(-4.2F, -11.4F, 2.9F, 1.6F, 2.2F, 1.4F)
				.texOffs(0, 44).addBox(-1.0F, -11.8F, 3.0F, 2.0F, 2.6F, 1.4F)
				.texOffs(0, 22).addBox(2.6F, -11.4F, 2.9F, 1.6F, 2.2F, 1.4F),
			PartPose.ZERO);
		crown.addOrReplaceChild("gem",
			CubeListBuilder.create().texOffs(0, 44).addBox(-0.8F, -10.8F, -4.9F, 1.6F, 1.6F, 0.8F),
			PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64).bakeRoot();
	}

	private static ModelPart createVisor() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();
		r.addOrReplaceChild("visor",
			CubeListBuilder.create()
				// Glowing front lens
				.texOffs(0, 22).addBox(-4.4F, -5.2F, -4.8F, 8.8F, 2.2F, 1.0F)
				// Top dark bridge
				.texOffs(0, 0).addBox(-4.6F, -5.8F, -4.6F, 9.2F, 0.9F, 1.2F)
				// Temple arms wrapping around head
				.texOffs(0, 0).addBox(-4.7F, -5.2F, -4.2F, 0.7F, 1.4F, 6.2F)
				.texOffs(0, 0).addBox(4.0F, -5.2F, -4.2F, 0.7F, 1.4F, 6.2F)
				// Glowing side nodes
				.texOffs(0, 44).addBox(-4.9F, -5.3F, -1.5F, 0.8F, 1.6F, 1.6F)
				.texOffs(0, 44).addBox(4.1F, -5.3F, -1.5F, 0.8F, 1.6F, 1.6F),
			PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64).bakeRoot();
	}

	private static ModelPart createHorns() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();

		PartDefinition lBase = r.addOrReplaceChild("leftHornBase",
			CubeListBuilder.create().texOffs(0, 0).addBox(-1.1F, -2.5F, -1.1F, 2.2F, 3.0F, 2.2F),
			PartPose.offsetAndRotation(3.4F, -7.6F, -0.6F, 0.25F, 0.0F, 0.42F));
		PartDefinition lMid = lBase.addOrReplaceChild("leftHornMid",
			CubeListBuilder.create().texOffs(0, 22).addBox(-0.85F, -3.0F, -0.85F, 1.7F, 3.2F, 1.7F),
			PartPose.offsetAndRotation(0.1F, -2.4F, 0.0F, 0.32F, 0.0F, -0.22F));
		lMid.addOrReplaceChild("leftHornTip",
			CubeListBuilder.create().texOffs(0, 44).addBox(-0.55F, -2.8F, -0.55F, 1.1F, 3.0F, 1.1F),
			PartPose.offsetAndRotation(0.0F, -2.8F, 0.0F, 0.28F, 0.0F, -0.35F));

		PartDefinition rBase = r.addOrReplaceChild("rightHornBase",
			CubeListBuilder.create().texOffs(0, 0).addBox(-1.1F, -2.5F, -1.1F, 2.2F, 3.0F, 2.2F),
			PartPose.offsetAndRotation(-3.4F, -7.6F, -0.6F, 0.25F, 0.0F, -0.42F));
		PartDefinition rMid = rBase.addOrReplaceChild("rightHornMid",
			CubeListBuilder.create().texOffs(0, 22).addBox(-0.85F, -3.0F, -0.85F, 1.7F, 3.2F, 1.7F),
			PartPose.offsetAndRotation(-0.1F, -2.4F, 0.0F, 0.32F, 0.0F, 0.22F));
		rMid.addOrReplaceChild("rightHornTip",
			CubeListBuilder.create().texOffs(0, 44).addBox(-0.55F, -2.8F, -0.55F, 1.1F, 3.0F, 1.1F),
			PartPose.offsetAndRotation(0.0F, -2.8F, 0.0F, 0.28F, 0.0F, 0.35F));

		return LayerDefinition.create(mesh, 64, 64).bakeRoot();
	}

	private static ModelPart createUshanka() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();
		r.addOrReplaceChild("ushanka",
			CubeListBuilder.create()
				// Crown cap
				.texOffs(0, 0).addBox(-4.6F, -9.8F, -4.6F, 9.2F, 3.6F, 9.2F)
				// Fur front visor flap
				.texOffs(0, 22).addBox(-4.7F, -9.2F, -5.3F, 9.4F, 3.2F, 1.2F)
				// Fur back neck flap
				.texOffs(0, 22).addBox(-4.7F, -7.6F, 4.1F, 9.4F, 2.8F, 1.1F)
				// Left earflap + tie
				.texOffs(0, 22).addBox(4.1F, -8.2F, -2.2F, 1.3F, 6.2F, 4.4F)
				.texOffs(0, 44).addBox(4.3F, -2.0F, -0.8F, 0.9F, 1.8F, 1.6F)
				// Right earflap + tie
				.texOffs(0, 22).addBox(-5.4F, -8.2F, -2.2F, 1.3F, 6.2F, 4.4F)
				.texOffs(0, 44).addBox(-5.2F, -2.0F, -0.8F, 0.9F, 1.8F, 1.6F),
			PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64).bakeRoot();
	}
}
