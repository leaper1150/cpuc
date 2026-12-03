package dev.cpuc.mixin.hud;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.TotemPopEvent;
import dev.cpuc.modules.hud.CombatStateTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * Intercepts entity status {@code 35} (Totem of Undying activation) on the main client thread,
 * updates {@link CombatStateTracker}, and dispatches {@link TotemPopEvent}.
 */
@Mixin(ClientPacketListener.class)
public abstract class TotemPopPacketMixin {
    private static final byte TOTEM_POP_EVENT_ID = 35;

    @Shadow
    private ClientLevel level;

    @Inject(
        method = "handleEntityEvent(Lnet/minecraft/network/protocol/game/ClientboundEntityEventPacket;)V",
        at = @At("TAIL")
    )
    private void cpuc$onEntityEvent(ClientboundEntityEventPacket packet, CallbackInfo ci) {
        if (packet == null || packet.getEventId() != TOTEM_POP_EVENT_ID || this.level == null) {
            return;
        }
        Entity entity = packet.getEntity(this.level);
        if (!(entity instanceof LivingEntity living)) {
            return;
        }

        UUID uuid = living.getUUID();
        String name = living.getName().getString();
        Minecraft mc = Minecraft.getInstance();
        boolean isLocal = mc != null && mc.player != null && living == mc.player;

        CombatStateTracker.getInstance().recordPop(uuid, name);

        CpucClient client = CpucClient.getInstance();
        if (client != null && client.eventBus() != null) {
            client.eventBus().post(new TotemPopEvent(
                living.getId(),
                uuid,
                name,
                isLocal,
                living,
                System.currentTimeMillis()
            ));
        }
    }
}
