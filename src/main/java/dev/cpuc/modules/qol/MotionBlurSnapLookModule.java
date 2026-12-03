package dev.cpuc.modules.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/**
 * Combines two lightweight, Sodium/Iris-safe camera utilities:
 * <ul>
 *   <li><b>SnapLook</b> (bound to {@link KeybindManager#BIND_SNAPLOOK}, default {@code V}):
 *       instant 180-degree rear-view flip while held, with a critically-damped smooth spring return on release.</li>
 *   <li><b>Subtle Motion Blur</b> (default OFF): camera angular-velocity screen-edge motion streak overlay
 *       driven by yaw/pitch velocity in the 2D HUD pass for silky turn feel without post-process FBO cost.</li>
 * </ul>
 */
public final class MotionBlurSnapLookModule extends Module {
    public static final String ID = "motion_blur_snaplook";

    private final BoolSetting snapLookEnabled;
    private final BoolSetting smoothReturn;
    private final NumberSetting returnSpeed;
    private final BoolSetting invertPitchOnFlip;
    private final BoolSetting motionBlurEnabled;
    private final NumberSetting blurIntensity;
    private final NumberSetting blurThreshold;

    // SnapLook state
    private boolean snapHeld = false;
    private boolean returning = false;
    private final SpringFloat snapYawSpring = SpringFloat.of(0.0f, 320.0f, 35.8f);
    private long lastSnapUpdateNanos = System.nanoTime();

    // Motion blur angular-velocity state
    private boolean orientationSampled = false;
    private float lastRawYaw = 0.0f;
    private float lastRawPitch = 0.0f;
    private long lastSampleNanos = System.nanoTime();
    private float smoothedYawVel = 0.0f;   // deg/s
    private float smoothedPitchVel = 0.0f; // deg/s

    public MotionBlurSnapLookModule() {
        super(
            ID,
            "SnapLook & Motion Blur",
            "Instant 180-degree rear-view SnapLook (V) with smooth spring return, plus optional subtle angular-velocity motion blur.",
            Category.CAMERA,
            true
        );

        this.snapLookEnabled = boolSetting(
            "snaplook_enabled",
            "SnapLook",
            "Flip camera 180 degrees behind you while holding the SnapLook keybind (default V).",
            true
        );
        this.smoothReturn = boolSetting(
            "smooth_return",
            "Smooth Return",
            "Spring the camera smoothly back to forward view when SnapLook is released.",
            true
        );
        this.returnSpeed = numberSetting(
            "return_speed",
            "Return Stiffness",
            "Spring stiffness controlling how fast SnapLook returns to forward view.",
            320.0, 120.0, 600.0, 20.0, ""
        );
        this.invertPitchOnFlip = boolSetting(
            "invert_pitch_on_flip",
            "Mirror Pitch",
            "Invert vertical pitch while looking behind you for natural rear-view horizon alignment.",
            false
        );
        this.motionBlurEnabled = boolSetting(
            "motion_blur_enabled",
            "Subtle Motion Blur",
            "Enable lightweight camera angular-velocity screen-edge motion blur (Iris & Sodium safe).",
            false
        );
        this.blurIntensity = numberSetting(
            "blur_intensity",
            "Blur Intensity",
            "Strength of the directional edge motion-blur streaks during fast turns.",
            0.25, 0.05, 0.85, 0.05, ""
        );
        this.blurThreshold = numberSetting(
            "blur_threshold",
            "Velocity Threshold",
            "Minimum turn speed before subtle edge motion blur activates.",
            45.0, 10.0, 180.0, 5.0, "°/s"
        );
    }

