package dev.cpuc.mixin.visuals.ext;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.modules.visuals.ext.ProjectileOpacityModule;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ArrowRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Applies configurable arrow opacity to normal, tipped, and spectral arrows ({@link ArrowRenderer}).
 */
@Mixin(ArrowRenderer.class)
public abstract class ArrowOpacityMixin {

    @Redirect(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/ArrowRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/resources/Identifier;IIILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"
        )
    )
    private <S> void cpuc$submitTranslucentArrow(
        SubmitNodeCollector collector,
        Model<? super S> model,
        S state,
        PoseStack poseStack,
        Identifier textureLocation,
        int lightCoords,
        int overlayCoords,
        int outlineColor,
        ModelFeatureRenderer.CrumblingOverlay crumblingOverlay
    ) {
        if (CpucClient.getInstance() != null) {
            ProjectileOpacityModule module = ProjectileOpacityModule.getActive();
            if (module != null) {
                float opacity = module.getArrowOpacity();
                if (opacity < 0.99f) {
                    int tintArgb = ColorMath.withAlphaF(0xFFFFFFFF, opacity);
                    collector.submitModel(
                        model,
                        state,
                        poseStack,
                        RenderTypes.entityTranslucent(textureLocation),
                        lightCoords,
                        overlayCoords,
                        tintArgb,
                        null,
                        outlineColor,
                        crumblingOverlay
                    );
                    return;
                }
            }
        }
        collector.submitModel(
            model,
            state,
            poseStack,
            textureLocation,
            lightCoords,
            overlayCoords,
            outlineColor,
            crumblingOverlay
        );
    }
}
