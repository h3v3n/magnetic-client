package com.example.client;

import com.example.bridge.LauncherBridge;
import com.example.client.compat.McCompat;
import com.example.client.cosmetics.CosmeticaClient;
import com.example.client.modules.MagneticKeybinds;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.hud.CustomImageManager;
import com.example.client.modules.pvp.FreelookController;
import com.example.client.modules.qol.AutotextController;
import com.example.client.modules.visual.DynamicLightsManager;
import com.example.client.modules.visual.WaypointManager;
import com.example.client.modules.visual.WorldVisualRenderer;
import com.example.client.render.PanoramaManager;
import com.example.client.system.CustomMusicManager;
import com.example.client.system.MprisMediaController;
import com.example.client.system.PanoramaExporter;
import com.example.client.system.SystemTelemetry;
import com.example.client.ui.MagneticClickGuiScreen;
import com.example.client.ui.MagneticCustomInputScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.network.chat.Component;

public class ExampleModClient implements ClientModInitializer {
	private static boolean wasF8Down = false;
	private static boolean wasQuickWaypointDown = false;
	private static boolean wasSprintKeyDown = false;

	@Override
	public void onInitializeClient() {
		LauncherBridge.load();
		CosmeticaClient.init();
		MagneticModules.ensureLoaded();
		MagneticKeybinds.register();
		CustomImageManager.ensureFolderAndSample();
		WorldVisualRenderer.register();
		com.example.client.modules.visual.SpiritWispsRenderer.register();
		com.example.client.modules.visual.DeathCloneManager.register();
		com.example.client.modules.visual.ArrowTrailRenderer.register();
		PanoramaManager.ensureDefaultFolders();
		CustomMusicManager.ensureInitialized();
		SystemTelemetry.ensureStarted();
		MprisMediaController.ensureStarted();

		ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
			if (screen instanceof MagneticCustomInputScreen custom) {
				ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> !custom.magnetic$mouseClicked(event, false));
				ScreenKeyboardEvents.allowCharType(screen).register((s, event) -> !custom.magnetic$charTyped(event));
			}
		});

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (mc.level == null || mc.player == null) {
				wasF8Down = false;
				wasQuickWaypointDown = false;
				wasSprintKeyDown = false;
				MagneticKeybinds.resetClickGuiEdge();
				FreelookController.reset();
				return;
			}

			com.example.client.ui.MagneticPauseScreen.trackSession(mc);
			DynamicLightsManager.tick(mc);
			WaypointManager.tick(mc);
			FreelookController.tick(mc);
			AutotextController.tick(mc);
			if ((mc.player.tickCount % 20) == 0) {
				com.example.client.system.CustomMusicManager.tickZoneUpdate(mc);
			}

			if (McCompat.screen(mc) != null) {
				wasF8Down = false;
				wasQuickWaypointDown = false;
				MagneticKeybinds.resetClickGuiEdge();
				return;
			}

			boolean f8Down = McCompat.isKeyDown(mc, InputConstants.KEY_F8);
			if (f8Down && !wasF8Down) {
				PanoramaExporter.exportCustomPanorama(mc);
			}
			wasF8Down = f8Down;

			if (MagneticKeybinds.consumeClickGuiTrigger()) {
				McCompat.setScreen(mc, new MagneticClickGuiScreen());
			}

			boolean quickWpDown = MagneticKeybinds.isQuickWaypointDown();
			if (quickWpDown && !wasQuickWaypointDown && MagneticModules.isEnabled(MagneticModules.ModuleId.WAYPOINTS)) {
				String wpPrefix = com.example.client.ui.MagneticI18n.tr("Point #", "Punkt #");
				var wp = WaypointManager.addHere(mc, wpPrefix + (MagneticModules.config().waypoints.size() + 1), 0, false);
				com.example.client.compat.McCompat.addChatMessage(mc,
					Component.literal(com.example.client.ui.MagneticI18n.tr(
						"§7[Magnetic] §aAdded waypoint §f" + wp.name + " §7(" + wp.x + ", " + wp.y + ", " + wp.z + ")",
						"§7[Magnetic] §aDodano waypoint §f" + wp.name + " §7(" + wp.x + ", " + wp.y + ", " + wp.z + ")"
					))
				);
			}
			wasQuickWaypointDown = quickWpDown;

			if (MagneticModules.isEnabled(MagneticModules.ModuleId.TOGGLE_SPRINT)) {
				boolean sprintKey = mc.options.keySprint.isDown();
				if (sprintKey && !wasSprintKeyDown) {
					MagneticModules.setSprintToggled(!MagneticModules.isSprintToggled());
				}
				wasSprintKeyDown = sprintKey;
				if (MagneticModules.isSprintToggled() && mc.player.input != null && mc.player.input.hasForwardImpulse() && !mc.player.isShiftKeyDown()) {
					mc.player.setSprinting(true);
				}
			} else {
				wasSprintKeyDown = false;
			}
		});
	}
}
