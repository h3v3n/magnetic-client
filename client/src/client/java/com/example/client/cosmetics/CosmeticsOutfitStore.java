package com.example.client.cosmetics;

import com.example.bridge.LauncherBridge;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Persists user cosmetic loadouts ("Zapisy kosmetyków") in ~/.magnetic-client/cosmetics/outfits.json.
 */
public final class CosmeticsOutfitStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticOutfits");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path OUTFITS_FILE = Path.of(
		System.getProperty("user.home"), ".magnetic-client", "cosmetics", "outfits.json"
	);
	private static final Type LIST_TYPE = new TypeToken<List<OutfitPreset>>() {}.getType();

	public static final class OutfitPreset {
		public String id;
		public String name;
		public String cape;
		public String wings;
		public String hat;
		public String aura;
		public long createdAt;

		public OutfitPreset() {
		}

		public OutfitPreset(String id, String name, String cape, String wings, String hat, String aura, long createdAt) {
			this.id = id;
			this.name = name;
			this.cape = cape;
			this.wings = wings;
			this.hat = hat;
			this.aura = aura;
			this.createdAt = createdAt;
		}
	}

	private CosmeticsOutfitStore() {
	}

	public static synchronized List<OutfitPreset> load() {
		try {
			if (Files.exists(OUTFITS_FILE)) {
				String raw = Files.readString(OUTFITS_FILE, StandardCharsets.UTF_8);
				if (raw != null && !raw.isBlank()) {
					List<OutfitPreset> list = GSON.fromJson(raw, LIST_TYPE);
					if (list != null) {
						return list;
					}
				}
			}
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie wczytac outfits.json: {}", e.getMessage());
		}
		List<OutfitPreset> defaults = new ArrayList<>();
		defaults.add(new OutfitPreset("preset-nebula", "Magnetic Signature", "magnetic-nebula", "dragon-violet", "neon-halo", "violet-pulse", System.currentTimeMillis()));
		defaults.add(new OutfitPreset("preset-frost", "Angel Cyan", "cyber-pulse", "angel-cyan", "magnetic-crown", "frost-orbit", System.currentTimeMillis()));
		save(defaults);
		return defaults;
	}

	public static synchronized void save(List<OutfitPreset> presets) {
		try {
			Files.createDirectories(OUTFITS_FILE.getParent());
			Files.writeString(OUTFITS_FILE, GSON.toJson(presets), StandardCharsets.UTF_8);
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie zapisac outfits.json: {}", e.getMessage());
		}
	}

	public static synchronized OutfitPreset saveCurrentAs(String name) {
		LauncherBridge.Cosmetics cur = LauncherBridge.load().cosmetics;
		List<OutfitPreset> list = load();
		String cleanName = (name == null || name.isBlank()) ? "Zestaw #" + (list.size() + 1) : name.trim();
		OutfitPreset preset = new OutfitPreset(
			"outfit-" + UUID.randomUUID().toString().substring(0, 8),
			cleanName,
			cur.cape,
			cur.wings,
			cur.hat,
			cur.aura,
			System.currentTimeMillis()
		);
		list.add(0, preset);
		save(list);
		return preset;
	}

	public static synchronized void delete(String id) {
		List<OutfitPreset> list = load();
		list.removeIf(p -> p.id != null && p.id.equals(id));
		save(list);
	}
}
