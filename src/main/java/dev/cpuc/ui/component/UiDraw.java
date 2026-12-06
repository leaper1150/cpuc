package dev.cpuc.ui.component;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.BlurManager;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Shared Prismatic Precision UI primitives, button chrome, typography truncation,
 * toast banners, and frame-clock/blur lifecycle helpers.
 */
public final class UiDraw {
    public static final int COLOR_AMBER = 0xFFFFB84D;
    public static final int COLOR_AMBER_BG = 0x38FFB84D;
    public static final int COLOR_CRIMSON = 0xFFFF4D6D;
    public static final int COLOR_EMERALD = 0xFF3CF2A8;

    private UiDraw() {
    }

    public record FrameContext(Theme theme, GlassStyle style, float dt, float elapsed) {
    }

    /**
     * Advances the global frame clock (deduplicated per frame) and refreshes the shared
     * throttled Dual-Kawase backdrop when blur is active.
     */
    public static FrameContext beginGlassScreenFrame() {
        CpucClient client = CpucClient.getInstance();
        client.advanceFrameClock();
        BlurManager blur = BlurManager.getInstance();

        Theme theme = client.themeManager().getRenderedTheme();
        boolean blurActive = theme.blurStrength() > 0.01f;
        blur.setEnabled(blurActive);
        if (blurActive) {
            blur.captureBackdrop(theme.blurStrength());
        }
        return new FrameContext(theme, CpucClient.toGlassStyle(theme), client.frameDeltaSeconds(), client.elapsedSeconds());
    }

    public static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    public static IconId categoryIcon(Category category) {
        if (category == null) {
            return IconId.SYSTEM;
        }
        return switch (category) {
            case HUD -> IconId.HUD;
            case COMBAT -> IconId.COMBAT;
            case VISUALS -> IconId.VISUALS;
            case CLARITY -> IconId.CLARITY;
            case ANIMATIONS -> IconId.ANIMATIONS;
            case CAMERA -> IconId.CAMERA;
            case CHAT_QOL -> IconId.CHAT;
            case TRAINING -> IconId.CRYSTAL;
            case SYSTEM -> IconId.SYSTEM;
        };
    }

