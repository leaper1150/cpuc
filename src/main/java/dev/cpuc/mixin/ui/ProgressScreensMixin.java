package dev.cpuc.mixin.ui;

import dev.cpuc.ui.screen.CpucLoadingRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts {@link Screen#extractRenderStateWithTooltipAndSubtitles} for vanilla's
 * {@link LevelLoadingScreen}, {@link ConnectScreen}, {@link ProgressScreen}, and
 * {@link GenericMessageScreen}, replacing their dirt/stone/raw-text rendering with CPUC's
 * Prismatic Precision frosted optical-glass loading & connecting cards.
 */
@Mixin(Screen.class)
public abstract class ProgressScreensMixin {

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("HEAD"), cancellable = true)
    private void cpuc$renderPrismaticProgressScreens(
            GuiGraphicsExtractor gui,
            int mouseX,
            int mouseY,
            float delta,
            CallbackInfo ci
    ) {
        Screen self = (Screen) (Object) this;

        if (self instanceof LevelLoadingScreen levelLoadingScreen) {
            gui.nextStratum();
            CpucLoadingRenderer.renderLevelLoadingScreen(gui, levelLoadingScreen, mouseX, mouseY, delta);
            gui.extractDeferredElements(mouseX, mouseY, delta);
            ci.cancel();
            return;
        }

        if (self instanceof ConnectScreen connectScreen) {
            gui.nextStratum();
            CpucLoadingRenderer.renderConnectScreen(gui, connectScreen, mouseX, mouseY, delta);
            gui.extractDeferredElements(mouseX, mouseY, delta);
            ci.cancel();
            return;
        }

        if (self instanceof ProgressScreen progressScreen) {
            gui.nextStratum();
            CpucLoadingRenderer.renderProgressScreen(gui, progressScreen, mouseX, mouseY, delta);
            gui.extractDeferredElements(mouseX, mouseY, delta);
            ci.cancel();
            return;
        }

        if (self instanceof GenericMessageScreen genericMessageScreen) {
            gui.nextStratum();
            CpucLoadingRenderer.renderGenericMessageScreen(gui, genericMessageScreen, mouseX, mouseY, delta);
            gui.extractDeferredElements(mouseX, mouseY, delta);
            ci.cancel();
        }
    }
}
