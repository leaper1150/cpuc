package dev.cpuc.ui.component;

import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.input.MultiActionBinding;
import dev.cpuc.core.input.MultiActionBinding.ActionStep;
import dev.cpuc.core.input.MultiActionBinding.ActionType;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemePresets;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Interactive Prismatic Precision Visual Keyboard (ANSI 65% + Function Row + Mouse Strip)
 * with Floating Keycap Hover Tooltips, Selected Key Multi-Action Inspector, and Inline Action Picker.
 */
public final class VisualKeyboardWidget {

    public interface Callbacks {
        void onKeybindsMutated();

        void onToast(String message, boolean error);
    }

    private static final int COLOR_UNBOUND_GLASS = 0xFF0A0E19;
    private static final int COLOR_VANILLA_SLATE = 0xFF64748B;
    private static final int COLOR_MULTI_CYAN = 0xFF22D3EE;
    private static final int COLOR_PROFILE_SKY = 0xFF38BDF8;

    private record KeyDef(int keyCode, String label, int row, float uStart, float uWidth, boolean mouse) {
    }

    private record KeyRect(int keyCode, String label, float x, float y, float w, float h, boolean mouse) {
        boolean contains(double mx, double my) {
            return UiDraw.isInside(mx, my, x, y, w, h);
        }
    }

    private record PickerTarget(String id, String label, String subtitle, int swatchPrimary, int swatchSecondary) {
    }

    private record TypeOption(ActionType type, String pillLabel, String searchPlaceholder) {
    }

    private static final List<TypeOption> TYPE_OPTIONS = List.of(
            new TypeOption(null, "Vanilla Key", "Filter vanilla controls (e.g. Slot 9, Offhand)..."),
            new TypeOption(ActionType.TOGGLE_MODULE, "Toggle Mod", "Filter modules..."),
            new TypeOption(ActionType.ENABLE_MODULE, "Enable Mod", "Filter modules..."),
            new TypeOption(ActionType.DISABLE_MODULE, "Disable Mod", "Filter modules..."),
            new TypeOption(ActionType.SWITCH_THEME, "Theme", "Filter themes..."),
            new TypeOption(ActionType.SWITCH_PROFILE, "Profile", "Filter profiles..."),
            new TypeOption(ActionType.START_DRILL, "Drill", "Filter drills...")
    );

    private static final List<PickerTarget> DRILL_TARGETS = List.of(
            new PickerTarget("quick_anchor", "Quick Anchoring", "Anchor Speed", 0, 0),
            new PickerTarget("quick_totem", "Quick Totem (Offhand)", "Auto-Pop / Flash", 0, 0),
            new PickerTarget("double_hand", "Double-Handing", "Hotbar Totem", 0, 0),
            new PickerTarget("escalating_totem", "Escalating Totem", "Speed Streak", 0, 0)
    );

    private static final List<KeyDef> KEY_LAYOUT = buildKeyLayout();
    private static final List<Integer> ALL_KEY_CODES = Collections.unmodifiableList(
            KEY_LAYOUT.stream().map(KeyDef::keyCode).toList()
    );

    // Interactive state
    private int selectedKeyCode = KeybindSetting.UNBOUND;
    private BindMode pendingBindMode = BindMode.TOGGLE;
    private boolean pickerOpen = false;
    private ActionType selectedActionType = ActionType.TOGGLE_MODULE;
    private String pickerSearch = "";
    private boolean pickerSearchFocused = false;
    private float pickerScroll = 0.0f;
    private float pickerMaxScroll = 0.0f;

    // Last-frame geometry cache for WYSIWYG hit testing & deferred hover tooltip
    private final List<KeyRect> renderedKeyRects = new ArrayList<>(KEY_LAYOUT.size());
    private KeyRect hoveredKeyRect = null;
    private KeybindManager.KeySummary hoveredKeySummary = null;
    private float pickerListX, pickerListY, pickerListW, pickerListH;
    private boolean pickerListVisible = false;

    public static List<Integer> allKeyCodes() {
        return ALL_KEY_CODES;
    }

    public int getSelectedKeyCode() {
        return selectedKeyCode;
    }

    public void selectKey(int keyCode) {
        if (keyCode == KeybindSetting.UNBOUND) {
            clearSelection();
            return;
        }
        if (this.selectedKeyCode != keyCode) {
            this.selectedKeyCode = keyCode;
            this.pickerOpen = false;
            this.pickerSearch = "";
            this.pickerSearchFocused = false;
            this.pickerScroll = 0.0f;
        }
    }

    public void clearSelection() {
        this.selectedKeyCode = KeybindSetting.UNBOUND;
        this.pickerOpen = false;
        this.pickerSearch = "";
        this.pickerSearchFocused = false;
        this.pickerScroll = 0.0f;
    }

    public boolean isPickerOpen() {
        return selectedKeyCode != KeybindSetting.UNBOUND && pickerOpen;
    }

    public boolean isPickerSearchFocused() {
        return isPickerOpen() && pickerSearchFocused;
    }

    public void clearPickerSearchFocus() {
        this.pickerSearchFocused = false;
    }

    public void clearHoverState() {
        this.hoveredKeyRect = null;
        this.hoveredKeySummary = null;
    }

    /**
     * Hit-tests only rendered keycaps (in screen coordinates) for Direct Rebind mode.
     * Returns {@link KeybindSetting#UNBOUND} if the cursor is not over any keycap.
     */
    public int hitTestKeycap(double mx, double my) {
        for (KeyRect rect : renderedKeyRects) {
            if (rect.contains(mx, my)) {
                return rect.keyCode();
            }
        }
        return KeybindSetting.UNBOUND;
    }

    /**
     * Pure deterministic layout height calculation synchronized with {@link #render} and {@link #mouseClicked}.
     */
    public float computeTotalHeight(
            float availW,
            KeybindManager km,
            Collection<KeybindManager.VanillaKeyInfo> vanillaKeys,
            List<String> cachedProfiles
    ) {
        BoardMetrics bm = computeBoardMetrics(availW);
        float total = bm.boardH();
        if (selectedKeyCode != KeybindSetting.UNBOUND && km != null) {
            KeybindManager.KeySummary summary = km.getKeySummary(selectedKeyCode, vanillaKeys);
            InspectorMetrics im = computeInspectorMetrics(availW, summary, cachedProfiles);
            total += 8.0f + im.panelH();
        }
        return total;
    }

    /**
     * Renders the Visual Keyboard card and (when a key is selected) the Multi-Action Inspector Panel.
     *
     * @return total vertical height consumed by this widget
     */
    public float render(
            GuiGraphicsExtractor gui,
            float x, float y, float availW,
            int mouseX, int mouseY,
            boolean allowHover,
            float elapsed,
            boolean isListening,
            String listeningLabel,
            KeybindManager km,
            Collection<KeybindManager.VanillaKeyInfo> vanillaKeys,
            List<String> cachedProfiles,
            Theme theme,
            GlassStyle style
    ) {
        renderedKeyRects.clear();
        hoveredKeyRect = null;
        hoveredKeySummary = null;
        pickerListVisible = false;

        Map<Integer, KeybindManager.KeySummary> keyMap = km.buildKeyboardMap(ALL_KEY_CODES, vanillaKeys);
        BoardMetrics bm = computeBoardMetrics(availW);

        // 1. Visual Keyboard Glass Container
        CornerRadii boardR = CornerRadii.uniform(9.0f);
        int boardBorder = isListening
                ? ColorMath.withAlphaF(theme.accentPrimary(), 0.72f + 0.18f * (float) Math.sin(elapsed * 5.0f))
                : ColorMath.withAlphaF(0xFFFFFFFF, 0.14f);
        GlassRenderer.drawRoundedRect(
                gui, x, y, availW, bm.boardH(), boardR,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.66f),
                boardBorder,
                isListening ? 1.15f : 0.9f
        );

