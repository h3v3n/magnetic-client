package com.example.client.mixin;

import com.example.client.modules.qol.ChatTweaksController;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Enables clicking a chat message line in ChatScreen to copy its plain text (#43).
 */
@Mixin(value = ChatScreen.class, priority = 1100)
public abstract class ChatScreenMixin extends Screen {
	protected ChatScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "mouseClicked", at = @At("RETURN"), cancellable = true)
	private void magnetic$clickToCopyChatLine(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ() || event.button() != 1 || this.minecraft.hasShiftDown()) {
			return;
		}
		ChatComponent chat = com.example.client.compat.McCompat.getChat(this.minecraft);
		ChatComponentAccessor accessor = (ChatComponentAccessor) (Object) chat;
		double scale = accessor.magnetic$getScale();
		int screenH = this.minecraft.getWindow().getGuiScaledHeight();
		int chatBottomY = Mth.floor((screenH - 40));
		double lineSpacing = this.minecraft.options.chatLineSpacing().get();
		int entryHeight = (int) (9 * (lineSpacing + 1.0));
		List<GuiMessage.Line> trimmed = accessor.magnetic$getTrimmedMessages();
		int scrollPos = accessor.magnetic$getChatScrollbarPos();
		if (ChatTweaksController.tryCopyClickedLine(this.minecraft, event.x(), event.y(), chatBottomY,
			scale, entryHeight, trimmed, scrollPos, chat.getLinesPerPage())) {
			cir.setReturnValue(true);
		}
	}
}
