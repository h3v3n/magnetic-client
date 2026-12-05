package com.example.client.modules.visual;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.compat.OptimizationCompat;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * Version-independent state for the Hand Glow module (screen-space contour glow + motion smoke).
 *
 * <p>Tracks camera rotation speed (delta yaw / pitch) and the arm swing, smooths them with
 * frame delta time and produces the per-frame parameters consumed by the version-specific
 * {@code com.example.client.render.HandGlowRenderer} GPU passes.</p>
 */
public final class HandGlowState {
	/** Per-frame parameters for the GPU passes. */
	public static final class Frame {
		public float r, g, b;
		/** Glow radius in full-resolution pixels. */
		public float radiusPx;
		public float intensity;
		/** Smoke emission strength for this frame (already dt-scaled). */
		public float emit;
		/** Per-frame decay multiplier of the smoke feedback buffer. */
		public float decay;
		/** Screen-space advection of the smoke buffer in UV units (x right, y up). */
		public float shiftX, shiftY;
		public float time;
		/** True when the smoke buffer still holds visible smoke or is being emitted to. */
		public boolean smokeActive;
	}

	private static final Frame FRAME = new Frame();
	private static long lastNs = 0L;
	private static float time = 0.0F;
	private static float lastYaw = Float.NaN;
	private static float lastPitch = Float.NaN;
	private static float motion = 0.0F;
	private static float smokeEnergy = 0.0F;
	private static float curR = -1.0F, curG, curB;

	private HandGlowState() {
	}

	/**
	 * Computes this frame's parameters, or returns {@code null} when the effect must not run
	 * (module off, no level, not first person, hand hidden, Iris shader pack active...).
	 */
	public static Frame compute(Minecraft mc, int framebufferHeight) {
		long now = System.nanoTime();
		float dt = lastNs == 0L ? 0.0F : Mth.clamp((now - lastNs) / 1_000_000_000.0F, 0.0F, 0.1F);
		lastNs = now;

		if (!shouldRun(mc)) {
			lastYaw = Float.NaN;
			motion = 0.0F;
			smokeEnergy = 0.0F;
			return null;
		}
		var cfg = MagneticModules.config();
		time = (time + dt) % 10_000.0F;

		// ── Camera rotation speed ──
		float yaw = mc.player.getYRot();
		float pitch = mc.player.getXRot();
		float dYaw = 0.0F, dPitch = 0.0F;
		if (!Float.isNaN(lastYaw)) {
			dYaw = Mth.wrapDegrees(yaw - lastYaw);
			dPitch = pitch - lastPitch;
		}
		lastYaw = yaw;
		lastPitch = pitch;
		float angSpeed = dt > 1.0E-5F ? Mth.sqrt(dYaw * dYaw + dPitch * dPitch) / dt : 0.0F; // deg/s

		// ── Arm swing (swingProgress) ──
		float swing = com.example.client.compat.McCompat.swingProgress(mc.player, 1.0F);
		float swingAmt = swing > 0.0F ? Mth.sin(swing * (float) Math.PI) : 0.0F;

		float targetMotion = Mth.clamp(angSpeed / 220.0F, 0.0F, 1.6F) + swingAmt * 1.1F;
		float k = 1.0F - (float) Math.exp(-(targetMotion > motion ? 14.0F : 4.0F) * dt);
		motion += (targetMotion - motion) * k;

		// ── Color (smoothed when following the accent) ──
		int target = cfg.handGlowSyncAccent
			? MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState())
			: cfg.handGlowColor;
		float tr = ((target >> 16) & 0xFF) / 255.0F;
		float tg = ((target >> 8) & 0xFF) / 255.0F;
		float tb = (target & 0xFF) / 255.0F;
		if (curR < 0.0F) {
			curR = tr;
			curG = tg;
			curB = tb;
		} else {
			float ck = 1.0F - (float) Math.exp(-8.0F * dt);
			curR += (tr - curR) * ck;
			curG += (tg - curG) * ck;
			curB += (tb - curB) * ck;
		}

		float thickness = Mth.clamp(cfg.handGlowThickness, 0.25F, 3.0F);
		float density = Mth.clamp(cfg.handGlowSmokeDensity, 0.0F, 3.0F);
		float heightScale = Math.max(0.5F, framebufferHeight / 1080.0F);

		Frame f = FRAME;
		f.r = curR;
		f.g = curG;
		f.b = curB;
		f.radiusPx = 14.0F * thickness * heightScale;
		f.intensity = Mth.clamp(cfg.handGlowIntensity, 0.0F, 3.0F);
		f.emit = density <= 0.0F ? 0.0F : Mth.clamp(motion * density * dt * 9.0F, 0.0F, 0.9F);
		f.decay = (float) Math.exp(-dt * 1.9F);
		f.time = time;
		// Smoke lags behind camera rotation (partially world-locked) and slowly rises.
		float fovDeg = Math.max(30.0F, mc.options.fov().get().floatValue());
		float aspect = Math.max(0.2F, mc.getWindow().getWidth() / (float) Math.max(1, mc.getWindow().getHeight()));
		float fovX = fovDeg * aspect;
		f.shiftX = Mth.clamp(dYaw / fovX * 0.55F, -0.08F, 0.08F);
		f.shiftY = Mth.clamp(-dPitch / fovDeg * 0.55F, -0.08F, 0.08F) - dt * 0.085F;

		smokeEnergy = smokeEnergy * f.decay + f.emit;
		f.smokeActive = smokeEnergy > 0.002F || f.emit > 0.0F;
		return f;
	}

	private static boolean shouldRun(Minecraft mc) {
		if (!MagneticModules.isEnabled(ModuleId.HAND_GLOW)) {
			return false;
		}
		if (mc == null || mc.level == null || mc.player == null || mc.player.isSpectator()) {
			return false;
		}
		if (!mc.options.getCameraType().isFirstPerson() || com.example.client.compat.McCompat.isHudHidden(mc)) {
			return false;
		}
		// The first-person hand is not drawn (or not visible) in these cases → skip all passes
		if (mc.getCameraEntity() != mc.player || mc.player.isScoping() || mc.player.isSleeping()) {
			return false;
		}
		var screen = com.example.client.compat.McCompat.screen(mc);
		if (screen != null && screen.isPauseScreen()) {
			return false; // full-screen pause/options menus cover (and blur) the hand
		}
		// Shader packs render the hand in their own pipeline; the depth mask would be meaningless.
		return OptimizationCompat.isVulkanModActive() || !OptimizationCompat.isIrisShaderActive();
	}
}
