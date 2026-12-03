package dev.cpuc.mixin.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.camera.FreelookModule;
import dev.cpuc.modules.qol.MotionBlurSnapLookModule;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Camera orientation &amp; angular-velocity hooks for Minecraft 26.2 ({@link Camera}):
 * <ul>
 *   <li>Applies {@link MotionBlurSnapLookModule}'s instant 180-degree SnapLook flip and smooth spring return</li>
 *   <li>Samples unflipped camera yaw/pitch velocity for Iris/Sodium-safe subtle edge motion blur</li>
 * </ul>
 */
@Mixin(value = Camera.class, priority = 1100)
public abstract class SnapLookCameraMixin {
    @Shadow
    private Entity entity;

    @Shadow
    private float yRot;

    @Shadow
    private float xRot;

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Unique
    private float cpuc$appliedSnapYawOffset = 0.0f;

    @Inject(
        method = "alignWithEntity(F)V",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/Camera;detached:Z",
            opcode = Opcodes.PUTFIELD,
            shift = At.Shift.AFTER
        )
    )
    private void cpuc$applySnapLookRotation(float partialTick, CallbackInfo ci) {
        this.cpuc$appliedSnapYawOffset = 0.0f;
        if (this.entity == null) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }

        // Yield cleanly if Freelook orbit is currently active
        FreelookModule freelook = cpuc.moduleManager().getByClass(FreelookModule.class).orElse(null);
        if (freelook != null && freelook.isCameraOverrideActive()) {
            return;
        }

        MotionBlurSnapLookModule snapLook = cpuc.moduleManager().getByClass(MotionBlurSnapLookModule.class).orElse(null);
        if (snapLook == null || !snapLook.isSnapLookOverrideActive()) {
            return;
        }

        float offset = snapLook.resolveSnapYawOffset();
        if (offset > 0.001f) {
            this.cpuc$appliedSnapYawOffset = offset;
            float targetPitch = snapLook.shouldInvertPitch(offset) ? -this.xRot : this.xRot;
            this.setRotation(this.yRot + offset, targetPitch);
        }
    }

    @Inject(method = "alignWithEntity(F)V", at = @At("RETURN"))
    private void cpuc$sampleMotionBlurVelocity(float partialTick, CallbackInfo ci) {
        if (this.entity == null) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        MotionBlurSnapLookModule module = cpuc.moduleManager().getByClass(MotionBlurSnapLookModule.class).orElse(null);
        if (module == null) {
            return;
        }
        // Sample orientation excluding SnapLook's instant 180-degree jump
        float baseYaw = this.yRot - this.cpuc$appliedSnapYawOffset;
        module.sampleCameraOrientation(baseYaw, this.xRot);
    }
}
