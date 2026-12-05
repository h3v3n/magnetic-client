package com.example.client.modules.visual;

import com.example.bridge.LauncherBridge;
import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.ui.MagneticTheme;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Spirit Wisps — glowing 3D teardrop orbs circling a target on softly undulating, tilted orbits,
 * each with a camera-facing bloom halo and a fading ribbon trail.
 *
 * <p>Rendering goes through the vanilla submit pipeline ({@code COLLECT_SUBMITS} →
 * {@code submitCustomGeometry}) with {@link RenderTypes#eyes}: emissive, depth-tested and
 * <b>without depth writes</b>, so wisps are correctly hidden behind blocks while never punching
 * holes into water / stained glass / other translucents. Being a stock render type, it works the
 * same under OpenGL, VulkanMod and on both 26.1.2 and 26.3 (where it is routed through OIT).
 * All motion is integrated with real frame delta time.</p>
 */
public final class SpiritWispsRenderer {
	public static final String MODE_LOCAL = "LOCAL";
	public static final String MODE_ALL_PLAYERS = "ALL_PLAYERS";
	public static final String MODE_ATTACKED = "ATTACKED";

	public static final int MAX_WISPS = 8;
	private static final Identifier GLOW_TEX = Identifier.fromNamespaceAndPath("magnetic-client", "visual/spirit_wisp_glow");
	private static final int GLOW_TEX_SIZE = 64;
	private static final float BASE_ANGULAR_SPEED = 1.55F; // rad/s at 1.0x
	private static final float CORE_RADIUS = 0.072F;
	private static final float TRAIL_SECONDS = 0.38F;
	private static final int TRAIL_CAPACITY = 40;
	private static final float TRAIL_MIN_STEP = 1.0F / 90.0F;
	private static final double MAX_RENDER_DIST_SQ = 96.0 * 96.0;
	private static final int SPHERE_STACKS = 7;
	private static final int SPHERE_SLICES = 10;

	private static boolean registered = false;
	private static boolean textureReady = false;
	private static long lastFrameNs = 0L;
	private static float timeSec = 0.0F;
	private static float curR = -1.0F, curG, curB;

	private static final Map<Integer, Group> GROUPS = new HashMap<>();
	private static final Set<Integer> ACTIVE_IDS = new HashSet<>();
	private static final Mesh MESH = new Mesh();

	private SpiritWispsRenderer() {
	}

	public static synchronized void register() {
		if (registered) {
			return;
		}
		registered = true;
		LevelRenderEvents.COLLECT_SUBMITS.register(SpiritWispsRenderer::onCollectSubmits);
	}

	// ───────────────────────────── Frame entry ─────────────────────────────

	private static void onCollectSubmits(LevelRenderContext ctx) {
		Minecraft mc = Minecraft.getInstance();
		long now = System.nanoTime();
		float dt = lastFrameNs == 0L ? 0.0F : Mth.clamp((now - lastFrameNs) / 1_000_000_000.0F, 0.0F, 0.1F);
		lastFrameNs = now;

		boolean enabled = MagneticModules.isEnabled(ModuleId.SPIRIT_WISPS);
		if (mc == null || mc.level == null || mc.player == null) {
			GROUPS.clear();
			return;
		}
		if (!enabled && GROUPS.isEmpty()) {
			return;
		}
		timeSec += dt;
		if (timeSec > 100_000.0F) {
			timeSec -= 100_000.0F;
		}

		var cfg = MagneticModules.config();
		float partialTicks = McCompat.worldPartialTicks(mc, ctx);
		Vec3 cam = ctx.levelState().cameraRenderState.pos;

		updateColor(cfg, dt);
		collectTargets(mc, cfg, enabled);
		int count = Mth.clamp(cfg.spiritWispsCount, 1, MAX_WISPS);
		float speed = Mth.clamp(cfg.spiritWispsSpeed, 0.1F, 4.0F);
		float glowSize = Mth.clamp(cfg.spiritWispsGlowSize, 0.25F, 3.0F);
		float glowIntensity = Mth.clamp(cfg.spiritWispsGlowIntensity, 0.1F, 2.5F);
		boolean trails = cfg.spiritWispsTrail;

		MESH.reset();
		Iterator<Map.Entry<Integer, Group>> it = GROUPS.entrySet().iterator();
		while (it.hasNext()) {
			Group g = it.next().getValue();
			boolean active = ACTIVE_IDS.contains(g.entityId);
			Entity e = mc.level.getEntity(g.entityId);
			if (e != null && !e.isRemoved()) {
				Vec3 p = e.getPosition(partialTicks);
				g.centerX = p.x;
				g.centerY = p.y + e.getBbHeight() * 0.55;
				g.centerZ = p.z;
				g.orbitRadius = Mth.clamp(e.getBbWidth() * 0.85F + 0.38F, 0.55F, 2.6F);
				g.hasCenter = true;
			} else {
				active = false;
			}
			// Smooth (dt-based) fade-in / fade-out of the whole group on target change
			float k = 1.0F - (float) Math.exp(-(active ? 6.5F : 5.0F) * dt);
			g.fade += ((active ? 1.0F : 0.0F) - g.fade) * k;
			if (!active && g.fade < 0.01F) {
				it.remove();
				continue;
			}
			if (!g.hasCenter) {
				continue;
			}
			double dx = g.centerX - cam.x, dy = g.centerY - cam.y, dz = g.centerZ - cam.z;
			boolean visible = dx * dx + dy * dy + dz * dz < MAX_RENDER_DIST_SQ
				&& !(cfg.spiritWispsHideFirstPerson && g.entityId == mc.player.getId()
				&& mc.options.getCameraType().isFirstPerson());
			updateAndBuildGroup(g, count, speed, glowSize, glowIntensity, trails, dt, cam, visible);
		}

		if (MESH.vertexCount == 0) {
			return;
		}
		ensureTexture(mc);
		if (!textureReady) {
			return;
		}
		final float[] pos = MESH.snapshotPos();
		final float[] uv = MESH.snapshotUv();
		final int[] col = MESH.snapshotCol();
		final int verts = MESH.vertexCount;
		PoseStack poseStack = ctx.poseStack();
		poseStack.pushPose();
		ctx.submitNodeCollector().submitCustomGeometry(poseStack, RenderTypes.eyes(GLOW_TEX), (pose, consumer) -> {
			emitAll(pose, consumer, pos, uv, col, verts);
		});
		poseStack.popPose();
	}

	private static void emitAll(PoseStack.Pose pose, VertexConsumer consumer, float[] pos, float[] uv, int[] col, int verts) {
		for (int v = 0; v < verts; v++) {
			int p = v * 3;
			int t = v * 2;
			consumer.addVertex(pose, pos[p], pos[p + 1], pos[p + 2])
				.setColor(col[v])
				.setUv(uv[t], uv[t + 1])
				.setOverlay(OverlayTexture.NO_OVERLAY)
				.setLight(0x00F000F0)
				.setNormal(pose, 0.0F, 1.0F, 0.0F);
		}
	}

	// ───────────────────────────── Targets & color ─────────────────────────────

	private static void collectTargets(Minecraft mc, MagneticModules.ConfigData cfg, boolean enabled) {
		ACTIVE_IDS.clear();
		if (!enabled) {
			return;
		}
		String mode = cfg.spiritWispsTargetMode == null ? MODE_LOCAL : cfg.spiritWispsTargetMode;
		switch (mode) {
			case MODE_ALL_PLAYERS -> {
				for (Player p : mc.level.players()) {
					if (p.isAlive() && !p.isSpectator() && (p == mc.player || !p.isInvisibleTo(mc.player))) {
						ACTIVE_IDS.add(p.getId());
					}
				}
			}
			case MODE_ATTACKED -> {
				int id = MagneticModules.lastAttackTargetId();
				long ageMs = System.currentTimeMillis() - MagneticModules.lastAttackTargetMs();
				long windowMs = Math.round(Mth.clamp(cfg.spiritWispsAttackSeconds, 1.0F, 30.0F) * 1000.0F);
				if (id >= 0 && ageMs <= windowMs) {
					Entity e = mc.level.getEntity(id);
					if (e != null && !e.isRemoved() && (!(e instanceof LivingEntity le) || le.isAlive())) {
						ACTIVE_IDS.add(id);
					}
				}
			}
			default -> ACTIVE_IDS.add(mc.player.getId());
		}
		for (int id : ACTIVE_IDS) {
			GROUPS.computeIfAbsent(id, Group::new);
		}
	}

	private static void updateColor(MagneticModules.ConfigData cfg, float dt) {
		int target = cfg.spiritWispsSyncAccent
			? MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState())
			: cfg.spiritWispsColor;
		float tr = ((target >> 16) & 0xFF) / 255.0F;
		float tg = ((target >> 8) & 0xFF) / 255.0F;
		float tb = (target & 0xFF) / 255.0F;
		if (curR < 0.0F) {
			curR = tr;
			curG = tg;
			curB = tb;
			return;
		}
		float k = 1.0F - (float) Math.exp(-8.0F * dt);
		curR += (tr - curR) * k;
		curG += (tg - curG) * k;
		curB += (tb - curB) * k;
	}

	// ───────────────────────────── Simulation & geometry ─────────────────────────────

	private static void updateAndBuildGroup(Group g, int count, float speed, float glowSize, float glowIntensity,
											boolean trails, float dt, Vec3 cam, boolean visible) {
		float fadeEase = easeOutCubic(g.fade);
		for (int i = 0; i < MAX_WISPS; i++) {
			Wisp w = g.wisps[i];
			float targetPresence = i < count ? 1.0F : 0.0F;
			float pk = 1.0F - (float) Math.exp(-(targetPresence > w.presence ? 5.5F : 7.0F) * dt);
			w.presence += (targetPresence - w.presence) * pk;
			if (w.presence < 0.004F && targetPresence == 0.0F) {
				w.presence = 0.0F;
				w.trailCount = 0;
				continue;
			}
			w.angle += dt * BASE_ANGULAR_SPEED * speed * w.speedMul;
			if (w.angle > Mth.TWO_PI * 64.0F) {
				w.angle -= Mth.TWO_PI * 64.0F;
			}

			float presence = easeOutCubic(w.presence) * fadeEase;
			// Spiral out from the target's core while appearing, back in while vanishing
			float radius = g.orbitRadius * (0.30F + 0.70F * presence);
			double[] p = orbitPoint(g, w, w.angle, radius);
			double[] p2 = orbitPoint(g, w, w.angle + 0.02F, radius);
			float tx = (float) (p2[0] - p[0]), ty = (float) (p2[1] - p[1]), tz = (float) (p2[2] - p[2]);
			float tl = Mth.sqrt(tx * tx + ty * ty + tz * tz);
			if (tl > 1.0E-6F) {
				tx /= tl;
				ty /= tl;
				tz /= tl;
			} else {
				tx = 1.0F;
				ty = 0.0F;
				tz = 0.0F;
			}

			// Trail history (world space, time-stamped)
			if (trails) {
				w.pushTrail(p[0], p[1], p[2], timeSec);
			} else {
				w.trailCount = 0;
			}
			if (!visible || presence < 0.005F) {
				continue;
			}

			float rx = (float) (p[0] - cam.x), ry = (float) (p[1] - cam.y), rz = (float) (p[2] - cam.z);
			float pulse = 0.88F + 0.12F * Mth.sin(timeSec * w.pulseFreq + w.pulsePhase);
			float alpha = Mth.clamp(presence * pulse, 0.0F, 1.0F);
			float coreR = CORE_RADIUS * (0.55F + 0.45F * presence);

			if (trails && w.trailCount > 1) {
				buildTrail(w, cam, coreR, alpha, glowIntensity);
			}
			// Bloom halo: wide faint layer + tighter bright layer
			buildBillboard(rx, ry, rz, coreR * 7.5F * glowSize,
				argb(Mth.clamp(0.16F * glowIntensity * alpha, 0.0F, 1.0F), curR, curG, curB));
			buildBillboard(rx, ry, rz, coreR * 3.6F * glowSize,
				argb(Mth.clamp(0.42F * glowIntensity * alpha, 0.0F, 1.0F), lerp(curR, 1.0F, 0.15F), lerp(curG, 1.0F, 0.15F), lerp(curB, 1.0F, 0.15F)));
			// Solid 3D teardrop core (stretched backwards along the orbit tangent)
			buildTeardrop(rx, ry, rz, coreR, tx, ty, tz, alpha);
		}
	}

	private static double[] orbitPoint(Group g, Wisp w, float angle, float radius) {
		float t = timeSec;
		float r = radius * (1.0F + 0.13F * Mth.sin(t * w.waveFreq + w.wavePhase));
		float incl = w.inclination + 0.16F * Mth.sin(t * 0.63F + w.wavePhase * 1.7F);
		float node = w.node + 0.25F * t * w.precession;
		// Orbit in XZ plane
		float ox = Mth.cos(angle) * r;
		float oz = Mth.sin(angle) * r;
		// Tilt around X axis
		float ci = Mth.cos(incl), si = Mth.sin(incl);
		float oy = -oz * si;
		oz = oz * ci;
		// Rotate around Y (ascending node)
		float cn = Mth.cos(node), sn = Mth.sin(node);
		float fx = ox * cn - oz * sn;
		float fz = ox * sn + oz * cn;
		float bob = 0.11F * Mth.sin(t * w.bobFreq + w.bobPhase);
		return new double[]{g.centerX + fx, g.centerY + oy + bob, g.centerZ + fz};
	}

	private static void buildBillboard(float cx, float cy, float cz, float size, int color) {
		if ((color >>> 24) == 0) {
			return;
		}
		// Basis facing the camera (camera at origin)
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
		// right = up x view
		float sx = uy * vz - uz * vy, sy = uz * vx - ux * vz, sz = ux * vy - uy * vx;
		float sl = Mth.sqrt(sx * sx + sy * sy + sz * sz);
		sx /= sl;
		sy /= sl;
		sz /= sl;
		// up' = view x right
		float qx = vy * sz - vz * sy, qy = vz * sx - vx * sz, qz = vx * sy - vy * sx;
		float h = size * 0.5F;
		MESH.quad(
			cx - sx * h - qx * h, cy - sy * h - qy * h, cz - sz * h - qz * h, 0.0F, 1.0F, color,
			cx + sx * h - qx * h, cy + sy * h - qy * h, cz + sz * h - qz * h, 1.0F, 1.0F, color,
			cx + sx * h + qx * h, cy + sy * h + qy * h, cz + sz * h + qz * h, 1.0F, 0.0F, color,
			cx - sx * h + qx * h, cy - sy * h + qy * h, cz - sz * h + qz * h, 0.0F, 0.0F, color,
			true);
	}

	private static void buildTeardrop(float cx, float cy, float cz, float radius, float tx, float ty, float tz, float alpha) {
		float[][] ring0 = new float[SPHERE_SLICES + 1][];
		float[][] ring1;
		for (int st = 0; st <= SPHERE_STACKS; st++) {
			ring1 = new float[SPHERE_SLICES + 1][];
			float phi = (float) Math.PI * st / SPHERE_STACKS;
			float sp = Mth.sin(phi), cp = Mth.cos(phi);
			for (int sl = 0; sl <= SPHERE_SLICES; sl++) {
				float th = Mth.TWO_PI * sl / SPHERE_SLICES;
				float nx = sp * Mth.cos(th), ny = cp, nz = sp * Mth.sin(th);
				// Stretch the half facing away from motion into a soft tail
				float back = -(nx * tx + ny * ty + nz * tz);
				float stretch = back > 0.0F ? back * back * 1.35F : 0.0F;
				float px = cx + nx * radius - tx * radius * stretch;
				float py = cy + ny * radius - ty * radius * stretch;
				float pz = cz + nz * radius - tz * radius * stretch;
				// Fresnel-ish shading: white-hot center, colored translucent rim
				float pl = Mth.sqrt(px * px + py * py + pz * pz);
				float ndv = pl > 1.0E-5F ? Math.max(0.0F, -(nx * px + ny * py + nz * pz) / pl) : 1.0F;
				float hot = ndv * ndv * ndv;
				float a = alpha * (0.30F + 0.70F * (float) Math.pow(ndv, 1.15));
				int c = argb(a, lerp(curR, 1.0F, 0.15F + 0.75F * hot), lerp(curG, 1.0F, 0.15F + 0.75F * hot), lerp(curB, 1.0F, 0.15F + 0.75F * hot));
				ring1[sl] = new float[]{px, py, pz, Float.intBitsToFloat(c)};
			}
			if (st > 0) {
				for (int sl = 0; sl < SPHERE_SLICES; sl++) {
					float[] a0 = ring0[sl], a1 = ring0[sl + 1], b0 = ring1[sl], b1 = ring1[sl + 1];
					MESH.quad(
						a0[0], a0[1], a0[2], 0.5F, 0.5F, Float.floatToRawIntBits(a0[3]),
						b0[0], b0[1], b0[2], 0.5F, 0.5F, Float.floatToRawIntBits(b0[3]),
						b1[0], b1[1], b1[2], 0.5F, 0.5F, Float.floatToRawIntBits(b1[3]),
						a1[0], a1[1], a1[2], 0.5F, 0.5F, Float.floatToRawIntBits(a1[3]),
						false);
				}
			}
			ring0 = ring1;
		}
	}

	private static void buildTrail(Wisp w, Vec3 cam, float coreR, float alpha, float glowIntensity) {
		int n = w.trailCount;
		float prevX = 0, prevY = 0, prevZ = 0, prevSX = 0, prevSY = 0, prevSZ = 0;
		int prevCol = 0;
		boolean hasPrev = false;
		for (int i = 0; i < n; i++) {
			int idx = w.trailIndex(i); // 0 = newest
			float age = timeSec - w.trailT[idx];
			if (age < 0.0F || age > TRAIL_SECONDS) {
				break;
			}
			float life = 1.0F - age / TRAIL_SECONDS;
			float px = (float) (w.trailX[idx] - cam.x);
			float py = (float) (w.trailY[idx] - cam.y);
			float pz = (float) (w.trailZ[idx] - cam.z);
			// Tangent from neighbours
			int a = w.trailIndex(Math.max(0, i - 1));
			int b = w.trailIndex(Math.min(n - 1, i + 1));
			float tx = (float) (w.trailX[a] - w.trailX[b]);
			float ty = (float) (w.trailY[a] - w.trailY[b]);
			float tz = (float) (w.trailZ[a] - w.trailZ[b]);
			// side = tangent x view
			float vx = -px, vy = -py, vz = -pz;
			float sx = ty * vz - tz * vy, sy = tz * vx - tx * vz, sz = tx * vy - ty * vx;
			float sl = Mth.sqrt(sx * sx + sy * sy + sz * sz);
			if (sl < 1.0E-7F) {
				continue;
			}
			float width = coreR * 1.25F * (0.15F + 0.85F * life);
			sx = sx / sl * width;
			sy = sy / sl * width;
			sz = sz / sl * width;
			float ta = Mth.clamp(alpha * 0.62F * glowIntensity * life * life, 0.0F, 1.0F);
			int c = argb(ta, lerp(curR, 1.0F, 0.25F * life), lerp(curG, 1.0F, 0.25F * life), lerp(curB, 1.0F, 0.25F * life));
			if (hasPrev) {
				// V across the ribbon samples the glow texture's center column → soft feathered edges
				MESH.quad(
					prevX - prevSX, prevY - prevSY, prevZ - prevSZ, 0.5F, 0.0F, prevCol,
					prevX + prevSX, prevY + prevSY, prevZ + prevSZ, 0.5F, 1.0F, prevCol,
					px + sx, py + sy, pz + sz, 0.5F, 1.0F, c,
					px - sx, py - sy, pz - sz, 0.5F, 0.0F, c,
					true);
			}
			prevX = px;
			prevY = py;
			prevZ = pz;
			prevSX = sx;
			prevSY = sy;
			prevSZ = sz;
			prevCol = c;
			hasPrev = true;
		}
	}

	// ───────────────────────────── Texture ─────────────────────────────

	private static void ensureTexture(Minecraft mc) {
		if (textureReady) {
			return;
		}
		try {
			NativeImage img = new NativeImage(GLOW_TEX_SIZE, GLOW_TEX_SIZE, false);
			float c = (GLOW_TEX_SIZE - 1) * 0.5F;
			for (int y = 0; y < GLOW_TEX_SIZE; y++) {
				for (int x = 0; x < GLOW_TEX_SIZE; x++) {
					float dx = (x - c) / c, dy = (y - c) / c;
					float r = Math.min(1.0F, Mth.sqrt(dx * dx + dy * dy));
					// Gaussian core + smooth outer falloff to exactly 0 at the edge
					float g = (float) Math.exp(-r * r * 4.2F);
					float edge = 1.0F - r * r;
					float v = Mth.clamp(g * edge * edge * 1.08F, 0.0F, 1.0F);
					if (r < 0.06F) {
						v = 1.0F;
					}
					int a = Math.round(v * 255.0F);
					img.setPixel(x, y, (a << 24) | 0x00FFFFFF);
				}
			}
			DynamicTexture tex = new DynamicTexture(() -> "magnetic_spirit_wisp_glow", img);
			mc.getTextureManager().register(GLOW_TEX, tex);
			textureReady = true;
		} catch (Throwable t) {
			org.slf4j.LoggerFactory.getLogger("MagneticSpiritWisps").warn("Failed to create wisp glow texture: {}", t.toString());
			textureReady = false;
		}
	}

	// ───────────────────────────── Helpers ─────────────────────────────

	private static float easeOutCubic(float t) {
		float c = Mth.clamp(t, 0.0F, 1.0F);
		float inv = 1.0F - c;
		return 1.0F - inv * inv * inv;
	}

	private static float lerp(float a, float b, float t) {
		return a + (b - a) * Mth.clamp(t, 0.0F, 1.0F);
	}

	private static int argb(float a, float r, float g, float b) {
		int ia = Mth.clamp(Math.round(a * 255.0F), 0, 255);
		int ir = Mth.clamp(Math.round(r * 255.0F), 0, 255);
		int ig = Mth.clamp(Math.round(g * 255.0F), 0, 255);
		int ib = Mth.clamp(Math.round(b * 255.0F), 0, 255);
		return (ia << 24) | (ir << 16) | (ig << 8) | ib;
	}

	// ───────────────────────────── State ─────────────────────────────

	private static final class Group {
		final int entityId;
		final Wisp[] wisps = new Wisp[MAX_WISPS];
		float fade = 0.0F;
		boolean hasCenter = false;
		double centerX, centerY, centerZ;
		float orbitRadius = 0.8F;

		Group(int entityId) {
			this.entityId = entityId;
			java.util.Random rnd = new java.util.Random(entityId * 0x9E3779B97F4A7C15L);
			for (int i = 0; i < MAX_WISPS; i++) {
				this.wisps[i] = new Wisp(i, rnd);
			}
		}
	}

	private static final class Wisp {
		float angle;
		final float speedMul, inclination, node, precession;
		final float waveFreq, wavePhase, bobFreq, bobPhase, pulseFreq, pulsePhase;
		float presence = 0.0F;

		final double[] trailX = new double[TRAIL_CAPACITY];
		final double[] trailY = new double[TRAIL_CAPACITY];
		final double[] trailZ = new double[TRAIL_CAPACITY];
		final float[] trailT = new float[TRAIL_CAPACITY];
		int trailHead = -1;
		int trailCount = 0;

		Wisp(int index, java.util.Random rnd) {
			// Spread evenly by golden angle so any count 2..8 looks balanced
			this.angle = index * 2.39996F + rnd.nextFloat() * 0.3F;
			this.speedMul = 0.85F + rnd.nextFloat() * 0.35F;
			this.inclination = (rnd.nextFloat() - 0.5F) * 1.05F;
			this.node = rnd.nextFloat() * Mth.TWO_PI;
			this.precession = (rnd.nextBoolean() ? 1.0F : -1.0F) * (0.15F + rnd.nextFloat() * 0.25F);
			this.waveFreq = 1.1F + rnd.nextFloat() * 0.9F;
			this.wavePhase = rnd.nextFloat() * Mth.TWO_PI;
			this.bobFreq = 1.3F + rnd.nextFloat() * 1.0F;
			this.bobPhase = rnd.nextFloat() * Mth.TWO_PI;
			this.pulseFreq = 2.2F + rnd.nextFloat() * 1.6F;
			this.pulsePhase = rnd.nextFloat() * Mth.TWO_PI;
		}

		void pushTrail(double x, double y, double z, float t) {
			if (this.trailCount > 0) {
				int h = this.trailHead;
				if (t - this.trailT[h] < TRAIL_MIN_STEP) {
					// Keep the newest point glued to the live position between samples
					this.trailX[h] = x;
					this.trailY[h] = y;
					this.trailZ[h] = z;
					return;
				}
			}
			this.trailHead = (this.trailHead + 1) % TRAIL_CAPACITY;
			this.trailX[this.trailHead] = x;
			this.trailY[this.trailHead] = y;
			this.trailZ[this.trailHead] = z;
			this.trailT[this.trailHead] = t;
			this.trailCount = Math.min(TRAIL_CAPACITY, this.trailCount + 1);
		}

		/** i = 0 → newest sample. */
		int trailIndex(int i) {
			return ((this.trailHead - i) % TRAIL_CAPACITY + TRAIL_CAPACITY) % TRAIL_CAPACITY;
		}
	}

	/**
	 * Growable camera-relative vertex buffer. Quads are emitted front-facing (CCW towards the camera),
	 * so they survive back-face culling; closed meshes simply drop their back-facing quads.
	 */
	private static final class Mesh {
		float[] pos = new float[4096 * 3];
		float[] uv = new float[4096 * 2];
		int[] col = new int[4096];
		int vertexCount = 0;

		void reset() {
			this.vertexCount = 0;
		}

		void quad(float x0, float y0, float z0, float u0, float v0, int c0,
				  float x1, float y1, float z1, float u1, float v1, int c1,
				  float x2, float y2, float z2, float u2, float v2, int c2,
				  float x3, float y3, float z3, float u3, float v3, int c3,
				  boolean flipIfBackFacing) {
			// Facing test against camera at origin: front ⇔ dot((v1-v0)×(v2-v0), -v0) > 0
			float ax = x1 - x0, ay = y1 - y0, az = z1 - z0;
			float bx = x2 - x0, by = y2 - y0, bz = z2 - z0;
			float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
			// Degenerate first triangle (e.g. sphere pole) → use the other diagonal
			if (nx * nx + ny * ny + nz * nz < 1.0E-14F) {
				float cx = x3 - x0, cy = y3 - y0, cz = z3 - z0;
				nx = by * cz - bz * cy;
				ny = bz * cx - bx * cz;
				nz = bx * cy - by * cx;
			}
			boolean front = -(nx * x0 + ny * y0 + nz * z0) > 0.0F;
			if (!front && !flipIfBackFacing) {
				return;
			}
			ensure(4);
			if (front) {
				put(x0, y0, z0, u0, v0, c0);
				put(x1, y1, z1, u1, v1, c1);
				put(x2, y2, z2, u2, v2, c2);
				put(x3, y3, z3, u3, v3, c3);
			} else {
				put(x0, y0, z0, u0, v0, c0);
				put(x3, y3, z3, u3, v3, c3);
				put(x2, y2, z2, u2, v2, c2);
				put(x1, y1, z1, u1, v1, c1);
			}
		}

		private void put(float x, float y, float z, float u, float v, int c) {
			int i = this.vertexCount;
			this.pos[i * 3] = x;
			this.pos[i * 3 + 1] = y;
			this.pos[i * 3 + 2] = z;
			this.uv[i * 2] = u;
			this.uv[i * 2 + 1] = v;
			this.col[i] = c;
			this.vertexCount++;
		}

		private void ensure(int extra) {
			int need = this.vertexCount + extra;
			if (need <= this.col.length) {
				return;
			}
			int cap = Math.max(need, this.col.length * 2);
			this.pos = java.util.Arrays.copyOf(this.pos, cap * 3);
			this.uv = java.util.Arrays.copyOf(this.uv, cap * 2);
			this.col = java.util.Arrays.copyOf(this.col, cap);
		}

		float[] snapshotPos() {
			return java.util.Arrays.copyOf(this.pos, this.vertexCount * 3);
		}

		float[] snapshotUv() {
			return java.util.Arrays.copyOf(this.uv, this.vertexCount * 2);
		}

		int[] snapshotCol() {
			return java.util.Arrays.copyOf(this.col, this.vertexCount);
		}
	}
}
