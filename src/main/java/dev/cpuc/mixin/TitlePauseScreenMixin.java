package dev.cpuc.mixin;

import dev.cpuc.CpucClient;
import dev.cpuc.ui.screen.CpucPauseScreen;
import dev.cpuc.ui.screen.CpucTitleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Swaps vanilla {@link TitleScreen} (when {@code customTitleScreen} is enabled) and
 * {@link PauseScreen} (unless Shift is held as an instant vanilla escape hatch) to
 * CPUC's Prismatic Precision {@link CpucTitleScreen} and {@link CpucPauseScreen}.
 */
@Mixin(Gui.class)
public abstract class TitlePauseScreenMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private boolean clientLevelTeardownInProgress;

    @Shadow
    public abstract void setScreen(Screen screen);

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void cpuc$swapTitleAndPauseScreens(Screen screen, CallbackInfo ci) {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.profileManager() == null) {
            return;
        }

        if (screen == null) {
            if (!this.clientLevelTeardownInProgress
                    && this.minecraft != null && this.minecraft.level == null
                    && client.profileManager().isCustomTitleScreen()) {
                this.setScreen(new CpucTitleScreen());
                ci.cancel();
            }
            return;
        }

        if (screen instanceof TitleScreen && !(screen instanceof CpucTitleScreen)
                && client.profileManager().isCustomTitleScreen()) {
            this.setScreen(new CpucTitleScreen());
            ci.cancel();
            return;
        }

        if (screen instanceof PauseScreen pauseScreen && pauseScreen.showsPauseMenu() && !cpuc$isShiftHeld()) {
            this.setScreen(new CpucPauseScreen());
            ci.cancel();
        }
    }

    @Unique
    private boolean cpuc$isShiftHeld() {
        if (this.minecraft == null || this.minecraft.getWindow() == null) {
            return false;
        }
        long handle = this.minecraft.getWindow().handle();
        if (handle == 0L) {
            return false;
        }
        return GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
    }
}
