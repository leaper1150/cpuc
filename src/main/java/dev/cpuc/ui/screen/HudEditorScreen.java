package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.HudSnapEngine;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Interactive Figma-style HUD Layout Editor for CPUC (opened via {@code RCTRL} or ClickGUI).
 * Renders every {@link HudModule} with {@code previewMode = true}, supports live magnetic snapping
 * with glowing guide lines, real-time Magnetic Snap Corner Merging via
 * {@link HudSnapEngine#applyMergedDockStates}, and three intuitive ways to resize widgets:
 * draggable bottom-right corner handle, clickable {@code [-]} / {@code [+]} scale buttons on the
 * selected widget tag bar, and scroll-wheel scaling ({@code 0.50x–2.50x}), plus a global HUD
 * scale stepper in the slim bottom-docked toolbar.
 */
public final class HudEditorScreen extends Screen {
    private static final float DOCK_TOLERANCE = 2.0f;
    private static final float EYE_BTN_SIZE = 14.0f;
    private static final float RESIZE_HANDLE_SIZE = 10.0f;
    private static final float RESIZE_HIT_PAD = 3.0f;
    private static final float TAG_SCALE_STEP = 0.10f;
    private static final float SCROLL_SCALE_STEP = 0.08f;
    private static final float GLOBAL_SCALE_STEP = 0.10f;

    private final Screen parent;
    private final long openedAtMs = System.currentTimeMillis();

    private boolean snapEnabled = true;
    private HudModule draggedHud = null;
    private HudModule resizingHud = null;
    private HudModule selectedHud = null;
    private boolean keyboardNavActive = false;
    private int lastMouseX = -1;
    private int lastMouseY = -1;
    private float dragGrabOffsetX = 0.0f;
    private float dragGrabOffsetY = 0.0f;
    private float resizeAnchorX = 0.0f;
    private float resizeAnchorY = 0.0f;
    private float resizeCornerOffsetX = 0.0f;
    private float resizeCornerOffsetY = 0.0f;
    private List<HudSnapEngine.SnapGuide> activeGuides = List.of();

    // Ultra-snappy toolbar & auto-dim springs
    private final SpringFloat toolbarSpring = SpringFloat.of(0.0f, 560.0f, 38.0f);
    private final SpringFloat toolbarAlphaSpring = SpringFloat.of(1.0f, 520.0f, 38.0f);

    // Feedback toast (rendered top-center so it never collides with bottom toolbar)
    private String toastMessage = "";
    private float toastTimer = 0.0f;

    // Cached floating selected/hovered widget tag bar + [-] / [+] hit rects
    private HudModule tagBarHud = null;
    private float tagX, tagY, tagW, tagH;
    private float tagMinusX, tagMinusY, tagPlusX, tagPlusY, tagBtnW, tagBtnH;

    // Slim bottom-docked toolbar cached hit rects (fits cleanly inside 320px)
    private float barX, barY, barW, barH;
    private float btnY, btnH;
    private float snapBtnX, snapBtnW;
    private float scaleGroupX, scaleGroupW;
    private float scaleMinusX, scaleMinusW;
    private float scaleMidX, scaleMidW;
    private float scalePlusX, scalePlusW;
    private float resetBtnX, resetBtnW;
    private float menuBtnX, menuBtnW;
    private float doneBtnX, doneBtnW;

    public HudEditorScreen() {
        this(null);
    }

    public HudEditorScreen(Screen parent) {
        super(Component.literal("CPUC HUD Editor"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        toolbarSpring.snapTo(0.85f);
        toolbarSpring.setTarget(1.0f);
        toolbarAlphaSpring.snapTo(1.0f);
        recomputeMergedDockStates();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        // Non-destructive so live blurred world shows through cleanly
    }

    private void recomputeMergedDockStates() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || this.width <= 0 || this.height <= 0) {
            return;
        }
        List<HudModule> all = client.moduleManager().getHudModules();
        HudSnapEngine.applyMergedDockStates(all, this.width, this.height, DOCK_TOLERANCE);
        client.markHudLayoutDirty();
    }

    private void showToast(String message) {
        this.toastMessage = message;
        this.toastTimer = 2.0f;
    }

    private void applyHudScale(HudModule hud, float targetScale) {
        if (hud == null) {
            return;
        }
        float oldX = hud.resolveScreenX(this.width);
        float oldY = hud.resolveScreenY(this.height);
        float clamped = ColorMath.clamp(Math.round(targetScale * 100.0f) / 100.0f, HudModule.MIN_SCALE, HudModule.MAX_SCALE);
        hud.setScale(clamped);
        hud.setPositionFromScreen(oldX, oldY, this.width, this.height);
    }

    private void adjustGlobalHudScale(float deltaScale) {
        List<HudModule> huds = CpucClient.getInstance().moduleManager().getHudModules();
        List<HudModule> targets = getGlobalScaleTargets(huds);
        if (targets.isEmpty()) {
            return;
        }
        for (HudModule hud : targets) {
            float next = Math.round((hud.getScale() + deltaScale) * 20.0f) / 20.0f;
            applyHudScale(hud, next);
        }
        recomputeMergedDockStates();
        int pct = Math.round(computeAverageHudScale(huds) * 100.0f);
        CpucClient.getInstance().playTactileClick(deltaScale > 0.0f ? 1.24f : 0.96f);
        showToast("All HUDs scaled to " + pct + "%");
    }

    private void resetGlobalHudScale() {
        List<HudModule> huds = CpucClient.getInstance().moduleManager().getHudModules();
        List<HudModule> targets = getGlobalScaleTargets(huds);
        for (HudModule hud : targets) {
            applyHudScale(hud, 1.0f);
        }
        recomputeMergedDockStates();
        CpucClient.getInstance().playTactileClick(1.12f);
        showToast("Reset all HUD scales to 100%");
    }

    private static List<HudModule> getGlobalScaleTargets(List<HudModule> huds) {
        List<HudModule> enabled = new ArrayList<>();
        for (HudModule hud : huds) {
            if (hud.isEnabled()) {
                enabled.add(hud);
            }
        }
        return enabled.isEmpty() ? huds : enabled;
    }

    private static float computeAverageHudScale(List<HudModule> huds) {
        List<HudModule> targets = getGlobalScaleTargets(huds);
        if (targets.isEmpty()) {
            return 1.0f;
        }
        float sum = 0.0f;
        for (HudModule hud : targets) {
            sum += hud.getScale();
        }
        return sum / targets.size();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
        Theme theme = frame.theme();
        GlassStyle style = frame.style();
        float dt = frame.dt();

        float barOpen = ColorMath.clamp(toolbarSpring.update(dt), 0.0f, 1.0f);
        boolean activelyEditing = draggedHud != null || resizingHud != null;
        toolbarAlphaSpring.setTarget(activelyEditing ? 0.25f : 1.0f);
        float barAlpha = ColorMath.clamp(toolbarAlphaSpring.update(dt), 0.25f, 1.0f);

        if (toastTimer > 0.0f) {
            toastTimer = Math.max(0.0f, toastTimer - dt);
        }
        if (lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            keyboardNavActive = false;
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        // Compute bottom toolbar geometry upfront so tag bars avoid overlapping it
        computeToolbarLayout(barOpen);

        // Delicate frosted editor scrim + tactical alignment grid ticks
        UiDraw.drawBackdropVeil(gui, this.width, this.height, theme, 0.22f);
        drawAlignmentGrid(gui, theme);

        CpucClient client = CpucClient.getInstance();
        List<HudModule> huds = client.moduleManager().getHudModules();

        // Keep dock states synced on every frame while editing
        HudSnapEngine.applyMergedDockStates(huds, this.width, this.height, DOCK_TOLERANCE);

        boolean overToolbar = !activelyEditing && UiDraw.isInside(mouseX, mouseY, barX, barY, barW, barH);
        HudModule hoveredHud = overToolbar ? null : findHoveredHud(huds, mouseX, mouseY);
        HudModule activeTopHud = resizingHud != null ? resizingHud : draggedHud;

        // Render all HUD modules (disabled first, then enabled, then active dragged/resized on top)
        for (HudModule hud : huds) {
            if (hud != activeTopHud && !hud.isEnabled()) {
                renderEditableHudWidget(gui, hud, delta, mouseX, mouseY,
                        hud == hoveredHud, hud == selectedHud, false, false, theme, style);
            }
        }
        for (HudModule hud : huds) {
            if (hud != activeTopHud && hud.isEnabled()) {
                renderEditableHudWidget(gui, hud, delta, mouseX, mouseY,
                        hud == hoveredHud, hud == selectedHud, false, false, theme, style);
            }
        }
        if (activeTopHud != null) {
            renderEditableHudWidget(gui, activeTopHud, delta, mouseX, mouseY,
                    true, true, activeTopHud == draggedHud, activeTopHud == resizingHud, theme, style);
        }

        // Draw glowing Figma-style magnetic snap guides on top of widgets
        if (draggedHud != null && !activeGuides.isEmpty()) {
            drawSnapGuides(gui, activeGuides, theme);
        }

        // Determine which widget gets the floating tag bar with clickable [-] [+] scale controls
        HudModule nextTagOwner;
        if (resizingHud != null) {
            nextTagOwner = resizingHud;
        } else if (draggedHud != null) {
            nextTagOwner = draggedHud;
        } else if (selectedHud != null) {
            nextTagOwner = selectedHud;
        } else if (hoveredHud != null) {
            nextTagOwner = hoveredHud;
        } else if (tagBarHud != null && !overToolbar
                && UiDraw.isInside(mouseX, mouseY, tagX - 3.0f, tagY - 3.0f, tagW + 6.0f, tagH + 6.0f)) {
            nextTagOwner = tagBarHud;
        } else {
            nextTagOwner = null;
        }
        tagBarHud = nextTagOwner;
        if (tagBarHud != null) {
            renderWidgetTagBar(gui, tagBarHud, mouseX, mouseY, tagBarHud == resizingHud, theme);
        }

        // Ultra-slim bottom-docked glass toolbar (auto-dims to 25% alpha while dragging/resizing)
        renderToolbar(gui, huds, barAlpha, mouseX, mouseY, activelyEditing, theme, style);

        // Crisp bottom-center control legend explicitly teaching resizing
        renderHintBar(gui, barAlpha, theme);

        // Top-center floating toast banner (never blocks bottom toolbar)
        if (toastTimer > 0.0f) {
            float alpha = Math.min(1.0f, toastTimer / 0.30f);
            renderTopToast(gui, toastMessage, alpha, theme, style);
        }
    }

    private void drawAlignmentGrid(GuiGraphicsExtractor gui, Theme theme) {
        boolean active = draggedHud != null || resizingHud != null;
        int lineCol = ColorMath.withAlphaF(0xFFFFFFFF, active ? 0.08f : 0.045f);
        int marginCol = ColorMath.withAlphaF(theme.accentPrimary(), active ? 0.14f : 0.06f);

        float cx = this.width * 0.5f;
        float cy = this.height * 0.5f;
        GlassRenderer.drawRoundedRect(gui, cx - 0.5f, 0.0f, 1.0f, this.height, 0.0f, lineCol);
        GlassRenderer.drawRoundedRect(gui, 0.0f, cy - 0.5f, this.width, 1.0f, 0.0f, lineCol);
        GlassRenderer.drawDiamondAccent(gui, cx, cy, 5.5f, ColorMath.withAlphaF(theme.accentPrimary(), 0.35f));

        float m = HudSnapEngine.SCREEN_MARGIN;
        GlassRenderer.drawRoundedRect(
                gui, m, m, Math.max(1.0f, this.width - m * 2.0f), Math.max(1.0f, this.height - m * 2.0f),
                CornerRadii.ZERO, 0, marginCol, 0.75f
        );
    }

    private void renderEditableHudWidget(
            GuiGraphicsExtractor gui,
            HudModule hud,
            float delta,
            int mouseX, int mouseY,
            boolean hovered, boolean selected, boolean dragging, boolean resizing,
            Theme theme, GlassStyle style
    ) {
        // Render live HUD widget in preview mode (even disabled ones render preview beneath dim veil)
        hud.renderHud(gui, delta, true);

        float w = hud.getScaledWidth();
        float h = hud.getScaledHeight();
        float x = hud.resolveScreenX(this.width);
        float y = hud.resolveScreenY(this.height);

        CornerRadii radii = CornerRadii.merged(
                theme.cornerRadius(),
                hud.isDockedTop(), hud.isDockedRight(), hud.isDockedBottom(), hud.isDockedLeft()
        );

        boolean enabled = hud.isEnabled();
        if (!enabled) {
            GlassRenderer.drawRoundedRect(
                    gui, x, y, w, h, radii,
                    ColorMath.withAlphaF(0xFF070A12, hovered ? 0.52f : 0.66f),
                    ColorMath.withAlphaF(hovered ? theme.accentPrimary() : 0xFFFFFFFF, hovered ? 0.55f : 0.18f),
                    0.9f
            );
            float labelScale = 0.68f;
            float maxTagW = Math.max(24.0f, w - 24.0f);
            String offLabel = UiDraw.truncate(CpucFonts.Face.MONO, hud.getName() + " [OFF]", (maxTagW - 8.0f) / labelScale);
            float pillW = Math.min(maxTagW, CpucFonts.scaledWidth(CpucFonts.Face.MONO, offLabel, labelScale) + 8.0f);
            float pillH = 12.0f;
            GlassRenderer.drawRoundedRect(
                    gui, x + 3.0f, y + 3.0f, pillW, pillH, CornerRadii.uniform(3.5f),
                    ColorMath.withAlphaF(0xFF090D18, 0.88f),
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.20f),
                    0.7f
            );
            CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, offLabel, x + 7.0f, y + 6.0f,
                    labelScale, ColorMath.withAlphaF(theme.textSecondary(), 0.96f));
        }

        // Interactive bounding frame, spotlight border & draggable corner resize handle
        if (dragging || resizing || selected || hovered) {
            int outlineCol = (dragging || resizing)
                    ? theme.accentPrimary()
                    : (selected ? ColorMath.withAlphaF(theme.accentPrimary(), 0.88f)
                    : ColorMath.withAlphaF(theme.accentSecondary(), 0.68f));
            GlassRenderer.drawRoundedRect(gui, x, y, w, h, radii, 0, outlineCol, (dragging || resizing) ? 1.45f : 1.0f);
            GlassRenderer.drawSpotlightBorder(gui, x, y, w, h, radii, mouseX, mouseY, theme.accentPrimary(),
                    (dragging || resizing) ? 1.0f : 0.85f);
            if (selected && keyboardNavActive && !dragging && !resizing) {
                ClickGuiScreen.drawFocusRing(gui, x, y, w, h, radii, theme, 1.0f);
            }

            // Draggable 10x10px glowing bottom-right L-bracket + crystal diamond resize handle
            boolean handleHot = resizing || isInsideResizeHandle(mouseX, mouseY, x, y, w, h);
            drawCornerResizeHandle(gui, x, y, w, h, handleHot, resizing, theme);
        }

        // Eye icon enable/disable toggle (always visible for disabled widgets, visible on hover/select for enabled)
        if (!enabled || hovered || selected) {
            float eyeSize = Math.min(EYE_BTN_SIZE, Math.max(10.0f, h * 0.45f));
            float eyeX = x + w - eyeSize - 2.0f;
            float eyeY = y + 2.0f;
            boolean hoverEye = !resizing && !dragging && isInsideEyeButton(mouseX, mouseY, x, y, w, h);
            GlassRenderer.drawRoundedRect(
                    gui, eyeX, eyeY, eyeSize, eyeSize, CornerRadii.uniform(3.5f),
                    ColorMath.withAlphaF(theme.glassBaseColor(), hoverEye ? 0.94f : 0.76f),
                    ColorMath.withAlphaF(enabled ? theme.accentPrimary() : theme.textMuted(), hoverEye ? 0.95f : 0.52f),
                    0.85f
            );
            GlassRenderer.drawProceduralIcon(
                    gui, IconId.EYE, eyeX + 2.0f, eyeY + 2.0f, eyeSize - 4.0f,
                    enabled ? theme.accentPrimary() : ColorMath.withAlphaF(theme.textMuted(), 0.65f)
            );
        }
    }

    /**
     * Draws a glowing 10x10px bottom-right corner L-bracket & crystal diamond grip indicating
     * the widget can be dragged to resize smoothly between 0.50x and 2.50x.
     */
    private void drawCornerResizeHandle(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            boolean hot, boolean active,
            Theme theme
    ) {
        float rx = x + w;
        float ry = y + h;
        float armLen = Math.min(RESIZE_HANDLE_SIZE, Math.max(7.0f, Math.min(w, h) * 0.42f));
        float thick = hot ? 2.2f : 1.75f;

        int accent = active ? 0xFFF8FAFC : theme.accentPrimary();
        int glowCol = ColorMath.withAlphaF(theme.accentPrimary(), hot ? 0.48f : 0.24f);
        int coreCol = hot ? 0xFFF8FAFC : ColorMath.withAlphaF(accent, 0.96f);

        // Subtle dark corner contrast backing so the glowing handle pops over any bright world scene
        GlassRenderer.drawRoundedRect(
                gui, rx - armLen - 1.5f, ry - armLen - 1.5f, armLen + 2.5f, armLen + 2.5f,
                CornerRadii.uniform(3.0f),
                ColorMath.withAlphaF(0xFF060912, hot ? 0.62f : 0.34f),
                0, 0.0f
        );

        // Soft outer luminous halo along both L-bracket arms
        GlassRenderer.drawRoundedRect(gui, rx - armLen - 0.5f, ry - thick - 1.0f, armLen + 1.5f, thick + 2.0f, 1.5f, glowCol);
        GlassRenderer.drawRoundedRect(gui, rx - thick - 1.0f, ry - armLen - 0.5f, thick + 2.0f, armLen + 1.5f, 1.5f, glowCol);

        // Crisp glowing L-bracket arms
        GlassRenderer.drawRoundedRect(gui, rx - armLen, ry - thick, armLen, thick, 0.9f, coreCol);
        GlassRenderer.drawRoundedRect(gui, rx - thick, ry - armLen, thick, armLen, 0.9f, coreCol);

        // Crystal diamond grip at corner apex
        float gx = rx - 1.5f;
        float gy = ry - 1.5f;
        if (hot) {
            GlassRenderer.drawDiamondAccent(gui, gx, gy, 9.0f, ColorMath.withAlphaF(theme.accentPrimary(), 0.45f));
        }
        GlassRenderer.drawDiamondAccent(gui, gx, gy, hot ? 5.8f : 4.6f, coreCol);
    }

    /**
     * Renders the floating widget header tag above/below the selected or hovered widget:
     * {@code Name  1.00x  [-] [+]}. Clicking {@code [-]} or {@code [+]} steps scale by {@code ±0.10x}.
     */
    private void renderWidgetTagBar(
            GuiGraphicsExtractor gui,
            HudModule hud,
            int mouseX, int mouseY,
            boolean resizing,
            Theme theme
    ) {
        float x = hud.resolveScreenX(this.width);
        float y = hud.resolveScreenY(this.height);
        float h = hud.getScaledHeight();

        float textScale = 0.78f;
        String namePart = hud.getName();
        String scalePart = String.format(Locale.ROOT, "%.2fx", hud.getScale());
        boolean merged = hud.getDockState().isAnyDocked();

        float nameW = CpucFonts.scaledWidth(CpucFonts.Face.UI_BOLD, namePart, textScale);
        float scaleW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, scalePart, textScale);
        float mergedW = merged ? (CpucFonts.scaledWidth(CpucFonts.Face.MONO, "MERGED", 0.66f) + 6.0f) : 0.0f;

        tagBtnW = 14.0f;
        tagBtnH = 13.0f;
        float padL = 6.5f;
        float padR = 3.0f;
        float gapText = 5.5f;
        float gapBtns = 2.5f;

        tagH = 18.0f;
        tagW = padL + nameW + gapText + scaleW + (merged ? 4.0f + mergedW : 0.0f) + 5.5f + tagBtnW + gapBtns + tagBtnW + padR;
        tagX = ColorMath.clamp(x, 6.0f, Math.max(6.0f, this.width - tagW - 6.0f));

        // Prefer above widget; fall back below unless that collides with the bottom toolbar
        float aboveY = y - tagH - 4.0f;
        float belowY = y + h + 4.0f;
        if (aboveY >= 4.0f) {
            tagY = aboveY;
        } else if (belowY + tagH <= barY - 3.0f) {
            tagY = belowY;
        } else {
            tagY = ColorMath.clamp(aboveY, 4.0f, Math.max(4.0f, barY - tagH - 3.0f));
        }

        // Tag pill shell
        CornerRadii tagRadii = CornerRadii.uniform(5.0f);
        GlassRenderer.drawRoundedRect(
                gui, tagX, tagY, tagW, tagH, tagRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.92f),
                ColorMath.withAlphaF(resizing ? 0xFFF8FAFC : theme.accentPrimary(), resizing ? 0.92f : 0.72f),
                resizing ? 1.15f : 0.9f
        );

        float textY = tagY + (tagH - CpucFonts.lineHeight() * textScale) * 0.5f + 0.5f;
        float cursorX = tagX + padL;
        CpucFonts.drawScaled(gui, CpucFonts.Face.UI_BOLD, namePart, cursorX, textY, textScale, theme.textPrimary());
        cursorX += nameW + gapText;

        int scaleCol = resizing ? 0xFFFFFFFF : theme.accentPrimary();
        CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, scalePart, cursorX, textY, textScale, scaleCol);
        cursorX += scaleW;

        if (merged) {
            cursorX += 4.0f;
            float mH = 11.0f;
            float mY = tagY + (tagH - mH) * 0.5f;
            GlassRenderer.drawRoundedRect(
                    gui, cursorX, mY, mergedW, mH, CornerRadii.uniform(3.0f),
                    ColorMath.withAlphaF(theme.accentSecondary(), 0.22f),
                    ColorMath.withAlphaF(theme.accentSecondary(), 0.55f),
                    0.7f
            );
            CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, "MERGED", cursorX + 3.0f, mY + 2.5f, 0.66f, theme.accentSecondary());
            cursorX += mergedW;
        }

        // Clickable [-] and [+] mini-buttons
        tagMinusX = tagX + tagW - padR - tagBtnW * 2.0f - gapBtns;
        tagMinusY = tagY + (tagH - tagBtnH) * 0.5f;
        tagPlusX = tagMinusX + tagBtnW + gapBtns;
        tagPlusY = tagMinusY;

        boolean canMinus = hud.getScale() > HudModule.MIN_SCALE + 0.005f;
        boolean canPlus = hud.getScale() < HudModule.MAX_SCALE - 0.005f;
        boolean hoverMinus = canMinus && UiDraw.isInside(mouseX, mouseY, tagMinusX, tagMinusY, tagBtnW, tagBtnH);
        boolean hoverPlus = canPlus && UiDraw.isInside(mouseX, mouseY, tagPlusX, tagPlusY, tagBtnW, tagBtnH);

        drawScaleMiniButton(gui, tagMinusX, tagMinusY, tagBtnW, tagBtnH, false, hoverMinus, canMinus, 1.0f, theme);
        drawScaleMiniButton(gui, tagPlusX, tagPlusY, tagBtnW, tagBtnH, true, hoverPlus, canPlus, 1.0f, theme);
    }

    private static void drawScaleMiniButton(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            boolean isPlus, boolean hovered, boolean enabled,
            float alpha,
            Theme theme
    ) {
        int fill = hovered
                ? ColorMath.withAlphaF(theme.accentPrimary(), 0.34f * alpha)
                : ColorMath.withAlphaF(0xFF131A2C, (enabled ? 0.85f : 0.45f) * alpha);
        int border = hovered
                ? ColorMath.withAlphaF(theme.accentPrimary(), 0.95f * alpha)
                : ColorMath.withAlphaF(0xFFFFFFFF, (enabled ? 0.24f : 0.10f) * alpha);
        GlassRenderer.drawRoundedRect(gui, x, y, w, h, CornerRadii.uniform(3.5f), fill, border, hovered ? 1.0f : 0.75f);

        int glyphCol = enabled
                ? UiDraw.scaleAlpha(hovered ? 0xFFFFFFFF : theme.textPrimary(), alpha)
                : UiDraw.scaleAlpha(theme.textMuted(), 0.55f * alpha);
        float cx = x + w * 0.5f;
        float cy = y + h * 0.5f;
        float barLen = 5.5f;
        float barT = 1.3f;
        GlassRenderer.drawRoundedRect(gui, cx - barLen * 0.5f, cy - barT * 0.5f, barLen, barT, 0.5f, glyphCol);
        if (isPlus) {
            GlassRenderer.drawRoundedRect(gui, cx - barT * 0.5f, cy - barLen * 0.5f, barT, barLen, 0.5f, glyphCol);
        }
    }

    private void drawSnapGuides(GuiGraphicsExtractor gui, List<HudSnapEngine.SnapGuide> guides, Theme theme) {
        for (HudSnapEngine.SnapGuide g : guides) {
            int col = g.isCenterGuide() ? theme.accentPrimary() : theme.accentSecondary();
            int glow = ColorMath.withAlphaF(col, 0.28f);
            int core = ColorMath.withAlphaF(col, 0.95f);

            if (g.isVertical()) {
                float top = Math.min(g.y1(), g.y2());
                float len = Math.max(2.0f, Math.abs(g.y2() - g.y1()));
                GlassRenderer.drawRoundedRect(gui, g.x1() - 2.0f, top, 4.0f, len, 1.5f, glow);
                GlassRenderer.drawRoundedRect(gui, g.x1() - 0.5f, top, 1.0f, len, 0.5f, core);
                GlassRenderer.drawDiamondAccent(gui, g.x1(), top, 4.5f, core);
                GlassRenderer.drawDiamondAccent(gui, g.x1(), top + len, 4.5f, core);
            } else {
                float left = Math.min(g.x1(), g.x2());
                float len = Math.max(2.0f, Math.abs(g.x2() - g.x1()));
                GlassRenderer.drawRoundedRect(gui, left, g.y1() - 2.0f, len, 4.0f, 1.5f, glow);
                GlassRenderer.drawRoundedRect(gui, left, g.y1() - 0.5f, len, 1.0f, 0.5f, core);
                GlassRenderer.drawDiamondAccent(gui, left, g.y1(), 4.5f, core);
                GlassRenderer.drawDiamondAccent(gui, left + len, g.y1(), 4.5f, core);
            }
        }
    }

    private void computeToolbarLayout(float open) {
        float padX = 6.0f;
        float diamondZone = 11.0f;
        float gap = 4.0f;

        snapBtnW = 64.0f;
        scaleMinusW = 16.0f;
        scaleMidW = 30.0f;
        scalePlusW = 16.0f;
        scaleGroupW = scaleMinusW + scaleMidW + scalePlusW; // 62px
        resetBtnW = 48.0f;
        menuBtnW = 46.0f;
        doneBtnW = 46.0f;

        // Total width: 6 + 11 + 64 + 4 + 62 + 4 + 48 + 4 + 46 + 4 + 46 + 6 = 305px (< 320px at every resolution!)
        barW = padX * 2.0f + diamondZone + snapBtnW + scaleGroupW + resetBtnW + menuBtnW + doneBtnW + gap * 4.0f;
        barH = 26.0f;
        barX = (this.width - barW) * 0.5f;
        float targetBarY = Math.min(this.height - 46.0f, Math.max(82.0f, this.height * 0.25f));
        barY = targetBarY - (1.0f - open) * 14.0f;

        btnH = 18.0f;
        btnY = barY + (barH - btnH) * 0.5f;

        snapBtnX = barX + padX + diamondZone;
        scaleGroupX = snapBtnX + snapBtnW + gap;
        scaleMinusX = scaleGroupX;
        scaleMidX = scaleMinusX + scaleMinusW;
        scalePlusX = scaleMidX + scaleMidW;
        resetBtnX = scaleGroupX + scaleGroupW + gap;
        menuBtnX = resetBtnX + resetBtnW + gap;
        doneBtnX = menuBtnX + menuBtnW + gap;
    }

    private void renderToolbar(
            GuiGraphicsExtractor gui,
            List<HudModule> huds,
            float alpha,
            int mouseX, int mouseY,
            boolean activelyEditing,
            Theme theme, GlassStyle style
    ) {
        CornerRadii barRadii = CornerRadii.pill(barH);
        if (alpha > 0.65f) {
            GlassRenderer.drawGlassPanel(gui, barX, barY, barW, barH, barRadii, style, 0.70f, 0.16f * alpha);
        }
        GlassRenderer.drawRoundedRect(
                gui, barX, barY, barW, barH, barRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), (alpha > 0.65f ? 0.46f : 0.72f) * alpha),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.42f * alpha),
                0.95f
        );

        // Brand micro-diamond accent on left
        GlassRenderer.drawDiamondAccent(
                gui, barX + 10.5f, barY + barH * 0.5f, 5.5f,
                ColorMath.withAlphaF(theme.accentPrimary(), alpha)
        );

        boolean allowHover = !activelyEditing;

        // 1. Snap: ON / Snap: OFF (64px)
        drawSlimToolbarButton(
                gui, snapBtnX, btnY, snapBtnW, btnH,
                snapEnabled ? "Snap: ON" : "Snap: OFF",
                allowHover && UiDraw.isInside(mouseX, mouseY, snapBtnX, btnY, snapBtnW, btnH),
                snapEnabled, alpha, mouseX, mouseY, theme
        );

        // 2. Global HUD Scale Stepper: [-] 100% [+] (62px)
        int avgPct = Math.round(computeAverageHudScale(huds) * 100.0f);
        boolean hoverScaleGroup = allowHover && UiDraw.isInside(mouseX, mouseY, scaleGroupX, btnY, scaleGroupW, btnH);
        boolean hoverMinus = allowHover && UiDraw.isInside(mouseX, mouseY, scaleMinusX, btnY, scaleMinusW, btnH);
        boolean hoverMid = allowHover && UiDraw.isInside(mouseX, mouseY, scaleMidX, btnY, scaleMidW, btnH);
        boolean hoverPlus = allowHover && UiDraw.isInside(mouseX, mouseY, scalePlusX, btnY, scalePlusW, btnH);

        CornerRadii scaleRadii = CornerRadii.uniform(Math.min(theme.cornerRadius() * 0.75f, btnH * 0.45f));
        GlassRenderer.drawRoundedRect(
                gui, scaleGroupX, btnY, scaleGroupW, btnH, scaleRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.72f * alpha),
                ColorMath.withAlphaF(hoverScaleGroup ? theme.accentPrimary() : 0xFFFFFFFF, (hoverScaleGroup ? 0.68f : 0.16f) * alpha),
                0.85f
        );

        if (hoverMinus) {
            GlassRenderer.drawRoundedRect(gui, scaleMinusX + 0.5f, btnY + 0.5f, scaleMinusW - 0.5f, btnH - 1.0f,
                    CornerRadii.leftOnly(btnH * 0.4f), ColorMath.withAlphaF(theme.accentPrimary(), 0.28f * alpha), 0, 0.0f);
        } else if (hoverMid) {
            GlassRenderer.drawRoundedRect(gui, scaleMidX, btnY + 0.5f, scaleMidW, btnH - 1.0f,
                    CornerRadii.ZERO, ColorMath.withAlphaF(theme.accentPrimary(), 0.14f * alpha), 0, 0.0f);
        } else if (hoverPlus) {
            GlassRenderer.drawRoundedRect(gui, scalePlusX, btnY + 0.5f, scalePlusW - 0.5f, btnH - 1.0f,
                    CornerRadii.rightOnly(btnH * 0.4f), ColorMath.withAlphaF(theme.accentPrimary(), 0.28f * alpha), 0, 0.0f);
        }

        // Hairline segment dividers
        int divCol = ColorMath.withAlphaF(0xFFFFFFFF, 0.14f * alpha);
        GlassRenderer.drawRoundedRect(gui, scaleMidX, btnY + 3.0f, 0.8f, btnH - 6.0f, 0.0f, divCol);
        GlassRenderer.drawRoundedRect(gui, scalePlusX, btnY + 3.0f, 0.8f, btnH - 6.0f, 0.0f, divCol);

        // Vector [-] and [+] glyphs inside global stepper
        int minusCol = UiDraw.scaleAlpha(hoverMinus ? 0xFFFFFFFF : theme.textSecondary(), alpha);
        int plusCol = UiDraw.scaleAlpha(hoverPlus ? 0xFFFFFFFF : theme.textSecondary(), alpha);
        float cy = btnY + btnH * 0.5f;
        GlassRenderer.drawRoundedRect(gui, scaleMinusX + (scaleMinusW - 5.2f) * 0.5f, cy - 0.65f, 5.2f, 1.3f, 0.5f, minusCol);
        GlassRenderer.drawRoundedRect(gui, scalePlusX + (scalePlusW - 5.2f) * 0.5f, cy - 0.65f, 5.2f, 1.3f, 0.5f, plusCol);
        GlassRenderer.drawRoundedRect(gui, scalePlusX + (scalePlusW - 1.3f) * 0.5f, cy - 2.6f, 1.3f, 5.2f, 0.5f, plusCol);

        String pctText = avgPct + "%";
        float pctScale = Math.min(0.84f, (scaleMidW - 3.0f) / Math.max(1.0f, CpucFonts.width(CpucFonts.Face.MONO, pctText)));
        float pctY = btnY + (btnH - CpucFonts.lineHeight() * pctScale) * 0.5f + 0.5f;
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, pctText, scaleMidX + scaleMidW * 0.5f, pctY, pctScale,
                UiDraw.scaleAlpha(hoverMid ? theme.accentPrimary() : theme.textPrimary(), alpha), false
        );

        // Subtle micro-tooltip above global HUD scale stepper on hover
        if (hoverScaleGroup && alpha > 0.8f) {
            String tip = hoverMid ? "Click to Reset All HUD Scale (100%)" : "HUD Scale (- / + All)";
            float tipScale = 0.72f;
            float tipW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, tip, tipScale) + 10.0f;
            float tipH = 14.0f;
            float tipX = ColorMath.clamp(scaleGroupX + (scaleGroupW - tipW) * 0.5f, 6.0f, this.width - tipW - 6.0f);
            float tipY = barY - tipH - 4.0f;
            GlassRenderer.drawRoundedRect(
                    gui, tipX, tipY, tipW, tipH, CornerRadii.uniform(4.0f),
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.92f),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.55f), 0.75f
            );
            CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, tip, tipX + tipW * 0.5f,
                    tipY + (tipH - CpucFonts.lineHeight() * tipScale) * 0.5f + 0.5f,
                    tipScale, theme.textPrimary(), false);
        }

        // 3. Reset (48px)
        drawSlimToolbarButton(
                gui, resetBtnX, btnY, resetBtnW, btnH, "Reset",
                allowHover && UiDraw.isInside(mouseX, mouseY, resetBtnX, btnY, resetBtnW, btnH),
                false, alpha, mouseX, mouseY, theme
        );

        // 4. Menu (46px)
        drawSlimToolbarButton(
                gui, menuBtnX, btnY, menuBtnW, btnH, "Menu",
                allowHover && UiDraw.isInside(mouseX, mouseY, menuBtnX, btnY, menuBtnW, btnH),
                false, alpha, mouseX, mouseY, theme
        );

        // 5. Done (46px)
        drawSlimToolbarButton(
                gui, doneBtnX, btnY, doneBtnW, btnH, "Done",
                allowHover && UiDraw.isInside(mouseX, mouseY, doneBtnX, btnY, doneBtnW, btnH),
                true, alpha, mouseX, mouseY, theme
        );
    }

    /**
     * Draws a crisp, zero-ellipsis slim toolbar button with smooth opacity scaling.
     */
    private static void drawSlimToolbarButton(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            String label,
            boolean hovered,
            boolean primary,
            float alpha,
            float mouseX, float mouseY,
            Theme theme
    ) {
        float r = Math.min(theme.cornerRadius() * 0.75f, h * 0.45f);
        CornerRadii radii = CornerRadii.uniform(r);
        int fill;
        int border;
        if (primary) {
            fill = GlassRenderer.mixArgb(
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.28f),
                    ColorMath.withAlphaF(theme.accentSecondary(), 0.40f),
                    hovered ? 0.85f : 0.25f
            );
            border = ColorMath.withAlphaF(theme.accentPrimary(), hovered ? 0.94f : 0.64f);
        } else {
            fill = GlassRenderer.mixArgb(
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.72f),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.22f),
                    hovered ? 0.75f : 0.06f
            );
            border = hovered
                    ? ColorMath.withAlphaF(theme.accentPrimary(), 0.72f)
                    : ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.14f, theme.borderOpacity() * 0.75f));
        }

        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, radii,
                UiDraw.scaleAlpha(fill, alpha),
                UiDraw.scaleAlpha(border, alpha),
                hovered ? 1.05f : 0.85f
        );
        if (hovered && alpha > 0.5f) {
            GlassRenderer.drawSpotlightBorder(gui, x, y, w, h, radii, mouseX, mouseY, theme.accentPrimary(), 0.88f * alpha);
        }

        CpucFonts.Face face = primary ? CpucFonts.Face.DISPLAY_BOLD : CpucFonts.Face.UI_BOLD;
        float rawW = Math.max(1.0f, CpucFonts.width(face, label));
        float textScale = Math.min(0.92f, (w - 6.0f) / rawW);
        float ty = y + (h - CpucFonts.lineHeight() * textScale) * 0.5f + 0.5f;
        int textCol = UiDraw.scaleAlpha(primary || hovered ? theme.textPrimary() : theme.textSecondary(), alpha);
        CpucFonts.drawCentered(gui, face, label, x + w * 0.5f, ty, textScale, textCol, false);
    }

    private void renderHintBar(GuiGraphicsExtractor gui, float alpha, Theme theme) {
        String hint = "DRAG OR TAB+ARROWS TO MOVE  //  CORNER, SCROLL OR +/- TO SCALE  //  SPACE TOGGLE  //  R-CLICK SETTINGS";
        float rawHintW = Math.max(1.0f, CpucFonts.kickerWidth(hint, 1.0f));
        float hintScale = Math.min(0.60f, Math.max(0.38f, (this.width - 24.0f) / rawHintW));
        float hintW = CpucFonts.kickerWidth(hint, hintScale);
        float padX = 8.0f;
        float pillH = Math.max(12.0f, CpucFonts.lineHeight() * hintScale + 6.0f);
        float pillY = this.height - pillH - 4.0f;
        float hx = (this.width - hintW) * 0.5f;
        float hy = pillY + (pillH - CpucFonts.lineHeight() * hintScale) * 0.5f + 0.5f;
        GlassRenderer.drawRoundedRect(
                gui, hx - padX, pillY, hintW + padX * 2.0f, pillH, CornerRadii.pill(pillH),
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.62f * alpha),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.14f * alpha), 0.75f
        );
        CpucFonts.drawKicker(gui, hint, hx, hy, ColorMath.withAlphaF(theme.textSecondary(), 0.92f * alpha), hintScale);
    }

    private void renderTopToast(
            GuiGraphicsExtractor gui,
            String message,
            float alpha,
            Theme theme,
            GlassStyle style
    ) {
        if (message == null || message.isEmpty() || alpha <= 0.02f) {
            return;
        }
        String text = UiDraw.truncate(CpucFonts.Face.UI_BOLD, message, Math.min(360.0f, this.width - 40.0f));
        float tw = CpucFonts.width(CpucFonts.Face.UI_BOLD, text);
        float w = tw + 30.0f;
        float h = 22.0f;
        float x = (this.width - w) * 0.5f;
        float y = 10.0f - (1.0f - alpha) * 6.0f;

        CornerRadii radii = CornerRadii.pill(h);
        GlassRenderer.drawGlassPanel(gui, x, y, w, h, radii, style, 0.60f, 0.22f * alpha);
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, radii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.58f * alpha),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.72f * alpha),
                0.95f
        );
        GlassRenderer.drawDiamondAccent(gui, x + 11.5f, y + h * 0.5f, 5.2f, ColorMath.withAlphaF(theme.accentPrimary(), alpha));
        CpucFonts.drawUiBold(
                gui, text,
                Math.round(x + 20.0f),
                Math.round(y + (h - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                ColorMath.withAlphaF(theme.textPrimary(), alpha)
        );
    }

    private static boolean isInsideResizeHandle(double mx, double my, float x, float y, float w, float h) {
        float hitSize = Math.min(RESIZE_HANDLE_SIZE + 2.0f, Math.max(8.0f, Math.min(w, h) * 0.55f));
        float hx = x + w - hitSize;
        float hy = y + h - hitSize;
        return UiDraw.isInside(mx, my, hx, hy, hitSize + RESIZE_HIT_PAD, hitSize + RESIZE_HIT_PAD);
    }

    private static boolean isInsideEyeButton(double mx, double my, float x, float y, float w, float h) {
        float eyeSize = Math.min(EYE_BTN_SIZE, Math.max(10.0f, h * 0.45f));
        float eyeX = x + w - eyeSize - 2.0f;
        float eyeY = y + 2.0f;
        if (h < 26.0f && my >= y + h * 0.55f) {
            return false;
        }
        return UiDraw.isInside(mx, my, eyeX - 2.0f, eyeY - 2.0f, eyeSize + 4.0f, eyeSize + 4.0f);
    }

    private HudModule findHoveredHud(List<HudModule> huds, double mx, double my) {
        // Check enabled widgets on top first (reverse order), then disabled widgets
        for (int pass = 0; pass < 2; pass++) {
            boolean wantEnabled = (pass == 0);
            for (int i = huds.size() - 1; i >= 0; i--) {
                HudModule hud = huds.get(i);
                if (hud.isEnabled() != wantEnabled) {
                    continue;
                }
                float x = hud.resolveScreenX(this.width);
                float y = hud.resolveScreenY(this.height);
                if (UiDraw.isInside(mx, my, x, y, hud.getScaledWidth(), hud.getScaledHeight())) {
                    return hud;
                }
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        keyboardNavActive = false;
        double mx = event.x();
        double my = event.y();

        // 1. Slim bottom-docked toolbar clicks
        if (event.button() == 0 && UiDraw.isInside(mx, my, barX, barY, barW, barH)) {
            if (UiDraw.isInside(mx, my, snapBtnX, btnY, snapBtnW, btnH)) {
                snapEnabled = !snapEnabled;
                CpucClient.getInstance().playTactileClick(snapEnabled ? 1.25f : 0.98f);
                showToast(snapEnabled ? "Magnetic Snapping ENABLED" : "Magnetic Snapping disabled");
                return true;
            }
            if (UiDraw.isInside(mx, my, scaleMinusX, btnY, scaleMinusW, btnH)) {
                adjustGlobalHudScale(-GLOBAL_SCALE_STEP);
                return true;
            }
            if (UiDraw.isInside(mx, my, scaleMidX, btnY, scaleMidW, btnH)) {
                resetGlobalHudScale();
                return true;
            }
            if (UiDraw.isInside(mx, my, scalePlusX, btnY, scalePlusW, btnH)) {
                adjustGlobalHudScale(GLOBAL_SCALE_STEP);
                return true;
            }
            if (UiDraw.isInside(mx, my, resetBtnX, btnY, resetBtnW, btnH)) {
                for (HudModule hud : CpucClient.getInstance().moduleManager().getHudModules()) {
                    hud.resetPosition();
                }
                recomputeMergedDockStates();
                CpucClient.getInstance().playTactileClick(1.10f);
                showToast("Reset all HUD positions & scales");
                return true;
            }
            if (UiDraw.isInside(mx, my, menuBtnX, btnY, menuBtnW, btnH)) {
                CpucClient.getInstance().saveActiveProfileQuietly();
                CpucClient.getInstance().playTactileClick(1.22f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new ClickGuiScreen(parent));
                }
                return true;
            }
            if (UiDraw.isInside(mx, my, doneBtnX, btnY, doneBtnW, btnH)) {
                onClose();
                return true;
            }
            return true;
        }

        // 2. Floating widget tag bar clicks (clickable [-] / [+] scale buttons)
        if (event.button() == 0 && tagBarHud != null && UiDraw.isInside(mx, my, tagX, tagY, tagW, tagH)) {
            if (UiDraw.isInside(mx, my, tagMinusX - 1.0f, tagMinusY - 1.0f, tagBtnW + 2.0f, tagBtnH + 2.0f)) {
                selectedHud = tagBarHud;
                float next = Math.round((tagBarHud.getScale() - TAG_SCALE_STEP) * 20.0f) / 20.0f;
                applyHudScale(tagBarHud, next);
                recomputeMergedDockStates();
                CpucClient.getInstance().playTactileClick(0.96f);
                showToast(tagBarHud.getName() + " scale: " + String.format(Locale.ROOT, "%.2fx", tagBarHud.getScale()));
                return true;
            }
            if (UiDraw.isInside(mx, my, tagPlusX - 1.0f, tagPlusY - 1.0f, tagBtnW + 2.0f, tagBtnH + 2.0f)) {
                selectedHud = tagBarHud;
                float next = Math.round((tagBarHud.getScale() + TAG_SCALE_STEP) * 20.0f) / 20.0f;
                applyHudScale(tagBarHud, next);
                recomputeMergedDockStates();
                CpucClient.getInstance().playTactileClick(1.24f);
                showToast(tagBarHud.getName() + " scale: " + String.format(Locale.ROOT, "%.2fx", tagBarHud.getScale()));
                return true;
            }
            selectedHud = tagBarHud;
            return true;
        }

        // 3. Check selected widget's corner resize handle first (handles slight exterior hit pad cleanly)
        if (event.button() == 0 && selectedHud != null) {
            float sx = selectedHud.resolveScreenX(this.width);
            float sy = selectedHud.resolveScreenY(this.height);
            float sw = selectedHud.getScaledWidth();
            float sh = selectedHud.getScaledHeight();
            if (isInsideResizeHandle(mx, my, sx, sy, sw, sh)) {
                beginCornerResize(selectedHud, sx, sy, sw, sh, mx, my);
                return true;
            }
        }

        // 4. HUD widget interactions (right-click settings, eye toggle, corner resize, or move drag)
        List<HudModule> huds = CpucClient.getInstance().moduleManager().getHudModules();
        HudModule hit = findHoveredHud(huds, mx, my);
        if (hit != null) {
            float x = hit.resolveScreenX(this.width);
            float y = hit.resolveScreenY(this.height);
            float w = hit.getScaledWidth();
            float h = hit.getScaledHeight();

            // Right-click opens module settings directly inside ClickGUI
            if (event.button() == 1) {
                CpucClient.getInstance().playTactileClick(1.20f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new ClickGuiScreen(this, hit));
                }
                return true;
            }

            if (event.button() == 0) {
                // Eye icon enable/disable toggle (top-right)
                if (isInsideEyeButton(mx, my, x, y, w, h)) {
                    hit.toggle();
                    recomputeMergedDockStates();
                    CpucClient.getInstance().playTactileClick(hit.isEnabled() ? 1.28f : 0.96f);
                    showToast(hit.getName() + (hit.isEnabled() ? " shown" : " hidden"));
                    return true;
                }

                // Draggable bottom-right corner resize handle
                if (isInsideResizeHandle(mx, my, x, y, w, h)) {
                    beginCornerResize(hit, x, y, w, h, mx, my);
                    return true;
                }

                // Begin position drag
                selectedHud = hit;
                draggedHud = hit;
                resizingHud = null;
                dragGrabOffsetX = (float) mx - x;
                dragGrabOffsetY = (float) my - y;
                activeGuides = List.of();
                CpucClient.getInstance().playTactileClick(1.18f);
                return true;
            }
        } else if (event.button() == 0) {
            selectedHud = null;
        }

        return super.mouseClicked(event, doubleClick);
    }

    private void beginCornerResize(HudModule hud, float x, float y, float w, float h, double mx, double my) {
        selectedHud = hud;
        resizingHud = hud;
        draggedHud = null;
        resizeAnchorX = x;
        resizeAnchorY = y;
        resizeCornerOffsetX = (x + w) - (float) mx;
        resizeCornerOffsetY = (y + h) - (float) my;
        activeGuides = List.of();
        CpucClient.getInstance().playTactileClick(1.22f);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (resizingHud != null && event.button() == 0) {
            float baseW = Math.max(8.0f, resizingHud.getWidth());
            float baseH = Math.max(8.0f, resizingHud.getHeight());
            float targetRight = (float) event.x() + resizeCornerOffsetX;
            float targetBottom = (float) event.y() + resizeCornerOffsetY;
            float targetW = Math.max(baseW * HudModule.MIN_SCALE, targetRight - resizeAnchorX);
            float targetH = Math.max(baseH * HudModule.MIN_SCALE, targetBottom - resizeAnchorY);

            // Proportional diagonal projection for silky 1:1 Figma-style corner scaling
            float rawScale = (targetW * baseW + targetH * baseH) / (baseW * baseW + baseH * baseH);
            float quantized = event.hasShiftDown()
                    ? Math.round(rawScale * 20.0f) / 20.0f
                    : Math.round(rawScale * 100.0f) / 100.0f;
            float clamped = ColorMath.clamp(quantized, HudModule.MIN_SCALE, HudModule.MAX_SCALE);

            resizingHud.setScale(clamped);
            resizingHud.setPositionFromScreen(resizeAnchorX, resizeAnchorY, this.width, this.height);
            recomputeMergedDockStates();
            return true;
        }

        if (draggedHud != null && event.button() == 0) {
            float rawX = (float) event.x() - dragGrabOffsetX;
            float rawY = (float) event.y() - dragGrabOffsetY;
            boolean useSnap = snapEnabled && !event.hasAltDown();

            if (useSnap) {
                List<HudModule> all = CpucClient.getInstance().moduleManager().getHudModules();
                List<HudSnapEngine.HudRect> siblings = new ArrayList<>();
                for (HudModule other : all) {
                    if (other != draggedHud && other.isEnabled()) {
                        siblings.add(other.toHudRect(this.width, this.height));
                    }
                }
                HudSnapEngine.HudRect candidate = new HudSnapEngine.HudRect(
                        draggedHud.getId(), rawX, rawY,
                        draggedHud.getScaledWidth(), draggedHud.getScaledHeight()
                );
                HudSnapEngine.SnapResult snap = HudSnapEngine.snap(candidate, siblings, this.width, this.height);
                draggedHud.setPositionFromScreen(snap.snappedX(), snap.snappedY(), this.width, this.height);
                activeGuides = snap.guides();
            } else {
                draggedHud.setPositionFromScreen(rawX, rawY, this.width, this.height);
                activeGuides = List.of();
            }

            // Live Magnetic Snap Corner Merging while dragging
            recomputeMergedDockStates();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (resizingHud != null && event.button() == 0) {
            String msg = resizingHud.getName() + " scale: " + String.format(Locale.ROOT, "%.2fx", resizingHud.getScale());
            resizingHud = null;
            recomputeMergedDockStates();
            CpucClient.getInstance().playTactileClick(1.12f);
            showToast(msg);
            return true;
        }
        if (draggedHud != null && event.button() == 0) {
            draggedHud = null;
            activeGuides = List.of();
            recomputeMergedDockStates();
            CpucClient.getInstance().playTactileClick(1.08f);
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        List<HudModule> huds = CpucClient.getInstance().moduleManager().getHudModules();
        HudModule target = findHoveredHud(huds, mouseX, mouseY);
        if (target == null && tagBarHud != null && UiDraw.isInside(mouseX, mouseY, tagX, tagY, tagW, tagH)) {
            target = tagBarHud;
        }
        if (target != null && Math.abs(scrollY) > 0.001) {
            float nextScale = target.getScale() + (float) Math.signum(scrollY) * SCROLL_SCALE_STEP;
            applyHudScale(target, nextScale);
            selectedHud = target;
            recomputeMergedDockStates();
            showToast(target.getName() + " scale: " + String.format(Locale.ROOT, "%.2fx", target.getScale()));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        int hudEditorKey = CpucClient.getInstance().keybindManager()
                .requireGlobalSetting(KeybindManager.BIND_HUD_EDITOR).getKeyCode();

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (hudEditorKey != KeybindSetting.UNBOUND && key == hudEditorKey) {
            if (System.currentTimeMillis() - openedAtMs >= 120L) {
                onClose();
            }
            return true;
        }

        List<HudModule> huds = CpucClient.getInstance().moduleManager().getHudModules();

        // Tab / Shift+Tab cycles selected HUD widget across all HUD modules
        if (key == GLFW.GLFW_KEY_TAB && !huds.isEmpty()) {
            int curIdx = selectedHud == null ? -1 : huds.indexOf(selectedHud);
            int nextIdx;
            if (event.hasShiftDown()) {
                nextIdx = curIdx <= 0 ? huds.size() - 1 : curIdx - 1;
            } else {
                nextIdx = (curIdx + 1) % huds.size();
            }
            selectedHud = huds.get(nextIdx);
            keyboardNavActive = true;
            CpucClient.getInstance().playTactileClick(1.15f);
            showToast("Selected: " + selectedHud.getName() + (selectedHud.isEnabled() ? "" : " [OFF]"));
            return true;
        }

        // Auto-select first HUD if arrow key pressed while none selected
        if (selectedHud == null && !huds.isEmpty()
                && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT
                || key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN)) {
            selectedHud = huds.get(0);
            keyboardNavActive = true;
        }

        // Precision arrow-key nudging, +/- scaling & Space/Enter toggle for selected HUD widget
        if (selectedHud != null) {
            if (key == GLFW.GLFW_KEY_SPACE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                selectedHud.toggle();
                keyboardNavActive = true;
                recomputeMergedDockStates();
                CpucClient.getInstance().playTactileClick(selectedHud.isEnabled() ? 1.28f : 0.96f);
                showToast(selectedHud.getName() + (selectedHud.isEnabled() ? " shown" : " hidden"));
                return true;
            }
            if (key == GLFW.GLFW_KEY_EQUAL || key == GLFW.GLFW_KEY_KP_ADD) {
                float next = Math.round((selectedHud.getScale() + TAG_SCALE_STEP) * 20.0f) / 20.0f;
                applyHudScale(selectedHud, next);
                keyboardNavActive = true;
                recomputeMergedDockStates();
                CpucClient.getInstance().playTactileClick(1.24f);
                showToast(selectedHud.getName() + " scale: " + String.format(Locale.ROOT, "%.2fx", selectedHud.getScale()));
                return true;
            }
            if (key == GLFW.GLFW_KEY_MINUS || key == GLFW.GLFW_KEY_KP_SUBTRACT) {
                float next = Math.round((selectedHud.getScale() - TAG_SCALE_STEP) * 20.0f) / 20.0f;
                applyHudScale(selectedHud, next);
                keyboardNavActive = true;
                recomputeMergedDockStates();
                CpucClient.getInstance().playTactileClick(0.96f);
                showToast(selectedHud.getName() + " scale: " + String.format(Locale.ROOT, "%.2fx", selectedHud.getScale()));
                return true;
            }

            float step = event.hasShiftDown() ? 10.0f : 1.0f;
            float nx = selectedHud.resolveScreenX(this.width);
            float ny = selectedHud.resolveScreenY(this.height);
            boolean moved = false;
            if (key == GLFW.GLFW_KEY_LEFT) {
                nx -= step;
                moved = true;
            } else if (key == GLFW.GLFW_KEY_RIGHT) {
                nx += step;
                moved = true;
            } else if (key == GLFW.GLFW_KEY_UP) {
                ny -= step;
                moved = true;
            } else if (key == GLFW.GLFW_KEY_DOWN) {
                ny += step;
                moved = true;
            }
            if (moved) {
                selectedHud.setPositionFromScreen(nx, ny, this.width, this.height);
                keyboardNavActive = true;
                recomputeMergedDockStates();
                return true;
            }
        }

        return super.keyPressed(event);
    }

    @Override
    public void removed() {
        super.removed();
        recomputeMergedDockStates();
        CpucClient.getInstance().saveActiveProfileQuietly();
    }

    @Override
    public void onClose() {
        recomputeMergedDockStates();
        CpucClient.getInstance().saveActiveProfileQuietly();
        CpucClient.getInstance().playTactileClick(0.96f);
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(parent);
        }
    }
}
