package com.example.client.system;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.hud.CombatAndWorldHudWidgets;
import com.example.client.render.MotionEngine;
import com.mojang.blaze3d.Blaze3D;
import com.mojang.blaze3d.audio.SoundBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.jspecify.annotations.Nullable;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Biome- & dimension-aware custom .ogg background music player for Magnetic Client.
 * Scans ~/magnetic-ecosystem/music/{overworld,nether,end,ocean,snow,jungle,caves,general}/
 * without resource packs or restarts, streams OGG Vorbis via OpenAL with Hz-synchronized
 * crossfading (fade-in / fade-out), and can mute or mix with vanilla Minecraft music.
 */
public final class CustomMusicManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticCustomMusic");
	public static final Path MUSIC_ROOT = Path.of(System.getProperty("user.home"), "magnetic-ecosystem", "music");
	public static final String MODE_CUSTOM_ONLY = "CUSTOM_ONLY";
	public static final String MODE_MIX_VANILLA = "MIX_VANILLA";

	private static final float CROSSFADE_DURATION_SEC = 1.25F;
	private static final float ZONE_DEBOUNCE_SEC = 1.20F;
	private static final float BUFFER_CHUNK_SEC = 0.50F;
	private static final int TARGET_QUEUED_BUFFERS = 4;

	public enum MusicZone {
		OVERWORLD("overworld", "Overworld"),
		NETHER("nether", "Nether"),
		END("end", "The End"),
		OCEAN("ocean", "Ocean"),
		SNOW("snow", "Snowy / Frozen"),
		JUNGLE("jungle", "Jungle"),
		CAVES("caves", "Caves / Deep Dark"),
		GENERAL("general", "General (Fallback)");

		public final String folderName;
		public final String displayName;

		MusicZone(String folderName, String displayName) {
			this.folderName = folderName;
			this.displayName = displayName;
		}
	}

	private static final Map<MusicZone, List<Path>> PLAYLISTS = new EnumMap<>(MusicZone.class);
	private static final Set<Path> FAILED_TRACKS = new HashSet<>();
	private static final List<StreamChannel> FADING_OUT = new ArrayList<>();
	private static final Random RANDOM = new Random();

	private static boolean initialized = false;
	private static @Nullable StreamChannel primaryChannel;
	private static @Nullable MusicZone activeDetectedZone;
	private static @Nullable MusicZone pendingDetectedZone;
	private static float pendingZoneTimerSec = 0.0F;
	private static @Nullable Path lastPlayedTrack;
	private static String lastDetectedBiomeName = com.example.client.ui.MagneticI18n.tr("Main Menu", "Poza światem");
	private static String lastDetectedDimensionName = "Menu";
	private static long lastRefreshMs = 0L;
	private static String statusNotice = "";

	private CustomMusicManager() {
	}

	public static synchronized void ensureInitialized() {
		if (initialized) {
			return;
		}
		initialized = true;
		ensureDirectories();
		rescanPlaylists();
	}

	public static void ensureDirectories() {
		try {
			Files.createDirectories(MUSIC_ROOT);
			for (MusicZone zone : MusicZone.values()) {
				Files.createDirectories(MUSIC_ROOT.resolve(zone.folderName));
			}
		} catch (Exception e) {
			LOGGER.warn("Nie udało się utworzyć katalogów muzyki w {}", MUSIC_ROOT, e);
		}
	}

	public static synchronized void rescanPlaylists() {
		ensureDirectories();
		FAILED_TRACKS.clear();
		for (MusicZone zone : MusicZone.values()) {
			Path dir = MUSIC_ROOT.resolve(zone.folderName);
			List<Path> tracks = new ArrayList<>();
			try (Stream<Path> stream = Files.list(dir)) {
				stream.filter(Files::isRegularFile)
					.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ogg"))
					.sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
					.forEach(tracks::add);
			} catch (IOException e) {
				LOGGER.warn("Błąd skanowania folderu muzyki {}", dir, e);
			}
			PLAYLISTS.put(zone, Collections.unmodifiableList(tracks));
		}
		lastRefreshMs = System.currentTimeMillis();

		// If the currently playing file disappeared or a more specific folder now has tracks, switch smoothly
		if (primaryChannel != null && !Files.isRegularFile(primaryChannel.trackPath)) {
			demotePrimaryToFadeOut();
		} else if (primaryChannel != null && activeDetectedZone != null) {
			MusicZone idealFolder = resolveEffectiveFolder(activeDetectedZone);
			if (idealFolder != primaryChannel.sourceZone) {
				demotePrimaryToFadeOut();
			}
		}
	}

	public static void openMusicFolder() {
		ensureDirectories();
		try {
			com.example.client.compat.McCompat.openPath(MUSIC_ROOT);
		} catch (Throwable t) {
			LOGGER.warn("Nie udało się otworzyć folderu muzyki {}", MUSIC_ROOT, t);
		}
	}

	public static synchronized List<Path> getTracks(MusicZone zone) {
		ensureInitialized();
		return PLAYLISTS.getOrDefault(zone, List.of());
	}

	public static synchronized int getTotalTrackCount() {
		ensureInitialized();
		int total = 0;
		for (List<Path> list : PLAYLISTS.values()) {
			total += list.size();
		}
		return total;
	}

	public static long getLastRefreshMs() {
		return lastRefreshMs;
	}

	public static synchronized String getCurrentTrackName() {
		return primaryChannel != null ? primaryChannel.trackName : com.example.client.ui.MagneticI18n.tr("None", "Brak");
	}

	public static synchronized @Nullable MusicZone getCurrentSourceZone() {
		return primaryChannel != null ? primaryChannel.sourceZone : null;
	}

	public static synchronized @Nullable MusicZone getActiveDetectedZone() {
		return activeDetectedZone;
	}

	public static String getDetectedBiomeName() {
		if ("Poza światem".equals(lastDetectedBiomeName) || "Main Menu".equals(lastDetectedBiomeName)) {
			return com.example.client.ui.MagneticI18n.tr("Main Menu", "Poza światem");
		}
		return lastDetectedBiomeName;
	}

	public static String getDetectedDimensionName() {
		return lastDetectedDimensionName;
	}

	public static synchronized float getPrimaryFadeProgress() {
		return primaryChannel != null ? primaryChannel.fadeGain : 0.0F;
	}

	public static synchronized String getStatusNotice() {
		return statusNotice;
	}

	public static boolean isModuleEnabled() {
		return MagneticModules.isEnabled(MagneticModules.ModuleId.CUSTOM_MUSIC);
	}

	public static void setModuleEnabled(boolean enabled) {
		MagneticModules.setEnabled(MagneticModules.ModuleId.CUSTOM_MUSIC, enabled);
		if (!enabled) {
			fadeOutAll();
		}
	}

	public static String getMode() {
		String m = MagneticModules.config().customMusicMode;
		return MODE_MIX_VANILLA.equalsIgnoreCase(m) ? MODE_MIX_VANILLA : MODE_CUSTOM_ONLY;
	}

	public static void setMode(String mode) {
		MagneticModules.config().customMusicMode = MODE_MIX_VANILLA.equalsIgnoreCase(mode) ? MODE_MIX_VANILLA : MODE_CUSTOM_ONLY;
		MagneticModules.save();
	}

	public static void toggleMode() {
		setMode(MODE_CUSTOM_ONLY.equals(getMode()) ? MODE_MIX_VANILLA : MODE_CUSTOM_ONLY);
	}

	public static String getModeLabel() {
		return MODE_CUSTOM_ONLY.equals(getMode())
			? com.example.client.ui.MagneticI18n.tr("Custom Only", "Tylko Custom")
			: com.example.client.ui.MagneticI18n.tr("Mix with Vanilla", "Mix z Vanilla");
	}

	public static float getVolume() {
		return Mth.clamp(MagneticModules.config().customMusicVolume, 0.0F, 1.0F);
	}

	public static void setVolume(float vol) {
		MagneticModules.config().customMusicVolume = Mth.clamp(vol, 0.0F, 1.0F);
		MagneticModules.save();
	}

	/**
	 * Returns true while in a world with Custom Music enabled and configured to replace vanilla background music.
	 */
	public static boolean shouldMuteVanillaMusic() {
		Minecraft mc = Minecraft.getInstance();
		return isModuleEnabled()
			&& MODE_CUSTOM_ONLY.equals(getMode())
			&& mc != null
			&& mc.level != null
			&& mc.player != null;
	}

	public static synchronized void fadeOutAll() {
		demotePrimaryToFadeOut();
		pendingDetectedZone = null;
		pendingZoneTimerSec = 0.0F;
	}

	public static synchronized void skipToNextTrack() {
		ensureInitialized();
		demotePrimaryToFadeOut();
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.level != null && mc.player != null && isModuleEnabled()) {
			MusicZone zone = activeDetectedZone != null ? activeDetectedZone : detectZone(mc);
			startNextTrackForZone(zone);
		}
	}

	public static synchronized void playSpecificTrack(MusicZone zone, Path trackPath) {
		ensureInitialized();
		if (trackPath == null || !Files.isRegularFile(trackPath) || !isOpenAlReady()) {
			return;
		}
		if (!isModuleEnabled()) {
			MagneticModules.setEnabled(MagneticModules.ModuleId.CUSTOM_MUSIC, true);
		}
		demotePrimaryToFadeOut();
		FAILED_TRACKS.remove(trackPath);
		StreamChannel ch = tryOpenChannel(trackPath, zone);
		if (ch != null) {
			primaryChannel = ch;
			lastPlayedTrack = trackPath;
			statusNotice = "";
		}
	}

	private static volatile @Nullable MusicZone lastPolledZone = null;

	/**
	 * Updates biome/dimension music zone detection on the client tick thread (every 20 ticks)
	 * instead of every rendered frame.
	 */
	public static synchronized void tickZoneUpdate(@Nullable Minecraft mc) {
		if (!isModuleEnabled() || mc == null || mc.level == null || mc.player == null) {
			return;
		}
		lastPolledZone = detectZone(mc);
	}

	/**
	 * Called once per rendered frame from GameRenderer so OpenAL streaming and crossfades run smoothly at monitor Hz.
	 */
	public static synchronized void renderFrameUpdate(@Nullable Minecraft mc) {
		MotionEngine.beginFrame();
		if (!isModuleEnabled()) {
			if (primaryChannel != null || !FADING_OUT.isEmpty()) {
				fadeOutAll();
				tickChannels(MotionEngine.deltaSeconds(), 0.0F);
			}
			return;
		}
		ensureInitialized();
		float dt = MotionEngine.deltaSeconds();

		boolean inWorld = mc != null && mc.level != null && mc.player != null;
		if (!inWorld) {
			lastDetectedDimensionName = "Menu";
			lastDetectedBiomeName = com.example.client.ui.MagneticI18n.tr("Main Menu", "Poza światem");
			activeDetectedZone = null;
			pendingDetectedZone = null;
			pendingZoneTimerSec = 0.0F;
			lastPolledZone = null;
			if (primaryChannel != null || !FADING_OUT.isEmpty()) {
				fadeOutAll();
			}
			tickChannels(dt, 0.0F);
			return;
		}

		MusicZone detected = lastPolledZone;
		if (detected == null) {
			detected = detectZone(mc);
			lastPolledZone = detected;
		}

		// Suppress vanilla Minecraft background music when in Tylko Custom mode
		if (shouldMuteVanillaMusic() && mc.getMusicManager() != null) {
			// If vanilla music is actively playing, stop it immediately
			if (mc.getMusicManager().getCurrentMusicTranslationKey() != null) {
				mc.getMusicManager().stopPlaying();
			}
		}

		// Biome/dimension change with anti-jitter hysteresis
		if (activeDetectedZone == null) {
			activeDetectedZone = detected;
			pendingDetectedZone = null;
			pendingZoneTimerSec = 0.0F;
		} else if (detected != activeDetectedZone) {
			if (pendingDetectedZone != detected) {
				pendingDetectedZone = detected;
				pendingZoneTimerSec = 0.0F;
			} else {
				pendingZoneTimerSec += dt;
				if (pendingZoneTimerSec >= ZONE_DEBOUNCE_SEC) {
					MusicZone prevEffective = primaryChannel != null ? primaryChannel.sourceZone : null;
					MusicZone nextEffective = resolveEffectiveFolder(detected);
					activeDetectedZone = detected;
					pendingDetectedZone = null;
					pendingZoneTimerSec = 0.0F;
					// Only crossfade if the effective playlist folder actually changed
					if (prevEffective != nextEffective) {
						demotePrimaryToFadeOut();
					}
				}
			}
		} else {
			pendingDetectedZone = null;
			pendingZoneTimerSec = 0.0F;
		}

		float effectiveVolume = computeEffectiveVolume(mc);
		tickChannels(dt, effectiveVolume);

		// Start next track when no primary track is active or after primary finished cleanly
		if (primaryChannel == null && isOpenAlReady()) {
			startNextTrackForZone(activeDetectedZone);
		}
	}

	private static float computeEffectiveVolume(Minecraft mc) {
		float master = mc.options != null ? mc.options.getSoundSourceVolume(SoundSource.MASTER) : 1.0F;
		return Mth.clamp(master * getVolume(), 0.0F, 1.0F);
	}

	private static void tickChannels(float dt, float masterCustomVol) {
		if (!isOpenAlReady()) {
			// Context lost or uninitialized (e.g., audio device switching) - reset handles safely
			if (primaryChannel != null) {
				primaryChannel.closeQuietlyNoAl();
				primaryChannel = null;
			}
			for (StreamChannel ch : FADING_OUT) {
				ch.closeQuietlyNoAl();
			}
			FADING_OUT.clear();
			return;
		}

		if (primaryChannel != null) {
			primaryChannel.targetFade = 1.0F;
			boolean alive = primaryChannel.update(dt, masterCustomVol);
			if (!alive) {
				primaryChannel.destroy();
				primaryChannel = null;
			}
		}

		Iterator<StreamChannel> it = FADING_OUT.iterator();
		while (it.hasNext()) {
			StreamChannel out = it.next();
			out.targetFade = 0.0F;
			boolean alive = out.update(dt, masterCustomVol);
			if (!alive || out.fadeGain <= 0.001F) {
				out.destroy();
				it.remove();
			}
		}
	}

	private static void demotePrimaryToFadeOut() {
		if (primaryChannel != null) {
			primaryChannel.targetFade = 0.0F;
			FADING_OUT.add(primaryChannel);
			primaryChannel = null;
		}
	}

	private static @Nullable MusicZone resolveEffectiveFolder(MusicZone detected) {
		if (hasPlayableTracks(detected)) {
			return detected;
		}
		if (hasPlayableTracks(MusicZone.GENERAL)) {
			return MusicZone.GENERAL;
		}
		if (detected != MusicZone.OVERWORLD && hasPlayableTracks(MusicZone.OVERWORLD)) {
			return MusicZone.OVERWORLD;
		}
		return null;
	}

	private static boolean hasPlayableTracks(MusicZone zone) {
		List<Path> list = PLAYLISTS.get(zone);
		if (list == null || list.isEmpty()) {
			return false;
		}
		for (Path p : list) {
			if (!FAILED_TRACKS.contains(p) && Files.isRegularFile(p)) {
				return true;
			}
		}
		return false;
	}

	private static void startNextTrackForZone(MusicZone targetZone) {
		MusicZone effective = resolveEffectiveFolder(targetZone);
		if (effective == null) {
			statusNotice = com.example.client.ui.MagneticI18n.tr(
				"No .ogg files in " + targetZone.folderName + "/ (or general/ / overworld/)",
				"Brak plików .ogg w folderze " + targetZone.folderName + "/ (ani general/ / overworld/)"
			);
			return;
		}
		List<Path> candidates = new ArrayList<>();
		for (Path p : PLAYLISTS.getOrDefault(effective, List.of())) {
			if (!FAILED_TRACKS.contains(p) && Files.isRegularFile(p)) {
				candidates.add(p);
			}
		}
		if (candidates.isEmpty()) {
			return;
		}
		if (candidates.size() > 1 && lastPlayedTrack != null) {
			candidates.remove(lastPlayedTrack);
		}
		Path chosen = candidates.get(RANDOM.nextInt(candidates.size()));
		StreamChannel ch = tryOpenChannel(chosen, effective);
		if (ch != null) {
			primaryChannel = ch;
			lastPlayedTrack = chosen;
			statusNotice = "";
		}
	}

	private static @Nullable StreamChannel tryOpenChannel(Path path, MusicZone sourceZone) {
		try {
			return new StreamChannel(path, sourceZone);
		} catch (Exception e) {
			FAILED_TRACKS.add(path);
			statusNotice = com.example.client.ui.MagneticI18n.tr("Error decoding .ogg: ", "Błąd dekodowania .ogg: ") + path.getFileName();
			LOGGER.warn("Nie udało się uruchomić utworu {}", path, e);
			return null;
		}
	}

	private static MusicZone detectZone(Minecraft mc) {
		if (mc.level == null || mc.player == null) {
			return MusicZone.OVERWORLD;
		}
		ResourceKey<Level> dim = mc.level.dimension();
		String dimPath = dim.identifier().getPath().toLowerCase(Locale.ROOT);
		if (dim == Level.NETHER || dimPath.contains("nether")) {
			lastDetectedDimensionName = "Nether";
			lastDetectedBiomeName = CombatAndWorldHudWidgets.resolveBiomeName(mc);
			return MusicZone.NETHER;
		}
		if (dim == Level.END || dimPath.contains("end")) {
			lastDetectedDimensionName = "The End";
			lastDetectedBiomeName = CombatAndWorldHudWidgets.resolveBiomeName(mc);
			return MusicZone.END;
		}

		lastDetectedDimensionName = "Overworld";
		BlockPos pos = mc.player.blockPosition();
		Holder<Biome> biome = mc.level.getBiome(pos);
		String biomePath = biome.unwrapKey().map(k -> k.identifier().getPath().toLowerCase(Locale.ROOT)).orElse("");
		lastDetectedBiomeName = CombatAndWorldHudWidgets.resolveBiomeName(mc);

		boolean inOcean = biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN) || biomePath.contains("ocean");
		if (biomePath.contains("cave") || biomePath.contains("deep_dark")
			|| (!inOcean && pos.getY() < 48 && !mc.level.canSeeSky(pos))) {
			return MusicZone.CAVES;
		}
		if (inOcean) {
			return MusicZone.OCEAN;
		}
		if (biomePath.contains("snow") || biomePath.contains("frozen") || biomePath.contains("ice")
			|| biomePath.contains("grove") || biomePath.contains("jagged_peaks")
			|| biome.value().getBaseTemperature() <= 0.05F) {
			return MusicZone.SNOW;
		}
		if (biome.is(BiomeTags.IS_JUNGLE) || biomePath.contains("jungle")) {
			return MusicZone.JUNGLE;
		}
		return MusicZone.OVERWORLD;
	}

	private static boolean isOpenAlReady() {
		try {
			return ALC10.alcGetCurrentContext() != 0L;
		} catch (Throwable t) {
			return false;
		}
	}

	private static final class StreamChannel {
		final Path trackPath;
		final String trackName;
		final MusicZone sourceZone;
		private final AudioFormat format;
		private final int alFormat;
		private final int chunkBytes;
		private @Nullable JOrbisAudioStream stream;
		private int sourceId;
		private boolean eof = false;
		float fadeGain = 0.0F;
		float targetFade = 1.0F;

		StreamChannel(Path trackPath, MusicZone sourceZone) throws IOException {
			this.trackPath = trackPath;
			this.trackName = trackPath.getFileName().toString();
			this.sourceZone = sourceZone;

			BufferedInputStream in = new BufferedInputStream(Files.newInputStream(trackPath), 32768);
			try {
				this.stream = new JOrbisAudioStream(in);
			} catch (Throwable t) {
				try {
					in.close();
				} catch (IOException ignored) {
				}
				if (t instanceof IOException io) {
					throw io;
				}
				throw new IOException("Invalid OGG Vorbis stream", t);
			}

			this.format = this.stream.getFormat();
			this.alFormat = toOpenAlFormat(this.format);
			int rawBytes = (int) (BUFFER_CHUNK_SEC * (this.format.getSampleSizeInBits() / 8.0F)
				* this.format.getChannels() * this.format.getSampleRate());
			this.chunkBytes = Math.max(4096, rawBytes & ~3);

			int[] sid = new int[1];
			AL10.alGenSources(sid);
			if (checkAlError("CustomMusic alGenSources") || sid[0] == 0) {
				closeStreamQuietly();
				throw new IOException("Failed to allocate OpenAL source");
			}
			this.sourceId = sid[0];
			AL10.alSourcei(this.sourceId, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
			AL10.alSource3f(this.sourceId, AL10.AL_POSITION, 0.0F, 0.0F, 0.0F);
			AL10.alSourcef(this.sourceId, AL10.AL_ROLLOFF_FACTOR, 0.0F);
			AL10.alSourcei(this.sourceId, AL10.AL_LOOPING, AL10.AL_FALSE);
			AL10.alSourcef(this.sourceId, AL10.AL_GAIN, 0.0F);

			pumpBuffers(TARGET_QUEUED_BUFFERS);
			AL10.alSourcePlay(this.sourceId);
		}

		boolean update(float dt, float masterCustomVol) {
			if (this.sourceId == 0 || !AL10.alIsSource(this.sourceId)) {
				return false;
			}

			// Step gain fade smoothly using wall-clock deltaTime (monitor Hz synchronized)
			float step = dt / CROSSFADE_DURATION_SEC;
			if (this.fadeGain < this.targetFade) {
				this.fadeGain = Math.min(this.targetFade, this.fadeGain + step);
			} else if (this.fadeGain > this.targetFade) {
				this.fadeGain = Math.max(this.targetFade, this.fadeGain - step);
			}
			float shaped = this.fadeGain * this.fadeGain * (3.0F - 2.0F * this.fadeGain);
			AL10.alSourcef(this.sourceId, AL10.AL_GAIN, Mth.clamp(shaped * masterCustomVol, 0.0F, 1.0F));

			int processed = AL10.alGetSourcei(this.sourceId, AL10.AL_BUFFERS_PROCESSED);
			if (processed > 0) {
				int[] done = new int[processed];
				AL10.alSourceUnqueueBuffers(this.sourceId, done);
				AL10.alDeleteBuffers(done);
				pumpBuffers(processed);
			}

			int queued = AL10.alGetSourcei(this.sourceId, AL10.AL_BUFFERS_QUEUED);
			int state = AL10.alGetSourcei(this.sourceId, AL10.AL_SOURCE_STATE);
			if (!this.eof && queued > 0 && state == AL10.AL_STOPPED) {
				// Recover cleanly from rare OpenAL buffer underrun on hitch frames
				AL10.alSourcePlay(this.sourceId);
				state = AL10.alGetSourcei(this.sourceId, AL10.AL_SOURCE_STATE);
			}
			return !(this.eof && queued == 0 && state != AL10.AL_PLAYING);
		}

		private void pumpBuffers(int count) {
			if (this.eof || this.stream == null || count <= 0) {
				return;
			}
			for (int i = 0; i < count; i++) {
				try {
					ByteBuffer pcm = this.stream.read(this.chunkBytes);
					if (pcm == null || !pcm.hasRemaining()) {
						this.eof = true;
						closeStreamQuietly();
						return;
					}
					OptionalInt alBuf = new SoundBuffer(pcm, this.format).releaseAlBuffer();
					if (alBuf.isPresent()) {
						AL10.alSourceQueueBuffers(this.sourceId, new int[]{alBuf.getAsInt()});
					}
				} catch (IOException e) {
					LOGGER.warn("Błąd odczytu strumienia OGG {}", this.trackName, e);
					this.eof = true;
					closeStreamQuietly();
					return;
				}
			}
		}

		private void closeStreamQuietly() {
			if (this.stream != null) {
				try {
					this.stream.close();
				} catch (IOException ignored) {
				}
				this.stream = null;
			}
		}

		void destroy() {
			closeStreamQuietly();
			if (this.sourceId != 0) {
				if (AL10.alIsSource(this.sourceId)) {
					AL10.alSourceStop(this.sourceId);
					int queued = AL10.alGetSourcei(this.sourceId, AL10.AL_BUFFERS_QUEUED);
					if (queued > 0) {
						int[] bufs = new int[queued];
						AL10.alSourceUnqueueBuffers(this.sourceId, bufs);
						AL10.alDeleteBuffers(bufs);
					}
					AL10.alDeleteSources(new int[]{this.sourceId});
				}
				this.sourceId = 0;
			}
		}

		void closeQuietlyNoAl() {
			closeStreamQuietly();
			this.sourceId = 0;
		}
	}

	private static int toOpenAlFormat(AudioFormat format) {
		int channels = format.getChannels();
		int sampleSize = format.getSampleSizeInBits();
		if (channels == 1) {
			if (sampleSize == 8) return AL10.AL_FORMAT_MONO8;
			if (sampleSize == 16) return AL10.AL_FORMAT_MONO16;
		} else if (channels == 2) {
			if (sampleSize == 8) return AL10.AL_FORMAT_STEREO8;
			if (sampleSize == 16) return AL10.AL_FORMAT_STEREO16;
		}
		throw new IllegalArgumentException("Unsupported OpenAL audio format: " + format);
	}

	private static boolean checkAlError(String op) {
		int err = AL10.alGetError();
		if (err != AL10.AL_NO_ERROR) {
			LOGGER.warn("OpenAL error in {}: {}", op, err);
			return true;
		}
		return false;
	}
}
