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
 * - #28 Block Highlight (180 ms Hyprland smooth-interpolated fill & outline)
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

		AABB drawBox;
		if (cfg.blockHighlightSmooth) {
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
			lastHighlightPos = outlineState.pos();
			drawBox = targetBox;
		}

		int stroke = cfg.blockHighlightOutline ? (0xFF000000 | (cfg.blockHighlightOutlineColor & 0x00FFFFFF)) : 0;
		int fill = cfg.blockHighlightFill ? cfg.blockHighlightFillColor : 0;
		if ((fill >>> 24) == 0 && cfg.blockHighlightFill) {
			fill = 0x3D000000 | (cfg.blockHighlightFillColor & 0x00FFFFFF);
		}
		float lw = Mth.clamp(cfg.blockHighlightLineWidth, 1.0F, 6.0F);
		Gizmos.cuboid(drawBox, GizmoStyle.strokeAndFill(stroke, lw, fill));
		return false; // Replace vanilla outline cleanly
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
