package dev.cpuc.mixin.system;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.system.ServerListEnhancerModule;
import dev.cpuc.modules.system.ServerListEnhancerOverlay;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.EventLoopGroupHolder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Non-destructive {@link JoinMultiplayerScreen} mixin wiring CPUC's {@link ServerListEnhancerOverlay},
 * live folder/favorite/search filtering, concurrent multi-threaded fast ping refresh,
 * and automatic Direct-Connect history recording.
 */
@Mixin(JoinMultiplayerScreen.class)
public abstract class ServerListEnhancerMixin extends Screen {
    @Shadow
    @Final
    private HeaderAndFooterLayout layout;

    @Shadow
    @Final
    private ServerStatusPinger pinger;

    @Shadow
    protected ServerSelectionList serverSelectionList;

    @Shadow
    public abstract void join(ServerData serverData);

    @Unique
    private ServerListEnhancerOverlay cpuc$overlay;

    @Unique
    private int cpuc$lastAppliedCount = -1;

    @Unique
    private boolean cpuc$filterCurrentlyApplied = false;

    @Unique
    private ExecutorService cpuc$pingPool;

    @Unique
    private final AtomicInteger cpuc$activePings = new AtomicInteger(0);

    protected ServerListEnhancerMixin(Component title) {
        super(title);
    }

    @Inject(method = "init()V", at = @At("HEAD"))
    private void cpuc$prepareEnhancerHeader(CallbackInfo ci) {
        this.cpuc$filterCurrentlyApplied = false;
        this.cpuc$lastAppliedCount = -1;
        ServerListEnhancerModule module = cpuc$getEnabledModule();
        if (module == null || !module.showFilterBar.isEnabled()) {
            this.layout.setHeaderHeight(33);
            this.cpuc$overlay = null;
            return;
        }
        this.layout.setHeaderHeight(62);
        this.cpuc$overlay = new ServerListEnhancerOverlay(
            () -> this.width,
            this::cpuc$getSelectedServerData,
            this::cpuc$applyServerFilter,
            this::cpuc$triggerParallelPingRefresh,
            this::join,
            () -> this.cpuc$activePings.get() > 0
        );
        // Added BEFORE ServerSelectionList so dropdown & toolbar clicks have priority
        this.addWidget(this.cpuc$overlay.createInputWidget());
    }

    @Inject(method = "init()V", at = @At("TAIL"))
    private void cpuc$initEnhancerWidgets(CallbackInfo ci) {
        ServerListEnhancerModule module = cpuc$getEnabledModule();
        if (module == null || !module.showFilterBar.isEnabled() || this.cpuc$overlay == null) {
            return;
        }

        EditBox box = new EditBox(this.font, 0, 0, 96, 14, Component.literal("Search servers"));
        box.setMaxLength(64);
        box.setBordered(false);
        box.setTextColor(0xFFF1F5F9);
        box.setTextColorUneditable(0xFF94A3B8);
        box.setTextShadow(false);
        box.setHint(Component.literal("Search...").withStyle(style -> style.withColor(0x94A3B8)));
        box.setValue(module.getActiveSearch());
        box.setResponder(q -> {
            module.setActiveSearch(q);
            cpuc$applyServerFilter();
        });
        this.cpuc$overlay.attachSearchBox(box);
        // Render order: glass bar & search well FIRST -> EditBox text ON TOP -> floating History dropdown LAST
        this.addRenderableOnly(this.cpuc$overlay.createBarRenderable());
        this.addRenderableWidget(box);
        this.addRenderableOnly(this.cpuc$overlay.createDropdownRenderable());

        cpuc$positionHeaderTitle();
        this.cpuc$overlay.reposition();

        // Only filter on initial load if a non-default filter or search query is active;
        // never touch vanilla ServerSelectionList entries when viewing "All" with empty search.
        boolean filterActive = !ServerListEnhancerModule.FILTER_ALL.equals(module.getActiveFilter())
            || !module.getActiveSearch().isBlank();
        if (filterActive) {
            cpuc$applyServerFilter();
        }
    }

    @Inject(method = "repositionElements()V", at = @At("TAIL"))
    private void cpuc$repositionEnhancer(CallbackInfo ci) {
        if (this.cpuc$overlay != null) {
            cpuc$positionHeaderTitle();
            this.cpuc$overlay.reposition();
        }
    }

    @Unique
    private void cpuc$positionHeaderTitle() {
        int headerH = this.layout.getHeaderHeight();
        this.layout.visitWidgets(widget -> {
            if (widget instanceof StringWidget titleWidget && titleWidget.getY() < headerH) {
                titleWidget.setY(8);
            }
        });
    }

    @Inject(method = "tick()V", at = @At("TAIL"))
    private void cpuc$maintainFilterOnTick(CallbackInfo ci) {
        ServerListEnhancerModule module = cpuc$getEnabledModule();
        if (module == null || this.serverSelectionList == null) {
            return;
        }
        boolean filterActive = !ServerListEnhancerModule.FILTER_ALL.equals(module.getActiveFilter())
            || !module.getActiveSearch().isBlank();
        if (filterActive && this.serverSelectionList.children().size() != cpuc$lastAppliedCount) {
            cpuc$applyServerFilter();
        }
    }

    @Inject(method = "join(Lnet/minecraft/client/multiplayer/ServerData;)V", at = @At("HEAD"))
    private void cpuc$recordJoinedServer(ServerData serverData, CallbackInfo ci) {
        ServerListEnhancerModule module = cpuc$getEnabledModule();
        if (module != null && serverData != null) {
            module.recordJoin(serverData.ip, serverData.name);
        }
    }

