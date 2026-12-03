package dev.cpuc.modules.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Clean Sodium-safe & Iris-safe fullbright override via Minecraft 26.2's LightmapRenderState
 * without mutating vanilla's gamma option or config file out of bounds.
 */
public final class FullbrightModule extends Module {
    private final NumberSetting gamma;
    private final BoolSetting suppressDarkness;

    public FullbrightModule() {
        super(
            "fullbright",
            "Fullbright",
            "Clean Sodium-safe gamma and lightmap brightness override for crystal-clear cave and Nether visibility.",
            Category.CLARITY,
            true
        );

        this.gamma = numberSetting(
            "gamma",
            "Brightness Gamma",
            "Lightmap brightness override value (1.0 = vanilla bright, 12.0+ = full daylight clarity).",
            12.0, 1.0, 15.0, 0.5, ""
        );
        this.suppressDarkness = boolSetting(
            "suppress_darkness",
            "Soften Darkness Pulse",
            "Prevent Warden Darkness effect from blacking out the lightmap.",
            false
        );
    }

    public float getGamma() {
        return gamma.getFloat();
    }

    public boolean isSuppressDarkness() {
        return suppressDarkness.isEnabled();
    }

    public static FullbrightModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        FullbrightModule module = client.moduleManager().getByClass(FullbrightModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
