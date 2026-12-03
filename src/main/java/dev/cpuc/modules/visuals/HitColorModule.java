package dev.cpuc.modules.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ColorSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;

/**
 * Replaces Minecraft's vanilla red entity damage flash with a customizable RGBA or
 * theme-synced accent color and intensity slider via OverlayTexture.
 */
public final class HitColorModule extends Module {
    /** Vanilla OverlayTexture damage row color: 0xB2FF0000 (-1291911168). */
    public static final int VANILLA_OVERLAY_PIXEL = 0xB2FF0000;

    private final ColorSetting color;
    private final NumberSetting intensity;

    public HitColorModule() {
        super(
            "hit_color",
            "Hit Color",
            "Replaces the vanilla red entity damage overlay flash with a custom or theme-synced color.",
            Category.VISUALS,
            true
        );

        this.color = colorSetting(
            "color",
            "Hit Color",
            "Damage flash tint color (syncs with active theme accent by default).",
            0xFF38BDF8,
            true
        );
        this.intensity = numberSetting(
            "intensity",
            "Flash Intensity",
            "Blend strength of the damage flash (0.30 matches vanilla strength, 0.0 disables flash).",
            0.40, 0.0, 1.0, 0.05, ""
        );
    }

    public ColorSetting getColorSetting() {
        return color;
    }

    public float getIntensity() {
        return intensity.getFloat();
    }

    /**
     * Computes the exact ARGB pixel to write into Minecraft's {@code OverlayTexture} hurt rows (y = 0..7).
     * Minecraft's entity shader mixes {@code mix(overlay.rgb, frag.rgb, overlay.a)}, so alpha is inverted:
     * {@code overlay.a = 1.0 - effectiveIntensity}.
     */
    public int resolveOverlayTexturePixel() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || !isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return VANILLA_OVERLAY_PIXEL;
        }
        Theme theme = client.themeManager().getRenderedTheme();
        int resolved = color.resolveColor(theme);
        float effectiveStrength = ColorMath.clamp(ColorMath.alphaF(resolved) * intensity.getFloat(), 0.0f, 1.0f);
        int invAlpha = Math.round((1.0f - effectiveStrength) * 255.0f);
        return ColorMath.argb(invAlpha, ColorMath.red(resolved), ColorMath.green(resolved), ColorMath.blue(resolved));
    }

    public static int resolveCurrentOverlayPixel() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return VANILLA_OVERLAY_PIXEL;
        }
        HitColorModule module = client.moduleManager().getByClass(HitColorModule.class).orElse(null);
        return module != null ? module.resolveOverlayTexturePixel() : VANILLA_OVERLAY_PIXEL;
    }
}
