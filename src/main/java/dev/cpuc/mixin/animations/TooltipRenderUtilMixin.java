package dev.cpuc.mixin.animations;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.animations.SmoothChatTooltipModule;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces Minecraft 26.2's vanilla tooltip background frame with CPUC's frosted
 * optical-glass card when {@link SmoothChatTooltipModule} is enabled.
 */
@Mixin(TooltipRenderUtil.class)
public abstract class TooltipRenderUtilMixin {
    @Inject(method = "extractTooltipBackground", at = @At("HEAD"), cancellable = true)
    private static void cpuc$renderGlassTooltip(
        GuiGraphicsExtractor graphics,
        int x,
        int y,
        int width,
        int height,
        Identifier spriteId,
        CallbackInfo ci
    ) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        SmoothChatTooltipModule module = cpuc.moduleManager().getByClass(SmoothChatTooltipModule.class).orElse(null);
        if (module != null && module.isGlassTooltipsActive()) {
            module.renderGlassTooltipBackground(graphics, x, y, width, height);
            ci.cancel();
        }
    }
}
