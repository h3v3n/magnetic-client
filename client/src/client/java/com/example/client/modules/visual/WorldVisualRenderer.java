package com.example.client.modules.visual;

import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.hud.TntCountdownHelper;
import com.example.client.render.MotionEngine;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Locale;

/**
 * Unified 3D world visualizer using Minecraft 26.3's native Gizmo & Fabric LevelRenderEvents pipeline:
 * - #25 Waypoints (3D beacon beams & distance billboard labels)
 * - #26 Loot Beams (rarity-colored vertical beams on dropped items)
 * - #27 Hitboxes (custom boxes & eye sight lines without F3 clutter)
 * - #28 Block Highlight (separate outline / fill opacity; Static, Breathing, Wave, Smooth Glide, Corner Brackets)
 * - #15 TNT Countdown 3D floating timer label
 */
public final class WorldVisualRenderer {
	private static boolean registered = false;

	private static MotionEngine.TimedValue bhMinX, bhMinY, bhMinZ;
	private static MotionEngine.TimedValue bhMaxX, bhMaxY, bhMaxZ;
	private static BlockPos lastHighlightPos = null;

	private WorldVisualRenderer() {
	}

	public static synchronized void register() {
		if (registered) {
			return;
		}
		registered = true;

		LevelRenderEvents.BEFORE_BLOCK_OUTLINE.register(WorldVisualRenderer::onBeforeBlockOutline);
		LevelRenderEvents.BEFORE_GIZMOS.register(WorldVisualRenderer::onBeforeGizmos);
	}

	private static boolean onBeforeBlockOutline(LevelRenderContext ctx, BlockOutlineRenderState outlineState) {
		if (!MagneticModules.isEnabled(ModuleId.BLOCK_HIGHLIGHT) || outlineState == null) {
			return true;
		}
		var cfg = MagneticModules.config();
		VoxelShape shape = outlineState.shape();
		if (shape == null || shape.isEmpty()) {
			return true;
		}
		AABB targetBox = shape.bounds().move(outlineState.pos()).inflate(0.0025);

		if (bhMinX == null) {
			bhMinX = new MotionEngine.TimedValue((float) targetBox.minX);
			bhMinY = new MotionEngine.TimedValue((float) targetBox.minY);
			bhMinZ = new MotionEngine.TimedValue((float) targetBox.minZ);
			bhMaxX = new MotionEngine.TimedValue((float) targetBox.maxX);
			bhMaxY = new MotionEngine.TimedValue((float) targetBox.maxY);
			bhMaxZ = new MotionEngine.TimedValue((float) targetBox.maxZ);
		}

		migrateBlockHighlight(cfg);
		String style = cfg.blockHighlightStyle == null ? "STATIC" : cfg.blockHighlightStyle;
		AABB drawBox;
		if ("SMOOTH_GLIDE".equals(style)) {
			if (lastHighlightPos == null || lastHighlightPos.distSqr(outlineState.pos()) > 64.0) {
				bhMinX.snap((float) targetBox.minX);
				bhMinY.snap((float) targetBox.minY);
				bhMinZ.snap((float) targetBox.minZ);
				bhMaxX.snap((float) targetBox.maxX);
				bhMaxY.snap((float) targetBox.maxY);
				bhMaxZ.snap((float) targetBox.maxZ);
			} else {
				bhMinX.setTarget((float) targetBox.minX);
				bhMinY.setTarget((float) targetBox.minY);
				bhMinZ.setTarget((float) targetBox.minZ);
				bhMaxX.setTarget((float) targetBox.maxX);
				bhMaxY.setTarget((float) targetBox.maxY);
				bhMaxZ.setTarget((float) targetBox.maxZ);
			}
			lastHighlightPos = outlineState.pos();
			drawBox = new AABB(bhMinX.get(), bhMinY.get(), bhMinZ.get(), bhMaxX.get(), bhMaxY.get(), bhMaxZ.get());
		} else {
			lastHighlightPos = null; // next Smooth Glide activation starts snapped
			drawBox = targetBox;
		}

		float outlineA = Mth.clamp(cfg.blockHighlightOutlineOpacity, 0.0F, 1.0F);
		float fillA = Mth.clamp(cfg.blockHighlightFillOpacity, 0.0F, 1.0F);
		int strokeRgb = cfg.blockHighlightOutlineColor & 0x00FFFFFF;
		int fillRgb = cfg.blockHighlightFillColor & 0x00FFFFFF;
		float lw = Mth.clamp(cfg.blockHighlightLineWidth, 1.0F, 6.0F);
		float time = (System.nanoTime() % 3_600_000_000_000L) / 1.0E9F;

		switch (style) {
			case "BREATHING" -> {
				float k = 0.5F + 0.5F * Mth.sin(time * Mth.TWO_PI * 0.75F);
				float pulse = 0.45F + 0.55F * k;
				drawStaticBox(drawBox, strokeRgb, outlineA * pulse, fillRgb, fillA * (0.55F + 0.45F * k), lw * (0.85F + 0.3F * k));
				// Soft glow shell that swells with the breath
				if (outlineA > 0.0F) {
					AABB glow = drawBox.inflate(0.006 + 0.014 * k);
					Gizmos.cuboid(glow, GizmoStyle.stroke(argb(outlineA * 0.32F * k, strokeRgb), lw * 2.2F));
				}
			}
			case "WAVE" -> drawWaveBox(drawBox, strokeRgb, outlineA, fillRgb, fillA, lw, time);
			case "CORNER_BRACKETS" -> {
				if (fillA > 0.0F) {
					Gizmos.cuboid(drawBox, GizmoStyle.fill(argb(fillA, fillRgb)));
				}
				if (outlineA > 0.0F) {
					drawCornerBrackets(drawBox, argb(outlineA, strokeRgb), lw * 1.15F);
				}
			}
			default -> drawStaticBox(drawBox, strokeRgb, outlineA, fillRgb, fillA, lw); // STATIC, SMOOTH_GLIDE
		}
		return false; // Replace vanilla outline cleanly
	}

