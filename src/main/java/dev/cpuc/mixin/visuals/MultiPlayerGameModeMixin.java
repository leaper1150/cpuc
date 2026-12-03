package dev.cpuc.mixin.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.CrystalSmoothingModule;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {

    @Inject(method = "attack", at = @At("TAIL"))
    private void cpuc$onAttackEntity(Player player, Entity target, CallbackInfo ci) {
        if (CpucClient.getInstance() == null || !(target instanceof EndCrystal)) {
            return;
        }
        CrystalSmoothingModule smoothing = CrystalSmoothingModule.getActive();
        if (smoothing != null) {
            smoothing.onCrystalAttacked(player, target);
        }
    }
}
