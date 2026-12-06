package com.example.client.modules.visual;

import com.example.bridge.LauncherBridge;
import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.ui.MagneticTheme;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Arrow Trails – clean ribbons behind flying arrows, plus an optional impact wave on the struck block face.
 *
 * <p>Every frame each tracked arrow contributes an interpolated position sample (sub-tick smooth). Samples are
 * timestamped and age out after the configured trail length. The ribbon is rebuilt every frame as a
 * camera-facing strip: samples are Catmull-Rom subdivided, the strip's side vector is derived from the
 * <em>subdivided</em> tangent and kept sign-continuous (so it never flips / twists when the arrow curves or
 * points at the camera), and the first ~0.7 blocks behind the arrow origin are clipped away so the trail starts
 * exactly at the fletching instead of overlapping the arrow model. Geometry goes through
 * {@code entityTranslucentEmissive} (alpha blended, unculled, full-bright) as a soft halo + crisp core, which
 * stays readable on both bright sky and dark terrain.</p>
 *
 * <p>Impact waves: when a tracked arrow transitions from flying to stuck, the block hit is resolved with a ray
 * cast along its last velocity and a ripple expands from the exact impact point across that face only
 * (tessellated within the face's shape bounds). {@code SMOOTH} renders an anti-aliased gradient ring;
 * {@code MINECRAFT} quantises the wave onto the block's 16×16 texel grid with stepped alpha and 20 fps timing.</p>
 */
public final class ArrowTrailRenderer {
	private static final Identifier GLOW_TEX = Identifier.fromNamespaceAndPath("magnetic-client", "visual/arrow_trail_glow");
	private static final int MAX_SAMPLES = 96;
	private static final int MAX_TRAILS = 96;
	private static final int MAX_IMPACTS = 32;
	private static final int SUBDIV = 4;
	private static final double MAX_DIST_SQ = 160.0 * 160.0;
	private static final float MIN_SAMPLE_DIST_SQ = 0.0004F;
	private static final int FULL_BRIGHT = 0x00F000F0;
	/** Distance from the arrow origin back to the end of its fletching (vanilla model spans -12..+4 px). */
	private static final float TAIL_OFFSET = 0.68F;
	/** Alpha ramp right behind the fletching so the ribbon does not start with a hard edge. */
	private static final float HEAD_FADE = 0.22F;
	private static final float IMPACT_LIFE = 0.9F;
	/** Texture columns: core (crisp plateau) and halo (soft gaussian) profiles across the ribbon. */
	private static final float U_CORE = 0.25F;
	private static final float U_HALO = 0.75F;

	private static boolean registered = false;
	private static boolean textureReady = false;
	private static long lastFrameNs = 0L;
	private static float timeSec = 0.0F;

	private static final Int2ObjectOpenHashMap<Trail> TRAILS = new Int2ObjectOpenHashMap<>();
	private static final List<Impact> IMPACTS = new ArrayList<>();
	/** Arrow ids that already spawned an impact wave for their current stick (dedupe hook + fallback). */
	private static final it.unimi.dsi.fastutil.ints.IntOpenHashSet IMPACTED = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
	private static int lastBaseColor = 0;
	private static final Mesh MESH = new Mesh();

	// Scratch buffers for the subdivided centre line
	private static float[] lineX = new float[512];
	private static float[] lineY = new float[512];
	private static float[] lineZ = new float[512];
	private static float[] lineLife = new float[512];
	private static float[] lineDist = new float[512];

	private ArrowTrailRenderer() {
	}

	public static synchronized void register() {
		if (registered) {
			return;
		}
		registered = true;
		LevelRenderEvents.COLLECT_SUBMITS.register(ArrowTrailRenderer::onCollectSubmits);
	}

	/** Ring buffer of timestamped world-space samples (newest at {@code head}). */
	private static final class Trail {
		final double[] x = new double[MAX_SAMPLES];
		final double[] y = new double[MAX_SAMPLES];
		final double[] z = new double[MAX_SAMPLES];
		final float[] t = new float[MAX_SAMPLES];
		int head = -1;
		int count = 0;
		float hueSeed;
		boolean seen;
		/** Arrow is stuck and "Fade Out When Stuck" is off: keep the trail frozen in place. */
		boolean frozen;

		void push(double px, double py, double pz, float time) {
			if (this.count > 0) {
				double dx = px - this.x[this.head], dy = py - this.y[this.head], dz = pz - this.z[this.head];
				if (dx * dx + dy * dy + dz * dz < MIN_SAMPLE_DIST_SQ) {
					return;
				}
			}
			this.head = (this.head + 1) % MAX_SAMPLES;
			this.x[this.head] = px;
			this.y[this.head] = py;
			this.z[this.head] = pz;
			this.t[this.head] = time;
			this.count = Math.min(MAX_SAMPLES, this.count + 1);
		}

		/** i = 0 is the newest sample. */
		int idx(int i) {
			return ((this.head - i) % MAX_SAMPLES + MAX_SAMPLES) % MAX_SAMPLES;
		}

		void trim(float now, float maxAge) {
			while (this.count > 0 && now - this.t[idx(this.count - 1)] > maxAge) {
				this.count--;
			}
		}
	}

	/** Impact ripple on one block face. Face-local axes: u/v span the face, the plane sits at {@code plane}. */
	private record Impact(Direction face, double plane, double u0, double u1, double v0, double v1,
						  double hitU, double hitV, double cellOriginU, double cellOriginV, int rgb, float born) {
	}

	// ───────────────────────────── Frame ─────────────────────────────

	private static void onCollectSubmits(LevelRenderContext ctx) {
		long now = System.nanoTime();
		float dt = lastFrameNs == 0L ? 0.0F : Mth.clamp((now - lastFrameNs) / 1_000_000_000.0F, 0.0F, 0.1F);
		lastFrameNs = now;

		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) {
			TRAILS.clear();
			IMPACTS.clear();
			IMPACTED.clear();
			return;
		}
		boolean enabled = MagneticModules.isEnabled(ModuleId.ARROW_TRAILS);
		if (!enabled && TRAILS.isEmpty() && IMPACTS.isEmpty()) {
			return;
		}
		timeSec += dt;
		if (timeSec > 100_000.0F) {
			timeSec = 0.0F;
			TRAILS.clear();
			IMPACTS.clear();
		}

		var cfg = MagneticModules.config();
		float maxAge = Mth.clamp(cfg.arrowTrailsLength, 0.15F, 2.0F);
		float partialTicks = McCompat.worldPartialTicks(mc, ctx);
		Vec3 cam = ctx.levelState().cameraRenderState.pos;
		int accentRgb = cfg.arrowTrailsSyncAccent
			? MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState())
			: cfg.arrowTrailsColor;
		int baseColor = vibrant(accentRgb & 0xFFFFFF);
		lastBaseColor = baseColor;
		if (IMPACTED.size() > 1024) {
			IMPACTED.clear(); // long-despawned arrows; live ones are re-armed by the next in-ground sample
		}

		for (Trail tr : TRAILS.values()) {
			tr.seen = false;
			tr.frozen = false;
		}
		if (enabled) {
			for (Entity e : mc.level.entitiesForRendering()) {
				if (!(e instanceof AbstractArrow arrow) || e.isRemoved()) {
					continue;
				}
				if (cfg.arrowTrailsOnlyOwn && arrow.getOwner() != mc.player) {
					continue;
				}
				Vec3 p = e.getPosition(partialTicks);
				if (p.distanceToSqr(cam) > MAX_DIST_SQ) {
					continue;
				}
				Vec3 vel = arrow.getDeltaMovement();
				boolean stuck = vel.lengthSqr() < 1.0E-4;
				Trail tr = TRAILS.get(e.getId());
				if (tr == null) {
					if (stuck || TRAILS.size() >= MAX_TRAILS) {
						continue;
					}
					tr = new Trail();
					tr.hueSeed = (e.getId() * 0.618034F) % 1.0F;
					TRAILS.put(e.getId(), tr);
				}
				tr.seen = true;
				if (!stuck) {
					// Sample the arrow origin: that is the shaft axis of the vanilla model
					tr.push(p.x, p.y, p.z, timeSec);
				} else if (!cfg.arrowTrailsHideInGround) {
					tr.frozen = true;
				}
			}
		}

		float width = Mth.clamp(cfg.arrowTrailsWidth, 0.04F, 0.4F);
		float glow = Mth.clamp(cfg.arrowTrailsGlow, 0.2F, 2.0F);
		int fade = switch (cfg.arrowTrailsFade == null ? "SMOOTH" : cfg.arrowTrailsFade) {
			case "LINEAR" -> 1;
			case "TAPER" -> 2;
			default -> 0;
		};

		MESH.reset();
		ObjectIterator<Int2ObjectMap.Entry<Trail>> it = TRAILS.int2ObjectEntrySet().fastIterator();
		while (it.hasNext()) {
			Trail tr = it.next().getValue();
			if (tr.frozen) {
				for (int i = 0; i < tr.count; i++) {
					tr.t[tr.idx(i)] += dt;
				}
			}
			tr.trim(timeSec, maxAge);
			if (tr.count == 0 || (!tr.seen && tr.count < 2)) {
				it.remove();
				continue;
			}
			buildTrail(tr, cam, maxAge, width, glow, fade, baseColor, cfg.arrowTrailsRainbow);
		}

		boolean pixel = "MINECRAFT".equals(cfg.arrowTrailsImpactStyle);
		for (int i = IMPACTS.size() - 1; i >= 0; i--) {
			Impact im = IMPACTS.get(i);
			float t = (timeSec - im.born()) / IMPACT_LIFE;
			if (t >= 1.0F || t < 0.0F) {
				IMPACTS.remove(i);
				continue;
			}
			if (pixel) {
				buildImpactPixel(im, t, cam, glow);
			} else {
				buildImpactSmooth(im, t, cam, glow);
			}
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
		ctx.submitNodeCollector().submitCustomGeometry(poseStack, RenderTypes.entityTranslucentEmissive(GLOW_TEX),
			(pose, consumer) -> emitAll(pose, consumer, pos, uv, col, verts));
		poseStack.popPose();
	}

	// ───────────────────────────── Trail geometry ─────────────────────────────

	private static void ensureLineCapacity(int n) {
		if (n <= lineX.length) {
			return;
		}
		int cap = Math.max(n, lineX.length * 2);
		lineX = java.util.Arrays.copyOf(lineX, cap);
		lineY = java.util.Arrays.copyOf(lineY, cap);
		lineZ = java.util.Arrays.copyOf(lineZ, cap);
		lineLife = java.util.Arrays.copyOf(lineLife, cap);
		lineDist = java.util.Arrays.copyOf(lineDist, cap);
	}

	private static void buildTrail(Trail tr, Vec3 cam, float maxAge, float width, float glow, int fade,
								   int baseColor, boolean rainbow) {
		int n = tr.count;
		if (n < 2) {
			return;
		}
		// 1) Subdivided, camera-relative centre line (newest → oldest) with cumulative arc length
		ensureLineCapacity((n - 1) * SUBDIV + 2);
		int m = 0;
		for (int i = 0; i < n - 1; i++) {
			int i0 = tr.idx(Math.max(0, i - 1));
			int i1 = tr.idx(i);
			int i2 = tr.idx(i + 1);
			int i3 = tr.idx(Math.min(n - 1, i + 2));
			int steps = (i == n - 2) ? SUBDIV + 1 : SUBDIV;
			for (int s = 0; s < steps; s++) {
				float u = (float) s / SUBDIV;
				float px = (float) (catmull(tr.x[i0], tr.x[i1], tr.x[i2], tr.x[i3], u) - cam.x);
				float py = (float) (catmull(tr.y[i0], tr.y[i1], tr.y[i2], tr.y[i3], u) - cam.y);
				float pz = (float) (catmull(tr.z[i0], tr.z[i1], tr.z[i2], tr.z[i3], u) - cam.z);
				if (m > 0) {
					float dx = px - lineX[m - 1], dy = py - lineY[m - 1], dz = pz - lineZ[m - 1];
					float d = Mth.sqrt(dx * dx + dy * dy + dz * dz);
					if (d < 1.0E-4F) {
						continue;
					}
					lineDist[m] = lineDist[m - 1] + d;
				} else {
					lineDist[0] = 0.0F;
				}
				float age = timeSec - Mth.lerp(u, tr.t[i1], tr.t[i2]);
				lineX[m] = px;
				lineY[m] = py;
				lineZ[m] = pz;
				lineLife[m] = Mth.clamp(1.0F - age / maxAge, 0.0F, 1.0F);
				m++;
			}
		}
		if (m < 2 || lineDist[m - 1] <= TAIL_OFFSET + 0.02F) {
			return;
		}

		// 2) Clip the part hidden by the arrow model: start exactly at TAIL_OFFSET along the path
		int first = 1;
		while (first < m && lineDist[first] <= TAIL_OFFSET) {
			first++;
		}
		if (first >= m) {
			return;
		}
		{
			int a = first - 1;
			float k = (TAIL_OFFSET - lineDist[a]) / Math.max(1.0E-5F, lineDist[first] - lineDist[a]);
			first = a;
			lineX[a] = Mth.lerp(k, lineX[a], lineX[a + 1]);
			lineY[a] = Mth.lerp(k, lineY[a], lineY[a + 1]);
			lineZ[a] = Mth.lerp(k, lineZ[a], lineZ[a + 1]);
			lineLife[a] = Mth.lerp(k, lineLife[a], lineLife[a + 1]);
			lineDist[a] = TAIL_OFFSET;
		}

		// 3) Camera-facing strip with sign-continuous side vectors (no twisting / self-intersection)
		float prevSX = 0.0F, prevSY = 0.0F, prevSZ = 0.0F;
		boolean hasSide = false;
		float[] sideX = new float[m], sideY = new float[m], sideZ = new float[m];
		for (int i = first; i < m; i++) {
			int a = Math.max(first, i - 1);
			int b = Math.min(m - 1, i + 1);
			float tx = lineX[b] - lineX[a], ty = lineY[b] - lineY[a], tz = lineZ[b] - lineZ[a];
			float tl = Mth.sqrt(tx * tx + ty * ty + tz * tz);
			float vl = Mth.sqrt(lineX[i] * lineX[i] + lineY[i] * lineY[i] + lineZ[i] * lineZ[i]);
			float sx = 0.0F, sy = 0.0F, sz = 0.0F;
			boolean ok = false;
			if (tl > 1.0E-6F && vl > 1.0E-4F) {
				tx /= tl;
				ty /= tl;
				tz /= tl;
				float vx = -lineX[i] / vl, vy = -lineY[i] / vl, vz = -lineZ[i] / vl;
				sx = ty * vz - tz * vy;
				sy = tz * vx - tx * vz;
				sz = tx * vy - ty * vx;
				float sl = Mth.sqrt(sx * sx + sy * sy + sz * sz);
				// sl = sin(angle between tangent and view): near 0 the strip is seen edge-on → reuse the last side
				if (sl > 0.06F) {
					sx /= sl;
					sy /= sl;
					sz /= sl;
					ok = true;
				}
			}
			if (!ok) {
				if (!hasSide) {
					sx = 0.0F;
					sy = 1.0F;
					sz = 0.0F;
				} else {
					sx = prevSX;
					sy = prevSY;
					sz = prevSZ;
				}
			} else if (hasSide && sx * prevSX + sy * prevSY + sz * prevSZ < 0.0F) {
				sx = -sx;
				sy = -sy;
				sz = -sz;
			}
			sideX[i] = sx;
			sideY[i] = sy;
			sideZ[i] = sz;
			prevSX = sx;
			prevSY = sy;
			prevSZ = sz;
			hasSide = true;
		}

		// Two passes: soft halo underneath, crisp core on top
		for (int pass = 0; pass < 2; pass++) {
			boolean halo = pass == 0;
			float u = halo ? U_HALO : U_CORE;
			float wMul = halo ? 2.6F : 1.0F;
			float aMul = halo ? 0.42F * glow : Math.min(1.0F, 0.72F + 0.28F * glow);
			float pX0 = 0, pY0 = 0, pZ0 = 0, pX1 = 0, pY1 = 0, pZ1 = 0;
			int pc = 0;
			for (int i = first; i < m; i++) {
				float life = lineLife[i];
				float alphaK;
				float widthK;
				switch (fade) {
					case 1 -> {
						alphaK = life;
						widthK = 1.0F;
					}
					case 2 -> {
						alphaK = (float) Math.sqrt(life);
						widthK = life;
					}
					default -> {
						alphaK = life * life * (3.0F - 2.0F * life);
						widthK = 0.4F + 0.6F * life;
					}
				}
				float head = Mth.clamp((lineDist[i] - TAIL_OFFSET) / HEAD_FADE, 0.0F, 1.0F);
				head = head * head * (3.0F - 2.0F * head);
				float w = width * 0.5F * wMul * widthK * (0.55F + 0.45F * head);
				int rgb = rainbow ? hsvToRgb((tr.hueSeed + timeSec * 0.35F + (1.0F - life) * 0.6F) % 1.0F, 0.8F, 1.0F) : baseColor;
				if (!halo) {
					// Slightly hotter centre near the arrow keeps the core readable on bright sky
					rgb = lerpRgb(rgb, 0xFFFFFF, 0.18F * life * head);
				}
				int c = argb(Mth.clamp(aMul * alphaK * head, 0.0F, 1.0F), rgb);
				float x0 = lineX[i] - sideX[i] * w, y0 = lineY[i] - sideY[i] * w, z0 = lineZ[i] - sideZ[i] * w;
				float x1 = lineX[i] + sideX[i] * w, y1 = lineY[i] + sideY[i] * w, z1 = lineZ[i] + sideZ[i] * w;
				if (i > first && ((pc | c) >>> 24) != 0) {
					MESH.quad(
						pX0, pY0, pZ0, u, 0.0F, pc,
						pX1, pY1, pZ1, u, 1.0F, pc,
						x1, y1, z1, u, 1.0F, c,
						x0, y0, z0, u, 0.0F, c);
				}
				pX0 = x0;
				pY0 = y0;
				pZ0 = z0;
				pX1 = x1;
				pY1 = y1;
				pZ1 = z1;
				pc = c;
			}
		}
	}

	// ───────────────────────────── Impact waves ─────────────────────────────

	/**
	 * Impact entry point, called from {@code AbstractArrowImpactMixin} on the client tick thread:
	 * <ul>
	 *   <li>{@code hit != null}: vanilla {@code onHitBlock} fired – exact block, face and location;</li>
	 *   <li>{@code hit == null}: fallback for a not-in-ground → in-ground transition the client did not simulate
	 *       (fast arrows / server sync) – the face is resolved with a ray cast from {@code from} to {@code to}.</li>
	 * </ul>
	 * Each arrow fires at most once per stick ({@link #onArrowReleased} re-arms it if it gets knocked loose).
	 */
	public static void onArrowImpact(AbstractArrow arrow, BlockHitResult hit, Vec3 from, Vec3 to, Vec3 lastVel) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null || arrow.level() != mc.level) {
			return;
		}
		var cfg = MagneticModules.config();
		if (!MagneticModules.isEnabled(ModuleId.ARROW_TRAILS) || !cfg.arrowTrailsImpactWave) {
			return;
		}
		if (cfg.arrowTrailsOnlyOwn && arrow.getOwner() != mc.player) {
			return;
		}
		int id = arrow.getId();
		if (IMPACTED.contains(id)) {
			return;
		}
		if (hit == null || hit.getType() != HitResult.Type.BLOCK) {
			hit = resolveHit(mc, arrow, from, to, lastVel);
			if (hit == null) {
				return;
			}
		}
		if (hit.getLocation().distanceToSqr(mc.player.position()) > MAX_DIST_SQ) {
			return;
		}
		IMPACTED.add(id);
		Trail tr = TRAILS.get(id);
		float hue = tr != null ? tr.hueSeed : (id * 0.618034F) % 1.0F;
		int base = lastBaseColor != 0 ? lastBaseColor : vibrant((cfg.arrowTrailsSyncAccent
			? MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState()) : cfg.arrowTrailsColor) & 0xFFFFFF);
		int rgb = cfg.arrowTrailsRainbow ? hsvToRgb((hue + timeSec * 0.35F) % 1.0F, 0.8F, 1.0F) : base;
		addImpact(mc, hit, rgb);
	}

	/** The arrow left the ground (knocked loose / picked up): allow a new wave on its next impact. */
	public static void onArrowReleased(int entityId) {
		IMPACTED.remove(entityId);
	}

	public static void onArrowRemoved(int entityId) {
		IMPACTED.remove(entityId);
	}

	private static BlockHitResult resolveHit(Minecraft mc, AbstractArrow arrow, Vec3 from, Vec3 to, Vec3 lastVel) {
		Vec3 dir = to.subtract(from);
		if (dir.lengthSqr() < 1.0E-6 && lastVel != null) {
			dir = lastVel;
		}
		double len = dir.length();
		if (len < 1.0E-5) {
			return null;
		}
		Vec3 n = dir.scale(1.0 / len);
		// Extend both ends: the stuck position can sit inside the block, and very fast arrows may skip the surface
		Vec3 start = from.subtract(n.scale(0.6));
		Vec3 end = to.add(n.scale(1.0));
		BlockHitResult r = mc.level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, arrow));
		return r != null && r.getType() == HitResult.Type.BLOCK ? r : null;
	}

	private static void addImpact(Minecraft mc, BlockHitResult hit, int rgb) {
		BlockPos bp = hit.getBlockPos();
		BlockState state = mc.level.getBlockState(bp);
		AABB box;
		try {
			VoxelShape shape = state.getShape(mc.level, bp);
			box = shape.isEmpty() ? new AABB(0, 0, 0, 1, 1, 1) : shape.bounds();
		} catch (Throwable t) {
			box = new AABB(0, 0, 0, 1, 1, 1);
		}
		box = box.move(bp.getX(), bp.getY(), bp.getZ());
		Direction face = hit.getDirection();
		Vec3 loc = hit.getLocation();
		double plane;
		double u0, u1, v0, v1, hu, hv, ou, ov;
		switch (face.getAxis()) {
			case X -> {
				plane = face == Direction.EAST ? box.maxX : box.minX;
				u0 = box.minZ; u1 = box.maxZ; v0 = box.minY; v1 = box.maxY;
				hu = loc.z; hv = loc.y; ou = bp.getZ(); ov = bp.getY();
			}
			case Y -> {
				plane = face == Direction.UP ? box.maxY : box.minY;
				u0 = box.minX; u1 = box.maxX; v0 = box.minZ; v1 = box.maxZ;
				hu = loc.x; hv = loc.z; ou = bp.getX(); ov = bp.getZ();
			}
			default -> {
				plane = face == Direction.SOUTH ? box.maxZ : box.minZ;
				u0 = box.minX; u1 = box.maxX; v0 = box.minY; v1 = box.maxY;
				hu = loc.x; hv = loc.y; ou = bp.getX(); ov = bp.getY();
			}
		}
		if (u1 - u0 < 1.0E-3 || v1 - v0 < 1.0E-3) {
			return;
		}
		hu = Mth.clamp(hu, u0, u1);
		hv = Mth.clamp(hv, v0, v1);
		if (IMPACTS.size() >= MAX_IMPACTS) {
			IMPACTS.remove(0);
		}
		IMPACTS.add(new Impact(face, plane, u0, u1, v0, v1, hu, hv, ou, ov, rgb, timeSec));
	}

	/** Wave intensity (0..1) at distance {@code d} from the impact point, normalised age {@code t}. */
	private static float waveIntensity(float d, float t) {
		float ease = 1.0F - (1.0F - t) * (1.0F - t) * (1.0F - t);
		float r = 0.95F * ease;
		float bw = 0.06F + 0.09F * t;
		float x = (d - r) / bw;
		float ring = (float) Math.exp(-x * x);
		float t2 = Mth.clamp((t - 0.2F) / 0.8F, 0.0F, 1.0F);
		float r2 = 0.8F * (1.0F - (1.0F - t2) * (1.0F - t2) * (1.0F - t2));
		float x2 = (d - r2) / (bw * 0.8F);
		float ring2 = t > 0.2F ? 0.45F * (float) Math.exp(-x2 * x2) : 0.0F;
		float flashR = 0.16F;
		float flash = (1.0F - t) * (1.0F - t) * (1.0F - t) * (float) Math.exp(-(d / flashR) * (d / flashR));
		float inner = d < r ? 0.12F * (1.0F - d / Math.max(0.01F, r)) * (1.0F - t) : 0.0F;
		return Mth.clamp(ring + ring2 + flash + inner, 0.0F, 1.0F);
	}

	private static void buildImpactSmooth(Impact im, float t, Vec3 cam, float glow) {
		final int perBlock = 24;
		float fadeK = (float) Math.pow(1.0F - t, 1.3F) * Math.min(1.0F, 0.8F + 0.2F * glow);
		int nu = Math.max(1, (int) Math.ceil((im.u1() - im.u0()) * perBlock));
		int nv = Math.max(1, (int) Math.ceil((im.v1() - im.v0()) * perBlock));
		float[] prevRow = new float[nu + 1];
		float[] row = new float[nu + 1];
		for (int j = 0; j <= nv; j++) {
			double v = im.v0() + (im.v1() - im.v0()) * j / nv;
			for (int i = 0; i <= nu; i++) {
				double u = im.u0() + (im.u1() - im.u0()) * i / nu;
				float d = (float) Math.hypot(u - im.hitU(), v - im.hitV());
				row[i] = waveIntensity(d, t) * fadeK;
			}
			if (j > 0) {
				double vA = im.v0() + (im.v1() - im.v0()) * (j - 1) / nv;
				for (int i = 0; i < nu; i++) {
					float a00 = prevRow[i], a10 = prevRow[i + 1], a01 = row[i], a11 = row[i + 1];
					if (a00 < 0.004F && a10 < 0.004F && a01 < 0.004F && a11 < 0.004F) {
						continue;
					}
					double uA = im.u0() + (im.u1() - im.u0()) * i / nu;
					double uB = im.u0() + (im.u1() - im.u0()) * (i + 1) / nu;
					faceQuad(im, cam, uA, vA, uB, v,
						argb(a00, im.rgb()), argb(a10, im.rgb()), argb(a11, im.rgb()), argb(a01, im.rgb()));
				}
			}
			float[] sw = prevRow;
			prevRow = row;
			row = sw;
		}
	}

	private static void buildImpactPixel(Impact im, float t, Vec3 cam, float glow) {
		// Retro timing: advance the wave in 20 fps steps
		float tq = Math.min(0.999F, (float) Math.floor(t * IMPACT_LIFE * 20.0F) / (IMPACT_LIFE * 20.0F));
		float fadeK = (float) Math.pow(1.0F - tq, 1.1F) * Math.min(1.0F, 0.85F + 0.15F * glow);
		final double cell = 1.0 / 16.0;
		int ci0 = (int) Math.floor((im.u0() - im.cellOriginU()) / cell + 1.0E-6);
		int ci1 = (int) Math.ceil((im.u1() - im.cellOriginU()) / cell - 1.0E-6);
		int cj0 = (int) Math.floor((im.v0() - im.cellOriginV()) / cell + 1.0E-6);
		int cj1 = (int) Math.ceil((im.v1() - im.cellOriginV()) / cell - 1.0E-6);
		int hiRgb = lerpRgb(im.rgb(), 0xFFFFFF, 0.35F);
		for (int cj = cj0; cj < cj1; cj++) {
			double vA = Math.max(im.v0(), im.cellOriginV() + cj * cell);
			double vB = Math.min(im.v1(), im.cellOriginV() + (cj + 1) * cell);
			if (vB - vA < 1.0E-5) {
				continue;
			}
			for (int ci = ci0; ci < ci1; ci++) {
				double uA = Math.max(im.u0(), im.cellOriginU() + ci * cell);
				double uB = Math.min(im.u1(), im.cellOriginU() + (ci + 1) * cell);
				if (uB - uA < 1.0E-5) {
					continue;
				}
				double cu = im.cellOriginU() + (ci + 0.5) * cell;
				double cv = im.cellOriginV() + (cj + 0.5) * cell;
				float d = (float) Math.hypot(cu - im.hitU(), cv - im.hitV());
				float raw = waveIntensity(d, tq);
				// Stepped palette: 4 discrete levels like a 16× texture
				float level = raw >= 0.72F ? 1.0F : raw >= 0.42F ? 0.66F : raw >= 0.18F ? 0.33F : 0.0F;
				if (level <= 0.0F) {
					continue;
				}
				int h = (ci * 73856093) ^ (cj * 19349663);
				float jitter = 0.86F + 0.14F * ((h >>> 8) & 0xFF) / 255.0F;
				int rgb = level >= 1.0F ? hiRgb : im.rgb();
				int c = argb(Mth.clamp(level * jitter * fadeK, 0.0F, 1.0F), rgb);
				faceQuad(im, cam, uA, vA, uB, vB, c, c, c, c);
			}
		}
	}

	/** Emits a quad on the impact face in face-local (u, v), lifted slightly off the surface to avoid z-fighting. */
	private static void faceQuad(Impact im, Vec3 cam, double uA, double vA, double uB, double vB, int cAA, int cBA, int cBB, int cAB) {
		final double lift = 0.0035;
		Direction f = im.face();
		double w = im.plane() + (f.getAxisDirection() == Direction.AxisDirection.POSITIVE ? lift : -lift);
		float[] p = new float[12];
		double[][] uv = {{uA, vA}, {uB, vA}, {uB, vB}, {uA, vB}};
		for (int k = 0; k < 4; k++) {
			double x, y, z;
			switch (f.getAxis()) {
				case X -> {
					x = w;
					z = uv[k][0];
					y = uv[k][1];
				}
				case Y -> {
					y = w;
					x = uv[k][0];
					z = uv[k][1];
				}
				default -> {
					z = w;
					x = uv[k][0];
					y = uv[k][1];
				}
			}
			p[k * 3] = (float) (x - cam.x);
			p[k * 3 + 1] = (float) (y - cam.y);
			p[k * 3 + 2] = (float) (z - cam.z);
		}
		MESH.quad(
			p[0], p[1], p[2], U_CORE, 0.5F, cAA,
			p[3], p[4], p[5], U_CORE, 0.5F, cBA,
			p[6], p[7], p[8], U_CORE, 0.5F, cBB,
			p[9], p[10], p[11], U_CORE, 0.5F, cAB);
	}

	private static void emitAll(PoseStack.Pose pose, VertexConsumer consumer, float[] pos, float[] uv, int[] col, int verts) {
		for (int v = 0; v < verts; v++) {
			int p = v * 3;
			int t = v * 2;
			consumer.addVertex(pose, pos[p], pos[p + 1], pos[p + 2])
				.setColor(col[v])
				.setUv(uv[t], uv[t + 1])
				.setOverlay(OverlayTexture.NO_OVERLAY)
				.setLight(FULL_BRIGHT)
				.setNormal(pose, 0.0F, 1.0F, 0.0F);
		}
	}

	// ───────────────────────────── Helpers ─────────────────────────────

	private static double catmull(double p0, double p1, double p2, double p3, float t) {
		double t2 = t * t;
		double t3 = t2 * t;
		return 0.5 * ((2.0 * p1) + (-p0 + p2) * t + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2 + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3);
	}

	private static int argb(float a, int rgb) {
		return (Mth.clamp(Math.round(a * 255.0F), 0, 255) << 24) | (rgb & 0x00FFFFFF);
	}

	private static int lerpRgb(int a, int b, float t) {
		int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
		int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
		return (Math.round(ar + (br - ar) * t) << 16) | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
	}

	private static float smooth(float e0, float e1, float x) {
		float t = Mth.clamp((x - e0) / (e1 - e0), 0.0F, 1.0F);
		return t * t * (3.0F - 2.0F * t);
	}

	/** Boosts saturation / value of the configured colour so the trail reads clearly in any lighting. */
	private static int vibrant(int rgb) {
		float r = ((rgb >> 16) & 0xFF) / 255.0F, g = ((rgb >> 8) & 0xFF) / 255.0F, b = (rgb & 0xFF) / 255.0F;
		float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
		if (max < 1.0E-3F) {
			return 0x404040;
		}
		float delta = max - min;
		float h;
		if (delta < 1.0E-4F) {
			return lerpRgb(rgb, 0xFFFFFF, 0.15F);
		} else if (max == r) {
			h = ((g - b) / delta) / 6.0F;
		} else if (max == g) {
			h = ((b - r) / delta + 2.0F) / 6.0F;
		} else {
			h = ((r - g) / delta + 4.0F) / 6.0F;
		}
		if (h < 0.0F) {
			h += 1.0F;
		}
		float s = Math.min(1.0F, delta / max * 1.15F);
		float v = Math.max(0.85F, max);
		return hsvToRgb(h, s, v);
	}

	private static int hsvToRgb(float h, float s, float v) {
		return Mth.hsvToRgb(h, s, v) & 0x00FFFFFF;
	}

	private static void ensureTexture(Minecraft mc) {
		if (textureReady) {
			return;
		}
		try {
			int n = 64;
			NativeImage img = new NativeImage(n, n, false);
			for (int y = 0; y < n; y++) {
				float d = Math.abs((y + 0.5F) / n - 0.5F) * 2.0F; // 0 at ribbon centre, 1 at its edge
				// Core: solid plateau with an anti-aliased shoulder; halo: soft gaussian falloff
				float core = 1.0F - smooth(0.5F, 1.0F, d);
				float halo = (float) Math.exp(-d * d * 3.2F) * (1.0F - d * d);
				int ca = Math.round(Mth.clamp(core, 0.0F, 1.0F) * 255.0F);
				int ha = Math.round(Mth.clamp(halo, 0.0F, 1.0F) * 255.0F);
				for (int x = 0; x < n; x++) {
					img.setPixel(x, y, ((x < n / 2 ? ca : ha) << 24) | 0x00FFFFFF);
				}
			}
			mc.getTextureManager().register(GLOW_TEX, new DynamicTexture(() -> "magnetic_arrow_trail_glow", img));
			textureReady = true;
		} catch (Throwable t) {
			org.slf4j.LoggerFactory.getLogger("MagneticArrowTrails").warn("Failed to create arrow trail texture: {}", t.toString());
		}
	}

	/** Growable reused vertex buffer (camera-relative positions). */
	private static final class Mesh {
		float[] pos = new float[2048 * 3];
		float[] uv = new float[2048 * 2];
		int[] col = new int[2048];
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
