package dev.cpuc.modules.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Lowers the first-person shield viewmodel and supports custom opacity so blocking
 * never obscures center combat sightlines.
 */
public final class LowShieldModule extends Module {
    private static final ThreadLocal<Float> ACTIVE_FIRST_PERSON_SHIELD_OPACITY = ThreadLocal.withInitial(() -> 1.0f);
    private static final ThreadLocal<Boolean> RENDERING_FIRST_PERSON_SHIELD = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private final NumberSetting blockingYOffset;
    private final NumberSetting idleYOffset;
    private final NumberSetting opacity;
    private final BoolSetting onlyWhenBlocking;

    public LowShieldModule() {
        super(
            "low_shield",
            "Low Shield",
            "Lowers the first-person shield Y-offset and adjusts opacity to keep center sightlines unobstructed.",
            Category.COMBAT,
            true
        );

        this.blockingYOffset = numberSetting(
            "y_offset",
            "Blocking Y Offset",
            "Vertical offset applied to the shield while actively blocking.",
            -0.25, -0.60, 0.20, 0.01, ""
        );
        this.idleYOffset = numberSetting(
            "idle_y_offset",
            "Idle Y Offset",
            "Vertical offset applied while holding a shield without blocking.",
            -0.08, -0.50, 0.20, 0.01, ""
        );
        this.opacity = numberSetting(
            "opacity",
            "Shield Opacity",
            "First-person shield opacity (0.0 hides shield completely, 1.0 is fully opaque).",
            0.85, 0.0, 1.0, 0.05, ""
        );
        this.onlyWhenBlocking = boolSetting(
            "only_when_blocking",
            "Only When Blocking",
            "Only apply low offset and transparency while actively holding right-click to block.",
            false
        );
    }

    public float getBlockingYOffset() {
        return blockingYOffset.getFloat();
    }

    public float getIdleYOffset() {
        return idleYOffset.getFloat();
    }

    public float getOpacity() {
        return opacity.getFloat();
    }

    public boolean isOnlyWhenBlocking() {
        return onlyWhenBlocking.isEnabled();
    }

    public float resolveYOffset(boolean blocking) {
        if (blocking) {
            return getBlockingYOffset();
        }
        return isOnlyWhenBlocking() ? 0.0f : getIdleYOffset();
    }

    public float resolveOpacity(boolean blocking) {
        if (!blocking && isOnlyWhenBlocking()) {
            return 1.0f;
        }
        return getOpacity();
    }

    public static void beginFirstPersonShieldRender(float resolvedOpacity) {
        RENDERING_FIRST_PERSON_SHIELD.set(Boolean.TRUE);
        ACTIVE_FIRST_PERSON_SHIELD_OPACITY.set(resolvedOpacity);
    }

    public static void endFirstPersonShieldRender() {
        RENDERING_FIRST_PERSON_SHIELD.set(Boolean.FALSE);
        ACTIVE_FIRST_PERSON_SHIELD_OPACITY.set(1.0f);
    }

    public static boolean isRenderingFirstPersonShield() {
        return Boolean.TRUE.equals(RENDERING_FIRST_PERSON_SHIELD.get());
    }

    public static float getActiveFirstPersonShieldOpacity() {
        return ACTIVE_FIRST_PERSON_SHIELD_OPACITY.get();
    }

    public static LowShieldModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        LowShieldModule module = client.moduleManager().getByClass(LowShieldModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
