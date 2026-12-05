package com.example.client.modules.visual;

import com.example.bridge.LauncherBridge;
import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.ui.MagneticTheme;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Kill Effects – client-side death clones for <b>other</b> players.
 *
 * <p>When a remote {@link AbstractClientPlayer} dies, the vanilla corpse (fall-over + red tint) is hidden
 * ({@code KillEffectHideMixin}) and a lightweight clone is spawned from a snapshot of its
 * {@link AvatarRenderState} (position, yaw/pitch, skin incl. slim/wide model, cape, armor and the Cosmetica
 * layer – it is rendered by the stock {@code AvatarRenderer}, so every layer stays compatible).</p>
 *
 * <ul>
 *   <li><b>Angel</b> – the clone rises with eased acceleration, arms spread, head tilted up, wrapped in an
 *   accent glow shell with a halo and rising soul wisps, fading out at the end.</li>
 *   <li><b>Black Hole</b> – a pulsing singularity with an accretion disk opens above the body, which is spun
 *   in a spiral, shrunk to nothing and swallowed; the hole collapses with a flash and a particle burst.</li>
 * </ul>
 *
 * <p>Allocation-free per frame: effects, particles, pose objects and vertex buffers are pooled; the only
 * allocation happens once per death (the render-state snapshot). Rendering goes through the vanilla
 * submit pipeline (entity renderer + {@code submitCustomGeometry}), so it works with Sodium and Iris on
 * both 26.1.2 and 26.3.</p>
 */
public final class DeathCloneManager {
	public static final String MODE_ANGEL = "ANGEL";
	public static final String MODE_BLACK_HOLE = "BLACK_HOLE";

	private static final int MAX_EFFECTS = 8;
	private static final int MAX_PARTICLES = 72;
	private static final int FRESH_DEATH_TICKS = 10;
	private static final double MAX_DIST_SQ = 128.0 * 128.0;
	private static final int FULL_BRIGHT = 0x00F000F0;
	private static final float BH_CENTER_HEIGHT = 2.35F;

	private static final Identifier GLOW_TEX = Identifier.fromNamespaceAndPath("magnetic-client", "visual/kill_fx_glow");
	private static final Identifier WHITE_TEX = Identifier.fromNamespaceAndPath("magnetic-client", "visual/kill_fx_white");

	private static final Effect[] EFFECTS = new Effect[MAX_EFFECTS];
	/** Entity ids of dead players currently replaced by a clone (corpse hidden). */
	private static final IntOpenHashSet HIDDEN = new IntOpenHashSet();
	private static final Mesh ADDITIVE = new Mesh();
	private static final Mesh DARK = new Mesh();
	private static final SubmitNodeCollector.CustomGeometryRenderer ADDITIVE_RENDERER = (pose, consumer) -> ADDITIVE.emit(pose, consumer);
	private static final SubmitNodeCollector.CustomGeometryRenderer DARK_RENDERER = (pose, consumer) -> DARK.emit(pose, consumer);

	static {
		for (int i = 0; i < MAX_EFFECTS; i++) {
			EFFECTS[i] = new Effect();
		}
	}

	private static boolean registered = false;
	private static boolean texturesReady = false;
	private static long lastFrameNs = 0L;
	private static float timeSec = 0.0F;
	private static int rng = 0x9E3779B9;

	private DeathCloneManager() {
	}

	public static synchronized void register() {
		if (registered) {
			return;
		}
		registered = true;
		LevelRenderEvents.COLLECT_SUBMITS.register(DeathCloneManager::onCollectSubmits);
		ClientTickEvents.END_CLIENT_TICK.register(DeathCloneManager::onClientTick);
	}

	// ───────────────────────────── Effect pool ─────────────────────────────

	private static final class Effect {
		boolean active;
		boolean blackHole;
		int entityId;
		float age;
		float duration;
		float lifetime;
		@Nullable AvatarRenderState state;
		final KillEffectPose pose = new KillEffectPose();
		double x, y, z;
		double cx, cy, cz;
		float yaw;
		float spiralPhase;
		int baseLight;
		boolean burstDone;
		float spawnAcc;
		// particles
		int pCount;
		final byte[] kind = new byte[MAX_PARTICLES];
		final float[] px = new float[MAX_PARTICLES];
		final float[] py = new float[MAX_PARTICLES];
		final float[] pz = new float[MAX_PARTICLES];
		final float[] vx = new float[MAX_PARTICLES];
		final float[] vy = new float[MAX_PARTICLES];
		final float[] vz = new float[MAX_PARTICLES];
		final float[] life = new float[MAX_PARTICLES];
		final float[] maxLife = new float[MAX_PARTICLES];
		final float[] size = new float[MAX_PARTICLES];

		void release() {
			if (this.state != null) {
				((KillEffectStateAccess) this.state).magnetic$setKillPose(null);
			}
			this.state = null;
			this.active = false;
			this.pCount = 0;
		}
	}

	private static final byte P_RISE = 0;
	private static final byte P_SPIRAL = 1;
	private static final byte P_BURST = 2;

	// ───────────────────────────── Detection (render thread) ─────────────────────────────

