package dev.cpuc.mixin.camera;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.KeyInputEvent;
import dev.cpuc.modules.camera.FreelookModule;
import dev.cpuc.modules.camera.SmoothZoomModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.util.SmoothDouble;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mouse input hook for Minecraft 26.2 ({@link MouseHandler}):
 * <ul>
 *   <li>Forwards mouse button presses/releases to CPUC's EventBus &amp; KeybindManager</li>
 *   <li>Intercepts scroll wheel while {@link SmoothZoomModule} is active to adjust zoom depth without switching hotbar slots</li>
 *   <li>Applies {@link SmoothZoomModule} sensitivity dampening + cinematic smoothing and {@link FreelookModule} decoupled camera orbit in {@code turnPlayer}</li>
 * </ul>
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    @Shadow
    @Final
    private SmoothDouble smoothTurnX;

    @Shadow
    @Final
    private SmoothDouble smoothTurnY;

    @Unique
    private boolean cpuc$wasZoomOrFreelookActive = false;

    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void cpuc$onMouseButton(long window, MouseButtonInfo buttonInfo, int action, CallbackInfo ci) {
        if (minecraft == null || minecraft.getWindow() == null || window != minecraft.getWindow().handle()) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null || buttonInfo == null) {
            return;
        }

        boolean screenOpen = minecraft.gui != null && minecraft.gui.screen() != null;
        KeyInputEvent event = new KeyInputEvent(
            buttonInfo.button(),
            0,
            action,
            buttonInfo.modifiers(),
            true,
            screenOpen
        );
        cpuc.eventBus().post(event);
        if (event.isCancelled()) {
            ci.cancel();
            return;
        }

        cpuc.keybindManager().onKeyAction(buttonInfo.button(), action, screenOpen);
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void cpuc$onMouseScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        if (minecraft == null || minecraft.getWindow() == null || window != minecraft.getWindow().handle()) {
            return;
        }
        if (minecraft.player == null || minecraft.gui == null) {
            return;
        }
        if (minecraft.gui.screen() != null || minecraft.gui.overlay() != null) {
            return;
        }

        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }

        SmoothZoomModule zoom = cpuc.moduleManager().getByClass(SmoothZoomModule.class).orElse(null);
        if (zoom != null && zoom.isScrollZoomConsumed()) {
            double delta = Math.abs(yOffset) > 1.0e-5 ? yOffset : xOffset;
            if (Math.abs(delta) > 1.0e-5) {
                zoom.onMouseScroll(delta);
            }
            ci.cancel();
        }
    }

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void cpuc$onTurnPlayer(double movementTime, CallbackInfo ci) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null || minecraft == null || minecraft.player == null) {
            return;
        }

        FreelookModule freelook = cpuc.moduleManager().getByClass(FreelookModule.class).orElse(null);
        SmoothZoomModule zoom = cpuc.moduleManager().getByClass(SmoothZoomModule.class).orElse(null);

        boolean freelookActive = freelook != null && freelook.isOrbiting();
        boolean zoomActive = zoom != null && zoom.isZooming();
        if (!freelookActive && !zoomActive) {
            // Reset smooth camera accumulators cleanly the instant zoom/freelook ends so mouse never stays slow!
            if (cpuc$wasZoomOrFreelookActive) {
                cpuc$wasZoomOrFreelookActive = false;
                if (!minecraft.options.smoothCamera) {
                    smoothTurnX.reset();
                    smoothTurnY.reset();
                }
            }
            return;
        }
        cpuc$wasZoomOrFreelookActive = true;

        double sensBase = minecraft.options.sensitivity().get() * 0.6 + 0.2;
        double sensCube = sensBase * sensBase * sensBase;
        double sensScale = sensCube * 8.0;

        if (zoomActive) {
            sensScale *= zoom.getSensitivityMultiplier();
        }

        boolean useCinematic = minecraft.options.smoothCamera || (zoomActive && zoom.isCinematicSmoothingActive());

        if (freelookActive) {
            double rawDx = accumulatedDX;
            double rawDy = accumulatedDY;
            accumulatedDX = 0.0;
            accumulatedDY = 0.0;
            double dx;
            double dy;
            if (useCinematic) {
                dx = smoothTurnX.getNewDeltaValue(rawDx * sensScale, movementTime * sensScale);
                dy = smoothTurnY.getNewDeltaValue(rawDy * sensScale, movementTime * sensScale);
            } else {
                smoothTurnX.reset();
                smoothTurnY.reset();
                dx = rawDx * sensScale;
                dy = rawDy * sensScale;
            }
            if (minecraft.options.invertMouseX().get()) {
                dx = -dx;
            }
            if (minecraft.options.invertMouseY().get()) {
                dy = -dy;
            }
            freelook.applyMouseDelta(dx, dy);
            ci.cancel();
            return;
        }

        // Smooth Zoom active without Freelook
        if (useCinematic && !minecraft.options.smoothCamera) {
            double rawDx = accumulatedDX;
            double rawDy = accumulatedDY;
            accumulatedDX = 0.0;
            accumulatedDY = 0.0;
            double dx = smoothTurnX.getNewDeltaValue(rawDx * sensScale, movementTime * sensScale);
            double dy = smoothTurnY.getNewDeltaValue(rawDy * sensScale, movementTime * sensScale);
            if (minecraft.options.invertMouseX().get()) {
                dx = -dx;
            }
            if (minecraft.options.invertMouseY().get()) {
                dy = -dy;
            }
            minecraft.getTutorial().onMouse(dx, dy);
            minecraft.player.turn(dx, dy);
            ci.cancel();
        } else {
            double damp = zoom.getSensitivityMultiplier();
            accumulatedDX *= damp;
            accumulatedDY *= damp;
        }
    }
}
