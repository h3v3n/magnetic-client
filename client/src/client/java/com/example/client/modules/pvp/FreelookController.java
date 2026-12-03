package com.example.client.modules.pvp;

import com.example.client.modules.MagneticKeybinds;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.List;
import java.util.Locale;

/**
 * 360-degree Freelook controller (#40): allows rotating the camera freely around the player
 * while preserving actual walking direction, with automatic restrictive server guard.
 */
public final class FreelookController {
	private static final List<String> RESTRICTED_SERVER_DOMAINS = List.of(
		"hypixel.net", "minemen.club", "minemen", "lunar.gg", "cubecraft.net"
	);

	private static boolean active = false;
	private static float cameraYaw = 0.0F;
	private static float cameraPitch = 0.0F;
	private static String warnedServer = "";

	private FreelookController() {
	}

	public static boolean isActive() {
		return active && MagneticModules.isEnabled(ModuleId.FREELOOK);
	}

	public static float getCameraYaw() {
		return cameraYaw;
	}

	public static float getCameraPitch() {
		return cameraPitch;
	}

	public static void reset() {
		active = false;
	}

	public static void tick(Minecraft mc) {
		if (mc == null || mc.level == null || mc.player == null || com.example.client.compat.McCompat.screen(mc) != null
			|| !MagneticModules.isEnabled(ModuleId.FREELOOK)) {
			active = false;
			return;
		}
		boolean wantActive = MagneticKeybinds.isFreelookDown();
		if (wantActive && isRestrictedServer(mc)) {
			active = false;
			String ip = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "";
			if (!ip.equals(warnedServer)) {
				warnedServer = ip;
				com.example.client.compat.McCompat.addChatMessage(mc,
					Component.literal(com.example.client.ui.MagneticI18n.tr(
						"§7[Magnetic] §cFreelook has been automatically blocked on this server.",
						"§7[Magnetic] §cFreelook został automatycznie zablokowany na tym serwerze."
					))
				);
			}
			return;
		}
		if (wantActive && !active) {
			cameraYaw = mc.player.getYRot();
			cameraPitch = mc.player.getXRot();
			active = true;
		} else if (!wantActive) {
			active = false;
		}
	}

	public static void onMouseTurn(double dx, double dy) {
		cameraYaw += (float) (dx * 0.15);
		float pitchDelta = (float) ((MagneticModules.config().freelookInvertY ? -dy : dy) * 0.15);
		cameraPitch = Mth.clamp(cameraPitch + pitchDelta, -90.0F, 90.0F);
	}

	private static boolean isRestrictedServer(Minecraft mc) {
		if (!MagneticModules.config().freelookServerGuard || mc.getCurrentServer() == null) {
			return false;
		}
		String ip = mc.getCurrentServer().ip == null ? "" : mc.getCurrentServer().ip.toLowerCase(Locale.ROOT);
		for (String domain : RESTRICTED_SERVER_DOMAINS) {
			if (ip.contains(domain)) {
				return true;
			}
		}
		return false;
	}
}
