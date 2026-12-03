package dev.cpuc.mixin.qol;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.qol.NameProtectModule;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Masks the local player's username on Minecraft 26.2's scoreboard sidebar
 * (both objective header and player rows) when {@link NameProtectModule} is active.
 */
@Mixin(Hud.class)
public abstract class NameProtectHudMixin {
    @ModifyExpressionValue(
        method = "displayScoreboardSidebar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/scores/Objective;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/scores/Objective;getDisplayName()Lnet/minecraft/network/chat/Component;"
        )
    )
    private Component cpuc$maskScoreboardTitle(Component original) {
        NameProtectModule module = cpuc$getNameProtect();
        return module != null ? module.maskScoreboardComponent(original) : original;
    }

    @ModifyExpressionValue(
        method = "lambda$displayScoreboardSidebar$1(Lnet/minecraft/world/scores/Scoreboard;Lnet/minecraft/network/chat/numbers/NumberFormat;Lnet/minecraft/world/scores/PlayerScoreEntry;)Lnet/minecraft/client/gui/Hud$1DisplayEntry;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/scores/PlayerTeam;formatNameForTeam(Lnet/minecraft/world/scores/Team;Lnet/minecraft/network/chat/Component;)Lnet/minecraft/network/chat/MutableComponent;"
        )
    )
    private MutableComponent cpuc$maskScoreboardRowName(MutableComponent original) {
        NameProtectModule module = cpuc$getNameProtect();
        if (module == null || original == null) {
            return original;
        }
        Component masked = module.maskScoreboardComponent(original);
        if (masked == original) {
            return original;
        }
        return masked instanceof MutableComponent mut ? mut : masked.copy();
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
