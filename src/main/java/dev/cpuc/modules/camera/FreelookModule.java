package dev.cpuc.modules.camera;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.engine.anim.SpringFloat;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * Smooth 360-degree decoupled camera orbit while keeping player movement yaw/pitch locked.
 * Smoothly springs back to the player's actual view rotation on release.
 * <p>
 * Marked {@code serverSensitive = true} and defaults to {@code OFF}; automatically
 * disabled and restored whenever Competitive Safe Mode is enabled.
 */
public final class FreelookModule extends Module {
    public static final String ID = "freelook";
    public static final String WARNING = "Freelook is restricted on some competitive PvP networks.";

    private final BoolSetting autoThirdPerson;
    private final BoolSetting smoothReturn;
    private final NumberSetting returnSpeed;
    private final BoolSetting invertPitch;
    private final NumberSetting sensitivityMultiplier;

    private boolean orbiting = false;
    private boolean returning = false;
    private CameraType savedCameraType = null;

    // Decoupled orbit angles when actively orbiting
    private float cameraYaw = 0.0f;
    private float cameraPitch = 0.0f;

    // Relative offset springs used for silky spring-back on release
    private final SpringFloat returnYawOffset = SpringFloat.of(0.0f, 280.0f, 33.4f);
    private final SpringFloat returnPitchOffset = SpringFloat.of(0.0f, 280.0f, 33.4f);
    private long lastUpdateNanos = System.nanoTime();

    public FreelookModule() {
        super(
            ID,
            "Freelook",
            "Smooth 360-degree decoupled camera orbit without turning your character. Automatically disabled in Competitive Safe Mode.",
            Category.CAMERA,
            false,
            true,
            WARNING,
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE
        );

        this.autoThirdPerson = boolSetting("auto_third_person", "Auto Third-Person", "Switch to third-person back view while freelooking and restore on release.", true);
        this.smoothReturn = boolSetting("smooth_return", "Smooth Return", "Spring the camera smoothly back to your look direction on release.", true);
        this.returnSpeed = numberSetting("return_speed", "Return Stiffness", "Speed of the spring-back return transition.", 280.0, 100.0, 500.0, 20.0, "");
        this.invertPitch = boolSetting("invert_pitch", "Invert Pitch", "Invert vertical pitch direction while freelooking.", false);
        this.sensitivityMultiplier = numberSetting("sensitivity_mult", "Orbit Sensitivity", "Mouse sensitivity scale while orbiting.", 1.0, 0.25, 2.0, 0.05, "x");
    }

    @Override
    public void onDisable() {
        forceReset();
    }

    public boolean isModuleEffectivelyEnabled() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    /**
     * Driven by {@link KeybindManager#BIND_FREELOOK} global state listener (default {@code LALT}, HOLD).
     */
    public void setFreelookInputActive(boolean active) {
        if (!isModuleEffectivelyEnabled()) {
            forceReset();
            return;
        }
        if (active) {
            beginOrbit();
        } else {
            endOrbit();
        }
    }

