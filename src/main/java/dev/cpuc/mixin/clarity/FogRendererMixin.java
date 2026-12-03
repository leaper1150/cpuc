package dev.cpuc.mixin.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.clarity.FogCleanerModule;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {

    @Inject(method = "setupFog", at = @At("RETURN"))
    private void cpuc$cleanFog(
        Camera camera,
        int viewDistanceChunks,
        DeltaTracker deltaTracker,
        float bossDarkening,
        ClientLevel level,
        CallbackInfoReturnable<FogData> cir
    ) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        FogCleanerModule module = FogCleanerModule.getActive();
        if (module != null) {
            module.applyToFogData(cir.getReturnValue(), camera, level);
        }
    }
}
