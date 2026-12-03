package dev.cpuc.mixin.animations;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.animations.ViewmodelModule;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Purely visual local first-person swing animation speed adjustment for {@link ViewmodelModule}.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntitySwingMixin {
    @Inject(method = "getCurrentSwingDuration", at = @At("RETURN"), cancellable = true)
    private void cpuc$scaleLocalSwingSpeed(CallbackInfoReturnable<Integer> cir) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || (Object) this != mc.player) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        ViewmodelModule vm = cpuc.moduleManager().getByClass(ViewmodelModule.class).orElse(null);
        if (vm == null || !vm.isActive()) {
            return;
        }
        float speed = vm.getSwingSpeed();
        if (Math.abs(speed - 1.0f) <= 0.01f) {
            return;
        }
        int baseDuration = cir.getReturnValue();
        int scaled = Math.max(1, Math.round(baseDuration / speed));
        cir.setReturnValue(scaled);
    }
}
