package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.qol.ConfirmDisconnectScreen;
import com.example.client.ui.MagneticOptionsScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Confirm Disconnect (#46): guards the PauseScreen disconnect button via either
 * a second confirmation click within 3 seconds or a frosted Obsidian modal.
 */
@Mixin(value = PauseScreen.class, priority = 1100)
public abstract class PauseScreenDisconnectMixin extends Screen {
	@Shadow
	private @Nullable Button disconnectButton;

	@Unique
	private long magnetic$firstDisconnectClickMs = 0L;

	protected PauseScreenDisconnectMixin(Component title) {
		super(title);
	}

	@Inject(method = "createPauseMenu", at = @At("RETURN"))
	private void magnetic$wrapDisconnectButton(CallbackInfo ci) {
		if (this.disconnectButton != null) {
			int clientBtnX = this.disconnectButton.getX();
			int clientBtnY = this.disconnectButton.getY() + this.disconnectButton.getHeight() + 6;
			int clientBtnW = this.disconnectButton.getWidth();
			int clientBtnH = 20;
			this.addRenderableWidget(
				Button.builder(
					Component.literal(com.example.client.ui.MagneticI18n.tr("Client Settings", "Ustawienia klienta")),
					btn -> com.example.client.compat.McCompat.setScreen(this.minecraft, new MagneticOptionsScreen(this))
				).bounds(clientBtnX, clientBtnY, clientBtnW, clientBtnH).build()
			);
		}

		if (!MagneticModules.isEnabled(ModuleId.CONFIRM_DISCONNECT) || this.disconnectButton == null) {
			return;
		}
		Button oldBtn = this.disconnectButton;
		int bx = oldBtn.getX();
		int by = oldBtn.getY();
		int bw = oldBtn.getWidth();
		int bh = oldBtn.getHeight();
		this.removeWidget(oldBtn);

		Component origLabel = CommonComponents.disconnectButtonLabel(this.minecraft.isLocalServer());
		Button guarded = Button.builder(origLabel, btn -> {
			if ("MODAL".equals(MagneticModules.config().confirmDisconnectMode)) {
				com.example.client.compat.McCompat.setScreen(this.minecraft, new ConfirmDisconnectScreen(this));
				return;
			}
			long now = System.currentTimeMillis();
			if (now - this.magnetic$firstDisconnectClickMs > 3000L) {
				this.magnetic$firstDisconnectClickMs = now;
				btn.setMessage(Component.literal(com.example.client.ui.MagneticI18n.tr("§cClick again to disconnect", "§cKliknij ponownie aby wyjść")));
				return;
			}
			btn.active = false;
			this.minecraft.getReportingContext().draftReportHandled(
				this.minecraft, this, () -> this.minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE), true
			);
		}).bounds(bx, by, bw, bh).build();

		this.disconnectButton = this.addRenderableWidget(guarded);
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void magnetic$resetDisconnectLabel(CallbackInfo ci) {
		if (this.disconnectButton != null && this.magnetic$firstDisconnectClickMs > 0L
			&& System.currentTimeMillis() - this.magnetic$firstDisconnectClickMs > 3000L) {
			this.magnetic$firstDisconnectClickMs = 0L;
			this.disconnectButton.setMessage(CommonComponents.disconnectButtonLabel(this.minecraft.isLocalServer()));
		}
	}
}
