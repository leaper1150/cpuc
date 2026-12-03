package dev.cpuc.mixin.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.clarity.FullbrightModule;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LightmapRenderStateExtractor.class)
public abstract class LightmapRenderStateExtractorMixin {

    @Shadow
    private boolean needsUpdate;

    @Unique
    private boolean cpuc$lastActive = false;

    @Unique
    private float cpuc$lastGamma = -1.0f;

    @Unique
    private boolean cpuc$lastSuppressDarkness = false;

    @Inject(method = "extract", at = @At("HEAD"))
    private void cpuc$markDirtyOnFullbrightChange(LightmapRenderState state, float partialTick, CallbackInfo ci) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        FullbrightModule module = FullbrightModule.getActive();
        boolean active = module != null;
        float gamma = active ? module.getGamma() : -1.0f;
        boolean suppressDarkness = active && module.isSuppressDarkness();

        if (active != this.cpuc$lastActive
            || Math.abs(gamma - this.cpuc$lastGamma) > 0.001f
            || suppressDarkness != this.cpuc$lastSuppressDarkness) {
            this.needsUpdate = true;
            this.cpuc$lastActive = active;
            this.cpuc$lastGamma = gamma;
            this.cpuc$lastSuppressDarkness = suppressDarkness;
        }
    }

    @Inject(method = "extract", at = @At("RETURN"))
    private void cpuc$applyFullbrightLightmap(LightmapRenderState state, float partialTick, CallbackInfo ci) {
        if (CpucClient.getInstance() == null || state == null || !state.needsUpdate) {
            return;
        }
        FullbrightModule module = FullbrightModule.getActive();
        if (module == null) {
            return;
        }
        state.brightness = Math.max(state.brightness, module.getGamma());
        if (module.isSuppressDarkness()) {
            state.darknessEffectScale = 0.0f;
        }
    }
}
