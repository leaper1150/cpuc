package dev.cpuc.mixin.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.clarity.TimeWeatherModule;
import net.minecraft.client.ClientClockManager;
import net.minecraft.core.Holder;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientClockManager.class)
public abstract class ClientClockManagerMixin {

    @Inject(method = "getTotalTicks", at = @At("HEAD"), cancellable = true)
    private void cpuc$overrideClientClockTime(Holder<WorldClock> clock, CallbackInfoReturnable<Long> cir) {
        if (CpucClient.getInstance() == null || clock == null || !clock.is(WorldClocks.OVERWORLD)) {
            return;
        }
        TimeWeatherModule module = TimeWeatherModule.getActive();
        if (module != null && module.isLockTimeEnabled()) {
            cir.setReturnValue(module.getEffectiveTimeTicks());
        }
    }
}
