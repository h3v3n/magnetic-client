package com.example.client.mixin;

import com.example.client.modules.qol.ChatTweaksController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Hooks ChatComponent (MC 26.3) for Chat Visuals & Tweaks (#43):
 * - Cross-server history preservation
 * - Duplicate collapsing ([xN])
 * - Frosted Obsidian blurred chat backdrop & per-line 180 ms slide tracking
 */
@Mixin(value = ChatComponent.class, priority = 1100)
public abstract class ChatComponentMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	@Final
	private List<GuiMessage> allMessages;

	@Shadow
	@Final
	private List<GuiMessage.Line> trimmedMessages;

	@Shadow
	private int chatScrollbarPos;

	@Shadow
	public abstract double getScale();

	@Shadow
	public abstract int getWidth();

	@Shadow
	public abstract int getLinesPerPage();

	@Inject(method = "clearMessages", at = @At("HEAD"), cancellable = true)
	private void magnetic$preserveHistory(boolean history, CallbackInfo ci) {
		if (!history && ChatTweaksController.shouldPreserveHistory()) {
			ci.cancel();
		}
	}

	@ModifyVariable(
		method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
		at = @At("HEAD"),
		argsOnly = true
	)
	private Component magnetic$stackDuplicates(Component original) {
		return ChatTweaksController.stackDuplicateIfPresent(this.allMessages, this.trimmedMessages, original);
	}

	@Inject(method = "addMessageToQueue", at = @At("HEAD"))
	private void magnetic$recordArrivalTime(GuiMessage message, CallbackInfo ci) {
		ChatTweaksController.recordIncoming(message);
	}

	@Inject(
		method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V",
		at = @At("HEAD")
	)
	private void magnetic$drawGlassChatBackdrop(GuiGraphicsExtractor graphics, Font font, int ticks,
												int mouseX, int mouseY, ChatComponent.DisplayMode displayMode,
												boolean changeCursorOnInsertions, CallbackInfo ci) {
		if (!ChatTweaksController.shouldUseGlassBackdrop() || this.trimmedMessages.isEmpty()) {
			return;
		}
		boolean isForeground = displayMode.foreground;
		int perPage = this.getLinesPerPage();
		int total = Math.min(this.trimmedMessages.size() - this.chatScrollbarPos, perPage);
		if (total <= 0) {
			return;
		}
		float scale = (float) this.getScale();
		double lineSpacing = this.minecraft.options.chatLineSpacing().get();
		int entryHeight = (int) (9 * (lineSpacing + 1.0));
		int maxWidth = Mth.ceil(this.getWidth() / scale);
		int chatBottom = Mth.floor((graphics.guiHeight() - 40) / scale);

		int visibleCount = 0;
		float peakAlpha = 0.0F;
		for (int i = total - 1; i >= 0; i--) {
			int idx = i + this.chatScrollbarPos;
			if (idx < 0 || idx >= this.trimmedMessages.size()) continue;
			float lineAlpha = isForeground ? 1.0F : computeFadeAlpha(ticks - this.trimmedMessages.get(idx).addedTime());
			if (lineAlpha > 0.02F) {
				visibleCount++;
				if (lineAlpha > peakAlpha) peakAlpha = lineAlpha;
			}
		}
		if (visibleCount <= 0 || peakAlpha <= 0.02F) {
			return;
		}
		int topPx = Math.round((chatBottom - visibleCount * entryHeight - 3) * scale);
		int bottomPx = Math.round((chatBottom + 3) * scale);
		int leftPx = 2;
		int rightPx = Math.round((maxWidth + 12) * scale);
		ChatTweaksController.renderGlassBackdrop(graphics, leftPx, topPx, rightPx, bottomPx, peakAlpha);
	}

	@Inject(
		method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V",
		at = @At("RETURN")
	)
	private void magnetic$clearRenderLine(GuiGraphicsExtractor graphics, Font font, int ticks,
										  int mouseX, int mouseY, ChatComponent.DisplayMode displayMode,
										  boolean changeCursorOnInsertions, CallbackInfo ci) {
		ChatTweaksController.setCurrentRenderLine(null);
	}

	@Redirect(
		method = "forEachLine",
		at = @At(value = "INVOKE", target = "Ljava/util/List;get(I)Ljava/lang/Object;")
	)
	private Object magnetic$trackCurrentLine(List<GuiMessage.Line> list, int index) {
		GuiMessage.Line line = list.get(index);
		ChatTweaksController.setCurrentRenderLine(line);
		return line;
	}

	@Redirect(
		method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;fill(IIIII)V")
	)
	private void magnetic$suppressVanillaChatStrips(ChatComponent.ChatGraphicsAccess access, int x0, int y0, int x1, int y1, int color) {
		if (ChatTweaksController.shouldUseGlassBackdrop()) {
			return;
		}
		access.fill(x0, y0, x1, y1, color);
	}

	@Unique
	private static float computeFadeAlpha(int ageTicks) {
		if (ageTicks < 0) return 0.0F;
		double d = 1.0 - (double) ageTicks / 200.0;
		d *= 10.0;
		d = Mth.clamp(d, 0.0, 1.0);
		return (float) (d * d);
	}
}
