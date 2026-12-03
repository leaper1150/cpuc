package dev.cpuc.modules.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ColorSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;

/**
 * Customizes End Crystal visual scale, spin speed multiplier, vertical bob amplitude,
 * optional base-plate visibility, and subtle color tinting.
 */
public final class CrystalVisualsModule extends Module {
    private final NumberSetting scale;
    private final NumberSetting spinSpeed;
    private final NumberSetting bobAmplitude;
    private final BoolSetting tintEnabled;
    private final ColorSetting tintColor;
    private final NumberSetting tintStrength;
    private final BoolSetting hideBase;

    public CrystalVisualsModule() {
        super(
            "crystal_visuals",
            "Crystal Visuals",
            "Customizes End Crystal scale, spin speed, vertical bob amplitude, and subtle prismatic tint.",
            Category.VISUALS,
            true
        );

        this.scale = numberSetting(
            "scale",
            "Crystal Scale",
            "Visual scale multiplier for End Crystals (hitbox remains unchanged).",
            0.85, 0.50, 1.50, 0.05, "x"
        );
        this.spinSpeed = numberSetting(
            "spin_speed",
            "Spin Speed",
            "Rotation speed multiplier for End Crystal rings and core.",
            1.0, 0.0, 3.0, 0.10, "x"
        );
        this.bobAmplitude = numberSetting(
            "bob_amplitude",
            "Bob Amplitude",
            "Vertical floating bob amplitude multiplier (0 = stationary).",
            0.65, 0.0, 2.0, 0.05, "x"
        );
        this.tintEnabled = boolSetting(
            "tint_enabled",
            "Subtle Tint",
            "Apply a subtle color tint to End Crystal models.",
            false
        );
        this.tintColor = colorSetting(
            "tint_color",
            "Tint Color",
            "Color used when subtle crystal tint is enabled.",
            0xFFE0F2FE,
            true
        );
        this.tintStrength = numberSetting(
            "tint_strength",
            "Tint Strength",
            "Blend strength between vanilla white and the selected tint color.",
            0.35, 0.0, 1.0, 0.05, ""
        );
        this.hideBase = boolSetting(
            "hide_base",
            "Hide Bedrock Base",
            "Hide the bottom stone base plate on crystals placed over bedrock.",
            false
        );
    }

    public float getScale() {
        return scale.getFloat();
    }

    public float getSpinSpeed() {
        return spinSpeed.getFloat();
    }

    public float getBobAmplitude() {
        return bobAmplitude.getFloat();
    }

    public boolean isTintEnabled() {
        return tintEnabled.isEnabled();
    }

    public boolean isHideBase() {
        return hideBase.isEnabled();
    }

    /**
     * Resolves the packed ARGB tint color blended with white by {@code tintStrength}.
     */
    public int resolveTintArgb() {
        if (!tintEnabled.isEnabled()) {
            return 0xFFFFFFFF;
        }
        CpucClient client = CpucClient.getInstance();
        Theme theme = client != null ? client.themeManager().getRenderedTheme() : null;
        int target = ColorMath.withAlpha(tintColor.resolveColor(theme), 255);
        return ColorMath.lerpArgb(0xFFFFFFFF, target, tintStrength.getFloat());
    }

    public static CrystalVisualsModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        CrystalVisualsModule module = client.moduleManager().getByClass(CrystalVisualsModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
