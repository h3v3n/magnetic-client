package com.example.client.render;

import com.example.client.compat.McCompat;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * Centralized Hz-synchronized Hyprland animation engine driven by wall-clock System.nanoTime()
 * and aware of the active monitor refresh rate (no 60 FPS / 20 TPS assumptions).
 * Every UI transition, dock pill, toggle, slider, hover, hotbar selector, and ClickGUI
 * shares a strict 180 ms rhythm with cubic-bezier(0.16, 1.0, 0.3, 1.0).
 */
public final class MotionEngine {
	public static final float DURATION_SEC = 0.180F;
	public static final long DURATION_NANOS = 180_000_000L;

	private static long lastFrameNanos = System.nanoTime();
	private static float currentDeltaSec = 1.0F / 60.0F;
	private static float cachedRefreshHz = 60.0F;
	private static long lastRefreshProbeNanos = 0L;

	private MotionEngine() {
	}

	/**
	 * Queries the active monitor's native refresh rate (Hz) cached every 2 seconds.
	 */
	public static float monitorRefreshHz() {
		long now = System.nanoTime();
		if (now - lastRefreshProbeNanos > 2_000_000_000L || lastRefreshProbeNanos == 0L) {
			lastRefreshProbeNanos = now;
			try {
				Minecraft mc = Minecraft.getInstance();
				if (mc != null && mc.getWindow() != null) {
					float hz = McCompat.getMonitorRefreshHz(mc.getWindow());
					if (hz > 0.0F) {
						cachedRefreshHz = hz;
					}
				}
			} catch (Throwable ignored) {
			}
		}
		return cachedRefreshHz;
	}

	/**
	 * Updates global frame delta once per render frame for framerate-independent physics at any Hz.
	 * Multiple calls within the same frame (< 0.25 ms apart) reuse the measured frame delta without resetting it.
	 */
	public static float beginFrame() {
		long now = System.nanoTime();
		long elapsedNs = now - lastFrameNanos;
		if (elapsedNs < 250_000L && currentDeltaSec > 0.0F) {
			return currentDeltaSec;
		}
		float minDt = 1.0F / Math.max(240.0F, monitorRefreshHz() * 4.0F);
		float dt = elapsedNs / 1_000_000_000.0F;
		lastFrameNanos = now;
		currentDeltaSec = Mth.clamp(dt, minDt, 0.05F);
		return currentDeltaSec;
	}

	public static float deltaSeconds() {
		return currentDeltaSec;
	}

	public static float smoothFactor(float speedPerSec) {
		return 1.0F - (float) Math.exp(-speedPerSec * currentDeltaSec);
	}

	/**
	 * Hyprland cubic-bezier(0.16, 1.0, 0.3, 1.0): instant response + silky deceleration.
	 */
	public static float easeHyprland(float t) {
		float x = Mth.clamp(t, 0.0F, 1.0F);
		if (x <= 0.0F) return 0.0F;
		if (x >= 1.0F) return 1.0F;
		float u = x;
		for (int i = 0; i < 4; i++) {
			float inv = 1.0F - u;
			float bx = 3.0F * inv * inv * u * 0.16F + 3.0F * inv * u * u * 0.30F + u * u * u;
			float dbx = 3.0F * inv * inv * 0.16F + 6.0F * inv * u * (0.30F - 0.16F) + 3.0F * u * u * (1.0F - 0.30F);
			if (Math.abs(dbx) < 1.0E-5F) break;
			u = Mth.clamp(u - (bx - x) / dbx, 0.0F, 1.0F);
		}
		float inv = 1.0F - u;
		return 3.0F * inv * inv * u + 3.0F * inv * u * u + u * u * u;
	}

	/**
	 * Strict 180 ms timed value transitioning from previous value to target on Hyprland curve.
	 */
	public static final class TimedValue {
		private float startVal;
		private float targetVal;
		private long startNanos;
		private boolean initialized = false;
		private final long durationNanos;

