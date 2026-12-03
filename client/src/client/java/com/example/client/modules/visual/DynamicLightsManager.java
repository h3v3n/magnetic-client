package com.example.client.modules.visual;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Client-side Dynamic Lights manager: computes illumination from torches, lanterns,
 * glowstone, blaze rods, lava buckets, etc. in entity hands or dropped items on ground,
 * feeding EntityRenderer entity light and local cave lightmap brightness without chunk rebuild stutter.
 */
public final class DynamicLightsManager {
	public record LightSource(Vec3 pos, int level) {
	}

	private static final List<LightSource> ACTIVE_SOURCES = new ArrayList<>();
	private static float smoothedLocalHeldLevel = 0.0F;
	private static long lastScanMs = 0L;

	private DynamicLightsManager() {
	}

	public static void tick(Minecraft mc) {
		if (!MagneticModules.isEnabled(ModuleId.DYNAMIC_LIGHTS) || mc == null || mc.level == null || mc.player == null) {
			ACTIVE_SOURCES.clear();
			smoothedLocalHeldLevel *= 0.85F;
			return;
		}
		long now = System.currentTimeMillis();
		if (now - lastScanMs < 40L) {
			return;
		}
		lastScanMs = now;

		var cfg = MagneticModules.config();
		List<LightSource> list = new ArrayList<>();
		Vec3 playerPos = mc.player.position();
		float localLevel = 0.0F;

		for (Entity e : mc.level.entitiesForRendering()) {
			if (e.isRemoved() || e.distanceToSqr(playerPos) > 48.0 * 48.0) {
				continue;
			}
			int lvl = 0;
			if (e.isOnFire()) {
				lvl = 15;
			}
			if (e instanceof LivingEntity living && cfg.dynamicLightsHeld) {
				lvl = Math.max(lvl, itemLuminance(living.getMainHandItem()));
				lvl = Math.max(lvl, itemLuminance(living.getOffhandItem()));
			} else if (e instanceof ItemEntity drop && cfg.dynamicLightsDrops) {
				lvl = Math.max(lvl, itemLuminance(drop.getItem()));
			} else if (e instanceof SpectralArrow) {
				lvl = Math.max(lvl, 10);
			}
			if (lvl > 0) {
				Vec3 p = e.position().add(0.0, e.getBbHeight() * 0.5, 0.0);
				list.add(new LightSource(p, lvl));
				double dist = p.distanceTo(playerPos);
				if (dist < 10.0) {
					float att = (float) Math.max(0.0, lvl * (1.0 - dist / 10.0));
					if (att > localLevel) {
						localLevel = att;
					}
				}
			}
		}

		synchronized (ACTIVE_SOURCES) {
			ACTIVE_SOURCES.clear();
			ACTIVE_SOURCES.addAll(list);
		}
		smoothedLocalHeldLevel += (localLevel - smoothedLocalHeldLevel) * 0.35F;
	}

	public static int getDynamicBlockLight(Level level, BlockPos pos) {
		if (!MagneticModules.isEnabled(ModuleId.DYNAMIC_LIGHTS) || pos == null) {
			return 0;
		}
		int maxLight = 0;
		float strength = Mth.clamp(MagneticModules.config().dynamicLightsStrength, 0.2F, 1.5F);
		double px = pos.getX() + 0.5;
		double py = pos.getY() + 0.5;
		double pz = pos.getZ() + 0.5;

		synchronized (ACTIVE_SOURCES) {
			for (LightSource src : ACTIVE_SOURCES) {
				double dSq = src.pos().distanceToSqr(px, py, pz);
				double maxDist = src.level() * strength;
				if (dSq < maxDist * maxDist) {
					double dist = Math.sqrt(dSq);
					int contribution = Mth.clamp((int) Math.round(src.level() * strength - dist), 0, 15);
					if (contribution > maxLight) {
						maxLight = contribution;
					}
				}
			}
		}
		return maxLight;
	}

	/**
	 * Smooth local lightmap boost factor (0.0 .. ~0.48) when standing in dark areas near a dynamic light,
	 * ensuring both Vanilla & Sodium terrains visibly illuminate around held/dropped torches at 240 FPS.
	 */
	public static float getLocalLightmapBoost() {
		if (!MagneticModules.isEnabled(ModuleId.DYNAMIC_LIGHTS) || smoothedLocalHeldLevel <= 0.25F) {
			return 0.0F;
		}
		float strength = Mth.clamp(MagneticModules.config().dynamicLightsStrength, 0.2F, 1.5F);
		return Mth.clamp((smoothedLocalHeldLevel / 15.0F) * 0.42F * strength, 0.0F, 0.65F);
	}

	public static int itemLuminance(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return 0;
		}
		Item item = stack.getItem();
		if (item == Items.TORCH || item == Items.LANTERN || item == Items.GLOWSTONE
			|| item == Items.SHROOMLIGHT || item == Items.SEA_LANTERN || item == Items.JACK_O_LANTERN
			|| item == Items.LAVA_BUCKET || item == Items.OCHRE_FROGLIGHT || item == Items.PEARLESCENT_FROGLIGHT
			|| item == Items.VERDANT_FROGLIGHT || item == Items.BEACON || item == Items.END_ROD
			|| item == Items.CAMPFIRE || item == Items.NETHER_STAR) {
			return 15;
		}
		if (item == Items.SOUL_TORCH || item == Items.SOUL_LANTERN || item == Items.SOUL_CAMPFIRE) {
			return 11;
		}
		if (item == Items.REDSTONE_TORCH || item == Items.AMETHYST_CLUSTER || item == Items.CRYING_OBSIDIAN) {
			return 9;
		}
		if (item == Items.GLOWSTONE_DUST || item == Items.BLAZE_ROD || item == Items.BLAZE_POWDER
			|| item == Items.GLOW_BERRIES || item == Items.GLOW_INK_SAC || item == Items.SPECTRAL_ARROW
			|| item == Items.MAGMA_CREAM || item == Items.ENDER_CHEST || item == Items.ENCHANTING_TABLE) {
			return 10;
		}
		if (item instanceof BlockItem blockItem) {
			return blockItem.getBlock().defaultBlockState().getLightEmission();
		}
		return 0;
	}
}