    @Inject(method = "removed()V", at = @At("TAIL"))
    private void cpuc$shutdownPingPool(CallbackInfo ci) {
        if (cpuc$pingPool != null) {
            cpuc$pingPool.shutdownNow();
            cpuc$pingPool = null;
        }
        cpuc$activePings.set(0);
        if (cpuc$overlay != null) {
            cpuc$overlay.closeDropdown();
        }
    }

    @Unique
    private ServerListEnhancerModule cpuc$getEnabledModule() {
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        if (module == null) {
            return null;
        }
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        return module.isEffectivelyEnabled(safe) ? module : null;
    }

    @Unique
    private ServerData cpuc$getSelectedServerData() {
        if (this.serverSelectionList == null) {
            return null;
        }
        ServerSelectionList.Entry selected = this.serverSelectionList.getSelected();
        if (selected instanceof ServerSelectionList.OnlineServerEntry online) {
            return online.getServerData();
        }
        return null;
    }

    @Unique
    private void cpuc$applyServerFilter() {
        ServerListEnhancerModule module = cpuc$getEnabledModule();
        if (module == null || this.serverSelectionList == null) {
            return;
        }
        boolean isDefaultAll = ServerListEnhancerModule.FILTER_ALL.equals(module.getActiveFilter())
            && module.getActiveSearch().isBlank();
        if (isDefaultAll && !cpuc$filterCurrentlyApplied) {
            return;
        }

        ServerSelectionListAccessor acc = (ServerSelectionListAccessor) (Object) this.serverSelectionList;
        List<ServerSelectionList.OnlineServerEntry> allOnline = acc.cpuc$getOnlineServers();
        List<ServerSelectionList.Entry> filtered = new ArrayList<>();

        for (ServerSelectionList.OnlineServerEntry entry : allOnline) {
            if (module.matchesFilter(entry.getServerData())) {
                filtered.add(entry);
            }
        }

        if (isDefaultAll) {
            if (acc.cpuc$getLanHeader() != null) {
                filtered.add(acc.cpuc$getLanHeader());
            }
            if (acc.cpuc$getNetworkServers() != null) {
                filtered.addAll(acc.cpuc$getNetworkServers());
            }
        }

        ServerSelectionList.Entry previouslySelected = this.serverSelectionList.getSelected();
        this.serverSelectionList.replaceEntries(filtered);
        if (isDefaultAll) {
            cpuc$filterCurrentlyApplied = false;
            cpuc$lastAppliedCount = -1;
        } else {
            cpuc$filterCurrentlyApplied = true;
            cpuc$lastAppliedCount = filtered.size();
        }

        if (previouslySelected != null && filtered.contains(previouslySelected)) {
            this.serverSelectionList.setSelected(previouslySelected);
        } else if (previouslySelected != null) {
            this.serverSelectionList.setSelected((ServerSelectionList.Entry) null);
        }
    }

    @Unique
    private void cpuc$triggerParallelPingRefresh() {
        if (this.serverSelectionList == null || this.minecraft == null) {
            return;
        }
        ServerSelectionListAccessor acc = (ServerSelectionListAccessor) (Object) this.serverSelectionList;
        List<ServerSelectionList.OnlineServerEntry> entries = new ArrayList<>(acc.cpuc$getOnlineServers());
        if (entries.isEmpty()) {
            return;
        }

        this.pinger.removeAll();
        if (cpuc$pingPool != null) {
            cpuc$pingPool.shutdownNow();
        }
        int poolSize = Math.min(16, Math.max(4, entries.size()));
        cpuc$pingPool = Executors.newFixedThreadPool(poolSize, r -> {
            Thread t = new Thread(r, "CPUC-Parallel-Pinger");
            t.setDaemon(true);
            return t;
        });

        boolean nativeTransport = this.minecraft.options != null && this.minecraft.options.useNativeTransport();
        EventLoopGroupHolder eventLoop = EventLoopGroupHolder.remote(nativeTransport);
        cpuc$activePings.set(entries.size());

        for (ServerSelectionList.OnlineServerEntry entry : entries) {
            ServerData data = entry.getServerData();
            data.setState(ServerData.State.PINGING);
            data.motd = CommonComponents.EMPTY;
            data.status = CommonComponents.EMPTY;
            ((OnlineServerEntryAccessor) (Object) entry).cpuc$refreshStatus();

            cpuc$pingPool.submit(() -> {
                try {
                    this.pinger.pingServer(
                        data,
                        () -> this.minecraft.execute(() -> {
                            ServerList.saveSingleServer(data);
                            ((OnlineServerEntryAccessor) (Object) entry).cpuc$refreshStatus();
                        }),
                        () -> {
                            int currentProtocol = SharedConstants.getCurrentVersion().protocolVersion();
                            data.setState(data.protocol == currentProtocol
                                ? ServerData.State.SUCCESSFUL
                                : ServerData.State.INCOMPATIBLE);
                            this.minecraft.execute(() -> ((OnlineServerEntryAccessor) (Object) entry).cpuc$refreshStatus());
                        },
                        eventLoop
                    );
                } catch (UnknownHostException e) {
                    data.setState(ServerData.State.UNREACHABLE);
                    data.motd = Component.translatable("multiplayer.status.cannot_resolve");
                    this.minecraft.execute(() -> ((OnlineServerEntryAccessor) (Object) entry).cpuc$refreshStatus());
                } catch (Exception e) {
                    data.setState(ServerData.State.UNREACHABLE);
                    data.motd = Component.translatable("multiplayer.status.cannot_connect");
                    this.minecraft.execute(() -> ((OnlineServerEntryAccessor) (Object) entry).cpuc$refreshStatus());
                } finally {
                    cpuc$activePings.decrementAndGet();
                }
            });
        }
    }
}
