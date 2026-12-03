package com.example.client.mixin;

import com.example.client.system.ClientMusicPlayer;
import com.example.client.system.CustomMusicManager;
import com.example.client.ui.MagneticOptionsScreen;
import com.example.client.ui.MagneticTitleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.Music;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes menu music selection through ClientMusicPlayer while inside Magnetic screens,
 * allowing the bottom dock "Muzyka w tle klienta" button to toggle or mute menu tracks cleanly.
 */
@Mixin(value = Minecraft.class, priority = 1100)
public class MenuMusicMixin {

	@Inject(method = "getSituationalMusic", at = @At("HEAD"), cancellable = true)
	private void magnetic$controlMenuMusic(CallbackInfoReturnable<Music> cir) {
		net.minecraft.client.Minecraft mc = (net.minecraft.client.Minecraft) (Object) this;
		net.minecraft.client.gui.screens.Screen screen = com.example.client.compat.McCompat.screen(mc);
		if (screen instanceof MagneticTitleScreen || screen instanceof MagneticOptionsScreen) {
			if (CustomMusicManager.shouldMuteVanillaMusic()) {
				cir.setReturnValue(null);
				return;
			}
			if (screen instanceof MagneticTitleScreen || !CustomMusicManager.isModuleEnabled()
				|| CustomMusicManager.getActiveDetectedZone() == null) {
				cir.setReturnValue(ClientMusicPlayer.getActiveMusic());
			}
			return;
		}
		if (CustomMusicManager.shouldMuteVanillaMusic()) {
			cir.setReturnValue(null);
		}
	}
}
