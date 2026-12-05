package com.example.client.modules;

import com.example.client.compat.McCompat;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/**
 * Registers Magnetic Client keybindings in Fabric / Minecraft's native KeyMapping registry
 * so they appear under Controls -> Key Binds as well as in MagneticOptionsScreen.
 */
public final class MagneticKeybinds {
	public static final KeyMapping.Category MAGNETIC_CATEGORY =
		KeyMapping.Category.register(Identifier.fromNamespaceAndPath("magnetic-client", "magnetic"));

	public static KeyMapping clickGuiKey;
	public static KeyMapping zoomKey;
	public static KeyMapping freelookKey;
	public static KeyMapping quickWaypointKey;

	private static boolean registered = false;
	private static boolean wasRawClickGuiDown = false;

	private MagneticKeybinds() {
	}

	public static synchronized void register() {
		if (registered) {
			return;
		}
		registered = true;
		MagneticModules.ensureLoaded();
		MagneticModules.ConfigData cfg = MagneticModules.config();

		clickGuiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.magnetic.clickgui",
			McCompat.keyType(),
			cfg.clickGuiKeyCode > 0 ? cfg.clickGuiKeyCode : InputConstants.KEY_RSHIFT,
			MAGNETIC_CATEGORY
		));

		zoomKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.magnetic.zoom",
			McCompat.keyType(),
			cfg.zoomKeyCode > 0 ? cfg.zoomKeyCode : InputConstants.KEY_C,
			MAGNETIC_CATEGORY
		));

		freelookKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.magnetic.freelook",
			McCompat.keyType(),
			cfg.freelookKeyCode > 0 ? cfg.freelookKeyCode : InputConstants.KEY_LALT,
			MAGNETIC_CATEGORY
		));

		quickWaypointKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.magnetic.quick_waypoint",
			McCompat.keyType(),
			cfg.quickWaypointKeyCode > 0 ? cfg.quickWaypointKeyCode : InputConstants.KEY_N,
			MAGNETIC_CATEGORY
		));
	}

	/**
	 * Ensures the ClickGUI keybind is never silently disabled by a stale "unknown" or
	 * cross-version keycode (e.g. 26.3 SDL scancode 229 vs 26.1.2 GLFW keycode 344) in options.txt,
	 * and reliably triggers on either KeyMapping queue (consumeClick/isDown) or direct window key polling.
	 */
	public static boolean consumeClickGuiTrigger() {
		repairVersionMappingsIfNeeded();

		boolean triggered = false;
		if (clickGuiKey != null) {
			while (clickGuiKey.consumeClick()) {
				triggered = true;
			}
		}

		boolean rawDown = isClickGuiDown();
		if (rawDown && !wasRawClickGuiDown) {
			triggered = true;
		}
		wasRawClickGuiDown = rawDown;
		return triggered;
	}

	public static void resetClickGuiEdge() {
		repairVersionMappingsIfNeeded();
		wasRawClickGuiDown = isClickGuiDown();
		if (clickGuiKey != null) {
			while (clickGuiKey.consumeClick()) {
				// drain stale queued clicks while a screen is open
			}
		}
	}

	private static void repairVersionMappingsIfNeeded() {
		boolean dirty = false;
		MagneticModules.ConfigData cfg = MagneticModules.config();
		if (repairMapping(clickGuiKey, com.example.client.compat.McCompat.normalizeKeyCode(cfg.clickGuiKeyCode, InputConstants.KEY_RSHIFT))) {
			dirty = true;
		}
		if (repairMapping(zoomKey, com.example.client.compat.McCompat.normalizeKeyCode(cfg.zoomKeyCode, InputConstants.KEY_C))) {
			dirty = true;
		}
		if (repairMapping(freelookKey, com.example.client.compat.McCompat.normalizeKeyCode(cfg.freelookKeyCode, InputConstants.KEY_LALT))) {
			dirty = true;
		}
		if (repairMapping(quickWaypointKey, com.example.client.compat.McCompat.normalizeKeyCode(cfg.quickWaypointKeyCode, InputConstants.KEY_N))) {
			dirty = true;
		}
		if (dirty) {
			KeyMapping.resetMapping();
			net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
			if (mc != null && mc.options != null) {
				try {
					mc.options.save();
				} catch (Throwable ignored) {
				}
			}
		}
	}

	private static boolean repairMapping(KeyMapping mapping, int expectedCode) {
		if (mapping == null || expectedCode <= 0) {
			return false;
		}
		boolean needsRepair = mapping.isUnbound();
		if (!needsRepair) {
			try {
				InputConstants.Key cur = InputConstants.getKey(mapping.saveString());
				if (cur == null || cur.getType() != com.example.client.compat.McCompat.keyType()
					|| cur.getValue() <= 0
					|| com.example.client.compat.McCompat.isForeignKeyCode(cur.getValue())) {
					needsRepair = true;
				}
			} catch (Throwable ignored) {
				needsRepair = true;
			}
		}
		if (needsRepair) {
			mapping.setKey(com.example.client.compat.McCompat.keyType().getOrCreate(expectedCode));
			return true;
		}
		return false;
	}

	public static int resolveClickGuiKeyCode() {
		MagneticModules.ConfigData cfg = MagneticModules.config();
		if (clickGuiKey != null && !clickGuiKey.isUnbound()) {
			try {
				InputConstants.Key k = InputConstants.getKey(clickGuiKey.saveString());
				if (k != null && k.getType() == com.example.client.compat.McCompat.keyType()
					&& k.getValue() > 0 && !com.example.client.compat.McCompat.isForeignKeyCode(k.getValue())) {
					return k.getValue();
				}
			} catch (Throwable ignored) {
			}
		}
		return com.example.client.compat.McCompat.normalizeKeyCode(cfg.clickGuiKeyCode, InputConstants.KEY_RSHIFT);
	}

	public static boolean isClickGuiDown() {
		if (clickGuiKey != null && !clickGuiKey.isUnbound() && clickGuiKey.isDown()) {
			return true;
		}
		int code = resolveClickGuiKeyCode();
		net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
		if (code > 0 && com.example.client.compat.McCompat.isKeyDown(mc, code)) {
			return true;
		}
		return MagneticModules.config().clickGuiKeyCode <= 0 && com.example.client.compat.McCompat.isKeyDown(mc, InputConstants.KEY_RSHIFT);
	}

	public static boolean isZoomDown() {
		return zoomKey != null && zoomKey.isDown();
	}

	public static boolean isFreelookDown() {
		return freelookKey != null && freelookKey.isDown();
	}

	public static boolean isQuickWaypointDown() {
		return quickWaypointKey != null && quickWaypointKey.isDown();
	}

	public static void syncKeyMappingFromConfig() {
		MagneticModules.ConfigData cfg = MagneticModules.config();
		if (clickGuiKey != null) {
			int code = cfg.clickGuiKeyCode > 0 ? cfg.clickGuiKeyCode : InputConstants.KEY_RSHIFT;
			clickGuiKey.setKey(com.example.client.compat.McCompat.keyType().getOrCreate(code));
		}
		if (zoomKey != null && cfg.zoomKeyCode > 0) {
			zoomKey.setKey(com.example.client.compat.McCompat.keyType().getOrCreate(cfg.zoomKeyCode));
		}
		if (freelookKey != null && cfg.freelookKeyCode > 0) {
			freelookKey.setKey(com.example.client.compat.McCompat.keyType().getOrCreate(cfg.freelookKeyCode));
		}
		if (quickWaypointKey != null && cfg.quickWaypointKeyCode > 0) {
			quickWaypointKey.setKey(com.example.client.compat.McCompat.keyType().getOrCreate(cfg.quickWaypointKeyCode));
		}
		KeyMapping.resetMapping();
	}
}
