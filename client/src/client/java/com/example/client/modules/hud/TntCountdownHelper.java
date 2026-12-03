package com.example.client.modules.hud;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Scans active PrimedTnt entities in the ClientLevel to provide accurate countdown timers
 * for both the TNT Countdown HUD widget and 3D floating billboard labels.
 */
public final class TntCountdownHelper {
	public record TntInfo(PrimedTnt entity, int fuseTicks, float secondsLeft, double distance) {
	}

	private TntCountdownHelper() {
	}

	public static List<TntInfo> collectActiveTnt(Minecraft mc, double maxDistance) {
		List<TntInfo> result = new ArrayList<>();
		if (mc == null || mc.level == null || mc.player == null) {
			return result;
		}
		Vec3 playerPos = mc.player.position();
		for (Entity e : mc.level.entitiesForRendering()) {
			if (e instanceof PrimedTnt tnt && !tnt.isRemoved()) {
				double dist = tnt.position().distanceTo(playerPos);
				if (dist <= maxDistance) {
					int fuse = Math.max(0, tnt.getFuse());
					result.add(new TntInfo(tnt, fuse, fuse / 20.0F, dist));
				}
			}
		}
		result.sort(Comparator.comparingInt(TntInfo::fuseTicks).thenComparingDouble(TntInfo::distance));
		return result;
	}

	public static @Nullable TntInfo getNearest(Minecraft mc) {
		List<TntInfo> list = collectActiveTnt(mc, 64.0);
		return list.isEmpty() ? null : list.get(0);
	}

	public static int colorForFuse(float secondsLeft) {
		if (secondsLeft <= 1.0F) {
			return 0xFFEF4444;
		}
		if (secondsLeft <= 2.2F) {
			return 0xFFF97316;
		}
		if (secondsLeft <= 3.2F) {
			return 0xFFFACC15;
		}
		return 0xFF4ADE80;
	}
}
