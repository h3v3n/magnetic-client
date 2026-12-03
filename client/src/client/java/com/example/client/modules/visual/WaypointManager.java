package com.example.client.modules.visual;

import com.example.client.modules.MagneticModules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Manages persistent per-world / per-server waypoints (~/.magnetic-client/modules.json)
 * and automatic death-location waypoint recording.
 */
public final class WaypointManager {
	private static final int[] PALETTE = {
		0xFF38BDF8, 0xFF4ADE80, 0xFFFACC15, 0xFFF97316, 0xFFFB7185, 0xFFC084FC, 0xFFF4F4F5
	};

	private static boolean wasDeadOrDeathScreen = false;

	private WaypointManager() {
	}

	public static String resolveWorldKey(Minecraft mc) {
		if (mc == null) {
			return "global";
		}
		if (mc.getCurrentServer() != null && mc.getCurrentServer().ip != null && !mc.getCurrentServer().ip.isBlank()) {
			return "server:" + mc.getCurrentServer().ip.trim();
		}
		if (mc.getSingleplayerServer() != null && mc.getSingleplayerServer().getWorldData() != null) {
			return "sp:" + mc.getSingleplayerServer().getWorldData().getLevelName();
		}
		return "local";
	}

	public static String resolveDimension(Minecraft mc) {
		if (mc == null || mc.level == null) {
			return "minecraft:overworld";
		}
		return mc.level.dimension().identifier().toString();
	}

	public static List<MagneticModules.WaypointEntry> getWaypointsForCurrentWorld(Minecraft mc) {
		String wk = resolveWorldKey(mc);
		String dim = resolveDimension(mc);
		List<MagneticModules.WaypointEntry> list = new ArrayList<>();
		for (MagneticModules.WaypointEntry w : MagneticModules.config().waypoints) {
			if ((w.worldKey == null || w.worldKey.isEmpty() || wk.equals(w.worldKey))
				&& (w.dimension == null || w.dimension.isEmpty() || dim.equals(w.dimension))) {
				list.add(w);
			}
		}
		return list;
	}

	public static List<MagneticModules.WaypointEntry> getActiveWaypoints(Minecraft mc) {
		List<MagneticModules.WaypointEntry> all = getWaypointsForCurrentWorld(mc);
		List<MagneticModules.WaypointEntry> active = new ArrayList<>();
		for (MagneticModules.WaypointEntry w : all) {
			if (w.enabled) {
				active.add(w);
			}
		}
		return active;
	}

	public static MagneticModules.WaypointEntry addHere(Minecraft mc, String name, int color, boolean deathPoint) {
		MagneticModules.WaypointEntry entry = new MagneticModules.WaypointEntry();
		entry.id = UUID.randomUUID().toString().substring(0, 8);
		entry.worldKey = resolveWorldKey(mc);
		entry.dimension = resolveDimension(mc);
		entry.name = (name == null || name.isBlank()) ? "Waypoint" : name.trim();
		if (mc != null && mc.player != null) {
			BlockPos pos = mc.player.blockPosition();
			entry.x = pos.getX();
			entry.y = pos.getY();
			entry.z = pos.getZ();
		}
		entry.color = color == 0 ? pickNextColor() : (0xFF000000 | color);
		entry.enabled = true;
		entry.deathPoint = deathPoint;
		MagneticModules.config().waypoints.add(entry);
		MagneticModules.save();
		return entry;
	}

	public static void removeWaypoint(String id) {
		MagneticModules.config().waypoints.removeIf(w -> id != null && id.equals(w.id));
		MagneticModules.save();
	}

	public static void toggleWaypoint(String id) {
		for (MagneticModules.WaypointEntry w : MagneticModules.config().waypoints) {
			if (id != null && id.equals(w.id)) {
				w.enabled = !w.enabled;
				MagneticModules.save();
				return;
			}
		}
	}

	public static void cycleWaypointColor(String id) {
		for (MagneticModules.WaypointEntry w : MagneticModules.config().waypoints) {
			if (id != null && id.equals(w.id)) {
				int idx = 0;
				for (int i = 0; i < PALETTE.length; i++) {
					if ((PALETTE[i] & 0x00FFFFFF) == (w.color & 0x00FFFFFF)) {
						idx = (i + 1) % PALETTE.length;
						break;
					}
				}
				w.color = PALETTE[idx];
				MagneticModules.save();
				return;
			}
		}
	}

	private static int pickNextColor() {
		int count = MagneticModules.config().waypoints.size();
		return PALETTE[Math.floorMod(count, PALETTE.length)];
	}

	public static void tick(Minecraft mc) {
		if (mc == null || mc.level == null || mc.player == null) {
			wasDeadOrDeathScreen = false;
			return;
		}
		boolean deadNow = !mc.player.isAlive() || com.example.client.compat.McCompat.screen(mc) instanceof DeathScreen;
		if (deadNow && !wasDeadOrDeathScreen) {
			wasDeadOrDeathScreen = true;
			if (MagneticModules.isEnabled(MagneticModules.ModuleId.WAYPOINTS)
				&& MagneticModules.config().waypointAutoDeath) {
				// Replace previous death waypoint in same world/dimension to keep list tidy
				String wk = resolveWorldKey(mc);
				String dim = resolveDimension(mc);
				MagneticModules.config().waypoints.removeIf(w -> w.deathPoint && wk.equals(w.worldKey) && dim.equals(w.dimension));
				addHere(mc, com.example.client.ui.MagneticI18n.tr("Death", "Śmierć"), 0xFFEF4444, true);
			}
		} else if (!deadNow) {
			wasDeadOrDeathScreen = false;
		}
	}
}
