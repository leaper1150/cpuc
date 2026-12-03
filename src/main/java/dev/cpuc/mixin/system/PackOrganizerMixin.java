package dev.cpuc.mixin.system;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.system.PackOrganizerModule;
import dev.cpuc.modules.system.PackOrganizerOverlay;
import java.nio.file.Path;
import java.util.stream.Stream;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.packs.PackSelectionModel;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.gui.screens.packs.TransferableSelectionList;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Enhances {@link PackSelectionScreen} with CPUC's {@link PackOrganizerOverlay}:
 * instant search clearing, nested subfolder scanning &amp; filtering, and 1-click
 * Move-to-Top / Move-to-Bottom pack ordering.
 */
@Mixin(PackSelectionScreen.class)
public abstract class PackOrganizerMixin extends Screen {
    @Shadow
    @Final
    private HeaderAndFooterLayout layout;

    @Shadow
    private TransferableSelectionList selectedPackList;

    @Shadow
    private EditBox search;

    @Shadow
    @Final
    private Path packDir;

    @Shadow
    protected abstract void repositionElements();

    @Shadow
    private void updateFilteredEntries(String query) {
    }

    @Unique
    private PackOrganizerOverlay cpuc$overlay;

    protected PackOrganizerMixin(Component title) {
        super(title);
    }

    @Inject(method = "init()V", at = @At("HEAD"))
    private void cpuc$preparePackOrganizer(CallbackInfo ci) {
        PackOrganizerModule module = cpuc$getEnabledModule();
        if (module == null || !module.showOrganizerBar.isEnabled()) {
            this.cpuc$overlay = null;
            return;
        }
        module.scanSubfolders(this.packDir);
        this.cpuc$overlay = new PackOrganizerOverlay(
            () -> this.width,
            () -> this.search,
            this::cpuc$getSelectedPackEntry,
            this::cpuc$refreshFilter
        );
        this.addWidget(this.cpuc$overlay.createInputWidget());
    }

    @Inject(method = "init()V", at = @At("TAIL"))
    private void cpuc$attachPackOrganizerBar(CallbackInfo ci) {
        PackOrganizerModule module = cpuc$getEnabledModule();
        if (module == null || !module.showOrganizerBar.isEnabled() || this.cpuc$overlay == null) {
            return;
        }
        // Make room below vanilla's header + search box for the frosted organizer strip
        this.layout.setHeaderHeight(Math.max(this.layout.getHeaderHeight(), 72));
        this.repositionElements();
        this.addRenderableOnly(this.cpuc$overlay.createRenderable());
    }

    @Inject(method = "reload()V", at = @At("HEAD"))
    private void cpuc$rescanSubfoldersOnReload(CallbackInfo ci) {
        PackOrganizerModule module = cpuc$getEnabledModule();
        if (module != null) {
            module.scanSubfolders(this.packDir);
        }
    }

    @ModifyVariable(
        method = "filterEntries(Ljava/lang/String;Ljava/util/stream/Stream;Lnet/minecraft/client/gui/screens/packs/TransferableSelectionList;Lnet/minecraft/client/gui/screens/packs/PackSelectionModel$EntryBase;)V",
        at = @At("HEAD"),
        argsOnly = true,
        ordinal = 0
    )
    private Stream<PackSelectionModel.Entry> cpuc$applySubfolderFilter(Stream<PackSelectionModel.Entry> stream) {
        PackOrganizerModule module = cpuc$getEnabledModule();
        if (module == null || module.getActiveSubfolderFilter().isEmpty()) {
            return stream;
        }
        return stream.filter(module::matchesSubfolderFilter);
    }

    @Unique
    private PackOrganizerModule cpuc$getEnabledModule() {
        PackOrganizerModule module = PackOrganizerModule.getInstance();
        if (module == null) {
            return null;
        }
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        return module.isEffectivelyEnabled(safe) ? module : null;
    }

    @Unique
    private PackSelectionModel.Entry cpuc$getSelectedPackEntry() {
        if (this.selectedPackList == null) {
            return null;
        }
        TransferableSelectionList.Entry selected = this.selectedPackList.getSelected();
        if (selected instanceof TransferableSelectionList.PackEntry packEntry) {
            return ((PackEntryAccessor) (Object) packEntry).cpuc$getPack();
        }
        return null;
    }

    @Unique
    private void cpuc$refreshFilter() {
        String query = this.search != null ? this.search.getValue() : "";
        this.updateFilteredEntries(query);
    }
}
