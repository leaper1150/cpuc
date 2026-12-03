package dev.cpuc.mixin.camera;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.camera.FreelookModule;
import dev.cpuc.modules.camera.SmoothZoomModule;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Camera optics &amp; orientation hooks for Minecraft 26.2 ({@link Camera}):
 * <ul>
 *   <li>Applies {@link SmoothZoomModule}'s damped-spring magnification to {@code calculateFov(float)}</li>
 *   <li>Applies {@link FreelookModule}'s decoupled 360-degree orbit rotation right before third-person pullback raycasting in {@code alignWithEntity(float)}</li>
 * </ul>
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    private Entity entity;

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
    private void cpuc$applySmoothZoomFov(float partialTick, CallbackInfoReturnable<Float> cir) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        SmoothZoomModule zoom = cpuc.moduleManager().getByClass(SmoothZoomModule.class).orElse(null);
        if (zoom == null || !zoom.isModuleActive()) {
            return;
        }
        float baseFov = cir.getReturnValue();
        float zoomed = zoom.applyZoomToFov(baseFov);
        if (Math.abs(zoomed - baseFov) > 0.001f) {
            cir.setReturnValue(zoomed);
        }
    }

    @Inject(
        method = "alignWithEntity",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/Camera;detached:Z",
            opcode = Opcodes.PUTFIELD,
            shift = At.Shift.AFTER
        )
    )
    private void cpuc$applyFreelookOrbit(float partialTick, CallbackInfo ci) {
        if (entity == null) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        FreelookModule freelook = cpuc.moduleManager().getByClass(FreelookModule.class).orElse(null);
        if (freelook == null || !freelook.isCameraOverrideActive()) {
            return;
        }
        float[] rot = freelook.resolveCameraRotation(entity.getViewYRot(partialTick), entity.getViewXRot(partialTick));
        if (rot != null) {
            this.setRotation(rot[0], rot[1]);
        }
    }
}
