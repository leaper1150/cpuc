package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemeManager;
import dev.cpuc.core.theme.ThemePresets;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Floating Prismatic Precision Theme Studio panel.
 * Can be rendered as a sleek left-floating glass overlay inside {@link ClickGuiScreen}
 * (or {@link CpucPauseScreen} / {@link CpucTitleScreen}) or opened standalone via {@link #createStandaloneScreen(Screen)}.
 */
public final class ThemePickerOverlay {
    private static final float PANEL_WIDTH = 252.0f;
    private static final float HEADER_H = 44.0f;
    private static final float PAD = 12.0f;

    private boolean visible = false;
    private final SpringFloat openSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);
    private final SpringFloat scrollSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private float targetScroll = 0.0f;
    private float maxScroll = 0.0f;

    // Last rendered bounds for hit-testing
    private float panelX;
    private float panelY;
    private float panelW;
    private float panelH;
    private float contentTop;
    private float contentHeight;

    // Interactive accent editor state (0 = Primary, 1 = Secondary, 2 = Tertiary)
    private int selectedAccentSlot = 0;
    private float cachedHue = 165.0f;
    private float cachedSat = 0.75f;
    private float cachedVal = 0.95f;
    private int cachedAccentArgb = 0;

    // Active drag target
    private enum DragTarget {
        NONE,
        HUE,
        SV_PAD,
        SLIDER_BLUR,
        SLIDER_OPACITY,
        SLIDER_GRAIN,
        SLIDER_RADIUS,
        SLIDER_BORDER,
        SLIDER_SHADOW,
        SLIDER_SHADER
    }

    private DragTarget activeDrag = DragTarget.NONE;
    private float dragRectX;
    private float dragRectY;
    private float dragRectW;
    private float dragRectH;

    // Cached interactive rects during render (scrolled coordinates)
    private float closeBtnX, closeBtnY, closeBtnS;
    private float resetBtnX, resetBtnY, resetBtnS;

    // Keyboard navigation (0..presets-1 = theme presets, presets..presets+6 = 7 glass sliders)
    private static final int SLIDER_COUNT = 7;
    private int focusIndex = -1;
    private int lastMouseX = -1;
    private int lastMouseY = -1;
    private float[] focusItemRelY = new float[24];
    private float[] focusItemH = new float[24];

    public boolean isVisible() {
        return visible;
    }

    public boolean isRendering() {
        return visible || openSpring.getValue() > 0.01f;
    }

    public float getOpenProgress() {
        return ColorMath.clamp(openSpring.getValue(), 0.0f, 1.0f);
    }

    public void setVisible(boolean visible) {
        if (this.visible != visible) {
            this.visible = visible;
            this.openSpring.setTarget(visible ? 1.0f : 0.0f);
            if (!visible) {
                this.activeDrag = DragTarget.NONE;
                this.focusIndex = -1;
                CpucClient.getInstance().saveActiveProfileQuietly();
            } else {
                this.focusIndex = -1;
                this.lastMouseX = -1;
                this.lastMouseY = -1;
                syncHsvFromActiveSlot();
            }
        }
    }

    public void toggle() {
        setVisible(!visible);
    }

    public void focusActivePreset() {
        if (!visible) {
            return;
        }
        String activeId = CpucClient.getInstance().themeManager().getTargetTheme().id();
        List<Theme> presets = ThemePresets.all();
        int idx = 0;
        for (int i = 0; i < presets.size(); i++) {
            if (presets.get(i).id().equals(activeId)) {
                idx = i;
                break;
            }
        }
        this.focusIndex = idx;
        ensureFocusedVisible();
    }

    private void syncHsvFromActiveSlot() {
        Theme target = CpucClient.getInstance().themeManager().getTargetTheme();
        int argb = getSlotColor(target, selectedAccentSlot);
        if (argb != cachedAccentArgb) {
            float[] hsv = ColorMath.argbToHsv(argb);
            cachedHue = hsv[0];
            cachedSat = hsv[1];
            cachedVal = hsv[2];
            cachedAccentArgb = argb;
        }
    }

    private static int getSlotColor(Theme theme, int slot) {
        return switch (slot) {
            case 1 -> theme.accentSecondary();
            case 2 -> theme.accentTertiary();
            default -> theme.accentPrimary();
        };
    }

    private void applySlotColor(int argb) {
        ThemeManager tm = CpucClient.getInstance().themeManager();
        cachedAccentArgb = argb;
        switch (selectedAccentSlot) {
            case 1 -> tm.setAccentSecondary(argb);
            case 2 -> tm.setAccentTertiary(argb);
            default -> tm.setAccentPrimary(argb);
        }
    }

    public void render(
            GuiGraphicsExtractor gui,
            int screenW, int screenH,
            float anchorX, float anchorY, float maxHeight,
            int mouseX, int mouseY,
            float dt,
            Theme theme,
            GlassStyle style
    ) {
        openSpring.setTarget(visible ? 1.0f : 0.0f);
        float progress = ColorMath.clamp(openSpring.update(dt), 0.0f, 1.0f);
        if (progress <= 0.008f) {
            return;
        }
        scrollSpring.setTarget(targetScroll);
        float scroll = scrollSpring.update(dt);

        if (visible && lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            focusIndex = -1;
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        panelW = Math.min(PANEL_WIDTH, screenW - 24.0f);
        panelH = Math.min(Math.max(240.0f, maxHeight), screenH - 24.0f);
        float targetX = ColorMath.clamp(anchorX, 12.0f, Math.max(12.0f, screenW - panelW - 12.0f));
        float targetY = ColorMath.clamp(anchorY, 12.0f, Math.max(12.0f, screenH - panelH - 12.0f));

        // Smooth glide from left edge
        panelX = targetX - (1.0f - progress) * 26.0f;
        panelY = targetY;

        CornerRadii panelRadii = CornerRadii.uniform(Math.max(10.0f, theme.cornerRadius() + 2.0f));
        GlassRenderer.drawGlassPanel(gui, panelX, panelY, panelW, panelH, panelRadii, style, 0.85f, 0.18f * progress);
        GlassRenderer.drawRoundedRect(
                gui, panelX, panelY, panelW, panelH, panelRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.86f * progress),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.42f * progress),
                1.05f
        );

        // Header
        CpucFonts.drawKicker(gui, "CPUC // THEMES", panelX + PAD, panelY + 10.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), progress), 0.72f);
        CpucFonts.drawDisplayBold(gui, "Theme Studio", Math.round(panelX + PAD), Math.round(panelY + 21.0f),
                ColorMath.withAlphaF(theme.textPrimary(), progress));

        // Header utility buttons (Reset & Close)
        closeBtnS = 18.0f;
        closeBtnX = panelX + panelW - PAD - closeBtnS;
        closeBtnY = panelY + 13.0f;
        resetBtnS = 18.0f;
        resetBtnX = closeBtnX - resetBtnS - 5.0f;
        resetBtnY = closeBtnY;

        boolean hoverReset = visible && UiDraw.isInside(mouseX, mouseY, resetBtnX, resetBtnY, resetBtnS, resetBtnS);
        boolean hoverClose = visible && UiDraw.isInside(mouseX, mouseY, closeBtnX, closeBtnY, closeBtnS, closeBtnS);

        drawIconPill(gui, resetBtnX, resetBtnY, resetBtnS, IconId.RESET, hoverReset, false, theme, progress);
        drawIconPill(gui, closeBtnX, closeBtnY, closeBtnS, IconId.CLOSE, hoverClose, true, theme, progress);

        // Header divider
        GlassRenderer.drawRoundedRect(
                gui, panelX + PAD, panelY + HEADER_H - 1.0f, panelW - PAD * 2.0f, 1.0f,
                0.5f, ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * progress)
        );

        // Scrollable content area
        contentTop = panelY + HEADER_H + 4.0f;
        contentHeight = panelH - HEADER_H - 12.0f;
        int scX0 = Math.round(panelX + 2.0f);
        int scY0 = Math.round(contentTop);
        int scX1 = Math.round(panelX + panelW - 2.0f);
        int scY1 = Math.round(contentTop + contentHeight);

        gui.enableScissor(scX0, scY0, scX1, scY1);

        float curY = contentTop - scroll + 4.0f;
        float innerW = panelW - PAD * 2.0f - 4.0f;
        float leftX = panelX + PAD;

        // 1. Presets 2-column grid (all 10 ThemePresets)
        CpucFonts.drawKicker(gui, "PRESETS", leftX, curY, ColorMath.withAlphaF(theme.textMuted(), progress), 0.70f);
        curY += 12.0f;

        Theme targetTheme = CpucClient.getInstance().themeManager().getTargetTheme();
        String activeId = targetTheme.id();
        List<Theme> presets = ThemePresets.all();
        int presetCount = presets.size();
        int totalFocusable = presetCount + SLIDER_COUNT;
        if (focusItemRelY.length < totalFocusable) {
            focusItemRelY = new float[totalFocusable];
            focusItemH = new float[totalFocusable];
        }
        float gap = 7.0f;
        float cardW = (innerW - gap) * 0.5f;
        float cardH = 36.0f;

        for (int i = 0; i < presetCount; i++) {
            Theme preset = presets.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = leftX + col * (cardW + gap);
            float cy = curY + row * (cardH + gap);
            focusItemRelY[i] = (cy + scroll) - contentTop;
            focusItemH[i] = cardH;

            boolean isActive = preset.id().equals(activeId);
            boolean focused = visible && focusIndex == i;
            boolean hovered = visible && UiDraw.isInside(mouseX, mouseY, cx, cy, cardW, cardH)
                    && UiDraw.isInside(mouseX, mouseY, scX0, scY0, scX1 - scX0, scY1 - scY0);

            CornerRadii cr = CornerRadii.uniform(Math.min(8.0f, theme.cornerRadius()));
            int fill = ColorMath.withAlphaF(preset.glassBaseColor(), (isActive ? 0.90f : 0.78f) * progress);
            int border = isActive
                    ? ColorMath.withAlphaF(preset.accentPrimary(), 0.92f * progress)
                    : ColorMath.withAlphaF(0xFFFFFFFF, (hovered ? 0.34f : 0.14f) * progress);

            GlassRenderer.drawRoundedRect(gui, cx, cy, cardW, cardH, cr, fill, border, isActive ? 1.25f : 0.85f);
            if (hovered) {
                GlassRenderer.drawSpotlightBorder(gui, cx, cy, cardW, cardH, cr, mouseX, mouseY, preset.accentPrimary(), 0.85f);
            }
            if (focused) {
                ClickGuiScreen.drawFocusRing(gui, cx, cy, cardW, cardH, cr, theme, progress);
            }

            // Multi-stop gradient preview bar (Primary -> Secondary + Tertiary diamond glint)
            float swX = cx + 6.0f;
            float swY = cy + 6.0f;
            float swW = cardW - 12.0f;
            float swH = 9.0f;
            GlassRenderer.drawRoundedGradient(
                    gui, swX, swY, swW, swH, CornerRadii.pill(swH),
                    ColorMath.withAlphaF(preset.accentPrimary(), progress),
                    ColorMath.withAlphaF(preset.accentSecondary(), progress),
                    false
            );
            GlassRenderer.drawDiamondAccent(
                    gui, swX + swW - 6.0f, swY + swH * 0.5f, 5.5f,
                    ColorMath.withAlphaF(preset.accentTertiary(), progress)
            );

            // Preset name + active chamfered micro-diamond
            float labelX = cx + 7.0f;
            if (isActive) {
                GlassRenderer.drawDiamondAccent(
                        gui, cx + 9.0f, cy + 25.0f, 4.8f,
                        ColorMath.withAlphaF(preset.accentPrimary(), progress)
                );
                labelX += 8.0f;
            }
            String pName = UiDraw.truncate(CpucFonts.Face.UI_BOLD, preset.name(), cardW - (labelX - cx) - 5.0f);
            CpucFonts.drawUiBold(
                    gui, pName, Math.round(labelX), Math.round(cy + 20.5f),
                    ColorMath.withAlphaF(isActive ? theme.textPrimary() : theme.textSecondary(), progress)
            );
        }

        int presetRows = (presets.size() + 1) / 2;
        curY += presetRows * (cardH + gap) + 8.0f;

        // 2. Custom Accents (Primary / Secondary / Tertiary + live HSV picker)
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, innerW, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.10f * progress)
        );
        curY += 8.0f;

        CpucFonts.drawKicker(gui, "CUSTOM ACCENTS", leftX, curY, ColorMath.withAlphaF(theme.textMuted(), progress), 0.70f);
        syncHsvFromActiveSlot();
        String hexLabel = ColorMath.toHexRgb(getSlotColor(targetTheme, selectedAccentSlot));
        float hexW = CpucFonts.width(CpucFonts.Face.MONO, hexLabel);
        CpucFonts.drawMono(
                gui, hexLabel, Math.round(leftX + innerW - hexW), Math.round(curY - 1.5f),
                ColorMath.withAlphaF(theme.textSecondary(), progress)
        );
        curY += 13.0f;

        String[] slotLabels = {"Primary", "Secondary", "Tertiary"};
        float slotGap = 5.0f;
        float slotW = (innerW - slotGap * 2.0f) / 3.0f;
        float slotH = 22.0f;
        for (int s = 0; s < 3; s++) {
            float sx = leftX + s * (slotW + slotGap);
            int slotCol = getSlotColor(targetTheme, s);
            boolean activeSlot = selectedAccentSlot == s;
            CornerRadii sr = CornerRadii.uniform(6.0f);
            GlassRenderer.drawRoundedRect(
                    gui, sx, curY, slotW, slotH, sr,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.72f * progress),
                    activeSlot ? ColorMath.withAlphaF(slotCol, 0.95f * progress) : ColorMath.withAlphaF(0xFFFFFFFF, 0.16f * progress),
                    activeSlot ? 1.25f : 0.8f
            );
            GlassRenderer.drawCircle(gui, sx + 7.5f, curY + slotH * 0.5f, 3.5f,
                    ColorMath.withAlphaF(slotCol, progress), ColorMath.withAlphaF(0xFFFFFFFF, 0.5f * progress), 0.8f);
            float labelScale = 0.78f;
            float maxLabelW = Math.max(8.0f, (slotW - 16.5f) / labelScale);
            String shortLbl = UiDraw.truncate(CpucFonts.Face.UI, slotLabels[s], maxLabelW);
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI, shortLbl, sx + 13.5f, curY + 7.2f, labelScale,
                    ColorMath.withAlphaF(activeSlot ? theme.textPrimary() : theme.textSecondary(), progress));
        }
        curY += slotH + 8.0f;

        // Compact HSV SV-pad + Hue bar for active accent slot
        float svH = 54.0f;
        UiDraw.drawSvPad(gui, leftX, curY, innerW, svH, cachedHue, cachedSat, cachedVal);
        curY += svH + 7.0f;

        float hueH = 10.0f;
        UiDraw.drawHueBar(gui, leftX, curY, innerW, hueH, cachedHue);
        curY += hueH + 12.0f;

        // 3. Glass & Shader Sliders
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, innerW, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.10f * progress)
        );
        curY += 8.0f;
        CpucFonts.drawKicker(gui, "OPTICAL GLASS", leftX, curY, ColorMath.withAlphaF(theme.textMuted(), progress), 0.70f);
        curY += 13.0f;

        curY = drawThemeSlider(gui, leftX, curY, innerW, "Blur Strength",
                normalize(targetTheme.blurStrength(), Theme.MIN_BLUR_STRENGTH, Theme.MAX_BLUR_STRENGTH),
                String.format(Locale.ROOT, "%.0f%%", targetTheme.blurStrength() * 100.0f),
                DragTarget.SLIDER_BLUR, presetCount, scroll, mouseX, mouseY, scX0, scY0, scX1, scY1, theme, style, progress);

        curY = drawThemeSlider(gui, leftX, curY, innerW, "Glass Opacity",
                normalize(targetTheme.glassOpacity(), Theme.MIN_GLASS_OPACITY, Theme.MAX_GLASS_OPACITY),
                String.format(Locale.ROOT, "%.0f%%", targetTheme.glassOpacity() * 100.0f),
                DragTarget.SLIDER_OPACITY, presetCount + 1, scroll, mouseX, mouseY, scX0, scY0, scX1, scY1, theme, style, progress);

        curY = drawThemeSlider(gui, leftX, curY, innerW, "Film Grain",
                normalize(targetTheme.grainIntensity(), Theme.MIN_GRAIN_INTENSITY, Theme.MAX_GRAIN_INTENSITY),
                String.format(Locale.ROOT, "%.1f%%", targetTheme.grainIntensity() * 100.0f),
                DragTarget.SLIDER_GRAIN, presetCount + 2, scroll, mouseX, mouseY, scX0, scY0, scX1, scY1, theme, style, progress);

        curY = drawThemeSlider(gui, leftX, curY, innerW, "Corner Radius",
                normalize(targetTheme.cornerRadius(), Theme.MIN_CORNER_RADIUS, Theme.MAX_CORNER_RADIUS),
                String.format(Locale.ROOT, "%.0fpx", targetTheme.cornerRadius()),
                DragTarget.SLIDER_RADIUS, presetCount + 3, scroll, mouseX, mouseY, scX0, scY0, scX1, scY1, theme, style, progress);

        curY = drawThemeSlider(gui, leftX, curY, innerW, "Border Opacity",
                normalize(targetTheme.borderOpacity(), Theme.MIN_BORDER_OPACITY, Theme.MAX_BORDER_OPACITY),
                String.format(Locale.ROOT, "%.0f%%", targetTheme.borderOpacity() * 100.0f),
                DragTarget.SLIDER_BORDER, presetCount + 4, scroll, mouseX, mouseY, scX0, scY0, scX1, scY1, theme, style, progress);

        curY = drawThemeSlider(gui, leftX, curY, innerW, "Drop Shadow",
                normalize(targetTheme.shadowOpacity(), Theme.MIN_SHADOW_OPACITY, Theme.MAX_SHADOW_OPACITY),
                String.format(Locale.ROOT, "%.0f%%", targetTheme.shadowOpacity() * 100.0f),
                DragTarget.SLIDER_SHADOW, presetCount + 5, scroll, mouseX, mouseY, scX0, scY0, scX1, scY1, theme, style, progress);

        curY = drawThemeSlider(gui, leftX, curY, innerW, "Card Shader",
                normalize(targetTheme.cardShaderIntensity(), Theme.MIN_CARD_SHADER_INTENSITY, Theme.MAX_CARD_SHADER_INTENSITY),
                String.format(Locale.ROOT, "%.0f%%", targetTheme.cardShaderIntensity() * 100.0f),
                DragTarget.SLIDER_SHADER, presetCount + 6, scroll, mouseX, mouseY, scX0, scY0, scX1, scY1, theme, style, progress);

        float totalContentH = (curY + scroll) - contentTop + 8.0f;
        maxScroll = Math.max(0.0f, totalContentH - contentHeight);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);

        gui.disableScissor();

        // Thin glass scrollbar indicator
        if (maxScroll > 1.0f) {
            float barX = panelX + panelW - 5.5f;
            float barH = Math.max(24.0f, (contentHeight / totalContentH) * contentHeight);
            float barY = contentTop + (scroll / maxScroll) * (contentHeight - barH);
            GlassRenderer.drawRoundedRect(
                    gui, barX, barY, 2.5f, barH, 1.25f,
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.55f * progress)
            );
        }
    }

    private float drawThemeSlider(
            GuiGraphicsExtractor gui,
            float x, float y, float w,
            String label,
            float norm,
            String valueText,
            DragTarget dragTarget,
            int itemIndex,
            float scroll,
            int mouseX, int mouseY,
            int scX0, int scY0, int scX1, int scY1,
            Theme theme, GlassStyle style, float progress
    ) {
        if (itemIndex >= 0 && itemIndex < focusItemRelY.length) {
            focusItemRelY[itemIndex] = (y + scroll) - contentTop - 2.0f;
            focusItemH[itemIndex] = 28.0f;
        }
        boolean focused = visible && focusIndex == itemIndex;
        if (focused) {
            ClickGuiScreen.drawFocusRing(gui, x - 3.0f, y - 2.0f, w + 6.0f, 28.0f, CornerRadii.uniform(6.0f), theme, progress);
        }
        CpucFonts.drawUi(gui, label, Math.round(x), Math.round(y),
                ColorMath.withAlphaF(focused ? theme.textPrimary() : theme.textSecondary(), progress));
        float vw = CpucFonts.width(CpucFonts.Face.MONO, valueText);
        CpucFonts.drawMono(gui, valueText, Math.round(x + w - vw), Math.round(y),
                ColorMath.withAlphaF(theme.accentPrimary(), progress));

        float sliderY = y + 11.0f;
        float sliderH = 14.0f;
        boolean hovered = focused || activeDrag == dragTarget || (visible
                && UiDraw.isInside(mouseX, mouseY, x, sliderY, w, sliderH)
                && UiDraw.isInside(mouseX, mouseY, scX0, scY0, scX1 - scX0, scY1 - scY0));
        GlassRenderer.drawSlider(gui, x, sliderY, w, sliderH, norm, hovered, style);
        return y + 30.0f;
    }

    private static void drawIconPill(
            GuiGraphicsExtractor gui,
            float x, float y, float size,
            IconId icon, boolean hovered, boolean danger,
            Theme theme, float progress
    ) {
        int accent = danger ? UiDraw.COLOR_CRIMSON : theme.accentPrimary();
        int fill = ColorMath.withAlphaF(theme.glassBaseColor(), (hovered ? 0.84f : 0.55f) * progress);
        int border = hovered
                ? ColorMath.withAlphaF(accent, 0.78f * progress)
                : ColorMath.withAlphaF(0xFFFFFFFF, 0.16f * progress);
        GlassRenderer.drawRoundedRect(gui, x, y, size, size, CornerRadii.uniform(5.0f), fill, border, 0.9f);
        GlassRenderer.drawProceduralIcon(
                gui, icon, x + 4.0f, y + 4.0f, size - 8.0f,
                ColorMath.withAlphaF(hovered ? accent : theme.textSecondary(), progress)
        );
    }

    public boolean mouseClicked(MouseButtonEvent event) {
        if (!visible) {
            return false;
        }
        focusIndex = -1;
        double mx = event.x();
        double my = event.y();
        if (event.button() != 0) {
            return UiDraw.isInside(mx, my, panelX, panelY, panelW, panelH);
        }

        // Click outside panel dismisses overlay
        if (!UiDraw.isInside(mx, my, panelX, panelY, panelW, panelH)) {
            setVisible(false);
            CpucClient.getInstance().playTactileClick(0.95f);
            return true;
        }

        // Header buttons
        if (UiDraw.isInside(mx, my, closeBtnX, closeBtnY, closeBtnS, closeBtnS)) {
            setVisible(false);
            CpucClient.getInstance().playTactileClick(0.95f);
            return true;
        }
        if (UiDraw.isInside(mx, my, resetBtnX, resetBtnY, resetBtnS, resetBtnS)) {
            CpucClient.getInstance().themeManager().applyPreset(ThemePresets.defaultPreset());
            syncHsvFromActiveSlot();
            CpucClient.getInstance().playTactileClick(1.1f);
            return true;
        }

        if (!UiDraw.isInside(mx, my, panelX, contentTop, panelW, contentHeight)) {
            return true;
        }

        float scroll = scrollSpring.getValue();
        float curY = contentTop - scroll + 4.0f;
        float innerW = panelW - PAD * 2.0f - 4.0f;
        float leftX = panelX + PAD;

        // 1. Presets hit-test
        curY += 12.0f;
        List<Theme> presets = ThemePresets.all();
        float gap = 7.0f;
        float cardW = (innerW - gap) * 0.5f;
        float cardH = 36.0f;
        for (int i = 0; i < presets.size(); i++) {
            int col = i % 2;
            int row = i / 2;
            float cx = leftX + col * (cardW + gap);
            float cy = curY + row * (cardH + gap);
            if (UiDraw.isInside(mx, my, cx, cy, cardW, cardH)) {
                CpucClient.getInstance().themeManager().applyPreset(presets.get(i));
                syncHsvFromActiveSlot();
                CpucClient.getInstance().playTactileClick(1.25f);
                return true;
            }
        }
        int presetRows = (presets.size() + 1) / 2;
        curY += presetRows * (cardH + gap) + 8.0f;

        // 2. Accent slot pills
        curY += 8.0f + 13.0f;
        float slotGap = 5.0f;
        float slotW = (innerW - slotGap * 2.0f) / 3.0f;
        float slotH = 22.0f;
        for (int s = 0; s < 3; s++) {
            float sx = leftX + s * (slotW + slotGap);
            if (UiDraw.isInside(mx, my, sx, curY, slotW, slotH)) {
                selectedAccentSlot = s;
                cachedAccentArgb = 0;
                syncHsvFromActiveSlot();
                CpucClient.getInstance().playTactileClick(1.18f);
                return true;
            }
        }
        curY += slotH + 8.0f;

        // SV Pad
        float svH = 54.0f;
        if (UiDraw.isInside(mx, my, leftX, curY, innerW, svH)) {
            activeDrag = DragTarget.SV_PAD;
            dragRectX = leftX;
            dragRectY = curY;
            dragRectW = innerW;
            dragRectH = svH;
            applyDrag(mx, my);
            return true;
        }
        curY += svH + 7.0f;

        // Hue Bar
        float hueH = 10.0f;
        if (UiDraw.isInside(mx, my, leftX, curY - 3.0f, innerW, hueH + 6.0f)) {
            activeDrag = DragTarget.HUE;
            dragRectX = leftX;
            dragRectY = curY;
            dragRectW = innerW;
            dragRectH = hueH;
            applyDrag(mx, my);
            return true;
        }
        curY += hueH + 12.0f;

        // 3. Glass Sliders
        curY += 8.0f + 13.0f;
        DragTarget[] sliderTargets = {
                DragTarget.SLIDER_BLUR,
                DragTarget.SLIDER_OPACITY,
                DragTarget.SLIDER_GRAIN,
                DragTarget.SLIDER_RADIUS,
                DragTarget.SLIDER_BORDER,
                DragTarget.SLIDER_SHADOW,
                DragTarget.SLIDER_SHADER
        };
        for (DragTarget dtTarget : sliderTargets) {
            float sliderY = curY + 11.0f;
            float sliderH = 14.0f;
            if (UiDraw.isInside(mx, my, leftX - 4.0f, sliderY - 2.0f, innerW + 8.0f, sliderH + 4.0f)) {
                activeDrag = dtTarget;
                dragRectX = leftX;
                dragRectY = sliderY;
                dragRectW = innerW;
                dragRectH = sliderH;
                applyDrag(mx, my);
                CpucClient.getInstance().playTactileClick(1.30f);
                return true;
            }
            curY += 30.0f;
        }

        return true;
    }

    public boolean mouseDragged(MouseButtonEvent event) {
        if (!visible || activeDrag == DragTarget.NONE) {
            return false;
        }
        applyDrag(event.x(), event.y());
        return true;
    }

    public boolean mouseReleased(MouseButtonEvent event) {
        if (activeDrag != DragTarget.NONE) {
            activeDrag = DragTarget.NONE;
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (!visible || !UiDraw.isInside(mouseX, mouseY, panelX, panelY, panelW, panelH)) {
            return false;
        }
        targetScroll = ColorMath.clamp(targetScroll - (float) scrollY * 22.0f, 0.0f, maxScroll);
        return true;
    }

    public boolean keyPressed(KeyEvent event) {
        if (!visible) {
            return false;
        }
        int key = event.key();
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            setVisible(false);
            CpucClient.getInstance().playTactileClick(0.95f);
            return true;
        }

        List<Theme> presets = ThemePresets.all();
        int presetCount = presets.size();
        int total = presetCount + SLIDER_COUNT;
        if (total <= 0) {
            return false;
        }

        if (key == GLFW.GLFW_KEY_TAB) {
            if (event.hasShiftDown()) {
                focusIndex = focusIndex <= 0 ? total - 1 : focusIndex - 1;
            } else {
                focusIndex = (focusIndex + 1) % total;
            }
            ensureFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        if (key == GLFW.GLFW_KEY_DOWN) {
            if (focusIndex < 0) {
                focusIndex = 0;
            } else if (focusIndex < presetCount) {
                int next = focusIndex + 2;
                focusIndex = next < presetCount ? next : presetCount;
            } else {
                focusIndex = (focusIndex + 1) % total;
            }
            ensureFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        if (key == GLFW.GLFW_KEY_UP) {
            if (focusIndex < 0) {
                focusIndex = total - 1;
            } else if (focusIndex < presetCount) {
                int prev = focusIndex - 2;
                focusIndex = prev >= 0 ? prev : total - 1;
            } else if (focusIndex == presetCount) {
                focusIndex = Math.max(0, presetCount - 1);
            } else {
                focusIndex--;
            }
            ensureFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT) {
            int dir = key == GLFW.GLFW_KEY_RIGHT ? 1 : -1;
            if (focusIndex < 0) {
                focusIndex = dir > 0 ? 0 : total - 1;
                ensureFocusedVisible();
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (focusIndex < presetCount) {
                focusIndex = (focusIndex + dir + total) % total;
                ensureFocusedVisible();
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            adjustFocusedSlider(focusIndex - presetCount, dir, event.hasShiftDown());
            return true;
        }

        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) && focusIndex >= 0) {
            if (focusIndex < presetCount) {
                CpucClient.getInstance().themeManager().applyPreset(presets.get(focusIndex));
                syncHsvFromActiveSlot();
                CpucClient.getInstance().playTactileClick(1.25f);
            } else {
                adjustFocusedSlider(focusIndex - presetCount, 1, event.hasShiftDown());
            }
            return true;
        }

        return false;
    }

    private void adjustFocusedSlider(int sliderIdx, int dir, boolean fast) {
        ThemeManager tm = CpucClient.getInstance().themeManager();
        Theme t = tm.getTargetTheme();
        float fracStep = (fast ? 0.15f : 0.05f) * dir;
        switch (sliderIdx) {
            case 0 -> tm.setBlurStrength(denormalize(
                    normalize(t.blurStrength(), Theme.MIN_BLUR_STRENGTH, Theme.MAX_BLUR_STRENGTH) + fracStep,
                    Theme.MIN_BLUR_STRENGTH, Theme.MAX_BLUR_STRENGTH));
            case 1 -> tm.setGlassOpacity(denormalize(
                    normalize(t.glassOpacity(), Theme.MIN_GLASS_OPACITY, Theme.MAX_GLASS_OPACITY) + fracStep,
                    Theme.MIN_GLASS_OPACITY, Theme.MAX_GLASS_OPACITY));
            case 2 -> tm.setGrainIntensity(denormalize(
                    normalize(t.grainIntensity(), Theme.MIN_GRAIN_INTENSITY, Theme.MAX_GRAIN_INTENSITY) + fracStep,
                    Theme.MIN_GRAIN_INTENSITY, Theme.MAX_GRAIN_INTENSITY));
            case 3 -> tm.setCornerRadius(ColorMath.clamp(
                    t.cornerRadius() + (fast ? 3.0f : 1.0f) * dir,
                    Theme.MIN_CORNER_RADIUS, Theme.MAX_CORNER_RADIUS));
            case 4 -> tm.setBorderOpacity(denormalize(
                    normalize(t.borderOpacity(), Theme.MIN_BORDER_OPACITY, Theme.MAX_BORDER_OPACITY) + fracStep,
                    Theme.MIN_BORDER_OPACITY, Theme.MAX_BORDER_OPACITY));
            case 5 -> tm.setShadowOpacity(denormalize(
                    normalize(t.shadowOpacity(), Theme.MIN_SHADOW_OPACITY, Theme.MAX_SHADOW_OPACITY) + fracStep,
                    Theme.MIN_SHADOW_OPACITY, Theme.MAX_SHADOW_OPACITY));
            case 6 -> tm.setCardShaderIntensity(denormalize(
                    normalize(t.cardShaderIntensity(), Theme.MIN_CARD_SHADER_INTENSITY, Theme.MAX_CARD_SHADER_INTENSITY) + fracStep,
                    Theme.MIN_CARD_SHADER_INTENSITY, Theme.MAX_CARD_SHADER_INTENSITY));
            default -> {
            }
        }
        CpucClient.getInstance().playTactileClick(dir > 0 ? 1.24f : 1.04f);
    }

    private void ensureFocusedVisible() {
        if (focusIndex < 0 || focusIndex >= focusItemRelY.length || contentHeight <= 1.0f) {
            return;
        }
        float top = focusItemRelY[focusIndex];
        float h = focusItemH[focusIndex];
        if (h <= 0.0f) {
            return;
        }
        float margin = 8.0f;
        if (top - margin < targetScroll) {
            targetScroll = ColorMath.clamp(top - margin, 0.0f, maxScroll);
        } else if (top + h + margin > targetScroll + contentHeight) {
            targetScroll = ColorMath.clamp(top + h + margin - contentHeight, 0.0f, maxScroll);
        }
    }

    private void applyDrag(double mx, double my) {
        float nx = ColorMath.clamp((float) ((mx - dragRectX) / Math.max(1.0f, dragRectW)), 0.0f, 1.0f);
        float ny = ColorMath.clamp((float) ((my - dragRectY) / Math.max(1.0f, dragRectH)), 0.0f, 1.0f);
        ThemeManager tm = CpucClient.getInstance().themeManager();

        switch (activeDrag) {
            case HUE -> {
                cachedHue = nx * 360.0f;
                applySlotColor(ColorMath.hsvToArgb(cachedHue, cachedSat, cachedVal));
            }
            case SV_PAD -> {
                cachedSat = nx;
                cachedVal = 1.0f - ny;
                applySlotColor(ColorMath.hsvToArgb(cachedHue, cachedSat, cachedVal));
            }
            case SLIDER_BLUR -> tm.setBlurStrength(denormalize(nx, Theme.MIN_BLUR_STRENGTH, Theme.MAX_BLUR_STRENGTH));
            case SLIDER_OPACITY -> tm.setGlassOpacity(denormalize(nx, Theme.MIN_GLASS_OPACITY, Theme.MAX_GLASS_OPACITY));
            case SLIDER_GRAIN -> tm.setGrainIntensity(denormalize(nx, Theme.MIN_GRAIN_INTENSITY, Theme.MAX_GRAIN_INTENSITY));
            case SLIDER_RADIUS -> tm.setCornerRadius(denormalize(nx, Theme.MIN_CORNER_RADIUS, Theme.MAX_CORNER_RADIUS));
            case SLIDER_BORDER -> tm.setBorderOpacity(denormalize(nx, Theme.MIN_BORDER_OPACITY, Theme.MAX_BORDER_OPACITY));
            case SLIDER_SHADOW -> tm.setShadowOpacity(denormalize(nx, Theme.MIN_SHADOW_OPACITY, Theme.MAX_SHADOW_OPACITY));
            case SLIDER_SHADER -> tm.setCardShaderIntensity(denormalize(nx, Theme.MIN_CARD_SHADER_INTENSITY, Theme.MAX_CARD_SHADER_INTENSITY));
            case NONE -> {
            }
        }
    }

    private static float normalize(float val, float min, float max) {
        return max <= min ? 0.0f : ColorMath.clamp((val - min) / (max - min), 0.0f, 1.0f);
    }

    private static float denormalize(float norm, float min, float max) {
        return min + ColorMath.clamp(norm, 0.0f, 1.0f) * (max - min);
    }

    /**
     * Wraps {@link ThemePickerOverlay} as a standalone {@link Screen} when opened directly.
     */
    public static Screen createStandaloneScreen(Screen parent) {
        return new StandaloneThemeScreen(parent);
    }

    private static final class StandaloneThemeScreen extends Screen {
        private final Screen parent;
        private final ThemePickerOverlay overlay = new ThemePickerOverlay();

        private StandaloneThemeScreen(Screen parent) {
            super(Component.literal("CPUC Theme Studio"));
            this.parent = parent;
            this.overlay.setVisible(true);
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
            // Preserve live world for Kawase backdrop capture
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
            UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
            UiDraw.drawBackdropVeil(gui, this.width, this.height, frame.theme(), 0.22f);

            float anchorX = Math.max(18.0f, (this.width - PANEL_WIDTH) * 0.5f);
            float anchorY = Math.max(18.0f, (this.height - 420.0f) * 0.5f);
            overlay.render(gui, this.width, this.height, anchorX, anchorY, Math.min(420.0f, this.height - 36.0f),
                    mouseX, mouseY, frame.dt(), frame.theme(), frame.style());

            if (!overlay.isVisible() && !overlay.isRendering()) {
                onClose();
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            boolean handled = overlay.mouseClicked(event);
            if (!overlay.isVisible()) {
                onClose();
            }
            return handled || super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
            return overlay.mouseDragged(event) || super.mouseDragged(event, dx, dy);
        }

        @Override
        public boolean mouseReleased(MouseButtonEvent event) {
            return overlay.mouseReleased(event) || super.mouseReleased(event);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            return overlay.mouseScrolled(mouseX, mouseY, scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (overlay.keyPressed(event)) {
                if (!overlay.isVisible()) {
                    onClose();
                }
                return true;
            }
            return super.keyPressed(event);
        }

        @Override
        public void onClose() {
            CpucClient.getInstance().saveActiveProfileQuietly();
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(parent);
            }
        }
    }
}
