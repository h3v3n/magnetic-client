package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.hud.ScoreboardAndBossHud;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.UUID;

/**
 * Hooks BossHealthOverlay.extractRenderState to allow moving, scaling,
 * and hiding the background frame when Boss Bar module is enabled.
 */
@Mixin(value = BossHealthOverlay.class, priority = 1100)
public class BossHealthOverlayMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	@Final
	private Map<UUID, LerpingBossEvent> events;

	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void magnetic$customBossBar(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		int accent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());
		if (ScoreboardAndBossHud.renderBossBars(this.minecraft, graphics, this.events, accent)) {
			ci.cancel();
		}
	}
}
