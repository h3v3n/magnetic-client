package com.example.client.cosmetics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses Cosmetica / Blockbench JSON 3D models into a flat list of ElementNodes
 * with per-element rotations, exact per-face UVs (resW/resH when > 16, else 16),
 * and PlayerModel-consistent pivots.
 */
public final class BlockbenchModelParser {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticBlockbench");

	public record FaceSpec(float u1, float v1, float u2, float v2, int rotation) {
	}

	public static final class ElementNode {
		public final String uuid;
		public final float x1, y1, z1;
		public final float x2, y2, z2;
		public final boolean hasRotation;
		public final float rotOriginX, rotOriginY, rotOriginZ;
		public final String rotAxis;
		public final float rotAngleDeg;
		public final Map<String, FaceSpec> faces;

		public ElementNode(String uuid, float x1, float y1, float z1, float x2, float y2, float z2,
						   boolean hasRotation, float rotOriginX, float rotOriginY, float rotOriginZ,
						   String rotAxis, float rotAngleDeg, Map<String, FaceSpec> faces) {
			this.uuid = uuid;
			this.x1 = x1;
			this.y1 = y1;
			this.z1 = z1;
			this.x2 = x2;
			this.y2 = y2;
			this.z2 = z2;
			this.hasRotation = hasRotation;
			this.rotOriginX = rotOriginX;
			this.rotOriginY = rotOriginY;
			this.rotOriginZ = rotOriginZ;
			this.rotAxis = rotAxis;
			this.rotAngleDeg = rotAngleDeg;
			this.faces = faces;
		}
	}

	public static final class ParsedModel {
		public final List<ElementNode> elements;
		public final float pivotX, pivotY, pivotZ;

		public ParsedModel(List<ElementNode> elements, float pivotX, float pivotY, float pivotZ) {
			this.elements = elements;
			this.pivotX = pivotX;
			this.pivotY = pivotY;
			this.pivotZ = pivotZ;
		}
	}

	private BlockbenchModelParser() {
	}