		public TimedValue(float initial) {
			this(initial, DURATION_NANOS);
		}

		/** Same Hyprland curve with a custom duration (e.g. 90 ms for snappy PvP selectors). */
		public TimedValue(float initial, long durationNanos) {
			this.durationNanos = Math.max(1L, durationNanos);
			this.startVal = initial;
			this.targetVal = initial;
			this.startNanos = System.nanoTime() - this.durationNanos;
		}

		public void snap(float value) {
			this.startVal = value;
			this.targetVal = value;
			this.startNanos = System.nanoTime() - this.durationNanos;
			this.initialized = true;
		}

		public void setTarget(float target) {
			if (!this.initialized) {
				snap(target);
				return;
			}
			if (Math.abs(this.targetVal - target) <= 1.0E-4F) {
				return;
			}
			this.startVal = get();
			this.targetVal = target;
			this.startNanos = System.nanoTime();
		}

		public float get() {
			float raw = rawProgress();
			if (raw >= 1.0F) {
				return this.targetVal;
			}
			return Mth.lerp(easeHyprland(raw), this.startVal, this.targetVal);
		}

		public float target() {
			return this.targetVal;
		}

		public float rawProgress() {
			long elapsed = System.nanoTime() - this.startNanos;
			return Mth.clamp((float) elapsed / (float) this.durationNanos, 0.0F, 1.0F);
		}

		public boolean isAnimating() {
			return (System.nanoTime() - this.startNanos) < this.durationNanos;
		}
	}

	/**
	 * 180 ms toggle animation with subtle mid-travel pill elongation.
	 */
	public static final class ToggleMotion {
		private final TimedValue value;

		public ToggleMotion(boolean initial) {
			this.value = new TimedValue(initial ? 1.0F : 0.0F);
		}

		public void snap(boolean on) {
			this.value.snap(on ? 1.0F : 0.0F);
		}

		public void set(boolean on) {
			this.value.setTarget(on ? 1.0F : 0.0F);
		}

		public float progress() {
			return this.value.get();
		}

		/**
		 * Returns subtle horizontal stretch factor (1.0 -> 1.24 -> 1.0) during the 180 ms travel.
		 */
		public float stretchFactor() {
			float p = this.value.rawProgress();
			if (p <= 0.0F || p >= 1.0F) {
				return 1.0F;
			}
			return 1.0F + 0.24F * (float) Math.sin(p * Math.PI);
		}
	}

	/**
	 * Floating dock highlight pill smoothly animating X/Y and width/height in 180 ms.
	 */
	public static final class DockPillTrack {
		private final TimedValue x = new TimedValue(0.0F);
		private final TimedValue y = new TimedValue(0.0F);
		private final TimedValue w = new TimedValue(0.0F);
		private final TimedValue h = new TimedValue(0.0F);
		private boolean hasTarget = false;

		public void setTarget(float tx, float ty, float tw, float th) {
			if (!this.hasTarget) {
				this.x.snap(tx);
				this.y.snap(ty);
				this.w.snap(tw);
				this.h.snap(th);
				this.hasTarget = true;
			} else {
				this.x.setTarget(tx);
				this.y.setTarget(ty);
				this.w.setTarget(tw);
				this.h.setTarget(th);
			}
		}

		public void reset() {
			this.hasTarget = false;
		}

		public boolean isReady() {
			return this.hasTarget;
		}

		public float x() { return this.x.get(); }
		public float y() { return this.y.get(); }
		public float w() { return this.w.get(); }
		public float h() { return this.h.get(); }
	}

	/**
	 * Smooth momentum scrolling with wall-clock inertia.
	 */
	public static final class MomentumScroller {
		private float scrollY = 0.0F;
		private float targetScrollY = 0.0F;
		private float velocity = 0.0F;
		private float maxScrollY = 0.0F;

		public void reset() {
			this.scrollY = 0.0F;
			this.targetScrollY = 0.0F;
			this.velocity = 0.0F;
		}

