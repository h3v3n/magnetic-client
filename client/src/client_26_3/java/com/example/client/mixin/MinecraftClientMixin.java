package com.example.client.mixin;

import com.example.client.ui.MagneticTitleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Intercepts screen transitions on Minecraft 26.3's Gui.setScreen(Screen)
 * to replace the vanilla TitleScreen with MagneticTitleScreen and the ESC PauseScreen with
 * MagneticPauseScreen while keeping
 * vanilla OptionsScreen completely intact.
 */
@Mixin(value = Gui.class, priority = 1100)
public class MinecraftClientMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	private boolean clientLevelTeardownInProgress;

	@ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
	private Screen magnetic$replaceTitleScreen(Screen screen) {
		if (screen instanceof TitleScreen && !(screen instanceof MagneticTitleScreen)) {
			return com.example.client.ui.MagneticOnboardingScreen.titleOrOnboarding();
		}
		// ESC / lost-focus pause menu → Magnetic pause screen (F3+Esc "pause without menu" stays vanilla)
		if (screen instanceof net.minecraft.client.gui.screens.PauseScreen pause && pause.showsPauseMenu()) {
			return new com.example.client.ui.MagneticPauseScreen();
		}
		if (screen == null && !this.clientLevelTeardownInProgress && this.minecraft.level == null) {
			return com.example.client.ui.MagneticOnboardingScreen.titleOrOnboarding();
		}
		return screen;
	}
}
