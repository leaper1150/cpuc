package dev.cpuc.mixin.system;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.system.ServerListEnhancerModule;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minimal {@link JoinMultiplayerScreen} hook that records joined servers into CPUC's
 * Direct-Connect history even when the user opens the vanilla screen (via Shift escape hatch
 * or with {@code customMultiplayerScreen} disabled). Vanilla rendering &amp; layout remain 100% untouched.
 */
@Mixin(JoinMultiplayerScreen.class)
public abstract class ServerListEnhancerMixin {
    @Inject(method = "join(Lnet/minecraft/client/multiplayer/ServerData;)V", at = @At("HEAD"))
    private void cpuc$recordJoinedServer(ServerData serverData, CallbackInfo ci) {
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        if (module == null || serverData == null) {
            return;
        }
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        if (module.isEffectivelyEnabled(safe)) {
            module.recordJoin(serverData.ip, serverData.name);
        }
    }
}