	/**
	 * Called from {@code EntityRenderer.shouldRender} for every entity each frame (before culling).
	 * Spawns a clone on a fresh death of another player and hides the vanilla corpse while it plays.
	 */
	public static boolean shouldHide(Entity entity) {
		if (!(entity instanceof AbstractClientPlayer player) || !player.isDeadOrDying()) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		if (player == mc.player) {
			return false;
		}
		int id = player.getId();
		if (HIDDEN.contains(id)) {
			return true;
		}
		if (!MagneticModules.isEnabled(ModuleId.KILL_EFFECTS) || player.deathTime > FRESH_DEATH_TICKS) {
			return false;
		}
		if (mc.player != null && player.distanceToSqr(mc.player) > MAX_DIST_SQ) {
			return false;
		}
		if (spawn(mc, player)) {
			HIDDEN.add(id);
			return true;
		}
		return false;
	}

	/** 20 Hz housekeeping: un-hide players that respawned / despawned. */
	private static void onClientTick(Minecraft mc) {
		if (HIDDEN.isEmpty()) {
			return;
		}
		if (mc.level == null) {
			HIDDEN.clear();
			for (Effect e : EFFECTS) {
				e.release();
			}
			return;
		}
		IntIterator it = HIDDEN.iterator();
		while (it.hasNext()) {
			int id = it.nextInt();
			Entity e = mc.level.getEntity(id);
			if (!(e instanceof AbstractClientPlayer p) || p.isRemoved() || !p.isDeadOrDying()) {
				it.remove();
			}
		}
	}

	private static boolean spawn(Minecraft mc, AbstractClientPlayer player) {
		EntityRenderState raw;
		try {
			EntityRenderer<? super AbstractClientPlayer, ?> renderer = mc.getEntityRenderDispatcher().getRenderer(player);
			raw = renderer.createRenderState(player, 1.0F);
		} catch (Throwable t) {
			return false;
		}
		if (!(raw instanceof AvatarRenderState state)) {
			return false;
		}
		Effect fx = acquire();
		var cfg = MagneticModules.config();
		fx.active = true;
		fx.blackHole = MODE_BLACK_HOLE.equals(cfg.killEffectsMode);
		fx.entityId = player.getId();
		fx.age = 0.0F;
		fx.duration = Mth.clamp(cfg.killEffectsDuration, 1.0F, 3.0F);
		fx.lifetime = fx.duration + (fx.blackHole ? 0.7F : 1.1F);
		fx.x = state.x;
		fx.y = state.y;
		fx.z = state.z;
		fx.cx = state.x;
		fx.cy = state.y + BH_CENTER_HEIGHT;
		fx.cz = state.z;
		fx.yaw = state.bodyRot;
		fx.spiralPhase = (float) Math.toRadians(-state.bodyRot - 90.0F);
		fx.baseLight = state.lightCoords;
		fx.burstDone = false;
		fx.spawnAcc = 0.0F;
		fx.pCount = 0;
		fx.pose.reset();

		// Clean living pose: no death roll, red tint, name tag, shadow, crouch, flight, etc.
		state.deathTime = 0.0F;
		state.hasRedOverlay = false;
		state.isInvisible = false;
		state.isInvisibleToPlayer = false;
		state.isSpectator = false;
		state.nameTag = null;
		state.scoreText = null;
		state.leashStates = null;
		state.shadowPieces.clear();
		state.shadowRadius = 0.0F;
		state.displayFireAnimation = false;
		state.outlineColor = 0;
		state.pose = Pose.STANDING;
		state.bedOrientation = null;
		state.isCrouching = false;
		state.swimAmount = 0.0F;
		state.isFallFlying = false;
		state.isUsingItem = false;
		state.isAutoSpinAttack = false;
		state.isFullyFrozen = false;
		state.isUpsideDown = false;
		state.walkAnimationSpeed = 0.0F;
		state.yRot = 0.0F;
		state.xRot = 0.0F;
		((KillEffectStateAccess) state).magnetic$setKillPose(fx.pose);
		fx.state = state;

		if (cfg.killEffectsSound && mc.level != null) {
			if (fx.blackHole) {
				play(mc, fx.cx, fx.cy, fx.cz, SoundEvents.BEACON_DEACTIVATE, 0.45F, 0.6F);
				play(mc, fx.cx, fx.cy, fx.cz, SoundEvents.PORTAL_AMBIENT, 0.18F, 1.6F);
			} else {
				play(mc, fx.x, fx.y + 1.0, fx.z, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.55F, 1.55F);
				play(mc, fx.x, fx.y + 1.0, fx.z, SoundEvents.AMETHYST_BLOCK_CHIME, 0.9F, 1.25F);
			}
		}
		return true;
	}

	private static void play(Minecraft mc, double x, double y, double z, SoundEvent sound, float volume, float pitch) {
		try {
			mc.level.playLocalSound(x, y, z, sound, SoundSource.PLAYERS, volume, pitch, false);
		} catch (Throwable ignored) {
		}
	}

	private static Effect acquire() {
		Effect oldest = EFFECTS[0];
		for (Effect e : EFFECTS) {
			if (!e.active) {
				return e;
			}
			if (e.age / e.lifetime > oldest.age / oldest.lifetime) {
				oldest = e;
			}
		}
		HIDDEN.remove(oldest.entityId);
		oldest.release();
		return oldest;
	}

	// ───────────────────────────── Frame ─────────────────────────────