	public static @Nullable ParsedModel parseModel(String json, @Nullable String slotType) {
		if (json == null || json.isBlank()) {
			return null;
		}
		try {
			JsonObject rootJson = JsonParser.parseString(json).getAsJsonObject();
			int resW = 16;
			int resH = 16;
			if (rootJson.has("texture_size") && rootJson.get("texture_size").isJsonArray()) {
				JsonArray ts = rootJson.getAsJsonArray("texture_size");
				if (ts.size() >= 2) {
					resW = Math.max(16, ts.get(0).getAsInt());
					resH = Math.max(16, ts.get(1).getAsInt());
				}
			} else if (rootJson.has("resolution") && rootJson.get("resolution").isJsonObject()) {
				JsonObject res = rootJson.getAsJsonObject("resolution");
				if (res.has("width")) resW = Math.max(16, res.get("width").getAsInt());
				if (res.has("height")) resH = Math.max(16, res.get("height").getAsInt());
			}

			JsonArray elementsArr = rootJson.has("elements") && rootJson.get("elements").isJsonArray()
				? rootJson.getAsJsonArray("elements")
				: null;
			if (elementsArr == null || elementsArr.isEmpty()) {
				LOGGER.warn("Cosmetica model JSON has no elements; skipping render");
				return null;
			}

			float maxU = 0.0F;
			float maxV = 0.0F;

			for (JsonElement el : elementsArr) {
				if (!el.isJsonObject()) continue;
				JsonObject obj = el.getAsJsonObject();
				if (obj.has("faces") && obj.get("faces").isJsonObject()) {
					JsonObject faces = obj.getAsJsonObject("faces");
					for (String key : faces.keySet()) {
						JsonElement fEl = faces.get(key);
						if (!fEl.isJsonObject()) continue;
						JsonObject face = fEl.getAsJsonObject();
						if (face.has("uv") && face.get("uv").isJsonArray()) {
							JsonArray uv = face.getAsJsonArray("uv");
							if (uv.size() >= 4) {
								maxU = Math.max(maxU, Math.max(uv.get(0).getAsFloat(), uv.get(2).getAsFloat()));
								maxV = Math.max(maxV, Math.max(uv.get(1).getAsFloat(), uv.get(3).getAsFloat()));
							}
						}
					}
				}
			}

			float uvDenomX = maxU > 16.01F ? (float) resW : 16.0F;
			float uvDenomY = maxV > 16.01F ? (float) resH : 16.0F;

			// Cosmetica Blockbench models consistently center X/Z at (8, 8) with Y=0 as the attachment base.
			float pivotX = 8.0F;
			float pivotY = 0.0F;
			float pivotZ = 8.0F;

			List<ElementNode> elements = new ArrayList<>();
			int idx = 0;
			for (JsonElement el : elementsArr) {
				if (!el.isJsonObject()) continue;
				JsonObject obj = el.getAsJsonObject();
				if (!obj.has("from") || !obj.has("to")) continue;
				JsonArray from = obj.getAsJsonArray("from");
				JsonArray to = obj.getAsJsonArray("to");
				if (from.size() < 3 || to.size() < 3) continue;

				String uuid = obj.has("uuid") && !obj.get("uuid").isJsonNull()
					? obj.get("uuid").getAsString()
					: ("elem_" + idx);
				idx++;

				float x1 = from.get(0).getAsFloat();
				float y1 = from.get(1).getAsFloat();
				float z1 = from.get(2).getAsFloat();
				float x2 = to.get(0).getAsFloat();
				float y2 = to.get(1).getAsFloat();
				float z2 = to.get(2).getAsFloat();

				// Allow flat 2D planes (zero thickness on one axis, non-zero on the other two).
				int nonZeroAxes = 0;
				if (Math.abs(x2 - x1) > 1.0E-4F) nonZeroAxes++;
				if (Math.abs(y2 - y1) > 1.0E-4F) nonZeroAxes++;
				if (Math.abs(z2 - z1) > 1.0E-4F) nonZeroAxes++;
				if (nonZeroAxes < 2) {
					continue;
				}

				boolean hasRot = false;
				float rox = pivotX, roy = pivotY, roz = pivotZ;
				String axis = "y";
				float angleDeg = 0.0F;
				if (obj.has("rotation") && obj.get("rotation").isJsonObject()) {
					JsonObject rot = obj.getAsJsonObject("rotation");
					angleDeg = rot.has("angle") ? rot.get("angle").getAsFloat() : 0.0F;
					axis = rot.has("axis") ? rot.get("axis").getAsString() : "y";
					if (rot.has("origin") && rot.get("origin").isJsonArray()) {
						JsonArray org = rot.getAsJsonArray("origin");
						if (org.size() >= 3) {
							rox = org.get(0).getAsFloat();
							roy = org.get(1).getAsFloat();
							roz = org.get(2).getAsFloat();
						}
					}
					hasRot = Math.abs(angleDeg) > 0.001F;
				}

				Map<String, FaceSpec> faceMap = new LinkedHashMap<>();
				if (obj.has("faces") && obj.get("faces").isJsonObject()) {
					JsonObject facesObj = obj.getAsJsonObject("faces");
					for (String dir : facesObj.keySet()) {
						JsonElement fEl = facesObj.get(dir);
						if (!fEl.isJsonObject()) continue;
						JsonObject face = fEl.getAsJsonObject();
						if (!face.has("uv") || !face.get("uv").isJsonArray()) continue;
						JsonArray uv = face.getAsJsonArray("uv");
						if (uv.size() < 4) continue;
						float u1 = uv.get(0).getAsFloat() / uvDenomX;
						float v1 = uv.get(1).getAsFloat() / uvDenomY;
						float u2 = uv.get(2).getAsFloat() / uvDenomX;
						float v2 = uv.get(3).getAsFloat() / uvDenomY;
						int uvRot = face.has("rotation") ? face.get("rotation").getAsInt() : 0;
						faceMap.put(dir.toLowerCase(), new FaceSpec(u1, v1, u2, v2, uvRot));
					}
				}

				if (faceMap.isEmpty()) continue;
				elements.add(new ElementNode(uuid, x1, y1, z1, x2, y2, z2, hasRot, rox, roy, roz, axis, angleDeg, faceMap));
			}

			if (elements.isEmpty()) {
				LOGGER.warn("Cosmetica model JSON produced 0 valid elements; skipping render");
				return null;
			}

			return new ParsedModel(elements, pivotX, pivotY, pivotZ);
		} catch (Exception e) {
			LOGGER.warn("Failed to parse Cosmetica Blockbench model JSON: {}", e.getMessage());
			return null;
		}
	}
}
