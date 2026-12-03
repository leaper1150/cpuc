package dev.cpuc.modules.hud.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemePresets;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;

/**
 * Shared Prismatic Precision rendering, layout, and theme-sync utilities for Milestone 2 Extended HUD widgets.
 */
final class ExtHudSupport {
    static final int COLOR_EMERALD = 0xFF34D399;
    static final int COLOR_AMBER = 0xFFF59E0B;
    static final int COLOR_CRIMSON = 0xFFF43F5E;
    static final int COLOR_GOLD = 0xFFFBBF24;
    static final int COLOR_TRACK_BG = 0xB80E1422;

    private ExtHudSupport() {
    }

    static Theme theme() {
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.themeManager() != null) {
            return client.themeManager().getRenderedTheme();
        }
        return ThemePresets.AURORA;
    }

    static GlassStyle glassStyle() {
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.themeManager() != null) {
            return client.currentGlassStyle();
        }
        return GlassStyle.PRISM_DEFAULT;
    }

    static CornerRadii cornerRadii(HudModule module) {
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.themeManager() != null) {
            return client.cornerRadii(module);
        }
        return CornerRadii.merged(
            GlassStyle.PRISM_DEFAULT.cornerRadius(),
            module.isDockedTop(),
            module.isDockedRight(),
            module.isDockedBottom(),
            module.isDockedLeft()
        );
    }

    static float frameDelta() {
        CpucClient client = CpucClient.getInstance();
        return client != null ? client.frameDeltaSeconds() : (1.0f / 60.0f);
    }

    static float elapsedSeconds() {
        CpucClient client = CpucClient.getInstance();
        return client != null ? client.elapsedSeconds() : (System.nanoTime() / 1_000_000_000.0f);
    }

    static boolean isCompetitiveSafeMode() {
        CpucClient client = CpucClient.getInstance();
        return client != null && client.moduleManager() != null && client.moduleManager().isCompetitiveSafeMode();
    }

    static void updateSize(HudModule module, float width, float height) {
        float w = Math.max(1.0f, width);
        float h = Math.max(1.0f, height);
        if (Math.abs(module.getWidth() - w) > 0.5f || Math.abs(module.getHeight() - h) > 0.5f) {
            module.setSize(w, h);
            CpucClient client = CpucClient.getInstance();
            if (client != null) {
                client.markHudLayoutDirty();
            }
        }
    }

    static void beginTransform(GuiGraphicsExtractor graphics, HudModule module) {
        float sx = module.resolveScreenX(graphics.guiWidth());
        float sy = module.resolveScreenY(graphics.guiHeight());
        float scale = module.getScale();
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(sx, sy);
        if (Math.abs(scale - 1.0f) > 0.0005f) {
            pose.scale(scale, scale);
        }
    }

    static void endTransform(GuiGraphicsExtractor graphics) {
        graphics.pose().popMatrix();
    }

    static void drawBackdrop(
        GuiGraphicsExtractor graphics,
        HudModule module,
        float w,
        float h,
        float elevation,
        float accentGlow
    ) {
        GlassRenderer.drawGlassPanel(
            graphics,
            0.0f,
            0.0f,
            w,
            h,
            cornerRadii(module),
            glassStyle(),
            elevation,
            accentGlow
        );
    }

    static void drawHairlineDivider(GuiGraphicsExtractor graphics, float x, float y, float h) {
        GlassRenderer.drawRoundedRect(
            graphics,
            x,
            y,
            1.0f,
            Math.max(1.0f, h),
            0.5f,
            ColorMath.withAlphaF(0xFFFFFFFF, 0.14f)
        );
    }

    static void drawHorizontalHairline(GuiGraphicsExtractor graphics, float x, float y, float w) {
        GlassRenderer.drawRoundedRect(
            graphics,
            x,
            y,
            Math.max(1.0f, w),
            1.0f,
            0.5f,
            ColorMath.withAlphaF(0xFFFFFFFF, 0.12f)
        );
    }

    static String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        if (maxChars <= 1) {
            return text.substring(0, Math.max(0, maxChars));
        }
        return text.substring(0, maxChars - 1) + "…";
    }
}
