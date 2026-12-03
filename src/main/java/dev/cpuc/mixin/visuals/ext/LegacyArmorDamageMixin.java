package dev.cpuc.mixin.visuals.ext;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.ext.LegacyVisualsModule;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Restores classic 1.7 PvP red damage overlay tint on worn armor models ({@link EquipmentLayerRenderer}).
 * Automatically inherits CPUC's custom Hit Color overlay pixel when active.
 */
@Mixin(EquipmentLayerRenderer.class)
public abstract class LegacyArmorDamageMixin {

    @Redirect(
        method = "renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/OrderedSubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/TextureAtlasSprite;ILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"
        )
    )
    private <S> void cpuc$applyArmorDamageOverlay(
        OrderedSubmitNodeCollector collector,
        Model<? super S> model,
        S state,
        PoseStack poseStack,
        RenderType renderType,
        int lightCoords,
        int overlayCoords,
        int tintedColor,
        TextureAtlasSprite sprite,
        int outlineColor,
        ModelFeatureRenderer.CrumblingOverlay crumblingOverlay
    ) {
        int resolvedOverlay = overlayCoords;
        if (CpucClient.getInstance() != null
            && resolvedOverlay == OverlayTexture.NO_OVERLAY
            && LegacyVisualsModule.isArmorDamageTintActive()
            && state instanceof LivingEntityRenderState livingState
            && livingState.hasRedOverlay
        ) {
            resolvedOverlay = LivingEntityRenderer.getOverlayCoords(livingState, 0.0f);
        }
        collector.submitModel(
            model,
            state,
            poseStack,
            renderType,
            lightCoords,
            resolvedOverlay,
            tintedColor,
            sprite,
            outlineColor,
            crumblingOverlay
        );
    }
}