        // Top subtle prismatic wash
        GlassRenderer.drawRoundedGradient(
                gui, x + 1.0f, y + 1.0f, Math.max(1.0f, availW - 2.0f), 20.0f,
                CornerRadii.topOnly(8.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), isListening ? 0.14f : 0.06f),
                ColorMath.withAlphaF(theme.accentSecondary(), isListening ? 0.10f : 0.03f)
        );

        // Keyboard header: kicker or listening prompt + compact state legend
        float headerY = y + 6.5f;
        if (isListening) {
            String listenKicker = "CLICK ANY KEYCAP TO BIND: " + (listeningLabel == null ? "" : listeningLabel.toUpperCase(Locale.ROOT));
            String clipped = UiDraw.truncate(CpucFonts.Face.MONO, listenKicker, (availW - 20.0f) / 0.68f);
            CpucFonts.drawKicker(gui, clipped, x + bm.padX(), headerY, theme.accentPrimary(), 0.66f);
        } else {
            CpucFonts.drawKicker(gui, "INTERACTIVE KEYBOARD", x + bm.padX(), headerY, theme.accentPrimary(), 0.66f);
            if (availW >= 340.0f) {
                drawCompactLegend(gui, x + availW - bm.padX(), headerY + 3.0f, theme);
            }
        }

        // Subtle divider between ANSI block and Mouse Strip
        float dividerX = x + bm.padX() + bm.ansiW() + bm.mouseGap() * 0.5f;
        GlassRenderer.drawRoundedRect(
                gui, dividerX, y + bm.keysTop(), 1.0f, bm.rowsTotalH(), 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.10f)
        );

        // Mouse strip micro-header aligned cleanly with Row 0
        float mouseLeft = x + bm.padX() + bm.ansiW() + bm.mouseGap();
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, "MOUSE",
                mouseLeft + bm.mouseStripW() * 0.5f,
                y + bm.keysTop() + (bm.keyH() - CpucFonts.lineHeight() * 0.62f) * 0.5f,
                0.62f, theme.textMuted(), false
        );

        // Render every keycap
        float ansiLeft = x + bm.padX();
        float halfGap = bm.keyGap() * 0.5f;
        for (KeyDef def : KEY_LAYOUT) {
            float kx;
            float ky = y + bm.rowYOffset(def.row());
            float kw;
            float kh = bm.keyH();
            if (def.mouse()) {
                kx = mouseLeft;
                kw = bm.mouseStripW();
            } else {
                kx = ansiLeft + def.uStart() * bm.unitPx() + halfGap;
                kw = def.uWidth() * bm.unitPx() - bm.keyGap();
            }

            KeyRect rect = new KeyRect(def.keyCode(), def.label(), kx, ky, kw, kh, def.mouse());
            renderedKeyRects.add(rect);

            KeybindManager.KeySummary summary = keyMap.get(def.keyCode());
            boolean hovered = allowHover && rect.contains(mouseX, mouseY);
            boolean selected = selectedKeyCode == def.keyCode();

            drawKeycap(gui, rect, summary, hovered, selected, isListening, mouseX, mouseY, theme);

            if (hovered) {
                hoveredKeyRect = rect;
                hoveredKeySummary = summary;
            }
        }

        float totalH = bm.boardH();

        // 2. Selected Key Multi-Action Inspector Panel
        if (selectedKeyCode != KeybindSetting.UNBOUND) {
            KeybindManager.KeySummary selectedSummary = keyMap.containsKey(selectedKeyCode)
                    ? keyMap.get(selectedKeyCode)
                    : km.getKeySummary(selectedKeyCode, vanillaKeys);
            float inspectorY = y + bm.boardH() + 8.0f;
            float inspectorH = renderInspector(
                    gui, x, inspectorY, availW,
                    mouseX, mouseY, allowHover, elapsed,
                    selectedSummary, km, cachedProfiles, theme, style
            );
            totalH += 8.0f + inspectorH;
        }

        return totalH;
    }

    private void drawCompactLegend(GuiGraphicsExtractor gui, float rightX, float centerY, Theme theme) {
        String[] labels = {"Overlap", "Vanilla", "Multi", "Bound"};
        int[] colors = {UiDraw.COLOR_AMBER, COLOR_VANILLA_SLATE, theme.accentSecondary(), theme.accentPrimary()};
        float cursor = rightX;
        float scale = 0.62f;
        float textH = CpucFonts.lineHeight() * scale;
        for (int i = 0; i < labels.length; i++) {
            float tw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, labels[i], scale);
            cursor -= tw;
            CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, labels[i], cursor, centerY - textH * 0.5f, scale, theme.textMuted());
            cursor -= 6.0f;
            GlassRenderer.drawCircle(gui, cursor, centerY, 2.1f, colors[i], 0, 0.0f);
            cursor -= 10.0f;
        }
    }

    private void drawKeycap(
            GuiGraphicsExtractor gui,
            KeyRect rect,
            KeybindManager.KeySummary summary,
            boolean hovered,
            boolean selected,
            boolean isListening,
            int mouseX, int mouseY,
            Theme theme
    ) {
        float x = rect.x();
        float y = rect.y();
        float w = rect.w();
        float h = rect.h();
        CornerRadii r = CornerRadii.uniform(Math.min(4.2f, h * 0.24f));

        boolean isMulti = summary != null && summary.isMultiAction();
        boolean isSingle = summary != null && summary.isBound() && !isMulti;
        boolean hasVanillaOnly = summary != null && summary.hasVanillaOnly();
        boolean hasOverlap = summary != null && summary.hasVanillaOverlap();
        int cpucCount = summary != null ? summary.totalCpucActionCount() : 0;

        // 1. Base obsidian glass layer
        int baseFill = ColorMath.withAlphaF(COLOR_UNBOUND_GLASS, hovered ? 0.94f : 0.88f);
        int borderCol;
        float borderW = 0.85f;

        if (isMulti) {
            borderCol = ColorMath.withAlphaF(theme.accentPrimary(), hovered ? 0.98f : 0.88f);
            borderW = 1.05f;
        } else if (isSingle) {
            borderCol = ColorMath.withAlphaF(theme.accentPrimary(), hovered ? 0.96f : 0.82f);
            borderW = 1.0f;
        } else if (hasVanillaOnly) {
            borderCol = ColorMath.withAlphaF(COLOR_VANILLA_SLATE, hovered ? 0.65f : 0.30f);
        } else {
            borderCol = ColorMath.withAlphaF(0xFFFFFFFF, hovered ? (isListening ? 0.68f : 0.30f) : 0.12f);
        }

        GlassRenderer.drawRoundedRect(gui, x, y, w, h, r, baseFill, borderCol, borderW);

        // 2. State luminous frosted fill overlays
        if (isMulti) {
            // Dual-accent luminous gradient fill for Multi-Action keys
            GlassRenderer.drawRoundedGradient(
                    gui, x + 0.8f, y + 0.8f, Math.max(1.0f, w - 1.6f), Math.max(1.0f, h - 1.6f),
                    CornerRadii.uniform(Math.max(1.0f, r.topLeft() - 0.8f)),
                    ColorMath.withAlphaF(theme.accentPrimary(), hovered ? 0.42f : 0.30f),
                    ColorMath.withAlphaF(theme.accentSecondary(), hovered ? 0.44f : 0.32f),
                    false
            );
        } else if (isSingle) {
            // Luminous Theme Primary Accent frosted fill
            GlassRenderer.drawRoundedRect(
                    gui, x + 0.8f, y + 0.8f, Math.max(1.0f, w - 1.6f), Math.max(1.0f, h - 1.6f),
                    CornerRadii.uniform(Math.max(1.0f, r.topLeft() - 0.8f)),
                    ColorMath.withAlphaF(theme.accentPrimary(), hovered ? 0.34f : 0.22f),
                    0, 0.0f
            );
        } else if (hovered) {
            int hoverTint = isListening ? theme.accentPrimary() : 0xFFFFFFFF;
            GlassRenderer.drawRoundedRect(
                    gui, x + 0.8f, y + 0.8f, Math.max(1.0f, w - 1.6f), Math.max(1.0f, h - 1.6f),
                    CornerRadii.uniform(Math.max(1.0f, r.topLeft() - 0.8f)),
                    ColorMath.withAlphaF(hoverTint, isListening ? 0.18f : 0.07f),
                    0, 0.0f
            );
        }

        // 3. Cursor-tracked spotlight border on hover
        if (hovered) {
            int spotCol = hasOverlap ? UiDraw.COLOR_AMBER : (isMulti ? theme.accentSecondary() : theme.accentPrimary());
            GlassRenderer.drawSpotlightBorder(gui, x, y, w, h, r, mouseX, mouseY, spotCol, 0.90f);
        }

        // 4. Selected key crisp white/accent outer ring
        if (selected) {
            CornerRadii outerR = CornerRadii.uniform(r.topLeft() + 1.4f);
            GlassRenderer.drawRoundedRect(
                    gui, x - 1.4f, y - 1.4f, w + 2.8f, h + 2.8f, outerR,
                    0, ColorMath.withAlphaF(theme.accentPrimary(), 0.48f), 2.0f
            );
            GlassRenderer.drawRoundedRect(
                    gui, x - 0.4f, y - 0.4f, w + 0.8f, h + 0.8f, r,
                    0, 0xF5FFFFFF, 1.15f
            );
        }

        // 5. Corner status dots (top-left: amber for Vanilla+CPUC overlap, cool-slate for Vanilla only)
        if (hasOverlap) {
            GlassRenderer.drawCircle(gui, x + 3.4f, y + 3.4f, 1.85f, UiDraw.COLOR_AMBER, 0xCC0A0E19, 0.55f);
        } else if (hasVanillaOnly) {
            GlassRenderer.drawCircle(gui, x + 3.4f, y + 3.4f, 1.65f, COLOR_VANILLA_SLATE, 0, 0.0f);
        }

        // 6. Crisp JetBrains Mono keycap label
        String label = rect.label();
        float baseScale = Math.min(0.74f, h / 24.0f);
        int rawW = CpucFonts.width(CpucFonts.Face.MONO, label);
        float maxLabelW = Math.max(8.0f, w - 4.0f);
        float scale = (rawW > 0 && rawW * baseScale > maxLabelW)
                ? Math.max(0.42f, maxLabelW / rawW)
                : baseScale;
        int labelCol = (isMulti || isSingle || selected)
                ? theme.textPrimary()
                : (hovered ? theme.textPrimary() : (hasVanillaOnly ? theme.textSecondary() : theme.textMuted()));
        float textH = CpucFonts.lineHeight() * scale;
        float textY = y + (h - textH) * 0.5f + (isMulti ? 1.4f : 0.4f);
        float textCenterX = x + w * 0.5f - (isMulti && w < 30.0f ? 1.5f : 0.0f);
        CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, label, textCenterX, textY, scale, labelCol, false);

        // 7. Top-right ×N badge for Multi-Action keycaps
        if (isMulti) {
            String badge = "\u00D7" + cpucCount;
            float bScale = 0.52f;
            float bw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, badge, bScale) + 3.4f;
            float bh = 7.4f;
            float bx = x + w - bw - 1.0f;
            float by = y + 1.0f;
            GlassRenderer.drawRoundedRect(
                    gui, bx, by, bw, bh, CornerRadii.pill(bh),
                    0xE6080C16,
                    ColorMath.withAlphaF(theme.accentSecondary(), 0.90f),
                    0.65f
            );
            CpucFonts.drawCentered(
                    gui, CpucFonts.Face.MONO, badge,
                    bx + bw * 0.5f, by + (bh - CpucFonts.lineHeight() * bScale) * 0.5f + 0.3f,
                    bScale, theme.textPrimary(), false
            );
        }
    }

    /**
     * Renders the Floating Hover Tooltip ABOVE the ClickGUI body scissor so top-row keys never clip.
     */
    public void renderHoverTooltip(
            GuiGraphicsExtractor gui,
            int screenW, int screenH,
            Theme theme,
            GlassStyle style
    ) {
        if (hoveredKeyRect == null) {
            return;
        }
        KeybindManager.KeySummary summary = hoveredKeySummary;
        String keyLabel = hoveredKeyRect.label();

        record TipLine(int dotColor, String tag, int tagColor, String text, int textColor) {
        }

        List<TipLine> lines = new ArrayList<>();
        if (summary != null) {
            for (KeybindManager.KeybindEntry entry : summary.cpucEntries()) {
                String tag = entry.global() ? "GLOBAL" : "MOD";
                String suffix = entry.setting().getBindMode() == BindMode.HOLD ? " [HOLD]" : "";
                lines.add(new TipLine(theme.accentPrimary(), tag, theme.accentPrimary(), entry.displayName() + suffix, theme.textPrimary()));
            }
            for (MultiActionBinding multi : summary.multiBindings()) {
                for (ActionStep step : multi.getSteps()) {
                    int typeCol = actionTypeColor(step.type(), theme);
                    lines.add(new TipLine(typeCol, actionTypeBadge(step.type()), typeCol, step.displayLabel(), theme.textPrimary()));
                }
            }
            for (KeybindManager.VanillaKeyInfo vanilla : summary.vanillaBindings()) {
                boolean overlap = summary.hasVanillaOverlap();
                int col = overlap ? UiDraw.COLOR_AMBER : COLOR_VANILLA_SLATE;
                lines.add(new TipLine(col, "VANILLA", col, prettifyVanillaKey(vanilla.displayName()), overlap ? UiDraw.COLOR_AMBER : theme.textSecondary()));
            }
        }

        float scale = 0.78f;
        float tagScale = 0.66f;
        float padX = 9.0f;
        float padY = 7.0f;
        float headerH = 16.0f;
        float lineH = 13.0f;
        int maxShown = 8;
        int hiddenCount = Math.max(0, lines.size() - maxShown);
        int visibleLines = Math.min(lines.size(), maxShown);

        // Compute tooltip width cleanly from content
        int cpucCount = summary != null ? summary.totalCpucActionCount() : 0;
        String statusText = cpucCount >= 2 ? ("MULTI \u00D7" + cpucCount)
                : (cpucCount == 1 ? "1 ACTION"
                : ((summary != null && summary.hasVanillaOnly()) ? "VANILLA" : "UNBOUND"));
        int statusCol = cpucCount >= 2 ? COLOR_MULTI_CYAN
                : (cpucCount == 1 ? theme.accentPrimary()
                : ((summary != null && summary.hasVanillaOnly()) ? COLOR_VANILLA_SLATE : theme.textMuted()));

        float headerW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, keyLabel, 0.82f) + 18.0f
                + CpucFonts.scaledWidth(CpucFonts.Face.MONO, statusText, 0.70f) + 12.0f;
        float contentW = Math.max(146.0f, headerW);
        if (lines.isEmpty()) {
            contentW = Math.max(contentW, CpucFonts.scaledWidth(CpucFonts.Face.UI, "Click to inspect or add actions", scale));
        } else {
            for (int i = 0; i < visibleLines; i++) {
                TipLine l = lines.get(i);
                float tagW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, l.tag(), tagScale) + 8.0f;
                float textW = CpucFonts.scaledWidth(CpucFonts.Face.UI, l.text(), scale);
                contentW = Math.max(contentW, Math.min(250.0f, 10.0f + tagW + 5.0f + textW));
            }
        }

        float tipW = Math.min(screenW - 16.0f, contentW + padX * 2.0f);
        float bodyLinesH = lines.isEmpty() ? lineH : (visibleLines * lineH + (hiddenCount > 0 ? 11.0f : 0.0f));
        float tipH = padY * 2.0f + headerH + 4.0f + bodyLinesH;

        float tipX = hoveredKeyRect.x() + (hoveredKeyRect.w() - tipW) * 0.5f;
        tipX = ColorMath.clamp(tipX, 8.0f, Math.max(8.0f, screenW - tipW - 8.0f));
        float tipY = hoveredKeyRect.y() - tipH - 6.0f;
        if (tipY < 8.0f) {
            tipY = Math.min(screenH - tipH - 8.0f, hoveredKeyRect.y() + hoveredKeyRect.h() + 6.0f);
        }

        CornerRadii r = CornerRadii.uniform(8.0f);
        GlassRenderer.drawGlassPanel(gui, tipX, tipY, tipW, tipH, r, style, 0.65f, 0.16f);
        int tipBorder = (summary != null && summary.hasVanillaOverlap())
                ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.78f)
                : ColorMath.withAlphaF(cpucCount >= 2 ? theme.accentSecondary() : theme.accentPrimary(), 0.68f);
        GlassRenderer.drawRoundedRect(
                gui, tipX, tipY, tipW, tipH, r,
                ColorMath.withAlphaF(0xFF070B14, 0.90f),
                tipBorder, 0.95f
        );

        // Header row inside tooltip
        float curX = tipX + padX;
        float curY = tipY + padY;
        float keyBadgeW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, keyLabel, 0.80f) + 10.0f;
        GlassRenderer.drawRoundedRect(
                gui, curX, curY, keyBadgeW, 14.0f, CornerRadii.uniform(4.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.20f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.75f), 0.8f
        );
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, keyLabel,
                curX + keyBadgeW * 0.5f, curY + 3.2f, 0.80f, theme.textPrimary(), false
        );

        float stW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, statusText, 0.68f);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.MONO, statusText,
                tipX + tipW - padX - stW, curY + 3.8f, 0.68f, statusCol
        );

        curY += headerH;
        GlassRenderer.drawRoundedRect(
                gui, tipX + padX, curY, tipW - padX * 2.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.10f)
        );
        curY += 4.0f;

        if (lines.isEmpty()) {
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI, "Click to inspect or add actions", curX, curY + 2.0f, scale, theme.textMuted());
        } else {
            for (int i = 0; i < visibleLines; i++) {
                TipLine l = lines.get(i);
                GlassRenderer.drawCircle(gui, curX + 2.5f, curY + lineH * 0.5f, 1.8f, l.dotColor(), 0, 0.0f);
                float tagW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, l.tag(), tagScale) + 6.0f;
                GlassRenderer.drawRoundedRect(
                        gui, curX + 8.0f, curY + 1.5f, tagW, 10.0f, CornerRadii.pill(10.0f),
                        ColorMath.withAlphaF(l.tagColor(), 0.16f),
                        ColorMath.withAlphaF(l.tagColor(), 0.50f), 0.65f
                );
                CpucFonts.drawCentered(
                        gui, CpucFonts.Face.MONO, l.tag(),
                        curX + 8.0f + tagW * 0.5f, curY + 3.2f, tagScale, l.tagColor(), false
                );

                float tx = curX + 8.0f + tagW + 5.0f;
                float maxTextW = Math.max(20.0f, (tipX + tipW - padX) - tx);
                String clipped = UiDraw.truncate(CpucFonts.Face.UI, l.text(), maxTextW / scale);
                CpucFonts.drawScaled(gui, CpucFonts.Face.UI, clipped, tx, curY + 2.2f, scale, l.textColor());
                curY += lineH;
            }
            if (hiddenCount > 0) {
                CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, "+" + hiddenCount + " more...", curX + 8.0f, curY + 1.5f, 0.68f, theme.textMuted());
            }
        }
    }

    // -------------------------------------------------------------------------
    // Selected Key Multi-Action Inspector Panel
    // -------------------------------------------------------------------------

    private float renderInspector(
            GuiGraphicsExtractor gui,
            float x, float y, float availW,
            int mouseX, int mouseY,
            boolean allowHover,
            float elapsed,
            KeybindManager.KeySummary summary,
            KeybindManager km,
            List<String> cachedProfiles,
            Theme theme,
            GlassStyle style
    ) {
        InspectorMetrics im = computeInspectorMetrics(availW, summary, cachedProfiles);
        CornerRadii r = CornerRadii.uniform(9.0f);
        boolean isMulti = summary.isMultiAction();

        GlassRenderer.drawRoundedRect(
                gui, x, y, availW, im.panelH(), r,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.74f),
                ColorMath.withAlphaF(isMulti ? theme.accentSecondary() : theme.accentPrimary(), 0.48f),
                1.0f
        );
        GlassRenderer.drawRoundedGradient(
                gui, x + 1.0f, y + 1.0f, Math.max(1.0f, availW - 2.0f), 26.0f,
                CornerRadii.topOnly(8.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.14f),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.08f)
        );

        // Header Bar
        float padX = 10.0f;
        float hy = y + 7.0f;
        float headerH = 20.0f;

        // [KEY BADGE]
        String keyLabel = summary.keyLabel();
        float keyBadgeW = Math.max(26.0f, CpucFonts.scaledWidth(CpucFonts.Face.MONO, keyLabel, 0.84f) + 14.0f);
        GlassRenderer.drawRoundedRect(
                gui, x + padX, hy, keyBadgeW, headerH, CornerRadii.uniform(5.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.24f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.90f), 1.0f
        );
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, keyLabel,
                x + padX + keyBadgeW * 0.5f, hy + 5.5f, 0.84f, theme.textPrimary(), false
        );

        // Right-side header controls: [HOLD/TOGGLE] [+ Add Action] [Clear] [×]
        float closeS = 20.0f;
        float closeX = x + availW - padX - closeS;
        boolean hasClear = summary.isBound();
        float clearW = hasClear ? 44.0f : 0.0f;
        float clearX = closeX - (hasClear ? clearW + 5.0f : 0.0f);
        float addW = availW < 390.0f ? 68.0f : 86.0f;
        float addX = (hasClear ? clearX : closeX) - addW - 5.0f;
        float modeW = 50.0f;
        float modeX = addX - modeW - 5.0f;

        // Action count text cleanly bounded before modeX
        int cpucCount = summary.totalCpucActionCount();
        String countText = cpucCount == 1 ? "1 ACTION BOUND" : (cpucCount + " ACTIONS BOUND");
        float countX = x + padX + keyBadgeW + 8.0f;
        float availTitleW = Math.max(30.0f, modeX - countX - 6.0f);
        String clippedCount = UiDraw.truncate(CpucFonts.Face.MONO, countText, availTitleW / 0.74f);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.MONO, clippedCount,
                countX, hy + 6.5f, 0.74f,
                cpucCount >= 2 ? COLOR_MULTI_CYAN : (cpucCount == 1 ? theme.textPrimary() : theme.textMuted())
        );

        // Optional vanilla overlap pill if room remains
        float countEndX = countX + CpucFonts.scaledWidth(CpucFonts.Face.MONO, clippedCount, 0.74f) + 8.0f;
        if (summary.hasVanillaOverlap() && modeX - countEndX >= 68.0f) {
            UiDraw.drawPillBadge(
                    gui, countEndX, hy + 2.5f, "! VANILLA", CpucFonts.Face.MONO,
                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.16f),
                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.70f),
                    UiDraw.COLOR_AMBER, 15.0f
            );
        }

        // HOLD / TOGGLE mode pill
        BindMode activeMode = resolveKeyBindMode(summary);
        boolean isHold = activeMode == BindMode.HOLD;
        boolean hoverMode = allowHover && UiDraw.isInside(mouseX, mouseY, modeX, hy, modeW, headerH);
        GlassRenderer.drawRoundedRect(
                gui, modeX, hy, modeW, headerH, CornerRadii.pill(headerH),
                ColorMath.withAlphaF(isHold ? theme.accentSecondary() : theme.glassBaseColor(), isHold ? 0.22f : 0.70f),
                ColorMath.withAlphaF(isHold || hoverMode ? theme.accentSecondary() : 0xFFFFFFFF, isHold || hoverMode ? 0.82f : 0.20f),
                0.9f
        );
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, isHold ? "HOLD" : "TOGGLE",
                modeX + modeW * 0.5f, hy + 6.0f, 0.76f,
                isHold ? theme.accentSecondary() : theme.textSecondary(), false
        );

        // [+ Add Action] glowing button
        boolean hoverAdd = allowHover && UiDraw.isInside(mouseX, mouseY, addX, hy, addW, headerH);
        String addLabel = pickerOpen ? "Done" : (availW < 390.0f ? "+ Add" : "+ Add Action");
        UiDraw.drawGlassButton(
                gui, addX, hy, addW, headerH, addLabel, null,
                hoverAdd, true, false, mouseX, mouseY, theme, style
        );

        // [Clear] button
        if (hasClear) {
            boolean hoverClear = allowHover && UiDraw.isInside(mouseX, mouseY, clearX, hy, clearW, headerH);
            UiDraw.drawGlassButton(
                    gui, clearX, hy, clearW, headerH, "Clear", null,
                    hoverClear, false, true, mouseX, mouseY, theme, style
            );
        }

        // [×] close button
        boolean hoverClose = allowHover && UiDraw.isInside(mouseX, mouseY, closeX, hy, closeS, closeS);
        GlassRenderer.drawRoundedRect(
                gui, closeX, hy, closeS, closeS, CornerRadii.uniform(5.0f),
                ColorMath.withAlphaF(theme.glassBaseColor(), hoverClose ? 0.85f : 0.60f),
                ColorMath.withAlphaF(hoverClose ? theme.accentPrimary() : 0xFFFFFFFF, hoverClose ? 0.80f : 0.16f),
                0.85f
        );
        GlassRenderer.drawProceduralIcon(
                gui, IconId.CLOSE, closeX + 5.0f, hy + 5.0f, closeS - 10.0f,
                hoverClose ? theme.textPrimary() : theme.textMuted()
        );

        // Bound actions list
        float curY = y + im.actionsTop();
        float rowW = availW - padX * 2.0f;
        float rowH = im.actionRowH();
        float rowGap = im.actionRowGap();

        if (!summary.isBound()) {
            GlassRenderer.drawRoundedRect(
                    gui, x + padX, curY, rowW, 24.0f, CornerRadii.uniform(6.0f),
                    ColorMath.withAlphaF(0xFF070B14, 0.56f),
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.08f), 0.75f
            );
            String emptyMsg = UiDraw.truncate(
                    CpucFonts.Face.UI,
                    "No CPUC actions bound to " + keyLabel + " — click [+ Add Action] to build a single or multi-action bind.",
                    (rowW - 16.0f) / 0.84f
            );
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI, emptyMsg, x + padX + 8.0f, curY + 8.0f, 0.84f, theme.textMuted());
            curY += 24.0f + rowGap;
        } else {
            // 1. Single CPUC Global & Module KeybindEntries
            for (KeybindManager.KeybindEntry entry : summary.cpucEntries()) {
                boolean rowHover = allowHover && UiDraw.isInside(mouseX, mouseY, x + padX, curY, rowW, rowH);
                String typeText = entry.global() ? "GLOBAL" : "TOGGLE";
                int typeCol = entry.global() ? theme.accentPrimary() : theme.accentPrimary();
                String modeTag = entry.setting().getBindMode() == BindMode.HOLD ? "HOLD" : "TOGGLE";
                drawInspectorActionRow(
                        gui, x + padX, curY, rowW, rowH,
                        typeText, typeCol,
                        entry.displayName(),
                        entry.global() ? "Global Control" : entry.category(),
                        modeTag, entry.setting().getBindMode() == BindMode.HOLD,
                        rowHover, mouseX, mouseY, allowHover, theme
                );
                curY += rowH + rowGap;
            }

            // 2. Multi-Action Binding Steps
            for (MultiActionBinding multi : summary.multiBindings()) {
                List<ActionStep> steps = multi.getSteps();
                for (int si = 0; si < steps.size(); si++) {
                    ActionStep step = steps.get(si);
                    boolean rowHover = allowHover && UiDraw.isInside(mouseX, mouseY, x + padX, curY, rowW, rowH);
                    int typeCol = actionTypeColor(step.type(), theme);
                    drawInspectorActionRow(
                            gui, x + padX, curY, rowW, rowH,
                            actionTypeBadge(step.type()), typeCol,
                            step.displayLabel(),
                            step.type().displayName(),
                            null, false,
                            rowHover, mouseX, mouseY, allowHover, theme
                    );
                    curY += rowH + rowGap;
                }
            }
        }

        // Vanilla bindings rows (each with its own [×] unbind button!)
        if (!summary.vanillaBindings().isEmpty()) {
            boolean overlap = summary.hasVanillaOverlap();
            int vCol = overlap ? UiDraw.COLOR_AMBER : COLOR_VANILLA_SLATE;
            for (KeybindManager.VanillaKeyInfo v : summary.vanillaBindings()) {
                boolean rowHover = allowHover && UiDraw.isInside(mouseX, mouseY, x + padX, curY, rowW, rowH);
                drawInspectorActionRow(
                        gui, x + padX, curY, rowW, rowH,
                        "VANILLA", vCol,
                        KeybindManager.friendlyVanillaName(v.displayName()),
                        overlap ? "Overlaps CPUC" : "Minecraft Control",
                        null, false,
                        rowHover, mouseX, mouseY, allowHover, theme
                );
                curY += rowH + rowGap;
            }
        }

        // 3. Inline Action Picker
        if (pickerOpen) {
            renderActionPicker(
                    gui, x + padX, y + im.pickerTop(), rowW, im,
                    mouseX, mouseY, allowHover, elapsed,
                    summary, cachedProfiles, theme
            );
        }

        return im.panelH();
    }

    private void drawInspectorActionRow(
            GuiGraphicsExtractor gui,
            float rx, float ry, float rw, float rh,
            String typeLabel, int typeCol,
            String name, String subtitle,
            String clickableModeTag, boolean isHold,
            boolean hovered,
            int mouseX, int mouseY, boolean allowHover,
            Theme theme
    ) {
        CornerRadii r = CornerRadii.uniform(6.0f);
        GlassRenderer.drawRoundedRect(
                gui, rx, ry, rw, rh, r,
                ColorMath.withAlphaF(0xFF080C17, hovered ? 0.88f : 0.72f),
                ColorMath.withAlphaF(hovered ? typeCol : 0xFFFFFFFF, hovered ? 0.45f : 0.10f),
                0.85f
        );

        // Type pill
        float pillScale = 0.68f;
        float pillW = Math.max(42.0f, CpucFonts.scaledWidth(CpucFonts.Face.MONO, typeLabel, pillScale) + 10.0f);
        float pillH = 14.0f;
        float pillX = rx + 6.0f;
        float pillY = ry + (rh - pillH) * 0.5f;
        GlassRenderer.drawRoundedRect(
                gui, pillX, pillY, pillW, pillH, CornerRadii.pill(pillH),
                ColorMath.withAlphaF(typeCol, 0.18f),
                ColorMath.withAlphaF(typeCol, 0.68f), 0.75f
        );
        CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, typeLabel,
                pillX + pillW * 0.5f, pillY + 3.8f, pillScale, typeCol, false
        );

        // Right-side [×] remove button (+ optional per-entry HOLD/TOGGLE mini-chip)
        float remS = 16.0f;
        float remX = rx + rw - remS - 5.0f;
        float remY = ry + (rh - remS) * 0.5f;
        boolean hoverRem = allowHover && UiDraw.isInside(mouseX, mouseY, remX, remY, remS, remS);
        GlassRenderer.drawRoundedRect(
                gui, remX, remY, remS, remS, CornerRadii.uniform(4.5f),
                ColorMath.withAlphaF(hoverRem ? UiDraw.COLOR_CRIMSON : theme.glassBaseColor(), hoverRem ? 0.28f : 0.65f),
                ColorMath.withAlphaF(hoverRem ? UiDraw.COLOR_CRIMSON : 0xFFFFFFFF, hoverRem ? 0.85f : 0.14f),
                0.8f
        );
        GlassRenderer.drawProceduralIcon(
                gui, IconId.CLOSE, remX + 4.0f, remY + 4.0f, remS - 8.0f,
                hoverRem ? UiDraw.COLOR_CRIMSON : theme.textMuted()
        );

        float rightLimit = remX - 6.0f;
        if (clickableModeTag != null) {
            float mW = 42.0f;
            float mX = remX - mW - 5.0f;
            boolean hoverM = allowHover && UiDraw.isInside(mouseX, mouseY, mX, remY, mW, remS);
            GlassRenderer.drawRoundedRect(
                    gui, mX, remY, mW, remS, CornerRadii.pill(remS),
                    ColorMath.withAlphaF(isHold ? theme.accentSecondary() : theme.glassBaseColor(), isHold ? 0.20f : 0.60f),
                    ColorMath.withAlphaF(isHold || hoverM ? theme.accentSecondary() : 0xFFFFFFFF, isHold || hoverM ? 0.72f : 0.16f),
                    0.75f
            );
            CpucFonts.drawCentered(
                    gui, CpucFonts.Face.MONO, clickableModeTag,
                    mX + mW * 0.5f, remY + 4.6f, 0.68f,
                    isHold ? theme.accentSecondary() : theme.textSecondary(), false
            );
            rightLimit = mX - 6.0f;
        }

        // Action label + muted subtitle
        float nameX = pillX + pillW + 8.0f;
        float availNameW = Math.max(24.0f, rightLimit - nameX);
        String clippedName = UiDraw.truncate(CpucFonts.Face.UI_BOLD, name, availNameW / 0.88f);
        CpucFonts.drawScaled(gui, CpucFonts.Face.UI_BOLD, clippedName, nameX, ry + 7.5f, 0.88f, theme.textPrimary());

        float nameW = CpucFonts.scaledWidth(CpucFonts.Face.UI_BOLD, clippedName, 0.88f);
        float subX = nameX + nameW + 7.0f;
        if (subtitle != null && !subtitle.isBlank() && rightLimit - subX > 44.0f) {
            String clippedSub = UiDraw.truncate(CpucFonts.Face.MONO, subtitle.toUpperCase(Locale.ROOT), (rightLimit - subX) / 0.66f);
            CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, clippedSub, subX, ry + 8.8f, 0.66f, theme.textMuted());
        }
    }

    private void renderActionPicker(
            GuiGraphicsExtractor gui,
            float px, float py, float pw,
            InspectorMetrics im,
            int mouseX, int mouseY,
            boolean allowHover,
            float elapsed,
            KeybindManager.KeySummary summary,
            List<String> cachedProfiles,
            Theme theme
    ) {
        // Hairline divider
        GlassRenderer.drawRoundedRect(
                gui, px, py, pw, 1.0f, 0.5f,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.25f)
        );

        float curY = py + 7.0f;
        CpucFonts.drawKicker(gui, "ADD ACTION TO " + summary.keyLabel(), px, curY, theme.accentSecondary(), 0.66f);
        curY += 12.0f;

        // Action Type Selector Pills
        int pillCols = im.typePillCols();
        float pillGap = 5.0f;
        float pillW = (pw - pillGap * (pillCols - 1)) / pillCols;
        float pillH = im.typePillH();
        for (int i = 0; i < TYPE_OPTIONS.size(); i++) {
            TypeOption opt = TYPE_OPTIONS.get(i);
            int col = i % pillCols;
            int row = i / pillCols;
            float bx = px + col * (pillW + pillGap);
            float by = curY + row * (pillH + pillGap);
            boolean active = selectedActionType == opt.type();
            boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, bx, by, pillW, pillH);
            int typeCol = actionTypeColor(opt.type(), theme);

            GlassRenderer.drawRoundedRect(
                    gui, bx, by, pillW, pillH, CornerRadii.pill(pillH),
                    active
                            ? ColorMath.withAlphaF(typeCol, 0.26f)
                            : ColorMath.withAlphaF(0xFF090E1A, hovered ? 0.90f : 0.72f),
                    active
                            ? ColorMath.withAlphaF(typeCol, 0.92f)
                            : ColorMath.withAlphaF(hovered ? typeCol : 0xFFFFFFFF, hovered ? 0.58f : 0.14f),
                    active ? 1.05f : 0.8f
            );
            String label = UiDraw.truncate(CpucFonts.Face.MONO, opt.pillLabel(), (pillW - 8.0f) / 0.72f);
            CpucFonts.drawCentered(
                    gui, CpucFonts.Face.MONO, label,
                    bx + pillW * 0.5f, by + 5.2f, 0.72f,
                    active ? theme.textPrimary() : (hovered ? theme.textPrimary() : theme.textSecondary()), false
            );
        }

        curY += im.typeRows() * pillH + (im.typeRows() - 1) * pillGap + 7.0f;

        // Compact Picker Search Box
        float searchH = im.pickerSearchH();
        boolean hoverSearch = allowHover && UiDraw.isInside(mouseX, mouseY, px, curY, pw, searchH);
        GlassRenderer.drawRoundedRect(
                gui, px, curY, pw, searchH, CornerRadii.pill(searchH),
                ColorMath.withAlphaF(0xFF070B14, pickerSearchFocused ? 0.92f : 0.78f),
                pickerSearchFocused
                        ? ColorMath.withAlphaF(theme.accentPrimary(), 0.90f)
                        : ColorMath.withAlphaF(0xFFFFFFFF, hoverSearch ? 0.30f : 0.15f),
                pickerSearchFocused ? 1.05f : 0.85f
        );
        GlassRenderer.drawProceduralIcon(
                gui, IconId.SEARCH, px + 7.5f, curY + (searchH - 9.5f) * 0.5f, 9.5f,
                pickerSearchFocused ? theme.accentPrimary() : theme.textMuted()
        );
        TypeOption currentOpt = currentTypeOption();
        boolean hasQ = !pickerSearch.isEmpty();
        String shown = hasQ ? pickerSearch : currentOpt.searchPlaceholder();
        String clippedQ = UiDraw.truncate(CpucFonts.Face.UI, shown, (pw - (hasQ ? 38.0f : 26.0f)) / 0.86f);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.UI, clippedQ,
                px + 20.5f, curY + 6.2f, 0.86f,
                hasQ ? theme.textPrimary() : theme.textMuted()
        );
        if (pickerSearchFocused && ((int) (elapsed * 2.4f) % 2 == 0)) {
            float caretX = px + 20.5f + (hasQ ? CpucFonts.scaledWidth(CpucFonts.Face.UI, clippedQ, 0.86f) : 0.0f);
            GlassRenderer.drawRoundedRect(gui, caretX + 1.0f, curY + 4.5f, 1.1f, searchH - 9.0f, 0.5f, theme.accentPrimary());
        }
        if (hasQ) {
            GlassRenderer.drawProceduralIcon(gui, IconId.CLOSE, px + pw - 15.5f, curY + (searchH - 8.5f) * 0.5f, 8.5f, theme.textSecondary());
        }

        curY += searchH + 6.0f;

        // Scrollable Target List
        List<PickerTarget> targets = getFilteredTargets(cachedProfiles);
        float listH = im.pickerListH();
        pickerListX = px;
        pickerListY = curY;
        pickerListW = pw;
        pickerListH = listH;
        pickerListVisible = true;

        int cols = pw >= 310.0f ? 2 : 1;
        float tGap = 5.0f;
        float itemH = 22.0f;
        int rows = Math.max(1, (targets.size() + cols - 1) / cols);
        float contentH = targets.isEmpty() ? 24.0f : (rows * itemH + (rows - 1) * tGap + 4.0f);
        pickerMaxScroll = Math.max(0.0f, contentH - listH);
        pickerScroll = ColorMath.clamp(pickerScroll, 0.0f, pickerMaxScroll);

        // Recessed container for target list
        GlassRenderer.drawRoundedRect(
                gui, px, curY, pw, listH, CornerRadii.uniform(6.0f),
                ColorMath.withAlphaF(0xFF060A12, 0.72f),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.10f), 0.8f
        );

        int scX0 = Math.round(px + 2.0f);
        int scY0 = Math.round(curY + 2.0f);
        int scX1 = Math.round(px + pw - 2.0f);
        int scY1 = Math.round(curY + listH - 2.0f);
        gui.enableScissor(scX0, scY0, scX1, scY1);

        boolean allowTargetHover = allowHover && UiDraw.isInside(mouseX, mouseY, px, curY, pw, listH);
        float innerListW = pw - (pickerMaxScroll > 1.0f ? 14.0f : 8.0f);
        float itemW = cols == 1 ? innerListW : (innerListW - tGap) * 0.5f;
        int typeCol = actionTypeColor(selectedActionType, theme);

        if (targets.isEmpty()) {
            CpucFonts.drawCentered(
                    gui, CpucFonts.Face.UI, "No matching targets",
                    px + pw * 0.5f, curY + listH * 0.5f - 4.0f, 0.84f, theme.textMuted(), false
            );
        } else {
            for (int i = 0; i < targets.size(); i++) {
                PickerTarget target = targets.get(i);
                int col = i % cols;
                int row = i / cols;
                float ix = px + 4.0f + col * (itemW + tGap);
                float iy = curY + 4.0f + row * (itemH + tGap) - pickerScroll;

                if (iy + itemH < curY || iy > curY + listH) {
                    continue;
                }

                boolean alreadyAdded = selectedActionType == null
                        ? hasMatchingVanilla(summary, target.id())
                        : hasMatchingStep(summary, selectedActionType, target.id());
                boolean hovered = allowTargetHover && UiDraw.isInside(mouseX, mouseY, ix, iy, itemW, itemH);
                CornerRadii ir = CornerRadii.uniform(5.0f);

                GlassRenderer.drawRoundedRect(
                        gui, ix, iy, itemW, itemH, ir,
                        alreadyAdded
                                ? ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.14f)
                                : ColorMath.withAlphaF(theme.glassBaseColor(), hovered ? 0.88f : 0.62f),
                        alreadyAdded
                                ? ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.62f)
                                : ColorMath.withAlphaF(hovered ? typeCol : 0xFFFFFFFF, hovered ? 0.82f : 0.12f),
                        hovered || alreadyAdded ? 0.95f : 0.75f
                );
                if (hovered && !alreadyAdded) {
                    GlassRenderer.drawSpotlightBorder(gui, ix, iy, itemW, itemH, ir, mouseX, mouseY, typeCol, 0.78f);
                }

                float textLeft = ix + 7.0f;
                if (target.swatchPrimary() != 0) {
                    GlassRenderer.drawCircle(gui, ix + 10.0f, iy + itemH * 0.5f, 3.2f, target.swatchPrimary(), 0x88FFFFFF, 0.6f);
                    if (target.swatchSecondary() != 0) {
                        GlassRenderer.drawCircle(gui, ix + 14.5f, iy + itemH * 0.5f, 2.5f, target.swatchSecondary(), 0, 0.0f);
                        textLeft = ix + 21.0f;
                    } else {
                        textLeft = ix + 17.0f;
                    }
                }

                String rightTag = alreadyAdded ? "BOUND" : (selectedActionType == null ? "BIND" : "+ ADD");
                int rightTagCol = alreadyAdded ? UiDraw.COLOR_EMERALD : (hovered ? typeCol : theme.textMuted());
                float rightTagW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, rightTag, 0.64f);
                CpucFonts.drawScaled(
                        gui, CpucFonts.Face.MONO, rightTag,
                        ix + itemW - rightTagW - 6.0f, iy + 7.6f, 0.64f, rightTagCol
                );

                float availTextW = Math.max(20.0f, (ix + itemW - rightTagW - 12.0f) - textLeft);
                String name = UiDraw.truncate(CpucFonts.Face.UI_BOLD, target.label(), availTextW / 0.82f);
                CpucFonts.drawScaled(
                        gui, CpucFonts.Face.UI_BOLD, name,
                        textLeft, iy + 6.6f, 0.82f,
                        alreadyAdded ? UiDraw.COLOR_EMERALD : (hovered ? theme.textPrimary() : theme.textSecondary())
                );
            }
        }

        gui.disableScissor();

        // Thin scrollbar for picker target list
        if (pickerMaxScroll > 1.0f) {
            float barX = px + pw - 5.0f;
            float trackH = listH - 8.0f;
            float barH = Math.max(18.0f, (listH / (listH + pickerMaxScroll)) * trackH);
            float barY = curY + 4.0f + (pickerScroll / pickerMaxScroll) * (trackH - barH);
            GlassRenderer.drawRoundedRect(
                    gui, barX, barY, 2.2f, barH, 1.1f,
                    ColorMath.withAlphaF(typeCol, 0.68f)
            );
        }
    }

    // -------------------------------------------------------------------------
    // Input Handling
    // -------------------------------------------------------------------------

    public boolean mouseClicked(
            double mx, double my, int button,
            float x, float y, float availW,
            KeybindManager km,
            Collection<KeybindManager.VanillaKeyInfo> vanillaKeys,
            List<String> cachedProfiles,
            Callbacks callbacks
    ) {
        if (button != 0) {
            return false;
        }
        CpucClient client = CpucClient.getInstance();
        BoardMetrics bm = computeBoardMetrics(availW);

        // 1. Check click on Visual Keyboard keycaps
        if (UiDraw.isInside(mx, my, x, y, availW, bm.boardH())) {
            pickerSearchFocused = false;
            float ansiLeft = x + bm.padX();
            float mouseLeft = x + bm.padX() + bm.ansiW() + bm.mouseGap();
            float halfGap = bm.keyGap() * 0.5f;

            for (KeyDef def : KEY_LAYOUT) {
                float kx = def.mouse() ? mouseLeft : (ansiLeft + def.uStart() * bm.unitPx() + halfGap);
                float ky = y + bm.rowYOffset(def.row());
                float kw = def.mouse() ? bm.mouseStripW() : (def.uWidth() * bm.unitPx() - bm.keyGap());
                if (UiDraw.isInside(mx, my, kx, ky, kw, bm.keyH())) {
                    if (selectedKeyCode == def.keyCode()) {
                        clearSelection();
                        client.playTactileClick(0.98f);
                    } else {
                        selectKey(def.keyCode());
                        client.playTactileClick(1.22f);
                    }
                    return true;
                }
            }
            return true;
        }

        // 2. Check click inside Selected Key Multi-Action Inspector Panel
        if (selectedKeyCode == KeybindSetting.UNBOUND) {
            return false;
        }

        KeybindManager.KeySummary summary = km.getKeySummary(selectedKeyCode, vanillaKeys);
        InspectorMetrics im = computeInspectorMetrics(availW, summary, cachedProfiles);
        float inspY = y + bm.boardH() + 8.0f;
        if (!UiDraw.isInside(mx, my, x, inspY, availW, im.panelH())) {
            pickerSearchFocused = false;
            return false;
        }

        pickerSearchFocused = false;
        float padX = 10.0f;
        float hy = inspY + 7.0f;
        float headerH = 20.0f;
        float closeS = 20.0f;
        float closeX = x + availW - padX - closeS;
        boolean hasClear = summary.isBound();
        float clearW = hasClear ? 44.0f : 0.0f;
        float clearX = closeX - (hasClear ? clearW + 5.0f : 0.0f);
        float addW = availW < 390.0f ? 68.0f : 86.0f;
        float addX = (hasClear ? clearX : closeX) - addW - 5.0f;
        float modeW = 50.0f;
        float modeX = addX - modeW - 5.0f;

        // Header: [×] Close
        if (UiDraw.isInside(mx, my, closeX, hy, closeS, closeS)) {
            clearSelection();
            client.playTactileClick(0.96f);
            return true;
        }
        // Header: [Clear]
        if (hasClear && UiDraw.isInside(mx, my, clearX, hy, clearW, headerH)) {
            for (KeybindManager.KeybindEntry entry : summary.cpucEntries()) {
                entry.setting().unbind();
            }
            for (MultiActionBinding multi : summary.multiBindings()) {
                km.removeMultiBinding(multi.getId());
            }
            client.saveActiveProfileQuietly();
            client.playTactileClick(0.92f);
            if (callbacks != null) {
                callbacks.onKeybindsMutated();
                callbacks.onToast("Cleared all CPUC actions on " + summary.keyLabel(), false);
            }
            return true;
        }
        // Header: [+ Add Action]
        if (UiDraw.isInside(mx, my, addX, hy, addW, headerH)) {
            pickerOpen = !pickerOpen;
            if (pickerOpen) {
                pickerScroll = 0.0f;
                pickerSearch = "";
            }
            client.playTactileClick(pickerOpen ? 1.24f : 1.02f);
            return true;
        }
        // Header: [HOLD / TOGGLE]
        if (UiDraw.isInside(mx, my, modeX, hy, modeW, headerH)) {
            BindMode next = resolveKeyBindMode(summary) == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD;
            pendingBindMode = next;
            if (!summary.multiBindings().isEmpty()) {
                for (MultiActionBinding multi : summary.multiBindings()) {
                    multi.setBindMode(next);
                }
            } else if (summary.cpucEntries().size() == 1) {
                summary.cpucEntries().get(0).setting().setBindMode(next);
            }
            client.saveActiveProfileQuietly();
            client.playTactileClick(1.18f);
            if (callbacks != null) {
                callbacks.onKeybindsMutated();
                callbacks.onToast(summary.keyLabel() + " mode set to " + next.name(), false);
            }
            return true;
        }

        // Bound actions list clicks (per-row mode chip or [×] remove/unbind)
        float curY = inspY + im.actionsTop();
        float rowW = availW - padX * 2.0f;
        float rowH = im.actionRowH();
        float rowGap = im.actionRowGap();
        float remS = 16.0f;
        float remX = x + padX + rowW - remS - 5.0f;

        if (summary.isBound()) {
            for (KeybindManager.KeybindEntry entry : summary.cpucEntries()) {
                float remY = curY + (rowH - remS) * 0.5f;
                float mW = 42.0f;
                float mX = remX - mW - 5.0f;
                if (UiDraw.isInside(mx, my, remX - 2.0f, remY - 2.0f, remS + 4.0f, remS + 4.0f)) {
                    entry.setting().unbind();
                    client.saveActiveProfileQuietly();
                    client.playTactileClick(0.95f);
                    if (callbacks != null) {
                        callbacks.onKeybindsMutated();
                        callbacks.onToast("Unbound " + entry.displayName() + " from " + summary.keyLabel(), false);
                    }
                    return true;
                }
                if (UiDraw.isInside(mx, my, mX, remY, mW, remS)) {
                    BindMode next = entry.setting().getBindMode() == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD;
                    entry.setting().setBindMode(next);
                    client.saveActiveProfileQuietly();
                    client.playTactileClick(1.18f);
                    if (callbacks != null) {
                        callbacks.onKeybindsMutated();
                    }
                    return true;
                }
                curY += rowH + rowGap;
            }

            for (MultiActionBinding multi : summary.multiBindings()) {
                List<ActionStep> steps = multi.getSteps();
                for (int si = 0; si < steps.size(); si++) {
                    ActionStep step = steps.get(si);
                    float remY = curY + (rowH - remS) * 0.5f;
                    if (UiDraw.isInside(mx, my, remX - 2.0f, remY - 2.0f, remS + 4.0f, remS + 4.0f)) {
                        km.removeStepFromBinding(multi.getId(), si);
                        client.saveActiveProfileQuietly();
                        client.playTactileClick(0.95f);
                        if (callbacks != null) {
                            callbacks.onKeybindsMutated();
                            callbacks.onToast("Removed " + step.displayLabel() + " from " + summary.keyLabel(), false);
                        }
                        return true;
                    }
                    curY += rowH + rowGap;
                }
            }
        } else {
            curY += 24.0f + rowGap;
        }

        // Vanilla binding rows: click [×] to unbind a vanilla key directly
        if (!summary.vanillaBindings().isEmpty()) {
            Minecraft mc = Minecraft.getInstance();
            for (KeybindManager.VanillaKeyInfo v : summary.vanillaBindings()) {
                float remY = curY + (rowH - remS) * 0.5f;
                if (UiDraw.isInside(mx, my, remX - 2.0f, remY - 2.0f, remS + 4.0f, remS + 4.0f)) {
                    if (mc != null && KeybindManager.rebindVanillaKey(mc.options, v.id(), KeybindSetting.UNBOUND)) {
                        client.playTactileClick(0.95f);
                        if (callbacks != null) {
                            callbacks.onKeybindsMutated();
                            callbacks.onToast("Unbound vanilla " + KeybindManager.friendlyVanillaName(v.displayName()), false);
                        }
                    }
                    return true;
                }
                curY += rowH + rowGap;
            }
        }

        // Inline Action Picker clicks
        if (pickerOpen) {
            float px = x + padX;
            float pw = rowW;
            float pCurY = inspY + im.pickerTop() + 7.0f + 12.0f;

            // Type selector pills
            int pillCols = im.typePillCols();
            float pillGap = 5.0f;
            float pillW = (pw - pillGap * (pillCols - 1)) / pillCols;
            float pillH = im.typePillH();
            for (int i = 0; i < TYPE_OPTIONS.size(); i++) {
                int col = i % pillCols;
                int row = i / pillCols;
                float bx = px + col * (pillW + pillGap);
                float by = pCurY + row * (pillH + pillGap);
                if (UiDraw.isInside(mx, my, bx, by, pillW, pillH)) {
                    selectedActionType = TYPE_OPTIONS.get(i).type();
                    pickerScroll = 0.0f;
                    pickerSearch = "";
                    client.playTactileClick(1.18f);
                    return true;
                }
            }

            pCurY += im.typeRows() * pillH + (im.typeRows() - 1) * pillGap + 7.0f;

            // Picker search bar
            float searchH = im.pickerSearchH();
            if (UiDraw.isInside(mx, my, px, pCurY, pw, searchH)) {
                if (!pickerSearch.isEmpty() && mx >= px + pw - 22.0f) {
                    pickerSearch = "";
                    pickerScroll = 0.0f;
                } else {
                    pickerSearchFocused = true;
                }
                client.playTactileClick(1.15f);
                return true;
            }

            pCurY += searchH + 6.0f;

            // Scrollable target list
            float listH = im.pickerListH();
            if (UiDraw.isInside(mx, my, px, pCurY, pw, listH)) {
                List<PickerTarget> targets = getFilteredTargets(cachedProfiles);
                int cols = pw >= 310.0f ? 2 : 1;
                float tGap = 5.0f;
                float itemH = 22.0f;
                float innerListW = pw - (pickerMaxScroll > 1.0f ? 14.0f : 8.0f);
                float itemW = cols == 1 ? innerListW : (innerListW - tGap) * 0.5f;

                for (int i = 0; i < targets.size(); i++) {
                    PickerTarget target = targets.get(i);
                    int col = i % cols;
                    int row = i / cols;
                    float ix = px + 4.0f + col * (itemW + tGap);
                    float iy = pCurY + 4.0f + row * (itemH + tGap) - pickerScroll;
                    if (UiDraw.isInside(mx, my, ix, iy, itemW, itemH)) {
                        if (selectedActionType == null) {
                            // Direct Vanilla Minecraft KeyMapping rebind (e.g. X -> Hotbar Slot 9)!
                            Minecraft mc = Minecraft.getInstance();
                            if (mc != null && KeybindManager.rebindVanillaKey(mc.options, target.id(), selectedKeyCode)) {
                                client.playTactileClick(1.28f);
                                if (callbacks != null) {
                                    callbacks.onKeybindsMutated();
                                    callbacks.onToast("Bound " + summary.keyLabel() + " → " + target.label() + "!", false);
                                }
                            } else if (callbacks != null) {
                                callbacks.onToast("Unable to rebind vanilla control right now", true);
                            }
                            return true;
                        }
                        if (hasMatchingStep(summary, selectedActionType, target.id())) {
                            client.playTactileClick(0.95f);
                            if (callbacks != null) {
                                callbacks.onToast(target.label() + " is already on " + summary.keyLabel(), false);
                            }
                            return true;
                        }
                        BindMode mode = resolveKeyBindMode(summary);
                        ActionStep step = new ActionStep(selectedActionType, target.id(), target.label());
                        km.addStepToKey(selectedKeyCode, mode, step);
                        client.saveActiveProfileQuietly();
                        client.playTactileClick(1.28f);
                        if (callbacks != null) {
                            callbacks.onKeybindsMutated();
                            callbacks.onToast("Added " + shortActionSummary(selectedActionType, target.label()) + " to " + summary.keyLabel() + "!", false);
                        }
                        return true;
                    }
                }
                return true;
            }
        }

        return true;
    }

    public boolean mouseScrolled(double mx, double my, double scrollY) {
        if (isPickerOpen() && pickerListVisible && pickerMaxScroll > 0.5f
                && UiDraw.isInside(mx, my, pickerListX, pickerListY, pickerListW, pickerListH)) {
            pickerScroll = ColorMath.clamp(pickerScroll - (float) scrollY * 22.0f, 0.0f, pickerMaxScroll);
            return true;
        }
        return false;
    }

    public boolean keyPressed(KeyEvent event) {
        if (!isPickerSearchFocused()) {
            return false;
        }
        int key = event.key();
        if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            pickerSearchFocused = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (!pickerSearch.isEmpty()) {
                pickerSearch = pickerSearch.substring(0, pickerSearch.length() - 1);
                pickerScroll = 0.0f;
            }
            return true;
        }
        if (event.isPaste()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.keyboardHandler != null) {
                String clip = mc.keyboardHandler.getClipboard();
                if (clip != null && !clip.isEmpty()) {
                    pickerSearch = (pickerSearch + clip).substring(0, Math.min(36, pickerSearch.length() + clip.length()));
                    pickerScroll = 0.0f;
                }
            }
            return true;
        }
        return true;
    }

    public boolean charTyped(CharacterEvent event) {
        if (!isPickerSearchFocused()) {
            return false;
        }
        if (event.isAllowedChatCharacter() && pickerSearch.length() < 36) {
            pickerSearch += event.codepointAsString();
            pickerScroll = 0.0f;
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Geometry & Target Helpers
    // -------------------------------------------------------------------------

    private record BoardMetrics(
            float padX,
            float mouseGap,
            float mouseStripW,
            float ansiW,
            float unitPx,
            float keyGap,
            float keyH,
            float rowGap,
            float fnExtraGap,
            float keysTop,
            float rowsTotalH,
            float boardH
    ) {
        float rowYOffset(int row) {
            return keysTop + row * (keyH + rowGap) + (row > 0 ? fnExtraGap : 0.0f);
        }
    }

    private static BoardMetrics computeBoardMetrics(float availW) {
        float padX = 8.0f;
        float mouseGap = 7.0f;
        float mouseStripW = Math.max(36.0f, Math.min(48.0f, availW * 0.085f));
        float ansiW = Math.max(180.0f, availW - padX * 2.0f - mouseGap - mouseStripW);
        float unitPx = ansiW / 15.0f;
        float keyGap = unitPx < 22.0f ? 1.8f : 2.5f;
        float keyH = Math.max(14.5f, Math.min(19.5f, unitPx * 0.54f));
        float rowGap = keyGap;
        float fnExtraGap = 2.5f;
        float keysTop = 19.0f;
        float rowsTotalH = 6.0f * keyH + 5.0f * rowGap + fnExtraGap;
        float boardH = keysTop + rowsTotalH + 8.0f;
        return new BoardMetrics(padX, mouseGap, mouseStripW, ansiW, unitPx, keyGap, keyH, rowGap, fnExtraGap, keysTop, rowsTotalH, boardH);
    }

    private record InspectorMetrics(
            float actionsTop,
            float actionRowH,
            float actionRowGap,
            float pickerTop,
            int typePillCols,
            int typeRows,
            float typePillH,
            float pickerSearchH,
            float pickerListH,
            float panelH
    ) {
    }

    private InspectorMetrics computeInspectorMetrics(
            float availW,
            KeybindManager.KeySummary summary,
            List<String> cachedProfiles
    ) {
        float actionsTop = 33.0f;
        float actionRowH = 24.0f;
        float actionRowGap = 4.0f;

        float cur = actionsTop;
        int cpucCount = summary.totalCpucActionCount();
        if (cpucCount == 0) {
            cur += 24.0f + actionRowGap;
        } else {
            cur += cpucCount * (actionRowH + actionRowGap);
        }
        if (!summary.vanillaBindings().isEmpty()) {
            cur += summary.vanillaBindings().size() * (actionRowH + actionRowGap);
        }

        float pickerTop = cur + 2.0f;
        int typePillCols = availW >= 420.0f ? 7 : 4;
        int typeRows = (TYPE_OPTIONS.size() + typePillCols - 1) / typePillCols;
        float typePillH = 18.0f;
        float pickerSearchH = 21.0f;
        float pickerListH = 0.0f;
        float panelH = cur + 6.0f;

        if (pickerOpen) {
            List<PickerTarget> targets = getFilteredTargets(cachedProfiles);
            int cols = (availW - 20.0f) >= 310.0f ? 2 : 1;
            int targetRows = Math.max(1, (targets.size() + cols - 1) / cols);
            float naturalH = targets.isEmpty() ? 28.0f : (targetRows * 22.0f + (targetRows - 1) * 5.0f + 8.0f);
            pickerListH = Math.min(112.0f, Math.max(36.0f, naturalH));

            float pH = 7.0f + 12.0f
                    + typeRows * typePillH + (typeRows - 1) * 5.0f + 7.0f
                    + pickerSearchH + 6.0f
                    + pickerListH + 8.0f;
            panelH = pickerTop + pH;
        }

        return new InspectorMetrics(actionsTop, actionRowH, actionRowGap, pickerTop, typePillCols, typeRows, typePillH, pickerSearchH, pickerListH, panelH);
    }

    private BindMode resolveKeyBindMode(KeybindManager.KeySummary summary) {
        if (summary != null) {
            if (!summary.multiBindings().isEmpty()) {
                return summary.multiBindings().get(0).getBindMode();
            }
            if (summary.cpucEntries().size() == 1) {
                return summary.cpucEntries().get(0).setting().getBindMode();
            }
        }
        return pendingBindMode;
    }

    private TypeOption currentTypeOption() {
        for (TypeOption opt : TYPE_OPTIONS) {
            if (opt.type() == selectedActionType) {
                return opt;
            }
        }
        return TYPE_OPTIONS.get(0);
    }

    private List<PickerTarget> getFilteredTargets(List<String> cachedProfiles) {
        List<PickerTarget> raw = new ArrayList<>();
        CpucClient client = CpucClient.getInstance();

        if (selectedActionType == null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.options != null && mc.options.keyMappings != null) {
                List<PickerTarget> priority = new ArrayList<>();
                List<PickerTarget> others = new ArrayList<>();
                for (net.minecraft.client.KeyMapping mapping : mc.options.keyMappings) {
                    if (mapping == null) {
                        continue;
                    }
                    String id = mapping.getName();
                    String friendly = KeybindManager.friendlyVanillaName(id);
                    PickerTarget pt = new PickerTarget(id, friendly, "Vanilla", 0, 0);
                    if (id.startsWith("key.hotbar.") || "key.swapOffhand".equals(id)
                            || "key.sprint".equals(id) || "key.sneak".equals(id)
                            || "key.attack".equals(id) || "key.use".equals(id)
                            || "key.drop".equals(id) || "key.inventory".equals(id)) {
                        priority.add(pt);
                    } else {
                        others.add(pt);
                    }
                }
                raw.addAll(priority);
                raw.addAll(others);
            }
        } else switch (selectedActionType) {
            case TOGGLE_MODULE, ENABLE_MODULE, DISABLE_MODULE -> {
                if (client != null) {
                    for (Module m : client.moduleManager().getAll()) {
                        raw.add(new PickerTarget(m.getId(), m.getName(), m.getCategory().displayName(), 0, 0));
                    }
                }
            }
            case SWITCH_THEME -> {
                for (Theme preset : ThemePresets.all()) {
                    raw.add(new PickerTarget(preset.id(), preset.name(), "Theme Preset", preset.accentPrimary(), preset.accentSecondary()));
                }
            }
            case SWITCH_PROFILE -> {
                String active = client != null ? client.profileManager().getActiveProfileName() : "";
                List<String> profiles = (cachedProfiles != null && !cachedProfiles.isEmpty())
                        ? cachedProfiles
                        : (active.isEmpty() ? List.of("Default") : List.of(active));
                for (String p : profiles) {
                    raw.add(new PickerTarget(p, p, p.equalsIgnoreCase(active) ? "Active" : "Profile", 0, 0));
                }
            }
            case START_DRILL -> raw.addAll(DRILL_TARGETS);
            case TRIGGER_GLOBAL -> {
                if (client != null) {
                    for (KeybindManager.KeybindEntry g : client.keybindManager().getGlobalEntries()) {
                        raw.add(new PickerTarget(g.id(), g.displayName(), "Global", 0, 0));
                    }
                }
            }
        }

        String needle = pickerSearch.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return raw;
        }
        List<PickerTarget> filtered = new ArrayList<>();
        for (PickerTarget t : raw) {
            if (t.label().toLowerCase(Locale.ROOT).contains(needle)
                    || t.subtitle().toLowerCase(Locale.ROOT).contains(needle)
                    || t.id().toLowerCase(Locale.ROOT).contains(needle)) {
                filtered.add(t);
            }
        }
        return filtered;
    }

    private static boolean hasMatchingVanilla(KeybindManager.KeySummary summary, String mappingName) {
        if (summary == null || mappingName == null) {
            return false;
        }
        for (KeybindManager.VanillaKeyInfo v : summary.vanillaBindings()) {
            if (mappingName.equals(v.id())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMatchingStep(KeybindManager.KeySummary summary, ActionType type, String targetId) {
        if (summary == null || targetId == null) {
            return false;
        }
        for (MultiActionBinding multi : summary.multiBindings()) {
            for (ActionStep step : multi.getSteps()) {
                if (step.type() == type && step.targetId().equals(targetId)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String actionTypeBadge(ActionType type) {
        if (type == null) {
            return "ACTION";
        }
        return switch (type) {
            case TOGGLE_MODULE -> "TOGGLE";
            case ENABLE_MODULE -> "ENABLE";
            case DISABLE_MODULE -> "DISABLE";
            case SWITCH_THEME -> "THEME";
            case SWITCH_PROFILE -> "PROFILE";
            case START_DRILL -> "DRILL";
            case TRIGGER_GLOBAL -> "GLOBAL";
        };
    }

    public static int actionTypeColor(ActionType type, Theme theme) {
        if (type == null) {
            return UiDraw.COLOR_AMBER;
        }
        return switch (type) {
            case TOGGLE_MODULE, TRIGGER_GLOBAL -> theme.accentPrimary();
            case ENABLE_MODULE -> UiDraw.COLOR_EMERALD;
            case DISABLE_MODULE -> UiDraw.COLOR_CRIMSON;
            case SWITCH_THEME -> theme.accentSecondary();
            case SWITCH_PROFILE -> COLOR_PROFILE_SKY;
            case START_DRILL -> UiDraw.COLOR_AMBER;
        };
    }

    private static String shortActionSummary(ActionType type, String targetLabel) {
        return switch (type) {
            case TOGGLE_MODULE -> "Toggle " + targetLabel;
            case ENABLE_MODULE -> "Enable " + targetLabel;
            case DISABLE_MODULE -> "Disable " + targetLabel;
            case SWITCH_THEME -> "Theme: " + targetLabel;
            case SWITCH_PROFILE -> "Profile: " + targetLabel;
            case START_DRILL -> "Drill: " + targetLabel;
            case TRIGGER_GLOBAL -> targetLabel;
        };
    }

    private static String prettifyVanillaKey(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.startsWith("key.") ? raw.substring(4) : raw;
        int dot = s.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < s.length()) {
            s = s.substring(dot + 1);
        }
        return s;
    }

    // -------------------------------------------------------------------------
    // ANSI 65% + Function Row + Mouse Strip Key Layout (exact 15.0u width per row)
    // -------------------------------------------------------------------------

    private static List<KeyDef> buildKeyLayout() {
        List<KeyDef> keys = new ArrayList<>(70);

        // Row 0: Function Row (1.25 + 0.75gap + 4 + 0.5gap + 4 + 0.5gap + 4 = 15.0u)
        keys.add(new KeyDef(GLFW.GLFW_KEY_ESCAPE, "ESC", 0, 0.0f, 1.25f, false));
        float u = 2.0f;
        for (int i = 0; i < 4; i++) {
            keys.add(new KeyDef(GLFW.GLFW_KEY_F1 + i, "F" + (i + 1), 0, u, 1.0f, false));
            u += 1.0f;
        }
        u += 0.5f;
        for (int i = 4; i < 8; i++) {
            keys.add(new KeyDef(GLFW.GLFW_KEY_F1 + i, "F" + (i + 1), 0, u, 1.0f, false));
            u += 1.0f;
        }
        u += 0.5f;
        for (int i = 8; i < 12; i++) {
            keys.add(new KeyDef(GLFW.GLFW_KEY_F1 + i, "F" + (i + 1), 0, u, 1.0f, false));
            u += 1.0f;
        }

        // Row 1: Number Row (1 + 10 + 1 + 1 + 2 = 15.0u)
        u = 0.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_GRAVE_ACCENT, "`", 1, u, 1.0f, false));
        u += 1.0f;
        int[] numKeys = {
                GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3, GLFW.GLFW_KEY_4, GLFW.GLFW_KEY_5,
                GLFW.GLFW_KEY_6, GLFW.GLFW_KEY_7, GLFW.GLFW_KEY_8, GLFW.GLFW_KEY_9, GLFW.GLFW_KEY_0
        };
        String[] numLabels = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};
        for (int i = 0; i < numKeys.length; i++) {
            keys.add(new KeyDef(numKeys[i], numLabels[i], 1, u, 1.0f, false));
            u += 1.0f;
        }
        keys.add(new KeyDef(GLFW.GLFW_KEY_MINUS, "-", 1, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_EQUAL, "=", 1, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_BACKSPACE, "BKSP", 1, u, 2.0f, false));

        // Row 2: QWERTY Row (1.5 + 10 + 1 + 1 + 1.5 = 15.0u)
        u = 0.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_TAB, "TAB", 2, u, 1.5f, false));
        u += 1.5f;
        int[] row2Keys = {
                GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_R, GLFW.GLFW_KEY_T,
                GLFW.GLFW_KEY_Y, GLFW.GLFW_KEY_U, GLFW.GLFW_KEY_I, GLFW.GLFW_KEY_O, GLFW.GLFW_KEY_P
        };
        String[] row2Labels = {"Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"};
        for (int i = 0; i < row2Keys.length; i++) {
            keys.add(new KeyDef(row2Keys[i], row2Labels[i], 2, u, 1.0f, false));
            u += 1.0f;
        }
        keys.add(new KeyDef(GLFW.GLFW_KEY_LEFT_BRACKET, "[", 2, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_RIGHT_BRACKET, "]", 2, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_BACKSLASH, "\\", 2, u, 1.5f, false));

        // Row 3: Home Row (1.75 + 9 + 1 + 1 + 2.25 = 15.0u)
        u = 0.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_CAPS_LOCK, "CAPS", 3, u, 1.75f, false));
        u += 1.75f;
        int[] row3Keys = {
                GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_S, GLFW.GLFW_KEY_D, GLFW.GLFW_KEY_F, GLFW.GLFW_KEY_G,
                GLFW.GLFW_KEY_H, GLFW.GLFW_KEY_J, GLFW.GLFW_KEY_K, GLFW.GLFW_KEY_L
        };
        String[] row3Labels = {"A", "S", "D", "F", "G", "H", "J", "K", "L"};
        for (int i = 0; i < row3Keys.length; i++) {
            keys.add(new KeyDef(row3Keys[i], row3Labels[i], 3, u, 1.0f, false));
            u += 1.0f;
        }
        keys.add(new KeyDef(GLFW.GLFW_KEY_SEMICOLON, ";", 3, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_APOSTROPHE, "'", 3, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_ENTER, "ENTER", 3, u, 2.25f, false));

        // Row 4: Shift Row (2.25 + 7 + 1 + 1 + 1 + 2.75 = 15.0u)
        u = 0.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_LEFT_SHIFT, "LSHIFT", 4, u, 2.25f, false));
        u += 2.25f;
        int[] row4Keys = {
                GLFW.GLFW_KEY_Z, GLFW.GLFW_KEY_X, GLFW.GLFW_KEY_C, GLFW.GLFW_KEY_V,
                GLFW.GLFW_KEY_B, GLFW.GLFW_KEY_N, GLFW.GLFW_KEY_M
        };
        String[] row4Labels = {"Z", "X", "C", "V", "B", "N", "M"};
        for (int i = 0; i < row4Keys.length; i++) {
            keys.add(new KeyDef(row4Keys[i], row4Labels[i], 4, u, 1.0f, false));
            u += 1.0f;
        }
        keys.add(new KeyDef(GLFW.GLFW_KEY_COMMA, ",", 4, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_PERIOD, ".", 4, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_SLASH, "/", 4, u, 1.0f, false));
        u += 1.0f;
        keys.add(new KeyDef(GLFW.GLFW_KEY_RIGHT_SHIFT, "RSHIFT", 4, u, 2.75f, false));

        // Row 5: Bottom Row (1.5 + 1.5 + 9.0 + 1.5 + 1.5 = 15.0u)
        keys.add(new KeyDef(GLFW.GLFW_KEY_LEFT_CONTROL, "LCTRL", 5, 0.0f, 1.5f, false));
        keys.add(new KeyDef(GLFW.GLFW_KEY_LEFT_ALT, "LALT", 5, 1.5f, 1.5f, false));
        keys.add(new KeyDef(GLFW.GLFW_KEY_SPACE, "SPACE", 5, 3.0f, 9.0f, false));
        keys.add(new KeyDef(GLFW.GLFW_KEY_RIGHT_ALT, "RALT", 5, 12.0f, 1.5f, false));
        keys.add(new KeyDef(GLFW.GLFW_KEY_RIGHT_CONTROL, "RCTRL", 5, 13.5f, 1.5f, false));

        // Compact Right-Side Mouse Strip (Rows 1..5 aligned with Number..Bottom rows)
        keys.add(new KeyDef(GLFW.GLFW_MOUSE_BUTTON_1, "LMB", 1, 0.0f, 1.0f, true));
        keys.add(new KeyDef(GLFW.GLFW_MOUSE_BUTTON_2, "RMB", 2, 0.0f, 1.0f, true));
        keys.add(new KeyDef(GLFW.GLFW_MOUSE_BUTTON_3, "MMB", 3, 0.0f, 1.0f, true));
        keys.add(new KeyDef(GLFW.GLFW_MOUSE_BUTTON_4, "MB4", 4, 0.0f, 1.0f, true));
        keys.add(new KeyDef(GLFW.GLFW_MOUSE_BUTTON_5, "MB5", 5, 0.0f, 1.0f, true));

        return Collections.unmodifiableList(keys);
    }
}
