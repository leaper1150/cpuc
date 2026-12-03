package dev.cpuc.modules.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Lowers and fades the intrusive first-person fire screen overlay so combat sightlines
 * remain crystal clear while burning.
 */
public final class LowFireModule extends Module {
    private final NumberSetting yOffset;
    private final NumberSetting fireScale;
    private final NumberSetting opacity;

    public LowFireModule() {
        super(
            "low_fire",
            "Low Fire",
            "Lowers, shrinks, and fades the first-person fire overlay to keep sightlines crystal clear.",
            Category.CLARITY,
            true
        );

        this.yOffset = numberSetting(
            "y_offset",
            "Fire Y Offset",
            "Vertical shift applied to the first-person fire overlay (more negative moves it lower).",
            -0.58, -0.95, 0.10, 0.02, ""
        );
        this.fireScale = numberSetting(
            "fire_scale",
            "Fire Height Scale",
            "Vertical height multiplier for the first-person fire flames.",
            0.72, 0.25, 1.20, 0.05, "x"
        );
        this.opacity = numberSetting(
            "opacity",
            "Fire Opacity",
            "Opacity of the first-person fire flames (0.0 hides flames completely).",
            0.75, 0.0, 1.0, 0.05, ""
        );
    }

    public float getYOffset() {
        return yOffset.getFloat();
    }

    public float getFireScale() {
        return fireScale.getFloat();
    }

    public float getOpacity() {
        return opacity.getFloat();
    }

    public static LowFireModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        LowFireModule module = client.moduleManager().getByClass(LowFireModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