	/** One-time conversion of the pre-Style toggles (Face Fill / Edge Outline / Smooth) to opacity + style. */
	private static void migrateBlockHighlight(MagneticModules.ConfigData cfg) {
		if (cfg.blockHighlightMigrated) {
			return;
		}
		int legacyFillAlpha = (cfg.blockHighlightFillColor >>> 24) & 0xFF;
		if (legacyFillAlpha > 0) {
			cfg.blockHighlightFillOpacity = legacyFillAlpha / 255.0F;
		}
		if (!cfg.blockHighlightFill) {
			cfg.blockHighlightFillOpacity = 0.0F;
		}
		if (!cfg.blockHighlightOutline) {
			cfg.blockHighlightOutlineOpacity = 0.0F;
		}
		if (!cfg.blockHighlightSmooth && "SMOOTH_GLIDE".equals(cfg.blockHighlightStyle)) {
			cfg.blockHighlightStyle = "STATIC";
		}
		cfg.blockHighlightMigrated = true;
		MagneticModules.save();
	}

	private static int argb(float alpha, int rgb) {
		return (Mth.clamp(Math.round(alpha * 255.0F), 0, 255) << 24) | (rgb & 0x00FFFFFF);
	}

	private static void drawStaticBox(AABB box, int strokeRgb, float outlineA, int fillRgb, float fillA, float lw) {
		int stroke = argb(outlineA, strokeRgb);
		int fill = argb(fillA, fillRgb);
		boolean hasStroke = (stroke >>> 24) != 0;
		boolean hasFill = (fill >>> 24) != 0;
		if (hasStroke && hasFill) {
			Gizmos.cuboid(box, GizmoStyle.strokeAndFill(stroke, lw, fill));
		} else if (hasStroke) {
			Gizmos.cuboid(box, GizmoStyle.stroke(stroke, lw));
		} else if (hasFill) {
			Gizmos.cuboid(box, GizmoStyle.fill(fill));
		}
	}

	/** Phase of the travelling wave at a normalised box point: bottom → top with a diagonal skew. */
	private static float wave(double nx, double ny, double nz, float time) {
		double phase = ny + 0.35 * (nx + nz) - time * 0.9;
		float s = 0.5F + 0.5F * Mth.sin((float) (phase * Mth.TWO_PI));
		return 0.22F + 0.78F * s * s;
	}

