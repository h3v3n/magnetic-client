package com.example.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Shared social state (~/.magnetic-client/social.json) synchronized live between
 * Magnetic Launcher and Magnetic Reworked (friends, codes, groups, DMs, invites).
 */
public final class SocialManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticSocial");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
	private static final Path SOCIAL_FILE = Path.of(System.getProperty("user.home"), ".magnetic-client", "social.json");

	private static SocialData cached = new SocialData();
	private static long lastMtime = -1L;

	private SocialManager() {
	}

	public static synchronized SocialData load() {
		try {
			if (!Files.exists(SOCIAL_FILE)) {
				cached.ensureDefaults();
				return cached.copy();
			}
			long mtime = Files.getLastModifiedTime(SOCIAL_FILE).toMillis();
			String raw = Files.readString(SOCIAL_FILE, StandardCharsets.UTF_8);
			if (raw != null && !raw.isBlank()) {
				SocialData parsed = GSON.fromJson(raw, SocialData.class);
				if (parsed != null) {
					parsed.ensureDefaults();
					cached = parsed;
					lastMtime = mtime;
				}
			}
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie odczytac social.json: {}", e.getMessage());
		}
		return cached.copy();
	}

	public static synchronized boolean reloadIfChanged() {
		try {
			if (!Files.exists(SOCIAL_FILE)) {
				return false;
			}
			long mtime = Files.getLastModifiedTime(SOCIAL_FILE).toMillis();
			if (mtime != lastMtime) {
				load();
				return true;
			}
		} catch (IOException ignored) {
		}
		return false;
	}

	public static synchronized SocialData getCached() {
		return cached.copy();
	}

	public static synchronized void save(SocialData data) {
		if (data == null) {
			return;
		}
		data.ensureDefaults();
		try {
			Path dir = SOCIAL_FILE.getParent();
			Files.createDirectories(dir);
			Path tmp = dir.resolve("social.json.tmp");
			Files.writeString(tmp, GSON.toJson(data), StandardCharsets.UTF_8);
			try {
				Files.move(tmp, SOCIAL_FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException ex) {
				Files.move(tmp, SOCIAL_FILE, StandardCopyOption.REPLACE_EXISTING);
			}
			cached = data.copy();
			lastMtime = Files.getLastModifiedTime(SOCIAL_FILE).toMillis();
			LauncherBridge.bumpSocialRevision();
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie zapisac social.json: {}", e.getMessage());
		}
	}

	public static synchronized SocialEntry addFriendOrGroup(String name, String kind, String friendCode, String note) {
		SocialData data = load();
		boolean isGroup = "group".equalsIgnoreCase(kind);
		String cleanName = name != null ? name.trim() : "";
		String cleanCode = friendCode != null ? friendCode.trim().toUpperCase() : "";
		if (!cleanCode.isEmpty() && !cleanCode.startsWith("#MAG-") && !cleanCode.startsWith("#GRP-")) {
			cleanCode = "#MAG-" + cleanCode;
		}
		if (cleanName.isEmpty() && cleanCode.isEmpty()) {
			return null;
		}

		SocialEntry entry = new SocialEntry();
		entry.id = (isGroup ? "group-" : "friend-") + UUID.randomUUID();
		entry.kind = isGroup ? "group" : "friend";
		entry.name = cleanName.isEmpty() ? ("Player " + cleanCode) : cleanName;
		entry.friend_code = !cleanCode.isEmpty()
			? cleanCode
			: (isGroup ? "#GRP-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase()
				: LauncherBridge.computeFriendCode(entry.name, entry.name));
		entry.status = isGroup ? "Online • Magnetic" : "Online • In Game";
		entry.note = note != null ? note.trim() : "";
		entry.online = true;

		data.entries.add(entry);
		save(data);
		return entry;
	}

	public static synchronized void sendMessage(String targetId, String sender, String text, boolean isInvite) {
		if (targetId == null || targetId.isBlank() || text == null || text.isBlank()) {
			return;
		}
		SocialData data = load();
		SocialMessage msg = new SocialMessage();
		msg.id = "msg-" + UUID.randomUUID();
		msg.target_id = targetId;
		msg.sender = sender != null && !sender.isBlank() ? sender : "Player";
		msg.text = text.trim();
		msg.timestamp = System.currentTimeMillis() / 1000L;
		msg.is_invite = isInvite;
		data.messages.add(msg);
		if (data.messages.size() > 200) {
			data.messages = new ArrayList<>(data.messages.subList(data.messages.size() - 200, data.messages.size()));
		}
		save(data);
	}

	public static final class SocialData {
		public String my_friend_code = "";
		public List<SocialEntry> entries = new ArrayList<>();
		public List<SocialMessage> messages = new ArrayList<>();

		public void ensureDefaults() {
			if (this.entries == null) this.entries = new ArrayList<>();
			if (this.messages == null) this.messages = new ArrayList<>();
			if (this.my_friend_code == null) this.my_friend_code = "";
		}

		public SocialData copy() {
			SocialData d = new SocialData();
			d.my_friend_code = this.my_friend_code;
			for (SocialEntry e : this.entries) d.entries.add(e.copy());
			for (SocialMessage m : this.messages) d.messages.add(m.copy());
			return d;
		}
	}

	public static final class SocialEntry {
		public String id = "";
		public String name = "";
		public String kind = "friend";
		public String status = "Offline";
		public String note = "";
		public String friend_code = "";
		public boolean online = false;

		public SocialEntry copy() {
			SocialEntry e = new SocialEntry();
			e.id = this.id;
			e.name = this.name;
			e.kind = this.kind;
			e.status = this.status;
			e.note = this.note;
			e.friend_code = this.friend_code;
			e.online = this.online;
			return e;
		}
	}

	public static final class SocialMessage {
		public String id = "";
		public String target_id = "";
		public String sender = "";
		public String text = "";
		public long timestamp = 0L;
		public boolean is_invite = false;

		public SocialMessage copy() {
			SocialMessage m = new SocialMessage();
			m.id = this.id;
			m.target_id = this.target_id;
			m.sender = this.sender;
			m.text = this.text;
			m.timestamp = this.timestamp;
			m.is_invite = this.is_invite;
			return m;
		}
	}
}
