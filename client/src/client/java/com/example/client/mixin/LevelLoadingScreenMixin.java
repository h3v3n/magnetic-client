package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.render.MotionEngine;
import com.example.client.render.PanoramaManager;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.progress.ChunkLoadStatusView;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla LevelLoadingScreen with a Liquid Glass world generation screen
 * featuring an animated chunk-loading grid, Black Hole logo, and smooth progress bar.
 */
@Mixin(value = LevelLoadingScreen.class, priority = 1100)
public abstract class LevelLoadingScreenMixin extends Screen {
	@Shadow
	private LevelLoadTracker loadTracker;

	@Shadow
	private float smoothedProgress;

	protected LevelLoadingScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void magnetic$skipVanillaBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
		ci.cancel();
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void magnetic$renderLiquidGlassWorldLoad(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
		MotionEngine.beginFrame();
		LauncherBridge.BridgeState bridge = LauncherBridge.load();
		PanoramaManager.getInstance().renderPanorama(graphics, this.width, this.height, "winter_village");
		Render2D.drawRoundedRect(graphics, 0.0F, 0.0F, this.width, this.height, 0.0F, 0x7206070B);

		int accent = MagneticTheme.resolveAccentColor(bridge);
		float cardW = Math.min(420.0F, this.width - 32.0F);
		float cardH = 264.0F;
		float cardX = (this.width - cardW) * 0.5F;
		float cardY = (this.height - cardH) * 0.5F;

		Render2D.drawFrostedGlassPanel(graphics, cardX, cardY, cardW, cardH, 14.0F,
			MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER_BRIGHT);

		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();

		// Header row inside glass card
		Render2D.drawBlackHoleLogo(graphics, cardX + 28.0F, cardY + 28.0F, 11.5F, accent, 1.0F);
		bold.drawString(graphics, com.example.client.ui.MagneticI18n.tr("Generating World", "Generowanie świata"), cardX + 48.0F, cardY + 17.0F, 11.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, com.example.client.ui.MagneticI18n.tr("Loading terrain & chunks", "Wczytywanie terenu i chunków"), cardX + 48.0F, cardY + 32.0F, 7.8F, MagneticTheme.TEXT_SECONDARY);

		float pctVal = Mth.clamp(this.smoothedProgress, 0.0F, 1.0F);
		String pctStr = Math.round(pctVal * 100.0F) + "%";
		float pw = bold.getWidth(pctStr, 13.0F);
		bold.drawString(graphics, pctStr, cardX + cardW - pw - 18.0F, cardY + 21.0F, 13.0F, accent);

		// Chunk grid inset container
		float boxSize = 148.0F;
		float boxX = (this.width - boxSize) * 0.5F;
		float boxY = cardY + 54.0F;
		Render2D.drawRoundedPanel(graphics, boxX - 8.0F, boxY - 8.0F, boxSize + 16.0F, boxSize + 16.0F, 10.0F,
			0x9906070B, MagneticTheme.GLASS_BORDER);

		ChunkLoadStatusView statusView = this.loadTracker != null ? this.loadTracker.statusView() : null;
		float pulse = 0.5F + 0.5F * Mth.sin((float) ((System.nanoTime() % 2_000_000_000L) / 2_000_000_000.0 * Math.PI * 2.0));
		if (statusView != null) {
			int radius = Math.max(1, statusView.radius());
			int diameter = radius * 2 + 1;
			float step = boxSize / diameter;
			float cell = Math.max(1.5F, step - (step >= 4.0F ? 0.8F : 0.2F));
			for (int x = 0; x < diameter; x++) {
				for (int z = 0; z < diameter; z++) {
					ChunkStatus st = statusView.get(x, z);
					int col = magnetic$colorForChunkStatus(st, accent, pulse);
					if ((col >>> 24) == 0) continue;
					Render2D.drawRoundedRect(graphics, boxX + x * step, boxY + z * step, cell, cell, cell >= 4.0F ? 1.0F : 0.0F, col);
				}
			}
		} else {
			// Animated spiral placeholder before statusView attaches
			int n = 9;
			float step = boxSize / n;
			float cell = step - 3.0F;
			float wave = (float) ((System.nanoTime() % 1_800_000_000L) / 1_800_000_000.0 * Math.PI * 2.0);
			for (int x = 0; x < n; x++) {
				for (int z = 0; z < n; z++) {
					float dist = (float) Math.hypot(x - 4.0, z - 4.0);
					float alpha = 0.25F + 0.65F * (0.5F + 0.5F * Mth.sin(wave - dist * 0.7F));
					Render2D.drawRoundedRect(graphics, boxX + x * step + 1.5F, boxY + z * step + 1.5F, cell, cell, 2.0F,
						MagneticTheme.withAlpha(accent, Math.round(alpha * 210)));
				}
			}
		}

		// Smooth Liquid Glass progress bar at bottom of card
		float barW = cardW - 44.0F;
		float barX = cardX + 22.0F;
		float barY = cardY + cardH - 28.0F;
		Render2D.drawRoundedRect(graphics, barX, barY, barW, 6.0F, 3.0F, 0x26FFFFFF);
		if (pctVal > 0.01F) {
			Render2D.drawRoundedRect(graphics, barX, barY, Math.max(6.0F, barW * pctVal), 6.0F, 3.0F, accent);
		}

		ci.cancel();
	}

	private static int magnetic$colorForChunkStatus(ChunkStatus status, int accent, float pulse) {
		if (status == null || status == ChunkStatus.EMPTY) {
			return 0x1AFFFFFF;
		}
		if (status == ChunkStatus.FULL) {
			return accent;
		}
		if (status == ChunkStatus.LIGHT || status == ChunkStatus.INITIALIZE_LIGHT) {
			return MagneticTheme.lerpArgb(MagneticTheme.withAlpha(accent, 185), 0xFFFFFFFF, 0.35F * pulse);
		}
		if (status == ChunkStatus.FEATURES || status == ChunkStatus.SPAWN) {
			return MagneticTheme.withAlpha(accent, Math.round(145 + 45 * pulse));
		}
		if (status == ChunkStatus.BIOMES || (status != null && "terrain".equals(status.getName()))) {
			return MagneticTheme.withAlpha(accent, 95);
		}
		return 0x38FFFFFF;
	}
}
