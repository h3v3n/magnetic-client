package com.example.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerSkin;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Coordinates pointer tracking, smooth camera focus for Cosmetics,
 * 360-degree drag rotation, and rendering the live 3D foreground player model
 * on top of Minecraft's native Panorama.
 */
public final class MenuWorldRenderer implements AutoCloseable {
	private static MenuWorldRenderer instance;

	private final AvatarRenderState avatarState = new AvatarRenderState();
	private float mouseNormX = 0.0F;
	private float mouseNormY = 0.0F;
	private float smoothMouseX = 0.0F;
	private float smoothMouseY = 0.0F;
	private float smoothCosmeticsFocus = 0.0F;
	private boolean cosmeticsFocus = false;
	private float manualBodyYawOffset = 0.0F;
	private long lastTimeNs = System.nanoTime();

	// Interactive Drag & Spring-Return state
	private boolean draggingPlayer = false;
	private float dragOffsetX = 0.0F;
	private float dragOffsetY = 0.0F;
	private float dragVelX = 0.0F;
	private float dragVelY = 0.0F;
	private float dragTiltRoll = 0.0F;
	private float dragScaleBoost = 1.0F;
	private float lastHitX0 = 0.0F, lastHitY0 = 0.0F, lastHitX1 = 0.0F, lastHitY1 = 0.0F;

	private MenuWorldRenderer() {
	}

	public static synchronized MenuWorldRenderer getInstance() {
		if (instance == null) {
			instance = new MenuWorldRenderer();
		}
		return instance;
	}

	public void updatePointer(double mouseX, double mouseY, int screenW, int screenH) {
		if (screenW <= 0 || screenH <= 0) {
			return;
		}
		this.mouseNormX = Mth.clamp((float) ((mouseX / screenW) * 2.0 - 1.0), -1.0F, 1.0F);
		this.mouseNormY = Mth.clamp((float) ((mouseY / screenH) * 2.0 - 1.0), -1.0F, 1.0F);
	}

	public void setCosmeticsFocus(boolean focus) {
		this.cosmeticsFocus = focus;
	}

	public void rotatePlayer(float deltaDeg) {
		this.manualBodyYawOffset = Mth.wrapDegrees(this.manualBodyYawOffset + deltaDeg);
	}

	public boolean isPlayerHit(float mx, float my) {
		return this.lastHitX1 > this.lastHitX0
			&& mx >= this.lastHitX0 && mx <= this.lastHitX1
			&& my >= this.lastHitY0 && my <= this.lastHitY1;
	}

	public void startPlayerDrag() {
		this.draggingPlayer = true;
		this.dragVelX = 0.0F;
		this.dragVelY = 0.0F;
	}

	public void dragPlayer(float dx, float dy) {
		if (!this.draggingPlayer) {
			return;
		}
		this.dragOffsetX += dx;
		this.dragOffsetY += dy;
		float targetTilt = Mth.clamp(dx * 0.85F, -14.0F, 14.0F);
		this.dragTiltRoll = Mth.lerp(0.35F, this.dragTiltRoll, targetTilt);
	}

	public void endPlayerDrag() {
		this.draggingPlayer = false;
	}

	public void warmup() {
	}

	public void renderForegroundPlayer(GuiGraphicsExtractor graphics, int screenW, int screenH,
									   PlayerSkin skin, boolean renderPlayer) {
		renderForegroundPlayer(graphics, screenW, screenH, skin, renderPlayer, 0.0F);
	}

