package dev.cpuc.mixin.system;

import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Invoker for {@link ServerSelectionList.OnlineServerEntry#refreshStatus()} so parallel
 * multi-threaded ping completions immediately refresh each row's latency icon and tooltip.
 */
@Mixin(ServerSelectionList.OnlineServerEntry.class)
public interface OnlineServerEntryAccessor {
    @Invoker("refreshStatus")
    void cpuc$refreshStatus();
}
