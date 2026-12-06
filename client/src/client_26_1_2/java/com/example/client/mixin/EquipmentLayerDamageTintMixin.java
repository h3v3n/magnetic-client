package com.example.client.mixin;

import com.example.client.modules.pvp.DamageTintController;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Damage Tint over armor: every equipment layer (armor, armor trims, elytra) is submitted by
 * {@link EquipmentLayerRenderer#renderLayers} with {@code OverlayTexture.NO_OVERLAY} and its own dye tint,
 * so the hurt flash only ever showed on the bare skin. This multiplies each layer's tint colour by the
 * configured Damage Tint colour / intensity while the wearer is hurt, so fully armored players flash too.
 */
@Mixin(EquipmentLayerRenderer.class)
public abstract class EquipmentLayerDamageTintMixin {
	@ModifyArg(
		method = "renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/OrderedSubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/TextureAtlasSprite;ILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"),
		index = 6,
		require = 0
	)
	private int magnetic$damageTintArmor(Model<?> model, Object state, PoseStack poseStack, RenderType renderType, int light, int overlay, int tint,
											TextureAtlasSprite sprite, int outlineColor, ModelFeatureRenderer.CrumblingOverlay crumbling) {
		return DamageTintController.tintEquipmentLayer(state, tint);
	}
}
