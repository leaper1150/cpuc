package dev.cpuc.modules.hud;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemePresets;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3x2fStack;

import java.util.Locale;

/**
 * Shared Prismatic Precision rendering, layout, color, and formatting utilities
 * for all Milestone 1 CPvP HUD modules.
 */
public final class HudRenderSupport {
    static final int COLOR_EMERALD = 0xFF34D399;
    static final int COLOR_AMBER = 0xFFF59E0B;
    static final int COLOR_CRIMSON = 0xFFF43F5E;
    static final int COLOR_GOLD = 0xFFFBBF24;
    static final int COLOR_TRACK_BG = 0xB80E1422;

    private HudRenderSupport() {
    }

    /**
     * In Minecraft 26.2, built-in item data components are only bound once a world/registry
     * session is active. Calling {@code new ItemStack(item)} on the Title Screen prior to
     * component binding throws {@code NullPointerException: Components not bound yet}.
     */
    public static boolean areItemComponentsBound(Item item) {
        return item != null && item.builtInRegistryHolder().areComponentsBound();
    }

    /**
     * Safely constructs an {@link ItemStack} only when {@code item}'s components are bound,
     * returning {@link ItemStack#EMPTY} on the Title Screen so preview widgets never crash.
     */
    public static ItemStack safeItemStack(Item item) {
        return areItemComponentsBound(item) ? new ItemStack(item) : ItemStack.EMPTY;
    }

    /**
     * Renders the Minecraft item sprite when {@code stack} is non-empty, or falls back to a
     * boutique 14x14 tinted obsidian micro-badge with a crisp 1px accent rim and centered
     * monospace 1-2 character monogram (used in Title-Screen HUD Editor previews).
     */
    public static void drawItemOrBadge(
        GuiGraphicsExtractor gui,
        ItemStack stack,
        int x,
        int y,
        String shortCode,
        int accentArgb
    ) {
        if (stack != null && !stack.isEmpty()) {
            gui.item(stack, x, y);
            return;
        }

        float bx = x + 1.0f;
        float by = y + 1.0f;
        float size = 14.0f;
        int fill = ColorMath.blendOver(0xD80A101C, ColorMath.withAlphaF(accentArgb, 0.18f));
        int border = ColorMath.withAlphaF(accentArgb, 0.80f);
        GlassRenderer.drawRoundedRect(gui, bx, by, size, size, CornerRadii.uniform(4.0f), fill, border, 1.0f);

        String code = (shortCode == null || shortCode.isBlank()) ? "•" : shortCode;
        float textScale = code.length() >= 2 ? 0.68f : 0.80f;
        float tw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, code, textScale);
        float th = CpucFonts.lineHeight() * textScale;
        int textColor = ColorMath.lerpArgb(0xFFF8FAFC, accentArgb, 0.25f);
        CpucFonts.drawScaled(
            gui,
            CpucFonts.Face.MONO,
            code,
            bx + (size - tw) * 0.5f,
            by + (size - th) * 0.5f + 0.5f,
            textScale,
            textColor,
            false
        );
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

    static void drawWarningRim(
        GuiGraphicsExtractor graphics,
        HudModule module,
        float w,
        float h,
        int rimArgb,
        float alpha,
        float borderWidth
    ) {
        if (alpha <= 0.01f) {
            return;
        }
        CornerRadii radii = cornerRadii(module);
        GlassRenderer.drawRoundedRect(
            graphics,
            0.0f,
            0.0f,
            w,
            h,
            radii,
            ColorMath.withAlphaF(rimArgb, alpha * 0.10f),
            ColorMath.withAlphaF(rimArgb, alpha),
            borderWidth
        );
    }

    static int durabilityColor(float ratio, float lowThresholdRatio, Theme theme) {
        float r = ColorMath.clamp(ratio, 0.0f, 1.0f);
        if (r <= lowThresholdRatio) {
            float t = lowThresholdRatio > 0.001f ? ColorMath.clamp(r / lowThresholdRatio, 0.0f, 1.0f) : 0.0f;
            return ColorMath.lerpArgb(COLOR_CRIMSON, COLOR_AMBER, t * 0.45f);
        }
        if (r < 0.60f) {
            float span = Math.max(0.01f, 0.60f - lowThresholdRatio);
            float t = ColorMath.clamp((r - lowThresholdRatio) / span, 0.0f, 1.0f);
            return ColorMath.lerpArgb(COLOR_AMBER, COLOR_EMERALD, t);
        }
        return ColorMath.lerpArgb(COLOR_EMERALD, theme.accentPrimary(), 0.35f);
    }

    static String toRoman(int level) {
        if (level <= 0) {
            return "";
        }
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            case 6 -> "VI";
            case 7 -> "VII";
            case 8 -> "VIII";
            case 9 -> "IX";
            case 10 -> "X";
            default -> Integer.toString(level);
        };
    }

    static String formatTicksMmSs(int ticks, boolean infinite) {
        if (infinite || ticks < 0) {
            return "∞";
        }
        int totalSeconds = Math.max(0, (ticks + 19) / 20);
        int minutes = totalSeconds / 60;
        int seconds = totalSeconds % 60;
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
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
