package dev.cpuc.mixin.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.qol.NameProtectModule;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Masks the local player's username across Minecraft 26.2's {@link PlayerTabOverlay}
 * (player rows, header, and footer) when {@link NameProtectModule} is active.
 */
@Mixin(PlayerTabOverlay.class)
public abstract class NameProtectTabMixin {
    @Inject(
        method = "getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;",
        at = @At("RETURN"),
        cancellable = true
    )
    private void cpuc$maskTabListPlayerName(PlayerInfo info, CallbackInfoReturnable<Component> cir) {
        NameProtectModule module = cpuc$getNameProtect();
        if (module == null) {
            return;
        }
        Component original = cir.getReturnValue();
        Component masked = module.maskTabComponent(original);
        if (masked != original) {
            cir.setReturnValue(masked);
        }
    }

    @ModifyVariable(
        method = "setHeader(Lnet/minecraft/network/chat/Component;)V",
        at = @At("HEAD"),
        argsOnly = true
    )
    private Component cpuc$maskTabHeader(Component header) {
        NameProtectModule module = cpuc$getNameProtect();
        return module != null ? module.maskTabComponent(header) : header;
    }

    @ModifyVariable(
        method = "setFooter(Lnet/minecraft/network/chat/Component;)V",
        at = @At("HEAD"),
        argsOnly = true
    )
    private Component cpuc$maskTabFooter(Component footer) {
        NameProtectModule module = cpuc$getNameProtect();
        return module != null ? module.maskTabComponent(footer) : footer;
    }

    @Unique
    private static NameProtectModule cpuc$getNameProtect() {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return null;
        }
        return cpuc.moduleManager().getByClass(NameProtectModule.class).orElse(null);
    }
}
