package dev.cpuc.ui.component;

import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.ColorSetting;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.module.Setting;
import dev.cpuc.core.module.StringSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.modules.animations.CustomCrosshairModule;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Smooth slide-over right-hand Settings Drawer for {@link dev.cpuc.ui.screen.ClickGuiScreen}.
 * Renders every {@link Setting} type with full optical-glass interactivity:
 * {@link BoolSetting}, {@link NumberSetting}, {@link ModeSetting}, {@link ColorSetting}
 * (HSV SV-pad, Hue, Alpha, and Theme Sync), {@link StringSetting}, and {@link KeybindSetting}.
 */
public final class ModuleSettingsDrawer {
    private static final float DRAWER_WIDTH = 264.0f;
    private static final float HEADER_H = 54.0f;
    private static final float PAD = 12.0f;
    private static final float CROSSHAIR_PREVIEW_H = 64.0f;
    private static final float CROSSHAIR_PREVIEW_BTN_SIZE = 18.0f;
    private static final float CROSSHAIR_PREVIEW_GAP = 8.0f;

    private Module activeModule;
    private boolean open = false;
    private final SpringFloat slideSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);
    private final SpringFloat scrollSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private float targetScroll = 0.0f;
    private float maxScroll = 0.0f;

    private final Map<String, SpringFloat> toggleSprings = new HashMap<>();

    // Cached layout bounds
    private float drawerX;
    private float drawerY;
    private float drawerW;
    private float drawerH;
    private float contentTop;
    private float contentH;

    // Header hit rects
    private float headerToggleX, headerToggleY, headerToggleW, headerToggleH;
    private float resetBtnX, resetBtnY, resetBtnS;
    private float closeBtnX, closeBtnY, closeBtnS;

    // Interactive setting states
    private String expandedColorId;
    private float colorHue, colorSat, colorVal;
    private int colorAlpha = 255;
    private int lastColorSampled;

    private StringSetting focusedStringSetting;
    private KeybindSetting listeningKeybind;

    private enum DragKind {
        NONE,
        NUMBER,
        COLOR_SV,
        COLOR_HUE,
        COLOR_ALPHA
    }

    private DragKind dragKind = DragKind.NONE;
    private NumberSetting draggedNumber;
    private ColorSetting draggedColor;
    private float dragX, dragY, dragW, dragH;

    // Keyboard navigation focus (0 = Module Keybind, 1..N = visible settings, N+1 = Reset button)
    private int focusIndex = -1;
    private int lastMouseX = -1;
    private int lastMouseY = -1;
    private final List<Float> focusRowTops = new ArrayList<>();
    private final List<Float> focusRowHeights = new ArrayList<>();

    public void openFor(Module module) {
        if (module == null) {
            close();
            return;
        }
        boolean switched = this.activeModule != module;
        this.activeModule = module;
        this.open = true;
        this.slideSpring.setTarget(1.0f);
        this.focusIndex = -1;
        this.lastMouseX = -1;
        this.lastMouseY = -1;
        if (switched) {
            this.targetScroll = 0.0f;
            this.scrollSpring.snapTo(0.0f);
            this.expandedColorId = null;
            this.focusedStringSetting = null;
            this.listeningKeybind = null;
            this.dragKind = DragKind.NONE;
            this.toggleSprings.clear();
        }
    }

    public void focusFirst() {
        if (this.open && this.activeModule != null) {
            this.focusIndex = 0;
            this.targetScroll = 0.0f;
        }
    }

    public void close() {
        if (this.open) {
            this.open = false;
            this.slideSpring.setTarget(0.0f);
            this.focusedStringSetting = null;
            this.listeningKeybind = null;
            this.dragKind = DragKind.NONE;
            this.focusIndex = -1;
            CpucClient.getInstance().saveActiveProfileQuietly();
        }
    }

    public boolean isOpen() {
        return open;
    }

    public boolean isRendering() {
        return open || slideSpring.getValue() > 0.01f;
    }

    public boolean isListeningForKey() {
        return open && listeningKeybind != null;
    }

    public boolean hasTextFocus() {
        return open && focusedStringSetting != null;
    }

    public Module getActiveModule() {
        return activeModule;
    }

    public void render(
            GuiGraphicsExtractor gui,
            float shellX, float shellY, float shellW, float shellH,
            int mouseX, int mouseY,
            float dt, float elapsed,
            Theme theme, GlassStyle style
    ) {
        slideSpring.setTarget(open ? 1.0f : 0.0f);
        float progress = ColorMath.clamp(slideSpring.update(dt), 0.0f, 1.0f);
        if (progress <= 0.008f || activeModule == null) {
            return;
        }
        scrollSpring.setTarget(targetScroll);
        float scroll = scrollSpring.update(dt);

        if (open && lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            focusIndex = -1;
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        List<Setting<?>> visibleSettings = getVisibleSettings();
        int resetFocusIdx = 1 + visibleSettings.size();
        if (focusIndex > resetFocusIdx) {
            focusIndex = resetFocusIdx;
        }

        drawerW = Math.min(DRAWER_WIDTH, shellW * 0.52f);
        drawerH = shellH;
        float targetX = shellX + shellW - drawerW;
        drawerX = targetX + (1.0f - progress) * (drawerW + 14.0f);
        drawerY = shellY;

        // Subtle dim scrim over cards behind the drawer
        CornerRadii shellRadii = CornerRadii.uniform(theme.cornerRadius() + 2.0f);
        GlassRenderer.drawRoundedRect(
                gui, shellX, shellY, shellW, shellH, shellRadii,
                ColorMath.withAlphaF(0xFF04070D, 0.36f * progress), 0, 0.0f
        );

        // Clip drawer smoothly inside shell bounds while sliding
        gui.enableScissor(
                Math.round(shellX), Math.round(shellY),
                Math.round(shellX + shellW), Math.round(shellY + shellH)
        );

        CornerRadii drawerRadii = CornerRadii.rightOnly(theme.cornerRadius() + 2.0f);
        GlassRenderer.drawGlassPanel(gui, drawerX, drawerY, drawerW, drawerH, drawerRadii, style, 0.85f, 0.22f * progress);
        GlassRenderer.drawRoundedRect(
                gui, drawerX, drawerY, drawerW, drawerH, drawerRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.56f * progress),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.32f * progress),
                1.0f
        );

        // Left luminous accent edge
        GlassRenderer.drawRoundedGradient(
                gui, drawerX, drawerY + 12.0f, 1.5f, Math.max(1.0f, drawerH - 24.0f), CornerRadii.ZERO,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.65f * progress),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.20f * progress),
                true
        );

        // Header
        String kicker = "SETTINGS // " + activeModule.getCategory().displayName().toUpperCase(Locale.ROOT);
        CpucFonts.drawKicker(gui, kicker, drawerX + PAD, drawerY + 10.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), progress), 0.70f);

        closeBtnS = 18.0f;
        closeBtnX = drawerX + drawerW - PAD - closeBtnS;
        closeBtnY = drawerY + 10.0f;
        resetBtnS = 18.0f;
        resetBtnX = closeBtnX - resetBtnS - 5.0f;
        resetBtnY = closeBtnY;

        boolean hoverReset = open && UiDraw.isInside(mouseX, mouseY, resetBtnX, resetBtnY, resetBtnS, resetBtnS);
        boolean focusReset = open && focusIndex == resetFocusIdx;
        boolean hoverClose = open && UiDraw.isInside(mouseX, mouseY, closeBtnX, closeBtnY, closeBtnS, closeBtnS);
        drawSmallIconBtn(gui, resetBtnX, resetBtnY, resetBtnS, IconId.RESET, hoverReset || focusReset, false, theme, progress);
        if (focusReset) {
            drawFocusRing(gui, resetBtnX, resetBtnY, resetBtnS, resetBtnS, CornerRadii.uniform(5.0f), theme, progress);
        }
        drawSmallIconBtn(gui, closeBtnX, closeBtnY, closeBtnS, IconId.CLOSE, hoverClose, true, theme, progress);

        String title = UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, activeModule.getName(), drawerW - PAD * 2.0f - 54.0f);
        CpucFonts.drawDisplayBold(gui, title, Math.round(drawerX + PAD), Math.round(drawerY + 23.0f),
                ColorMath.withAlphaF(theme.textPrimary(), progress));

        // Module master toggle in header
        headerToggleW = 30.0f;
        headerToggleH = 15.0f;
        headerToggleX = drawerX + drawerW - PAD - headerToggleW;
        headerToggleY = drawerY + 34.0f;
        SpringFloat masterToggle = getToggleSpring("__module__" + activeModule.getId(), activeModule.isEnabled());
        masterToggle.setTarget(activeModule.isEnabled() ? 1.0f : 0.0f);
        GlassRenderer.drawToggleSwitch(gui, headerToggleX, headerToggleY, headerToggleW, headerToggleH,
                masterToggle.update(dt), style);

        String statusLabel = activeModule.isEnabled() ? "ENABLED" : "DISABLED";
        CpucFonts.drawKicker(gui, statusLabel, drawerX + PAD, drawerY + 39.0f,
                ColorMath.withAlphaF(activeModule.isEnabled() ? theme.accentPrimary() : theme.textMuted(), progress), 0.68f);

        // Divider
        GlassRenderer.drawRoundedRect(
                gui, drawerX + PAD, drawerY + HEADER_H, drawerW - PAD * 2.0f, 1.0f,
                0.5f, ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * progress)
        );

        gui.disableScissor();

        // Scissored settings list
        contentTop = drawerY + HEADER_H + 5.0f;
        contentH = drawerH - HEADER_H - 12.0f;
        int scX0 = Math.round(Math.max(shellX, drawerX + 2.0f));
        int scY0 = Math.round(contentTop);
        int scX1 = Math.round(Math.min(shellX + shellW, drawerX + drawerW - 2.0f));
        int scY1 = Math.round(contentTop + contentH);
        if (scX1 <= scX0 || scY1 <= scY0) {
            return;
        }
        gui.enableScissor(scX0, scY0, scX1, scY1);

        float curY = contentTop - scroll + 4.0f;
        float leftX = drawerX + PAD;
        float innerW = drawerW - PAD * 2.0f - 4.0f;

        // Server-Sensitive amber banner
        if (activeModule.isServerSensitive()) {
            float warnH = 30.0f;
            GlassRenderer.drawRoundedRect(
                    gui, leftX, curY, innerW, warnH, CornerRadii.uniform(6.0f),
                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.14f * progress),
                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.55f * progress),
                    0.9f
            );
            GlassRenderer.drawProceduralIcon(gui, IconId.LOCK, leftX + 7.0f, curY + 5.0f, 9.0f,
                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, progress));
            CpucFonts.drawKicker(gui, "SERVER-SENSITIVE", leftX + 20.0f, curY + 6.0f,
                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, progress), 0.66f);
            String warnDesc = UiDraw.truncate(CpucFonts.Face.UI, activeModule.getServerSensitiveWarning(), innerW - 14.0f);
            CpucFonts.drawUi(gui, warnDesc, Math.round(leftX + 7.0f), Math.round(curY + 17.0f),
                    ColorMath.withAlphaF(0xFFFFE0B2, progress));
            curY += warnH + 8.0f;
        }

        // Live split-tone Crosshair Preview card
        if (activeModule instanceof CustomCrosshairModule crosshair) {
            curY = drawCrosshairPreviewCard(gui, leftX, curY, innerW, crosshair, mouseX, mouseY, theme, progress);
        }

        // Built-in Module Keybind row (focus index 0)
        focusRowTops.clear();
        focusRowHeights.clear();
        float kbStartY = curY;
        curY = drawKeybindRow(gui, leftX, curY, innerW, "Module Keybind", activeModule.getKeybind(),
                mouseX, mouseY, elapsed, theme, progress);
        float kbBlockH = Math.max(24.0f, curY - kbStartY - 4.0f);
        focusRowTops.add((kbStartY + scroll) - contentTop);
        focusRowHeights.add(kbBlockH);
        if (open && focusIndex == 0) {
            drawFocusRing(gui, leftX - 3.0f, kbStartY - 1.5f, innerW + 6.0f, kbBlockH + 2.0f, CornerRadii.uniform(6.0f), theme, progress);
        }

        // Divider before module settings
        boolean anyVisible = !visibleSettings.isEmpty();

        if (anyVisible) {
            GlassRenderer.drawRoundedRect(
                    gui, leftX, curY, innerW, 1.0f, 0.5f,
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.10f * progress)
            );
            curY += 8.0f;
            CpucFonts.drawKicker(gui, "PARAMETERS", leftX, curY, ColorMath.withAlphaF(theme.textMuted(), progress), 0.68f);
            curY += 13.0f;

            for (int si = 0; si < visibleSettings.size(); si++) {
                Setting<?> setting = visibleSettings.get(si);
                int rowFocusIdx = 1 + si;
                float rowStartY = curY;
                if (setting instanceof BoolSetting boolSetting) {
                    curY = drawBoolRow(gui, leftX, curY, innerW, boolSetting, dt, theme, style, progress);
                } else if (setting instanceof NumberSetting numSetting) {
                    curY = drawNumberRow(gui, leftX, curY, innerW, numSetting, mouseX, mouseY, theme, style, progress);
                } else if (setting instanceof ModeSetting<?> modeSetting) {
                    curY = drawModeRow(gui, leftX, curY, innerW, modeSetting, mouseX, mouseY, theme, progress);
                } else if (setting instanceof ColorSetting colorSetting) {
                    curY = drawColorRow(gui, leftX, curY, innerW, colorSetting, mouseX, mouseY, theme, style, progress);
                } else if (setting instanceof StringSetting strSetting) {
                    curY = drawStringRow(gui, leftX, curY, innerW, strSetting, mouseX, mouseY, elapsed, theme, progress);
                } else if (setting instanceof KeybindSetting kbSetting) {
                    curY = drawKeybindRow(gui, leftX, curY, innerW, kbSetting.getName(), kbSetting,
                            mouseX, mouseY, elapsed, theme, progress);
                }
                float rowBlockH = Math.max(22.0f, curY - rowStartY - 4.0f);
                focusRowTops.add((rowStartY + scroll) - contentTop);
                focusRowHeights.add(rowBlockH);
                if (open && focusIndex == rowFocusIdx) {
                    drawFocusRing(gui, leftX - 3.0f, rowStartY - 1.5f, innerW + 6.0f, rowBlockH + 2.0f, CornerRadii.uniform(6.0f), theme, progress);
                }
            }
        } else {
            curY += 8.0f;
            CpucFonts.drawUi(gui, "No additional parameters.", Math.round(leftX), Math.round(curY),
                    ColorMath.withAlphaF(theme.textMuted(), progress));
            curY += 16.0f;
        }

        float totalH = (curY + scroll) - contentTop + 10.0f;
        maxScroll = Math.max(0.0f, totalH - contentH);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);

        gui.disableScissor();

        // Scrollbar
        if (maxScroll > 1.0f) {
            float barX = drawerX + drawerW - 5.0f;
            float barH = Math.max(22.0f, (contentH / totalH) * contentH);
            float barY = contentTop + (scroll / maxScroll) * (contentH - barH);
            GlassRenderer.drawRoundedRect(
                    gui, barX, barY, 2.5f, barH, 1.25f,
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.55f * progress)
            );
        }
    }

    private float drawCrosshairPreviewCard(
            GuiGraphicsExtractor gui,
            float x, float y, float w,
            CustomCrosshairModule crosshair,
            int mouseX, int mouseY,
            Theme theme, float progress
    ) {
        float cardH = CROSSHAIR_PREVIEW_H;
        float halfW = w * 0.5f;
        float radius = 7.0f;

        // Left half: bright sky-to-sunlit-stone daylight backdrop
        GlassRenderer.drawRoundedGradient(
                gui, x, y, halfW, cardH, CornerRadii.leftOnly(radius),
                ColorMath.withAlphaF(0xFF7EBDF0, progress),
                ColorMath.withAlphaF(0xFFE2E8F0, progress),
                true
        );

        // Right half: deep midnight obsidian night backdrop
        GlassRenderer.drawRoundedGradient(
                gui, x + halfW, y, w - halfW, cardH, CornerRadii.rightOnly(radius),
                ColorMath.withAlphaF(0xFF080B14, progress),
                ColorMath.withAlphaF(0xFF17132A, progress),
                true
        );

        // Crisp 1px split-tone divider seam down center
        int splitX = Math.round(x + halfW);
        gui.fill(
                splitX, Math.round(y + 1.0f),
                splitX + 1, Math.round(y + cardH - 1.0f),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.16f * progress)
        );

        // Subtle DAY / NIGHT contrast corner labels
        CpucFonts.drawKicker(
                gui, "DAY", x + 6.0f, y + 4.5f,
                ColorMath.withAlphaF(0xFF0F172A, 0.58f * progress), 0.62f
        );
        float nightW = CpucFonts.kickerWidth("NIGHT", 0.62f);
        CpucFonts.drawKicker(
                gui, "NIGHT", x + w - 6.0f - nightW, y + 4.5f,
                ColorMath.withAlphaF(0xFFE2E8F0, 0.56f * progress), 0.62f
        );

        // Live 1:1 pixel-sharp crosshair centered across the light/dark boundary
        int previewCx = Math.round(x + halfW);
        int previewCy = Math.round(y + 25.0f);
        int clipX0 = Math.round(x + 1.0f);
        int clipY0 = Math.round(y + 1.0f);
        int clipX1 = Math.round(x + w - 1.0f);
        int clipY1 = Math.round(y + cardH - 1.0f);
        if (clipX1 > clipX0 && clipY1 > clipY0) {
            gui.enableScissor(clipX0, clipY0, clipX1, clipY1);
            crosshair.renderPreview(gui, previewCx, previewCy);
            gui.disableScissor();
        }

        // Quick-cycle < / > style buttons flanking the live crosshair
        float btnS = CROSSHAIR_PREVIEW_BTN_SIZE;
        float btnY = y + 16.0f;
        float prevX = x + 6.0f;
        float nextX = x + w - 6.0f - btnS;
        boolean hoverPrev = open && UiDraw.isInside(mouseX, mouseY, prevX, btnY, btnS, btnS);
        boolean hoverNext = open && UiDraw.isInside(mouseX, mouseY, nextX, btnY, btnS, btnS);
        drawPreviewCycleBtn(gui, prevX, btnY, btnS, "<", hoverPrev, mouseX, mouseY, theme, progress);
        drawPreviewCycleBtn(gui, nextX, btnY, btnS, ">", hoverNext, mouseX, mouseY, theme, progress);

        // Bottom frosted style label pill (e.g. "Crystal Diamond  2/12")
        String styleText = crosshair.mode().getDisplayName()
                + "  " + (crosshair.mode().getIndex() + 1) + "/" + crosshair.mode().getModes().size();
        float badgeH = 13.0f;
        float badgeW = Math.min(w - 16.0f, Math.max(82.0f, CpucFonts.width(CpucFonts.Face.MONO, styleText) * 0.80f + 14.0f));
        float badgeX = x + (w - badgeW) * 0.5f;
        float badgeY = y + cardH - badgeH - 3.5f;
        GlassRenderer.drawRoundedRect(
                gui, badgeX, badgeY, badgeW, badgeH, CornerRadii.pill(badgeH),
                ColorMath.withAlphaF(0xFF060912, 0.78f * progress),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.40f * progress),
                0.85f
        );
        String clippedStyle = UiDraw.truncate(CpucFonts.Face.MONO, styleText, badgeW - 8.0f);
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, clippedStyle,
                badgeX + badgeW * 0.5f, badgeY + 3.0f, 0.80f,
                ColorMath.withAlphaF(theme.textPrimary(), progress), false
        );

        // Outer glass rim around the split-tone preview card
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, cardH, CornerRadii.uniform(radius),
                0,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.38f * progress),
                1.0f
        );

        return y + cardH + CROSSHAIR_PREVIEW_GAP;
    }

    private static void drawPreviewCycleBtn(
            GuiGraphicsExtractor gui,
            float x, float y, float size,
            String glyph, boolean hovered,
            int mouseX, int mouseY,
            Theme theme, float progress
    ) {
        CornerRadii r = CornerRadii.uniform(5.0f);
        GlassRenderer.drawRoundedRect(
                gui, x, y, size, size, r,
                ColorMath.withAlphaF(0xFF080D18, (hovered ? 0.90f : 0.66f) * progress),
                ColorMath.withAlphaF(hovered ? theme.accentPrimary() : 0xFFFFFFFF, (hovered ? 0.88f : 0.24f) * progress),
                0.95f
        );
        if (hovered) {
            GlassRenderer.drawSpotlightBorder(gui, x, y, size, size, r, mouseX, mouseY, theme.accentPrimary(), 0.85f);
        }
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, glyph,
                x + size * 0.5f, y + 5.0f, 0.92f,
                ColorMath.withAlphaF(hovered ? theme.accentPrimary() : 0xFFF8FAFC, progress), false
        );
    }

    private float drawBoolRow(
            GuiGraphicsExtractor gui, float x, float y, float w,
            BoolSetting setting, float dt, Theme theme, GlassStyle style, float progress
    ) {
        float rowH = 26.0f;
        String lbl = UiDraw.truncate(CpucFonts.Face.UI_BOLD, setting.getName(), w - 42.0f);
        CpucFonts.drawUiBold(gui, lbl, Math.round(x), Math.round(y + 4.0f),
                ColorMath.withAlphaF(theme.textPrimary(), progress));
        if (!setting.getDescription().isEmpty()) {
            String desc = UiDraw.truncate(CpucFonts.Face.UI, setting.getDescription(), w - 42.0f);
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI, desc, x, y + 14.5f, 0.82f,
                    ColorMath.withAlphaF(theme.textMuted(), progress));
        }

        SpringFloat sp = getToggleSpring("s_" + setting.getId(), setting.isEnabled());
        sp.setTarget(setting.isEnabled() ? 1.0f : 0.0f);
        float tw = 28.0f;
        float th = 14.0f;
        GlassRenderer.drawToggleSwitch(gui, x + w - tw, y + (rowH - th) * 0.5f, tw, th, sp.update(dt), style);
        return y + rowH + 6.0f;
    }

    private float drawNumberRow(
            GuiGraphicsExtractor gui, float x, float y, float w,
            NumberSetting setting, int mouseX, int mouseY, Theme theme, GlassStyle style, float progress
    ) {
        String valText = setting.formatValue();
        float vw = CpucFonts.width(CpucFonts.Face.MONO, valText);
        String lbl = UiDraw.truncate(CpucFonts.Face.UI_BOLD, setting.getName(), w - vw - 10.0f);
        CpucFonts.drawUiBold(gui, lbl, Math.round(x), Math.round(y), ColorMath.withAlphaF(theme.textPrimary(), progress));
        CpucFonts.drawMono(gui, valText, Math.round(x + w - vw), Math.round(y),
                ColorMath.withAlphaF(theme.accentPrimary(), progress));

        float sliderY = y + 12.0f;
        float sliderH = 14.0f;
        boolean hovered = (dragKind == DragKind.NUMBER && draggedNumber == setting)
                || (open && UiDraw.isInside(mouseX, mouseY, x, sliderY, w, sliderH));
        GlassRenderer.drawSlider(gui, x, sliderY, w, sliderH, (float) setting.getNormalized(), hovered, style);
        return y + 32.0f;
    }

    private float drawModeRow(
            GuiGraphicsExtractor gui, float x, float y, float w,
            ModeSetting<?> setting, int mouseX, int mouseY, Theme theme, float progress
    ) {
        float rowH = 24.0f;
        String modeName = "< " + setting.getDisplayName() + " >";
        float pillW = Math.min(w * 0.56f, Math.max(66.0f, CpucFonts.width(CpucFonts.Face.MONO, modeName) + 14.0f));
        float pillX = x + w - pillW;
        float pillY = y + 2.0f;
        float pillH = 20.0f;

        String lbl = UiDraw.truncate(CpucFonts.Face.UI_BOLD, setting.getName(), w - pillW - 8.0f);
        CpucFonts.drawUiBold(gui, lbl, Math.round(x), Math.round(y + 7.0f),
                ColorMath.withAlphaF(theme.textPrimary(), progress));

        boolean hovered = open && UiDraw.isInside(mouseX, mouseY, pillX, pillY, pillW, pillH);
        CornerRadii r = CornerRadii.uniform(6.0f);
        GlassRenderer.drawRoundedRect(
                gui, pillX, pillY, pillW, pillH, r,
                ColorMath.withAlphaF(theme.glassBaseColor(), (hovered ? 0.85f : 0.65f) * progress),
                ColorMath.withAlphaF(hovered ? theme.accentPrimary() : 0xFFFFFFFF, (hovered ? 0.78f : 0.20f) * progress),
                0.95f
        );
        if (hovered) {
            GlassRenderer.drawSpotlightBorder(gui, pillX, pillY, pillW, pillH, r, mouseX, mouseY, theme.accentPrimary(), 0.85f);
        }
        String clippedMode = UiDraw.truncate(CpucFonts.Face.MONO, modeName, pillW - 10.0f);
        CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, clippedMode, pillX + pillW * 0.5f, pillY + 6.0f, 0.92f,
                ColorMath.withAlphaF(hovered ? theme.textPrimary() : theme.accentPrimary(), progress), false);
        return y + rowH + 6.0f;
    }

    private float drawColorRow(
            GuiGraphicsExtractor gui, float x, float y, float w,
            ColorSetting setting, int mouseX, int mouseY, Theme theme, GlassStyle style, float progress
    ) {
        int resolved = setting.resolveColor(theme);
        boolean expanded = setting.getId().equals(expandedColorId);

        String lbl = UiDraw.truncate(CpucFonts.Face.UI_BOLD, setting.getName(), w - 110.0f);
        CpucFonts.drawUiBold(gui, lbl, Math.round(x), Math.round(y + 6.0f),
                ColorMath.withAlphaF(theme.textPrimary(), progress));

        // Theme-Sync pill
        boolean synced = setting.isSyncWithThemeAccent();
        float syncW = 46.0f;
        float syncH = 18.0f;
        float swatchW = 24.0f;
        float swatchX = x + w - swatchW;
        float syncX = swatchX - syncW - 6.0f;
        float ctrlY = y + 2.0f;

        boolean hoverSync = open && UiDraw.isInside(mouseX, mouseY, syncX, ctrlY, syncW, syncH);
        GlassRenderer.drawRoundedRect(
                gui, syncX, ctrlY, syncW, syncH, CornerRadii.pill(syncH),
                ColorMath.withAlphaF(synced ? theme.accentPrimary() : theme.glassBaseColor(), (synced ? 0.25f : 0.65f) * progress),
                ColorMath.withAlphaF(synced || hoverSync ? theme.accentPrimary() : 0xFFFFFFFF, (synced ? 0.80f : 0.20f) * progress),
                0.9f
        );
        CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, "SYNC", syncX + syncW * 0.5f, ctrlY + 5.0f, 0.84f,
                ColorMath.withAlphaF(synced ? theme.accentPrimary() : theme.textMuted(), progress), false);

        // Color swatch pill
        boolean hoverSwatch = open && UiDraw.isInside(mouseX, mouseY, swatchX, ctrlY, swatchW, syncH);
        GlassRenderer.drawRoundedRect(
                gui, swatchX, ctrlY, swatchW, syncH, CornerRadii.uniform(5.0f),
                ColorMath.withAlphaF(resolved, progress),
                ColorMath.withAlphaF(expanded || hoverSwatch ? 0xFFFFFFFF : theme.accentPrimary(), 0.80f * progress),
                1.0f
        );

        float nextY = y + 26.0f;
        if (expanded) {
            syncColorPickerFrom(setting);
            float padW = w;
            float svH = 60.0f;
            UiDraw.drawSvPad(gui, x, nextY, padW, svH, colorHue, colorSat, colorVal);
            nextY += svH + 6.0f;

            float hueH = 10.0f;
            UiDraw.drawHueBar(gui, x, nextY, padW, hueH, colorHue);
            nextY += hueH + 7.0f;

            // Alpha slider
            float alphaNorm = colorAlpha / 255.0f;
            String alphaLbl = String.format(Locale.ROOT, "Alpha %d%%  %s", Math.round(alphaNorm * 100.0f), ColorMath.toHexArgb(setting.getArgb()));
            CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, alphaLbl, x, nextY, 0.82f,
                    ColorMath.withAlphaF(theme.textSecondary(), progress));
            nextY += 10.0f;
            GlassRenderer.drawSlider(gui, x, nextY, padW, 12.0f, alphaNorm,
                    dragKind == DragKind.COLOR_ALPHA && draggedColor == setting, style);
            nextY += 18.0f;
        }
        return nextY + 4.0f;
    }

    private float drawStringRow(
            GuiGraphicsExtractor gui, float x, float y, float w,
            StringSetting setting, int mouseX, int mouseY, float elapsed, Theme theme, float progress
    ) {
        CpucFonts.drawUiBold(gui, setting.getName(), Math.round(x), Math.round(y),
                ColorMath.withAlphaF(theme.textPrimary(), progress));
        float boxY = y + 12.0f;
        float boxH = 22.0f;
        boolean focused = focusedStringSetting == setting;
        boolean hovered = open && UiDraw.isInside(mouseX, mouseY, x, boxY, w, boxH);
        CornerRadii r = CornerRadii.uniform(6.0f);
        GlassRenderer.drawRoundedRect(
                gui, x, boxY, w, boxH, r,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.78f * progress),
                ColorMath.withAlphaF(focused ? theme.accentPrimary() : 0xFFFFFFFF, (focused ? 0.90f : (hovered ? 0.35f : 0.16f)) * progress),
                focused ? 1.15f : 0.85f
        );
        String val = setting.get();
        boolean empty = val == null || val.isEmpty();
        String shown = empty ? setting.getPlaceholder() : val;
        String clipped = UiDraw.truncate(CpucFonts.Face.UI, shown, w - 16.0f);
        int tx = Math.round(x + 7.0f);
        int ty = Math.round(boxY + 6.5f);
        CpucFonts.drawUi(gui, clipped, tx, ty,
                ColorMath.withAlphaF(empty ? theme.textMuted() : theme.textPrimary(), progress));

        if (focused && ((int) (elapsed * 2.4f) % 2 == 0)) {
            float cursorX = x + 7.0f + (empty ? 0.0f : CpucFonts.width(CpucFonts.Face.UI, clipped));
            GlassRenderer.drawRoundedRect(gui, cursorX + 1.0f, boxY + 5.0f, 1.2f, boxH - 10.0f, 0.5f,
                    ColorMath.withAlphaF(theme.accentPrimary(), progress));
        }
        return y + 40.0f;
    }

    private float drawKeybindRow(
            GuiGraphicsExtractor gui, float x, float y, float w,
            String label, KeybindSetting setting,
            int mouseX, int mouseY, float elapsed, Theme theme, float progress
    ) {
        float rowH = 24.0f;
        boolean listening = listeningKeybind == setting;

        float modeW = 48.0f;
        float keyW = 58.0f;
        float ctrlH = 19.0f;
        float ctrlY = y + 2.5f;
        float modeX = x + w - modeW;
        float keyX = modeX - keyW - 5.0f;

        String clippedLbl = UiDraw.truncate(CpucFonts.Face.UI_BOLD, label, Math.max(20.0f, keyX - x - 6.0f));
        CpucFonts.drawUiBold(gui, clippedLbl, Math.round(x), Math.round(y + 7.0f),
                ColorMath.withAlphaF(theme.textPrimary(), progress));

        // Keycap pill
        boolean hoverKey = open && UiDraw.isInside(mouseX, mouseY, keyX, ctrlY, keyW, ctrlH);
        String keyLabel = listening
                ? (((int) (elapsed * 3.0f) % 2 == 0) ? "PRESS..." : "...")
                : KeybindManager.getKeyDisplayName(setting.getKeyCode());
        int keyBorder = listening
                ? theme.accentPrimary()
                : ColorMath.withAlphaF(hoverKey ? theme.accentPrimary() : 0xFFFFFFFF, hoverKey ? 0.85f : 0.22f);
        GlassRenderer.drawRoundedRect(
                gui, keyX, ctrlY, keyW, ctrlH, CornerRadii.uniform(5.0f),
                ColorMath.withAlphaF(listening ? theme.accentPrimary() : theme.glassBaseColor(), (listening ? 0.25f : 0.72f) * progress),
                ColorMath.withAlphaF(keyBorder, progress),
                listening ? 1.2f : 0.85f
        );
        CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, UiDraw.truncate(CpucFonts.Face.MONO, keyLabel, keyW - 6.0f),
                keyX + keyW * 0.5f, ctrlY + 5.5f, 0.86f,
                ColorMath.withAlphaF(listening || setting.isBound() ? theme.textPrimary() : theme.textMuted(), progress), false);

        // HOLD / TOGGLE pill
        boolean hoverMode = open && UiDraw.isInside(mouseX, mouseY, modeX, ctrlY, modeW, ctrlH);
        boolean isHold = setting.getBindMode() == BindMode.HOLD;
        GlassRenderer.drawRoundedRect(
                gui, modeX, ctrlY, modeW, ctrlH, CornerRadii.pill(ctrlH),
                ColorMath.withAlphaF(isHold ? theme.accentSecondary() : theme.glassBaseColor(), (isHold ? 0.22f : 0.62f) * progress),
                ColorMath.withAlphaF(hoverMode || isHold ? theme.accentSecondary() : 0xFFFFFFFF, (hoverMode || isHold ? 0.72f : 0.18f) * progress),
                0.85f
        );
        CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, isHold ? "HOLD" : "TOGGLE",
                modeX + modeW * 0.5f, ctrlY + 5.5f, 0.80f,
                ColorMath.withAlphaF(isHold ? theme.accentSecondary() : theme.textSecondary(), progress), false);

        return y + rowH + 6.0f;
    }

    private void syncColorPickerFrom(ColorSetting setting) {
        int raw = setting.getArgb();
        if (raw != lastColorSampled) {
            float[] hsv = ColorMath.argbToHsv(raw);
            colorHue = hsv[0];
            colorSat = hsv[1];
            colorVal = hsv[2];
            colorAlpha = ColorMath.alpha(raw);
            lastColorSampled = raw;
        }
    }

    private void applyColorFromHsv(ColorSetting setting) {
        setting.setSyncWithThemeAccent(false);
        int argb = ColorMath.hsvToArgb(colorHue, colorSat, colorVal, colorAlpha);
        lastColorSampled = argb;
        setting.set(argb);
    }

    public boolean mouseClicked(MouseButtonEvent event) {
        if (!open || activeModule == null) {
            return false;
        }
        focusIndex = -1;
        double mx = event.x();
        double my = event.y();

        // If listening for a keybind and user clicks a mouse button (except outside-dismiss if LMB on header)
        if (listeningKeybind != null) {
            if (event.button() >= 0 && event.button() <= KeybindSetting.MAX_MOUSE_BUTTON
                    && UiDraw.isInside(mx, my, drawerX, drawerY, drawerW, drawerH)) {
                listeningKeybind.set(event.button());
                listeningKeybind = null;
                CpucClient.getInstance().playTactileClick(1.30f);
                return true;
            }
            listeningKeybind = null;
        }

        // Click outside drawer closes it cleanly
        if (!UiDraw.isInside(mx, my, drawerX, drawerY, drawerW, drawerH)) {
            close();
            CpucClient.getInstance().playTactileClick(0.95f);
            return true;
        }

        focusedStringSetting = null;

        // Header buttons
        if (event.button() == 0) {
            if (UiDraw.isInside(mx, my, closeBtnX, closeBtnY, closeBtnS, closeBtnS)) {
                close();
                CpucClient.getInstance().playTactileClick(0.95f);
                return true;
            }
            if (UiDraw.isInside(mx, my, resetBtnX, resetBtnY, resetBtnS, resetBtnS)) {
                activeModule.resetToDefaults();
                CpucClient.getInstance().markHudLayoutDirty();
                CpucClient.getInstance().playTactileClick(1.10f);
                return true;
            }
            if (UiDraw.isInside(mx, my, headerToggleX - 4.0f, headerToggleY - 4.0f, headerToggleW + 8.0f, headerToggleH + 8.0f)) {
                activeModule.toggle();
                CpucClient.getInstance().markHudLayoutDirty();
                CpucClient.getInstance().playTactileClick(activeModule.isEnabled() ? 1.28f : 0.98f);
                return true;
            }
        }

        if (!UiDraw.isInside(mx, my, drawerX, contentTop, drawerW, contentH)) {
            return true;
        }

        float scroll = scrollSpring.getValue();
        float curY = contentTop - scroll + 4.0f;
        float leftX = drawerX + PAD;
        float innerW = drawerW - PAD * 2.0f - 4.0f;

        if (activeModule.isServerSensitive()) {
            curY += 38.0f;
        }

        // Live split-tone Crosshair Preview card hit-testing (< / > quick-cycle buttons + card click)
        if (activeModule instanceof CustomCrosshairModule crosshair) {
            float cardH = CROSSHAIR_PREVIEW_H;
            float btnS = CROSSHAIR_PREVIEW_BTN_SIZE;
            float btnY = curY + 16.0f;
            float prevX = leftX + 6.0f;
            float nextX = leftX + innerW - 6.0f - btnS;
            if (event.button() == 0 && UiDraw.isInside(mx, my, prevX - 2.0f, btnY - 2.0f, btnS + 4.0f, btnS + 4.0f)) {
                crosshair.mode().previous();
                CpucClient.getInstance().playTactileClick(1.08f);
                return true;
            }
            if (event.button() == 0 && UiDraw.isInside(mx, my, nextX - 2.0f, btnY - 2.0f, btnS + 4.0f, btnS + 4.0f)) {
                crosshair.mode().next();
                CpucClient.getInstance().playTactileClick(1.22f);
                return true;
            }
            if (UiDraw.isInside(mx, my, leftX, curY, innerW, cardH)) {
                if (event.button() == 1) {
                    crosshair.mode().previous();
                    CpucClient.getInstance().playTactileClick(1.08f);
                    return true;
                } else if (event.button() == 0) {
                    crosshair.mode().next();
                    CpucClient.getInstance().playTactileClick(1.22f);
                    return true;
                }
            }
            curY += cardH + CROSSHAIR_PREVIEW_GAP;
        }

        // Module keybind hit-test
        if (handleKeybindClick(mx, my, event.button(), leftX, curY, innerW, activeModule.getKeybind())) {
            return true;
        }
        curY += 30.0f;

        List<Setting<?>> settings = activeModule.getSettings();
        boolean anyVisible = false;
        for (Setting<?> s : settings) {
            if (s.isVisible()) {
                anyVisible = true;
                break;
            }
        }
        if (!anyVisible) {
            return true;
        }
        curY += 21.0f;

        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) {
                continue;
            }
            if (setting instanceof BoolSetting boolSetting) {
                float rowH = 26.0f;
                if (event.button() == 0 && UiDraw.isInside(mx, my, leftX, curY, innerW, rowH)) {
                    boolSetting.toggle();
                    CpucClient.getInstance().playTactileClick(boolSetting.isEnabled() ? 1.25f : 0.98f);
                    return true;
                }
                curY += rowH + 6.0f;
            } else if (setting instanceof NumberSetting numSetting) {
                float sliderY = curY + 12.0f;
                float sliderH = 14.0f;
                if (event.button() == 0 && UiDraw.isInside(mx, my, leftX - 4.0f, sliderY - 2.0f, innerW + 8.0f, sliderH + 4.0f)) {
                    dragKind = DragKind.NUMBER;
                    draggedNumber = numSetting;
                    dragX = leftX;
                    dragY = sliderY;
                    dragW = innerW;
                    dragH = sliderH;
                    applyActiveDrag(mx, my);
                    CpucClient.getInstance().playTactileClick(1.22f);
                    return true;
                }
                curY += 32.0f;
            } else if (setting instanceof ModeSetting<?> modeSetting) {
                float rowH = 24.0f;
                if (UiDraw.isInside(mx, my, leftX, curY, innerW, rowH)) {
                    if (event.button() == 1) {
                        modeSetting.previous();
                    } else if (event.button() == 0) {
                        modeSetting.next();
                    }
                    CpucClient.getInstance().playTactileClick(1.20f);
                    return true;
                }
                curY += rowH + 6.0f;
            } else if (setting instanceof ColorSetting colorSetting) {
                boolean expanded = colorSetting.getId().equals(expandedColorId);
                float syncW = 46.0f;
                float syncH = 18.0f;
                float swatchW = 24.0f;
                float swatchX = leftX + innerW - swatchW;
                float syncX = swatchX - syncW - 6.0f;
                float ctrlY = curY + 2.0f;

                if (event.button() == 0 && UiDraw.isInside(mx, my, syncX, ctrlY, syncW, syncH)) {
                    colorSetting.setSyncWithThemeAccent(!colorSetting.isSyncWithThemeAccent());
                    CpucClient.getInstance().playTactileClick(1.20f);
                    return true;
                }
                if (event.button() == 0 && UiDraw.isInside(mx, my, swatchX, ctrlY, swatchW, syncH)) {
                    expandedColorId = expanded ? null : colorSetting.getId();
                    lastColorSampled = 0;
                    syncColorPickerFrom(colorSetting);
                    CpucClient.getInstance().playTactileClick(1.18f);
                    return true;
                }
                float nextY = curY + 26.0f;
                if (expanded) {
                    float svH = 60.0f;
                    if (event.button() == 0 && UiDraw.isInside(mx, my, leftX, nextY, innerW, svH)) {
                        dragKind = DragKind.COLOR_SV;
                        draggedColor = colorSetting;
                        dragX = leftX;
                        dragY = nextY;
                        dragW = innerW;
                        dragH = svH;
                        syncColorPickerFrom(colorSetting);
                        applyActiveDrag(mx, my);
                        return true;
                    }
                    nextY += svH + 6.0f;
                    float hueH = 10.0f;
                    if (event.button() == 0 && UiDraw.isInside(mx, my, leftX, nextY - 3.0f, innerW, hueH + 6.0f)) {
                        dragKind = DragKind.COLOR_HUE;
                        draggedColor = colorSetting;
                        dragX = leftX;
                        dragY = nextY;
                        dragW = innerW;
                        dragH = hueH;
                        syncColorPickerFrom(colorSetting);
                        applyActiveDrag(mx, my);
                        return true;
                    }
                    nextY += hueH + 17.0f;
                    if (event.button() == 0 && UiDraw.isInside(mx, my, leftX, nextY - 2.0f, innerW, 16.0f)) {
                        dragKind = DragKind.COLOR_ALPHA;
                        draggedColor = colorSetting;
                        dragX = leftX;
                        dragY = nextY;
                        dragW = innerW;
                        dragH = 12.0f;
                        syncColorPickerFrom(colorSetting);
                        applyActiveDrag(mx, my);
                        return true;
                    }
                    nextY += 18.0f;
                }
                curY = nextY + 4.0f;
            } else if (setting instanceof StringSetting strSetting) {
                float boxY = curY + 12.0f;
                float boxH = 22.0f;
                if (event.button() == 0 && UiDraw.isInside(mx, my, leftX, boxY, innerW, boxH)) {
                    focusedStringSetting = strSetting;
                    CpucClient.getInstance().playTactileClick(1.15f);
                    return true;
                }
                curY += 40.0f;
            } else if (setting instanceof KeybindSetting kbSetting) {
                if (handleKeybindClick(mx, my, event.button(), leftX, curY, innerW, kbSetting)) {
                    return true;
                }
                curY += 30.0f;
            }
        }
        return true;
    }

    private boolean handleKeybindClick(double mx, double my, int button, float x, float y, float w, KeybindSetting setting) {
        float modeW = 48.0f;
        float keyW = 58.0f;
        float ctrlH = 19.0f;
        float ctrlY = y + 2.5f;
        float modeX = x + w - modeW;
        float keyX = modeX - keyW - 5.0f;

        if (UiDraw.isInside(mx, my, keyX, ctrlY, keyW, ctrlH)) {
            if (button == 1) {
                setting.unbind();
                listeningKeybind = null;
                CpucClient.getInstance().playTactileClick(0.95f);
            } else if (button == 0) {
                listeningKeybind = setting;
                CpucClient.getInstance().playTactileClick(1.22f);
            }
            return true;
        }
        if (button == 0 && UiDraw.isInside(mx, my, modeX, ctrlY, modeW, ctrlH)) {
            setting.setBindMode(setting.getBindMode() == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD);
            CpucClient.getInstance().playTactileClick(1.18f);
            return true;
        }
        return false;
    }

    public boolean mouseDragged(MouseButtonEvent event) {
        if (!open || dragKind == DragKind.NONE) {
            return false;
        }
        applyActiveDrag(event.x(), event.y());
        return true;
    }

    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragKind != DragKind.NONE) {
            dragKind = DragKind.NONE;
            draggedNumber = null;
            draggedColor = null;
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (!open || !UiDraw.isInside(mouseX, mouseY, drawerX, drawerY, drawerW, drawerH)) {
            return false;
        }
        targetScroll = ColorMath.clamp(targetScroll - (float) scrollY * 22.0f, 0.0f, maxScroll);
        return true;
    }

    public boolean keyPressed(KeyEvent event) {
        if (!open) {
            return false;
        }
        int key = event.key();
        if (listeningKeybind != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                listeningKeybind = null;
                CpucClient.getInstance().playTactileClick(0.95f);
            } else if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
                listeningKeybind.unbind();
                listeningKeybind = null;
                CpucClient.getInstance().playTactileClick(0.95f);
            } else {
                listeningKeybind.set(key);
                listeningKeybind = null;
                CpucClient.getInstance().playTactileClick(1.30f);
            }
            return true;
        }

        if (focusedStringSetting != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                focusedStringSetting = null;
                CpucClient.getInstance().playTactileClick(1.05f);
                return true;
            }
            if (key == GLFW.GLFW_KEY_TAB) {
                focusedStringSetting = null;
                // Fall through to Tab navigation below
            } else {
                if (key == GLFW.GLFW_KEY_BACKSPACE) {
                    String cur = focusedStringSetting.get();
                    if (cur != null && !cur.isEmpty()) {
                        focusedStringSetting.set(cur.substring(0, cur.length() - 1));
                    }
                    return true;
                }
                if (event.isPaste()) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.keyboardHandler != null) {
                        String clip = mc.keyboardHandler.getClipboard();
                        if (clip != null && !clip.isEmpty()) {
                            focusedStringSetting.set((focusedStringSetting.get() == null ? "" : focusedStringSetting.get()) + clip);
                        }
                    }
                    return true;
                }
                return true;
            }
        }

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            close();
            CpucClient.getInstance().playTactileClick(0.95f);
            return true;
        }

        if (activeModule == null) {
            return false;
        }

        List<Setting<?>> visibleSettings = getVisibleSettings();
        int totalFocusable = 1 + visibleSettings.size() + 1; // 0: keybind, 1..N: settings, N+1: Reset

        if (key == GLFW.GLFW_KEY_TAB) {
            if (event.hasShiftDown()) {
                focusIndex = focusIndex <= 0 ? totalFocusable - 1 : focusIndex - 1;
            } else {
                focusIndex = (focusIndex + 1) % totalFocusable;
            }
            ensureFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        if (key == GLFW.GLFW_KEY_DOWN) {
            focusIndex = (focusIndex + 1) % totalFocusable;
            ensureFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        if (key == GLFW.GLFW_KEY_UP) {
            focusIndex = focusIndex <= 0 ? totalFocusable - 1 : focusIndex - 1;
            ensureFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        if (focusIndex >= 0 && focusIndex < totalFocusable) {
            int resetFocusIdx = 1 + visibleSettings.size();
            boolean isEnter = key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER;
            boolean isSpace = key == GLFW.GLFW_KEY_SPACE;
            boolean isLeft = key == GLFW.GLFW_KEY_LEFT;
            boolean isRight = key == GLFW.GLFW_KEY_RIGHT;

            if (focusIndex == 0) {
                return handleKeybindFocusKey(activeModule.getKeybind(), key, isEnter, isSpace, isLeft, isRight);
            }
            if (focusIndex == resetFocusIdx) {
                if (isEnter || isSpace) {
                    activeModule.resetToDefaults();
                    CpucClient.getInstance().markHudLayoutDirty();
                    CpucClient.getInstance().playTactileClick(1.10f);
                    return true;
                }
                return false;
            }

            Setting<?> setting = visibleSettings.get(focusIndex - 1);
            if (setting instanceof BoolSetting boolSetting) {
                if (isEnter || isSpace || isLeft || isRight) {
                    boolSetting.toggle();
                    CpucClient.getInstance().markHudLayoutDirty();
                    CpucClient.getInstance().playTactileClick(boolSetting.isEnabled() ? 1.25f : 0.98f);
                    return true;
                }
            } else if (setting instanceof NumberSetting numSetting) {
                if (isLeft || isRight) {
                    double baseStep = numSetting.getStep() > 0.0
                            ? numSetting.getStep()
                            : (numSetting.getMax() - numSetting.getMin()) / 20.0;
                    double delta = baseStep * (event.hasShiftDown() ? 5.0 : 1.0) * (isRight ? 1.0 : -1.0);
                    numSetting.set(numSetting.getDouble() + delta);
                    CpucClient.getInstance().playTactileClick(isRight ? 1.24f : 1.04f);
                    return true;
                }
            } else if (setting instanceof ModeSetting<?> modeSetting) {
                if (isEnter || isSpace || isRight) {
                    modeSetting.next();
                    CpucClient.getInstance().playTactileClick(1.20f);
                    return true;
                }
                if (isLeft) {
                    modeSetting.previous();
                    CpucClient.getInstance().playTactileClick(1.08f);
                    return true;
                }
            } else if (setting instanceof ColorSetting colorSetting) {
                if (isSpace) {
                    colorSetting.setSyncWithThemeAccent(!colorSetting.isSyncWithThemeAccent());
                    CpucClient.getInstance().playTactileClick(1.20f);
                    return true;
                }
                if (isEnter) {
                    boolean expanded = colorSetting.getId().equals(expandedColorId);
                    expandedColorId = expanded ? null : colorSetting.getId();
                    lastColorSampled = 0;
                    syncColorPickerFrom(colorSetting);
                    CpucClient.getInstance().playTactileClick(1.18f);
                    return true;
                }
                if (isLeft || isRight) {
                    lastColorSampled = 0;
                    syncColorPickerFrom(colorSetting);
                    float hueStep = (event.hasShiftDown() ? 30.0f : 10.0f) * (isRight ? 1.0f : -1.0f);
                    colorHue = ((colorHue + hueStep) % 360.0f + 360.0f) % 360.0f;
                    applyColorFromHsv(colorSetting);
                    CpucClient.getInstance().playTactileClick(isRight ? 1.24f : 1.04f);
                    return true;
                }
            } else if (setting instanceof StringSetting strSetting) {
                if (isEnter || isSpace) {
                    focusedStringSetting = strSetting;
                    CpucClient.getInstance().playTactileClick(1.15f);
                    return true;
                }
            } else if (setting instanceof KeybindSetting kbSetting) {
                return handleKeybindFocusKey(kbSetting, key, isEnter, isSpace, isLeft, isRight);
            }
        }
        return false;
    }

    private boolean handleKeybindFocusKey(
            KeybindSetting setting,
            int key, boolean isEnter, boolean isSpace, boolean isLeft, boolean isRight
    ) {
        if (isEnter || isSpace) {
            listeningKeybind = setting;
            CpucClient.getInstance().playTactileClick(1.22f);
            return true;
        }
        if (isLeft || isRight) {
            setting.setBindMode(setting.getBindMode() == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD);
            CpucClient.getInstance().playTactileClick(1.18f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
            setting.unbind();
            CpucClient.getInstance().playTactileClick(0.95f);
            return true;
        }
        return false;
    }

    private List<Setting<?>> getVisibleSettings() {
        if (activeModule == null) {
            return List.of();
        }
        List<Setting<?>> visible = new ArrayList<>();
        for (Setting<?> s : activeModule.getSettings()) {
            if (s.isVisible()) {
                visible.add(s);
            }
        }
        return visible;
    }

    private void ensureFocusedVisible() {
        if (focusIndex < 0 || focusIndex >= focusRowTops.size() || contentH <= 1.0f) {
            return;
        }
        float top = focusRowTops.get(focusIndex);
        float h = focusRowHeights.get(focusIndex);
        float margin = 8.0f;
        if (top - margin < targetScroll) {
            targetScroll = ColorMath.clamp(top - margin, 0.0f, maxScroll);
        } else if (top + h + margin > targetScroll + contentH) {
            targetScroll = ColorMath.clamp(top + h + margin - contentH, 0.0f, maxScroll);
        }
    }

    private static void drawFocusRing(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            Theme theme,
            float alpha
    ) {
        float a = ColorMath.clamp(alpha, 0.0f, 1.0f);
        if (a <= 0.02f) {
            return;
        }
        CornerRadii outer = new CornerRadii(
                radii.topLeft() + 1.5f,
                radii.topRight() + 1.5f,
                radii.bottomRight() + 1.5f,
                radii.bottomLeft() + 1.5f
        );
        GlassRenderer.drawRoundedRect(
                gui, x - 1.5f, y - 1.5f, w + 3.0f, h + 3.0f, outer,
                0, ColorMath.withAlphaF(theme.accentPrimary(), 0.28f * a), 2.2f
        );
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, radii,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.11f * a),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.96f * a),
                1.4f
        );
    }

    public boolean charTyped(CharacterEvent event) {
        if (!open || focusedStringSetting == null) {
            return false;
        }
        if (event.isAllowedChatCharacter()) {
            String cur = focusedStringSetting.get() == null ? "" : focusedStringSetting.get();
            if (cur.length() < focusedStringSetting.getMaxLength()) {
                focusedStringSetting.set(cur + event.codepointAsString());
            }
            return true;
        }
        return false;
    }

    private void applyActiveDrag(double mx, double my) {
        float nx = ColorMath.clamp((float) ((mx - dragX) / Math.max(1.0f, dragW)), 0.0f, 1.0f);
        float ny = ColorMath.clamp((float) ((my - dragY) / Math.max(1.0f, dragH)), 0.0f, 1.0f);
        switch (dragKind) {
            case NUMBER -> {
                if (draggedNumber != null) {
                    draggedNumber.setNormalized(nx);
                }
            }
            case COLOR_SV -> {
                if (draggedColor != null) {
                    colorSat = nx;
                    colorVal = 1.0f - ny;
                    applyColorFromHsv(draggedColor);
                }
            }
            case COLOR_HUE -> {
                if (draggedColor != null) {
                    colorHue = nx * 360.0f;
                    applyColorFromHsv(draggedColor);
                }
            }
            case COLOR_ALPHA -> {
                if (draggedColor != null) {
                    colorAlpha = Math.round(nx * 255.0f);
                    applyColorFromHsv(draggedColor);
                }
            }
            case NONE -> {
            }
        }
    }

    private SpringFloat getToggleSpring(String key, boolean initial) {
        return toggleSprings.computeIfAbsent(key, k -> SpringFloat.create(SpringFloat.Preset.SNAPPY, initial ? 1.0f : 0.0f));
    }

    private static void drawSmallIconBtn(
            GuiGraphicsExtractor gui,
            float x, float y, float size,
            IconId icon, boolean hovered, boolean danger,
            Theme theme, float progress
    ) {
        int accent = danger ? UiDraw.COLOR_CRIMSON : theme.accentPrimary();
        GlassRenderer.drawRoundedRect(
                gui, x, y, size, size, CornerRadii.uniform(5.0f),
                ColorMath.withAlphaF(theme.glassBaseColor(), (hovered ? 0.85f : 0.55f) * progress),
                ColorMath.withAlphaF(hovered ? accent : 0xFFFFFFFF, (hovered ? 0.80f : 0.16f) * progress),
                0.9f
        );
        GlassRenderer.drawProceduralIcon(
                gui, icon, x + 4.0f, y + 4.0f, size - 8.0f,
                ColorMath.withAlphaF(hovered ? accent : theme.textSecondary(), progress)
        );
    }
}
