package com.example.client.mixin;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import net.minecraft.client.renderer.SubmitNodeCollection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Enhances vanilla NameTag backdrop to deep Obsidian pill glass when Nametags Obsidian (#31) is enabled.
 */
@Mixin(value = SubmitNodeCollection.class, priority = 1100)
public class SubmitNodeCollectionMixin {
	@ModifyArg(
		method = "submitNameTag",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollection;nameTag(Lorg/joml/Matrix4f;FFLnet/minecraft/util/FormattedCharSequence;IIILnet/minecraft/client/gui/Font$DisplayMode;)Lnet/minecraft/client/renderer/feature/TextFeatureRenderer$Submit;"),
		index = 6
	)
	private int magnetic$obsidianNametagBackground(int backgroundColor) {
		if (backgroundColor != 0 && MagneticModules.isEnabled(ModuleId.NAMETAGS) && MagneticModules.config().nametagGlassBg) {
			return 0xC409090D;
		}
		return backgroundColor;
	}
}