		public void setMaxScroll(float maxScroll) {
			this.maxScrollY = Math.max(0.0F, maxScroll);
			this.targetScrollY = Mth.clamp(this.targetScrollY, 0.0F, this.maxScrollY);
			this.scrollY = Mth.clamp(this.scrollY, 0.0F, this.maxScrollY);
		}

		public void onScroll(double verticalDelta) {
			this.velocity -= (float) verticalDelta * 720.0F;
			this.targetScrollY = Mth.clamp(this.targetScrollY - (float) verticalDelta * 78.0F, 0.0F, this.maxScrollY);
		}

		public void scrollToTop() {
			this.targetScrollY = 0.0F;
			this.velocity = 0.0F;
		}

		public void scrollTo(float absoluteY) {
			float clamped = Mth.clamp(absoluteY, 0.0F, this.maxScrollY);
			this.scrollY = clamped;
			this.targetScrollY = clamped;
			this.velocity = 0.0F;
		}

		public float update(float dtSeconds) {
			float dt = Mth.clamp(dtSeconds, 0.0005F, 0.05F);
			if (Math.abs(this.velocity) > 0.5F) {
				this.targetScrollY = Mth.clamp(this.targetScrollY + this.velocity * dt, 0.0F, this.maxScrollY);
				this.velocity *= (float) Math.exp(-14.0F * dt);
			} else {
				this.velocity = 0.0F;
			}
			// 180 ms equivalent exponential snap (lambda = 22.0 gives ~98% settle in 180 ms)
			float factor = 1.0F - (float) Math.exp(-22.0F * dt);
			this.scrollY += (this.targetScrollY - this.scrollY) * factor;
			if (Math.abs(this.targetScrollY - this.scrollY) < 0.05F) {
				this.scrollY = this.targetScrollY;
			}
			return this.scrollY;
		}

		public float get() {
			return this.scrollY;
		}

		public float max() {
			return this.maxScrollY;
		}
	}

	/**
	 * Hover outline brightening (180 ms) + micro-press scale 0.97 (180 ms).
	 */
	public static final class InteractiveState {
		private final TimedValue hover = new TimedValue(0.0F);
		private final TimedValue press = new TimedValue(1.0F);

		public void update(boolean hovered, boolean pressed) {
			this.hover.setTarget(hovered ? 1.0F : 0.0F);
			this.press.setTarget(pressed ? 0.97F : 1.0F);
		}

		public float hoverProgress() {
			return this.hover.get();
		}

		public float pressScale() {
			return this.press.get();
		}
	}

	/**
	 * Critically/under-damped spring integrated with the shared frame delta (fixed 1/240 s substeps),
	 * used for tactile press animations (keystrokes) where a tiny overshoot reads as "physical".
	 */
	public static final class Spring {
		private static final float STEP = 1.0F / 240.0F;
		private final float omega;
		private final float zeta;
		private float value;
		private float velocity;
		private float target;

		public Spring(float initial, float omega, float zeta) {
			this.value = initial;
			this.target = initial;
			this.omega = omega;
			this.zeta = zeta;
		}

		public void setTarget(float target) {
			this.target = target;
		}

		/** Advances the spring by this frame's delta; call once per rendered frame. */
		public float update() {
			float remaining = Math.min(currentDeltaSec, 0.05F);
			while (remaining > 1.0E-6F) {
				float h = Math.min(STEP, remaining);
				float accel = -2.0F * this.zeta * this.omega * this.velocity - this.omega * this.omega * (this.value - this.target);
				this.velocity += accel * h;
				this.value += this.velocity * h;
				remaining -= h;
			}
			if (Math.abs(this.value - this.target) < 1.0E-4F && Math.abs(this.velocity) < 1.0E-3F) {
				this.value = this.target;
				this.velocity = 0.0F;
			}
			return this.value;
		}

		public float get() {
			return this.value;
		}
	}
}