	private static void onCollectSubmits(LevelRenderContext ctx) {
		long now = System.nanoTime();
		float dt = lastFrameNs == 0L ? 0.0F : Mth.clamp((now - lastFrameNs) / 1_000_000_000.0F, 0.0F, 0.1F);
		lastFrameNs = now;
		boolean any = false;
		for (Effect e : EFFECTS) {
			if (e.active) {
				any = true;
				break;
			}
		}
		if (!any) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return;
		}
		timeSec = (timeSec + dt) % 10_000.0F;
		var cfg = MagneticModules.config();
		boolean particles = cfg.killEffectsParticles;
		int color = 0xFF000000 | (cfg.killEffectsSyncAccent
			? MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState())
			: cfg.killEffectsColor);
		CameraRenderState camera = ctx.levelState().cameraRenderState;
		Vec3 cam = camera.pos;
		PoseStack poseStack = ctx.poseStack();
		SubmitNodeCollector collector = ctx.submitNodeCollector();
		EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();

		ADDITIVE.reset();
		DARK.reset();
		for (Effect e : EFFECTS) {
			if (!e.active) {
				continue;
			}
			e.age += dt;
			if (e.age >= e.lifetime || e.state == null) {
				HIDDEN.remove(e.entityId);
				e.release();
				continue;
			}
			float t = Mth.clamp(e.age / e.duration, 0.0F, 1.0F);
			if (e.blackHole) {
				updateBlackHole(mc, e, t, dt, particles, cfg.killEffectsSound);
			} else {
				updateAngel(e, t, dt, particles);
			}
			simulateParticles(e, dt);

			// Clone (stock avatar renderer → skin, cape, armor, Cosmetica layer)
			AvatarRenderState s = e.state;
			boolean cloneVisible = t < 1.0F && s.scale > 0.01F && e.pose.alpha > 0.01F;
			if (cloneVisible) {
				s.ageInTicks += dt * 20.0F;
				try {
					dispatcher.submit(s, camera, s.x - cam.x, s.y - cam.y, s.z - cam.z, poseStack, collector);
					if (!e.blackHole) {
						submitGlowShell(dispatcher, e, color, t, cam, poseStack, collector);
					}
				} catch (Throwable ignored) {
					// a misbehaving third-party layer must never crash the level renderer
				}
			}
			if (e.blackHole) {
				buildBlackHole(e, t, color, cam);
			} else {
				buildAngel(e, t, color, cam);
			}
			buildParticles(e, color, cam);
		}

		if (ADDITIVE.vertexCount == 0 && DARK.vertexCount == 0) {
			return;
		}
		ensureTextures(mc);
		if (!texturesReady) {
			return;
		}
		poseStack.pushPose();
		if (DARK.vertexCount > 0) {
			collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(WHITE_TEX), DARK_RENDERER);
		}
		if (ADDITIVE.vertexCount > 0) {
			collector.submitCustomGeometry(poseStack, RenderTypes.eyes(GLOW_TEX), ADDITIVE_RENDERER);
		}
		poseStack.popPose();
	}

	// ───────────────────────────── Angel ─────────────────────────────

	private static void updateAngel(Effect e, float t, float dt, boolean particles) {
		AvatarRenderState s = e.state;
		float lift = 0.22F * smooth(Mth.clamp(t / 0.15F, 0.0F, 1.0F)) + 5.4F * t * t;
		s.x = e.x;
		s.y = e.y + lift;
		s.z = e.z;
		s.bodyRot = e.yaw + Mth.sin(e.age * 1.3F) * 4.0F;
		s.scale = 1.0F;
		s.lightCoords = FULL_BRIGHT;
		float open = easeOutCubic(Mth.clamp(t / 0.35F, 0.0F, 1.0F));
		KillEffectPose p = e.pose;
		p.armRoll = (float) Math.toRadians(72.0) * open + Mth.sin(e.age * 3.1F) * 0.04F * open;
		p.armPitch = -0.12F * open;
		p.headPitch = (float) Math.toRadians(-28.0) * easeOutCubic(Mth.clamp(t / 0.3F, 0.0F, 1.0F));
		p.legPitch = 0.14F * open;
		p.legClose = -0.06F * open;
		p.alpha = t < 0.55F ? 1.0F : 1.0F - easeInQuad((t - 0.55F) / 0.45F);
		p.translucent = true;
		p.hideLayers = p.alpha < 0.5F;

		if (particles && t < 0.9F) {
			e.spawnAcc += dt * 38.0F;
			while (e.spawnAcc >= 1.0F) {
				e.spawnAcc -= 1.0F;
				int i = allocParticle(e);
				if (i < 0) {
					break;
				}
				float a = rand() * Mth.TWO_PI;
				float r = 0.25F + rand() * 0.45F;
				e.kind[i] = P_RISE;
				e.px[i] = (float) (s.x + Mth.cos(a) * r);
				e.py[i] = (float) (s.y + rand() * 1.9F);
				e.pz[i] = (float) (s.z + Mth.sin(a) * r);
				e.vx[i] = -Mth.sin(a) * 0.35F;
				e.vy[i] = 0.9F + rand() * 0.9F;
				e.vz[i] = Mth.cos(a) * 0.35F;
				e.maxLife[i] = 0.8F + rand() * 0.7F;
				e.life[i] = e.maxLife[i];
				e.size[i] = 0.09F + rand() * 0.13F;
			}
		}
	}

	private static void submitGlowShell(EntityRenderDispatcher dispatcher, Effect e, int color, float t, Vec3 cam,
										PoseStack poseStack, SubmitNodeCollector collector) {
		AvatarRenderState s = e.state;
		float intensity = Mth.clamp(t / 0.2F, 0.0F, 1.0F) * e.pose.alpha * 0.55F;
		if (intensity < 0.02F || !texturesReady) {
			return;
		}
		EntityRenderer<?, ?> renderer = dispatcher.getRenderer(s);
		if (!(renderer instanceof LivingEntityRenderer<?, ?, ?> living)) {
			return;
		}
		@SuppressWarnings("unchecked")
		Model<AvatarRenderState> model = (Model<AvatarRenderState>) (Object) living.getModel();
		// Additive "eyes" pass: scale RGB by intensity (alpha is not used by the additive blend)
		int glow = 0xFF000000
			| (Math.round(((color >> 16) & 0xFF) * intensity) << 16)
			| (Math.round(((color >> 8) & 0xFF) * intensity) << 8)
			| Math.round((color & 0xFF) * intensity);
		float breathe = 1.055F + 0.015F * Mth.sin(e.age * 6.0F);
		poseStack.pushPose();
		// Same transform chain as LivingEntityRenderer.submit + AvatarRenderer.scale
		poseStack.translate(s.x - cam.x, s.y - cam.y, s.z - cam.z);
		poseStack.scale(s.scale, s.scale, s.scale);
		poseStack.last().rotate(Axis.YP.rotationDegrees(180.0F - s.bodyRot));
		poseStack.scale(-1.0F, -1.0F, 1.0F);
		poseStack.scale(0.9375F, 0.9375F, 0.9375F);
		poseStack.translate(0.0F, -1.501F, 0.0F);
		poseStack.translate(0.0F, 0.55F, 0.0F);
		poseStack.scale(breathe, breathe * 0.985F + 0.015F, breathe);
		poseStack.translate(0.0F, -0.55F, 0.0F);
		McCompat.submitModel(collector, model, s, poseStack, RenderTypes.eyes(WHITE_TEX), FULL_BRIGHT, OverlayTexture.NO_OVERLAY, glow);
		poseStack.popPose();
	}

	private static void buildAngel(Effect e, float t, int color, Vec3 cam) {
		AvatarRenderState s = e.state;
		float a = e.pose.alpha;
		if (t >= 1.0F || a <= 0.01F) {
			return;
		}
		float rx = (float) (s.x - cam.x);
		float ry = (float) (s.y - cam.y);
		float rz = (float) (s.z - cam.z);
		float ramp = Mth.clamp(t / 0.2F, 0.0F, 1.0F);
		// Soft aura around the body
		billboard(rx, ry + 1.0F, rz, 2.9F, withAlpha(color, 0.30F * ramp * a));
		billboard(rx, ry + 1.05F, rz, 1.5F, withAlpha(lerpColor(color, 0xFFFFFFFF, 0.6F), 0.22F * ramp * a));
		// Halo above the head
		float haloY = ry + 2.12F + 0.03F * Mth.sin(e.age * 4.0F);
		int haloCol = lerpColor(color, 0xFFFFF3C4, 0.45F);
		flatRing(rx, haloY, rz, 0.20F, 0.30F, 0.0F, withAlpha(haloCol, 0.95F * ramp * a), withAlpha(haloCol, 0.0F), 0.0F, 28);
		flatRing(rx, haloY, rz, 0.13F, 0.20F, 0.0F, withAlpha(haloCol, 0.0F), withAlpha(haloCol, 0.95F * ramp * a), 0.0F, 28);
		// Column of light under the body
		billboard(rx, ry + 0.05F, rz, 1.1F, withAlpha(color, 0.25F * ramp * a));
	}

	// ───────────────────────────── Black Hole ─────────────────────────────

	private static final float BH_SPIRAL_START = 0.06F;
	private static final float BH_SPIRAL_END = 0.78F;
	private static final float BH_COLLAPSE_END = 0.9F;
	private static final float BH_FLASH_START = 0.88F;

	private static void updateBlackHole(Minecraft mc, Effect e, float t, float dt, boolean particles, boolean sound) {
		AvatarRenderState s = e.state;
		KillEffectPose p = e.pose;
		float u = Mth.clamp((t - BH_SPIRAL_START) / (BH_SPIRAL_END - BH_SPIRAL_START), 0.0F, 1.0F);
		float ue = (float) Math.pow(u, 1.6);
		float h = 1.3F * (float) Math.pow(Mth.sin((float) Math.PI * Math.min(1.0F, u * 1.15F)), 0.9) * (1.0F - u);
		float startDrop = BH_CENTER_HEIGHT - 1.0F; // body centre starts 1 block above the feet
		float vert = -startDrop * (1.0F - ue);
		float theta = e.spiralPhase + Mth.TWO_PI * 2.4F * ue;
		float scale = (float) Math.pow(1.0F - u, 1.4);
		double centerX = e.cx + Mth.cos(theta) * h;
		double centerY = e.cy + vert;
		double centerZ = e.cz + Mth.sin(theta) * h;
		s.scale = Math.max(0.0F, scale);
		s.x = centerX;
		s.y = centerY - 0.95F * s.scale;
		s.z = centerZ;
		s.bodyRot = e.yaw + (float) Math.toDegrees(theta - e.spiralPhase) * 1.3F;
		s.lightCoords = e.baseLight;
		float flail = Math.min(1.0F, u * 3.0F);
		p.armRoll = (float) Math.toRadians(40.0 + 30.0 * Mth.sin(e.age * 9.0F)) * flail;
		p.armPitch = -0.6F * Mth.sin(e.age * 7.0F) * flail;
		p.headPitch = 0.35F * Mth.sin(e.age * 5.0F) * flail;
		p.legPitch = 0.3F * Mth.sin(e.age * 8.0F) * flail;
		p.legClose = 0.08F * flail;
		p.alpha = 1.0F;
		p.translucent = false;
		p.hideLayers = false;

		if (particles && t < BH_SPIRAL_END) {
			e.spawnAcc += dt * 46.0F;
			while (e.spawnAcc >= 1.0F) {
				e.spawnAcc -= 1.0F;
				int i = allocParticle(e);
				if (i < 0) {
					break;
				}
				e.kind[i] = P_SPIRAL;
				e.px[i] = 1.6F + rand() * 1.4F;             // start radius
				e.py[i] = (rand() - 0.5F) * 1.6F;           // start height offset
				e.pz[i] = rand() * Mth.TWO_PI;              // start angle
				e.vx[i] = 4.0F + rand() * 3.0F;             // angular speed (rad over lifetime)
				e.maxLife[i] = 0.7F + rand() * 0.6F;
				e.life[i] = e.maxLife[i];
				e.size[i] = 0.07F + rand() * 0.09F;
			}
		}
		if (!e.burstDone && t >= BH_FLASH_START) {
			e.burstDone = true;
			if (sound) {
				play(mc, e.cx, e.cy, e.cz, SoundEvents.ENDERMAN_TELEPORT, 0.4F, 0.55F);
			}
			if (particles) {
				for (int n = 0; n < 40; n++) {
					int i = allocParticle(e);
					if (i < 0) {
						break;
					}
					float th = rand() * Mth.TWO_PI;
					float ph = (rand() - 0.5F) * 1.2F;
					float sp = 3.5F + rand() * 4.0F;
					e.kind[i] = P_BURST;
					e.px[i] = (float) e.cx;
					e.py[i] = (float) e.cy;
					e.pz[i] = (float) e.cz;
					e.vx[i] = Mth.cos(th) * Mth.cos(ph) * sp;
					e.vy[i] = Mth.sin(ph) * sp;
					e.vz[i] = Mth.sin(th) * Mth.cos(ph) * sp;
					e.maxLife[i] = 0.45F + rand() * 0.45F;
					e.life[i] = e.maxLife[i];
					e.size[i] = 0.08F + rand() * 0.12F;
				}
			}
		}
	}

	private static void buildBlackHole(Effect e, float t, int color, Vec3 cam) {
		float rx = (float) (e.cx - cam.x);
		float ry = (float) (e.cy - cam.y);
		float rz = (float) (e.cz - cam.z);
		float open = easeOutBack(Mth.clamp(t / 0.18F, 0.0F, 1.0F));
		float collapse = t <= BH_SPIRAL_END ? 1.0F
			: 1.0F - easeInCubic(Mth.clamp((t - BH_SPIRAL_END) / (BH_COLLAPSE_END - BH_SPIRAL_END), 0.0F, 1.0F));
		float pulse = 1.0F + 0.07F * Mth.sin(e.age * 14.0F) + 0.03F * Mth.sin(e.age * 31.0F);
		float radius = 0.62F * Math.max(0.0F, open) * collapse * pulse;
		if (radius > 0.01F) {
			float vis = Mth.clamp(open, 0.0F, 1.0F) * collapse;
			// Outer lensing glow + photon ring (camera facing)
			billboard(rx, ry, rz, radius * 6.5F, withAlpha(color, 0.30F * vis));
			cameraRing(rx, ry, rz, radius * 0.98F, radius * 1.22F, withAlpha(lerpColor(color, 0xFFFFFFFF, 0.55F), 0.95F * vis),
				withAlpha(color, 0.0F), 32);
			cameraRing(rx, ry, rz, radius * 1.22F, radius * 1.75F, withAlpha(color, 0.45F * vis), withAlpha(color, 0.0F), 32);
			// Tilted, rotating accretion disk
			float spin = timeSec * 2.2F;
			flatRing(rx, ry, rz, radius * 1.25F, radius * 2.9F, 0.42F,
				withAlpha(lerpColor(color, 0xFFFFFFFF, 0.5F), 0.95F * vis), withAlpha(color, 0.0F), spin, 40);
			// The singularity itself (dark, alpha-blended, occludes what is behind it)
			sphere(rx, ry, rz, radius, 0xF0000000 | 0x020205);
		}
		if (t >= BH_FLASH_START) {
			float f = Mth.clamp((t - BH_FLASH_START) / (1.0F - BH_FLASH_START + 0.12F), 0.0F, 1.0F);
			float fade = (float) Math.pow(1.0F - f, 1.5);
			billboard(rx, ry, rz, 0.4F + 4.6F * easeOutCubic(f), withAlpha(0xFFFFFFFF, 0.9F * fade));
			billboard(rx, ry, rz, 1.0F + 6.0F * easeOutCubic(f), withAlpha(color, 0.65F * fade));
			float sr = 0.3F + 3.6F * easeOutCubic(f);
			cameraRing(rx, ry, rz, sr * 0.86F, sr, withAlpha(color, 0.0F), withAlpha(lerpColor(color, 0xFFFFFFFF, 0.4F), 0.8F * fade), 40);
		}
	}

	// ───────────────────────────── Particles ─────────────────────────────

	private static int allocParticle(Effect e) {
		return e.pCount < MAX_PARTICLES ? e.pCount++ : -1;
	}

	private static void simulateParticles(Effect e, float dt) {
		int n = e.pCount;
		for (int i = 0; i < n; ) {
			e.life[i] -= dt;
			if (e.life[i] <= 0.0F) {
				// swap-remove (no allocation)
				int last = --n;
				e.kind[i] = e.kind[last];
				e.px[i] = e.px[last];
				e.py[i] = e.py[last];
				e.pz[i] = e.pz[last];
				e.vx[i] = e.vx[last];
				e.vy[i] = e.vy[last];
				e.vz[i] = e.vz[last];
				e.life[i] = e.life[last];
				e.maxLife[i] = e.maxLife[last];
				e.size[i] = e.size[last];
				continue;
			}
			if (e.kind[i] == P_RISE) {
				float swirl = Mth.sin(timeSec * 2.0F + i) * 0.25F;
				e.px[i] += (e.vx[i] + swirl) * dt;
				e.py[i] += e.vy[i] * dt;
				e.pz[i] += (e.vz[i] - swirl) * dt;
				e.vy[i] += 0.6F * dt;
			} else if (e.kind[i] == P_BURST) {
				float drag = (float) Math.exp(-3.2F * dt);
				e.vx[i] *= drag;
				e.vy[i] *= drag;
				e.vz[i] *= drag;
				e.px[i] += e.vx[i] * dt;
				e.py[i] += e.vy[i] * dt;
				e.pz[i] += e.vz[i] * dt;
			}
			i++;
		}
		e.pCount = n;
	}

	private static void buildParticles(Effect e, int color, Vec3 cam) {
		int core = lerpColor(color, 0xFFFFFFFF, 0.65F);
		for (int i = 0; i < e.pCount; i++) {
			float f = 1.0F - e.life[i] / e.maxLife[i]; // 0 → 1 over lifetime
			float x, y, z;
			if (e.kind[i] == P_SPIRAL) {
				float k = easeInQuad(f);
				float r = e.px[i] * (1.0F - k);
				float ang = e.pz[i] + e.vx[i] * k;
				x = (float) (e.cx + Mth.cos(ang) * r - cam.x);
				y = (float) (e.cy + e.py[i] * (1.0F - k) - cam.y);
				z = (float) (e.cz + Mth.sin(ang) * r - cam.z);
			} else {
				x = (float) (e.px[i] - cam.x);
				y = (float) (e.py[i] - cam.y);
				z = (float) (e.pz[i] - cam.z);
			}
			float a = Mth.sin((float) Math.PI * f);
			if (e.kind[i] == P_BURST) {
				a = 1.0F - f;
			}
			float sz = e.size[i] * (e.kind[i] == P_SPIRAL ? (1.0F - 0.6F * f) : 1.0F);
			billboard(x, y, z, sz * 3.2F, withAlpha(color, 0.55F * a));
			billboard(x, y, z, sz, withAlpha(core, 0.95F * a));
		}
	}

	// ───────────────────────────── Geometry (camera-relative) ─────────────────────────────

	/** Camera-facing soft sprite (glow texture). */
	private static void billboard(float cx, float cy, float cz, float size, int color) {
		if ((color >>> 24) == 0) {
			return;
		}
		float dl = Mth.sqrt(cx * cx + cy * cy + cz * cz);
		if (dl < 1.0E-4F) {
			return;
		}
		float vx = -cx / dl, vy = -cy / dl, vz = -cz / dl;
		float ux = 0.0F, uy = 1.0F, uz = 0.0F;
		if (Math.abs(vy) > 0.97F) {
			ux = 1.0F;
			uy = 0.0F;
		}
		float sx = uy * vz - uz * vy, sy = uz * vx - ux * vz, sz = ux * vy - uy * vx;
		float sl = Mth.sqrt(sx * sx + sy * sy + sz * sz);
		sx /= sl;
		sy /= sl;
		sz /= sl;
		float qx = vy * sz - vz * sy, qy = vz * sx - vx * sz, qz = vx * sy - vy * sx;
		float h = size * 0.5F;
		ADDITIVE.quad(
			cx - sx * h - qx * h, cy - sy * h - qy * h, cz - sz * h - qz * h, 0.0F, 1.0F, color,
			cx + sx * h - qx * h, cy + sy * h - qy * h, cz + sz * h - qz * h, 1.0F, 1.0F, color,
			cx + sx * h + qx * h, cy + sy * h + qy * h, cz + sz * h + qz * h, 1.0F, 0.0F, color,
			cx - sx * h + qx * h, cy - sy * h + qy * h, cz - sz * h + qz * h, 0.0F, 0.0F, color);
	}

	/** Camera-facing annulus (photon ring / shockwave); samples the glow texture's white core. */
	private static void cameraRing(float cx, float cy, float cz, float r0, float r1, int c0, int c1, int segments) {
		float dl = Mth.sqrt(cx * cx + cy * cy + cz * cz);
		if (dl < 1.0E-4F || r1 <= r0) {
			return;
		}
		float vx = -cx / dl, vy = -cy / dl, vz = -cz / dl;
		float ux = 0.0F, uy = 1.0F, uz = 0.0F;
		if (Math.abs(vy) > 0.97F) {
			ux = 1.0F;
			uy = 0.0F;
		}
		float sx = uy * vz - uz * vy, sy = uz * vx - ux * vz, sz = ux * vy - uy * vx;
		float sl = Mth.sqrt(sx * sx + sy * sy + sz * sz);
		sx /= sl;
		sy /= sl;
		sz /= sl;
		float qx = vy * sz - vz * sy, qy = vz * sx - vx * sz, qz = vx * sy - vy * sx;
		ring(cx, cy, cz, sx, sy, sz, qx, qy, qz, r0, r1, c0, c1, 0.0F, segments, false);
	}

	/** World-space ring in a plane tilted around X by {@code tilt} radians, rotating by {@code spin}. */
	private static void flatRing(float cx, float cy, float cz, float r0, float r1, float tilt, int c0, int c1, float spin, int segments) {
		float ct = Mth.cos(tilt), st = Mth.sin(tilt);
		// basis: a = X axis, b = Z axis tilted around X
		ring(cx, cy, cz, 1.0F, 0.0F, 0.0F, 0.0F, -st, ct, r0, r1, c0, c1, spin, segments, spin != 0.0F);
	}

	private static void ring(float cx, float cy, float cz, float ax, float ay, float az, float bx, float by, float bz,
							 float r0, float r1, int c0, int c1, float spin, int segments, boolean swirl) {
		float step = Mth.TWO_PI / segments;
		for (int i = 0; i < segments; i++) {
			float a0 = i * step + spin;
			float a1 = a0 + step;
			float cos0 = Mth.cos(a0), sin0 = Mth.sin(a0), cos1 = Mth.cos(a1), sin1 = Mth.sin(a1);
			int k0 = c0;
			int k1 = c0;
			if (swirl) {
				// brightness streaks that rotate with the disk
				k0 = scaleAlpha(c0, 0.55F + 0.45F * Mth.sin(i * step * 3.0F));
				k1 = scaleAlpha(c0, 0.55F + 0.45F * Mth.sin((i + 1) * step * 3.0F));
			}
			float ix0 = cx + (ax * cos0 + bx * sin0) * r0, iy0 = cy + (ay * cos0 + by * sin0) * r0, iz0 = cz + (az * cos0 + bz * sin0) * r0;
			float ix1 = cx + (ax * cos1 + bx * sin1) * r0, iy1 = cy + (ay * cos1 + by * sin1) * r0, iz1 = cz + (az * cos1 + bz * sin1) * r0;
			float ox0 = cx + (ax * cos0 + bx * sin0) * r1, oy0 = cy + (ay * cos0 + by * sin0) * r1, oz0 = cz + (az * cos0 + bz * sin0) * r1;
			float ox1 = cx + (ax * cos1 + bx * sin1) * r1, oy1 = cy + (ay * cos1 + by * sin1) * r1, oz1 = cz + (az * cos1 + bz * sin1) * r1;
			ADDITIVE.quad(
				ix0, iy0, iz0, 0.5F, 0.5F, k0,
				ox0, oy0, oz0, 0.5F, 0.5F, c1,
				ox1, oy1, oz1, 0.5F, 0.5F, c1,
				ix1, iy1, iz1, 0.5F, 0.5F, k1);
		}
	}

	/** Dark UV sphere for the singularity. */
	private static void sphere(float cx, float cy, float cz, float r, int color) {
		final int stacks = 8;
		final int slices = 14;
		for (int st = 0; st < stacks; st++) {
			float p0 = (float) Math.PI * st / stacks;
			float p1 = (float) Math.PI * (st + 1) / stacks;
			float sp0 = Mth.sin(p0), cp0 = Mth.cos(p0), sp1 = Mth.sin(p1), cp1 = Mth.cos(p1);
			for (int sl = 0; sl < slices; sl++) {
				float t0 = Mth.TWO_PI * sl / slices;
				float t1 = Mth.TWO_PI * (sl + 1) / slices;
				float c0 = Mth.cos(t0), s0 = Mth.sin(t0), c1 = Mth.cos(t1), s1 = Mth.sin(t1);
				DARK.quad(
					cx + sp0 * c0 * r, cy + cp0 * r, cz + sp0 * s0 * r, 0.5F, 0.5F, color,
					cx + sp1 * c0 * r, cy + cp1 * r, cz + sp1 * s0 * r, 0.5F, 0.5F, color,
					cx + sp1 * c1 * r, cy + cp1 * r, cz + sp1 * s1 * r, 0.5F, 0.5F, color,
					cx + sp0 * c1 * r, cy + cp0 * r, cz + sp0 * s1 * r, 0.5F, 0.5F, color);
			}
		}
	}

	/** Growable, reused vertex buffer (camera-relative positions); never shrinks, never re-allocated per frame. */
	private static final class Mesh {
		float[] pos = new float[4096 * 3];
		float[] uv = new float[4096 * 2];
		int[] col = new int[4096];
		int vertexCount;

		void reset() {
			this.vertexCount = 0;
		}

		void quad(float x0, float y0, float z0, float u0, float v0, int c0,
				  float x1, float y1, float z1, float u1, float v1, int c1,
				  float x2, float y2, float z2, float u2, float v2, int c2,
				  float x3, float y3, float z3, float u3, float v3, int c3) {
			ensure(this.vertexCount + 4);
			put(x0, y0, z0, u0, v0, c0);
			put(x1, y1, z1, u1, v1, c1);
			put(x2, y2, z2, u2, v2, c2);
			put(x3, y3, z3, u3, v3, c3);
		}

		private void put(float x, float y, float z, float u, float v, int c) {
			int i = this.vertexCount++;
			this.pos[i * 3] = x;
			this.pos[i * 3 + 1] = y;
			this.pos[i * 3 + 2] = z;
			this.uv[i * 2] = u;
			this.uv[i * 2 + 1] = v;
			this.col[i] = c;
		}

		private void ensure(int verts) {
			if (verts <= this.col.length) {
				return;
			}
			int cap = Math.max(verts, this.col.length * 2);
			this.pos = java.util.Arrays.copyOf(this.pos, cap * 3);
			this.uv = java.util.Arrays.copyOf(this.uv, cap * 2);
			this.col = java.util.Arrays.copyOf(this.col, cap);
		}

		void emit(PoseStack.Pose pose, VertexConsumer consumer) {
			for (int v = 0; v < this.vertexCount; v++) {
				consumer.addVertex(pose, this.pos[v * 3], this.pos[v * 3 + 1], this.pos[v * 3 + 2])
					.setColor(this.col[v])
					.setUv(this.uv[v * 2], this.uv[v * 2 + 1])
					.setOverlay(OverlayTexture.NO_OVERLAY)
					.setLight(FULL_BRIGHT)
					.setNormal(pose, 0.0F, 1.0F, 0.0F);
			}
		}
	}

	// ───────────────────────────── Textures ─────────────────────────────

	private static void ensureTextures(Minecraft mc) {
		if (texturesReady) {
			return;
		}
		try {
			int n = 64;
			NativeImage glow = new NativeImage(n, n, false);
			float c = (n - 1) * 0.5F;
			for (int y = 0; y < n; y++) {
				for (int x = 0; x < n; x++) {
					float dx = (x - c) / c, dy = (y - c) / c;
					float r = Math.min(1.0F, Mth.sqrt(dx * dx + dy * dy));
					float g = (float) Math.exp(-r * r * 4.2F);
					float edge = 1.0F - r * r;
					float v = Mth.clamp(g * edge * edge * 1.08F, 0.0F, 1.0F);
					if (r < 0.06F) {
						v = 1.0F;
					}
					glow.setPixel(x, y, (Math.round(v * 255.0F) << 24) | 0x00FFFFFF);
				}
			}
			mc.getTextureManager().register(GLOW_TEX, new DynamicTexture(() -> "magnetic_kill_fx_glow", glow));
			NativeImage white = new NativeImage(16, 16, false);
			for (int y = 0; y < 16; y++) {
				for (int x = 0; x < 16; x++) {
					white.setPixel(x, y, 0xFFFFFFFF);
				}
			}
			mc.getTextureManager().register(WHITE_TEX, new DynamicTexture(() -> "magnetic_kill_fx_white", white));
			texturesReady = true;
		} catch (Throwable t) {
			org.slf4j.LoggerFactory.getLogger("MagneticKillEffects").warn("Failed to create kill effect textures: {}", t.toString());
		}
	}

	// ───────────────────────────── Math helpers ─────────────────────────────

	private static float rand() {
		rng ^= rng << 13;
		rng ^= rng >>> 17;
		rng ^= rng << 5;
		return (rng >>> 8) / (float) (1 << 24);
	}

	private static float smooth(float t) {
		return t * t * (3.0F - 2.0F * t);
	}

	private static float easeOutCubic(float t) {
		float u = 1.0F - t;
		return 1.0F - u * u * u;
	}

	private static float easeInCubic(float t) {
		return t * t * t;
	}

	private static float easeInQuad(float t) {
		return t * t;
	}

	private static float easeOutBack(float t) {
		float c1 = 1.70158F;
		float c3 = c1 + 1.0F;
		float u = t - 1.0F;
		return 1.0F + c3 * u * u * u + c1 * u * u;
	}

	private static int withAlpha(int rgb, float alpha) {
		int a = Mth.clamp(Math.round(alpha * 255.0F), 0, 255);
		return (a << 24) | (rgb & 0x00FFFFFF);
	}

	private static int scaleAlpha(int argb, float k) {
		int a = Mth.clamp(Math.round(((argb >>> 24) & 0xFF) * k), 0, 255);
		return (a << 24) | (argb & 0x00FFFFFF);
	}

	private static int lerpColor(int a, int b, float t) {
		int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
		int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
		return 0xFF000000
			| (Math.round(ar + (br - ar) * t) << 16)
			| (Math.round(ag + (bg - ag) * t) << 8)
			| Math.round(ab + (bb - ab) * t);
	}
}