    /**
     * Truncates text cleanly with an ellipsis so labels never overflow glass panels or badges.
     */
    public static String truncate(CpucFonts.Face face, String text, float maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 4.0f) {
            return "";
        }
        if (CpucFonts.width(face, text) <= maxWidth) {
            return text;
        }
        String ellipsis = "...";
        float ellW = CpucFonts.width(face, ellipsis);
        if (ellW >= maxWidth) {
            return "";
        }
        int lo = 0;
        int hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (CpucFonts.width(face, text.substring(0, mid)) + ellW <= maxWidth) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo <= 0 ? ellipsis : text.substring(0, lo) + ellipsis;
    }

    /**
     * Draws a delicate atmospheric vignette veil over a live world without destroying Kawase blur.
     */
    public static void drawBackdropVeil(GuiGraphicsExtractor gui, int width, int height, Theme theme, float alpha) {
        int base = ColorMath.withAlphaF(theme.glassBaseColor(), alpha);
        gui.fill(0, 0, width, height, base);
    }

    public static int scaleAlpha(int argb, float factor) {
        float f = ColorMath.clamp(factor, 0.0f, 1.0f);
        int a = Math.round(((argb >>> 24) & 0xFF) * f);
        return (Math.max(0, Math.min(255, a)) << 24) | (argb & 0x00FFFFFF);
    }

    /**
     * Renders a high-craft optical-glass button with cursor-tracked spotlight border,
     * optional procedural icon, optional primary accent fill, and Space Grotesk / Inter typography.
     */
    public static void drawGlassButton(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            String label,
            IconId icon,
            boolean hovered,
            boolean primary,
            boolean danger,
            float mouseX, float mouseY,
            Theme theme,
            GlassStyle style
    ) {
        drawGlassButton(gui, x, y, w, h, label, icon, hovered, primary, danger, mouseX, mouseY, theme, style, 1.0f);
    }

    /**
     * Renders a high-craft optical-glass button with an overall opacity multiplier {@code alpha}.
     */
    public static void drawGlassButton(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            String label,
            IconId icon,
            boolean hovered,
            boolean primary,
            boolean danger,
            float mouseX, float mouseY,
            Theme theme,
            GlassStyle style,
            float alpha
    ) {
        float a = ColorMath.clamp(alpha, 0.0f, 1.0f);
        if (a <= 0.01f) {
            return;
        }
        float r = Math.min(theme.cornerRadius() * 0.85f, h * 0.45f);
        CornerRadii radii = CornerRadii.uniform(r);

        int accent = danger ? COLOR_CRIMSON : theme.accentPrimary();
        int fill;
        int border;
        if (primary) {
            fill = GlassRenderer.mixArgb(
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.24f),
                    ColorMath.withAlphaF(theme.accentSecondary(), 0.36f),
                    hovered ? 0.85f : 0.25f
            );
            border = ColorMath.withAlphaF(theme.accentPrimary(), hovered ? 0.90f : 0.58f);
        } else if (danger) {
            fill = ColorMath.withAlphaF(0xFF1F1018, hovered ? 0.82f : 0.60f);
            border = ColorMath.withAlphaF(COLOR_CRIMSON, hovered ? 0.85f : 0.34f);
        } else {
            fill = GlassRenderer.mixArgb(
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.66f),
                    ColorMath.withAlphaF(accent, 0.20f),
                    hovered ? 0.72f : 0.08f
            );
            border = hovered
                    ? ColorMath.withAlphaF(accent, 0.62f)
                    : ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.14f, theme.borderOpacity() * 0.80f));
        }

        GlassRenderer.drawRoundedRect(gui, x, y, w, h, radii, scaleAlpha(fill, a), scaleAlpha(border, a), hovered ? 1.15f : 0.9f);

        if (primary) {
            GlassRenderer.drawRoundedGradient(
                    gui, x + 1.0f, y + 1.0f, Math.max(1.0f, w - 2.0f), Math.max(1.0f, h - 2.0f),
                    CornerRadii.uniform(Math.max(1.0f, r - 1.0f)),
                    ColorMath.withAlphaF(theme.accentPrimary(), (hovered ? 0.28f : 0.16f) * a),
                    ColorMath.withAlphaF(theme.accentSecondary(), (hovered ? 0.22f : 0.10f) * a)
            );
        }

        if (hovered && a > 0.35f) {
            GlassRenderer.drawSpotlightBorder(gui, x, y, w, h, radii, mouseX, mouseY, accent, 0.92f * a);
        }

        float iconSize = icon != null ? Math.min(12.0f, h * 0.46f) : 0.0f;
        float gap = icon != null && label != null && !label.isEmpty() ? 5.0f : 0.0f;
        CpucFonts.Face face = primary ? CpucFonts.Face.DISPLAY_BOLD : CpucFonts.Face.UI_BOLD;
        String safeLabel = label == null ? "" : truncate(face, label, Math.max(8.0f, w - iconSize - gap - 10.0f));
        float textW = CpucFonts.width(face, safeLabel);
        float totalW = iconSize + gap + textW;
        float startX = x + (w - totalW) * 0.5f;
        int textColor = scaleAlpha(
                danger && hovered ? 0xFFFFD6DE : (primary || hovered ? theme.textPrimary() : theme.textSecondary()),
                a
        );

        if (icon != null) {
            int iconCol = scaleAlpha(
                    danger ? (hovered ? COLOR_CRIMSON : ColorMath.withAlphaF(COLOR_CRIMSON, 0.85f))
                            : (primary || hovered ? theme.accentPrimary() : theme.textSecondary()),
                    a
            );
            GlassRenderer.drawProceduralIcon(gui, icon, startX, y + (h - iconSize) * 0.5f, iconSize, iconCol);
        }

        if (!safeLabel.isEmpty()) {
            int tx = Math.round(startX + iconSize + gap);
            int ty = Math.round(y + (h - CpucFonts.lineHeight()) * 0.5f + 0.5f);
            CpucFonts.draw(gui, face, safeLabel, tx, ty, textColor, false);
        }
    }

    /**
     * Renders a sleek monospace or UI pill badge (e.g., RSHIFT, [Server-Sensitive], conflicts).
     */
    public static float drawPillBadge(
            GuiGraphicsExtractor gui,
            float x, float y,
            String text,
            CpucFonts.Face face,
            int fillArgb,
            int borderArgb,
            int textArgb,
            float height
    ) {
        float textW = CpucFonts.width(face, text);
        float padX = 7.0f;
        float w = textW + padX * 2.0f;
        GlassRenderer.drawRoundedRect(gui, x, y, w, height, CornerRadii.pill(height), fillArgb, borderArgb, 0.85f);
        CpucFonts.draw(
                gui, face, text,
                Math.round(x + padX),
                Math.round(y + (height - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                textArgb, false
        );
        return w;
    }

    /**
     * Renders a floating frosted-glass toast message at the bottom-center of a screen.
     */
    public static void drawToast(
            GuiGraphicsExtractor gui,
            int screenW, int screenH,
            String message,
            boolean isError,
            float alpha,
            Theme theme,
            GlassStyle style
    ) {
        if (message == null || message.isEmpty() || alpha <= 0.02f) {
            return;
        }
        String text = truncate(CpucFonts.Face.UI_BOLD, message, Math.min(420.0f, screenW - 60.0f));
        float tw = CpucFonts.width(CpucFonts.Face.UI_BOLD, text);
        float w = tw + 34.0f;
        float h = 26.0f;
        float x = (screenW - w) * 0.5f;
        float y = screenH - h - 18.0f + (1.0f - alpha) * 8.0f;
        int accent = isError ? COLOR_CRIMSON : theme.accentPrimary();

        CornerRadii radii = CornerRadii.pill(h);
        GlassRenderer.drawGlassPanel(gui, x, y, w, h, radii, style, 0.65f, 0.25f * alpha);
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, radii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.52f * alpha),
                ColorMath.withAlphaF(accent, 0.72f * alpha),
                1.0f
        );
        GlassRenderer.drawDiamondAccent(gui, x + 13.0f, y + h * 0.5f, 6.0f, ColorMath.withAlphaF(accent, alpha));
        CpucFonts.drawUiBold(
                gui, text,
                Math.round(x + 22.0f),
                Math.round(y + (h - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                ColorMath.withAlphaF(theme.textPrimary(), alpha)
        );
    }

    /**
     * Draws a smooth 6-segment HSV rainbow hue slider bar with a crisp selection ring.
     */
    public static void drawHueBar(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            float hueDegrees
    ) {
        int[] stops = {
                0xFFFF0000, 0xFFFFFF00, 0xFF00FF00,
                0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
        };
        float segW = w / 6.0f;
        for (int i = 0; i < 6; i++) {
            float sx = x + i * segW;
            CornerRadii r = i == 0 ? CornerRadii.leftOnly(h * 0.5f)
                    : (i == 5 ? CornerRadii.rightOnly(h * 0.5f) : CornerRadii.ZERO);
            GlassRenderer.drawRoundedGradient(gui, sx, y, segW + 0.6f, h, r, stops[i], stops[i + 1], false);
        }
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, CornerRadii.pill(h),
                0, ColorMath.withAlphaF(0xFFFFFFFF, 0.30f), 0.8f
        );
        float norm = ColorMath.clamp(((hueDegrees % 360.0f) + 360.0f) % 360.0f / 360.0f, 0.0f, 1.0f);
        float kx = x + Math.max(h * 0.5f, Math.min(w - h * 0.5f, w * norm));
        int current = ColorMath.hsvToArgb(hueDegrees, 1.0f, 1.0f);
        GlassRenderer.drawCircle(gui, kx, y + h * 0.5f, h * 0.56f, current, 0xFFFFFFFF, 1.4f);
    }

    /**
     * Draws a 2D Saturation/Value color picker pad for a given hue using layered SDF gradients.
     */
    public static void drawSvPad(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            float hueDegrees, float sat, float val
    ) {
        CornerRadii r = CornerRadii.uniform(5.0f);
        int pureHue = ColorMath.hsvToArgb(hueDegrees, 1.0f, 1.0f);
        // Horizontal white -> pure hue
        GlassRenderer.drawRoundedGradient(gui, x, y, w, h, r, 0xFFFFFFFF, pureHue, false);
        // Vertical transparent -> black
        GlassRenderer.drawRoundedGradient(gui, x, y, w, h, r, 0x00000000, 0xFF000000, true);
        // Crisp rim
        GlassRenderer.drawRoundedRect(gui, x, y, w, h, r, 0, ColorMath.withAlphaF(0xFFFFFFFF, 0.28f), 0.9f);

        float cx = x + ColorMath.clamp(sat, 0.0f, 1.0f) * w;
        float cy = y + (1.0f - ColorMath.clamp(val, 0.0f, 1.0f)) * h;
        int picked = ColorMath.hsvToArgb(hueDegrees, sat, val);
        GlassRenderer.drawCircle(gui, cx, cy, 4.8f, picked, 0xFFFFFFFF, 1.4f);
        GlassRenderer.drawCircle(gui, cx, cy, 5.8f, 0, 0x88000000, 0.8f);
    }
}
