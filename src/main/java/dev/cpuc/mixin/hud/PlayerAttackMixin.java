package dev.cpuc.mixin.hud;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.EntityAttackEvent;
import dev.cpuc.modules.hud.CombatStateTracker;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Observes local player attacks to update {@link CombatStateTracker}'s active Target HUD
 * and broadcast {@link EntityAttackEvent} to CPUC modules.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class PlayerAttackMixin {
    @Inject(
        method = "attack(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;)V",
        at = @At("HEAD")
    )
    private void cpuc$onAttack(Player player, Entity target, CallbackInfo ci) {
        if (player == null || target == null) {
            return;
        }

        double reach = player.getEyePosition().distanceTo(target.getBoundingBox().getCenter());
        boolean critical = player.fallDistance > 0.0
            && !player.onGround()
            && !player.onClimbable()
            && !player.isInWater();

        if (target instanceof Player targetPlayer) {
            CombatStateTracker.getInstance().recordPlayerAttack(
                targetPlayer.getUUID(),
                targetPlayer.getId(),
                targetPlayer.getName().getString(),
                reach
            );
        }

        CpucClient client = CpucClient.getInstance();
        if (client != null && client.eventBus() != null) {
            client.eventBus().post(new EntityAttackEvent(
                target.getId(),
                target,
                reach,
                critical,
                System.currentTimeMillis()
            ));
        }
    }
}
