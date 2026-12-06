package dev.cpuc.modules.camera;

import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.engine.anim.SpringFloat;

/**
 * Smooth damped-spring optical zoom bound to {@link KeybindManager#BIND_ZOOM} (default {@code C}).
 * Supports scroll-wheel magnification adjustment ({@code 1.5x}–{@code 8.0x}) without switching hotbar slots,
 * automatic mouse sensitivity dampening, and optional cinematic camera smoothing while zoomed.
 */
public final class SmoothZoomModule extends Module {
    public static final String ID = "smooth_zoom";

    private static final float MIN_ZOOM = 1.5f;
    private static final float MAX_ZOOM = 8.0f;

    private final NumberSetting defaultZoom;
    private final BoolSetting scrollZoom;
    private final NumberSetting scrollStep;
    private final BoolSetting resetDepthOnRelease;
    private final BoolSetting dampenSensitivity;
    private final BoolSetting cinematicCamera;
    private final NumberSetting smoothness;

    private final SpringFloat zoomSpring = SpringFloat.of(1.0f, 240.0f, 31.0f);
    private boolean zoomInputActive = false;
    private float activeTargetDepth = 3.5f;
    private long lastUpdateNanos = System.nanoTime();

    public SmoothZoomModule() {
        super(
            ID,
            "Smooth Zoom",
            "Damped-spring cinematic optics zoom with scroll-wheel depth control and automatic sensitivity dampening.",
            Category.CAMERA,
            true
        );

        this.defaultZoom = numberSetting("default_zoom", "Zoom Factor", "Default optical magnification factor.", 3.5, MIN_ZOOM, MAX_ZOOM, 0.25, "x");
        this.scrollZoom = boolSetting("scroll_zoom", "Scroll Wheel Zoom", "Use the mouse scroll wheel to fine-tune zoom depth while zoomed.", true);
        this.scrollStep = numberSetting("scroll_step", "Scroll Step", "Magnification increment per scroll wheel detent.", 0.5, 0.15, 1.5, 0.05, "x");
        this.resetDepthOnRelease = boolSetting("reset_depth", "Reset Depth On Release", "Return to the default zoom factor each time you zoom in.", true);
        this.dampenSensitivity = boolSetting("dampen_sensitivity", "Dampen Sensitivity", "Automatically lower mouse sensitivity proportionally to zoom depth while holding zoom.", true);
        this.cinematicCamera = boolSetting("cinematic_camera", "Cinematic Smoothing", "Enable smooth mouse inertia while holding zoom.", false);
        this.smoothness = numberSetting("smoothness", "Spring Stiffness", "Transition snappiness of the damped-spring FOV curve.", 240.0, 80.0, 500.0, 20.0, "");

        this.activeTargetDepth = defaultZoom.getFloat();
    }

    @Override
    public void onDisable() {
        zoomInputActive = false;
        zoomSpring.snapTo(1.0f);
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    /**
     * Driven by {@link KeybindManager#BIND_ZOOM} global state listener.
     */
    public void setZoomInputActive(boolean active) {
        if (!isModuleActive()) {
            this.zoomInputActive = false;
            return;
        }
        if (active && !this.zoomInputActive) {
            if (resetDepthOnRelease.get()) {
                this.activeTargetDepth = defaultZoom.getFloat();
            } else {
                this.activeTargetDepth = ColorMath.clamp(this.activeTargetDepth, MIN_ZOOM, MAX_ZOOM);
            }
        }
        this.zoomInputActive = active;
    }

    public boolean isZooming() {
        return isModuleActive() && zoomInputActive;
    }

    public boolean isScrollZoomConsumed() {
        return isZooming() && scrollZoom.get();
    }

    public void onMouseScroll(double verticalDelta) {
        if (!isScrollZoomConsumed() || Math.abs(verticalDelta) < 1.0e-4) {
            return;
        }
        float step = scrollStep.getFloat();
        float sign = verticalDelta > 0.0 ? 1.0f : -1.0f;
        // Exponential feel: slightly larger steps at high magnification
        float delta = sign * step * (0.75f + 0.15f * activeTargetDepth);
        activeTargetDepth = ColorMath.clamp(activeTargetDepth + delta, MIN_ZOOM, MAX_ZOOM);
    }

    /**
     * Advances the damped-spring zoom factor and applies it to Minecraft's base FOV.
     */
    public float applyZoomToFov(float baseFov) {
        long now = System.nanoTime();
        float dt = (now - lastUpdateNanos) / 1_000_000_000.0f;
        lastUpdateNanos = now;
        dt = ColorMath.clamp(dt, 0.0005f, 0.05f);

        float k = smoothness.getFloat();
        float c = (float) (2.0 * Math.sqrt(k)); // critically damped: crisp & zero overshoot
        zoomSpring.setParams(k, c);

        boolean engaged = isZooming();
        float target = engaged ? ColorMath.clamp(activeTargetDepth, MIN_ZOOM, MAX_ZOOM) : 1.0f;
        zoomSpring.setTarget(target);
        float factor = Math.max(1.0f, zoomSpring.update(dt));

        if (!engaged && Math.abs(factor - 1.0f) < 0.002f && zoomSpring.isSettled(0.002f)) {
            zoomSpring.snapTo(1.0f);
            return baseFov;
        }
        return ColorMath.clamp(baseFov / factor, 4.0f, 175.0f);
    }

    public float getCurrentZoomFactor() {
        return Math.max(1.0f, zoomSpring.getValue());
    }

    public boolean isEffectivelyZoomed() {
        return isModuleActive() && (zoomInputActive || zoomSpring.getValue() > 1.015f);
    }

    public double getSensitivityMultiplier() {
        // Restore 100% full mouse sensitivity the instant zoom key is released!
        if (!isZooming() || !dampenSensitivity.get()) {
            return 1.0;
        }
        double factor = Math.max(1.0, zoomSpring.getValue());
        return ColorMath.clampDouble(1.0 / Math.pow(factor, 0.85), 0.12, 1.0);
    }

    public boolean isCinematicSmoothingActive() {
        return isZooming() && cinematicCamera.get();
    }

    public NumberSetting defaultZoom() {
        return defaultZoom;
    }

    public BoolSetting scrollZoom() {
        return scrollZoom;
    }

    public NumberSetting scrollStep() {
        return scrollStep;
    }

    public BoolSetting resetDepthOnRelease() {
        return resetDepthOnRelease;
    }

    public BoolSetting dampenSensitivity() {
        return dampenSensitivity;
    }

    public BoolSetting cinematicCamera() {
        return cinematicCamera;
    }

    public NumberSetting smoothness() {
        return smoothness;
    }
}
