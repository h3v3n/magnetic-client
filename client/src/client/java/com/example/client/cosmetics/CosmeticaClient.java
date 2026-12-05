package com.example.client.cosmetics;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Asynchronous Cosmetica API client (https://api.cosmetica.cc) with local disk caching
 * under ~/.magnetic-client/cosmetics/cache/ and user library ~/.magnetic-client/cosmetics/library.json.
 * Zero fictional/hardcoded items: all cosmetics are fetched from Cosmetica's live API.
 */
public final class CosmeticaClient {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticCosmetica");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public static final Path COSMETICS_DIR = Path.of(System.getProperty("user.home"), ".magnetic-client", "cosmetics");
	public static final Path LIBRARY_FILE = COSMETICS_DIR.resolve("library.json");
	public static final Path CACHE_DIR = COSMETICS_DIR.resolve("cache");
	public static final Path TEXTURES_DIR = CACHE_DIR.resolve("textures");
	public static final Path MODELS_DIR = CACHE_DIR.resolve("models");
	public static final Path USERS_DIR = CACHE_DIR.resolve("users");

	private static final long USER_CACHE_TTL_MS = 15L * 60L * 1000L;

	private static final Semaphore HTTP_SEMAPHORE = new Semaphore(4);

	private static final ExecutorService IO_POOL = Executors.newFixedThreadPool(4, r -> {
		Thread t = new Thread(r, "Magnetic-Cosmetica-IO");
		t.setDaemon(true);
		return t;
	});

	private static final HttpClient HTTP = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(8))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.executor(IO_POOL)
		.build();

	public static final class CosmeticaItem {
		public String id;
		public String category; // "cape", "wings", "hat", "shoulder"
		public String name;
		public String description;
		public String textureUrl;
		public String thumbnailUrl;
		public String modelUrl;
		public String attachment;
		public int frames = 1;
		public int ticksPerFrame = 5;
		public double[] offset = new double[]{0, 0, 0};

		public CosmeticaItem() {
		}

		public CosmeticaItem(String id, String category, String name, String description,
							 String textureUrl, String thumbnailUrl, String modelUrl,
							 String attachment, int frames, int ticksPerFrame, double[] offset) {
			this.id = id;
			this.category = category;
			this.name = name;
			this.description = description;
			this.textureUrl = textureUrl;
			this.thumbnailUrl = thumbnailUrl;
			this.modelUrl = modelUrl;
			this.attachment = attachment;
			this.frames = Math.max(1, frames);
			this.ticksPerFrame = Math.max(1, ticksPerFrame);
			this.offset = offset != null ? offset : new double[]{0, 0, 0};
		}
	}

	public static final class CosmeticaUserLoadout {
		public String uuid;
		public String username;
		public @Nullable CosmeticaItem cape;
		public List<CosmeticaItem> accessories = new ArrayList<>();
		public long fetchedAtMs;
	}

	private static final Map<String, CosmeticaItem> CATALOG_MAP = new ConcurrentHashMap<>();
	private static final Map<String, CosmeticaItem> LIBRARY_MAP = new ConcurrentHashMap<>();
	private static final Map<String, CosmeticaUserLoadout> USER_CACHE = new ConcurrentHashMap<>();
	private static final Map<String, CompletableFuture<CosmeticaUserLoadout>> INFLIGHT_USERS = new ConcurrentHashMap<>();
	private static final Map<String, List<Identifier>> TEXTURE_FRAMES = new ConcurrentHashMap<>();
	private static final Map<String, Boolean> TEXTURE_LOADING = new ConcurrentHashMap<>();
	private static final Map<String, BlockbenchModelParser.ParsedModel> MODEL_CACHE = new ConcurrentHashMap<>();
	private static final Map<String, Boolean> MODEL_LOADING = new ConcurrentHashMap<>();
	private static volatile boolean initialized = false;

	private CosmeticaClient() {
	}

	public static void init() {
		if (initialized) {
			return;
		}
		initialized = true;
		CompletableFuture.runAsync(() -> {
			ensureDirectories();
			loadLibraryFromDisk();
			if (LIBRARY_MAP.isEmpty()) {
				seedInitialLibraryFromApi();
			}
		}, IO_POOL);
	}

	private static void ensureDirectories() {
		try {
			Files.createDirectories(COSMETICS_DIR);
			Files.createDirectories(TEXTURES_DIR);
			Files.createDirectories(MODELS_DIR);
			Files.createDirectories(USERS_DIR);
		} catch (Exception e) {
			LOGGER.warn("Failed to create Cosmetica cache dirs", e);
		}
	}

	private static void seedInitialLibraryFromApi() {
		try {
			// Fetch real popular items from Cosmetica API across categories
			searchCosmeticsSync("", "cape", 1, 20).forEach(CosmeticaClient::addToLibrary);
			searchCosmeticsSync("", "hat", 1, 20).forEach(CosmeticaClient::addToLibrary);
			searchCosmeticsSync("", "wings", 1, 20).forEach(CosmeticaClient::addToLibrary);
			// Also import real Cosmetica creator profiles into initial library
			String[] seedUuids = {
				"8ea1da2f-0efa-4044-9e6f-4a3bf4e8a9a5", // Valoeghese
				"0efa4ba7-d7f1-48a1-9a7c-7917ee2166e5", // MrVertical
				"1224e6d9-f15a-47c9-ab7b-ef0d841f1af7", // AkazukiSakuya
				"484c305b-c4a4-4998-a580-cd7a1638d097"  // 1m35s
			};
			for (String uuid : seedUuids) {
				CosmeticaUserLoadout loadout = fetchUserLoadoutSync(uuid);
				if (loadout != null) {
					if (loadout.cape != null) addToLibrary(loadout.cape);
					loadout.accessories.forEach(CosmeticaClient::addToLibrary);
				}
			}
			saveLibraryToDisk();
		} catch (Exception e) {
			LOGGER.debug("Initial Cosmetica API seed failed: {}", e.getMessage());
		}
	}

	private static void addToLibrary(CosmeticaItem item) {
		if (item != null && item.id != null && !item.id.isBlank()) {
			CATALOG_MAP.put(item.id, item);
			LIBRARY_MAP.put(item.id, item);
		}
	}

	private static void loadLibraryFromDisk() {
		try {
			if (Files.isRegularFile(LIBRARY_FILE)) {
				String raw = Files.readString(LIBRARY_FILE, StandardCharsets.UTF_8);
				Type listType = new TypeToken<List<CosmeticaItem>>() {}.getType();
				List<CosmeticaItem> items = GSON.fromJson(raw, listType);
				if (items != null) {
					for (CosmeticaItem item : items) {
						if (item != null && item.id != null && !item.id.isBlank()) {
							CATALOG_MAP.put(item.id, item);
							LIBRARY_MAP.put(item.id, item);
						}
					}
				}
			}
		} catch (Exception e) {
			LOGGER.warn("Failed to load Cosmetica library.json", e);
		}
	}

	private static synchronized void saveLibraryToDisk() {
		try {
			ensureDirectories();
			List<CosmeticaItem> list = new ArrayList<>(LIBRARY_MAP.values());
			Files.writeString(LIBRARY_FILE, GSON.toJson(list), StandardCharsets.UTF_8);
		} catch (Exception e) {
			LOGGER.warn("Failed to save Cosmetica library.json", e);
		}
	}

	public static List<CosmeticaItem> getLibraryByCategory(String category) {
		if (!initialized) {
			init();
		}
		List<CosmeticaItem> out = new ArrayList<>();
		for (CosmeticaItem item : LIBRARY_MAP.values()) {
			if (category == null || category.equalsIgnoreCase(item.category)) {
				out.add(item);
			}
		}
		return out;
	}

	public static @Nullable CosmeticaItem getItem(String id) {
		if (id == null || id.isBlank()) {
			return null;
		}
		return CATALOG_MAP.get(id);
	}

	public static void registerCatalogItem(@Nullable CosmeticaItem item) {
		if (item != null && item.id != null && !item.id.isBlank()) {
			CATALOG_MAP.put(item.id, item);
		}
	}

	public static void equipAndPersistItem(@Nullable CosmeticaItem item) {
		if (item == null || item.id == null || item.id.isBlank()) {
			return;
		}
		addToLibrary(item);
		preloadItemAssets(item);
		CompletableFuture.runAsync(CosmeticaClient::saveLibraryToDisk, IO_POOL);
	}

	/**
	 * Queries POST https://api.cosmetica.cc/search/cosmetics asynchronously with pagination.
	 */
	public static CompletableFuture<List<CosmeticaItem>> searchCosmeticsAsync(String query, String category, int page, int pageSize) {
		return CompletableFuture.supplyAsync(() -> searchCosmeticsSync(query, category, page, pageSize), IO_POOL);
	}

	private static List<CosmeticaItem> searchCosmeticsSync(String query, String category, int page, int pageSize) {
		List<CosmeticaItem> out = new ArrayList<>();
		try {
			JsonObject body = new JsonObject();
			body.addProperty("query", query == null ? "" : query.trim());
			body.addProperty("page", Math.max(1, page));
			body.addProperty("pageSize", Math.max(1, Math.min(50, pageSize)));
			body.addProperty("sortBy", "most-popular");
			JsonArray atts = new JsonArray();
			switch (category == null ? "" : category.toLowerCase()) {
				case "cape" -> atts.add("cloak");
				case "hat" -> atts.add("head");
				case "wings" -> atts.add("body");
				case "shoulder" -> {
					atts.add("body");
					atts.add("arm");
					atts.add("leg");
				}
				default -> {}
			}
			if (!atts.isEmpty()) {
				body.add("attachments", atts);
			}

			HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.cosmetica.cc/search/cosmetics"))
				.timeout(Duration.ofSeconds(12))
				.header("User-Agent", "MagneticClient/26.3")
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body), StandardCharsets.UTF_8))
				.build();
			String resBody = sendWithRetry(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (resBody == null || resBody.isBlank()) {
				return out;
			}

			JsonObject root = JsonParser.parseString(resBody).getAsJsonObject();
			if (!root.has("results") || !root.get("results").isJsonArray()) {
				return out;
			}
			for (JsonElement el : root.getAsJsonArray("results")) {
				if (!el.isJsonObject()) continue;
				JsonObject entry = el.getAsJsonObject();
				String entryType = getStr(entry, "type");
				if ("animated_texture_cosmetic".equals(entryType) && entry.has("animatedTextureCosmetic") && entry.get("animatedTextureCosmetic").isJsonObject()) {
					CosmeticaItem item = parseCapeObject(entry.getAsJsonObject("animatedTextureCosmetic"));
					if (item != null) {
						CATALOG_MAP.put(item.id, item);
						out.add(item);
					}
				} else if ("accessory".equals(entryType) && entry.has("accessory") && entry.get("accessory").isJsonObject()) {
					CosmeticaItem item = parseAccessoryObject(entry.getAsJsonObject("accessory"), null, category);
					if (item != null) {
						CATALOG_MAP.put(item.id, item);
						out.add(item);
					}
				}
			}
		} catch (Exception e) {
			LOGGER.debug("Cosmetica search failed: {}", e.getMessage());
		}
		return out;
	}

	/**
	 * Non-blocking lookup for multiplayer players.
	 */
	public static @Nullable CosmeticaUserLoadout getCachedUserLoadout(UUID uuid, @Nullable String username) {
		if (uuid == null) {
			return null;
		}
		String key = uuid.toString().toLowerCase();
		CosmeticaUserLoadout cached = USER_CACHE.get(key);
		if (cached != null) {
			return cached;
		}
		fetchUserLoadoutAsync(key);
		return null;
	}

	public static CompletableFuture<CosmeticaUserLoadout> fetchUserLoadoutAsync(String usernameOrUuid) {
		if (usernameOrUuid == null || usernameOrUuid.isBlank()) {
			return CompletableFuture.completedFuture(null);
		}
		String trimmed = usernameOrUuid.trim();
		return INFLIGHT_USERS.computeIfAbsent(trimmed.toLowerCase(), k ->
			CompletableFuture.supplyAsync(() -> {
				try {
					CosmeticaUserLoadout loadout = fetchUserLoadoutSync(trimmed);
					if (loadout != null) {
						if (loadout.cape != null) {
							addToLibrary(loadout.cape);
							preloadItemAssets(loadout.cape);
						}
						for (CosmeticaItem acc : loadout.accessories) {
							addToLibrary(acc);
							preloadItemAssets(acc);
						}
						saveLibraryToDisk();
					}
					return loadout;
				} finally {
					INFLIGHT_USERS.remove(trimmed.toLowerCase());
				}
			}, IO_POOL)
		);
	}

	private static @Nullable CosmeticaUserLoadout fetchUserLoadoutSync(String usernameOrUuid) {
		try {
			ensureDirectories();
			String uuid = resolveUuid(usernameOrUuid);
			if (uuid == null || uuid.isBlank()) {
				return null;
			}
			Path userCacheFile = USERS_DIR.resolve(uuid + ".json");
			String rawJson = null;
			if (Files.isRegularFile(userCacheFile)) {
				long age = System.currentTimeMillis() - Files.getLastModifiedTime(userCacheFile).toMillis();
				if (age < USER_CACHE_TTL_MS) {
					rawJson = Files.readString(userCacheFile, StandardCharsets.UTF_8);
				}
			}
			if (rawJson == null) {
				rawJson = httpGetString("https://api.cosmetica.cc/users/" + URLEncoder.encode(uuid, StandardCharsets.UTF_8));
				if (rawJson != null && !rawJson.contains("\"statusCode\":404")) {
					Files.writeString(userCacheFile, rawJson, StandardCharsets.UTF_8);
				}
			}
			if (rawJson == null || rawJson.isBlank() || rawJson.contains("\"statusCode\":404")) {
				return null;
			}
			CosmeticaUserLoadout loadout = parseUserLoadout(uuid, rawJson);
			if (loadout != null) {
				USER_CACHE.put(uuid.toLowerCase(), loadout);
			}
			return loadout;
		} catch (Exception e) {
			LOGGER.debug("Cosmetica lookup failed for {}: {}", usernameOrUuid, e.getMessage());
			return null;
		}
	}

	private static void preloadItemAssets(CosmeticaItem item) {
		if (item == null) return;
		if (item.textureUrl != null && !item.textureUrl.isBlank()) {
			boolean isCape = "cape".equalsIgnoreCase(item.category);
			getTextureFrame(item.id, item.textureUrl, item.frames, item.ticksPerFrame, 0, isCape);
		}
		if (item.modelUrl != null && !item.modelUrl.isBlank()) {
			getParsedModel(item.id, item.modelUrl, item.category);
		}
	}

	public static @Nullable Identifier getTextureFrame(String id, @Nullable String textureUrl, int frames, int ticksPerFrame, int tickCount) {
		return getTextureFrame(id, textureUrl, frames, ticksPerFrame, tickCount, false);
	}

	public static @Nullable Identifier getTextureFrame(String id, @Nullable String textureUrl, int frames, int ticksPerFrame, int tickCount, boolean isCape) {
		if (id == null || id.isBlank() || textureUrl == null || textureUrl.isBlank()) {
			return null;
		}
		List<Identifier> list = TEXTURE_FRAMES.get(id);
		if (list != null && !list.isEmpty()) {
			int stepTicks = Math.max(2, ticksPerFrame);
			int idx = list.size() == 1 ? 0 : Math.floorMod(tickCount / stepTicks, list.size());
			return list.get(idx);
		}
		if (TEXTURE_LOADING.putIfAbsent(id, Boolean.TRUE) == null) {
			CompletableFuture.runAsync(() -> loadTextureAsync(id, textureUrl, Math.max(1, frames), isCape), IO_POOL);
		}
		return null;
	}

	public static BlockbenchModelParser.@Nullable ParsedModel getParsedModel(String id, @Nullable String modelUrl, String slotType) {
		if (id == null || id.isBlank() || modelUrl == null || modelUrl.isBlank()) {
			return null;
		}
		String cacheKey = id + "::" + (slotType == null ? "body" : slotType);
		BlockbenchModelParser.ParsedModel cached = MODEL_CACHE.get(cacheKey);
		if (cached != null) {
			return cached;
		}
		if (MODEL_LOADING.putIfAbsent(cacheKey, Boolean.TRUE) == null) {
			CompletableFuture.runAsync(() -> loadModelAsync(cacheKey, modelUrl, slotType), IO_POOL);
		}
		return null;
	}

	private static void loadModelAsync(String cacheKey, String modelUrl, String slotType) {
		try {
			ensureDirectories();
			String baseId = cacheKey.contains("::") ? cacheKey.substring(0, cacheKey.indexOf("::")) : cacheKey;
			String safeId = sanitizeId(baseId);
			Path modelFile = MODELS_DIR.resolve(safeId + ".json");
			String json = Files.isRegularFile(modelFile)
				? Files.readString(modelFile, StandardCharsets.UTF_8)
				: httpGetString(modelUrl);
			if (json != null && !json.isBlank()) {
				if (!Files.isRegularFile(modelFile)) {
					Files.writeString(modelFile, json, StandardCharsets.UTF_8);
				}
				BlockbenchModelParser.ParsedModel model = BlockbenchModelParser.parseModel(json, slotType);
				if (model != null) {
					MODEL_CACHE.put(cacheKey, model);
				} else {
					LOGGER.warn("Cosmetica model {} ({}) failed to parse (null ParsedModel)", cacheKey, modelUrl);
				}
			} else {
				LOGGER.warn("Cosmetica model {} ({}) returned empty JSON", cacheKey, modelUrl);
			}
		} catch (Exception e) {
			LOGGER.warn("Failed to load Cosmetica model {} ({}): {}", cacheKey, modelUrl, e.getMessage());
		} finally {
			if (!MODEL_CACHE.containsKey(cacheKey)) {
				MODEL_LOADING.remove(cacheKey);
			}
		}
	}

	private static void loadTextureAsync(String id, String textureUrl, int frames, boolean isCape) {
		try {
			ensureDirectories();
			String safeId = sanitizeId(id);
			Path texFile = TEXTURES_DIR.resolve(safeId + ".png");
			byte[] pngBytes = null;
			if (Files.isRegularFile(texFile)) {
				pngBytes = Files.readAllBytes(texFile);
			} else if (textureUrl.startsWith("data:image/png;base64,")) {
				pngBytes = Base64.getDecoder().decode(textureUrl.substring("data:image/png;base64,".length()));
				Files.write(texFile, pngBytes);
			} else {
				pngBytes = httpGetBytes(textureUrl);
				if (pngBytes != null && pngBytes.length > 8) {
					Files.write(texFile, pngBytes);
				}
			}
			if (pngBytes == null || pngBytes.length <= 8) {
				TEXTURE_LOADING.remove(id);
				return;
			}
			byte[] finalBytes = pngBytes;
			Minecraft mc = Minecraft.getInstance();
			if (mc == null) {
				TEXTURE_LOADING.remove(id);
				return;
			}
			mc.execute(() -> {
				try (InputStream in = new ByteArrayInputStream(finalBytes)) {
					NativeImage sheet = NativeImage.read(in);
					int sheetW = sheet.getWidth();
					int sheetH = sheet.getHeight();
					int frameCount = Math.max(1, frames);
					if (isCape && frameCount == 1 && sheetH > sheetW && sheetW >= 2) {
						int expectedH = Math.max(1, sheetW / 2);
						if (sheetH >= expectedH * 2 && sheetH % expectedH == 0) {
							frameCount = sheetH / expectedH;
						}
					}
					int frameH = sheetH / frameCount;
					List<Identifier> ids = new ArrayList<>(frameCount);
					if (frameCount <= 1 || frameH <= 0) {
						Identifier texId = Identifier.fromNamespaceAndPath("magnetic-client", "textures/cosmetica/" + safeId + ".png");
						mc.getTextureManager().register(texId, new DynamicTexture(() -> "cosmetica_" + safeId, sheet));
						ids.add(texId);
					} else {
						for (int f = 0; f < frameCount; f++) {
							NativeImage sub = new NativeImage(sheetW, frameH, false);
							for (int y = 0; y < frameH; y++) {
								for (int x = 0; x < sheetW; x++) {
									sub.setPixel(x, y, sheet.getPixel(x, f * frameH + y));
								}
							}
							final int frameIdx = f;
							Identifier texId = Identifier.fromNamespaceAndPath("magnetic-client", "textures/cosmetica/" + safeId + "_f" + frameIdx + ".png");
							mc.getTextureManager().register(texId, new DynamicTexture(() -> "cosmetica_" + safeId + "_" + frameIdx, sub));
							ids.add(texId);
						}
						sheet.close();
					}
					TEXTURE_FRAMES.put(id, ids);
				} catch (Exception e) {
					LOGGER.debug("Failed to decode Cosmetica PNG {}: {}", id, e.getMessage());
				}
			});
		} catch (Exception e) {
			LOGGER.debug("Failed to download Cosmetica texture {}: {}", id, e.getMessage());
		}
	}

	private static @Nullable CosmeticaUserLoadout parseUserLoadout(String uuid, String rawJson) {
		JsonObject root = JsonParser.parseString(rawJson).getAsJsonObject();
		CosmeticaUserLoadout out = new CosmeticaUserLoadout();
		out.uuid = uuid;
		out.username = root.has("username") && !root.get("username").isJsonNull()
			? root.get("username").getAsString()
			: uuid;
		out.fetchedAtMs = System.currentTimeMillis();

		JsonObject outfit = root.has("outfit") && root.get("outfit").isJsonObject()
			? root.getAsJsonObject("outfit")
			: null;

		if (outfit != null && outfit.has("cloak") && outfit.get("cloak").isJsonObject()) {
			out.cape = parseCapeObject(outfit.getAsJsonObject("cloak"));
		} else if (root.has("externalCape") && root.get("externalCape").isJsonObject()) {
			out.cape = parseCapeObject(root.getAsJsonObject("externalCape"));
		}

		if (outfit != null && outfit.has("accessories") && outfit.get("accessories").isJsonArray()) {
			JsonArray arr = outfit.getAsJsonArray("accessories");
			for (JsonElement el : arr) {
				if (!el.isJsonObject()) continue;
				JsonObject slot = el.getAsJsonObject();
				if (!slot.has("accessory") || !slot.get("accessory").isJsonObject()) continue;
				double[] slotOffset = null;
				if (slot.has("rawOffset") && slot.get("rawOffset").isJsonArray()) {
					JsonArray ro = slot.getAsJsonArray("rawOffset");
					if (ro.size() >= 3) {
						slotOffset = new double[]{ro.get(0).getAsDouble(), ro.get(1).getAsDouble(), ro.get(2).getAsDouble()};
					}
				}
				CosmeticaItem item = parseAccessoryObject(slot.getAsJsonObject("accessory"), slotOffset, null);
				if (item != null) {
					out.accessories.add(item);
				}
			}
		}
		return out;
	}

	private static @Nullable CosmeticaItem parseAccessoryObject(JsonObject acc, double @Nullable [] slotOffset, @Nullable String forcedCategory) {
		String id = getStr(acc, "id");
		if (id == null || id.isBlank()) return null;
		String name = getStr(acc, "name");
		String desc = getStr(acc, "description");
		String tex = getStr(acc, "texture");
		String thumb = getStr(acc, "thumbnail");
		String model = getStr(acc, "model");
		String attachment = getStr(acc, "attachment");
		if (attachment == null) attachment = "body";
		int frames = acc.has("frames") && !acc.get("frames").isJsonNull() ? acc.get("frames").getAsInt() : 1;
		int tpf = acc.has("ticksPerFrame") && !acc.get("ticksPerFrame").isJsonNull() ? acc.get("ticksPerFrame").getAsInt() : 5;

		double[] offset = slotOffset;
		if (offset == null && acc.has("offset") && acc.get("offset").isJsonArray()) {
			JsonArray off = acc.getAsJsonArray("offset");
			if (off.size() >= 3) {
				offset = new double[]{off.get(0).getAsDouble(), off.get(1).getAsDouble(), off.get(2).getAsDouble()};
			}
		}
		if (offset == null) {
			offset = new double[]{0, 0, 0};
		}

		String cat = (forcedCategory != null && !forcedCategory.isBlank())
			? forcedCategory
			: classifyCategory(attachment, name, offset);
		if ("wings".equalsIgnoreCase(cat) && (model == null || model.isBlank())) {
			LOGGER.warn("Cosmetica wings item '{}' ({}) has no modelUrl (attachment={})", name, id, attachment);
		}
		return new CosmeticaItem(id, cat, name != null ? name : id, desc != null ? desc : "", tex, thumb, model, attachment, frames, tpf, offset);
	}

	private static @Nullable CosmeticaItem parseCapeObject(JsonObject cloak) {
		String id = getStr(cloak, "id");
		String name = getStr(cloak, "name");
		String tex = getStr(cloak, "texture");
		if (tex == null) tex = getStr(cloak, "image");
		String thumb = getStr(cloak, "thumbnail");
		int frames = cloak.has("frames") && !cloak.get("frames").isJsonNull() ? cloak.get("frames").getAsInt() : 1;
		int tpf = cloak.has("ticksPerFrame") && !cloak.get("ticksPerFrame").isJsonNull() ? cloak.get("ticksPerFrame").getAsInt() : 5;
		if (id == null || tex == null) {
			return null;
		}
		return new CosmeticaItem(id, "cape", name != null ? name : id, "Peleryna Cosmetica", tex, thumb, null, "body", frames, tpf, null);
	}

	private static String classifyCategory(String attachment, @Nullable String name, double[] offset) {
		if ("head".equalsIgnoreCase(attachment)) {
			return "hat";
		}
		String lower = name != null ? name.toLowerCase() : "";
		if (lower.contains("wing") || lower.contains("skrzyd") || lower.contains("cape") || lower.contains("cross")) {
			return "wings";
		}
		return "shoulder";
	}

	private static @Nullable String resolveUuid(String usernameOrUuid) {
		String clean = usernameOrUuid.replace("-", "");
		if (clean.length() == 32 && clean.matches("[0-9a-fA-F]+")) {
			return formatUuid(clean);
		}
		String mojang = httpGetString("https://api.mojang.com/users/profiles/minecraft/" + URLEncoder.encode(usernameOrUuid, StandardCharsets.UTF_8));
		if (mojang != null && !mojang.isBlank()) {
			JsonObject obj = JsonParser.parseString(mojang).getAsJsonObject();
			if (obj.has("id")) {
				return formatUuid(obj.get("id").getAsString());
			}
		}
		return null;
	}

	private static String formatUuid(String raw32) {
		String s = raw32.replace("-", "").toLowerCase();
		if (s.length() != 32) return raw32;
		return s.substring(0, 8) + "-" + s.substring(8, 12) + "-" + s.substring(12, 16) + "-" + s.substring(16, 20) + "-" + s.substring(20);
	}

	private static @Nullable String httpGetString(String url) {
		return sendWithRetry(
			HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(6))
				.header("User-Agent", "MagneticClient/26.3")
				.GET()
				.build(),
			HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
		);
	}

	private static byte @Nullable [] httpGetBytes(String url) {
		return sendWithRetry(
			HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(8))
				.header("User-Agent", "MagneticClient/26.3")
				.GET()
				.build(),
			HttpResponse.BodyHandlers.ofByteArray()
		);
	}

	private static <T> @Nullable T sendWithRetry(HttpRequest req, HttpResponse.BodyHandler<T> handler) {
		for (int attempt = 0; attempt < 3; attempt++) {
			try {
				HTTP_SEMAPHORE.acquire();
				HttpResponse<T> res;
				try {
					res = HTTP.send(req, handler);
				} finally {
					HTTP_SEMAPHORE.release();
				}
				if (res.statusCode() == 429) {
					long waitMs = 650L * (attempt + 1);
					Thread.sleep(waitMs);
					continue;
				}
				return res.statusCode() >= 200 && res.statusCode() < 300 ? res.body() : null;
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
				return null;
			} catch (Exception e) {
				if (attempt == 2) {
					return null;
				}
			}
		}
		return null;
	}

	private static @Nullable String getStr(JsonObject obj, String key) {
		return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : null;
	}

	private static String sanitizeId(String id) {
		return id.toLowerCase().replaceAll("[^a-z0-9_-]", "_");
	}
}
