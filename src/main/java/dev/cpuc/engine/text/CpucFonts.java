package dev.cpuc.engine.text;

import dev.cpuc.CpucClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2fStack;

import java.util.Locale;

/**
 * High-craft typography helpers backed by CPUC's oversampled TTF font faces in Minecraft 26.2:
 * <ul>
 *   <li>{@code cpuc:display} — Space Grotesk SemiBold (headers, titles, brand)</li>
 *   <li>{@code cpuc:display_bold} — Space Grotesk Bold (hero titles, badges)</li>
 *   <li>{@code cpuc:ui} — Inter Regular (body copy, labels, descriptions)</li>
 *   <li>{@code cpuc:ui_bold} — Inter SemiBold (section titles, active states)</li>
 *   <li>{@code cpuc:mono} — JetBrains Mono Medium (HUD metrics, FPS, coordinates, keybinds)</li>
 * </ul>
 */
public final class CpucFonts {
    public enum Face {
        DISPLAY("display"),
        DISPLAY_BOLD("display_bold"),
        UI("ui"),
        UI_BOLD("ui_bold"),
        MONO("mono");

        private final Identifier id;
        private final FontDescription description;
        private final Style style;

        Face(String path) {
            this.id = Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, path);
            this.description = new FontDescription.Resource(this.id);
            this.style = Style.EMPTY.withFont(this.description);
        }

        public Identifier id() {
            return id;
        }

        public FontDescription description() {
            return description;
        }

