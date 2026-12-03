package dev.cpuc.mixin.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.clarity.TimeWeatherModule;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class LevelWeatherMixin {

    @Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
    private void cpuc$overrideClientRainLevel(float partialTick, CallbackInfoReturnable<Float> cir) {
        if (!((Object) this instanceof ClientLevel) || CpucClient.getInstance() == null) {
            return;
        }
        TimeWeatherModule module = TimeWeatherModule.getActive();
        if (module != null && module.isClearWeatherEnabled()) {
            cir.setReturnValue(0.0f);
        }
    }

    @Inject(method = "getThunderLevel", at = @At("HEAD"), cancellable = true)
    private void cpuc$overrideClientThunderLevel(float partialTick, CallbackInfoReturnable<Float> cir) {
        if (!((Object) this instanceof ClientLevel) || CpucClient.getInstance() == null) {
            return;
        }
        TimeWeatherModule module = TimeWeatherModule.getActive();
        if (module != null && module.isClearWeatherEnabled()) {
            cir.setReturnValue(0.0f);
        }
    }
}
