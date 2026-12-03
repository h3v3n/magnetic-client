package com.example.client.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes GuiRenderState on GuiGraphicsExtractor so Render2D can submit
 * anti-aliased quad batches through Minecraft 26.3's RenderPipelines.GUI.
 */
@Mixin(GuiGraphicsExtractor.class)
public interface GuiGraphicsExtractorAccessor {
	@Accessor("guiRenderState")
	GuiRenderState magnetic$getGuiRenderState();
}
