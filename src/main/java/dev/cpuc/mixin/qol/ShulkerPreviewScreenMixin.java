package dev.cpuc.mixin.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.qol.ShulkerPreviewSlotLockModule;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Inventory container hooks for Minecraft 26.2 ({@link AbstractContainerScreen}):
 * <ul>
 *   <li>Renders a frosted-glass 9×3 Shulker Box container preview beside the tooltip when hovering a Shulker Box</li>
 *   <li>Blocks accidental {@code Q} / {@link ContainerInput#THROW} drops on locked hotbar slots</li>
 *   <li>Renders crisp golden lock badges on locked hotbar slots inside inventory screens</li>
 * </ul>
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ShulkerPreviewScreenMixin {
    @Shadow
    protected Slot hoveredSlot;

    @Inject(
        method = "extractTooltip(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V",
        at = @At("TAIL")
    )
    private void cpuc$renderShulkerPreviewTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (this.hoveredSlot == null || !this.hoveredSlot.hasItem()) {
            return;
        }
        ShulkerPreviewSlotLockModule module = cpuc$getModule();
        if (module == null || !module.isShulkerPreviewActive()) {
            return;
        }
        module.renderShulkerPreview(graphics, this.hoveredSlot.getItem(), mouseX, mouseY);
    }

    @Inject(
        method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$blockLockedHotbarInventoryThrow(
        Slot slot,
        int slotId,
        int button,
        ContainerInput containerInput,
        CallbackInfo ci
    ) {
        if (slot == null || containerInput != ContainerInput.THROW || !(slot.container instanceof Inventory)) {
            return;
        }
        ShulkerPreviewSlotLockModule module = cpuc$getModule();
        if (module == null) {
            return;
        }
        if (module.shouldCancelInventoryThrow(slot.getContainerSlot())) {
            ci.cancel();
        }
    }

    @Inject(
        method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
        at = @At("TAIL")
    )
    private void cpuc$renderLockedSlotBadge(
        GuiGraphicsExtractor graphics,
        Slot slot,
        int mouseX,
        int mouseY,
        CallbackInfo ci
    ) {
        if (slot == null || !(slot.container instanceof Inventory)) {
            return;
        }
        ShulkerPreviewSlotLockModule module = cpuc$getModule();
        if (module == null) {
            return;
        }
        int containerSlot = slot.getContainerSlot();
        if (containerSlot >= 0 && containerSlot < ShulkerPreviewSlotLockModule.HOTBAR_SLOTS) {
            module.renderInventorySlotBadge(graphics, slot.x, slot.y, containerSlot);
        }
    }

    @Unique
    private static ShulkerPreviewSlotLockModule cpuc$getModule() {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return null;
        }
        return cpuc.moduleManager().getByClass(ShulkerPreviewSlotLockModule.class).orElse(null);
    }
}
