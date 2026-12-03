package com.example.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads and updates ~/.magnetic-client/accounts.json for instant in-game account switching.
 */
public final class AccountManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticAccounts");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
	private static final Path ACCOUNTS_FILE = Path.of(System.getProperty("user.home"), ".magnetic-client", "accounts.json");
	private static final Type LIST_TYPE = new TypeToken<List<StoredAccount>>() {}.getType();

	private AccountManager() {
	}

	public static synchronized List<StoredAccount> loadAccounts() {
		try {
			if (!Files.exists(ACCOUNTS_FILE)) {
				return new ArrayList<>();
			}
			String raw = Files.readString(ACCOUNTS_FILE, StandardCharsets.UTF_8);
			if (raw == null || raw.isBlank()) {
				return new ArrayList<>();
			}
			List<StoredAccount> parsed = GSON.fromJson(raw, LIST_TYPE);
			return parsed != null ? parsed : new ArrayList<>();
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie odczytac accounts.json: {}", e.getMessage());
			return new ArrayList<>();
		}
	}

	public static synchronized StoredAccount switchActiveAccount(String accountId) {
		List<StoredAccount> accounts = loadAccounts();
		StoredAccount target = null;
		for (StoredAccount acc : accounts) {
			boolean match = acc.id != null && acc.id.equals(accountId);
			acc.active = match;
			if (match) {
				target = acc;
			}
		}
		if (target == null) {
			return null;
		}

		try {
			Path dir = ACCOUNTS_FILE.getParent();
			Files.createDirectories(dir);
			Path tmp = dir.resolve("accounts.json.tmp");
			Files.writeString(tmp, GSON.toJson(accounts), StandardCharsets.UTF_8);
			try {
				Files.move(tmp, ACCOUNTS_FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException ex) {
				Files.move(tmp, ACCOUNTS_FILE, StandardCopyOption.REPLACE_EXISTING);
			}
			LauncherBridge.updateActiveAccount(target.username, target.uuid, target.account_type, target.skin_url);
		} catch (Exception e) {
			LOGGER.warn("Nie udalo sie zapisac accounts.json: {}", e.getMessage());
		}
		return target;
	}

	public static final class StoredAccount {
		public String id;
		public String username;
		public String uuid;
		public String account_type = "offline";
		public String access_token;
		public String refresh_token;
		public String skin_url;
		public boolean slim;
		public boolean active;
	}
}
