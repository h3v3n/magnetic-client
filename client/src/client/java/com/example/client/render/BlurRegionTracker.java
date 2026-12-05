package com.example.client.render;

/**
 * Collects the screen rectangles of every frosted-glass panel that samples the blurred world texture
 * (recorded during GUI extraction, which happens before the HUD blur capture of the same frame).
 *
 * <p>The HUD blur then runs its Kawase passes only inside these rectangles (plus a safety margin),
 * instead of over the whole screen. Allocation free: rectangles live in fixed int arrays.</p>
 */
public final class BlurRegionTracker {
	/** More panels than this → treat as "everything" (full-screen pass). */
	public static final int MAX_RECTS = 48;

	private static final int[][] RECTS = {new int[MAX_RECTS * 4], new int[MAX_RECTS * 4]};
	private static final int[] COUNT = new int[2];
	private static final boolean[] OVERFLOW = new boolean[2];

	private BlurRegionTracker() {
	}

	/** Records a glass panel in GUI-scaled, top-left-origin coordinates. */
	public static void note(int x, int y, int w, int h, boolean strong) {
		if (w <= 0 || h <= 0) {
			return;
		}
		int set = strong ? 1 : 0;
		if (OVERFLOW[set]) {
			return;
		}
		int[] r = RECTS[set];
		int n = COUNT[set];
		int x1 = x + w;
		int y1 = y + h;
		for (int i = 0; i < n; i++) {
			int o = i * 4;
			// Already covered by an existing rectangle (common: same widget re-recorded, nested panels)
			if (r[o] <= x && r[o + 1] <= y && r[o + 2] >= x1 && r[o + 3] >= y1) {
				return;
			}
		}
		if (n >= MAX_RECTS) {
			OVERFLOW[set] = true;
			return;
		}
		int o = n * 4;
		r[o] = x;
		r[o + 1] = y;
		r[o + 2] = x1;
		r[o + 3] = y1;
		COUNT[set] = n + 1;
	}

	public static void clear() {
		COUNT[0] = COUNT[1] = 0;
		OVERFLOW[0] = OVERFLOW[1] = false;
	}

	public static boolean overflow(boolean strong) {
		return OVERFLOW[strong ? 1 : 0];
	}

	/**
	 * Copies the recorded rectangles of one set into {@code out} converted to target texels
	 * (x0, y0, x1, y1 — top-left origin), merging rectangles whose {@code mergeMargin}-expanded
	 * boxes overlap when that does not grow the processed area. Returns the rectangle count.
	 */
	public static int export(boolean strong, float guiToTexel, int mergeMargin, int[] out) {
		int set = strong ? 1 : 0;
		int[] r = RECTS[set];
		int n = Math.min(COUNT[set], out.length / 4);
		for (int i = 0; i < n; i++) {
			int o = i * 4;
			out[o] = (int) Math.floor(r[o] * guiToTexel);
			out[o + 1] = (int) Math.floor(r[o + 1] * guiToTexel);
			out[o + 2] = (int) Math.ceil(r[o + 2] * guiToTexel);
			out[o + 3] = (int) Math.ceil(r[o + 3] * guiToTexel);
		}
		// Greedy merge of neighbours (stacked widgets) so overlapping margins are not processed twice
		boolean merged = true;
		while (merged && n > 1) {
			merged = false;
			outer:
			for (int i = 0; i < n; i++) {
				for (int j = i + 1; j < n; j++) {
					int a = i * 4;
					int b = j * 4;
					long areaA = area(out[a] - mergeMargin, out[a + 1] - mergeMargin, out[a + 2] + mergeMargin, out[a + 3] + mergeMargin);
					long areaB = area(out[b] - mergeMargin, out[b + 1] - mergeMargin, out[b + 2] + mergeMargin, out[b + 3] + mergeMargin);
					int ux0 = Math.min(out[a], out[b]);
					int uy0 = Math.min(out[a + 1], out[b + 1]);
					int ux1 = Math.max(out[a + 2], out[b + 2]);
					int uy1 = Math.max(out[a + 3], out[b + 3]);
					long areaU = area(ux0 - mergeMargin, uy0 - mergeMargin, ux1 + mergeMargin, uy1 + mergeMargin);
					if (areaU <= areaA + areaB) {
						out[a] = ux0;
						out[a + 1] = uy0;
						out[a + 2] = ux1;
						out[a + 3] = uy1;
						int last = (n - 1) * 4;
						out[b] = out[last];
						out[b + 1] = out[last + 1];
						out[b + 2] = out[last + 2];
						out[b + 3] = out[last + 3];
						n--;
						merged = true;
						break outer;
					}
				}
			}
		}
		return n;
	}

	private static long area(int x0, int y0, int x1, int y1) {
		return (long) Math.max(0, x1 - x0) * (long) Math.max(0, y1 - y0);
	}
}
