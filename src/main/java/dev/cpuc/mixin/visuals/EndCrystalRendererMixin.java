package dev.cpuc.mixin.visuals;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.CrystalSmoothingModule;
import dev.cpuc.modules.visuals.CrystalVisualsModule;
import java.util.WeakHashMap;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EndCrystalRenderer;
import net.minecraft.client.renderer.entity.state.EndCrystalRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EndCrystalRenderer.class)
public abstract class EndCrystalRendererMixin {

    @Unique
    private final WeakHashMap<EndCrystalRenderState, Float> cpuc$fadeScales = new WeakHashMap<>();

    @Inject(
        method = "shouldRender(Lnet/minecraft/world/entity/boss/enderdragon/EndCrystal;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$hideSmoothedCrystal(
        EndCrystal entity,
        Frustum frustum,
        double camX,
        double camY,
        double camZ,
        CallbackInfoReturnable<Boolean> cir
    ) {
        if (CpucClient.getInstance() == null || entity == null) {
            return;
        }
        CrystalSmoothingModule smoothing = CrystalSmoothingModule.getActive();
        if (smoothing != null && smoothing.shouldHideCrystal(entity.getId())) {
            cir.setReturnValue(false);
        }
    }

    @Inject(
        method = "extractRenderState(Lnet/minecraft/world/entity/boss/enderdragon/EndCrystal;Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;F)V",
        at = @At("TAIL")
    )
    private void cpuc$extractCrystalVisualState(
        EndCrystal entity,
        EndCrystalRenderState state,
        float partialTick,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || entity == null || state == null) {
            return;
        }
        CrystalVisualsModule visuals = CrystalVisualsModule.getActive();
        if (visuals != null && visuals.isHideBase()) {
            state.showsBottom = false;
        }
        CrystalSmoothingModule smoothing = CrystalSmoothingModule.getActive();
        if (smoothing != null) {
            float fade = smoothing.getFadeScale(entity.getId());
            if (fade < 0.999f) {
                cpuc$fadeScales.put(state, fade);
            } else {
                cpuc$fadeScales.remove(state);
            }
        } else if (!cpuc$fadeScales.isEmpty()) {
            cpuc$fadeScales.remove(state);
        }
    }

    @Inject(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V",
            ordinal = 0,
            shift = At.Shift.AFTER
        )
    )
    private void cpuc$applyCrystalScale(
        EndCrystalRenderState state,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        CameraRenderState cameraRenderState,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        float scale = 1.0f;
        CrystalVisualsModule visuals = CrystalVisualsModule.getActive();
        if (visuals != null) {
            scale *= visuals.getScale();
        }
        Float fade = cpuc$fadeScales.get(state);
        if (fade != null) {
            scale *= fade;
        }
        if (Math.abs(scale - 1.0f) > 0.001f) {
            poseStack.scale(scale, scale, scale);
        }
    }

    @Redirect(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/resources/Identifier;IIILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"
        )
    )
    private <S> void cpuc$submitTintedCrystalModel(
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
            CrystalVisualsModule visuals = CrystalVisualsModule.getActive();
            if (visuals != null && visuals.isTintEnabled()) {
                int tintArgb = visuals.resolveTintArgb();
                collector.submitModel(
                    model,
                    state,
                    poseStack,
                    model.renderType(textureLocation),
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
