package dev.cpuc.mixin.training;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.training.AimAnalyticsMatchSummaryModule;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minimal observer on {@link LocalPlayer#swing(InteractionHand)} used by
 * {@link AimAnalyticsMatchSummaryModule} to compute landed vs missed melee swing accuracy.
 */
@Mixin(LocalPlayer.class)
public abstract class TrainingSwingMixin {
    @Inject(
        method = "swing(Lnet/minecraft/world/InteractionHand;)V",
        at = @At("HEAD")
    )
    private void cpuc$onLocalSwing(InteractionHand hand, CallbackInfo ci) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        AimAnalyticsMatchSummaryModule aim = AimAnalyticsMatchSummaryModule.getActive();
        if (aim != null) {
            aim.onLocalSwing(hand);
        }
    }
}
