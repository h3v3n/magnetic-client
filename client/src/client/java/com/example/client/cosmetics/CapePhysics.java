package com.example.client.cosmetics;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Wavy cape physics shared by the articulated atlas cape and the custom HD {@link MagneticCosmeticsModels.CapeRig}.
 *
 * <p>Each cloth segment is a damped spring chasing a target angle. Targets come from real player motion
 * (horizontal speed, vertical velocity, sneaking, elytra) plus a layered "wind" noise whose amplitude and
 * frequency scale with speed, and every segment is coupled to the one above it so waves travel down the
 * cloth instead of all segments moving in lock-step. Integration is frame-rate independent (fixed 1/120 s
 * sub-steps) and the result is constrained so the cloth never folds into itself or clips into the legs.</p>
 */
public final class CapePhysics {
	public static final int SEGMENTS = 4;

	private static final float STEP = 1.0F / 120.0F;
	private static final float[] STIFFNESS = {140.0F, 95.0F, 72.0F, 58.0F};
	private static final float DAMPING_RATIO = 0.62F;
	private static final float MAX_BEND = 32.0F;
	private static final long STALE_NS = 5_000_000_000L;

	private static final Map<Integer, Sim> SIMS = new HashMap<>();
	private static int cleanupCounter = 0;

	private CapePhysics() {
	}

	/** Solved pose: {@code bend[0]} is the absolute root pitch, {@code bend[1..]} are relative pitches (degrees). */
	public static final class Pose {
		public final float[] bend = new float[SEGMENTS];
		public float rootYaw;
		public float rootRoll;
	}

	private static final class Sim {
		final float[] ang = new float[SEGMENTS];
		final float[] vel = new float[SEGMENTS];
		final Pose pose = new Pose();
		float roll, rollVel;
		float time;
		float accumulator;
		long lastNs;
		boolean initialized;
	}

	public static Pose solve(AvatarRenderState state) {
		long now = System.nanoTime();
		Sim sim = SIMS.computeIfAbsent(state.id, k -> new Sim());
		float dt = sim.lastNs == 0L ? 0.0F : Mth.clamp((now - sim.lastNs) / 1_000_000_000.0F, 0.0F, 0.05F);
		sim.lastNs = now;
		if (++cleanupCounter >= 256) {
			cleanupCounter = 0;
			cleanup(now);
		}

		// ── Motion inputs ──
		float horizSpeed = 0.0F;
		float vertVel = 0.0F;
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null && state.id >= 0) {
			Entity entity = mc.level.getEntity(state.id);
			if (entity != null) {
				Vec3 dm = entity.getDeltaMovement();
				horizSpeed = (float) Math.sqrt(dm.x * dm.x + dm.z * dm.z);
				vertVel = (float) dm.y;
			}
		}
		// Sprinting ≈ 0.28 blocks/tick; walk animation covers remote players with lagging velocity
		float speed = Math.max(Mth.clamp(horizSpeed / 0.28F, 0.0F, 1.6F), Mth.clamp(state.walkAnimationSpeed, 0.0F, 1.25F));
		float fall = Mth.clamp((-vertVel - 0.25F) / 1.1F, 0.0F, 1.0F);
		float rise = Mth.clamp((vertVel - 0.1F) / 0.5F, 0.0F, 1.0F);

		float base = 6.0F
			+ Mth.clamp(state.capeLean, 0.0F, 90.0F) * 0.38F
			+ Mth.clamp(state.capeFlap, -4.0F, 22.0F) * 0.30F
			+ speed * 16.0F
			+ fall * 46.0F
			- rise * 4.0F;
		if (state.isCrouching) {
			base += 14.0F;
		}
		if (state.isFallFlying) {
			base = Math.max(base, 62.0F);
		}
		base = Mth.clamp(base, 3.0F, 84.0F);

