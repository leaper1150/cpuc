package dev.cpuc.mixin.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.clarity.HurtCamModule;
import dev.cpuc.modules.clarity.NoScreenOverlaysModule;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(GameRenderer.class)
public abstract class GameRendererClarityMixin {

    @ModifyArg(
        method = "bobHurt",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;",
            ordinal = 2
        ),
        index = 0
    )
    private float cpuc$scaleHurtCamTilt(float tiltDegrees) {
        if (CpucClient.getInstance() == null) {
            return tiltDegrees;
        }
        HurtCamModule module = HurtCamModule.getActive();
        if (module == null) {
            return tiltDegrees;
        }
        return tiltDegrees * module.getStrength();
    }

    @ModifyVariable(
        method = "renderLevel",
        at = @At("STORE"),
        index = 15
    )
    private float cpuc$suppressPortalAndNauseaWobble(float distortionIntensity) {
        if (CpucClient.getInstance() == null) {
            return distortionIntensity;
        }
        NoScreenOverlaysModule module = NoScreenOverlaysModule.getActive();
        if (module != null && module.shouldRemovePortalWobble()) {
            return 0.0f;
        }
        return distortionIntensity;
    }
}
