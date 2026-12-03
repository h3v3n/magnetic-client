package com.example.client.system;

import net.minecraft.client.Minecraft;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.Musics;

/**
 * Controls built-in client background menu music for the bottom dock "Muzyka w tle klienta" button.
 */
public final class ClientMusicPlayer {
	public enum Track {
		OFF("Off", "Wyłączona", null),
		MENU("Menu Ambient", "Menu Ambient", Musics.MENU),
		CREATIVE("Calm Piano", "Calm Piano", Musics.CREATIVE),
		END("Void Ambient", "Void Ambient", Musics.END);

		public final String enLabel;
		public final String plLabel;
		public final Music music;

		Track(String enLabel, String plLabel, Music music) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
			this.music = music;
		}

		public String label() {
			return com.example.client.ui.MagneticI18n.tr(this.enLabel, this.plLabel);
		}
	}

	private static Track currentTrack = Track.MENU;

	private ClientMusicPlayer() {
	}

	public static Track getCurrentTrack() {
		return currentTrack;
	}

	public static boolean isEnabled() {
		return currentTrack != Track.OFF;
	}

	public static Music getActiveMusic() {
		return currentTrack.music;
	}

	public static String getDockLabel() {
		return currentTrack == Track.OFF
			? com.example.client.ui.MagneticI18n.tr("Music: Off", "Muzyka: Wył.")
			: com.example.client.ui.MagneticI18n.tr("Music: ", "Muzyka: ") + currentTrack.label();
	}

	public static void togglePlayMute() {
		if (currentTrack == Track.OFF) {
			setTrack(Track.MENU);
		} else {
			setTrack(Track.OFF);
		}
	}

	public static void cycleTrack() {
		Track[] vals = Track.values();
		setTrack(vals[(currentTrack.ordinal() + 1) % vals.length]);
	}

	public static void setTrack(Track track) {
		currentTrack = track == null ? Track.OFF : track;
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.getMusicManager() == null) {
			return;
		}
		mc.getMusicManager().stopPlaying();
		if (currentTrack.music != null) {
			mc.getMusicManager().startPlaying(currentTrack.music);
		}
	}
}
