package com.example.client.modules.qol;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.Map;

/**
 * Handles keybound Autotext / command macros (#45) safely on client ticks when no GUI is open.
 */
public final class AutotextController {
	private static final Map<Integer, Boolean> KEY_WAS_DOWN = new HashMap<>();

	private AutotextController() {
	}

	public static void tick(Minecraft mc) {
		if (!MagneticModules.isEnabled(ModuleId.AUTOTEXT)
			|| mc == null || mc.level == null || mc.player == null || mc.player.connection == null
			|| mc.gui == null || com.example.client.compat.McCompat.screen(mc) != null) {
			KEY_WAS_DOWN.clear();
			return;
		}
		for (MagneticModules.AutotextEntry macro : MagneticModules.config().autotexts) {
			if (!macro.enabled || macro.keyCode <= 0) {
				continue;
			}
			boolean down = com.example.client.compat.McCompat.isKeyDown(mc, macro.keyCode);
			boolean wasDown = Boolean.TRUE.equals(KEY_WAS_DOWN.get(macro.keyCode));
			KEY_WAS_DOWN.put(macro.keyCode, down);
			if (down && !wasDown && macro.message != null && !macro.message.isBlank()) {
				String msg = macro.message.trim();
				if (msg.startsWith("/")) {
					String cmd = msg.substring(1).trim();
					if (!cmd.isEmpty()) {
						mc.player.connection.sendCommand(cmd);
					}
				} else {
					mc.player.connection.sendChat(msg);
				}
			}
		}
	}
}
