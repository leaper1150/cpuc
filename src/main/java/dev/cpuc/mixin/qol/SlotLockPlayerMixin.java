package dev.cpuc.mixin.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.qol.ShulkerPreviewSlotLockModule;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Cancels accidental {@code Q} / full-stack drops on locked hotbar slots
 * in Minecraft 26.2 ({@link LocalPlayer#drop(boolean)}).
 */
@Mixin(LocalPlayer.class)
public abstract class SlotLockPlayerMixin {
    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true)
    private void cpuc$cancelLockedHotbarDrop(boolean fullStack, CallbackInfoReturnable<Boolean> cir) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        ShulkerPreviewSlotLockModule module = cpuc.moduleManager().getByClass(ShulkerPreviewSlotLockModule.class).orElse(null);
        if (module == null) {
            return;
        }
        LocalPlayer self = (LocalPlayer) (Object) this;
        int selectedSlot = self.getInventory().getSelectedSlot();
        if (module.shouldCancelHotbarDrop(selectedSlot)) {
            cir.setReturnValue(false);
        }
    }
}
