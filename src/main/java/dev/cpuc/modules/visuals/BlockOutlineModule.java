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
 * Custom colored (or theme-synced) block selection outline with configurable opacity,
 * line width, and optional subtle translucent face fill highlight.
 */
public final class BlockOutlineModule extends Module {
    private final ColorSetting outlineColor;
    private final NumberSetting outlineAlpha;
    private final NumberSetting lineWidth;
    private final BoolSetting faceFill;
    private final NumberSetting fillAlpha;

    public BlockOutlineModule() {
        super(
            "block_outline",
            "Block Outline",
            "Custom colored or theme-synced block selection outline with optional subtle face fill highlight.",
            Category.VISUALS,
            true
        );

        this.outlineColor = colorSetting(
            "outline_color",
            "Outline Color",
            "Color of the targeted block wireframe and optional face highlight.",
            0xFF38BDF8,
            true
        );
        this.outlineAlpha = numberSetting(
            "outline_alpha",
            "Outline Alpha",
            "Opacity of the block selection wireframe.",
            0.85, 0.0, 1.0, 0.05, ""
        );
        this.lineWidth = numberSetting(
            "line_width",
            "Line Width",
            "Thickness of the block selection outline.",
            2.5, 1.0, 6.0, 0.25, "px"
        );
        this.faceFill = boolSetting(
            "face_fill",
            "Subtle Face Fill",
            "Render a soft translucent highlight across the targeted block's faces.",
            true
        );
        this.fillAlpha = numberSetting(
            "fill_alpha",
            "Fill Alpha",
            "Opacity of the subtle block face fill highlight.",
            0.14, 0.0, 0.50, 0.02, ""
        );
    }

    public int resolveOutlineArgb() {
        CpucClient client = CpucClient.getInstance();
        Theme theme = client != null ? client.themeManager().getRenderedTheme() : null;
        int base = outlineColor.resolveColor(theme);
        return ColorMath.mulAlpha(base, outlineAlpha.getFloat());
    }

    public int resolveFillArgb() {
        CpucClient client = CpucClient.getInstance();
        Theme theme = client != null ? client.themeManager().getRenderedTheme() : null;
        int base = outlineColor.resolveColor(theme);
        return ColorMath.withAlphaF(base, ColorMath.alphaF(base) * fillAlpha.getFloat());
    }

    public float getLineWidth() {
        return lineWidth.getFloat();
    }

    public boolean isFaceFillEnabled() {
        return faceFill.isEnabled() && fillAlpha.getFloat() > 0.005f;
    }

    public float getOutlineAlpha() {
        return outlineAlpha.getFloat();
    }

    public static BlockOutlineModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        BlockOutlineModule module = client.moduleManager().getByClass(BlockOutlineModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
