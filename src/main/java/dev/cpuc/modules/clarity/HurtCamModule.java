package dev.cpuc.modules.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Smoothly scales down Minecraft's damage camera tilt ("hurt cam") from 0.0 (zero shake)
 * to 1.0 (vanilla), defaulting to a crisp subtle 0.15x feedback multiplier.
 */
public final class HurtCamModule extends Module {
    private final NumberSetting strength;

    public HurtCamModule() {
        super(
            "hurt_cam",
            "Hurt Cam",
            "Smoothly scales first-person damage camera tilt (0.0 disables hurt cam, 1.0 is vanilla).",
            Category.CLARITY,
            true
        );

        this.strength = numberSetting(
            "strength",
            "Tilt Multiplier",
            "Multiplier applied to camera damage tilt angle.",
            0.15, 0.0, 1.0, 0.05, "x"
        );
    }

    public float getStrength() {
        return strength.getFloat();
    }

    public static HurtCamModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        HurtCamModule module = client.moduleManager().getByClass(HurtCamModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