        public Style style() {
            return style;
        }
    }

    private CpucFonts() {
    }

    public static MutableComponent styled(Face face, String text) {
        return Component.literal(text == null ? "" : text).withStyle(face.style());
    }

    public static MutableComponent display(String text) {
        return styled(Face.DISPLAY, text);
    }

    public static MutableComponent displayBold(String text) {
        return styled(Face.DISPLAY_BOLD, text);
    }

    public static MutableComponent ui(String text) {
        return styled(Face.UI, text);
    }

    public static MutableComponent uiBold(String text) {
        return styled(Face.UI_BOLD, text);
    }

    public static MutableComponent mono(String text) {
        return styled(Face.MONO, text);
    }

    // -------------------------------------------------------------------------
    // Direct Draw Helpers
    // -------------------------------------------------------------------------

    public static void drawDisplay(GuiGraphicsExtractor gui, String text, int x, int y, int argb) {
        draw(gui, Face.DISPLAY, text, x, y, argb, false);
    }

    public static void drawDisplay(GuiGraphicsExtractor gui, String text, int x, int y, int argb, boolean shadow) {
        draw(gui, Face.DISPLAY, text, x, y, argb, shadow);
    }

    public static void drawDisplayBold(GuiGraphicsExtractor gui, String text, int x, int y, int argb) {
        draw(gui, Face.DISPLAY_BOLD, text, x, y, argb, false);
    }

    public static void drawDisplayBold(GuiGraphicsExtractor gui, String text, int x, int y, int argb, boolean shadow) {
        draw(gui, Face.DISPLAY_BOLD, text, x, y, argb, shadow);
    }

    public static void drawUi(GuiGraphicsExtractor gui, String text, int x, int y, int argb) {
        draw(gui, Face.UI, text, x, y, argb, false);
    }

    public static void drawUi(GuiGraphicsExtractor gui, String text, int x, int y, int argb, boolean shadow) {
        draw(gui, Face.UI, text, x, y, argb, shadow);
    }

    public static void drawUiBold(GuiGraphicsExtractor gui, String text, int x, int y, int argb) {
        draw(gui, Face.UI_BOLD, text, x, y, argb, false);
    }

    public static void drawUiBold(GuiGraphicsExtractor gui, String text, int x, int y, int argb, boolean shadow) {
        draw(gui, Face.UI_BOLD, text, x, y, argb, shadow);
    }

    public static void drawMono(GuiGraphicsExtractor gui, String text, int x, int y, int argb) {
        draw(gui, Face.MONO, text, x, y, argb, false);
    }

    public static void drawMono(GuiGraphicsExtractor gui, String text, int x, int y, int argb, boolean shadow) {
        draw(gui, Face.MONO, text, x, y, argb, shadow);
    }

    public static void draw(GuiGraphicsExtractor gui, Face face, String text, int x, int y, int argb, boolean shadow) {
        Font font = mcFont();
        if (font == null || text == null || text.isEmpty()) {
            return;
        }
        gui.text(font, styled(face, text), x, y, argb, shadow);
    }

    /**
     * Renders a crisp editorial tracked uppercase kicker label (e.g., {@code "CPUC // COMBAT"}).
     */
    public static void drawKicker(GuiGraphicsExtractor gui, String text, int x, int y, int argb) {
        drawKicker(gui, text, x, y, argb, 0.78f);
    }

    public static void drawKicker(GuiGraphicsExtractor gui, String text, float x, float y, int argb, float scale) {
        Font font = mcFont();
        if (font == null || text == null || text.isEmpty() || scale <= 0.01f) {
            return;
        }
        String upper = text.toUpperCase(Locale.ROOT);
        float tracking = 1.15f;
        Matrix3x2fStack pose = gui.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(scale, scale);
        float cursor = 0.0f;
        for (int i = 0; i < upper.length(); i++) {
            String ch = upper.substring(i, i + 1);
            MutableComponent comp = styled(Face.MONO, ch);
            pose.pushMatrix();
            pose.translate(cursor, 0.0f);
            gui.text(font, comp, 0, 0, argb, false);
            pose.popMatrix();
            cursor += font.width(comp) + (i + 1 < upper.length() ? tracking : 0.0f);
        }
        pose.popMatrix();
    }

    public static float kickerWidth(String text, float scale) {
        Font font = mcFont();
        if (font == null || text == null || text.isEmpty() || scale <= 0.01f) {
            return 0.0f;
        }
        String upper = text.toUpperCase(Locale.ROOT);
        float tracking = 1.15f;
        float total = 0.0f;
        for (int i = 0; i < upper.length(); i++) {
            total += font.width(styled(Face.MONO, upper.substring(i, i + 1)));
            if (i + 1 < upper.length()) {
                total += tracking;
            }
        }
        return total * scale;
    }

    /**
     * Draws text at an arbitrary float scale cleanly via {@link GuiGraphicsExtractor#pose()}.
     */
    public static void drawScaled(
            GuiGraphicsExtractor gui,
            Face face,
            String text,
            float x,
            float y,
            float scale,
            int argb,
            boolean shadow
    ) {
        Font font = mcFont();
        if (font == null || text == null || text.isEmpty() || scale <= 0.01f) {
            return;
        }
        Matrix3x2fStack pose = gui.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(scale, scale);
        gui.text(font, styled(face, text), 0, 0, argb, shadow);
        pose.popMatrix();
    }

    public static void drawScaled(
            GuiGraphicsExtractor gui,
            Face face,
            String text,
            float x,
            float y,
            float scale,
            int argb
    ) {
        drawScaled(gui, face, text, x, y, scale, argb, false);
    }

    public static void drawCentered(
            GuiGraphicsExtractor gui,
            Face face,
            String text,
            float centerX,
            float y,
            float scale,
            int argb,
            boolean shadow
    ) {
        float w = width(face, text) * scale;
        drawScaled(gui, face, text, centerX - w * 0.5f, y, scale, argb, shadow);
    }

    // -------------------------------------------------------------------------
    // Measurement Helpers
    // -------------------------------------------------------------------------

    public static int width(Face face, String text) {
        Font font = mcFont();
        if (font == null || text == null || text.isEmpty()) {
            return 0;
        }
        return font.width(styled(face, text));
    }

    public static int width(String text) {
        return width(Face.UI, text);
    }

    public static float scaledWidth(Face face, String text, float scale) {
        return width(face, text) * scale;
    }

    public static int lineHeight() {
        Font font = mcFont();
        return font != null ? font.lineHeight : 9;
    }

    private static Font mcFont() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null ? mc.font : null;
    }
}