		// Lower cloth hangs more vertically at rest and streams out with speed / falling
		float droop = 0.32F * (1.0F - Mth.clamp(speed + fall, 0.0F, 1.0F));
		float amp = 1.4F + speed * 6.0F + fall * 9.0F + (state.isFallFlying ? 5.0F : 0.0F);
		float freq = 1.0F + speed * 1.6F + fall * 2.2F;

		if (!sim.initialized) {
			for (int i = 0; i < SEGMENTS; i++) {
				sim.ang[i] = base * (1.0F - droop * i / (SEGMENTS - 1));
				sim.vel[i] = 0.0F;
			}
			sim.initialized = true;
		}

		// ── Fixed-step integration ──
		sim.accumulator = Math.min(sim.accumulator + dt, 0.05F);
		while (sim.accumulator >= STEP) {
			sim.accumulator -= STEP;
			sim.time += STEP * freq;
			for (int i = 0; i < SEGMENTS; i++) {
				float wave = wind(sim.time - i * 0.85F, i) * amp * (0.35F + 0.28F * i);
				float target = base * (1.0F - droop * i / (SEGMENTS - 1)) + wave;
				if (i > 0) {
					// Coupling: each segment is dragged by its parent → waves propagate down the cloth
					target = Mth.lerp(0.35F, target, sim.ang[i - 1]);
				}
				float k = STIFFNESS[i];
				float c = 2.0F * Mth.sqrt(k) * DAMPING_RATIO;
				float acc = k * (target - sim.ang[i]) - c * sim.vel[i];
				sim.vel[i] += acc * STEP;
				sim.ang[i] += sim.vel[i] * STEP;
			}
			// Side roll from strafing + a touch of wind
			float rollTarget = state.capeLean2 * 0.35F + wind(sim.time * 0.7F + 3.1F, 4) * amp * 0.12F;
			float rk = 60.0F;
			sim.rollVel += (rk * (rollTarget - sim.roll) - 2.0F * Mth.sqrt(rk) * 0.8F * sim.rollVel) * STEP;
			sim.roll += sim.rollVel * STEP;
			constrain(sim);
		}

		Pose out = sim.pose;
		out.bend[0] = sim.ang[0];
		for (int i = 1; i < SEGMENTS; i++) {
			out.bend[i] = sim.ang[i] - sim.ang[i - 1];
		}
		out.rootRoll = sim.roll;
		out.rootYaw = state.capeLean2 * 0.25F;
		return out;
	}

	/** Keeps the cloth behind the body and prevents segments from folding over each other. */
	private static void constrain(Sim sim) {
		if (sim.ang[0] < 1.0F) {
			sim.ang[0] = 1.0F;
			sim.vel[0] = Math.max(0.0F, sim.vel[0]);
		}
		for (int i = 1; i < SEGMENTS; i++) {
			float lo = Math.max(-2.0F, sim.ang[i - 1] - MAX_BEND);
			float hi = sim.ang[i - 1] + MAX_BEND;
			if (sim.ang[i] < lo) {
				sim.ang[i] = lo;
				sim.vel[i] *= 0.5F;
			} else if (sim.ang[i] > hi) {
				sim.ang[i] = hi;
				sim.vel[i] *= 0.5F;
			}
		}
	}

	/** Smooth layered pseudo-noise in [-1, 1]; incommensurate frequencies avoid visible repetition. */
	private static float wind(float t, int seed) {
		float s = seed * 1.37F;
		return Mth.sin(t * 1.7F + s) * 0.58F
			+ Mth.sin(t * 2.93F + 1.3F + s * 0.7F) * 0.28F
			+ Mth.sin(t * 5.21F + 0.7F + s * 1.9F) * 0.14F;
	}

	private static void cleanup(long now) {
		Iterator<Sim> it = SIMS.values().iterator();
		while (it.hasNext()) {
			if (now - it.next().lastNs > STALE_NS) {
				it.remove();
			}
		}
	}
}
