package com.example.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.Panorama;
import net.minecraft.client.renderer.texture.CubeMapTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Manages 360-degree CubeMap panoramas stored in ~/.magnetic-client/panoramas/<theme>/
 * (panorama_0.png .. panorama_5.png) with fallback to mod resources and vanilla MC 26.3 panorama.
 */
public final class PanoramaManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticPanorama");
	private static final Identifier VANILLA_PANORAMA_BASE = Identifier.withDefaultNamespace("textures/gui/title/background/panorama");
	private static final Path PANORAMAS_DIR = Path.of(System.getProperty("user.home"), ".magnetic-client", "panoramas");
	private static final String[] CUBEMAP_FACE_FILES = {
		"panorama_1.png",
		"panorama_3.png",
		"panorama_5.png",
		"panorama_4.png",
		"panorama_0.png",
		"panorama_2.png"
	};
	private static final String[] DEFAULT_FOLDERS = {
		"winter_village",
		"winter_mountain",
		"frozen_lake",
		"custom"
	};

	private static final PanoramaManager INSTANCE = new PanoramaManager();

	private final Panorama panorama = new Panorama();
	private String loadedFolder = null;

	private PanoramaManager() {
		ensureDefaultFolders();
	}

	public static PanoramaManager getInstance() {
		return INSTANCE;
	}

	public static Path getPanoramasDir() {
		return PANORAMAS_DIR;
	}

	public static void ensureDefaultFolders() {
		try {
			Files.createDirectories(PANORAMAS_DIR);
			for (String name : DEFAULT_FOLDERS) {
				Files.createDirectories(PANORAMAS_DIR.resolve(name));
			}
		} catch (IOException e) {
			LOGGER.warn("Could not initialize ~/.magnetic-client/panoramas", e);
		}
	}

	public List<String> listPanoramaFolders() {
		ensureDefaultFolders();
		Set<String> folders = new LinkedHashSet<>(List.of(DEFAULT_FOLDERS));
		try (Stream<Path> stream = Files.list(PANORAMAS_DIR)) {
			stream.filter(Files::isDirectory)
				.map(p -> p.getFileName().toString())
				.sorted()
				.forEach(folders::add);
		} catch (IOException ignored) {
		}
		return new ArrayList<>(folders);
	}

	public static String displayNameFor(String folderName) {
		if (folderName == null) return "Panorama";
		return switch (folderName) {
			case "winter_village" -> com.example.client.ui.MagneticI18n.tr("Winter Village", "Zimowa Wioska");
			case "winter_mountain" -> com.example.client.ui.MagneticI18n.tr("Winter Mountain", "Zimowa Góra");
			case "frozen_lake" -> com.example.client.ui.MagneticI18n.tr("Frozen Lake", "Zamarznięte Jezioro");
			case "custom" -> com.example.client.ui.MagneticI18n.tr("Custom Panorama (F8)", "Własna Panorama (F8)");
			default -> folderName.replace('_', ' ');
		};
	}

	public void ensureLoaded(String folderName) {
		String target = (folderName == null || folderName.isBlank()) ? "winter_village" : folderName;
		if (target.equals(this.loadedFolder)) {
			return;
		}
		reload(target);
	}

	public void reload(String folderName) {
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.getTextureManager() == null) {
			return;
		}
		String target = (folderName == null || folderName.isBlank()) ? "winter_village" : folderName;
		this.loadedFolder = target;
		try {
			FileSystemCubeMapTexture tex = new FileSystemCubeMapTexture(VANILLA_PANORAMA_BASE, target);
			mc.getTextureManager().registerAndLoad(VANILLA_PANORAMA_BASE, tex);
		} catch (Throwable t) {
			LOGGER.warn("Failed to load CubeMap panorama '{}', keeping fallback", target, t);
		}
	}

	public void renderPanorama(GuiGraphicsExtractor graphics, int width, int height, String activeFolder) {
		ensureLoaded(activeFolder);
		com.example.client.compat.McCompat.renderPanorama(this.panorama, graphics, width, height);
	}

	private static final class FileSystemCubeMapTexture extends CubeMapTexture {
		private final String folderName;

		FileSystemCubeMapTexture(Identifier resourceId, String folderName) {
			super(resourceId);
			this.folderName = folderName;
		}

		@Override
		public TextureContents loadContents(ResourceManager resourceManager) throws IOException {
			Path folder = PANORAMAS_DIR.resolve(this.folderName);
			if (hasAllSixFaces(folder)) {
				return loadFromDisk(folder);
			}
			// Try mod bundled panorama resources assets/magnetic-client/textures/gui/title/background/<folderName>/panorama
			Identifier modBase = Identifier.fromNamespaceAndPath("magnetic-client", "textures/gui/title/background/" + this.folderName + "/panorama");
			if (hasResource(resourceManager, modBase.withSuffix("_0.png"))) {
				try {
					return loadFromResources(resourceManager, modBase);
				} catch (IOException ignored) {
				}
			}
			// Fallback to vanilla 26.3 panorama
			return super.loadContents(resourceManager);
		}

		private static boolean hasAllSixFaces(Path folder) {
			for (String f : CUBEMAP_FACE_FILES) {
				if (!Files.isRegularFile(folder.resolve(f))) {
					return false;
				}
			}
			return true;
		}

		private static boolean hasResource(ResourceManager rm, Identifier id) {
			return rm.getResource(id).isPresent();
		}

		private static TextureContents loadFromDisk(Path folder) throws IOException {
			try (InputStream firstIn = Files.newInputStream(folder.resolve(CUBEMAP_FACE_FILES[0]));
				 NativeImage first = NativeImage.read(firstIn)) {
				int width = first.getWidth();
				int height = first.getHeight();
				NativeImage stacked = new NativeImage(width, height * 6, false);
				first.copyRect(stacked, 0, 0, 0, 0, width, height, false, true);
				for (int i = 1; i < 6; i++) {
					try (InputStream partIn = Files.newInputStream(folder.resolve(CUBEMAP_FACE_FILES[i]));
						 NativeImage part = NativeImage.read(partIn)) {
						if (part.getWidth() != width || part.getHeight() != height) {
							throw new IOException("Mismatched panorama face dimensions in " + folder);
						}
						part.copyRect(stacked, 0, 0, 0, i * height, width, height, false, true);
					}
				}
				return new TextureContents(stacked, new TextureMetadataSection(true, false, MipmapStrategy.MEAN, 0.0F));
			}
		}

		private static TextureContents loadFromResources(ResourceManager rm, Identifier base) throws IOException {
			try (TextureContents first = TextureContents.load(rm, base.withSuffix(CUBEMAP_FACE_FILES[0].replace("panorama", "")))) {
				int width = first.image().getWidth();
				int height = first.image().getHeight();
				NativeImage stacked = new NativeImage(width, height * 6, false);
				first.image().copyRect(stacked, 0, 0, 0, 0, width, height, false, true);
				for (int i = 1; i < 6; i++) {
					String suffix = CUBEMAP_FACE_FILES[i].replace("panorama", "");
					try (TextureContents part = TextureContents.load(rm, base.withSuffix(suffix))) {
						part.image().copyRect(stacked, 0, 0, 0, i * height, width, height, false, true);
					}
				}
				return new TextureContents(stacked, new TextureMetadataSection(true, false, MipmapStrategy.MEAN, 0.0F));
			}
		}
	}
}
