package dev.cpuc.mixin.ui;

import dev.cpuc.ui.screen.CpucLoadingRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla's red Mojang {@link LoadingOverlay} with CPUC's Prismatic Precision
 * startup/reload overlay while preserving exact vanilla fade timing, progress smoothing,
 * underlying screen rendering during fade transitions, and overlay completion.
 * <p>
 * Safely renders a pure {@code gui.fill} obsidian {@code #070B14} geometric screen before
 * shaders and TTF fonts finish compiling, then smoothly upgrades to full optical glass.
 */
@Mixin(LoadingOverlay.class)
public abstract class LoadingOverlayMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    @Final
    private ReloadInstance reload;

    @Shadow
    @Final
    private boolean fadeIn;

    @Shadow
    private float currentProgress;

    @Shadow
    private long fadeOutStart;

    @Shadow
    private long fadeInStart;

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void cpuc$renderPrismaticLoadingOverlay(
            GuiGraphicsExtractor gui,
            int mouseX,
            int mouseY,
            float delta,
            CallbackInfo ci
    ) {
        long now = Util.getMillis();
        if (this.fadeIn && this.fadeInStart == -1L) {
            this.fadeInStart = now;
        }

        float fadeOutFrac = this.fadeOutStart > -1L ? (float) (now - this.fadeOutStart) / 1000.0F : -1.0F;
        float fadeInFrac = this.fadeInStart > -1L ? (float) (now - this.fadeInStart) / 500.0F : -1.0F;

        float bgAlpha;
        float contentAlpha;

        if (fadeOutFrac >= 1.0F) {
            if (this.minecraft.gui.screen() != null) {
                this.minecraft.gui.screen().extractRenderStateWithTooltipAndSubtitles(gui, 0, 0, delta);
            } else {
                this.minecraft.gui.hud.extractDeferredSubtitles();
            }
            float fade = 1.0F - Mth.clamp(fadeOutFrac - 1.0F, 0.0F, 1.0F);
            gui.nextStratum();
            bgAlpha = fade;
            contentAlpha = fade;
        } else if (this.fadeIn) {
            if (this.minecraft.gui.screen() != null && fadeInFrac < 1.0F) {
                this.minecraft.gui.screen().extractRenderStateWithTooltipAndSubtitles(gui, mouseX, mouseY, delta);
            } else {
                this.minecraft.gui.hud.extractDeferredSubtitles();
            }
            gui.nextStratum();
            bgAlpha = (float) Mth.clamp((double) fadeInFrac, 0.15D, 1.0D);
            contentAlpha = Mth.clamp(fadeInFrac, 0.0F, 1.0F);
        } else {
            if (this.minecraft.gameRenderer != null
                    && this.minecraft.gameRenderer.gameRenderState() != null
                    && this.minecraft.gameRenderer.gameRenderState().guiRenderState != null
                    && this.minecraft.gameRenderer.gameRenderState().guiRenderState.clearColorOverride != null) {
                ARGB.setVector4fFromARGB32(
                        this.minecraft.gameRenderer.gameRenderState().guiRenderState.clearColorOverride,
                        CpucLoadingRenderer.STARTUP_CLEAR_COLOR
                );
            }
            bgAlpha = 1.0F;
            contentAlpha = 1.0F;
        }

        float actual = this.reload.getActualProgress();
        this.currentProgress = Mth.clamp(this.currentProgress * 0.95F + actual * 0.050000012F, 0.0F, 1.0F);
        float barAlpha = fadeOutFrac < 1.0F ? 1.0F - Mth.clamp(fadeOutFrac, 0.0F, 1.0F) : 0.0F;

        CpucLoadingRenderer.renderLoadingOverlay(
                gui,
                this.minecraft,
                this.reload,
                this.currentProgress,
                bgAlpha,
                contentAlpha,
                barAlpha,
                this.fadeIn,
                mouseX,
                mouseY
        );

        if (fadeOutFrac >= 2.0F) {
            this.minecraft.gui.setOverlay(null);
        }

        ci.cancel();
    }
}
