package dev.cpuc.mixin.system;

import dev.cpuc.modules.system.ScreenshotReplayModule;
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
 * Allows clicking {@code [Copy]}, {@code [Open]}, and {@code [Folder]} on the floating
 * screenshot toast whenever the mouse cursor is unlocked (e.g. chat, inventory, pause screen).
 */
@Mixin(MouseHandler.class)
public abstract class ScreenshotToastMouseMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private boolean mouseGrabbed;

    @Shadow
    public abstract double getScaledXPos(com.mojang.blaze3d.platform.Window window);

    @Shadow
    public abstract double getScaledYPos(com.mojang.blaze3d.platform.Window window);

    @Inject(
        method = "onButton(JLnet/minecraft/client/input/MouseButtonInfo;I)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$handleScreenshotToastClick(long window, MouseButtonInfo buttonInfo, int action, CallbackInfo ci) {
        if (this.mouseGrabbed || action != GLFW.GLFW_PRESS || buttonInfo == null || buttonInfo.button() != 0) {
            return;
        }
        if (this.minecraft == null || this.minecraft.getWindow() == null || window != this.minecraft.getWindow().handle()) {
            return;
        }
        ScreenshotReplayModule module = ScreenshotReplayModule.getInstance();
        if (module == null) {
            return;
        }
        double sx = this.getScaledXPos(this.minecraft.getWindow());
        double sy = this.getScaledYPos(this.minecraft.getWindow());
        if (module.handleToastClick(sx, sy)) {
            ci.cancel();
        }
    }
}
