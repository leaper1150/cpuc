package dev.cpuc.mixin.visuals;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.textures.GpuTextureView;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.HitColorModule;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(OverlayTexture.class)
public abstract class OverlayTextureMixin {

    @Shadow
    @Final
    private DynamicTexture texture;

    @Unique
    private int cpuc$lastUploadedHurtPixel = HitColorModule.VANILLA_OVERLAY_PIXEL;

    @Inject(method = "getTextureView", at = @At("HEAD"))
    private void cpuc$syncHitOverlayColor(CallbackInfoReturnable<GpuTextureView> cir) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        int targetPixel = HitColorModule.resolveCurrentOverlayPixel();
        if (targetPixel == this.cpuc$lastUploadedHurtPixel) {
            return;
        }
        NativeImage pixels = this.texture.getPixels();
        if (pixels == null) {
            return;
        }
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 16; x++) {
                pixels.setPixel(x, y, targetPixel);
            }
        }
        this.texture.upload();
        this.cpuc$lastUploadedHurtPixel = targetPixel;
    }
}
