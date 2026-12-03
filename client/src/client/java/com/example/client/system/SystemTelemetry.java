package com.example.client.system;

import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Asynchronous Linux system telemetry reader (/proc and /sys) for the persistent Home HUD.
 * Reads RAM, CPU, GPU utilization plus CPU/GPU temperatures without ever blocking the render thread.
 */
public final class SystemTelemetry {
	public record Snapshot(
		int ramPercent,
		float ramUsedGb,
		float ramTotalGb,
		int cpuPercent,
		int gpuPercent,
		int cpuTempC,
		int gpuTempC,
		int fps
	) {
	}

	private static volatile Snapshot latest = new Snapshot(0, 0f, 0f, 0, -1, -1, -1, 0);
	private static volatile boolean started = false;

	private static long prevCpuTotal = -1L;
	private static long prevCpuIdle = -1L;
	private static Path cachedCpuTempPath;
	private static Path cachedGpuTempPath;
	private static Path cachedGpuBusyPath;
	private static boolean hardwarePathsScanned = false;
	private static boolean nvidiaChecked = false;
	private static boolean nvidiaAvailable = false;

	private SystemTelemetry() {
	}

	public static void ensureStarted() {
		if (started) {
			return;
		}
		synchronized (SystemTelemetry.class) {
			if (started) {
				return;
			}
			started = true;
			ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
				Thread t = new Thread(r, "Magnetic-Telemetry");
				t.setDaemon(true);
				return t;
			});
			exec.scheduleAtFixedRate(SystemTelemetry::sampleOnceSafe, 0L, 1000L, TimeUnit.MILLISECONDS);
		}
	}

	public static Snapshot getSnapshot() {
		ensureStarted();
		int fps = 0;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null) {
			fps = mc.getFps();
		}
		Snapshot s = latest;
		return new Snapshot(s.ramPercent(), s.ramUsedGb(), s.ramTotalGb(), s.cpuPercent(), s.gpuPercent(), s.cpuTempC(), s.gpuTempC(), fps);
	}

	private static void sampleOnceSafe() {
		try {
			if (!hardwarePathsScanned) {
				scanHardwarePaths();
				hardwarePathsScanned = true;
			}

			int ramPct = 0;
			float ramUsedGb = 0f;
			float ramTotalGb = 0f;
			long[] mem = readMemInfo();
			if (mem[0] > 0L) {
				long totalKb = mem[0];
				long availKb = Math.min(totalKb, Math.max(0L, mem[1]));
				long usedKb = totalKb - availKb;
				ramPct = (int) Math.round((usedKb * 100.0) / totalKb);
				ramUsedGb = usedKb / (1024f * 1024f);
				ramTotalGb = totalKb / (1024f * 1024f);
			}

			int cpuPct = readCpuUsage();
			int cpuTemp = readMillidegreesTemp(cachedCpuTempPath);
			int gpuPct = readIntFile(cachedGpuBusyPath, -1);
			int gpuTemp = readMillidegreesTemp(cachedGpuTempPath);

			if ((gpuPct < 0 || gpuTemp < 0) && shouldTryNvidiaSmi()) {
				int[] nv = queryNvidiaSmi();
				if (gpuPct < 0 && nv[0] >= 0) {
					gpuPct = nv[0];
				}
				if (gpuTemp < 0 && nv[1] >= 0) {
					gpuTemp = nv[1];
				}
			}

			latest = new Snapshot(ramPct, ramUsedGb, ramTotalGb, cpuPct, gpuPct, cpuTemp, gpuTemp, 0);
		} catch (Throwable ignored) {
		}
	}

	private static long[] readMemInfo() {
		long total = 0L;
		long avail = 0L;
		long free = 0L;
		long buffers = 0L;
		long cached = 0L;
		try {
			List<String> lines = Files.readAllLines(Path.of("/proc/meminfo"), StandardCharsets.UTF_8);
			for (String line : lines) {
				if (line.startsWith("MemTotal:")) {
					total = parseLeadingLong(line.substring(9));
				} else if (line.startsWith("MemAvailable:")) {
					avail = parseLeadingLong(line.substring(13));
				} else if (line.startsWith("MemFree:")) {
					free = parseLeadingLong(line.substring(8));
				} else if (line.startsWith("Buffers:")) {
					buffers = parseLeadingLong(line.substring(8));
				} else if (line.startsWith("Cached:")) {
					cached = parseLeadingLong(line.substring(7));
				}
			}
			if (avail == 0L && free > 0L) {
				avail = free + buffers + cached;
			}
		} catch (Exception ignored) {
		}
		return new long[]{total, avail};
	}

	private static int readCpuUsage() {
		try {
			String firstLine;
			try (Stream<String> lines = Files.lines(Path.of("/proc/stat"), StandardCharsets.UTF_8)) {
				firstLine = lines.findFirst().orElse("");
			}
			if (!firstLine.startsWith("cpu ")) {
				return latest.cpuPercent();
			}
			String[] parts = firstLine.trim().split("\\s+");
			if (parts.length < 5) {
				return latest.cpuPercent();
			}
			long total = 0L;
			for (int i = 1; i < parts.length; i++) {
				total += Long.parseLong(parts[i]);
			}
			long idle = Long.parseLong(parts[4]);
			if (parts.length > 5) {
				idle += Long.parseLong(parts[5]); // iowait
			}
			if (prevCpuTotal >= 0L) {
				long dTotal = total - prevCpuTotal;
				long dIdle = idle - prevCpuIdle;
				prevCpuTotal = total;
				prevCpuIdle = idle;
				if (dTotal > 0L) {
					int pct = (int) Math.round(((dTotal - dIdle) * 100.0) / dTotal);
					return Math.max(0, Math.min(100, pct));
				}
			} else {
				prevCpuTotal = total;
				prevCpuIdle = idle;
			}
		} catch (Exception ignored) {
		}
		return latest.cpuPercent();
	}

	private static void scanHardwarePaths() {
		// 1. Scan /sys/class/drm/card*/device/gpu_busy_percent
		try (Stream<Path> cards = Files.list(Path.of("/sys/class/drm"))) {
			for (Path card : cards.toList()) {
				String name = card.getFileName().toString();
				if (!name.startsWith("card") || name.contains("-")) {
					continue;
				}
				Path busy = card.resolve("device/gpu_busy_percent");
				if (Files.isReadable(busy)) {
					cachedGpuBusyPath = busy;
					break;
				}
			}
		} catch (Exception ignored) {
		}

		// 2. Scan /sys/class/hwmon/hwmon* for CPU & GPU temperatures
		try (Stream<Path> hwmons = Files.list(Path.of("/sys/class/hwmon"))) {
			for (Path hw : hwmons.toList()) {
				String driver = readTrimmed(hw.resolve("name")).toLowerCase(Locale.ROOT);
				if (driver.isEmpty()) {
					continue;
				}
				Path temp1 = firstReadableTemp(hw);
				if (temp1 == null) {
					continue;
				}
				if (cachedCpuTempPath == null && (driver.contains("k10temp") || driver.contains("coretemp")
					|| driver.contains("zenpower") || driver.contains("cpu") || driver.contains("thinkpad")
					|| driver.contains("acpitz"))) {
					cachedCpuTempPath = temp1;
				} else if (cachedGpuTempPath == null && (driver.contains("amdgpu") || driver.contains("nouveau")
					|| driver.contains("nvidia") || driver.contains("radeon") || driver.contains("xe")
					|| driver.contains("i915"))) {
					cachedGpuTempPath = temp1;
				}
			}
		} catch (Exception ignored) {
		}

		// 3. Fallback thermal zones for CPU temp
		if (cachedCpuTempPath == null) {
			try (Stream<Path> zones = Files.list(Path.of("/sys/class/thermal"))) {
				Path anyZoneTemp = null;
				for (Path z : zones.toList()) {
					if (!z.getFileName().toString().startsWith("thermal_zone")) {
						continue;
					}
					Path t = z.resolve("temp");
					if (!Files.isReadable(t)) {
						continue;
					}
					String type = readTrimmed(z.resolve("type")).toLowerCase(Locale.ROOT);
					if (type.contains("x86_pkg_temp") || type.contains("tctl") || type.contains("cpu")) {
						cachedCpuTempPath = t;
						break;
					}
					if (anyZoneTemp == null) {
						anyZoneTemp = t;
					}
				}
				if (cachedCpuTempPath == null) {
					cachedCpuTempPath = anyZoneTemp;
				}
			} catch (Exception ignored) {
			}
		}
	}

	private static Path firstReadableTemp(Path hwmonDir) {
		for (int i = 1; i <= 6; i++) {
			Path p = hwmonDir.resolve("temp" + i + "_input");
			if (Files.isReadable(p)) {
				int val = readMillidegreesTemp(p);
				if (val > 0 && val < 130) {
					return p;
				}
			}
		}
		return null;
	}

	private static boolean shouldTryNvidiaSmi() {
		if (!nvidiaChecked) {
			nvidiaChecked = true;
			nvidiaAvailable = Files.isExecutable(Path.of("/usr/bin/nvidia-smi"))
				|| Files.isExecutable(Path.of("/bin/nvidia-smi"));
		}
		return nvidiaAvailable;
	}

	private static int[] queryNvidiaSmi() {
		int[] out = {-1, -1};
		try {
			Process p = new ProcessBuilder(
				"nvidia-smi",
				"--query-gpu=utilization.gpu,temperature.gpu",
				"--format=csv,noheader,nounits"
			).redirectErrorStream(true).start();
			if (!p.waitFor(450, TimeUnit.MILLISECONDS)) {
				p.destroyForcibly();
				return out;
			}
			String txt = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
			if (!txt.isEmpty()) {
				String first = txt.lines().findFirst().orElse("");
				String[] cols = first.split(",");
				if (cols.length >= 2) {
					out[0] = (int) Math.round(Double.parseDouble(cols[0].trim()));
					out[1] = (int) Math.round(Double.parseDouble(cols[1].trim()));
				}
			}
		} catch (Exception ignored) {
		}
		return out;
	}

	private static int readMillidegreesTemp(Path path) {
		int raw = readIntFile(path, -1);
		if (raw < 0) {
			return -1;
		}
		return raw > 1000 ? Math.round(raw / 1000f) : raw;
	}

	private static int readIntFile(Path path, int fallback) {
		if (path == null) {
			return fallback;
		}
		try {
			String s = Files.readString(path, StandardCharsets.UTF_8).trim();
			return Integer.parseInt(s);
		} catch (Exception ignored) {
			return fallback;
		}
	}

	private static String readTrimmed(Path path) {
		try {
			return Files.readString(path, StandardCharsets.UTF_8).trim();
		} catch (Exception ignored) {
			return "";
		}
	}

	private static long parseLeadingLong(String s) {
		String trimmed = s.trim();
		int end = 0;
		while (end < trimmed.length() && Character.isDigit(trimmed.charAt(end))) {
			end++;
		}
		if (end == 0) {
			return 0L;
		}
		try {
			return Long.parseLong(trimmed.substring(0, end));
		} catch (Exception ignored) {
			return 0L;
		}
	}
}
