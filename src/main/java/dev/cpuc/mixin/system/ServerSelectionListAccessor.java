package dev.cpuc.mixin.system;

import java.util.List;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes internal server entry lists on {@link ServerSelectionList} for live folder/favorite/search
 * filtering and concurrent parallel ping refresh without destructive overrides.
 */
@Mixin(ServerSelectionList.class)
public interface ServerSelectionListAccessor {
    @Accessor("onlineServers")
    List<ServerSelectionList.OnlineServerEntry> cpuc$getOnlineServers();

    @Accessor("lanHeader")
    ServerSelectionList.Entry cpuc$getLanHeader();

    @Accessor("networkServers")
    List<ServerSelectionList.NetworkServerEntry> cpuc$getNetworkServers();
}
