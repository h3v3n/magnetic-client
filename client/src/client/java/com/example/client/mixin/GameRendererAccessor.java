package com.example.client.mixin;

import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes internal Lightmap, FogRenderer, and CrossFrameResourcePool on GameRenderer
 * so MenuWorldRenderer can render lit 3D menu worlds with real sky, fog, and DoF/frosted blur.
 */
@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
	@Accessor("useUiLightmap")
	void magnetic$setUseUiLightmap(boolean value);

	@Accessor("useUiLightmap")
	boolean magnetic$getUseUiLightmap();

	@Accessor("resourcePool")
	CrossFrameResourcePool magnetic$getResourcePool();

	@Accessor("lightmap")
	Lightmap magnetic$getLightmap();

	@Accessor("fogRenderer")
	FogRenderer magnetic$getFogRenderer();
}