    @Override
    public void onDisable() {
        forceReset();
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    /**
     * Driven by {@link KeybindManager#BIND_SNAPLOOK} (default {@code V}, HOLD).
     */
    public void setSnapLookInputActive(boolean active) {
        if (!isModuleActive() || !snapLookEnabled.get()) {
            forceResetSnapLook();
            return;
        }
        if (active) {
            snapHeld = true;
            returning = false;
            snapYawSpring.snapTo(180.0f);
            snapYawSpring.setTarget(180.0f);
            lastSnapUpdateNanos = System.nanoTime();
        } else if (snapHeld) {
            snapHeld = false;
            if (smoothReturn.get()) {
                float k = returnSpeed.getFloat();
                float c = (float) (2.0 * Math.sqrt(k));
                snapYawSpring.setParams(k, c);
                snapYawSpring.setTarget(0.0f);
                returning = true;
                lastSnapUpdateNanos = System.nanoTime();
            } else {
                snapYawSpring.snapTo(0.0f);
                returning = false;
            }
        }
    }

    public void onClientTick(ClientTickEvent event) {
        if (!event.inWorld() || !isModuleActive()) {
            if (snapHeld || returning || orientationSampled) {
                forceReset();
            }
        }
    }

    public void forceReset() {
        forceResetSnapLook();
        orientationSampled = false;
        smoothedYawVel = 0.0f;
        smoothedPitchVel = 0.0f;
    }

    private void forceResetSnapLook() {
        snapHeld = false;
        returning = false;
        snapYawSpring.snapTo(0.0f);
    }

    public boolean isSnapLookOverrideActive() {
        if (!isModuleActive() || !snapLookEnabled.get()) {
            if (snapHeld || returning) {
                forceResetSnapLook();
            }
            return false;
        }
        return snapHeld || returning;
    }

    /**
     * Computes the current SnapLook yaw offset in degrees ({@code [0, 180]}).
     * Returns {@code 0} once the return spring settles.
     */
    public float resolveSnapYawOffset() {
        if (!isSnapLookOverrideActive()) {
            return 0.0f;
        }
        long now = System.nanoTime();
        float dt = (now - lastSnapUpdateNanos) / 1_000_000_000.0f;
        lastSnapUpdateNanos = now;
        dt = ColorMath.clamp(dt, 0.0005f, 0.05f);

        if (snapHeld) {
            return 180.0f;
        }

        float k = returnSpeed.getFloat();
        float c = (float) (2.0 * Math.sqrt(k));
        snapYawSpring.setParams(k, c);
        float offset = snapYawSpring.update(dt);

        if (Math.abs(offset) < 0.35f && snapYawSpring.isSettled(0.35f)) {
            returning = false;
            snapYawSpring.snapTo(0.0f);
            return 0.0f;
        }
        return ColorMath.clamp(offset, 0.0f, 180.0f);
    }

    public boolean shouldInvertPitch(float snapYawOffset) {
        return invertPitchOnFlip.get() && snapYawOffset > 90.0f;
    }

    /**
     * Samples the camera's unflipped player orientation each frame to compute angular velocity
     * for subtle screen-edge motion blur without snapping during SnapLook flips.
     */
    public void sampleCameraOrientation(float rawYaw, float rawPitch) {
        long now = System.nanoTime();
        if (!isModuleActive() || !motionBlurEnabled.get()) {
            orientationSampled = false;
            smoothedYawVel = 0.0f;
            smoothedPitchVel = 0.0f;
            lastSampleNanos = now;
            return;
        }

        if (!orientationSampled) {
            lastRawYaw = rawYaw;
            lastRawPitch = rawPitch;
            lastSampleNanos = now;
            orientationSampled = true;
            return;
        }

        float dt = (now - lastSampleNanos) / 1_000_000_000.0f;
        lastSampleNanos = now;
        if (dt < 0.0004f) {
            return;
        }
        float clampedDt = Math.min(dt, 0.05f);

        float dYaw = Mth.wrapDegrees(rawYaw - lastRawYaw);
        float dPitch = rawPitch - lastRawPitch;
        lastRawYaw = rawYaw;
        lastRawPitch = rawPitch;

        // Ignore instantaneous teleport/respawn jumps (> 95 deg in a single frame)
        if (Math.abs(dYaw) > 95.0f || Math.abs(dPitch) > 95.0f) {
            smoothedYawVel *= 0.5f;
            smoothedPitchVel *= 0.5f;
            return;
        }

        float instYawVel = dYaw / clampedDt;
        float instPitchVel = dPitch / clampedDt;

        // Exponential decay smoothing for silky temporal persistence
        float alpha = 1.0f - (float) Math.exp(-clampedDt * 18.0f);
        smoothedYawVel += (instYawVel - smoothedYawVel) * alpha;
        smoothedPitchVel += (instPitchVel - smoothedPitchVel) * alpha;
    }

    /**
     * Renders the subtle camera angular-velocity motion blur overlay along screen edges.
     * Pure 2D GUI pass — zero extra render targets, zero Iris/Sodium interference.
     */
    public void onHudExtract(HudExtractEvent event) {
        if (!isModuleActive() || !motionBlurEnabled.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || (mc.gui != null && mc.gui.screen() != null)) {
            return;
        }

        float speed = (float) Math.hypot(smoothedYawVel, smoothedPitchVel);
        float threshold = blurThreshold.getFloat();
        if (speed <= threshold) {
            return;
        }

        float normalized = ColorMath.clamp((speed - threshold) / 420.0f, 0.0f, 1.0f);
        float strength = normalized * blurIntensity.getFloat();
        if (strength <= 0.006f) {
            return;
        }

        GuiGraphicsExtractor gui = event.graphics();
        int screenW = event.screenWidth();
        int screenH = event.screenHeight();

        CpucClient cpuc = CpucClient.getInstance();
        Theme theme = cpuc != null && cpuc.themeManager() != null
            ? cpuc.themeManager().getRenderedTheme()
            : null;
        int tintBase = theme != null
            ? ColorMath.lerpArgb(theme.glassBaseColor(), theme.accentPrimary(), 0.22f)
            : 0xFF0E1626;
        int streakAccent = theme != null ? theme.accentPrimary() : 0xFF5EEAD4;

        float dirX = smoothedYawVel / Math.max(speed, 1.0f);
        float dirY = smoothedPitchVel / Math.max(speed, 1.0f);

        // 1. Directional horizontal edge blur feathering (stronger on the side we're turning into)
        float horizMag = Math.abs(dirX);
        if (horizMag > 0.08f) {
            float bandW = screenW * (0.09f + 0.14f * strength) * (0.45f + 0.55f * horizMag);
            float leadAlpha = strength * 0.24f * horizMag;
            float trailAlpha = strength * 0.13f * horizMag;
            float leftAlpha = dirX < 0.0f ? leadAlpha : trailAlpha;
            float rightAlpha = dirX > 0.0f ? leadAlpha : trailAlpha;

            int leftEdge = GlassRenderer.withAlpha(tintBase, leftAlpha);
            int rightEdge = GlassRenderer.withAlpha(tintBase, rightAlpha);
            int transparent = GlassRenderer.withAlpha(tintBase, 0.0f);

            GlassRenderer.drawRoundedGradient(gui, 0.0f, 0.0f, bandW, screenH, CornerRadii.ZERO, leftEdge, transparent, false);
            GlassRenderer.drawRoundedGradient(gui, screenW - bandW, 0.0f, bandW, screenH, CornerRadii.ZERO, transparent, rightEdge, false);

            // Soft luminous peripheral speed streaks
            int streakCount = 4;
            float streakAlpha = strength * 0.14f * horizMag;
            int streakHead = GlassRenderer.withAlpha(streakAccent, streakAlpha);
            int streakTail = GlassRenderer.withAlpha(streakAccent, 0.0f);
            for (int i = 0; i < streakCount; i++) {
                float frac = (i + 0.5f) / streakCount;
                float sy = screenH * (0.14f + 0.72f * frac);
                float sh = Math.max(1.25f, screenH * 0.006f);
                float sw = bandW * (0.55f + 0.35f * ((i % 2 == 0) ? 1.0f : 0.7f));
                if (dirX > 0.0f) {
                    GlassRenderer.drawRoundedGradient(gui, screenW - sw, sy, sw, sh, CornerRadii.pill(sh), streakTail, streakHead, false);
                } else {
                    GlassRenderer.drawRoundedGradient(gui, 0.0f, sy, sw, sh, CornerRadii.pill(sh), streakHead, streakTail, false);
                }
            }
        }

        // 2. Directional vertical edge blur feathering for fast flicks up/down
        float vertMag = Math.abs(dirY);
        if (vertMag > 0.10f) {
            float bandH = screenH * (0.08f + 0.12f * strength) * (0.45f + 0.55f * vertMag);
            float topAlpha = (dirY < 0.0f ? 0.22f : 0.11f) * strength * vertMag;
            float botAlpha = (dirY > 0.0f ? 0.22f : 0.11f) * strength * vertMag;
            int transparent = GlassRenderer.withAlpha(tintBase, 0.0f);

            GlassRenderer.drawRoundedGradient(gui, 0.0f, 0.0f, screenW, bandH, CornerRadii.ZERO,
                GlassRenderer.withAlpha(tintBase, topAlpha), transparent, true);
            GlassRenderer.drawRoundedGradient(gui, 0.0f, screenH - bandH, screenW, bandH, CornerRadii.ZERO,
                transparent, GlassRenderer.withAlpha(tintBase, botAlpha), true);
        }
    }

    public BoolSetting snapLookEnabled() {
        return snapLookEnabled;
    }

    public BoolSetting smoothReturn() {
        return smoothReturn;
    }

    public NumberSetting returnSpeed() {
        return returnSpeed;
    }

    public BoolSetting invertPitchOnFlip() {
        return invertPitchOnFlip;
    }

    public BoolSetting motionBlurEnabled() {
        return motionBlurEnabled;
    }

    public NumberSetting blurIntensity() {
        return blurIntensity;
    }

    public NumberSetting blurThreshold() {
        return blurThreshold;
    }

    public boolean isSnapHeld() {
        return snapHeld;
    }
}
