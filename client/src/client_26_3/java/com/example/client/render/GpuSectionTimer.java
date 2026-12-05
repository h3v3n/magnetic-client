package com.example.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import org.jspecify.annotations.Nullable;

import java.util.OptionalLong;

/**
 * GPU section timing for MC 26.3 (renderpearl): timestamp queries written before/after each section.
 * A small ring of query pools (one per frame in flight) is read back asynchronously, so measuring never
 * stalls the pipeline. Timestamps can't conflict with each other or with vanilla's own profiler.
 */
public final class GpuSectionTimer {
	private static final int RING = 5;
	private static final int SLOTS = MagneticProfiler.SECTION_COUNT * 2;
	private static final int MAX_WAIT_FRAMES = 12;

	private static final class Frame {
		@Nullable GpuQueryPool pool;
		int started;
		int ended;
		boolean awaiting;
		int waitedFrames;
	}

	private static final Frame[] FRAMES = new Frame[RING];

	static {
		for (int i = 0; i < RING; i++) {
			FRAMES[i] = new Frame();
		}
	}

	private static int current = 0;
	private static boolean currentUsable = true;
	private static boolean unsupported = false;
	private static float periodNs = -1.0F;

	private GpuSectionTimer() {
	}

	public static boolean isSupported() {
		return !unsupported;
	}

	private static @Nullable Frame currentFrame() {
		if (unsupported || !currentUsable) {
			return null;
		}
		Frame f = FRAMES[current];
		if (f.awaiting) {
			return null;
		}
		if (f.pool == null) {
			try {
				f.pool = RenderSystem.getDevice().createTimestampQueryPool(SLOTS);
				if (periodNs <= 0.0F) {
					periodNs = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
				}
			} catch (Throwable t) {
				unsupported = true;
				return null;
			}
		}
		return f;
	}

	public static void begin(int section) {
		Frame f = currentFrame();
		int bit = 1 << section;
		if (f == null || (f.started & bit) != 0) {
			return;
		}
		try {
			RenderSystem.getDevice().createCommandEncoder().writeTimestamp(f.pool, section * 2);
			f.started |= bit;
		} catch (Throwable t) {
			unsupported = true;
		}
	}

	public static void end(int section) {
		Frame f = unsupported ? null : FRAMES[current];
		int bit = 1 << section;
		if (f == null || f.pool == null || f.awaiting || (f.started & bit) == 0 || (f.ended & bit) != 0) {
			return;
		}
		try {
			RenderSystem.getDevice().createCommandEncoder().writeTimestamp(f.pool, section * 2 + 1);
			f.ended |= bit;
		} catch (Throwable t) {
			unsupported = true;
		}
	}

	/** Called once per frame: closes the current frame's slot and reads back finished slots. */
	public static void poll() {
		if (unsupported) {
			return;
		}
		Frame cur = FRAMES[current];
		if (!cur.awaiting && cur.ended != 0) {
			cur.awaiting = true;
			cur.waitedFrames = 0;
		} else if (!cur.awaiting) {
			cur.started = 0;
			cur.ended = 0;
		}
		for (Frame f : FRAMES) {
			if (!f.awaiting || f.pool == null) {
				continue;
			}
			try {
				OptionalLong[] v = f.pool.getValues(0, SLOTS);
				int remaining = f.ended;
				for (int s = 0; s < MagneticProfiler.SECTION_COUNT; s++) {
					int bit = 1 << s;
					if ((remaining & bit) == 0) {
						continue;
					}
					OptionalLong a = v[s * 2];
					OptionalLong b = v[s * 2 + 1];
					if (a.isPresent() && b.isPresent()) {
						long ticks = b.getAsLong() - a.getAsLong();
						if (ticks >= 0L) {
							MagneticProfiler.reportGpu(s, ticks * (double) Math.max(periodNs, 1.0E-6F) / 1_000_000.0);
						}
						remaining &= ~bit;
					}
				}
				f.ended = remaining;
				if (remaining == 0 || ++f.waitedFrames > MAX_WAIT_FRAMES) {
					f.awaiting = false;
					f.started = 0;
					f.ended = 0;
				}
			} catch (Throwable t) {
				f.awaiting = false;
				f.started = 0;
				f.ended = 0;
			}
		}
		current = (current + 1) % RING;
		Frame next = FRAMES[current];
		currentUsable = !next.awaiting;
		if (currentUsable) {
			next.started = 0;
			next.ended = 0;
		}
	}

	public static void reset() {
		for (Frame f : FRAMES) {
			if (f.pool != null) {
				try {
					f.pool.close();
				} catch (Throwable ignored) {
				}
			}
			f.pool = null;
			f.started = 0;
			f.ended = 0;
			f.awaiting = false;
		}
		current = 0;
		currentUsable = true;
	}
}
