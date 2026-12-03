package dev.cpuc.mixin.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.CrystalVisualsModule;
import net.minecraft.client.model.object.crystal.EndCrystalModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(EndCrystalModel.class)
public abstract class EndCrystalModelMixin {

    /**
     * Vanilla mean vertical offset of {@code EndCrystalRenderer.getY(t) * 16.0f} is approximately -17.6f.
     * Scaling oscillation around this mean keeps the crystal cleanly centered even at bobAmplitude = 0.
     */
    private static final float VANILLA_MEAN_BOB = -17.6f;

    @ModifyVariable(
        method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;)V",
        at = @At("STORE"),
        index = 2
    )
    private float cpuc$modifyCrystalSpinSpeed(float vanillaSpin) {
        if (CpucClient.getInstance() == null) {
            return vanillaSpin;
        }
        CrystalVisualsModule visuals = CrystalVisualsModule.getActive();
        if (visuals == null) {
            return vanillaSpin;
        }
        return vanillaSpin * visuals.getSpinSpeed();
    }

    @ModifyVariable(
        method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;)V",
        at = @At("STORE"),
        index = 3
    )
    private float cpuc$modifyCrystalBobAmplitude(float vanillaBob) {
        if (CpucClient.getInstance() == null) {
            return vanillaBob;
        }
        CrystalVisualsModule visuals = CrystalVisualsModule.getActive();
        if (visuals == null) {
            return vanillaBob;
        }
        float amp = visuals.getBobAmplitude();
        return VANILLA_MEAN_BOB + (vanillaBob - VANILLA_MEAN_BOB) * amp;
    }
}
