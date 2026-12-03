package dev.cpuc.mixin.hud;

import dev.cpuc.modules.hud.CombatStateTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Records raw LMB and RMB mouse press events while in-world for accurate rolling 1-second CPS tracking.
 */
@Mixin(MouseHandler.class)
public abstract class MouseCpsMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(
        method = "onButton(JLnet/minecraft/client/input/MouseButtonInfo;I)V",
        at = @At("HEAD")
    )
    private void cpuc$onMouseButton(long window, MouseButtonInfo buttonInfo, int action, CallbackInfo ci) {
        if (action != GLFW.GLFW_PRESS || buttonInfo == null || this.minecraft == null) {
            return;
        }
        if (this.minecraft.getWindow() == null || window != this.minecraft.getWindow().handle()) {
            return;
        }
        if (this.minecraft.player == null || (this.minecraft.gui != null && this.minecraft.gui.screen() != null)) {
            return;
        }

        int button = buttonInfo.button();
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            CombatStateTracker.getInstance().recordLeftClick();
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            CombatStateTracker.getInstance().recordRightClick();
        }
    }
}