	public void renderForegroundPlayer(GuiGraphicsExtractor graphics, int screenW, int screenH,
									   PlayerSkin skin, boolean renderPlayer, float zoomProgress) {
		long nowNs = System.nanoTime();
		float dt = Math.min(0.05F, Math.max(0.0005F, (nowNs - this.lastTimeNs) / 1_000_000_000.0F));
		this.lastTimeNs = nowNs;
		double timeSec = nowNs / 1_000_000_000.0;

		float ease = 1.0F - (float) Math.exp(-9.0F * dt);
		this.smoothMouseX = Mth.lerp(ease, this.smoothMouseX, this.mouseNormX);
		this.smoothMouseY = Mth.lerp(ease, this.smoothMouseY, this.mouseNormY);
		this.smoothCosmeticsFocus = Mth.lerp(ease, this.smoothCosmeticsFocus, this.cosmeticsFocus ? 1.0F : 0.0F);

		// Damped spring-return physics when released
		if (!this.draggingPlayer) {
			float stiffness = 195.0F;
			float damping = 24.0F;
			float ax = -stiffness * this.dragOffsetX - damping * this.dragVelX;
			float ay = -stiffness * this.dragOffsetY - damping * this.dragVelY;
			this.dragVelX += ax * dt;
			this.dragVelY += ay * dt;
			this.dragOffsetX += this.dragVelX * dt;
			this.dragOffsetY += this.dragVelY * dt;
			if (Math.abs(this.dragOffsetX) < 0.04F && Math.abs(this.dragVelX) < 0.04F) {
				this.dragOffsetX = 0.0F;
				this.dragVelX = 0.0F;
			}
			if (Math.abs(this.dragOffsetY) < 0.04F && Math.abs(this.dragVelY) < 0.04F) {
				this.dragOffsetY = 0.0F;
				this.dragVelY = 0.0F;
			}
			this.dragTiltRoll = Mth.lerp(1.0F - (float) Math.exp(-12.0F * dt), this.dragTiltRoll, 0.0F);
		} else {
			this.dragTiltRoll = Mth.lerp(1.0F - (float) Math.exp(-10.0F * dt), this.dragTiltRoll, 0.0F);
		}
		this.dragScaleBoost = Mth.lerp(1.0F - (float) Math.exp(-14.0F * dt), this.dragScaleBoost,
			this.draggingPlayer ? 1.04F : 1.0F);

		if (!renderPlayer || skin == null) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		EntityRenderDispatcher dispatcher = mc != null ? mc.getEntityRenderDispatcher() : null;
		if (dispatcher == null) {
			return;
		}

		float baseCenterX = Mth.lerp(this.smoothCosmeticsFocus, screenW * 0.50F, screenW * 0.74F);
		float centerX = Mth.lerp(zoomProgress, baseCenterX, screenW * 0.50F) + this.dragOffsetX * (1.0F - zoomProgress);
		float baseBottomY = Mth.lerp(this.smoothCosmeticsFocus, screenH * 0.80F, screenH * 0.84F);
		float bottomY = Mth.lerp(zoomProgress, baseBottomY, screenH * 1.18F) + this.dragOffsetY * (1.0F - zoomProgress);
		int boxSize = Math.round(Mth.lerp(this.smoothCosmeticsFocus, Math.min(screenW, screenH) * 0.34F, Math.min(screenW, screenH) * 0.44F) * (1.0F + zoomProgress * 1.35F) * this.dragScaleBoost);
		int scale = Math.max(38, Math.round(boxSize * 0.44F));

		if (zoomProgress < 0.85F) {
			Render2D.QuadBatch shadow = new Render2D.QuadBatch(32);
			Render2D.addEllipseRing(shadow, centerX, bottomY - 4.0F, 0.0F, scale * 0.56F, 1.0F, 0.28F, 0.0F,
				0x66000000, 0x00000000, 20);
			shadow.submit(graphics);
		}

		this.avatarState.id = -1;
		this.avatarState.skin = skin;
		this.avatarState.showCape = true;
		this.avatarState.showHat = true;
		this.avatarState.showJacket = true;
		this.avatarState.showLeftSleeve = true;
		this.avatarState.showRightSleeve = true;
		this.avatarState.showLeftPants = true;
		this.avatarState.showRightPants = true;
		this.avatarState.scale = 1.0F;
		this.avatarState.boundingBoxWidth = 0.6F;
		this.avatarState.boundingBoxHeight = 1.8F;
		this.avatarState.lightCoords = LightCoordsUtil.FULL_BRIGHT;
		this.avatarState.ageInTicks = (float) (timeSec * 20.0);

		float yawOffset = Mth.clamp(this.smoothMouseX * 26.0F, -26.0F, 26.0F);
		float pitchOffset = Mth.clamp(this.smoothMouseY * 14.0F, -14.0F, 14.0F);
		this.avatarState.bodyRot = 180.0F + this.manualBodyYawOffset + yawOffset * 0.25F;
		this.avatarState.yRot = yawOffset * 0.72F;
		this.avatarState.xRot = pitchOffset * 0.65F;

		float breatheY = (float) Math.sin(timeSec * 2.1) * 0.015F;
		Quaternionf rotation = new Quaternionf().rotateZ((float) Math.PI + this.dragTiltRoll * ((float) Math.PI / 180.0F));
		Quaternionf camAngle = new Quaternionf().rotateX(pitchOffset * 0.25F * (float) (Math.PI / 180.0));
		rotation.mul(camAngle);
		Vector3f translation = new Vector3f(0.0F, 0.90F + 0.0625F + breatheY, 0.0F);

		int x0 = Math.round(centerX - boxSize * 0.65F);
		int x1 = Math.round(centerX + boxSize * 0.65F);
		int y0 = Math.round(bottomY - boxSize * 1.15F);
		int y1 = Math.round(bottomY + 12.0F);
		this.lastHitX0 = centerX - boxSize * 0.28F;
		this.lastHitX1 = centerX + boxSize * 0.28F;
		this.lastHitY0 = bottomY - boxSize * 0.95F;
		this.lastHitY1 = bottomY;
		try {
			if (dispatcher.getRenderer(this.avatarState) == null) {
				return;
			}
		} catch (Throwable ignored) {
			return;
		}
		graphics.entity(this.avatarState, scale, translation, rotation, camAngle, x0, y0, x1, y1);
	}

	@Override
	public void close() {
	}
}
