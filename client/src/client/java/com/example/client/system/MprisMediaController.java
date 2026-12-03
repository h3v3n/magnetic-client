package com.example.client.system;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Asynchronous Linux MPRIS media controller for the bottom-left Home HUD widget.
 * Supports `playerctl` (preferred) with automatic `gdbus` fallback when playerctl is absent.
 */
public final class MprisMediaController {
	public enum SourceType {
		NONE,
		YOUTUBE,
		SPOTIFY,
		MPV,
		BROWSER,
		GENERIC
	}

	public record MediaState(
		boolean active,
		SourceType sourceType,
		String sourceLabel,
		String title,
		String artist,
		boolean playing,
		long positionMs,
		long durationMs,
		String busName,
		String trackObjectPath
	) {
		public float progress() {
			if (durationMs <= 0L) {
				return 0f;
			}
			return Math.max(0f, Math.min(1f, (float) positionMs / (float) durationMs));
		}
	}

	private static MediaState emptyState() {
		return new MediaState(
			false,
			SourceType.NONE,
			"Media",
			com.example.client.ui.MagneticI18n.tr("No active media", "Brak aktywnych mediów"),
			com.example.client.ui.MagneticI18n.tr("Open YouTube, Spotify or MPV", "Otwórz YouTube, Spotify lub MPV"),
			false,
			0L,
			0L,
			"",
			""
		);
	}

	private static volatile MediaState cached = emptyState();
	private static volatile long lastPollMs = 0L;
	private static volatile boolean started = false;
	private static volatile String playerctlBin = null;
	private static volatile boolean gdbusAvailable = false;
	private static volatile boolean checkedTools = false;