	private static void drawWaveBox(AABB b, int strokeRgb, float outlineA, int fillRgb, float fillA, float lw, float time) {
		final int n = 8;
		double x0 = b.minX, y0 = b.minY, z0 = b.minZ, x1 = b.maxX, y1 = b.maxY, z1 = b.maxZ;
		if (fillA > 0.0F) {
			// Side faces: horizontal strips (bottom → top)
			for (int i = 0; i < n; i++) {
				double ya = Mth.lerp((double) i / n, y0, y1), yb = Mth.lerp((double) (i + 1) / n, y0, y1);
				double ny = (i + 0.5) / n;
				waveRect(new Vec3(x0, ya, z0), new Vec3(x1, ya, z0), new Vec3(x1, yb, z0), new Vec3(x0, yb, z0), fillRgb, fillA * wave(0.5, ny, 0.0, time));
				waveRect(new Vec3(x0, ya, z1), new Vec3(x1, ya, z1), new Vec3(x1, yb, z1), new Vec3(x0, yb, z1), fillRgb, fillA * wave(0.5, ny, 1.0, time));
				waveRect(new Vec3(x0, ya, z0), new Vec3(x0, ya, z1), new Vec3(x0, yb, z1), new Vec3(x0, yb, z0), fillRgb, fillA * wave(0.0, ny, 0.5, time));
				waveRect(new Vec3(x1, ya, z0), new Vec3(x1, ya, z1), new Vec3(x1, yb, z1), new Vec3(x1, yb, z0), fillRgb, fillA * wave(1.0, ny, 0.5, time));
			}
			// Top / bottom faces: strips along X so the diagonal skew keeps travelling across them
			for (int i = 0; i < n; i++) {
				double xa = Mth.lerp((double) i / n, x0, x1), xb = Mth.lerp((double) (i + 1) / n, x0, x1);
				double nx = (i + 0.5) / n;
				waveRect(new Vec3(xa, y0, z0), new Vec3(xb, y0, z0), new Vec3(xb, y0, z1), new Vec3(xa, y0, z1), fillRgb, fillA * wave(nx, 0.0, 0.5, time));
				waveRect(new Vec3(xa, y1, z0), new Vec3(xb, y1, z0), new Vec3(xb, y1, z1), new Vec3(xa, y1, z1), fillRgb, fillA * wave(nx, 1.0, 0.5, time));
			}
		}
		if (outlineA > 0.0F) {
			double[][] corners = {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}, {0, 1, 0}, {1, 1, 0}, {1, 1, 1}, {0, 1, 1}};
			int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
			for (int[] e : edges) {
				double[] a = corners[e[0]], c = corners[e[1]];
				for (int i = 0; i < n; i++) {
					double ta = (double) i / n, tb = (double) (i + 1) / n, tm = (i + 0.5) / n;
					double nx = Mth.lerp(tm, a[0], c[0]), ny = Mth.lerp(tm, a[1], c[1]), nz = Mth.lerp(tm, a[2], c[2]);
					Vec3 pa = new Vec3(Mth.lerp(Mth.lerp(ta, a[0], c[0]), x0, x1), Mth.lerp(Mth.lerp(ta, a[1], c[1]), y0, y1), Mth.lerp(Mth.lerp(ta, a[2], c[2]), z0, z1));
					Vec3 pb = new Vec3(Mth.lerp(Mth.lerp(tb, a[0], c[0]), x0, x1), Mth.lerp(Mth.lerp(tb, a[1], c[1]), y0, y1), Mth.lerp(Mth.lerp(tb, a[2], c[2]), z0, z1));
					int col = argb(outlineA * wave(nx, ny, nz, time), strokeRgb);
					if ((col >>> 24) != 0) {
						Gizmos.line(pa, pb, col, lw);
					}
				}
			}
		}
	}

	private static void waveRect(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int rgb, float alpha) {
		int col = argb(alpha, rgb);
		if ((col >>> 24) != 0) {
			Gizmos.rect(a, b, c, d, GizmoStyle.fill(col));
		}
	}

	/** Tactical corner brackets: three short strokes from each of the 8 vertices along its edges. */
	private static void drawCornerBrackets(AABB b, int color, float lw) {
		double lx = Math.min(0.25, b.getXsize() * 0.3);
		double ly = Math.min(0.25, b.getYsize() * 0.3);
		double lz = Math.min(0.25, b.getZsize() * 0.3);
		for (int i = 0; i < 8; i++) {
			boolean hx = (i & 1) != 0, hy = (i & 2) != 0, hz = (i & 4) != 0;
			double x = hx ? b.maxX : b.minX, y = hy ? b.maxY : b.minY, z = hz ? b.maxZ : b.minZ;
			Vec3 p = new Vec3(x, y, z);
			Gizmos.line(p, new Vec3(x + (hx ? -lx : lx), y, z), color, lw);
			Gizmos.line(p, new Vec3(x, y + (hy ? -ly : ly), z), color, lw);
			Gizmos.line(p, new Vec3(x, y, z + (hz ? -lz : lz)), color, lw);
		}
	}

	private static void onBeforeGizmos(LevelRenderContext ctx) {
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.level == null || mc.player == null) {
			return;
		}
		float partialTicks = McCompat.worldPartialTicks(mc, ctx);
		Vec3 camPos = ctx.levelState().cameraRenderState.pos;

		if (MagneticModules.isEnabled(ModuleId.WAYPOINTS)) {
			renderWaypoints(mc, camPos);
		}
		if (MagneticModules.isEnabled(ModuleId.LOOT_BEAMS)) {
			renderLootBeams(mc, partialTicks);
		}
		if (MagneticModules.isEnabled(ModuleId.HITBOXES)) {
			renderHitboxes(mc, partialTicks);
		}
		if (MagneticModules.isEnabled(ModuleId.TNT_COUNTDOWN) && MagneticModules.config().tntShow3dLabel) {
			renderTntLabels(mc, partialTicks);
		}
	}

	private static void renderWaypoints(Minecraft mc, Vec3 camPos) {
		var cfg = MagneticModules.config();
		List<MagneticModules.WaypointEntry> list = WaypointManager.getActiveWaypoints(mc);
		if (list.isEmpty()) {
			return;
		}
		for (MagneticModules.WaypointEntry wp : list) {
			double wx = wp.x + 0.5;
			double wz = wp.z + 0.5;
			double dist = Math.sqrt(camPos.distanceToSqr(wx, wp.y + 0.5, wz));
			if (dist > cfg.waypointMaxDistance) {
				continue;
			}
			int baseCol = 0xFF000000 | (wp.color & 0x00FFFFFF);

			if (cfg.waypointBeaconBeam) {
				int beamFill = (0x48 << 24) | (wp.color & 0x00FFFFFF);
				int beamStroke = (0xAA << 24) | (wp.color & 0x00FFFFFF);
				double topY = Math.min(wp.y + 128.0, mc.level.getMaxY() + 16.0);
				AABB beamBox = new AABB(wx - 0.14, wp.y, wz - 0.14, wx + 0.14, topY, wz + 0.14);
				Gizmos.cuboid(beamBox, GizmoStyle.strokeAndFill(beamStroke, 1.5F, beamFill));
			}

			// Clamp visual label position within 96 blocks along view ray so distant waypoints stay legible
			Vec3 wpAnchor = new Vec3(wx, wp.y + 2.2, wz);
			double clampedDist = Math.min(dist, 92.0);
			Vec3 dir = wpAnchor.subtract(camPos);
			double len = dir.length();
			Vec3 labelPos = len > 1.0E-4 ? camPos.add(dir.scale(clampedDist / len)) : wpAnchor;
			String text = wp.name + " (" + Math.round(dist) + "m)";
			float textScale = (float) Mth.clamp(clampedDist * 0.045, 0.75, 2.4);
			Gizmos.billboardText(text, labelPos, TextGizmo.Style.forColorAndCentered(baseCol).withScale(textScale))
				.setAlwaysOnTop();
		}
	}

	private static final int LOOT_DIAMOND = 1;
	private static final int LOOT_NETHERITE = 2;
	private static final int LOOT_EMERALD = 4;
	private static final int LOOT_GOLD = 8;
	private static final int LOOT_VALUABLE = 16;
	/** Item → material flags, computed once per item type (was a toString + toLowerCase per item per frame). */
	private static final java.util.IdentityHashMap<net.minecraft.world.item.Item, Integer> LOOT_CLASS = new java.util.IdentityHashMap<>();

	private static int lootClass(net.minecraft.world.item.Item item) {
		Integer cached = LOOT_CLASS.get(item);
		if (cached != null) {
			return cached;
		}
		String key = item.toString().toLowerCase(Locale.ROOT);
		int c = 0;
		if (key.contains("diamond")) c |= LOOT_DIAMOND;
		if (key.contains("netherite")) c |= LOOT_NETHERITE;
		if (key.contains("emerald")) c |= LOOT_EMERALD;
		if (key.contains("gold")) c |= LOOT_GOLD;
		if (c != 0 || key.contains("totem") || key.contains("elytra") || key.contains("beacon")) c |= LOOT_VALUABLE;
		LOOT_CLASS.put(item, c);
		return c;
	}

	private static void renderLootBeams(Minecraft mc, float partialTicks) {
		var cfg = MagneticModules.config();
		String mode = cfg.lootBeamRarityMode;
		float h = Mth.clamp(cfg.lootBeamHeight, 1.2F, 8.0F);
		int alpha = Mth.clamp(Math.round(cfg.lootBeamAlpha * 255.0F), 30, 255);

		for (Entity e : mc.level.entitiesForRendering()) {
			if (!(e instanceof ItemEntity item) || item.isRemoved()) {
				continue;
			}
			if (item.distanceToSqr(mc.player) > 72.0 * 72.0) {
				continue;
			}
			ItemStack stack = item.getItem();
			if (stack.isEmpty()) {
				continue;
			}
			boolean enchanted = stack.isEnchanted();
			Rarity rarity = stack.getRarity();
			boolean highRarity = rarity == Rarity.RARE || rarity == Rarity.EPIC || rarity == Rarity.UNCOMMON;
			int lootClass = lootClass(stack.getItem());
			boolean valuableOreOrGear = (lootClass & LOOT_VALUABLE) != 0;

			if ("ENCHANTED_ONLY".equals(mode) && !enchanted && rarity != Rarity.EPIC && rarity != Rarity.RARE) {
				continue;
			}
			if ("ALL_RARE".equals(mode) && !enchanted && !highRarity && !valuableOreOrGear) {
				continue;
			}

			int rgb;
			if (enchanted || rarity == Rarity.EPIC) {
				rgb = 0xC084FC;
			} else if ((lootClass & LOOT_DIAMOND) != 0 || rarity == Rarity.RARE) {
				rgb = 0x38BDF8;
			} else if ((lootClass & LOOT_EMERALD) != 0) {
				rgb = 0x4ADE80;
			} else if ((lootClass & LOOT_NETHERITE) != 0) {
				rgb = 0xFB7185;
			} else if ((lootClass & LOOT_GOLD) != 0) {
				rgb = 0xFACC15;
			} else {
				rgb = 0xE2E8F0;
			}

			Vec3 pos = item.getPosition(partialTicks);
			int lineCol = (alpha << 24) | rgb;
			int fillCol = (Math.max(24, alpha / 3) << 24) | rgb;
			Gizmos.line(pos.add(0.0, 0.15, 0.0), pos.add(0.0, 0.15 + h, 0.0), lineCol, 2.5F);
			AABB colBox = new AABB(pos.x - 0.055, pos.y + 0.15, pos.z - 0.055, pos.x + 0.055, pos.y + 0.15 + h, pos.z + 0.055);
			Gizmos.cuboid(colBox, GizmoStyle.fill(fillCol));
		}
	}

	private static void renderHitboxes(Minecraft mc, float partialTicks) {
		var cfg = MagneticModules.config();
		int boxCol = 0xFF000000 | (cfg.hitboxColor & 0x00FFFFFF);
		int sightCol = 0xFF000000 | (cfg.hitboxSightColor & 0x00FFFFFF);

		for (Entity e : mc.level.entitiesForRendering()) {
			if (e.isRemoved() || e.distanceToSqr(mc.player) > 96.0 * 96.0) {
				continue;
			}
			if (e == mc.player && cfg.hitboxHideSelf) {
				continue;
			}
			if (e instanceof ItemEntity && !cfg.hitboxShowDrops) {
				continue;
			}

			Vec3 interp = e.getPosition(partialTicks);
			double halfW = e.getBbWidth() * 0.5;
			AABB box = new AABB(interp.x - halfW, interp.y, interp.z - halfW, interp.x + halfW, interp.y + e.getBbHeight(), interp.z + halfW);
			Gizmos.cuboid(box, GizmoStyle.stroke(boxCol, 1.5F));

			if (cfg.hitboxShowSightLine && e instanceof LivingEntity) {
				double eyeY = interp.y + e.getEyeHeight();
				Vec3 eyePos = new Vec3(interp.x, eyeY, interp.z);
				Vec3 look = e.getViewVector(partialTicks);
				Gizmos.line(eyePos, eyePos.add(look.scale(2.0)), sightCol, 2.0F);
				// Thin eye level ring
				AABB eyeBox = new AABB(interp.x - halfW, eyeY - 0.01, interp.z - halfW, interp.x + halfW, eyeY + 0.01, interp.z + halfW);
				Gizmos.cuboid(eyeBox, GizmoStyle.stroke(0xFFEF4444, 1.0F));
			}
		}
	}

	private static void renderTntLabels(Minecraft mc, float partialTicks) {
		List<TntCountdownHelper.TntInfo> tnts = TntCountdownHelper.collectActiveTnt(mc, 48.0);
		for (TntCountdownHelper.TntInfo info : tnts) {
			Vec3 pos = info.entity().getPosition(partialTicks).add(0.0, info.entity().getBbHeight() + 0.55, 0.0);
			int col = TntCountdownHelper.colorForFuse(info.secondsLeft());
			String txt = String.format(Locale.US, "%.2fs", info.secondsLeft());
			Gizmos.billboardText(txt, pos, TextGizmo.Style.forColorAndCentered(col).withScale(1.1F))
				.setAlwaysOnTop();
		}
	}
}
