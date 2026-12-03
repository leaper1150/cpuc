package dev.cpuc.mixin.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.CrystalSmoothingModule;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class ClientLevelCrystalMixin {

    @Inject(method = "removeEntity", at = @At("HEAD"))
    private void cpuc$onRemoveEntity(int entityId, Entity.RemovalReason reason, CallbackInfo ci) {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return;
        }
        client.moduleManager().getByClass(CrystalSmoothingModule.class)
            .ifPresent(module -> module.onEntityRemoved(entityId));
    }
}
