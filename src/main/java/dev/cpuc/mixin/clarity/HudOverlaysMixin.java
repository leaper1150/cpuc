package dev.cpuc.mixin.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.clarity.NoScreenOverlaysModule;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
public abstract class HudOverlaysMixin {

    @Shadow
    @Final
    private static Identifier POWDER_SNOW_OUTLINE_LOCATION;

    @Inject(method = "extractVignette", at = @At("HEAD"), cancellable = true)
    private void cpuc$cancelVignette(GuiGraphicsExtractor graphics, Entity cameraEntity, CallbackInfo ci) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        NoScreenOverlaysModule module = NoScreenOverlaysModule.getActive();
        if (module != null && module.shouldRemoveVignette()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractPortalOverlay", at = @At("HEAD"), cancellable = true)
    private void cpuc$cancelPortalOverlay(GuiGraphicsExtractor graphics, float alpha, CallbackInfo ci) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        NoScreenOverlaysModule module = NoScreenOverlaysModule.getActive();
        if (module != null && module.shouldRemovePortalOverlay()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractConfusionOverlay", at = @At("HEAD"), cancellable = true)
    private void cpuc$cancelConfusionOverlay(GuiGraphicsExtractor graphics, float alpha, CallbackInfo ci) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        NoScreenOverlaysModule module = NoScreenOverlaysModule.getActive();
        if (module != null && module.shouldRemovePortalWobble()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractTextureOverlay", at = @At("HEAD"), cancellable = true)
    private void cpuc$cancelTextureOverlay(GuiGraphicsExtractor graphics, Identifier texture, float alpha, CallbackInfo ci) {
        if (CpucClient.getInstance() == null || texture == null) {
            return;
        }
        NoScreenOverlaysModule module = NoScreenOverlaysModule.getActive();
        if (module == null) {
            return;
        }
        if (texture.equals(POWDER_SNOW_OUTLINE_LOCATION)) {
            if (module.shouldRemovePowderSnowFrost()) {
                ci.cancel();
            }
            return;
        }
        if (module.shouldRemovePumpkinBlur()) {
            ci.cancel();
        }
    }
}
