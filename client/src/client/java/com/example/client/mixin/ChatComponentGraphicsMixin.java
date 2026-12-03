package com.example.client.mixin;

import com.example.client.modules.qol.ChatTweaksController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Offsets incoming chat message text horizontally during its 180 ms Hyprland slide-in animation
 * and cancels vanilla per-line rectangular fills (including lambda captures) when glass backdrop is active.
 */
@Mixin(
	targets = {
		"net.minecraft.client.gui.components.ChatComponent$DrawingBackgroundGraphicsAccess",
		"net.minecraft.client.gui.components.ChatComponent$DrawingFocusedGraphicsAccess"
	},
	priority = 1100
)
public class ChatComponentGraphicsMixin {
	@Inject(method = "fill", at = @At("HEAD"), cancellable = true)
	private void magnetic$cancelVanillaChatLineFill(int x0, int y0, int x1, int y1, int color, CallbackInfo ci) {
		if (ChatTweaksController.shouldUseGlassBackdrop()) {
			ci.cancel();
		}
	}

	@ModifyArg(
		method = "handleMessage",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/gui/ActiveTextCollector;accept(Lnet/minecraft/client/gui/TextAlignment;IILnet/minecraft/client/gui/ActiveTextCollector$Parameters;Lnet/minecraft/util/FormattedCharSequence;)V"
		),
		index = 1
	)
	private int magnetic$applyChatSlideX(int x) {
		return x + Math.round(ChatTweaksController.currentLineSlideX());
	}
}