	private static final ExecutorService ACTION_EXEC = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Magnetic-MPRIS-Action");
		t.setDaemon(true);
		return t;
	});

	private MprisMediaController() {
	}

	public static void ensureStarted() {
		if (started) {
			return;
		}
		synchronized (MprisMediaController.class) {
			if (started) {
				return;
			}
			started = true;
			ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(r -> {
				Thread t = new Thread(r, "Magnetic-MPRIS-Poller");
				t.setDaemon(true);
				return t;
			});
			poller.scheduleAtFixedRate(MprisMediaController::pollSafe, 0L, 850L, TimeUnit.MILLISECONDS);
		}
	}

	public static MediaState getState() {
		ensureStarted();
		MediaState s = cached;
		if (!s.active()) {
			return emptyState();
		}
		if (!s.playing() || s.durationMs() <= 0L) {
			return s;
		}
		long elapsed = Math.max(0L, System.currentTimeMillis() - lastPollMs);
		long interp = Math.min(s.durationMs(), s.positionMs() + elapsed);
		return new MediaState(
			s.active(),
			s.sourceType(),
			s.sourceLabel(),
			s.title(),
			s.artist(),
			s.playing(),
			interp,
			s.durationMs(),
			s.busName(),
			s.trackObjectPath()
		);
	}

	public static void togglePlayPause() {
		ACTION_EXEC.execute(() -> {
			runControl("play-pause", "PlayPause");
			pollSafe();
		});
	}

	public static void previous() {
		ACTION_EXEC.execute(() -> {
			runControl("previous", "Previous");
			pollSafe();
		});
	}

	public static void next() {
		ACTION_EXEC.execute(() -> {
			runControl("next", "Next");
			pollSafe();
		});
	}

	public static void seekFraction(double fraction) {
		MediaState s = cached;
		if (!s.active() || s.durationMs() <= 0L) {
			return;
		}
		double clamped = Math.max(0.0, Math.min(1.0, fraction));
		long targetMs = Math.round(s.durationMs() * clamped);
		double targetSec = targetMs / 1000.0;
		// Optimistic UI update
		cached = new MediaState(
			s.active(), s.sourceType(), s.sourceLabel(), s.title(), s.artist(),
			s.playing(), targetMs, s.durationMs(), s.busName(), s.trackObjectPath()
		);
		lastPollMs = System.currentTimeMillis();

		ACTION_EXEC.execute(() -> {
			detectTools();
			if (playerctlBin != null) {
				runCommand(new String[]{playerctlBin, "position", String.format(Locale.ROOT, "%.2f", targetSec)}, 600);
			} else if (gdbusAvailable && !s.busName().isEmpty() && !s.trackObjectPath().isEmpty()) {
				long targetUs = targetMs * 1000L;
				runCommand(new String[]{
					"gdbus", "call", "--session",
					"--dest", s.busName(),
					"--object-path", "/org/mpris/MediaPlayer2",
					"--method", "org.mpris.MediaPlayer2.Player.SetPosition",
					s.trackObjectPath(), Long.toString(targetUs)
				}, 600);
			}
			pollSafe();
		});
	}

	private static void runControl(String playerctlCmd, String mprisMethod) {
		detectTools();
		MediaState s = cached;
		if (playerctlBin != null) {
			runCommand(new String[]{playerctlBin, playerctlCmd}, 600);
		} else if (gdbusAvailable && !s.busName().isEmpty()) {
			runCommand(new String[]{
				"gdbus", "call", "--session",
				"--dest", s.busName(),
				"--object-path", "/org/mpris/MediaPlayer2",
				"--method", "org.mpris.MediaPlayer2.Player." + mprisMethod
			}, 600);
		}
	}

	private static void detectTools() {
		if (checkedTools) {
			return;
		}
		checkedTools = true;
		if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
			return;
		}
		for (String cand : new String[]{"/usr/bin/playerctl", "/usr/local/bin/playerctl", "/bin/playerctl"}) {
			if (Files.isExecutable(Path.of(cand))) {
				playerctlBin = cand;
				break;
			}
		}
		if (playerctlBin == null) {
			String which = runCommand(new String[]{"sh", "-c", "command -v playerctl"}, 300).trim();
			if (!which.isEmpty()) {
				playerctlBin = which;
			}
		}
		for (String cand : new String[]{"/usr/bin/gdbus", "/bin/gdbus"}) {
			if (Files.isExecutable(Path.of(cand))) {
				gdbusAvailable = true;
				break;
			}
		}
	}

	private static void pollSafe() {
		try {
			detectTools();
			MediaState nextState = null;
			if (playerctlBin != null) {
				nextState = pollViaPlayerctl();
			} else if (gdbusAvailable) {
				nextState = pollViaGdbus();
			}
			cached = nextState != null ? nextState : emptyState();
			lastPollMs = System.currentTimeMillis();
		} catch (Throwable ignored) {
			cached = emptyState();
		}
	}

	private static MediaState pollViaPlayerctl() {
		String out = runCommand(new String[]{
			playerctlBin, "metadata", "--format",
			"{{playerName}}\t{{status}}\t{{title}}\t{{artist}}\t{{position}}\t{{mpris:length}}\t{{xesam:url}}\t{{mpris:trackid}}"
		}, 650);
		if (out == null || out.isBlank()) {
			return null;
		}
		String[] cols = out.split("\t", -1);
		if (cols.length < 6) {
			return null;
		}
		String player = cols[0].trim();
		String status = cols[1].trim();
		if (status.isEmpty() || "Stopped".equalsIgnoreCase(status)) {
			return null;
		}
		String title = cols[2].trim();
		String artist = cols[3].trim();
		long posUs = parseLongSafe(cols[4]);
		long lenUs = parseLongSafe(cols[5]);
		String url = cols.length > 6 ? cols[6].trim() : "";
		String trackId = cols.length > 7 ? cols[7].trim() : "";
		return buildState(player, status, title, artist, posUs / 1000L, lenUs / 1000L, url, "", trackId);
	}

	private static MediaState pollViaGdbus() {
		String namesOut = runCommand(new String[]{
			"gdbus", "call", "--session",
			"--dest", "org.freedesktop.DBus",
			"--object-path", "/org/freedesktop/DBus",
			"--method", "org.freedesktop.DBus.ListNames"
		}, 600);
		if (namesOut == null || namesOut.isBlank()) {
			return null;
		}
		Matcher m = Pattern.compile("org\\.mpris\\.MediaPlayer2\\.[^'\",\\s]+").matcher(namesOut);
		String bestBus = null;
		String fallbackBus = null;
		while (m.find()) {
			String bus = m.group();
			if (fallbackBus == null) {
				fallbackBus = bus;
			}
			String st = getGdbusProp(bus, "PlaybackStatus");
			if (st.contains("Playing")) {
				bestBus = bus;
				break;
			}
		}
		String targetBus = bestBus != null ? bestBus : fallbackBus;
		if (targetBus == null) {
			return null;
		}
		String status = cleanGdbusString(getGdbusProp(targetBus, "PlaybackStatus"));
		if (status.isEmpty() || "Stopped".equalsIgnoreCase(status)) {
			return null;
		}
		String meta = getGdbusProp(targetBus, "Metadata");
		String posStr = getGdbusProp(targetBus, "Position");

		String title = extractMetaString(meta, "xesam:title");
		String artist = extractMetaArrayString(meta, "xesam:artist");
		String url = extractMetaString(meta, "xesam:url");
		String trackId = extractMetaObject(meta, "mpris:trackid");
		long lenUs = extractMetaNumber(meta, "mpris:length");
		long posUs = extractTrailingLong(posStr);

		String shortPlayer = targetBus.replace("org.mpris.MediaPlayer2.", "");
		return buildState(shortPlayer, status, title, artist, posUs / 1000L, lenUs / 1000L, url, targetBus, trackId);
	}

	private static MediaState buildState(
		String playerRaw,
		String status,
		String titleRaw,
		String artistRaw,
		long posMs,
		long lenMs,
		String url,
		String busName,
		String trackId
	) {
		String pLower = playerRaw.toLowerCase(Locale.ROOT);
		String title = titleRaw.isEmpty() ? com.example.client.ui.MagneticI18n.tr("Playing", "Odtwarzanie") : titleRaw;
		String urlLower = url.toLowerCase(Locale.ROOT);
		String titleLower = title.toLowerCase(Locale.ROOT);

		SourceType type;
		String label;
		if (urlLower.contains("youtube.com") || urlLower.contains("youtu.be") || titleLower.endsWith("- youtube")) {
			type = SourceType.YOUTUBE;
			label = "YouTube";
			if (title.endsWith(" - YouTube")) {
				title = title.substring(0, title.length() - " - YouTube".length()).trim();
			}
		} else if (pLower.contains("spotify") || urlLower.contains("spotify.com")) {
			type = SourceType.SPOTIFY;
			label = "Spotify";
		} else if (pLower.contains("mpv")) {
			type = SourceType.MPV;
			label = "MPV";
		} else if (pLower.contains("chrom") || pLower.contains("firefox") || pLower.contains("brave") || pLower.contains("opera") || pLower.contains("vivaldi")) {
			type = SourceType.BROWSER;
			label = "YouTube / Web";
		} else {
			type = SourceType.GENERIC;
			label = capitalize(playerRaw.contains(".") ? playerRaw.substring(0, playerRaw.indexOf('.')) : playerRaw);
		}

		boolean playing = "Playing".equalsIgnoreCase(status);
		return new MediaState(
			true,
			type,
			label,
			title,
			artistRaw,
			playing,
			Math.max(0L, posMs),
			Math.max(0L, lenMs),
			busName,
			trackId
		);
	}

	private static String getGdbusProp(String bus, String prop) {
		return runCommand(new String[]{
			"gdbus", "call", "--session",
			"--dest", bus,
			"--object-path", "/org/mpris/MediaPlayer2",
			"--method", "org.freedesktop.DBus.Properties.Get",
			"org.mpris.MediaPlayer2.Player", prop
		}, 450);
	}

	private static String extractMetaString(String meta, String key) {
		Matcher m = Pattern.compile("'" + Pattern.quote(key) + "': <'([^']*)'>").matcher(meta);
		return m.find() ? m.group(1) : "";
	}

	private static String extractMetaArrayString(String meta, String key) {
		Matcher m = Pattern.compile("'" + Pattern.quote(key) + "': <\\['([^']*)'").matcher(meta);
		return m.find() ? m.group(1) : "";
	}

	private static String extractMetaObject(String meta, String key) {
		Matcher m = Pattern.compile("'" + Pattern.quote(key) + "': <(?:objectpath )?'([^']*)'>").matcher(meta);
		return m.find() ? m.group(1) : "";
	}

	private static long extractMetaNumber(String meta, String key) {
		Matcher m = Pattern.compile("'" + Pattern.quote(key) + "': <(?:uint64 |int64 )?(\\d+)>").matcher(meta);
		return m.find() ? parseLongSafe(m.group(1)) : 0L;
	}

	private static long extractTrailingLong(String s) {
		Matcher m = Pattern.compile("(\\d+)").matcher(s);
		return m.find() ? parseLongSafe(m.group(1)) : 0L;
	}

	private static String cleanGdbusString(String s) {
		Matcher m = Pattern.compile("'([^']*)'").matcher(s);
		return m.find() ? m.group(1) : "";
	}

	private static long parseLongSafe(String s) {
		try {
			return Long.parseLong(s.trim());
		} catch (Exception ignored) {
			return 0L;
		}
	}

	private static String capitalize(String s) {
		if (s == null || s.isEmpty()) {
			return "Media";
		}
		return Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	private static String runCommand(String[] cmd, int timeoutMs) {
		try {
			Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
			if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
				p.destroyForcibly();
				return "";
			}
			return new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		} catch (Exception ignored) {
			return "";
		}
	}
}
