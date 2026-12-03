package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.render.MotionEngine;
import com.example.client.render.PanoramaManager;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticCustomInputScreen;
import com.example.client.ui.MagneticI18n;
import com.example.client.ui.MagneticTheme;
import io.netty.channel.ChannelFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla ConnectScreen UI with a Liquid Glass connecting overlay over the 360° panorama.
 */
@Mixin(value = ConnectScreen.class, priority = 1100)
public abstract class ConnectScreenMixin extends Screen implements MagneticCustomInputScreen {
	@Shadow
	@Final
	public static Component ABORT_CONNECTION;

	@Shadow
	private volatile @Nullable Connection connection;

	@Shadow
	private @Nullable ChannelFuture channelFuture;

	@Shadow
	private volatile boolean aborted;

	@Shadow
	@Final
	private Screen parent;

	@Shadow
	private Component status;

	@Shadow
	private long lastNarration;

	@Unique
	private float magnetic$cancelX, magnetic$cancelY, magnetic$cancelW, magnetic$cancelH;

	@Unique
	private final MotionEngine.TimedValue magnetic$openAnim = new MotionEngine.TimedValue(0.0F);

	protected ConnectScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "init", at = @At("HEAD"), cancellable = true)
	private void magnetic$skipVanillaCancelBtn(CallbackInfo ci) {
		this.magnetic$openAnim.snap(0.0F);
		this.magnetic$openAnim.setTarget(1.0F);
		ci.cancel();
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void magnetic$renderLiquidGlassConnect(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
		long current = Util.getMillis();
		if (current - this.lastNarration > 2000L) {
			this.lastNarration = current;
			this.minecraft.getNarrator().saySystemNow(Component.translatable("narrator.joining"));
		}

		MotionEngine.beginFrame();
		LauncherBridge.BridgeState bridge = LauncherBridge.load();
		PanoramaManager.getInstance().renderPanorama(graphics, this.width, this.height, "winter_village");
		Render2D.drawRoundedRect(graphics, 0.0F, 0.0F, this.width, this.height, 0.0F, 0x6A06070B);

		int accent = MagneticTheme.resolveAccentColor(bridge);
		float ease = this.magnetic$openAnim.get();
		float cardW = Math.min(390.0F, this.width - 32.0F);
		float cardH = 186.0F;
		float cardX = (this.width - cardW) * 0.5F;
		float cardY = (this.height - cardH) * 0.5F + (1.0F - ease) * 14.0F;

		Render2D.drawFrostedGlassPanel(graphics, cardX, cardY, cardW, cardH, 14.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER_BRIGHT);

		Render2D.drawBlackHoleLogo(graphics, this.width * 0.5F, cardY + 42.0F, 18.0F, accent, ease);

		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		String titleTxt = MagneticI18n.tr("Connecting to Server", "Łączenie z serwerem");
		float tw = bold.getWidth(titleTxt, 12.5F);
		bold.drawString(graphics, titleTxt, this.width * 0.5F - tw * 0.5F, cardY + 72.0F, 12.5F, MagneticTheme.TEXT_PRIMARY);

		String statusTxt = this.status != null ? this.status.getString() : MagneticI18n.tr("Connecting...", "Łączenie...");
		float sw = regular.getWidth(statusTxt, 8.8F);
		regular.drawString(graphics, statusTxt, this.width * 0.5F - sw * 0.5F, cardY + 93.0F, 8.8F, MagneticTheme.TEXT_SECONDARY);

		// Animated scanning progress pill
		float barW = cardW - 64.0F;
		float barX = cardX + 32.0F;
		float barY = cardY + 116.0F;
		Render2D.drawRoundedRect(graphics, barX, barY, barW, 5.0F, 2.5F, 0x26FFFFFF);
		float phase = (float) ((System.nanoTime() % 1_600_000_000L) / 1_600_000_000.0);
		float segW = barW * 0.34F;
		float segX = barX + Mth.clamp((phase * 1.35F - 0.17F), 0.0F, 1.0F) * (barW - segW);
		Render2D.drawRoundedRect(graphics, segX, barY, segW, 5.0F, 2.5F, accent);

		// Liquid Glass Cancel button
		this.magnetic$cancelW = 136.0F;
		this.magnetic$cancelH = 28.0F;
		this.magnetic$cancelX = this.width * 0.5F - this.magnetic$cancelW * 0.5F;
		this.magnetic$cancelY = cardY + cardH - 42.0F;
		boolean hov = mouseX >= this.magnetic$cancelX && mouseX <= this.magnetic$cancelX + this.magnetic$cancelW
			&& mouseY >= this.magnetic$cancelY && mouseY <= this.magnetic$cancelY + this.magnetic$cancelH;
		MagneticTheme.drawPillButton(graphics, bold, this.magnetic$cancelX, this.magnetic$cancelY, this.magnetic$cancelW, this.magnetic$cancelH,
			MagneticI18n.tr("Cancel", "Anuluj"), 9.0F, false, hov, false, accent);

		ci.cancel();
	}

	@Override
	public boolean magnetic$mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (!MagneticTheme.isLeftClick(event.button())) {
			return false;
		}
		float mx = (float) event.x();
		float my = (float) event.y();
		if (mx >= this.magnetic$cancelX && mx <= this.magnetic$cancelX + this.magnetic$cancelW
			&& my >= this.magnetic$cancelY && my <= this.magnetic$cancelY + this.magnetic$cancelH) {
			synchronized (this) {
				this.aborted = true;
				if (this.channelFuture != null) {
					this.channelFuture.cancel(true);
					this.channelFuture = null;
				}
				if (this.connection != null) {
					this.connection.disconnect(ABORT_CONNECTION);
				}
			}
			Minecraft mc = Minecraft.getInstance();
			if (mc != null) {
				com.example.client.compat.McCompat.setScreen(mc, this.parent);
			}
			return true;
		}
		return false;
	}
}