    private void beginOrbit() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        if (!orbiting) {
            if (returning) {
                // Continue seamlessly from mid-return angle
                cameraYaw = mc.player.getYRot() + returnYawOffset.getValue();
                cameraPitch = Mth.clamp(mc.player.getXRot() + returnPitchOffset.getValue(), -90.0f, 90.0f);
                returning = false;
            } else {
                cameraYaw = mc.player.getYRot();
                cameraPitch = mc.player.getXRot();
                if (autoThirdPerson.get()) {
                    savedCameraType = mc.options.getCameraType();
                    if (savedCameraType != CameraType.THIRD_PERSON_BACK) {
                        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    }
                }
            }
            orbiting = true;
            lastUpdateNanos = System.nanoTime();
        }
    }

    private void endOrbit() {
        if (!orbiting) {
            return;
        }
        orbiting = false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || !smoothReturn.get()) {
            restoreCameraType();
            returning = false;
            return;
        }

        // Compute shortest angular delta from player view to current freelook orbit
        float deltaYaw = Mth.wrapDegrees(cameraYaw - mc.player.getYRot());
        float deltaPitch = Mth.clamp(cameraPitch - mc.player.getXRot(), -180.0f, 180.0f);

        float k = returnSpeed.getFloat();
        float c = (float) (2.0 * Math.sqrt(k));
        returnYawOffset.setParams(k, c);
        returnPitchOffset.setParams(k, c);
        returnYawOffset.snapTo(deltaYaw);
        returnYawOffset.setTarget(0.0f);
        returnPitchOffset.snapTo(deltaPitch);
        returnPitchOffset.setTarget(0.0f);
        returning = true;
        lastUpdateNanos = System.nanoTime();
    }

    public void forceReset() {
        orbiting = false;
        returning = false;
        returnYawOffset.snapTo(0.0f);
        returnPitchOffset.snapTo(0.0f);
        restoreCameraType();
    }

    private void restoreCameraType() {
        if (savedCameraType != null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.options != null) {
                mc.options.setCameraType(savedCameraType);
            }
            savedCameraType = null;
        }
    }

    public void onClientTick(ClientTickEvent event) {
        if (!event.inWorld() || !isModuleEffectivelyEnabled()) {
            if (orbiting || returning || savedCameraType != null) {
                forceReset();
            }
        }
    }

    /**
     * Returns true while mouse deltas should orbit the camera rather than turning the player.
     */
    public boolean isOrbiting() {
        if (!isModuleEffectivelyEnabled()) {
            if (orbiting || returning) {
                forceReset();
            }
            return false;
        }
        return orbiting;
    }

    public boolean isCameraOverrideActive() {
        if (!isModuleEffectivelyEnabled()) {
            if (orbiting || returning) {
                forceReset();
            }
            return false;
        }
        return orbiting || returning;
    }

    /**
     * Receives scaled vanilla turn deltas (same units as {@code Entity.turn(dx, dy)}) from {@code MouseHandlerMixin}.
     */
    public void applyMouseDelta(double dx, double dy) {
        if (!isOrbiting()) {
            return;
        }
        double sens = sensitivityMultiplier.getDouble();
        double pitchSign = invertPitch.get() ? -1.0 : 1.0;
        // Vanilla Entity.turn applies delta * 0.15F degrees
        cameraYaw += (float) (dx * 0.15 * sens);
        cameraPitch = Mth.clamp(cameraPitch + (float) (dy * 0.15 * sens * pitchSign), -90.0f, 90.0f);
    }

    /**
     * Computes the active camera rotation {@code [yaw, pitch]} for {@code CameraMixin}.
     * Returns {@code null} if freelook is inactive or just finished settling.
     */
    public float[] resolveCameraRotation(float playerYaw, float playerPitch) {
        if (!isCameraOverrideActive()) {
            return null;
        }

        long now = System.nanoTime();
        float dt = (now - lastUpdateNanos) / 1_000_000_000.0f;
        lastUpdateNanos = now;
        dt = ColorMath.clamp(dt, 0.0005f, 0.05f);

        if (orbiting) {
            return new float[] { cameraYaw, cameraPitch };
        }

        // Smoothly springing back to player view
        float k = returnSpeed.getFloat();
        float c = (float) (2.0 * Math.sqrt(k));
        returnYawOffset.setParams(k, c);
        returnPitchOffset.setParams(k, c);

        float yawOff = returnYawOffset.update(dt);
        float pitchOff = returnPitchOffset.update(dt);

        if (Math.abs(yawOff) < 0.35f && Math.abs(pitchOff) < 0.35f
            && returnYawOffset.isSettled(0.35f) && returnPitchOffset.isSettled(0.35f)) {
            returning = false;
            returnYawOffset.snapTo(0.0f);
            returnPitchOffset.snapTo(0.0f);
            restoreCameraType();
            return null;
        }

        return new float[] {
            playerYaw + yawOff,
            Mth.clamp(playerPitch + pitchOff, -90.0f, 90.0f)
        };
    }

    public BoolSetting autoThirdPerson() {
        return autoThirdPerson;
    }

    public BoolSetting smoothReturn() {
        return smoothReturn;
    }

    public NumberSetting returnSpeed() {
        return returnSpeed;
    }

    public BoolSetting invertPitch() {
        return invertPitch;
    }

    public NumberSetting sensitivityMultiplier() {
        return sensitivityMultiplier;
    }
}
