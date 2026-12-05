package com.example.client.render;

import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuQuery;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.TimerQuery;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.OptionalLong;

/**
 * GPU section timing for MC 26.1.2 (blaze3d / OpenGL): GL_TIME_ELAPSED queries via
 * {@link CommandEncoder#timerQueryBegin()}. Only one such query may be active at a time, so sections are
 * never nested and timing is skipped while vanilla's own frame profile (F3 GPU usage) is recording.
 * Results are polled asynchronously (no pipeline stall).
 */
public final class GpuSectionTimer {
	private static final int MAX_PENDING = 8;
	@SuppressWarnings("unchecked")
	private static final ArrayDeque<GpuQuery>[] PENDING = new ArrayDeque[MagneticProfiler.SECTION_COUNT];

	static {
		for (int i = 0; i < PENDING.length; i++) {
			PENDING[i] = new ArrayDeque<>();
		}
	}

	private static @Nullable GpuQuery active;
	private static @Nullable CommandEncoder activeEncoder;
	private static int activeSection = -1;
	private static int failures = 0;
	private static boolean unsupported = false;

	private GpuSectionTimer() {
	}

	public static boolean isSupported() {
		return !unsupported;
	}

	public static void begin(int section) {
		if (unsupported || active != null) {
			return;
		}
		try {
			if (TimerQuery.getInstance().isRecording()) {
				return; // vanilla GL_TIME_ELAPSED frame query is running – can't nest
			}
			CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
			active = encoder.timerQueryBegin();
			activeEncoder = encoder;
			activeSection = section;
		} catch (Throwable t) {
			active = null;
			activeEncoder = null;
			activeSection = -1;
			if (++failures > 20) {
				unsupported = true;
			}
		}
	}

	public static void end(int section) {
		GpuQuery q = active;
		if (q == null || activeSection != section) {
			return;
		}
		try {
			if (activeEncoder != null) {
				activeEncoder.timerQueryEnd(q);
			}
			ArrayDeque<GpuQuery> queue = PENDING[section];
			queue.addLast(q);
			while (queue.size() > MAX_PENDING) {
				closeQuietly(queue.pollFirst());
			}
		} catch (Throwable t) {
			closeQuietly(q);
			if (++failures > 20) {
				unsupported = true;
			}
		} finally {
			active = null;
			activeEncoder = null;
			activeSection = -1;
		}
	}

	/** Non-blocking: hands every finished query result to the profiler. */
	public static void poll() {
		for (int s = 0; s < PENDING.length; s++) {
			ArrayDeque<GpuQuery> queue = PENDING[s];
			while (!queue.isEmpty()) {
				GpuQuery q = queue.peekFirst();
				OptionalLong v;
				try {
					v = q.getValue();
				} catch (Throwable t) {
					queue.pollFirst();
					closeQuietly(q);
					continue;
				}
				if (v.isEmpty()) {
					break;
				}
				queue.pollFirst();
				closeQuietly(q);
				MagneticProfiler.reportGpu(s, v.getAsLong() / 1_000_000.0);
			}
		}
	}

	public static void reset() {
		for (ArrayDeque<GpuQuery> queue : PENDING) {
			while (!queue.isEmpty()) {
				closeQuietly(queue.pollFirst());
			}
		}
	}

	private static void closeQuietly(@Nullable GpuQuery q) {
		if (q == null) {
			return;
		}
		try {
			q.close();
		} catch (Throwable ignored) {
		}
	}
}
