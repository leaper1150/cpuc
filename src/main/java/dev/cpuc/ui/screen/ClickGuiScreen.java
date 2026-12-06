package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.config.ProfileManager;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.input.MultiActionBinding;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.Easings;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.asset.AssetOverrideManager;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.modules.training.HotkeyAnchorDrillModule;
import dev.cpuc.modules.training.ReTotemTrainerModule;
import dev.cpuc.modules.training.TrainingStatsStore;
import dev.cpuc.ui.component.ModuleSettingsDrawer;
import dev.cpuc.ui.component.UiDraw;
import dev.cpuc.ui.component.VisualKeyboardWidget;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Flagship Prismatic Precision ClickGUI Control Center for CPUC (opened via {@code RSHIFT}).
 * Features a left geometric icon rail with chamfered micro-diamond indicators, live search,
 * Competitive Safe Mode lock pill, 18ms staggered prism-card grid, slide-over settings drawer,
 * centralized Keybinds conflict manager, Profiles + {@code CPUC1:} share-code hub, and floating Theme Studio.
 */
public final class ClickGuiScreen extends Screen {
    private static final float RAIL_W = 54.0f;
    private static final float HEADER_H = 50.0f;
    private static final float CARD_STAGGER_SEC = 0.004f;
    private static final float CARD_ENTRY_DURATION_SEC = 0.08f;

    public enum ViewMode {
        MODULES,
        KEYBINDS,
        PROFILES
    }

    private final Screen parent;
    private final Module initialSettingsModule;
    private final long openedAtMs = System.currentTimeMillis();

    private enum FocusZone {
        NONE,
        RAIL,
        HEADER,
        MODULES
    }

    private ViewMode viewMode = ViewMode.MODULES;
    private Category selectedCategory = Category.HUD;

    private FocusZone focusZone = FocusZone.NONE;
    private int railFocusIndex = 0;
    private int headerFocusIndex = 0;
    private int bodyFocusIndex = 0;
    private int lastMouseX = -1;
    private int lastMouseY = -1;
    private final List<Float> bodyItemTops = new ArrayList<>();
    private final List<Float> bodyItemHeights = new ArrayList<>();

    private final ThemePickerOverlay themePicker = new ThemePickerOverlay();
    private final ModuleSettingsDrawer settingsDrawer = new ModuleSettingsDrawer();

    // Motion & choreography springs (ultra-snappy response)
    private final SpringFloat openSpring = SpringFloat.of(0.0f, 560.0f, 38.0f);
    private final SpringFloat railHighlightY = SpringFloat.of(0.0f, 560.0f, 38.0f);
    private boolean railHighlightInitialized = false;
    private final SpringFloat scrollSpring = SpringFloat.of(0.0f, 560.0f, 38.0f);
    private float targetScroll = 0.0f;
    private float maxScroll = 0.0f;
    private float cascadeElapsed = 0.0f;

    private final Map<String, SpringFloat> cardHoverSprings = new HashMap<>();
    private final Map<String, SpringFloat> cardToggleSprings = new HashMap<>();
    private final Map<String, SpringFloat> prefToggleSprings = new HashMap<>();

    // Search state
    private String searchQuery = "";
    private boolean searchFocused = false;

    // Keybinds tab state
    private final VisualKeyboardWidget visualKeyboard = new VisualKeyboardWidget();
    private boolean visualKeyboardVisible = true;
    private KeybindManager.KeybindEntry listeningEntry = null;
    private List<KeybindManager.VanillaKeyInfo> cachedVanillaKeys = List.of();
    private List<KeybindManager.KeyConflict> cachedConflicts = List.of();
    private final Map<String, List<KeybindManager.KeyConflict>> vanillaConflictsByEntry = new HashMap<>();
    private final Map<Integer, Integer> cpucActionCountByKey = new HashMap<>();
    private int vanillaOverlapCount = 0;
    private int multiKeyCount = 0;

    // Profiles tab state
    private List<String> cachedProfiles = List.of();
    private String newProfileInput = "";
    private boolean newProfileFocused = false;

    // Feedback toast
    private String toastMessage = "";
    private boolean toastError = false;
    private float toastTimer = 0.0f;

    // Cached shell geometry
    private float shellX, shellY, shellW, shellH;
    private float bodyX, bodyY, bodyW, bodyH;
    private float safePillX, safePillY, safePillW, safePillH;
    private float searchBoxX, searchBoxY, searchBoxW, searchBoxH;
    private float railCatStartY, railCatPitch, railBtnSize;
    private float railUtilStartY, railUtilPitch;

    // Hover tooltip deferred above scissor
    private String deferredTooltip = null;
    private float deferredTipX, deferredTipY;

    public ClickGuiScreen() {
        this(null, null);
    }

    public ClickGuiScreen(Screen parent) {
        this(parent, null);
    }

    public ClickGuiScreen(Screen parent, Module initialSettingsModule) {
        super(Component.literal("CPUC ClickGUI"));
        this.parent = parent;
        this.initialSettingsModule = initialSettingsModule;
    }

    @Override
    protected void init() {
        super.init();
        openSpring.snapTo(0.90f);
        openSpring.setTarget(1.0f);
        cascadeElapsed = 0.0f;
        focusZone = FocusZone.NONE;
        lastMouseX = -1;
        lastMouseY = -1;
        refreshConflicts();
        refreshProfiles();

        if (initialSettingsModule != null && settingsDrawer.getActiveModule() == null) {
            selectedCategory = initialSettingsModule.getCategory();
            viewMode = ViewMode.MODULES;
            settingsDrawer.openFor(initialSettingsModule);
        }
    }

    public void openThemePicker() {
        setThemePickerVisible(true);
    }

    public void setThemePickerVisible(boolean visible) {
        themePicker.setVisible(visible);
    }

    public boolean isThemePickerVisible() {
        return themePicker.isVisible();
    }

    public void openModuleSettings(Module module) {
        if (module != null) {
            selectedCategory = module.getCategory();
            viewMode = ViewMode.MODULES;
            settingsDrawer.openFor(module);
        }
    }

    public void selectCategory(Category category) {
        if (category == null) {
            return;
        }
        selectedCategory = category;
        viewMode = ViewMode.MODULES;
        searchQuery = "";
        searchFocused = false;
        listeningEntry = null;
        visualKeyboard.clearPickerSearchFocus();
        visualKeyboard.clearHoverState();
        resetScrollAndCascade();
    }

    public void selectKeybindsTab() {
        viewMode = ViewMode.KEYBINDS;
        listeningEntry = null;
        searchFocused = false;
        visualKeyboard.clearPickerSearchFocus();
        refreshConflicts();
        refreshProfiles();
        resetScrollAndCascade();
    }

    public void selectProfilesTab() {
        viewMode = ViewMode.PROFILES;
        listeningEntry = null;
        searchFocused = false;
        visualKeyboard.clearPickerSearchFocus();
        visualKeyboard.clearHoverState();
        refreshProfiles();
        resetScrollAndCascade();
    }

    private void resetScrollAndCascade() {
        targetScroll = 0.0f;
        scrollSpring.snapTo(0.0f);
        cascadeElapsed = 0.0f;
    }

    private void showToast(String message, boolean error) {
        this.toastMessage = message;
        this.toastError = error;
        this.toastTimer = 2.8f;
    }

    private void refreshConflicts() {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return;
        }
        KeybindManager km = client.keybindManager();
        cachedVanillaKeys = (minecraft != null && minecraft.options != null)
                ? KeybindManager.extractVanillaKeys(minecraft.options)
                : List.of();
        cachedConflicts = km.detectConflicts(cachedVanillaKeys);
        vanillaConflictsByEntry.clear();
        int overlaps = 0;
        for (KeybindManager.KeyConflict c : cachedConflicts) {
            if (c.type() == KeybindManager.ConflictType.CPUC_VS_VANILLA) {
                vanillaConflictsByEntry.computeIfAbsent(c.sourceId(), k -> new ArrayList<>()).add(c);
                overlaps++;
            }
        }

        cpucActionCountByKey.clear();
        for (KeybindManager.KeybindEntry entry : km.getAllEntries()) {
            int code = entry.setting().getKeyCode();
            if (code != KeybindSetting.UNBOUND) {
                cpucActionCountByKey.merge(code, 1, Integer::sum);
            }
        }
        for (MultiActionBinding multi : km.getMultiBindings()) {
            if (multi.isBound() && !multi.isEmpty()) {
                int key = multi.getKeyCode();
                cpucActionCountByKey.merge(key, multi.getSteps().size(), Integer::sum);
                if (findVanillaOverlapName(key, multi.isMouseButton()) != null) {
                    overlaps++;
                }
            }
        }
        int multiKeys = 0;
        for (int count : cpucActionCountByKey.values()) {
            if (count >= 2) {
                multiKeys++;
            }
        }
        this.multiKeyCount = multiKeys;
        this.vanillaOverlapCount = overlaps;
    }

    private String findVanillaOverlapName(int keyCode, boolean isMouse) {
        if (keyCode == KeybindSetting.UNBOUND || cachedVanillaKeys == null || cachedVanillaKeys.isEmpty()) {
            return null;
        }
        for (KeybindManager.VanillaKeyInfo v : cachedVanillaKeys) {
            if (v != null && v.glfwKey() == keyCode && v.isMouse() == isMouse) {
                return prettifyVanillaKey(v.displayName());
            }
        }
        return null;
    }

    private void refreshProfiles() {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return;
        }
        try {
            cachedProfiles = client.profileManager().listProfiles();
        } catch (IOException e) {
            cachedProfiles = List.of(client.profileManager().getActiveProfileName());
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        // Keep background non-destructive so live Kawase-blurred world/backdrop shines through
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
        Theme theme = frame.theme();
        GlassStyle style = frame.style();
        float dt = frame.dt();
        float elapsed = frame.elapsed();

        float openVal = ColorMath.clamp(openSpring.update(dt), 0.0f, 1.0f);
        cascadeElapsed += dt;
        if (toastTimer > 0.0f) {
            toastTimer = Math.max(0.0f, toastTimer - dt);
        }
        if (lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            focusZone = FocusZone.NONE;
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        // Subtle dark atmospheric veil behind ClickGUI
        UiDraw.drawBackdropVeil(gui, this.width, this.height, theme, 0.26f * openVal);

        computeLayout(openVal);
        scrollSpring.setTarget(targetScroll);
        float scroll = scrollSpring.update(dt);
        deferredTooltip = null;

        // Primary optical-glass ClickGUI shell
        CornerRadii shellRadii = CornerRadii.uniform(theme.cornerRadius() + 2.0f);
        GlassRenderer.drawGlassPanel(gui, shellX, shellY, shellW, shellH, shellRadii, style, 0.72f, 0.14f);
        GlassRenderer.drawRoundedRect(
                gui, shellX, shellY, shellW, shellH, shellRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.24f),
                ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.14f, theme.borderOpacity())),
                1.0f
        );

        // Render sub-regions
        renderLeftRail(gui, mouseX, mouseY, dt, theme, style);
        renderHeader(gui, mouseX, mouseY, elapsed, theme, style);

        // Main scissored body (2px horizontal margin so focus ring outer halo never clips)
        int scX0 = Math.round(bodyX - 2.0f);
        int scY0 = Math.round(bodyY);
        int scX1 = Math.round(bodyX + bodyW + 2.0f);
        int scY1 = Math.round(bodyY + bodyH);
        gui.enableScissor(scX0, scY0, scX1, scY1);

        boolean allowBodyHover = !themePicker.isVisible() && !settingsDrawer.isOpen()
                && UiDraw.isInside(mouseX, mouseY, bodyX, bodyY, bodyW, bodyH);

        if (viewMode == ViewMode.KEYBINDS) {
            renderKeybindsBody(gui, scroll, mouseX, mouseY, allowBodyHover, elapsed, theme, style);
        } else if (viewMode == ViewMode.PROFILES) {
            renderProfilesBody(gui, scroll, mouseX, mouseY, allowBodyHover, dt, elapsed, theme, style);
        } else {
            renderModulesGrid(gui, scroll, mouseX, mouseY, allowBodyHover, dt, elapsed, theme, style);
        }

        gui.disableScissor();

        // Thin vertical glass scrollbar
        if (maxScroll > 1.0f) {
            float barX = bodyX + bodyW - 5.5f;
            float totalH = bodyH + maxScroll;
            float barH = Math.max(26.0f, (bodyH / totalH) * bodyH);
            float barY = bodyY + (scroll / maxScroll) * (bodyH - barH);
            GlassRenderer.drawRoundedRect(
                    gui, barX, barY, 2.5f, barH, 1.25f,
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.55f)
            );
        }

        // Slide-over Module Settings Drawer
        if (settingsDrawer.isRendering()) {
            settingsDrawer.render(gui, shellX, shellY, shellW, shellH, mouseX, mouseY, dt, elapsed, theme, style);
        }

        // Deferred rail hover tooltip & Visual Keyboard floating keycap tooltip (above scissor)
        if (deferredTooltip != null && !themePicker.isVisible() && !settingsDrawer.isOpen()) {
            drawHoverTooltip(gui, deferredTipX, deferredTipY, deferredTooltip, theme);
        }
        if (viewMode == ViewMode.KEYBINDS && visualKeyboardVisible && !themePicker.isVisible() && !settingsDrawer.isOpen()) {
            visualKeyboard.renderHoverTooltip(gui, this.width, this.height, theme, style);
        } else {
            visualKeyboard.clearHoverState();
        }

        // Floating Theme Studio overlay with soft backdrop scrim to eliminate text bleed-through
        if (themePicker.isRendering()) {
            float tpProgress = themePicker.isVisible()
                    ? Math.max(0.12f, themePicker.getOpenProgress())
                    : themePicker.getOpenProgress();
            UiDraw.drawBackdropVeil(gui, this.width, this.height, theme, 0.48f * tpProgress);
            float anchorX = this.width >= shellW + 276.0f ? (shellX - 262.0f) : Math.max(12.0f, shellX + 8.0f);
            themePicker.render(gui, this.width, this.height, anchorX, shellY, shellH, mouseX, mouseY, dt, theme, style);
        }

        // Toast banner
        if (toastTimer > 0.0f) {
            float alpha = Math.min(1.0f, toastTimer / 0.35f);
            UiDraw.drawToast(gui, this.width, this.height, toastMessage, toastError, alpha, theme, style);
        }
    }

    private void computeLayout(float openVal) {
        shellW = Math.min(this.width - 28.0f, 742.0f);
        shellH = Math.min(this.height - 28.0f, 456.0f);
        shellX = (this.width - shellW) * 0.5f;
        shellY = (this.height - shellH) * 0.5f + (1.0f - openVal) * 14.0f;

        bodyX = shellX + RAIL_W + 12.0f;
        bodyY = shellY + HEADER_H + 6.0f;
        bodyW = shellW - RAIL_W - 22.0f;
        bodyH = shellH - HEADER_H - 16.0f;

        // Responsive rail spacing so all categories + 5 utilities always fit cleanly
        float availRailH = Math.max(120.0f, shellH - 50.0f);
        float pitch = Math.min(29.0f, (availRailH - 14.0f) / (float) (Category.values().length + 5));
        railCatPitch = pitch;
        railUtilPitch = Math.min(27.0f, pitch);
        railBtnSize = Math.min(26.0f, Math.max(11.0f, pitch - 3.0f));
        railCatStartY = shellY + 42.0f;
        railUtilStartY = shellY + shellH - 8.0f - 5 * railUtilPitch;

        // Header controls (adapt cleanly to narrow viewports without colliding with kicker/title)
        float availHeaderW = shellW - RAIL_W - 26.0f;
        boolean compactHeader = availHeaderW < 340.0f;
        searchBoxW = compactHeader
                ? Math.min(110.0f, Math.max(82.0f, availHeaderW * 0.34f))
                : Math.min(182.0f, Math.max(118.0f, (shellW - RAIL_W) * 0.30f));
        searchBoxH = compactHeader ? 20.0f : 24.0f;
        searchBoxX = shellX + shellW - 12.0f - searchBoxW;
        searchBoxY = compactHeader
                ? shellY + 21.0f
                : shellY + (HEADER_H - searchBoxH) * 0.5f;

        boolean safeMode = CpucClient.getInstance().moduleManager().isCompetitiveSafeMode();
        String safeText = safeMode ? "SAFE: ON" : "SAFE MODE";
        float safeScale = compactHeader ? 0.74f : 0.84f;
        float safeTextW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, safeText, safeScale);
        float safeIconS = compactHeader ? 9.0f : 10.0f;
        float safeGap = compactHeader ? 4.0f : 5.0f;
        float safePadX = compactHeader ? 7.5f : 10.0f;
        safePillW = Math.round(safePadX * 2.0f + safeIconS + safeGap + safeTextW);
        safePillH = searchBoxH;
        safePillX = searchBoxX - safePillW - (compactHeader ? 6.0f : 8.0f);
        safePillY = searchBoxY;
    }

    private void renderLeftRail(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float dt,
            Theme theme, GlassStyle style
    ) {
        // Subtle darker obsidian rail surface
        CornerRadii railRadii = CornerRadii.leftOnly(theme.cornerRadius() + 2.0f);
        GlassRenderer.drawRoundedRect(
                gui, shellX + 1.0f, shellY + 1.0f, RAIL_W - 1.0f, shellH - 2.0f, railRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.44f), 0, 0.0f
        );
        // Right hairline divider
        GlassRenderer.drawRoundedRect(
                gui, shellX + RAIL_W, shellY + 10.0f, 1.0f, shellH - 20.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f)
        );

        // Top CPUC faceted crystal monogram
        GlassRenderer.drawCpucMonogram(gui, shellX + RAIL_W * 0.5f, shellY + 23.0f, 22.0f, style);

        // Determine active rail button Y for smooth spring highlight
        Category[] categories = Category.values();
        float activeTargetY = railCatStartY + selectedCategory.ordinal() * railCatPitch;
        if (viewMode == ViewMode.KEYBINDS) {
            activeTargetY = railUtilStartY;
        } else if (viewMode == ViewMode.PROFILES) {
            activeTargetY = railUtilStartY + railUtilPitch;
        }
        if (!railHighlightInitialized) {
            railHighlightY.snapTo(activeTargetY);
            railHighlightInitialized = true;
        } else {
            railHighlightY.setTarget(activeTargetY);
        }
        float hlY = railHighlightY.update(dt);

        // Sliding luminous spring pill + chamfered micro-diamond indicator
        float btnX = shellX + (RAIL_W - railBtnSize) * 0.5f;
        GlassRenderer.drawRoundedRect(
                gui, btnX - 2.0f, hlY - 1.0f, railBtnSize + 4.0f, railBtnSize + 2.0f,
                CornerRadii.uniform(7.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.18f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.62f),
                0.95f
        );
        GlassRenderer.drawDiamondAccent(
                gui, shellX + 5.5f, hlY + railBtnSize * 0.5f, 6.2f, theme.accentPrimary()
        );

        // Category icon tabs
        boolean canHoverRail = !themePicker.isVisible() && !settingsDrawer.isOpen();
        boolean railKbFocus = canHoverRail && focusZone == FocusZone.RAIL;
        for (int i = 0; i < categories.length; i++) {
            Category cat = categories[i];
            float y = railCatStartY + i * railCatPitch;
            boolean active = viewMode == ViewMode.MODULES && selectedCategory == cat && searchQuery.isEmpty();
            boolean hovered = canHoverRail && UiDraw.isInside(mouseX, mouseY, btnX - 3.0f, y - 1.0f, railBtnSize + 6.0f, railBtnSize + 2.0f);
            boolean focused = railKbFocus && railFocusIndex == i;

            if (hovered && !active) {
                GlassRenderer.drawRoundedRect(
                        gui, btnX - 2.0f, y - 1.0f, railBtnSize + 4.0f, railBtnSize + 2.0f,
                        CornerRadii.uniform(7.0f), ColorMath.withAlphaF(0xFFFFFFFF, 0.08f), 0, 0.0f
                );
            }
            if (focused) {
                drawFocusRing(gui, btnX - 2.0f, y - 1.0f, railBtnSize + 4.0f, railBtnSize + 2.0f,
                        CornerRadii.uniform(7.0f), theme, 1.0f);
            }
            float iconS = Math.min(13.0f, railBtnSize * 0.56f);
            int col = active || focused ? theme.accentPrimary() : (hovered ? theme.textPrimary() : theme.textMuted());
            GlassRenderer.drawProceduralIcon(
                    gui, UiDraw.categoryIcon(cat),
                    btnX + (railBtnSize - iconS) * 0.5f, y + (railBtnSize - iconS) * 0.5f,
                    iconS, col
            );
            if (hovered || focused) {
                deferredTooltip = cat.displayName();
                deferredTipX = shellX + RAIL_W + 6.0f;
                deferredTipY = y + railBtnSize * 0.5f;
            }
        }

        // Divider between categories and utilities
        float divY = railUtilStartY - 6.0f;
        GlassRenderer.drawRoundedRect(
                gui, shellX + 12.0f, divY, RAIL_W - 24.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.14f)
        );

        // 5 Bottom utility icons
        IconId[] utilIcons = {IconId.KEYBINDS, IconId.PROFILES, IconId.PIN, IconId.THEME, IconId.RESET};
        String[] utilNames = {"Keybinds Manager", "Profiles & Share", "HUD Editor", "Theme Studio", "Reload Custom Assets"};
        for (int i = 0; i < utilIcons.length; i++) {
            float y = railUtilStartY + i * railUtilPitch;
            boolean active = (i == 0 && viewMode == ViewMode.KEYBINDS)
                    || (i == 1 && viewMode == ViewMode.PROFILES)
                    || (i == 3 && themePicker.isVisible());
            boolean hovered = canHoverRail && UiDraw.isInside(mouseX, mouseY, btnX - 3.0f, y - 1.0f, railBtnSize + 6.0f, railBtnSize + 2.0f);
            boolean focused = railKbFocus && railFocusIndex == categories.length + i;

            if (hovered && !active) {
                GlassRenderer.drawRoundedRect(
                        gui, btnX - 2.0f, y - 1.0f, railBtnSize + 4.0f, railBtnSize + 2.0f,
                        CornerRadii.uniform(7.0f), ColorMath.withAlphaF(0xFFFFFFFF, 0.08f), 0, 0.0f
                );
            }
            if (focused) {
                drawFocusRing(gui, btnX - 2.0f, y - 1.0f, railBtnSize + 4.0f, railBtnSize + 2.0f,
                        CornerRadii.uniform(7.0f), theme, 1.0f);
            }
            float iconS = Math.min(12.5f, railBtnSize * 0.54f);
            int col = active || focused ? theme.accentPrimary() : (hovered ? theme.textPrimary() : theme.textSecondary());
            GlassRenderer.drawProceduralIcon(
                    gui, utilIcons[i],
                    btnX + (railBtnSize - iconS) * 0.5f, y + (railBtnSize - iconS) * 0.5f,
                    iconS, col
            );
            if (hovered || focused) {
                deferredTooltip = utilNames[i];
                deferredTipX = shellX + RAIL_W + 6.0f;
                deferredTipY = y + railBtnSize * 0.5f;
            }
        }
    }

    private void renderHeader(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float elapsed,
            Theme theme, GlassStyle style
    ) {
        CpucClient client = CpucClient.getInstance();
        float availHeaderW = shellW - RAIL_W - 26.0f;
        boolean compactHeader = availHeaderW < 340.0f;
        float hx = shellX + RAIL_W + (compactHeader ? 12.0f : 14.0f);

        // Tracked breadcrumb kicker & Space Grotesk title
        String kicker;
        String title;
        if (!searchQuery.isEmpty() && viewMode == ViewMode.MODULES) {
            kicker = "CPUC // SEARCH";
            title = "Results for \"" + UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, searchQuery, 120.0f) + "\"";
        } else if (viewMode == ViewMode.KEYBINDS) {
            kicker = "CPUC // KEYBINDS";
            title = "Keybind Manager";
        } else if (viewMode == ViewMode.PROFILES) {
            kicker = "CPUC // PROFILES";
            title = "Profiles & Preferences";
        } else if (selectedCategory == Category.TRAINING) {
            kicker = "CPUC // TRAINING LAB";
            title = "Training Lab";
        } else {
            kicker = "CPUC // " + selectedCategory.displayName().toUpperCase(Locale.ROOT);
            title = selectedCategory.displayName();
        }

        float kickerScale = compactHeader ? 0.62f : 0.74f;
        float kickerY = compactHeader ? (shellY + 7.5f) : (shellY + 10.0f);
        CpucFonts.drawKicker(gui, kicker, hx, kickerY, theme.accentPrimary(), kickerScale);

        float titleScale = compactHeader ? 0.90f : 1.0f;
        float maxTitleW = Math.max(36.0f, safePillX - hx - 10.0f);
        String clippedTitle = UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, title, maxTitleW / titleScale);
        float titleY = compactHeader ? (shellY + 25.0f) : (shellY + 23.0f);
        CpucFonts.drawScaled(gui, CpucFonts.Face.DISPLAY_BOLD, clippedTitle, hx, titleY, titleScale, theme.textPrimary(), false);

        // Dynamic RSHIFT key badge next to title (only when there is clean breathing room before SAFE MODE)
        float titleW = CpucFonts.scaledWidth(CpucFonts.Face.DISPLAY_BOLD, clippedTitle, titleScale);
        String menuKey = KeybindManager.getKeyDisplayName(
                client.keybindManager().requireGlobalSetting(KeybindManager.BIND_CLICKGUI).getKeyCode()
        );
        float badgeW = CpucFonts.width(CpucFonts.Face.MONO, menuKey) + 14.0f;
        float badgeX = hx + titleW + 6.0f;
        if (badgeX + badgeW + 6.0f < safePillX) {
            UiDraw.drawPillBadge(
                    gui, badgeX, compactHeader ? (shellY + 23.5f) : (shellY + 21.0f), menuKey, CpucFonts.Face.MONO,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.70f),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.40f),
                    theme.textSecondary(), 15.0f
            );
        }

        // Competitive Safe Mode lock toggle pill (tightly sized & centered icon + text)
        boolean safeMode = client.moduleManager().isCompetitiveSafeMode();
        String safeText = safeMode ? "SAFE: ON" : "SAFE MODE";
        float safeScale = compactHeader ? 0.74f : 0.84f;
        float safeIconS = compactHeader ? 9.0f : 10.0f;
        float safeGap = compactHeader ? 4.0f : 5.0f;
        float safeTextW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, safeText, safeScale);
        float safeContentW = safeIconS + safeGap + safeTextW;
        float safeStartX = safePillX + (safePillW - safeContentW) * 0.5f;

        boolean canInteractHeader = !themePicker.isVisible() && !settingsDrawer.isOpen();
        boolean focusSafe = canInteractHeader && focusZone == FocusZone.HEADER && headerFocusIndex == 0;
        boolean hoverSafe = canInteractHeader
                && UiDraw.isInside(mouseX, mouseY, safePillX, safePillY, safePillW, safePillH);
        CornerRadii safeRadii = CornerRadii.pill(safePillH);
        int safeFill = safeMode
                ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, (hoverSafe || focusSafe) ? 0.28f : 0.20f)
                : ColorMath.withAlphaF(theme.glassBaseColor(), (hoverSafe || focusSafe) ? 0.78f : 0.60f);
        int safeBorder = safeMode
                ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.88f)
                : ColorMath.withAlphaF(0xFFFFFFFF, hoverSafe ? 0.34f : 0.16f);
        GlassRenderer.drawRoundedRect(gui, safePillX, safePillY, safePillW, safePillH, safeRadii, safeFill, safeBorder, 0.95f);
        if (hoverSafe) {
            GlassRenderer.drawSpotlightBorder(gui, safePillX, safePillY, safePillW, safePillH, safeRadii,
                    mouseX, mouseY, safeMode ? UiDraw.COLOR_AMBER : theme.accentPrimary(), 0.85f);
        }
        if (focusSafe) {
            drawFocusRing(gui, safePillX, safePillY, safePillW, safePillH, safeRadii, theme, 1.0f);
        }
        GlassRenderer.drawProceduralIcon(
                gui, IconId.LOCK, safeStartX, safePillY + (safePillH - safeIconS) * 0.5f, safeIconS,
                safeMode ? UiDraw.COLOR_AMBER : theme.textMuted()
        );
        float safeTextY = safePillY + (safePillH - CpucFonts.lineHeight() * safeScale) * 0.5f + 0.5f;
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.MONO, safeText,
                safeStartX + safeIconS + safeGap, safeTextY, safeScale,
                safeMode ? UiDraw.COLOR_AMBER : theme.textSecondary()
        );

        // Live Search Input Box
        boolean focusSearch = canInteractHeader && focusZone == FocusZone.HEADER && headerFocusIndex == 1;
        boolean hoverSearch = canInteractHeader
                && UiDraw.isInside(mouseX, mouseY, searchBoxX, searchBoxY, searchBoxW, searchBoxH);
        CornerRadii searchRadii = CornerRadii.pill(searchBoxH);
        GlassRenderer.drawRoundedRect(
                gui, searchBoxX, searchBoxY, searchBoxW, searchBoxH, searchRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), (searchFocused || focusSearch) ? 0.82f : 0.62f),
                searchFocused
                        ? ColorMath.withAlphaF(theme.accentPrimary(), 0.88f)
                        : ColorMath.withAlphaF(0xFFFFFFFF, hoverSearch ? 0.34f : 0.16f),
                searchFocused ? 1.15f : 0.9f
        );
        if (focusSearch) {
            drawFocusRing(gui, searchBoxX, searchBoxY, searchBoxW, searchBoxH, searchRadii, theme, 1.0f);
        }
        float searchIconS = compactHeader ? 9.5f : 11.0f;
        GlassRenderer.drawProceduralIcon(
                gui, IconId.SEARCH, searchBoxX + 7.5f, searchBoxY + (searchBoxH - searchIconS) * 0.5f, searchIconS,
                searchFocused ? theme.accentPrimary() : theme.textMuted()
        );

        boolean hasQuery = !searchQuery.isEmpty();
        float searchScale = compactHeader ? 0.84f : 1.0f;
        String shown = hasQuery ? searchQuery : (compactHeader ? "Search..." : "Search modules...");
        float textAvail = (searchBoxW - (hasQuery ? 36.0f : 24.0f)) / searchScale;
        String clipped = UiDraw.truncate(CpucFonts.Face.UI, shown, textAvail);
        float searchTextY = searchBoxY + (searchBoxH - CpucFonts.lineHeight() * searchScale) * 0.5f + 0.5f;
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.UI, clipped, searchBoxX + 21.0f, searchTextY, searchScale,
                hasQuery ? theme.textPrimary() : theme.textMuted(), false
        );
        if (searchFocused && ((int) (elapsed * 2.4f) % 2 == 0)) {
            float cx = searchBoxX + 21.0f + (hasQuery ? CpucFonts.scaledWidth(CpucFonts.Face.UI, clipped, searchScale) : 0.0f);
            GlassRenderer.drawRoundedRect(gui, cx + 1.0f, searchBoxY + 5.0f, 1.2f, searchBoxH - 10.0f, 0.5f, theme.accentPrimary());
        }
        if (hasQuery) {
            float clearX = searchBoxX + searchBoxW - 16.0f;
            float clearY = searchBoxY + (searchBoxH - 9.5f) * 0.5f;
            GlassRenderer.drawProceduralIcon(gui, IconId.CLOSE, clearX, clearY, 9.5f, theme.textSecondary());
        }

        // Header bottom hairline
        GlassRenderer.drawRoundedRect(
                gui, shellX + RAIL_W + 10.0f, shellY + HEADER_H - 1.0f, shellW - RAIL_W - 22.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.10f)
        );
    }

    private List<Module> getDisplayedModules() {
        ModuleManager mm = CpucClient.getInstance().moduleManager();
        if (!searchQuery.isEmpty()) {
            return mm.search(searchQuery);
        }
        return mm.getByCategory(selectedCategory);
    }

    private int moduleGridColumns() {
        return bodyW < 310.0f ? 1 : 2;
    }

    private boolean isTrainingDashboardActive() {
        return viewMode == ViewMode.MODULES
                && selectedCategory == Category.TRAINING
                && searchQuery.isBlank();
    }

    private HotkeyAnchorDrillModule getHotkeyDrillModule() {
        CpucClient client = CpucClient.getInstance();
        return client == null ? null : client.moduleManager().getByClass(HotkeyAnchorDrillModule.class).orElse(null);
    }

    private ReTotemTrainerModule getReTotemModule() {
        CpucClient client = CpucClient.getInstance();
        return client == null ? null : client.moduleManager().getByClass(ReTotemTrainerModule.class).orElse(null);
    }

    private boolean isInWorld() {
        return this.minecraft != null && this.minecraft.player != null && this.minecraft.level != null;
    }

    private static String formatMsOrDash(long ms) {
        return ms < 0L ? "--" : (ms + "ms");
    }

    private static String formatAvgMsOrDash(double ms) {
        return ms <= 0.0 ? "--" : (Math.round(ms) + "ms");
    }

    private static final String TRAINING_TIP_TEXT =
            "TIP: In singleplayer run /cpuc train obsidian, kit, or dummy for an instant CPvP arena.";

    private record TrainingLabLayout(
            float leftX,
            float innerW,
            boolean pbTwoByTwo,
            int pbCols,
            float pbGap,
            float pbTop,
            float pbCardW,
            float pbCardH,
            float drillTop,
            float drillPanelH,
            float contentX,
            float contentW,
            float headerY,
            float pillH,
            String modePillText,
            float modePillX,
            float modePillW,
            float resetPillX,
            float resetPillW,
            int drillBtnCount,
            int drillCols,
            float btnGridTop,
            float btnW,
            float btnH,
            float btnGap,
            float tipTop,
            List<String> tipLines,
            float modulesHeaderTop,
            float modulesGridTop
    ) {
        float drillBtnX(int index) {
            return contentX + (index % drillCols) * (btnW + btnGap);
        }

        float drillBtnY(int index) {
            return btnGridTop + (index / drillCols) * (btnH + btnGap);
        }
    }

    private TrainingLabLayout computeTrainingLabLayout(HotkeyAnchorDrillModule hotkeyDrill, boolean anyDrillRunning) {
        float leftX = bodyX;
        float innerW = bodyW - 8.0f;

        // 1. Personal Bests Strip (4x1 or 2x2 when bodyW < 340)
        boolean pbTwoByTwo = bodyW < 340.0f;
        int pbCols = pbTwoByTwo ? 2 : 4;
        int pbRows = pbTwoByTwo ? 2 : 1;
        float pbGap = pbTwoByTwo ? 7.0f : 8.0f;
        float pbTop = 4.0f;
        float pbCardW = (innerW - pbGap * (pbCols - 1)) / pbCols;
        float pbCardH = 44.0f;
        float pbBottom = pbTop + pbRows * pbCardH + (pbRows - 1) * pbGap;

        // 2. Interactive Drill Launcher Panel
        float drillTop = pbBottom + 9.0f;
        float padX = 10.0f;
        float padY = 9.0f;
        float contentX = leftX + padX;
        float contentW = Math.max(80.0f, innerW - padX * 2.0f);
        float headerY = drillTop + padY;
        float pillH = 17.0f;

        float pillScale = 0.74f;
        String resetText = "Reset PBs";
        float resetPillW = Math.max(54.0f, Math.round(CpucFonts.scaledWidth(CpucFonts.Face.MONO, resetText, pillScale) + 14.0f));
        float resetPillX = contentX + contentW - resetPillW;

        HotkeyAnchorDrillModule.VerifyMode verifyMode = hotkeyDrill != null
                ? hotkeyDrill.getVerifyMode()
                : HotkeyAnchorDrillModule.VerifyMode.FULL_ACTION;
        String modeCore = verifyMode == HotkeyAnchorDrillModule.VerifyMode.KEY_ONLY ? "Key-Only" : "Full Action";
        String modePillText = contentW < 290.0f ? modeCore : ("Mode: " + modeCore);
        float modePillW = Math.max(60.0f, Math.round(CpucFonts.scaledWidth(CpucFonts.Face.MONO, modePillText, pillScale) + 14.0f));
        float modePillX = resetPillX - modePillW - 6.0f;

        float btnGridTop = headerY + pillH + 7.0f;
        int drillBtnCount = anyDrillRunning ? 6 : 5;
        int drillCols = contentW >= 460.0f ? drillBtnCount : (contentW >= 260.0f ? 3 : 2);
        int drillRows = (drillBtnCount + drillCols - 1) / drillCols;
        float btnGap = 6.0f;
        float btnH = 23.0f;
        float btnW = (contentW - btnGap * (drillCols - 1)) / drillCols;
        float btnGridBottom = btnGridTop + drillRows * btnH + Math.max(0, drillRows - 1) * btnGap;

        float tipTop = btnGridBottom + 7.0f;
        float tipScale = 0.74f;
        List<String> tipLines = wrapLines(CpucFonts.Face.UI, TRAINING_TIP_TEXT, contentW / tipScale, 2);
        float tipH = Math.max(9.5f, tipLines.size() * 9.5f);
        float drillPanelH = (tipTop + tipH + padY) - drillTop;
        float drillBottom = drillTop + drillPanelH;

        // 3. Training Modules Section header + grid start
        float modulesHeaderTop = drillBottom + 11.0f;
        float modulesGridTop = modulesHeaderTop + 13.0f;

        return new TrainingLabLayout(
                leftX, innerW, pbTwoByTwo, pbCols, pbGap, pbTop, pbCardW, pbCardH,
                drillTop, drillPanelH, contentX, contentW, headerY, pillH,
                modePillText, modePillX, modePillW, resetPillX, resetPillW,
                drillBtnCount, drillCols, btnGridTop, btnW, btnH, btnGap,
                tipTop, tipLines, modulesHeaderTop, modulesGridTop
        );
    }

    private void renderModulesGrid(
            GuiGraphicsExtractor gui,
            float scroll,
            int mouseX, int mouseY,
            boolean allowHover,
            float dt, float elapsed,
            Theme theme, GlassStyle style
    ) {
        bodyItemTops.clear();
        bodyItemHeights.clear();
        List<Module> modules = getDisplayedModules();
        boolean safeMode = CpucClient.getInstance().moduleManager().isCompetitiveSafeMode();
        boolean trainingDashboard = isTrainingDashboardActive();

        TrainingLabLayout labLayout = null;
        if (trainingDashboard) {
            HotkeyAnchorDrillModule hotkeyDrill = getHotkeyDrillModule();
            ReTotemTrainerModule reTotem = getReTotemModule();
            boolean hotkeyRunning = hotkeyDrill != null && hotkeyDrill.isDrillRunning();
            boolean flashRunning = reTotem != null && reTotem.isDrillActive();
            boolean anyRunning = hotkeyRunning || flashRunning;
            labLayout = computeTrainingLabLayout(hotkeyDrill, anyRunning);
            renderTrainingDashboardTop(
                    gui, labLayout, hotkeyDrill, hotkeyRunning, flashRunning, anyRunning,
                    scroll, mouseX, mouseY, allowHover, elapsed, theme, style
            );
        }

        if (modules.isEmpty() && !trainingDashboard) {
            maxScroll = 0.0f;
            CpucFonts.drawCentered(
                    gui, CpucFonts.Face.DISPLAY,
                    searchQuery.isEmpty() ? "No modules in this category yet." : "No modules match \"" + searchQuery + "\"",
                    bodyX + bodyW * 0.5f, bodyY + bodyH * 0.42f, 1.0f, theme.textMuted(), false
            );
            return;
        }

        int cols = moduleGridColumns();
        float gap = cols == 1 ? 9.0f : 11.0f;
        float gridW = bodyW - 8.0f;
        float cardW = cols == 1 ? gridW : (gridW - gap) * 0.5f;
        float cardH = 84.0f;
        float modulesStartY = labLayout != null ? labLayout.modulesGridTop() : 4.0f;
        CornerRadii cardRadii = CornerRadii.uniform(theme.cornerRadius());
        GlassStyle safeCardStyle = safeMode
                ? style.withAccents(UiDraw.COLOR_AMBER, UiDraw.COLOR_AMBER, UiDraw.COLOR_AMBER)
                : style;
        boolean bodyKbFocus = !themePicker.isVisible() && !settingsDrawer.isOpen() && focusZone == FocusZone.MODULES;

        for (int i = 0; i < modules.size(); i++) {
            Module module = modules.get(i);
            int col = i % cols;
            int row = i / cols;
            float unscrolledTop = modulesStartY + row * (cardH + gap);
            bodyItemTops.add(unscrolledTop);
            bodyItemHeights.add(cardH);

            // Crisp 4ms staggered cascade entry choreography (~0.08s total)
            float rawT = (cascadeElapsed - i * CARD_STAGGER_SEC) / CARD_ENTRY_DURATION_SEC;
            float entry = Easings.easeOutCubic(rawT);
            if (entry <= 0.005f) {
                continue;
            }

            float cx = bodyX + col * (cardW + gap);
            float cy = bodyY + unscrolledTop - scroll + (1.0f - entry) * 8.0f;

            // Frustum cull off-screen cards
            if (cy + cardH < bodyY - 8.0f || cy > bodyY + bodyH + 8.0f) {
                continue;
            }

            boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, cx, cy, cardW, cardH);
            boolean focused = bodyKbFocus && bodyFocusIndex == i;
            boolean lockedBySafeMode = module.isServerSensitive() && safeMode;
            boolean effectivelyOn = module.isEffectivelyEnabled(safeMode);

            SpringFloat hoverSp = cardHoverSprings.computeIfAbsent(
                    module.getId(), k -> SpringFloat.of(0.0f, 520.0f, 38.0f));
            hoverSp.setTarget((hovered || focused) ? 1.0f : 0.0f);
            float hoverF = ColorMath.clamp(hoverSp.update(dt), 0.0f, 1.0f);

            SpringFloat toggleSp = cardToggleSprings.computeIfAbsent(
                    module.getId(), k -> SpringFloat.of(module.isEnabled() ? 1.0f : 0.0f, 520.0f, 38.0f));
            toggleSp.setTarget(module.isEnabled() ? 1.0f : 0.0f);
            float toggleF = ColorMath.clamp(toggleSp.update(dt), 0.0f, 1.0f);

            // Single-pass prism card shader (obsidian base + aurora sheen + hover spotlight + crisp rim)
            float relX = (mouseX - cx) / Math.max(1.0f, cardW);
            float relY = (mouseY - cy) / Math.max(1.0f, cardH);
            GlassRenderer.drawPrismCard(
                    gui, cx, cy, cardW, cardH,
                    cardRadii, lockedBySafeMode ? safeCardStyle : style, module.getCardSeed(),
                    hoverF * entry, (effectivelyOn ? toggleF : 0.0f) * entry,
                    relX, relY, elapsed
            );

            // Title row + active chamfered micro-diamond (responsive scaling on narrow cards)
            boolean narrowCard = cardW < 195.0f;
            float pad = narrowCard ? 9.0f : 11.0f;
            float toggleW = narrowCard ? 26.0f : 30.0f;
            float toggleH = narrowCard ? 13.5f : 15.0f;
            float toggleX = cx + cardW - pad - toggleW;
            float toggleY = cy + 10.5f;

            float titleScale = narrowCard ? 0.84f : 1.0f;
            float titleX = cx + pad;
            if (effectivelyOn) {
                float dSize = narrowCard ? 4.8f : 5.5f;
                GlassRenderer.drawDiamondAccent(gui, titleX + dSize * 0.5f, cy + 15.8f, dSize,
                        ColorMath.withAlphaF(theme.accentPrimary(), entry));
                titleX += dSize + 4.0f;
            }
            float maxTitleW = Math.max(24.0f, toggleX - titleX - 6.0f);
            String mTitle = UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, module.getName(), maxTitleW / titleScale);
            float titleY = cy + (narrowCard ? 12.2f : 11.5f);
            CpucFonts.drawScaled(
                    gui, CpucFonts.Face.DISPLAY_BOLD, mTitle, titleX, titleY, titleScale,
                    ColorMath.withAlphaF(lockedBySafeMode ? theme.textMuted() : theme.textPrimary(), entry), false
            );

            // Spring toggle switch
            GlassRenderer.drawToggleSwitch(gui, toggleX, toggleY, toggleW, toggleH, toggleF, style);

            // Clean 2-line wrapped description at 0.76x scale
            float descScale = 0.76f;
            float descMaxW = (cardW - pad * 2.0f - 2.0f) / descScale;
            List<String> descLines = wrapLines(CpucFonts.Face.UI, module.getDescription(), descMaxW, 2);
            int descCol = ColorMath.withAlphaF(theme.textSecondary(), 0.92f * entry);
            for (int li = 0; li < descLines.size(); li++) {
                CpucFonts.drawScaled(
                        gui, CpucFonts.Face.UI, descLines.get(li),
                        cx + pad, cy + 28.0f + li * 9.5f, descScale, descCol, false
                );
            }

            // Footer strip: [Server-Sensitive] amber badge, keybind badge, and Settings Gear button
            float footerY = cy + cardH - 22.0f;
            float badgeCursor = cx + pad;

            if (module.isServerSensitive()) {
                String badgeText = lockedBySafeMode ? "SAFE-LOCKED" : "Server-Sensitive";
                float bw = UiDraw.drawPillBadge(
                        gui, badgeCursor, footerY, badgeText, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.16f * entry),
                        ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.62f * entry),
                        ColorMath.withAlphaF(UiDraw.COLOR_AMBER, entry),
                        14.0f
                );
                badgeCursor += bw + 5.0f;
            }

            if (module.getKeybind().isBound()) {
                String kbName = KeybindManager.getKeyDisplayName(module.getKeybind().getKeyCode());
                UiDraw.drawPillBadge(
                        gui, badgeCursor, footerY, kbName, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(theme.glassBaseColor(), 0.74f * entry),
                        ColorMath.withAlphaF(theme.accentSecondary(), 0.48f * entry),
                        ColorMath.withAlphaF(theme.textSecondary(), entry),
                        14.0f
                );
            }

            // Settings gear button on bottom-right
            float gearSize = narrowCard ? 16.5f : 18.0f;
            float gearX = cx + cardW - pad - gearSize;
            float gearY = cy + cardH - (narrowCard ? 23.5f : 25.0f);
            boolean hoverGear = allowHover && UiDraw.isInside(mouseX, mouseY, gearX - 2.0f, gearY - 2.0f, gearSize + 4.0f, gearSize + 4.0f);
            GlassRenderer.drawRoundedRect(
                    gui, gearX, gearY, gearSize, gearSize, CornerRadii.uniform(5.0f),
                    ColorMath.withAlphaF(theme.glassBaseColor(), (hoverGear ? 0.85f : 0.55f) * entry),
                    ColorMath.withAlphaF(hoverGear ? theme.accentPrimary() : 0xFFFFFFFF, (hoverGear ? 0.80f : 0.16f) * entry),
                    0.85f
            );
            GlassRenderer.drawProceduralIcon(
                    gui, IconId.GEAR, gearX + 3.5f, gearY + 3.5f, gearSize - 7.0f,
                    ColorMath.withAlphaF(hoverGear ? theme.accentPrimary() : theme.textSecondary(), entry)
            );
            if (focused) {
                drawFocusRing(gui, cx, cy, cardW, cardH, cardRadii, theme, entry);
            }
        }

        int rows = (modules.size() + cols - 1) / cols;
        float totalH;
        if (labLayout != null) {
            float modulesBottom = rows > 0
                    ? (modulesStartY + rows * cardH + Math.max(0, rows - 1) * gap)
                    : modulesStartY;
            float historyBottom = renderTrainingMatchHistory(
                    gui, labLayout.leftX(), modulesBottom + 12.0f, labLayout.innerW(),
                    scroll, mouseX, mouseY, allowHover, theme
            );
            totalH = historyBottom + 10.0f;
        } else {
            totalH = rows * (cardH + gap) + 8.0f;
        }
        maxScroll = Math.max(0.0f, totalH - bodyH);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);
    }

    private void renderTrainingDashboardTop(
            GuiGraphicsExtractor gui,
            TrainingLabLayout layout,
            HotkeyAnchorDrillModule hotkeyDrill,
            boolean hotkeyRunning,
            boolean flashRunning,
            boolean anyRunning,
            float scroll,
            int mouseX, int mouseY,
            boolean allowHover,
            float elapsed,
            Theme theme, GlassStyle style
    ) {
        TrainingStatsStore.PersonalBests pb = TrainingStatsStore.getInstance().getPersonalBests();

        // 1. Personal Bests Strip (4 sleek frosted-glass metric cards)
        String[] pbLabels = {"CRYSTAL PB", "ANCHOR PB", "RE-TOTEM PB", "HOTKEY STREAK"};
        String[] pbValues = {
                formatMsOrDash(pb.bestCrystalComboMs()),
                formatMsOrDash(pb.bestAnchorComboMs()),
                formatMsOrDash(pb.bestReTotemMs()),
                pb.bestHotkeyStreak() + "x"
        };
        boolean[] pbSet = {
                pb.bestCrystalComboMs() >= 0L,
                pb.bestAnchorComboMs() >= 0L,
                pb.bestReTotemMs() >= 0L,
                pb.bestHotkeyStreak() > 0
        };

        CornerRadii pbRadii = CornerRadii.uniform(Math.min(theme.cornerRadius(), 9.0f));
        CornerRadii pbInnerRadii = CornerRadii.uniform(Math.max(1.0f, pbRadii.topLeft() - 1.0f));
        for (int i = 0; i < 4; i++) {
            int col = i % layout.pbCols();
            int row = i / layout.pbCols();
            float cx = layout.leftX() + col * (layout.pbCardW() + layout.pbGap());
            float cy = bodyY + layout.pbTop() + row * (layout.pbCardH() + layout.pbGap()) - scroll;
            if (cy + layout.pbCardH() < bodyY - 8.0f || cy > bodyY + bodyH + 8.0f) {
                continue;
            }

            boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, cx, cy, layout.pbCardW(), layout.pbCardH());
            boolean hasVal = pbSet[i];
            int rimCol = hasVal
                    ? ColorMath.withAlphaF(theme.accentPrimary(), hovered ? 0.65f : 0.34f)
                    : ColorMath.withAlphaF(0xFFFFFFFF, hovered ? 0.28f : 0.14f);
            GlassRenderer.drawRoundedRect(
                    gui, cx, cy, layout.pbCardW(), layout.pbCardH(), pbRadii,
                    ColorMath.withAlphaF(theme.glassBaseColor(), hovered ? 0.72f : 0.58f),
                    rimCol, hovered ? 1.05f : 0.9f
            );
            if (hasVal) {
                GlassRenderer.drawRoundedGradient(
                        gui, cx + 1.0f, cy + 1.0f, Math.max(1.0f, layout.pbCardW() - 2.0f), Math.max(1.0f, layout.pbCardH() - 2.0f),
                        pbInnerRadii,
                        ColorMath.withAlphaF(theme.accentPrimary(), 0.11f),
                        ColorMath.withAlphaF(theme.accentSecondary(), 0.02f),
                        true
                );
            }
            if (hovered) {
                GlassRenderer.drawSpotlightBorder(
                        gui, cx, cy, layout.pbCardW(), layout.pbCardH(), pbRadii,
                        mouseX, mouseY, theme.accentPrimary(), 0.80f
                );
            }

            // Left vertical accent hairline
            GlassRenderer.drawRoundedRect(
                    gui, cx + 4.5f, cy + 9.0f, 2.0f, layout.pbCardH() - 18.0f, 1.0f,
                    hasVal ? ColorMath.withAlphaF(theme.accentPrimary(), 0.88f) : ColorMath.withAlphaF(0xFFFFFFFF, 0.20f)
            );

            // Tracked micro-kicker + bold JetBrains Mono metric
            float kickerScale = layout.pbCardW() < 122.0f ? 0.55f : 0.61f;
            CpucFonts.drawKicker(gui, pbLabels[i], cx + 11.0f, cy + 8.5f, theme.textMuted(), kickerScale);

            if (hasVal) {
                GlassRenderer.drawDiamondAccent(
                        gui, cx + layout.pbCardW() - 9.5f, cy + 11.0f, 4.4f,
                        ColorMath.withAlphaF(theme.accentPrimary(), 0.78f)
                );
            }

            float valScale = layout.pbCardW() < 122.0f ? 1.04f : 1.20f;
            CpucFonts.drawScaled(
                    gui, CpucFonts.Face.MONO, pbValues[i],
                    cx + 11.0f, cy + 21.5f, valScale,
                    hasVal ? theme.accentPrimary() : theme.textMuted(), false
            );
        }

        // 2. 1-Click Interactive Drill Launcher Panel
        float panelY = bodyY + layout.drillTop() - scroll;
        if (panelY + layout.drillPanelH() >= bodyY - 8.0f && panelY <= bodyY + bodyH + 8.0f) {
            CornerRadii panelRadii = CornerRadii.uniform(theme.cornerRadius());
            GlassRenderer.drawRoundedRect(
                    gui, layout.leftX(), panelY, layout.innerW(), layout.drillPanelH(), panelRadii,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.58f),
                    anyRunning ? ColorMath.withAlphaF(theme.accentPrimary(), 0.44f) : ColorMath.withAlphaF(0xFFFFFFFF, 0.14f),
                    anyRunning ? 1.05f : 0.9f
            );

            // Header row: INTERACTIVE DRILLS + Mode pill + Reset PBs danger pill
            float headerScreenY = bodyY + layout.headerY() - scroll;
            float kickerX = layout.contentX();
            if (anyRunning) {
                float pulse = 0.65f + 0.35f * (float) Math.sin(elapsed * 5.0f);
                GlassRenderer.drawDiamondAccent(
                        gui, kickerX + 3.0f, headerScreenY + layout.pillH() * 0.5f, 5.2f,
                        ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, pulse)
                );
                kickerX += 10.0f;
            }
            CpucFonts.drawKicker(gui, "INTERACTIVE DRILLS", kickerX, headerScreenY + 5.0f, theme.accentPrimary(), 0.68f);

            // Verify Mode toggle pill
            HotkeyAnchorDrillModule.VerifyMode verifyMode = hotkeyDrill != null
                    ? hotkeyDrill.getVerifyMode()
                    : HotkeyAnchorDrillModule.VerifyMode.FULL_ACTION;
            boolean isKeyOnly = verifyMode == HotkeyAnchorDrillModule.VerifyMode.KEY_ONLY;
            int modeAccent = isKeyOnly ? theme.accentPrimary() : theme.accentSecondary();
            boolean hoverMode = allowHover && UiDraw.isInside(
                    mouseX, mouseY, layout.modePillX(), headerScreenY, layout.modePillW(), layout.pillH()
            );
            CornerRadii pillR = CornerRadii.pill(layout.pillH());
            GlassRenderer.drawRoundedRect(
                    gui, layout.modePillX(), headerScreenY, layout.modePillW(), layout.pillH(), pillR,
                    ColorMath.withAlphaF(modeAccent, hoverMode ? 0.24f : 0.14f),
                    ColorMath.withAlphaF(modeAccent, hoverMode ? 0.88f : 0.52f),
                    0.9f
            );
            if (hoverMode) {
                GlassRenderer.drawSpotlightBorder(
                        gui, layout.modePillX(), headerScreenY, layout.modePillW(), layout.pillH(), pillR,
                        mouseX, mouseY, modeAccent, 0.85f
                );
            }
            float pillTextY = headerScreenY + (layout.pillH() - CpucFonts.lineHeight() * 0.74f) * 0.5f + 0.5f;
            CpucFonts.drawCentered(
                    gui, CpucFonts.Face.MONO, layout.modePillText(),
                    layout.modePillX() + layout.modePillW() * 0.5f, pillTextY, 0.74f,
                    hoverMode ? theme.textPrimary() : theme.textSecondary(), false
            );

            // Reset PBs small danger pill
            boolean hoverReset = allowHover && UiDraw.isInside(
                    mouseX, mouseY, layout.resetPillX(), headerScreenY, layout.resetPillW(), layout.pillH()
            );
            GlassRenderer.drawRoundedRect(
                    gui, layout.resetPillX(), headerScreenY, layout.resetPillW(), layout.pillH(), pillR,
                    ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, hoverReset ? 0.26f : 0.14f),
                    ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, hoverReset ? 0.90f : 0.52f),
                    0.9f
            );
            if (hoverReset) {
                GlassRenderer.drawSpotlightBorder(
                        gui, layout.resetPillX(), headerScreenY, layout.resetPillW(), layout.pillH(), pillR,
                        mouseX, mouseY, UiDraw.COLOR_CRIMSON, 0.88f
                );
            }
            CpucFonts.drawCentered(
                    gui, CpucFonts.Face.MONO, "Reset PBs",
                    layout.resetPillX() + layout.resetPillW() * 0.5f, pillTextY, 0.74f,
                    hoverReset ? 0xFFFFE4E9 : UiDraw.COLOR_CRIMSON, false
            );

            // Drill launcher buttons
            HotkeyAnchorDrillModule.DrillMode activeMode = hotkeyDrill != null ? hotkeyDrill.getDrillMode() : null;
            String[] labels = {"Anchor Spam", "Crystal 2x", "Re-Totem Flow", "Mixed CPvP", "Flash Reflex", "Stop Drill"};
            boolean[] actives = {
                    hotkeyRunning && activeMode == HotkeyAnchorDrillModule.DrillMode.ANCHOR_SPAM,
                    hotkeyRunning && activeMode == HotkeyAnchorDrillModule.DrillMode.CRYSTAL_DOUBLE_TAP,
                    hotkeyRunning && activeMode == HotkeyAnchorDrillModule.DrillMode.RE_TOTEM_FLOW,
                    hotkeyRunning && activeMode == HotkeyAnchorDrillModule.DrillMode.MIXED_CPVP,
                    flashRunning,
                    false
            };

            for (int i = 0; i < layout.drillBtnCount(); i++) {
                float bx = layout.drillBtnX(i);
                float by = bodyY + layout.drillBtnY(i) - scroll;
                boolean isStop = (i == 5);
                boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, bx, by, layout.btnW(), layout.btnH());
                IconId btnIcon = (isStop && layout.btnW() >= 84.0f) ? IconId.CLOSE : null;
                UiDraw.drawGlassButton(
                        gui, bx, by, layout.btnW(), layout.btnH(),
                        labels[i], btnIcon, hovered, actives[i], isStop,
                        mouseX, mouseY, theme, style
                );
                if (actives[i]) {
                    GlassRenderer.drawDiamondAccent(
                            gui, bx + 7.5f, by + layout.btnH() * 0.5f, 4.6f, theme.accentPrimary()
                    );
                }
            }

            // Singleplayer arena tip line
            float tipScreenY = bodyY + layout.tipTop() - scroll;
            for (int li = 0; li < layout.tipLines().size(); li++) {
                CpucFonts.drawScaled(
                        gui, CpucFonts.Face.UI, layout.tipLines().get(li),
                        layout.contentX(), tipScreenY + li * 9.5f, 0.74f, theme.textMuted(), false
                );
            }
        }

        // 3. Training Modules Section header
        float modHeaderY = bodyY + layout.modulesHeaderTop() - scroll;
        if (modHeaderY + 14.0f >= bodyY && modHeaderY <= bodyY + bodyH) {
            CpucFonts.drawKicker(gui, "MODULES", layout.leftX() + 2.0f, modHeaderY, theme.accentPrimary(), 0.70f);
        }
    }

    private float renderTrainingMatchHistory(
            GuiGraphicsExtractor gui,
            float leftX,
            float unscrolledTop,
            float innerW,
            float scroll,
            int mouseX, int mouseY,
            boolean allowHover,
            Theme theme
    ) {
        List<TrainingStatsStore.MatchSummaryRecord> matches = TrainingStatsStore.getInstance().getRecentMatches();
        int rowCount = Math.min(TrainingStatsStore.MAX_RECENT_MATCHES, matches.size());

        float padX = 10.0f;
        float padY = 9.0f;
        float headerH = 14.0f;
        float colHeaderH = 15.0f;
        float rowH = 19.0f;
        float rowGap = 2.0f;
        float tableW = Math.max(80.0f, innerW - padX * 2.0f);

        String emptyText = "Play a duel on PvPHQ / MCPvP / Hypixel to log your first match breakdown.";
        float emptyScale = 0.80f;
        List<String> emptyLines = rowCount == 0
                ? wrapLines(CpucFonts.Face.UI, emptyText, Math.max(40.0f, (tableW - 8.0f) / emptyScale), 2)
                : List.of();
        float dataH = rowCount == 0
                ? Math.max(32.0f, emptyLines.size() * 11.0f + 16.0f)
                : (rowCount * rowH + Math.max(0, rowCount - 1) * rowGap);
        float cardH = padY + headerH + colHeaderH + 4.0f + dataH + padY;

        float cardY = bodyY + unscrolledTop - scroll;
        if (cardY + cardH >= bodyY - 8.0f && cardY <= bodyY + bodyH + 8.0f) {
            CornerRadii cardR = CornerRadii.uniform(theme.cornerRadius());
            GlassRenderer.drawRoundedRect(
                    gui, leftX, cardY, innerW, cardH, cardR,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.56f),
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.14f), 0.9f
            );

            // Header kicker + match count
            float tableX = leftX + padX;
            CpucFonts.drawKicker(gui, "MATCH HISTORY (LAST 20)", tableX, cardY + padY, theme.accentSecondary(), 0.68f);
            if (rowCount > 0) {
                String countBadge = rowCount + (rowCount == 1 ? " MATCH" : " MATCHES");
                float countW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, countBadge, 0.72f);
                CpucFonts.drawScaled(
                        gui, CpucFonts.Face.MONO, countBadge,
                        tableX + tableW - countW, cardY + padY, 0.72f, theme.textMuted(), false
                );
            }

            // Column headers (ACC, CRITS, CRYSTAL, ANCHOR, TOTEM, COMBO, POPS)
            String[] cols = {"ACC", "CRITS", "CRYSTAL", "ANCHOR", "TOTEM", "COMBO", "POPS"};
            float[] weights = {0.14f, 0.14f, 0.16f, 0.16f, 0.16f, 0.12f, 0.12f};
            float[] colX = new float[cols.length];
            float[] colW = new float[cols.length];
            float cursor = tableX;
            for (int c = 0; c < cols.length; c++) {
                colX[c] = cursor;
                colW[c] = tableW * weights[c];
                cursor += colW[c];
            }

            float colY = cardY + padY + headerH;
            float colScale = tableW < 340.0f ? 0.64f : 0.72f;
            for (int c = 0; c < cols.length; c++) {
                CpucFonts.drawScaled(
                        gui, CpucFonts.Face.MONO, cols[c],
                        colX[c] + 4.0f, colY + 2.0f, colScale, theme.textMuted(), false
                );
            }

            // Hairline divider under column headers
            GlassRenderer.drawRoundedRect(
                    gui, tableX, colY + colHeaderH - 1.0f, tableW, 1.0f, 0.5f,
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.10f)
            );

            float rowsStartY = colY + colHeaderH + 4.0f;
            if (rowCount == 0) {
                float textBlockH = emptyLines.size() * 11.0f;
                float emptyStartY = rowsStartY + (dataH - textBlockH) * 0.5f;
                for (int li = 0; li < emptyLines.size(); li++) {
                    CpucFonts.drawCentered(
                            gui, CpucFonts.Face.UI, emptyLines.get(li),
                            tableX + tableW * 0.5f, emptyStartY + li * 11.0f,
                            emptyScale, theme.textMuted(), false
                    );
                }
            } else {
                float cellScale = tableW < 340.0f ? 0.68f : 0.78f;
                float cellTextOffsetY = (rowH - CpucFonts.lineHeight() * cellScale) * 0.5f + 0.5f;
                CornerRadii rowR = CornerRadii.uniform(4.5f);

                for (int r = 0; r < rowCount; r++) {
                    float ry = rowsStartY + r * (rowH + rowGap);
                    if (ry + rowH < bodyY - 4.0f || ry > bodyY + bodyH + 4.0f) {
                        continue;
                    }
                    TrainingStatsStore.MatchSummaryRecord rec = matches.get(r);
                    boolean rowHovered = allowHover && UiDraw.isInside(mouseX, mouseY, tableX, ry, tableW, rowH);
                    int rowFill;
                    if (rowHovered) {
                        rowFill = ColorMath.withAlphaF(theme.accentPrimary(), 0.13f);
                    } else if (r % 2 == 0) {
                        rowFill = ColorMath.withAlphaF(0xFFFFFFFF, 0.045f);
                    } else {
                        rowFill = ColorMath.withAlphaF(theme.glassBaseColor(), 0.30f);
                    }
                    GlassRenderer.drawRoundedRect(
                            gui, tableX, ry, tableW, rowH, rowR,
                            rowFill,
                            rowHovered ? ColorMath.withAlphaF(theme.accentPrimary(), 0.32f) : 0,
                            rowHovered ? 0.8f : 0.0f
                    );

                    String accStr = (rec.totalHits() == 0 && rec.hitAccuracyPct() <= 0.0)
                            ? "--"
                            : String.format(Locale.ROOT, tableW < 340.0f ? "%.0f%%" : "%.1f%%", rec.hitAccuracyPct());
                    String critStr = (tableW >= 360.0f && rec.totalHits() > 0)
                            ? (rec.critCount() + "/" + rec.totalHits())
                            : String.valueOf(rec.critCount());
                    String crystalStr = formatAvgMsOrDash(rec.avgCrystalMs());
                    String anchorStr = formatAvgMsOrDash(rec.avgAnchorMs());
                    String totemStr = formatAvgMsOrDash(rec.avgReTotemMs());
                    String comboStr = rec.maxCombo() > 0 ? (rec.maxCombo() + "x") : "--";
                    String popsStr = String.valueOf(rec.totemsPopped());

                    String[] vals = {accStr, critStr, crystalStr, anchorStr, totemStr, comboStr, popsStr};
                    int[] colors = {
                            rec.hitAccuracyPct() >= 70.0 ? UiDraw.COLOR_EMERALD
                                    : ("--".equals(accStr) ? theme.textMuted() : theme.textPrimary()),
                            rec.critCount() > 0 ? theme.textPrimary() : theme.textMuted(),
                            rec.avgCrystalMs() > 0.0 ? theme.accentPrimary() : theme.textMuted(),
                            rec.avgAnchorMs() > 0.0 ? theme.accentPrimary() : theme.textMuted(),
                            rec.avgReTotemMs() > 0.0 ? theme.accentSecondary() : theme.textMuted(),
                            rec.maxCombo() >= 5 ? UiDraw.COLOR_AMBER
                                    : (rec.maxCombo() > 0 ? theme.textPrimary() : theme.textMuted()),
                            rec.totemsPopped() > 0 ? UiDraw.COLOR_CRIMSON : theme.textMuted()
                    };

                    for (int c = 0; c < vals.length; c++) {
                        String cell = UiDraw.truncate(CpucFonts.Face.MONO, vals[c], Math.max(12.0f, (colW[c] - 6.0f) / cellScale));
                        CpucFonts.drawScaled(
                                gui, CpucFonts.Face.MONO, cell,
                                colX[c] + 4.0f, ry + cellTextOffsetY, cellScale, colors[c], false
                        );
                    }
                }
            }
        }

        return unscrolledTop + cardH;
    }

    private List<KeybindManager.KeybindEntry> getFilteredKeybindEntries() {
        CpucClient client = CpucClient.getInstance();
        List<KeybindManager.KeybindEntry> all = client.keybindManager().getAllEntries();
        String needle = searchQuery.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return all;
        }
        List<KeybindManager.KeybindEntry> filtered = new ArrayList<>();
        for (KeybindManager.KeybindEntry entry : all) {
            if (entry.displayName().toLowerCase(Locale.ROOT).contains(needle)
                    || entry.category().toLowerCase(Locale.ROOT).contains(needle)
                    || KeybindManager.getKeyDisplayName(entry.setting().getKeyCode()).toLowerCase(Locale.ROOT).contains(needle)) {
                filtered.add(entry);
            }
        }
        return filtered;
    }

    private List<MultiActionBinding> getFilteredMultiBindings() {
        CpucClient client = CpucClient.getInstance();
        List<MultiActionBinding> all = client.keybindManager().getMultiBindings();
        String needle = searchQuery.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return all;
        }
        List<MultiActionBinding> filtered = new ArrayList<>();
        for (MultiActionBinding multi : all) {
            boolean matches = multi.getName().toLowerCase(Locale.ROOT).contains(needle)
                    || KeybindManager.getKeyDisplayName(multi.getKeyCode()).toLowerCase(Locale.ROOT).contains(needle);
            if (!matches) {
                for (MultiActionBinding.ActionStep step : multi.getSteps()) {
                    if (step.displayLabel().toLowerCase(Locale.ROOT).contains(needle)
                            || step.type().displayName().toLowerCase(Locale.ROOT).contains(needle)) {
                        matches = true;
                        break;
                    }
                }
            }
            if (matches) {
                filtered.add(multi);
            }
        }
        return filtered;
    }

    private record KeybindsHeaderLayout(
            float stripH,
            float resetX, float resetW,
            float kbdToggleX, float kbdToggleW,
            float btnY, float btnH,
            String kbdToggleLabel
    ) {
    }

    private KeybindsHeaderLayout computeKeybindsHeaderLayout(float leftX, float innerW) {
        float stripH = 28.0f;
        float btnH = 20.0f;
        boolean compact = innerW < 460.0f;
        String resetLabel = compact ? "Reset" : "Reset Globals";
        float resetW = Math.max(compact ? 64.0f : 96.0f,
                CpucFonts.width(CpucFonts.Face.UI, resetLabel) + 30.0f);
        float resetX = leftX + innerW - resetW - 6.0f;
        String kbdLabel = visualKeyboardVisible
                ? (compact ? "Hide Keys" : "Hide Keyboard")
                : (compact ? "Show Keys" : "Show Keyboard");
        float kbdW = Math.max(compact ? 78.0f : 108.0f,
                CpucFonts.width(CpucFonts.Face.UI, kbdLabel) + 30.0f);
        float kbdX = resetX - kbdW - 5.0f;
        return new KeybindsHeaderLayout(stripH, resetX, resetW, kbdX, kbdW, 4.0f, btnH, kbdLabel);
    }

    private final VisualKeyboardWidget.Callbacks visualKeyboardCallbacks = new VisualKeyboardWidget.Callbacks() {
        @Override
        public void onKeybindsMutated() {
            refreshConflicts();
        }

        @Override
        public void onToast(String message, boolean error) {
            showToast(message, error);
        }
    };

    private void renderKeybindsBody(
            GuiGraphicsExtractor gui,
            float scroll,
            int mouseX, int mouseY,
            boolean allowHover,
            float elapsed,
            Theme theme, GlassStyle style
    ) {
        bodyItemTops.clear();
        bodyItemHeights.clear();
        boolean bodyKbFocus = !themePicker.isVisible() && !settingsDrawer.isOpen() && focusZone == FocusZone.MODULES;

        CpucClient client = CpucClient.getInstance();
        KeybindManager km = client.keybindManager();
        List<KeybindManager.KeybindEntry> all = km.getAllEntries();
        List<MultiActionBinding> allMulti = km.getMultiBindings();
        List<MultiActionBinding> filteredMulti = getFilteredMultiBindings();
        List<KeybindManager.KeybindEntry> filtered = getFilteredKeybindEntries();

        float leftX = bodyX;
        float innerW = bodyW - 10.0f;
        float curY = bodyY + 4.0f - scroll;

        // Top status summary strip
        int boundCount = 0;
        for (KeybindManager.KeybindEntry e : all) {
            if (e.setting().isBound()) {
                boundCount++;
            }
        }
        for (MultiActionBinding multi : allMulti) {
            if (multi.isBound()) {
                boundCount += multi.getSteps().size();
            }
        }

        KeybindsHeaderLayout hdr = computeKeybindsHeaderLayout(leftX, innerW);
        float stripH = hdr.stripH();
        bodyItemTops.add(4.0f);
        bodyItemHeights.add(stripH);
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, innerW, stripH, CornerRadii.uniform(8.0f),
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.60f),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.14f), 0.9f
        );

        float cx = leftX + 10.0f;
        float badgeMaxX = hdr.kbdToggleX() - 6.0f;
        float boundW = CpucFonts.width(CpucFonts.Face.MONO, boundCount + " BOUND") + 14.0f;
        if (cx + boundW <= badgeMaxX) {
            cx += UiDraw.drawPillBadge(
                    gui, cx, curY + 6.5f, boundCount + " BOUND", CpucFonts.Face.MONO,
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.16f),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.55f),
                    theme.accentPrimary(), 15.0f
            ) + 5.0f;
        }

        if (multiKeyCount > 0) {
            String multiBadge = multiKeyCount + " MULTI";
            float multiW = CpucFonts.width(CpucFonts.Face.MONO, multiBadge) + 14.0f;
            if (cx + multiW <= badgeMaxX) {
                int cyanCol = 0xFF22D3EE;
                cx += UiDraw.drawPillBadge(
                        gui, cx, curY + 6.5f, multiBadge, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(cyanCol, 0.16f),
                        ColorMath.withAlphaF(cyanCol, 0.62f),
                        cyanCol, 15.0f
                ) + 5.0f;
            }
        }

        boolean hasVanillaOverlaps = vanillaOverlapCount > 0;
        int overlapCol = hasVanillaOverlaps ? UiDraw.COLOR_AMBER : UiDraw.COLOR_EMERALD;
        String overlapText = hasVanillaOverlaps
                ? (vanillaOverlapCount + (innerW < 460.0f ? " VANILLA" : " OVERLAPS"))
                : "0 OVERLAPS";
        float overlapW = CpucFonts.width(CpucFonts.Face.MONO, overlapText) + 14.0f;
        if (cx + overlapW <= badgeMaxX) {
            UiDraw.drawPillBadge(
                    gui, cx, curY + 6.5f, overlapText, CpucFonts.Face.MONO,
                    ColorMath.withAlphaF(overlapCol, 0.16f),
                    ColorMath.withAlphaF(overlapCol, 0.62f),
                    overlapCol, 15.0f
            );
        }

        // [Hide/Show Keyboard] toggle pill
        float btnY = curY + hdr.btnY();
        boolean hoverKbd = allowHover && UiDraw.isInside(mouseX, mouseY, hdr.kbdToggleX(), btnY, hdr.kbdToggleW(), hdr.btnH());
        UiDraw.drawGlassButton(
                gui, hdr.kbdToggleX(), btnY, hdr.kbdToggleW(), hdr.btnH(),
                hdr.kbdToggleLabel(), IconId.KEYBINDS,
                hoverKbd, visualKeyboardVisible, false, mouseX, mouseY, theme, style
        );

        // Reset Globals button (focus index 0)
        boolean focusResetAll = bodyKbFocus && bodyFocusIndex == 0;
        boolean hoverResetAll = allowHover && UiDraw.isInside(mouseX, mouseY, hdr.resetX(), btnY, hdr.resetW(), hdr.btnH());
        UiDraw.drawGlassButton(
                gui, hdr.resetX(), btnY, hdr.resetW(), hdr.btnH(),
                innerW < 460.0f ? "Reset" : "Reset Globals", IconId.RESET,
                hoverResetAll || focusResetAll, false, false, mouseX, mouseY, theme, style
        );
        if (focusResetAll) {
            drawFocusRing(gui, hdr.resetX(), btnY, hdr.resetW(), hdr.btnH(),
                    CornerRadii.uniform(Math.min(theme.cornerRadius() * 0.85f, 9.0f)), theme, 1.0f);
        }

        curY += stripH + 8.0f;

        // Interactive Visual Keyboard + Selected Key Multi-Action Inspector
        if (visualKeyboardVisible) {
            float kbH = visualKeyboard.render(
                    gui, leftX, curY, innerW,
                    mouseX, mouseY, allowHover, elapsed,
                    listeningEntry != null,
                    listeningEntry != null ? listeningEntry.displayName() : null,
                    km, cachedVanillaKeys, cachedProfiles, theme, style
            );
            curY += kbH + 10.0f;
        } else {
            visualKeyboard.clearHoverState();
            curY += 2.0f;
        }

        float rowH = 30.0f;
        float rowGap = 5.0f;
        int multiCyan = 0xFF22D3EE;

        // 1. Multi-Action Keybinds section (when present)
        if (!filteredMulti.isEmpty()) {
            CpucFonts.drawKicker(gui, "MULTI-ACTION BINDS", leftX + 2.0f, curY, multiCyan, 0.70f);
            curY += 13.0f;

            for (MultiActionBinding multi : filteredMulti) {
                if (curY + rowH >= bodyY - 6.0f && curY <= bodyY + bodyH + 6.0f) {
                    int totalOnKey = multi.isBound()
                            ? cpucActionCountByKey.getOrDefault(multi.getKeyCode(), multi.getSteps().size())
                            : multi.getSteps().size();
                    String vanillaOverlap = multi.isBound()
                            ? findVanillaOverlapName(multi.getKeyCode(), multi.isMouseButton())
                            : null;
                    boolean hasVanilla = vanillaOverlap != null;
                    boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, leftX, curY, innerW, rowH);
                    boolean selectedInKbd = visualKeyboardVisible && multi.isBound()
                            && visualKeyboard.getSelectedKeyCode() == multi.getKeyCode();

                    CornerRadii r = CornerRadii.uniform(7.0f);
                    int border = hasVanilla
                            ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.72f)
                            : ColorMath.withAlphaF(selectedInKbd ? theme.accentPrimary() : multiCyan,
                            (selectedInKbd || hovered) ? 0.78f : 0.36f);
                    GlassRenderer.drawRoundedRect(
                            gui, leftX, curY, innerW, rowH, r,
                            ColorMath.withAlphaF(theme.glassBaseColor(), hovered ? 0.74f : 0.60f),
                            border, (hasVanilla || selectedInKbd) ? 1.05f : 0.9f
                    );
                    if (hovered) {
                        GlassRenderer.drawSpotlightBorder(gui, leftX, curY, innerW, rowH, r, mouseX, mouseY,
                                hasVanilla ? UiDraw.COLOR_AMBER : multiCyan, 0.78f);
                    }

                    // Right controls: [Key badge -> Inspect] [HOLD/TOGGLE] [× Delete]
                    float delS = 18.0f;
                    float modeW = 50.0f;
                    float keyW = 64.0f;
                    float ctrlY = curY + 6.0f;
                    float delX = leftX + innerW - delS - 7.0f;
                    float modeX = delX - modeW - 5.0f;
                    float keyX = modeX - keyW - 5.0f;

                    // Badges right of title
                    float badgeRight = keyX - 7.0f;
                    if (hasVanilla) {
                        String warnText = "! Vanilla: " + UiDraw.truncate(CpucFonts.Face.MONO, vanillaOverlap, 82.0f);
                        float warnW = CpucFonts.width(CpucFonts.Face.MONO, warnText) + 14.0f;
                        if (badgeRight - warnW > leftX + 110.0f) {
                            badgeRight -= warnW;
                            UiDraw.drawPillBadge(
                                    gui, badgeRight, curY + 7.5f, warnText, CpucFonts.Face.MONO,
                                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.18f),
                                    ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.72f),
                                    UiDraw.COLOR_AMBER, 15.0f
                            );
                            badgeRight -= 5.0f;
                        }
                    }

                    String multiPill = "MULTI \u00D7" + Math.max(1, totalOnKey);
                    float multiPillW = CpucFonts.width(CpucFonts.Face.MONO, multiPill) + 14.0f;
                    if (badgeRight - multiPillW > leftX + 80.0f) {
                        badgeRight -= multiPillW;
                        UiDraw.drawPillBadge(
                                gui, badgeRight, curY + 7.5f, multiPill, CpucFonts.Face.MONO,
                                ColorMath.withAlphaF(multiCyan, 0.16f),
                                ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.68f),
                                multiCyan, 15.0f
                        );
                        badgeRight -= 6.0f;
                    }

                    float nameX = leftX + 10.0f;
                    float availNameW = Math.max(40.0f, badgeRight - nameX);
                    String titleStr = UiDraw.truncate(CpucFonts.Face.UI_BOLD, multi.getName(), availNameW);
                    CpucFonts.drawUiBold(gui, titleStr, Math.round(nameX), Math.round(curY + 6.0f), theme.textPrimary());

                    String stepSummary = multi.getSteps().stream()
                            .map(s -> VisualKeyboardWidget.actionTypeBadge(s.type()) + " " + s.displayLabel())
                            .collect(Collectors.joining(" \u2022 "));
                    String clippedSteps = UiDraw.truncate(CpucFonts.Face.MONO, stepSummary, Math.max(40.0f, (keyX - nameX - 12.0f) / 0.72f));
                    CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, clippedSteps, nameX, curY + 18.0f, 0.72f, theme.textMuted());

                    // Keycap button (click selects key in Visual Keyboard Inspector)
                    String keyText = KeybindManager.getKeyDisplayName(multi.getKeyCode());
                    boolean hoverKey = allowHover && UiDraw.isInside(mouseX, mouseY, keyX, ctrlY, keyW, delS);
                    GlassRenderer.drawRoundedGradient(
                            gui, keyX, ctrlY, keyW, delS, CornerRadii.uniform(5.0f),
                            ColorMath.withAlphaF(theme.accentPrimary(), hoverKey ? 0.34f : 0.22f),
                            ColorMath.withAlphaF(theme.accentSecondary(), hoverKey ? 0.36f : 0.24f)
                    );
                    GlassRenderer.drawRoundedRect(
                            gui, keyX, ctrlY, keyW, delS, CornerRadii.uniform(5.0f),
                            0, ColorMath.withAlphaF(hoverKey ? theme.accentPrimary() : multiCyan, hoverKey ? 0.92f : 0.72f), 0.9f
                    );
                    CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, UiDraw.truncate(CpucFonts.Face.MONO, keyText, keyW - 6.0f),
                            keyX + keyW * 0.5f, ctrlY + 5.0f, 0.84f, theme.textPrimary(), false);

                    // HOLD / TOGGLE pill
                    boolean isHold = multi.getBindMode() == BindMode.HOLD;
                    boolean hoverMode = allowHover && UiDraw.isInside(mouseX, mouseY, modeX, ctrlY, modeW, delS);
                    GlassRenderer.drawRoundedRect(
                            gui, modeX, ctrlY, modeW, delS, CornerRadii.pill(delS),
                            ColorMath.withAlphaF(isHold ? theme.accentSecondary() : theme.glassBaseColor(), isHold ? 0.22f : 0.65f),
                            ColorMath.withAlphaF(isHold || hoverMode ? theme.accentSecondary() : 0xFFFFFFFF, isHold || hoverMode ? 0.75f : 0.18f),
                            0.85f
                    );
                    CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, isHold ? "HOLD" : "TOGGLE",
                            modeX + modeW * 0.5f, ctrlY + 5.0f, 0.78f,
                            isHold ? theme.accentSecondary() : theme.textSecondary(), false);

                    // Delete [×] button
                    boolean hoverDel = allowHover && UiDraw.isInside(mouseX, mouseY, delX, ctrlY, delS, delS);
                    GlassRenderer.drawRoundedRect(
                            gui, delX, ctrlY, delS, delS, CornerRadii.uniform(5.0f),
                            ColorMath.withAlphaF(hoverDel ? UiDraw.COLOR_CRIMSON : theme.glassBaseColor(), hoverDel ? 0.28f : 0.55f),
                            ColorMath.withAlphaF(hoverDel ? UiDraw.COLOR_CRIMSON : 0xFFFFFFFF, hoverDel ? 0.85f : 0.16f),
                            0.85f
                    );
                    GlassRenderer.drawProceduralIcon(gui, IconId.CLOSE, delX + 4.5f, ctrlY + 4.5f, delS - 9.0f,
                            hoverDel ? UiDraw.COLOR_CRIMSON : theme.textMuted());
                }
                curY += rowH + rowGap;
            }
            curY += 5.0f;
        }

        // 2. Global Controls + Module Binds
        boolean drewGlobalsHeader = false;
        boolean drewModulesHeader = false;

        for (int idx = 0; idx < filtered.size(); idx++) {
            KeybindManager.KeybindEntry entry = filtered.get(idx);
            if (entry.global() && !drewGlobalsHeader) {
                drewGlobalsHeader = true;
                CpucFonts.drawKicker(gui, "GLOBAL CONTROLS", leftX + 2.0f, curY, theme.accentPrimary(), 0.70f);
                curY += 13.0f;
            } else if (!entry.global() && !drewModulesHeader) {
                drewModulesHeader = true;
                curY += 5.0f;
                CpucFonts.drawKicker(gui, "MODULE BINDS", leftX + 2.0f, curY, theme.accentSecondary(), 0.70f);
                curY += 13.0f;
            }

            bodyItemTops.add((curY + scroll) - bodyY);
            bodyItemHeights.add(rowH);

            if (curY + rowH >= bodyY - 6.0f && curY <= bodyY + bodyH + 6.0f) {
                List<KeybindManager.KeyConflict> vanillaConflicts = vanillaConflictsByEntry.getOrDefault(entry.id(), List.of());
                boolean hasVanillaOverlap = !vanillaConflicts.isEmpty();
                int totalOnKey = entry.setting().isBound()
                        ? cpucActionCountByKey.getOrDefault(entry.setting().getKeyCode(), 0)
                        : 0;
                boolean isMultiShared = totalOnKey >= 2;
                boolean listening = listeningEntry != null && listeningEntry.id().equals(entry.id());
                boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, leftX, curY, innerW, rowH);
                boolean focused = bodyKbFocus && bodyFocusIndex == idx + 1;

                CornerRadii r = CornerRadii.uniform(7.0f);
                int border = listening ? theme.accentPrimary()
                        : (hasVanillaOverlap ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.72f)
                        : (isMultiShared ? ColorMath.withAlphaF(multiCyan, hovered ? 0.65f : 0.32f)
                        : ColorMath.withAlphaF(0xFFFFFFFF, hovered ? 0.28f : 0.12f)));
                GlassRenderer.drawRoundedRect(
                        gui, leftX, curY, innerW, rowH, r,
                        ColorMath.withAlphaF(theme.glassBaseColor(), (hovered || focused) ? 0.72f : 0.56f),
                        border, listening || hasVanillaOverlap ? 1.05f : 0.85f
                );
                if (hovered) {
                    GlassRenderer.drawSpotlightBorder(gui, leftX, curY, innerW, rowH, r, mouseX, mouseY,
                            hasVanillaOverlap ? UiDraw.COLOR_AMBER : (isMultiShared ? multiCyan : theme.accentPrimary()), 0.78f);
                }
                if (focused) {
                    drawFocusRing(gui, leftX, curY, innerW, rowH, r, theme, 1.0f);
                }

                // Right-side controls: [Keycap] [HOLD/TOGGLE] [Reset]
                float resetS = 18.0f;
                float modeW = 50.0f;
                float keyW = 64.0f;
                float ctrlY = curY + 6.0f;
                float rBtnX = leftX + innerW - resetS - 7.0f;
                float modeX = rBtnX - modeW - 5.0f;
                float keyX = modeX - keyW - 5.0f;

                // Badges positioned cleanly to the left of Keycap:
                // Amber warning STRICTLY for Vanilla overlap; Cyan/Emerald MULTI ×N for intentional shared CPUC keys
                float badgeRight = keyX - 7.0f;
                if (hasVanillaOverlap) {
                    KeybindManager.KeyConflict first = vanillaConflicts.get(0);
                    String otherName = "Vanilla: " + prettifyVanillaKey(first.otherName());
                    String warnText = "! " + UiDraw.truncate(CpucFonts.Face.MONO, otherName, Math.max(40.0f, keyX - (leftX + 120.0f)));
                    float warnW = CpucFonts.width(CpucFonts.Face.MONO, warnText) + 14.0f;
                    if (badgeRight - warnW > leftX + 95.0f) {
                        badgeRight -= warnW;
                        UiDraw.drawPillBadge(
                                gui, badgeRight, curY + 7.5f, warnText, CpucFonts.Face.MONO,
                                ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.18f),
                                ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.72f),
                                UiDraw.COLOR_AMBER, 15.0f
                        );
                        badgeRight -= 5.0f;
                    }
                }
                if (isMultiShared) {
                    String multiText = "MULTI \u00D7" + totalOnKey;
                    float multiW = CpucFonts.width(CpucFonts.Face.MONO, multiText) + 14.0f;
                    if (badgeRight - multiW > leftX + 85.0f) {
                        badgeRight -= multiW;
                        UiDraw.drawPillBadge(
                                gui, badgeRight, curY + 7.5f, multiText, CpucFonts.Face.MONO,
                                ColorMath.withAlphaF(multiCyan, 0.16f),
                                ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.68f),
                                multiCyan, 15.0f
                        );
                        badgeRight -= 6.0f;
                    }
                }

                // Left label + category
                float nameX = leftX + 10.0f;
                String nameStr = UiDraw.truncate(CpucFonts.Face.UI_BOLD, entry.displayName(), Math.max(40.0f, badgeRight - nameX - 4.0f));
                CpucFonts.drawUiBold(gui, nameStr, Math.round(nameX), Math.round(curY + 6.5f), theme.textPrimary());

                String catStr = entry.category().toUpperCase(Locale.ROOT);
                CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, catStr, nameX, curY + 18.0f, 0.74f, theme.textMuted());

                // Keycap button
                String keyText = listening
                        ? (((int) (elapsed * 3.0f) % 2 == 0) ? "PRESS..." : "...")
                        : KeybindManager.getKeyDisplayName(entry.setting().getKeyCode());
                boolean hoverKey = allowHover && UiDraw.isInside(mouseX, mouseY, keyX, ctrlY, keyW, resetS);
                GlassRenderer.drawRoundedRect(
                        gui, keyX, ctrlY, keyW, resetS, CornerRadii.uniform(5.0f),
                        ColorMath.withAlphaF(listening ? theme.accentPrimary() : theme.glassBaseColor(), listening ? 0.25f : 0.76f),
                        ColorMath.withAlphaF(listening || hoverKey ? theme.accentPrimary() : (isMultiShared ? multiCyan : 0xFFFFFFFF),
                                listening || hoverKey ? 0.88f : (isMultiShared ? 0.55f : 0.22f)),
                        listening ? 1.15f : 0.85f
                );
                CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, UiDraw.truncate(CpucFonts.Face.MONO, keyText, keyW - 6.0f),
                        keyX + keyW * 0.5f, ctrlY + 5.0f, 0.84f,
                        listening || entry.setting().isBound() ? theme.textPrimary() : theme.textMuted(), false);

                // HOLD / TOGGLE pill
                boolean isHold = entry.setting().getBindMode() == BindMode.HOLD;
                boolean hoverMode = allowHover && UiDraw.isInside(mouseX, mouseY, modeX, ctrlY, modeW, resetS);
                GlassRenderer.drawRoundedRect(
                        gui, modeX, ctrlY, modeW, resetS, CornerRadii.pill(resetS),
                        ColorMath.withAlphaF(isHold ? theme.accentSecondary() : theme.glassBaseColor(), isHold ? 0.22f : 0.65f),
                        ColorMath.withAlphaF(isHold || hoverMode ? theme.accentSecondary() : 0xFFFFFFFF, isHold || hoverMode ? 0.75f : 0.18f),
                        0.85f
                );
                CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, isHold ? "HOLD" : "TOGGLE",
                        modeX + modeW * 0.5f, ctrlY + 5.0f, 0.78f,
                        isHold ? theme.accentSecondary() : theme.textSecondary(), false);

                // Reset icon button
                boolean hoverReset = allowHover && UiDraw.isInside(mouseX, mouseY, rBtnX, ctrlY, resetS, resetS);
                GlassRenderer.drawRoundedRect(
                        gui, rBtnX, ctrlY, resetS, resetS, CornerRadii.uniform(5.0f),
                        ColorMath.withAlphaF(theme.glassBaseColor(), hoverReset ? 0.84f : 0.55f),
                        ColorMath.withAlphaF(hoverReset ? theme.accentPrimary() : 0xFFFFFFFF, hoverReset ? 0.75f : 0.16f),
                        0.85f
                );
                GlassRenderer.drawProceduralIcon(gui, IconId.RESET, rBtnX + 4.0f, ctrlY + 4.0f, resetS - 8.0f,
                        hoverReset ? theme.accentPrimary() : theme.textMuted());
            }
            curY += rowH + rowGap;
        }

        float totalH = (curY + scroll) - bodyY + 8.0f;
        maxScroll = Math.max(0.0f, totalH - bodyH);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);
    }

    private void renderProfilesBody(
            GuiGraphicsExtractor gui,
            float scroll,
            int mouseX, int mouseY,
            boolean allowHover,
            float dt, float elapsed,
            Theme theme, GlassStyle style
    ) {
        bodyItemTops.clear();
        bodyItemHeights.clear();
        boolean bodyKbFocus = !themePicker.isVisible() && !settingsDrawer.isOpen() && focusZone == FocusZone.MODULES;

        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        float leftX = bodyX;
        float innerW = bodyW - 10.0f;
        float curY = bodyY + 4.0f - scroll;

        // 1. Client Preferences glass card (focus indices 0, 1, 2)
        CpucFonts.drawKicker(gui, "CLIENT PREFERENCES", leftX + 2.0f, curY, theme.accentPrimary(), 0.70f);
        curY += 13.0f;

        float prefCardH = 88.0f;
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, innerW, prefCardH, CornerRadii.uniform(theme.cornerRadius()),
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.58f),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.14f), 0.9f
        );

        bodyItemTops.add((curY + 4.0f + scroll) - bodyY);
        bodyItemHeights.add(25.0f);
        if (bodyKbFocus && bodyFocusIndex == 0) {
            drawFocusRing(gui, leftX + 5.0f, curY + 4.0f, innerW - 10.0f, 25.0f, CornerRadii.uniform(6.0f), theme, 1.0f);
        }
        drawPrefRow(gui, leftX + 12.0f, curY + 8.0f, innerW - 24.0f, "Borderless Fullscreen",
                "Instant alt-tab undecorated monitor fullscreen", "pref_borderless",
                pm.isBorderlessFullscreen(), dt, theme, style);

        bodyItemTops.add((curY + 31.0f + scroll) - bodyY);
        bodyItemHeights.add(25.0f);
        if (bodyKbFocus && bodyFocusIndex == 1) {
            drawFocusRing(gui, leftX + 5.0f, curY + 31.0f, innerW - 10.0f, 25.0f, CornerRadii.uniform(6.0f), theme, 1.0f);
        }
        drawPrefRow(gui, leftX + 12.0f, curY + 35.0f, innerW - 24.0f, "Custom Title Screen",
                "Use CPUC's Prismatic Precision Title & Pause menus", "pref_title",
                pm.isCustomTitleScreen(), dt, theme, style);

        bodyItemTops.add((curY + 58.0f + scroll) - bodyY);
        bodyItemHeights.add(25.0f);
        if (bodyKbFocus && bodyFocusIndex == 2) {
            drawFocusRing(gui, leftX + 5.0f, curY + 58.0f, innerW - 10.0f, 25.0f, CornerRadii.uniform(6.0f), theme, 1.0f);
        }
        drawPrefRow(gui, leftX + 12.0f, curY + 62.0f, innerW - 24.0f, "Tactile UI Sounds",
                "Crisp micro-click feedback on UI toggles & snaps", "pref_sounds",
                pm.isTactileUiSounds(), dt, theme, style);

        curY += prefCardH + 12.0f;

        // 2. Create & CPUC1: Share Code bar (focus indices 3: input, 4: Create, 5: Copy, 6: Import)
        CpucFonts.drawKicker(gui, "CREATE & SHARE (CPUC1:)", leftX + 2.0f, curY, theme.accentSecondary(), 0.70f);
        curY += 13.0f;

        float barH = 26.0f;
        float btnGap = 6.0f;
        boolean twoRowShare = innerW < 395.0f;
        float createW = 66.0f;
        float copyW = twoRowShare ? (innerW - btnGap) * 0.5f : 104.0f;
        float importW = twoRowShare ? (innerW - btnGap) * 0.5f : 104.0f;
        float inputW = twoRowShare
                ? Math.max(80.0f, innerW - createW - btnGap)
                : Math.max(96.0f, innerW - copyW - importW - createW - btnGap * 3.0f);

        // New profile name input (focus index 3)
        bodyItemTops.add((curY + scroll) - bodyY);
        bodyItemHeights.add(barH);
        CornerRadii inR = CornerRadii.uniform(6.0f);
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, inputW, barH, inR,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.78f),
                newProfileFocused ? ColorMath.withAlphaF(theme.accentPrimary(), 0.90f) : ColorMath.withAlphaF(0xFFFFFFFF, 0.18f),
                newProfileFocused ? 1.1f : 0.85f
        );
        if (bodyKbFocus && bodyFocusIndex == 3) {
            drawFocusRing(gui, leftX, curY, inputW, barH, inR, theme, 1.0f);
        }
        boolean hasName = !newProfileInput.isEmpty();
        String shownName = UiDraw.truncate(CpucFonts.Face.UI, hasName ? newProfileInput : "New profile name...", inputW - 14.0f);
        CpucFonts.drawUi(gui, shownName, Math.round(leftX + 8.0f), Math.round(curY + 8.5f),
                hasName ? theme.textPrimary() : theme.textMuted());
        if (newProfileFocused && ((int) (elapsed * 2.4f) % 2 == 0)) {
            float cx = leftX + 8.0f + (hasName ? CpucFonts.width(CpucFonts.Face.UI, shownName) : 0.0f);
            GlassRenderer.drawRoundedRect(gui, cx + 1.0f, curY + 6.0f, 1.2f, barH - 12.0f, 0.5f, theme.accentPrimary());
        }

        float createX = leftX + inputW + btnGap;
        float shareY = twoRowShare ? (curY + barH + btnGap) : curY;
        float copyX = twoRowShare ? leftX : (createX + createW + btnGap);
        float importX = copyX + copyW + btnGap;
        CornerRadii btnR = CornerRadii.uniform(Math.min(theme.cornerRadius() * 0.85f, barH * 0.45f));

        bodyItemTops.add((curY + scroll) - bodyY);
        bodyItemHeights.add(barH);
        boolean fCreate = bodyKbFocus && bodyFocusIndex == 4;
        UiDraw.drawGlassButton(gui, createX, curY, createW, barH, "Create", null,
                fCreate || (allowHover && UiDraw.isInside(mouseX, mouseY, createX, curY, createW, barH)),
                true, false, mouseX, mouseY, theme, style);
        if (fCreate) {
            drawFocusRing(gui, createX, curY, createW, barH, btnR, theme, 1.0f);
        }

        bodyItemTops.add((shareY + scroll) - bodyY);
        bodyItemHeights.add(barH);
        boolean fCopy = bodyKbFocus && bodyFocusIndex == 5;
        UiDraw.drawGlassButton(gui, copyX, shareY, copyW, barH, "Copy CPUC1:", IconId.PROFILES,
                fCopy || (allowHover && UiDraw.isInside(mouseX, mouseY, copyX, shareY, copyW, barH)),
                false, false, mouseX, mouseY, theme, style);
        if (fCopy) {
            drawFocusRing(gui, copyX, shareY, copyW, barH, btnR, theme, 1.0f);
        }

        bodyItemTops.add((shareY + scroll) - bodyY);
        bodyItemHeights.add(barH);
        boolean fImport = bodyKbFocus && bodyFocusIndex == 6;
        UiDraw.drawGlassButton(gui, importX, shareY, importW, barH, "Import Code", IconId.CRYSTAL,
                fImport || (allowHover && UiDraw.isInside(mouseX, mouseY, importX, shareY, importW, barH)),
                false, false, mouseX, mouseY, theme, style);
        if (fImport) {
            drawFocusRing(gui, importX, shareY, importW, barH, btnR, theme, 1.0f);
        }

        curY = shareY + barH + 14.0f;

        // 3. Saved Profiles list (focus indices 7..7+size-1)
        String activeName = pm.getActiveProfileName();
        CpucFonts.drawKicker(gui, "SAVED PROFILES (" + cachedProfiles.size() + ")", leftX + 2.0f, curY, theme.textMuted(), 0.70f);
        curY += 13.0f;

        float rowH = 34.0f;
        float rowGap = 6.0f;
        for (int pi = 0; pi < cachedProfiles.size(); pi++) {
            String profileName = cachedProfiles.get(pi);
            bodyItemTops.add((curY + scroll) - bodyY);
            bodyItemHeights.add(rowH);

            boolean isActive = profileName.equalsIgnoreCase(activeName);
            boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, leftX, curY, innerW, rowH);
            boolean focused = bodyKbFocus && bodyFocusIndex == 7 + pi;
            CornerRadii r = CornerRadii.uniform(7.0f);
            GlassRenderer.drawRoundedRect(
                    gui, leftX, curY, innerW, rowH, r,
                    ColorMath.withAlphaF(theme.glassBaseColor(), isActive ? 0.74f : ((hovered || focused) ? 0.68f : 0.54f)),
                    isActive ? ColorMath.withAlphaF(theme.accentPrimary(), 0.80f) : ColorMath.withAlphaF(0xFFFFFFFF, hovered ? 0.28f : 0.12f),
                    isActive ? 1.1f : 0.85f
            );
            if (hovered) {
                GlassRenderer.drawSpotlightBorder(gui, leftX, curY, innerW, rowH, r, mouseX, mouseY, theme.accentPrimary(), 0.78f);
            }
            if (focused) {
                drawFocusRing(gui, leftX, curY, innerW, rowH, r, theme, 1.0f);
            }

            float nx = leftX + 12.0f;
            if (isActive) {
                GlassRenderer.drawDiamondAccent(gui, nx + 2.5f, curY + rowH * 0.5f, 6.0f, theme.accentPrimary());
                nx += 11.0f;
            }
            CpucFonts.drawDisplayBold(gui, UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, profileName, 170.0f),
                    Math.round(nx), Math.round(curY + 12.0f), isActive ? theme.textPrimary() : theme.textSecondary());

            // Action buttons on right: [Switch/Active] [Duplicate] [Copy] [Delete]
            float bH = 20.0f;
            float bY = curY + (rowH - bH) * 0.5f;
            float delW = 54.0f;
            float dupW = 66.0f;
            float swW = 58.0f;
            float delX = leftX + innerW - delW - 8.0f;
            float dupX = delX - dupW - 5.0f;
            float swX = dupX - swW - 5.0f;

            UiDraw.drawGlassButton(gui, swX, bY, swW, bH, isActive ? "Active" : "Switch", null,
                    allowHover && UiDraw.isInside(mouseX, mouseY, swX, bY, swW, bH),
                    isActive, false, mouseX, mouseY, theme, style);
            UiDraw.drawGlassButton(gui, dupX, bY, dupW, bH, "Duplicate", null,
                    allowHover && UiDraw.isInside(mouseX, mouseY, dupX, bY, dupW, bH),
                    false, false, mouseX, mouseY, theme, style);
            UiDraw.drawGlassButton(gui, delX, bY, delW, bH, "Delete", null,
                    allowHover && UiDraw.isInside(mouseX, mouseY, delX, bY, delW, bH),
                    false, true, mouseX, mouseY, theme, style);

            curY += rowH + rowGap;
        }

        float totalH = (curY + scroll) - bodyY + 10.0f;
        maxScroll = Math.max(0.0f, totalH - bodyH);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);
    }

    private void drawPrefRow(
            GuiGraphicsExtractor gui,
            float x, float y, float w,
            String title, String subtitle, String key,
            boolean enabled, float dt,
            Theme theme, GlassStyle style
    ) {
        CpucFonts.drawUiBold(gui, title, Math.round(x), Math.round(y), theme.textPrimary());
        CpucFonts.drawScaled(gui, CpucFonts.Face.UI, subtitle, x, y + 10.5f, 0.82f, theme.textMuted());

        SpringFloat sp = prefToggleSprings.computeIfAbsent(
                key, k -> SpringFloat.of(enabled ? 1.0f : 0.0f, 520.0f, 38.0f));
        sp.setTarget(enabled ? 1.0f : 0.0f);
        GlassRenderer.drawToggleSwitch(gui, x + w - 30.0f, y + 3.0f, 30.0f, 15.0f, sp.update(dt), style);
    }

    private static void drawHoverTooltip(GuiGraphicsExtractor gui, float x, float centerY, String text, Theme theme) {
        float w = CpucFonts.width(CpucFonts.Face.UI_BOLD, text) + 16.0f;
        float h = 20.0f;
        float y = centerY - h * 0.5f;
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, CornerRadii.uniform(6.0f),
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.92f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.65f),
                0.9f
        );
        CpucFonts.drawUiBold(gui, text, Math.round(x + 8.0f), Math.round(y + 5.5f), theme.textPrimary());
    }

    private static List<String> wrapLines(CpucFonts.Face face, String text, float maxWidth, int maxLines) {
        if (text == null || text.isBlank() || maxWidth <= 8.0f || maxLines <= 0) {
            return List.of();
        }
        String trimmed = text.trim();
        if (CpucFonts.width(face, trimmed) <= maxWidth) {
            return List.of(trimmed);
        }
        List<String> lines = new ArrayList<>(maxLines);
        String[] words = trimmed.split("\\s+");
        StringBuilder current = new StringBuilder();
        int idx = 0;

        while (idx < words.length && lines.size() < maxLines) {
            String word = words[idx];
            boolean isLastLine = (lines.size() == maxLines - 1);
            if (isLastLine) {
                StringBuilder rest = new StringBuilder();
                if (!current.isEmpty()) {
                    rest.append(current).append(' ');
                }
                for (int j = idx; j < words.length; j++) {
                    if (j > idx) {
                        rest.append(' ');
                    }
                    rest.append(words[j]);
                }
                lines.add(UiDraw.truncate(face, rest.toString(), maxWidth));
                return lines;
            }

            String candidate = current.isEmpty() ? word : current + " " + word;
            if (CpucFonts.width(face, candidate) <= maxWidth) {
                current.setLength(0);
                current.append(candidate);
                idx++;
            } else if (current.isEmpty()) {
                lines.add(UiDraw.truncate(face, word, maxWidth));
                idx++;
            } else {
                lines.add(current.toString());
                current.setLength(0);
            }
        }
        if (!current.isEmpty() && lines.size() < maxLines) {
            lines.add(UiDraw.truncate(face, current.toString(), maxWidth));
        }
        return lines;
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
    // Input Handling (MC 26.2 MouseButtonEvent / KeyEvent / CharacterEvent)
    // -------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        focusZone = FocusZone.NONE;
        if (themePicker.isVisible() && themePicker.mouseClicked(event)) {
            return true;
        }
        if (settingsDrawer.isOpen() && settingsDrawer.mouseClicked(event)) {
            refreshConflicts();
            return true;
        }

        double mx = event.x();
        double my = event.y();

        // Keybind listener capture: Direct Rebind via Visual Keyboard keycap click OR live mouse button capture
        if (viewMode == ViewMode.KEYBINDS && listeningEntry != null) {
            if (event.button() == 0 && visualKeyboardVisible
                    && UiDraw.isInside(mx, my, bodyX, bodyY, bodyW, bodyH)) {
                int hitKey = visualKeyboard.hitTestKeycap(mx, my);
                if (hitKey != KeybindSetting.UNBOUND) {
                    String boundName = listeningEntry.displayName();
                    listeningEntry.setting().set(hitKey);
                    listeningEntry = null;
                    refreshConflicts();
                    CpucClient.getInstance().saveActiveProfileQuietly();
                    CpucClient.getInstance().playTactileClick(1.30f);
                    showToast("Bound " + boundName + " to " + KeybindManager.getKeyDisplayName(hitKey), false);
                    return true;
                }
            }
            if (event.button() >= 0 && event.button() <= KeybindSetting.MAX_MOUSE_BUTTON
                    && UiDraw.isInside(mx, my, shellX, shellY, shellW, shellH)) {
                listeningEntry.setting().set(event.button());
                listeningEntry = null;
                refreshConflicts();
                CpucClient.getInstance().saveActiveProfileQuietly();
                CpucClient.getInstance().playTactileClick(1.30f);
                return true;
            }
            listeningEntry = null;
        }

        // Reset focus flags before checking targeted fields
        searchFocused = false;
        newProfileFocused = false;
        if (!UiDraw.isInside(mx, my, bodyX, bodyY, bodyW, bodyH)) {
            visualKeyboard.clearPickerSearchFocus();
        }

        // 1. Header controls
        if (event.button() == 0) {
            if (UiDraw.isInside(mx, my, safePillX, safePillY, safePillW, safePillH)) {
                toggleSafeMode();
                return true;
            }
            if (UiDraw.isInside(mx, my, searchBoxX, searchBoxY, searchBoxW, searchBoxH)) {
                if (!searchQuery.isEmpty() && mx >= searchBoxX + searchBoxW - 22.0f) {
                    searchQuery = "";
                    resetScrollAndCascade();
                } else {
                    searchFocused = true;
                }
                CpucClient.getInstance().playTactileClick(1.15f);
                return true;
            }
        }

        // 2. Left icon rail
        if (event.button() == 0 && UiDraw.isInside(mx, my, shellX, shellY, RAIL_W, shellH)) {
            float btnX = shellX + (RAIL_W - railBtnSize) * 0.5f;
            Category[] categories = Category.values();
            for (int i = 0; i < categories.length; i++) {
                float y = railCatStartY + i * railCatPitch;
                if (UiDraw.isInside(mx, my, btnX - 4.0f, y - 2.0f, railBtnSize + 8.0f, railBtnSize + 4.0f)) {
                    selectCategory(categories[i]);
                    CpucClient.getInstance().playTactileClick(1.22f);
                    return true;
                }
            }
            for (int i = 0; i < 5; i++) {
                float y = railUtilStartY + i * railUtilPitch;
                if (UiDraw.isInside(mx, my, btnX - 4.0f, y - 2.0f, railBtnSize + 8.0f, railBtnSize + 4.0f)) {
                    handleUtilityRailClick(i);
                    return true;
                }
            }
            return true;
        }

        // 3. Main scissored body
        if (UiDraw.isInside(mx, my, bodyX, bodyY, bodyW, bodyH)) {
            float scroll = scrollSpring.getValue();
            if (viewMode == ViewMode.MODULES) {
                return handleModulesClick(mx, my, event.button(), scroll);
            } else if (viewMode == ViewMode.KEYBINDS) {
                return handleKeybindsClick(mx, my, event.button(), scroll);
            } else if (viewMode == ViewMode.PROFILES) {
                return handleProfilesClick(mx, my, event.button(), scroll);
            }
        }

        return super.mouseClicked(event, doubleClick);
    }

    private void handleUtilityRailClick(int idx) {
        CpucClient client = CpucClient.getInstance();
        switch (idx) {
            case 0 -> {
                selectKeybindsTab();
                client.playTactileClick(1.20f);
            }
            case 1 -> {
                selectProfilesTab();
                client.playTactileClick(1.20f);
            }
            case 2 -> {
                client.playTactileClick(1.25f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new HudEditorScreen(this));
                }
            }
            case 3 -> {
                themePicker.toggle();
                client.playTactileClick(1.24f);
            }
            case 4 -> {
                AssetOverrideManager.getInstance().reloadAssets();
                client.playTactileClick(1.30f);
                showToast("Reloaded hot-swap PNG assets", false);
            }
            default -> {
            }
        }
    }

    private boolean handleModulesClick(double mx, double my, int button, float scroll) {
        float modulesStartY = 4.0f;
        if (isTrainingDashboardActive()) {
            HotkeyAnchorDrillModule hotkeyDrill = getHotkeyDrillModule();
            ReTotemTrainerModule reTotem = getReTotemModule();
            boolean anyRunning = (hotkeyDrill != null && hotkeyDrill.isDrillRunning())
                    || (reTotem != null && reTotem.isDrillActive());
            TrainingLabLayout layout = computeTrainingLabLayout(hotkeyDrill, anyRunning);
            modulesStartY = layout.modulesGridTop();

            if (button == 0) {
                float headerScreenY = bodyY + layout.headerY() - scroll;
                if (UiDraw.isInside(mx, my, layout.resetPillX(), headerScreenY, layout.resetPillW(), layout.pillH())) {
                    TrainingStatsStore.getInstance().clearPbs();
                    CpucClient.getInstance().playTactileClick(0.95f);
                    showToast("Cleared all Training Personal Bests", false);
                    return true;
                }
                if (UiDraw.isInside(mx, my, layout.modePillX(), headerScreenY, layout.modePillW(), layout.pillH())) {
                    if (hotkeyDrill != null) {
                        HotkeyAnchorDrillModule.VerifyMode next =
                                hotkeyDrill.getVerifyMode() == HotkeyAnchorDrillModule.VerifyMode.KEY_ONLY
                                        ? HotkeyAnchorDrillModule.VerifyMode.FULL_ACTION
                                        : HotkeyAnchorDrillModule.VerifyMode.KEY_ONLY;
                        hotkeyDrill.setVerifyMode(next);
                        CpucClient.getInstance().saveActiveProfileQuietly();
                        CpucClient.getInstance().playTactileClick(1.22f);
                        showToast("Drill Mode: " + next.displayName(), false);
                    }
                    return true;
                }
                for (int i = 0; i < layout.drillBtnCount(); i++) {
                    float bx = layout.drillBtnX(i);
                    float by = bodyY + layout.drillBtnY(i) - scroll;
                    if (UiDraw.isInside(mx, my, bx, by, layout.btnW(), layout.btnH())) {
                        handleTrainingDrillButtonClick(i);
                        return true;
                    }
                }
            }
        }

        List<Module> modules = getDisplayedModules();
        int cols = moduleGridColumns();
        float gap = cols == 1 ? 9.0f : 11.0f;
        float gridW = bodyW - 8.0f;
        float cardW = cols == 1 ? gridW : (gridW - gap) * 0.5f;
        float cardH = 84.0f;
        boolean narrowCard = cardW < 195.0f;
        float pad = narrowCard ? 9.0f : 11.0f;
        float gearSize = narrowCard ? 16.5f : 18.0f;

        for (int i = 0; i < modules.size(); i++) {
            Module module = modules.get(i);
            int col = i % cols;
            int row = i / cols;
            float cx = bodyX + col * (cardW + gap);
            float cy = bodyY + modulesStartY + row * (cardH + gap) - scroll;

            if (UiDraw.isInside(mx, my, cx, cy, cardW, cardH)) {
                float gearX = cx + cardW - pad - gearSize;
                float gearY = cy + cardH - (narrowCard ? 23.5f : 25.0f);

                if (button == 1 || UiDraw.isInside(mx, my, gearX - 3.0f, gearY - 3.0f, gearSize + 6.0f, gearSize + 6.0f)) {
                    settingsDrawer.openFor(module);
                    CpucClient.getInstance().playTactileClick(1.20f);
                    return true;
                }
                if (button == 0) {
                    module.toggle();
                    CpucClient.getInstance().markHudLayoutDirty();
                    CpucClient.getInstance().playTactileClick(module.isEnabled() ? 1.28f : 0.98f);
                    return true;
                }
            }
        }
        return false;
    }

    private void handleTrainingDrillButtonClick(int index) {
        switch (index) {
            case 0 -> launchHotkeyDrill(HotkeyAnchorDrillModule.DrillMode.ANCHOR_SPAM, "Anchor Spam");
            case 1 -> launchHotkeyDrill(HotkeyAnchorDrillModule.DrillMode.CRYSTAL_DOUBLE_TAP, "Crystal 2x");
            case 2 -> launchHotkeyDrill(HotkeyAnchorDrillModule.DrillMode.RE_TOTEM_FLOW, "Re-Totem Flow");
            case 3 -> launchHotkeyDrill(HotkeyAnchorDrillModule.DrillMode.MIXED_CPVP, "Mixed CPvP");
            case 4 -> launchFlashReflexDrill();
            case 5 -> stopActiveDrills();
            default -> {
            }
        }
    }

    private void launchHotkeyDrill(HotkeyAnchorDrillModule.DrillMode mode, String label) {
        HotkeyAnchorDrillModule drill = getHotkeyDrillModule();
        if (drill == null) {
            showToast("Hotkey Drill module unavailable", true);
            return;
        }
        ReTotemTrainerModule reTotem = getReTotemModule();
        if (reTotem != null && reTotem.isDrillActive()) {
            reTotem.stopFlashDrill();
        }
        drill.startDrill(mode);
        CpucClient.getInstance().markHudLayoutDirty();
        CpucClient.getInstance().playTactileClick(1.28f);
        showToast("Started " + label + " drill", false);
        if (isInWorld()) {
            CpucClient.getInstance().saveActiveProfileQuietly();
            this.minecraft.gui.setScreen(null);
        }
    }

    private void launchFlashReflexDrill() {
        ReTotemTrainerModule reTotem = getReTotemModule();
        if (reTotem == null) {
            showToast("Re-Totem Trainer module unavailable", true);
            return;
        }
        HotkeyAnchorDrillModule drill = getHotkeyDrillModule();
        if (drill != null && drill.isDrillRunning()) {
            drill.stopDrill();
        }
        reTotem.startFlashDrill();
        CpucClient.getInstance().markHudLayoutDirty();
        CpucClient.getInstance().playTactileClick(1.28f);
        showToast("Started Flash Reflex drill", false);
        if (isInWorld()) {
            CpucClient.getInstance().saveActiveProfileQuietly();
            this.minecraft.gui.setScreen(null);
        }
    }

    private void stopActiveDrills() {
        HotkeyAnchorDrillModule drill = getHotkeyDrillModule();
        if (drill != null && drill.isDrillRunning()) {
            drill.stopDrill();
        }
        ReTotemTrainerModule reTotem = getReTotemModule();
        if (reTotem != null && reTotem.isDrillActive()) {
            reTotem.stopFlashDrill();
        }
        CpucClient.getInstance().markHudLayoutDirty();
        CpucClient.getInstance().playTactileClick(0.96f);
        showToast("Stopped active drill", false);
    }

    private boolean handleKeybindsClick(double mx, double my, int button, float scroll) {
        CpucClient client = CpucClient.getInstance();
        KeybindManager km = client.keybindManager();
        float leftX = bodyX;
        float innerW = bodyW - 10.0f;
        float curY = bodyY + 4.0f - scroll;

        KeybindsHeaderLayout hdr = computeKeybindsHeaderLayout(leftX, innerW);
        float btnY = curY + hdr.btnY();
        if (button == 0 && UiDraw.isInside(mx, my, hdr.kbdToggleX(), btnY, hdr.kbdToggleW(), hdr.btnH())) {
            visualKeyboardVisible = !visualKeyboardVisible;
            if (!visualKeyboardVisible) {
                visualKeyboard.clearPickerSearchFocus();
                visualKeyboard.clearHoverState();
            }
            client.playTactileClick(visualKeyboardVisible ? 1.22f : 0.98f);
            return true;
        }
        if (button == 0 && UiDraw.isInside(mx, my, hdr.resetX(), btnY, hdr.resetW(), hdr.btnH())) {
            km.resetGlobalsToDefaults();
            refreshConflicts();
            client.saveActiveProfileQuietly();
            client.playTactileClick(1.10f);
            showToast("Reset global keybinds to defaults", false);
            return true;
        }
        curY += hdr.stripH() + 8.0f;

        if (visualKeyboardVisible) {
            float kbH = visualKeyboard.computeTotalHeight(innerW, km, cachedVanillaKeys, cachedProfiles);
            if (UiDraw.isInside(mx, my, leftX, curY, innerW, kbH)) {
                return visualKeyboard.mouseClicked(
                        mx, my, button,
                        leftX, curY, innerW,
                        km, cachedVanillaKeys, cachedProfiles, visualKeyboardCallbacks
                );
            }
            curY += kbH + 10.0f;
        } else {
            curY += 2.0f;
        }

        visualKeyboard.clearPickerSearchFocus();

        float rowH = 30.0f;
        float rowGap = 5.0f;

        // 1. Multi-Action Keybinds rows
        List<MultiActionBinding> filteredMulti = getFilteredMultiBindings();
        if (!filteredMulti.isEmpty()) {
            curY += 13.0f;
            for (MultiActionBinding multi : filteredMulti) {
                if (UiDraw.isInside(mx, my, leftX, curY, innerW, rowH)) {
                    float delS = 18.0f;
                    float modeW = 50.0f;
                    float keyW = 64.0f;
                    float ctrlY = curY + 6.0f;
                    float delX = leftX + innerW - delS - 7.0f;
                    float modeX = delX - modeW - 5.0f;
                    float keyX = modeX - keyW - 5.0f;

                    if (button == 0 && UiDraw.isInside(mx, my, delX, ctrlY, delS, delS)) {
                        km.removeMultiBinding(multi.getId());
                        refreshConflicts();
                        client.saveActiveProfileQuietly();
                        client.playTactileClick(0.95f);
                        showToast("Removed multi-bind " + multi.getName(), false);
                        return true;
                    }
                    if (button == 0 && UiDraw.isInside(mx, my, modeX, ctrlY, modeW, delS)) {
                        multi.setBindMode(multi.getBindMode() == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD);
                        client.saveActiveProfileQuietly();
                        client.playTactileClick(1.18f);
                        return true;
                    }
                    if (button == 0 && (UiDraw.isInside(mx, my, keyX, ctrlY, keyW, delS) || multi.isBound())) {
                        if (multi.isBound()) {
                            visualKeyboardVisible = true;
                            visualKeyboard.selectKey(multi.getKeyCode());
                            targetScroll = 0.0f;
                            client.playTactileClick(1.22f);
                        }
                        return true;
                    }
                    return true;
                }
                curY += rowH + rowGap;
            }
            curY += 5.0f;
        }

        // 2. Global + Module Keybind rows
        List<KeybindManager.KeybindEntry> filtered = getFilteredKeybindEntries();
        boolean drewGlobalsHeader = false;
        boolean drewModulesHeader = false;

        for (KeybindManager.KeybindEntry entry : filtered) {
            if (entry.global() && !drewGlobalsHeader) {
                drewGlobalsHeader = true;
                curY += 13.0f;
            } else if (!entry.global() && !drewModulesHeader) {
                drewModulesHeader = true;
                curY += 18.0f;
            }

            if (UiDraw.isInside(mx, my, leftX, curY, innerW, rowH)) {
                float resetS = 18.0f;
                float modeW = 50.0f;
                float keyW = 64.0f;
                float ctrlY = curY + 6.0f;
                float rBtnX = leftX + innerW - resetS - 7.0f;
                float modeX = rBtnX - modeW - 5.0f;
                float keyX = modeX - keyW - 5.0f;

                if (UiDraw.isInside(mx, my, keyX, ctrlY, keyW, resetS)) {
                    if (button == 1) {
                        entry.setting().unbind();
                        listeningEntry = null;
                        refreshConflicts();
                        client.saveActiveProfileQuietly();
                        client.playTactileClick(0.95f);
                    } else if (button == 0) {
                        listeningEntry = entry;
                        client.playTactileClick(1.22f);
                    }
                    return true;
                }
                if (button == 0 && UiDraw.isInside(mx, my, modeX, ctrlY, modeW, resetS)) {
                    entry.setting().setBindMode(entry.setting().getBindMode() == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD);
                    client.saveActiveProfileQuietly();
                    client.playTactileClick(1.18f);
                    return true;
                }
                if (button == 0 && UiDraw.isInside(mx, my, rBtnX, ctrlY, resetS, resetS)) {
                    entry.setting().reset();
                    refreshConflicts();
                    client.saveActiveProfileQuietly();
                    client.playTactileClick(1.10f);
                    return true;
                }
                return true;
            }
            curY += rowH + rowGap;
        }
        return false;
    }

    private boolean handleProfilesClick(double mx, double my, int button, float scroll) {
        if (button != 0) {
            return false;
        }
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        float leftX = bodyX;
        float innerW = bodyW - 10.0f;
        float curY = bodyY + 4.0f - scroll;

        // 1. Preferences toggles
        curY += 13.0f;
        if (UiDraw.isInside(mx, my, leftX, curY + 4.0f, innerW, 25.0f)) {
            toggleBorderlessPref();
            return true;
        }
        if (UiDraw.isInside(mx, my, leftX, curY + 31.0f, innerW, 25.0f)) {
            toggleTitleScreenPref();
            return true;
        }
        if (UiDraw.isInside(mx, my, leftX, curY + 58.0f, innerW, 25.0f)) {
            toggleTactileSoundsPref();
            return true;
        }

        curY += 88.0f + 12.0f + 13.0f;

        // 2. Create & CPUC1: Share Code bar (responsive 1-row or 2-row layout)
        float barH = 26.0f;
        float btnGap = 6.0f;
        boolean twoRowShare = innerW < 395.0f;
        float createW = 66.0f;
        float copyW = twoRowShare ? (innerW - btnGap) * 0.5f : 104.0f;
        float importW = twoRowShare ? (innerW - btnGap) * 0.5f : 104.0f;
        float inputW = twoRowShare
                ? Math.max(80.0f, innerW - createW - btnGap)
                : Math.max(96.0f, innerW - copyW - importW - createW - btnGap * 3.0f);
        float createX = leftX + inputW + btnGap;
        float shareY = twoRowShare ? (curY + barH + btnGap) : curY;
        float copyX = twoRowShare ? leftX : (createX + createW + btnGap);
        float importX = copyX + copyW + btnGap;

        if (UiDraw.isInside(mx, my, leftX, curY, inputW, barH)) {
            newProfileFocused = true;
            client.playTactileClick(1.15f);
            return true;
        }
        if (UiDraw.isInside(mx, my, createX, curY, createW, barH)) {
            createNewProfile();
            return true;
        }
        if (UiDraw.isInside(mx, my, copyX, shareY, copyW, barH)) {
            exportShareCode();
            return true;
        }
        if (UiDraw.isInside(mx, my, importX, shareY, importW, barH)) {
            importShareCode();
            return true;
        }

        curY = shareY + barH + 14.0f + 13.0f;

        // 3. Saved Profiles list
        float rowH = 34.0f;
        float rowGap = 6.0f;
        for (String profileName : cachedProfiles) {
            if (UiDraw.isInside(mx, my, leftX, curY, innerW, rowH)) {
                float bH = 20.0f;
                float bY = curY + (rowH - bH) * 0.5f;
                float delW = 54.0f;
                float dupW = 66.0f;
                float swW = 58.0f;
                float delX = leftX + innerW - delW - 8.0f;
                float dupX = delX - dupW - 5.0f;
                float swX = dupX - swW - 5.0f;

                if (UiDraw.isInside(mx, my, swX, bY, swW, bH)) {
                    switchToProfile(profileName);
                    return true;
                }
                if (UiDraw.isInside(mx, my, dupX, bY, dupW, bH)) {
                    duplicateProfile(profileName);
                    return true;
                }
                if (UiDraw.isInside(mx, my, delX, bY, delW, bH)) {
                    deleteProfile(profileName);
                    return true;
                }
                return true;
            }
            curY += rowH + rowGap;
        }
        return false;
    }

    private void toggleSafeMode() {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        boolean next = !pm.isCompetitiveSafeMode();
        pm.setCompetitiveSafeMode(next);
        client.markHudLayoutDirty();
        client.saveActiveProfileQuietly();
        client.playTactileClick(next ? 1.28f : 0.96f);
        showToast(next ? "Competitive Safe Mode ENABLED" : "Competitive Safe Mode disabled", false);
    }

    private void toggleBorderlessPref() {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        boolean next = !pm.isBorderlessFullscreen();
        pm.setBorderlessFullscreen(next);
        if (this.minecraft != null && this.minecraft.getWindow() != null) {
            client.windowManager().setBorderlessEnabled(this.minecraft.getWindow().handle(), next);
        }
        client.saveActiveProfileQuietly();
        client.playTactileClick(next ? 1.25f : 0.98f);
        showToast(next ? "Borderless Fullscreen ON" : "Restored Windowed Mode", false);
    }

    private void toggleTitleScreenPref() {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        boolean next = !pm.isCustomTitleScreen();
        pm.setCustomTitleScreen(next);
        client.saveActiveProfileQuietly();
        client.playTactileClick(next ? 1.25f : 0.98f);
        showToast(next ? "CPUC Title Screen enabled" : "Vanilla Title Screen enabled", false);
    }

    private void toggleTactileSoundsPref() {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        boolean next = !pm.isTactileUiSounds();
        pm.setTactileUiSounds(next);
        client.saveActiveProfileQuietly();
        if (next) {
            client.playTactileClick(1.25f);
        }
        showToast(next ? "Tactile UI Sounds ON" : "Tactile UI Sounds muted", false);
    }

    private void exportShareCode() {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        try {
            String code = pm.exportLiveShareCode(pm.getActiveProfileName());
            if (this.minecraft != null && this.minecraft.keyboardHandler != null) {
                this.minecraft.keyboardHandler.setClipboard(code);
            }
            client.playTactileClick(1.30f);
            showToast("Copied CPUC1: share code (" + code.length() + " chars)", false);
        } catch (Exception e) {
            client.playTactileClick(0.85f);
            showToast("Export failed: " + e.getMessage(), true);
        }
    }

    private void importShareCode() {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        String clip = (this.minecraft != null && this.minecraft.keyboardHandler != null)
                ? this.minecraft.keyboardHandler.getClipboard()
                : "";
        String target = ProfileManager.isValidProfileName(newProfileInput)
                ? newProfileInput.trim()
                : findUniqueProfileName("Imported");
        try {
            pm.importShareCode(clip, target);
            newProfileInput = "";
            refreshProfiles();
            refreshConflicts();
            client.markHudLayoutDirty();
            client.playTactileClick(1.32f);
            showToast("Imported share code as \"" + target + "\"", false);
        } catch (Exception e) {
            client.playTactileClick(0.82f);
            showToast("Import failed: " + e.getMessage(), true);
        }
    }

    private void switchToProfile(String profileName) {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        try {
            pm.saveActiveProfile();
            pm.loadProfile(profileName);
            refreshProfiles();
            refreshConflicts();
            client.markHudLayoutDirty();
            client.playTactileClick(1.26f);
            showToast("Switched to profile \"" + profileName + "\"", false);
        } catch (Exception e) {
            showToast("Switch failed: " + e.getMessage(), true);
        }
    }

    private void duplicateProfile(String profileName) {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        String copyName = findUniqueProfileName(profileName + " Copy");
        try {
            pm.saveActiveProfile();
            pm.duplicateProfile(profileName, copyName);
            refreshProfiles();
            client.playTactileClick(1.22f);
            showToast("Duplicated as \"" + copyName + "\"", false);
        } catch (Exception e) {
            showToast("Duplicate failed: " + e.getMessage(), true);
        }
    }

    private void deleteProfile(String profileName) {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        if (cachedProfiles.size() <= 1) {
            client.playTactileClick(0.85f);
            showToast("Cannot delete the last remaining profile", true);
        } else {
            try {
                pm.deleteProfile(profileName);
                refreshProfiles();
                refreshConflicts();
                client.markHudLayoutDirty();
                client.playTactileClick(0.95f);
                showToast("Deleted profile \"" + profileName + "\"", false);
            } catch (Exception e) {
                showToast("Delete failed: " + e.getMessage(), true);
            }
        }
    }

    private void createNewProfile() {
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        String name = newProfileInput.trim();
        if (!ProfileManager.isValidProfileName(name)) {
            client.playTactileClick(0.85f);
            showToast("Use 1-48 letters, numbers, spaces, '-' or '_'", true);
            return;
        }
        try {
            pm.saveActiveProfile();
            pm.saveProfile(name);
            pm.loadProfile(name);
            newProfileInput = "";
            newProfileFocused = false;
            refreshProfiles();
            client.playTactileClick(1.28f);
            showToast("Created & switched to \"" + name + "\"", false);
        } catch (Exception e) {
            showToast("Create failed: " + e.getMessage(), true);
        }
    }

    private String findUniqueProfileName(String base) {
        ProfileManager pm = CpucClient.getInstance().profileManager();
        if (!pm.profileExists(base)) {
            return base;
        }
        for (int i = 2; i < 99; i++) {
            String candidate = base + " " + i;
            if (!pm.profileExists(candidate)) {
                return candidate;
            }
        }
        return base + "_" + (System.currentTimeMillis() % 10000);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (themePicker.isVisible() && themePicker.mouseDragged(event)) {
            return true;
        }
        if (settingsDrawer.isOpen() && settingsDrawer.mouseDragged(event)) {
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (themePicker.mouseReleased(event)) {
            return true;
        }
        if (settingsDrawer.mouseReleased(event)) {
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (themePicker.isVisible() && themePicker.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (settingsDrawer.isOpen() && settingsDrawer.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (viewMode == ViewMode.KEYBINDS && visualKeyboardVisible
                && UiDraw.isInside(mouseX, mouseY, bodyX, bodyY, bodyW, bodyH)
                && visualKeyboard.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (UiDraw.isInside(mouseX, mouseY, bodyX, bodyY, bodyW, bodyH)) {
            targetScroll = ColorMath.clamp(targetScroll - (float) scrollY * 34.0f, 0.0f, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (themePicker.isVisible() && themePicker.keyPressed(event)) {
            return true;
        }
        if (settingsDrawer.isOpen() && settingsDrawer.keyPressed(event)) {
            refreshConflicts();
            return true;
        }

        int key = event.key();

        // Visual Keyboard inline Action Picker search editing
        if (viewMode == ViewMode.KEYBINDS && visualKeyboardVisible && visualKeyboard.keyPressed(event)) {
            return true;
        }

        // Keybind tab capture
        if (viewMode == ViewMode.KEYBINDS && listeningEntry != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                listeningEntry = null;
                CpucClient.getInstance().playTactileClick(0.95f);
            } else if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
                listeningEntry.setting().unbind();
                listeningEntry = null;
                refreshConflicts();
                CpucClient.getInstance().saveActiveProfileQuietly();
                CpucClient.getInstance().playTactileClick(0.95f);
            } else {
                listeningEntry.setting().set(key);
                listeningEntry = null;
                refreshConflicts();
                CpucClient.getInstance().saveActiveProfileQuietly();
                CpucClient.getInstance().playTactileClick(1.30f);
            }
            return true;
        }

        // Search box editing
        if (searchFocused) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                searchFocused = false;
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_DOWN) {
                searchFocused = false;
                if (getBodyItemCount() > 0) {
                    focusZone = FocusZone.MODULES;
                    bodyFocusIndex = 0;
                    ensureBodyFocusedVisible();
                }
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (key == GLFW.GLFW_KEY_TAB) {
                searchFocused = false;
                focusZone = FocusZone.HEADER;
                headerFocusIndex = 1;
                // Fall through to unified Tab navigation below
            } else {
                if (key == GLFW.GLFW_KEY_BACKSPACE) {
                    if (!searchQuery.isEmpty()) {
                        searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                        resetScrollAndCascade();
                    }
                    return true;
                }
                if (event.isPaste() && minecraft != null && minecraft.keyboardHandler != null) {
                    String clip = minecraft.keyboardHandler.getClipboard();
                    if (clip != null && !clip.isEmpty()) {
                        searchQuery = (searchQuery + clip).substring(0, Math.min(48, searchQuery.length() + clip.length()));
                        resetScrollAndCascade();
                    }
                    return true;
                }
                return true;
            }
        }

        // New profile name editing
        if (newProfileFocused) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                newProfileFocused = false;
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                createNewProfile();
                return true;
            }
            if (key == GLFW.GLFW_KEY_TAB) {
                newProfileFocused = false;
                focusZone = FocusZone.MODULES;
                bodyFocusIndex = 3;
                // Fall through to unified Tab navigation below
            } else {
                if (key == GLFW.GLFW_KEY_BACKSPACE) {
                    if (!newProfileInput.isEmpty()) {
                        newProfileInput = newProfileInput.substring(0, newProfileInput.length() - 1);
                    }
                    return true;
                }
                return true;
            }
        }

        // Close on ESC or ClickGUI keybind (with 120ms open-debounce guard so RSHIFT never double-closes)
        int menuKey = CpucClient.getInstance().keybindManager()
                .requireGlobalSetting(KeybindManager.BIND_CLICKGUI).getKeyCode();
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (viewMode == ViewMode.KEYBINDS && visualKeyboardVisible && visualKeyboard.getSelectedKeyCode() != KeybindSetting.UNBOUND) {
                visualKeyboard.clearSelection();
                CpucClient.getInstance().playTactileClick(0.96f);
                return true;
            }
            onClose();
            return true;
        }
        if (menuKey != KeybindSetting.UNBOUND && key == menuKey) {
            if (System.currentTimeMillis() - openedAtMs >= 120L) {
                onClose();
            }
            return true;
        }

        // Ctrl+F focuses search instantly
        if (key == GLFW.GLFW_KEY_F && event.hasControlDown()) {
            searchFocused = true;
            focusZone = FocusZone.HEADER;
            headerFocusIndex = 1;
            CpucClient.getInstance().playTactileClick(1.15f);
            return true;
        }

        // Unified 3-Zone Tab / Shift+Tab / Arrow / Enter / Space / S keyboard navigation
        if (handleKeyboardNavigation(event)) {
            return true;
        }

        return super.keyPressed(event);
    }

    private int getRailItemCount() {
        return Category.values().length + 5;
    }

    private int getActiveRailIndex() {
        if (viewMode == ViewMode.KEYBINDS) {
            return Category.values().length;
        }
        if (viewMode == ViewMode.PROFILES) {
            return Category.values().length + 1;
        }
        return selectedCategory.ordinal();
    }

    private int getBodyItemCount() {
        return switch (viewMode) {
            case MODULES -> getDisplayedModules().size();
            case KEYBINDS -> 1 + getFilteredKeybindEntries().size();
            case PROFILES -> 7 + cachedProfiles.size();
        };
    }

    private void ensureBodyFocusedVisible() {
        if (bodyFocusIndex < 0 || bodyFocusIndex >= bodyItemTops.size() || bodyH <= 1.0f) {
            return;
        }
        float top = bodyItemTops.get(bodyFocusIndex);
        float h = bodyItemHeights.get(bodyFocusIndex);
        float margin = 8.0f;
        if (top - margin < targetScroll) {
            targetScroll = ColorMath.clamp(top - margin, 0.0f, maxScroll);
        } else if (top + h + margin > targetScroll + bodyH) {
            targetScroll = ColorMath.clamp(top + h + margin - bodyH, 0.0f, maxScroll);
        }
    }

    private boolean handleKeyboardNavigation(KeyEvent event) {
        int key = event.key();
        int railCount = getRailItemCount();
        int bodyCount = getBodyItemCount();
        if (bodyCount > 0) {
            bodyFocusIndex = Math.max(0, Math.min(bodyFocusIndex, bodyCount - 1));
        } else {
            bodyFocusIndex = 0;
        }

        // Tab / Shift+Tab linear traversal: Rail -> Header (Safe Mode, Search) -> Body items -> Rail
        if (key == GLFW.GLFW_KEY_TAB) {
            boolean shift = event.hasShiftDown();
            if (!shift) {
                switch (focusZone) {
                    case NONE -> {
                        focusZone = FocusZone.RAIL;
                        railFocusIndex = getActiveRailIndex();
                    }
                    case RAIL -> {
                        if (railFocusIndex + 1 < railCount) {
                            railFocusIndex++;
                        } else {
                            focusZone = FocusZone.HEADER;
                            headerFocusIndex = 0;
                        }
                    }
                    case HEADER -> {
                        if (headerFocusIndex + 1 < 2) {
                            headerFocusIndex++;
                        } else if (bodyCount > 0) {
                            focusZone = FocusZone.MODULES;
                            bodyFocusIndex = 0;
                            ensureBodyFocusedVisible();
                        } else {
                            focusZone = FocusZone.RAIL;
                            railFocusIndex = 0;
                        }
                    }
                    case MODULES -> {
                        if (bodyFocusIndex + 1 < bodyCount) {
                            bodyFocusIndex++;
                            ensureBodyFocusedVisible();
                        } else {
                            focusZone = FocusZone.RAIL;
                            railFocusIndex = 0;
                        }
                    }
                }
            } else {
                switch (focusZone) {
                    case NONE -> {
                        if (bodyCount > 0) {
                            focusZone = FocusZone.MODULES;
                            bodyFocusIndex = bodyCount - 1;
                            ensureBodyFocusedVisible();
                        } else {
                            focusZone = FocusZone.HEADER;
                            headerFocusIndex = 1;
                        }
                    }
                    case RAIL -> {
                        if (railFocusIndex > 0) {
                            railFocusIndex--;
                        } else if (bodyCount > 0) {
                            focusZone = FocusZone.MODULES;
                            bodyFocusIndex = bodyCount - 1;
                            ensureBodyFocusedVisible();
                        } else {
                            focusZone = FocusZone.HEADER;
                            headerFocusIndex = 1;
                        }
                    }
                    case HEADER -> {
                        if (headerFocusIndex > 0) {
                            headerFocusIndex--;
                        } else {
                            focusZone = FocusZone.RAIL;
                            railFocusIndex = railCount - 1;
                        }
                    }
                    case MODULES -> {
                        if (bodyFocusIndex > 0) {
                            bodyFocusIndex--;
                            ensureBodyFocusedVisible();
                        } else {
                            focusZone = FocusZone.HEADER;
                            headerFocusIndex = 1;
                        }
                    }
                }
            }
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        boolean isArrow = key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN
                || key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT;
        boolean isEnter = key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER;
        boolean isSpace = key == GLFW.GLFW_KEY_SPACE;

        if (focusZone == FocusZone.NONE) {
            if (isArrow) {
                if (bodyCount > 0) {
                    focusZone = FocusZone.MODULES;
                    bodyFocusIndex = 0;
                    ensureBodyFocusedVisible();
                } else {
                    focusZone = FocusZone.RAIL;
                    railFocusIndex = getActiveRailIndex();
                }
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            return false;
        }

        // Zone 1: RAIL navigation
        if (focusZone == FocusZone.RAIL) {
            Category[] cats = Category.values();
            if (key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_UP) {
                railFocusIndex = key == GLFW.GLFW_KEY_DOWN
                        ? (railFocusIndex + 1) % railCount
                        : (railFocusIndex <= 0 ? railCount - 1 : railFocusIndex - 1);
                // Immediately switch category / view tab when arrowing along Rail
                if (railFocusIndex < cats.length) {
                    selectCategory(cats[railFocusIndex]);
                    bodyFocusIndex = 0;
                } else if (railFocusIndex == cats.length) {
                    selectKeybindsTab();
                    bodyFocusIndex = 0;
                } else if (railFocusIndex == cats.length + 1) {
                    selectProfilesTab();
                    bodyFocusIndex = 0;
                }
                CpucClient.getInstance().playTactileClick(1.18f);
                return true;
            }
            if (key == GLFW.GLFW_KEY_RIGHT) {
                if (getBodyItemCount() > 0) {
                    focusZone = FocusZone.MODULES;
                    bodyFocusIndex = 0;
                    ensureBodyFocusedVisible();
                } else {
                    focusZone = FocusZone.HEADER;
                    headerFocusIndex = 0;
                }
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (isEnter || isSpace) {
                if (railFocusIndex < cats.length) {
                    selectCategory(cats[railFocusIndex]);
                    bodyFocusIndex = 0;
                    CpucClient.getInstance().playTactileClick(1.22f);
                } else {
                    int utilIdx = railFocusIndex - cats.length;
                    handleUtilityRailClick(utilIdx);
                    if (utilIdx == 3 && themePicker.isVisible()) {
                        themePicker.focusActivePreset();
                    }
                    bodyFocusIndex = 0;
                }
                return true;
            }
            return false;
        }

        // Zone 2: HEADER navigation (0 = Safe Mode, 1 = Search)
        if (focusZone == FocusZone.HEADER) {
            if (key == GLFW.GLFW_KEY_LEFT) {
                if (headerFocusIndex > 0) {
                    headerFocusIndex = 0;
                } else {
                    focusZone = FocusZone.RAIL;
                    railFocusIndex = getActiveRailIndex();
                }
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (key == GLFW.GLFW_KEY_RIGHT) {
                if (headerFocusIndex == 0) {
                    headerFocusIndex = 1;
                } else if (bodyCount > 0) {
                    focusZone = FocusZone.MODULES;
                    bodyFocusIndex = 0;
                    ensureBodyFocusedVisible();
                }
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (key == GLFW.GLFW_KEY_DOWN) {
                if (bodyCount > 0) {
                    focusZone = FocusZone.MODULES;
                    bodyFocusIndex = 0;
                    ensureBodyFocusedVisible();
                    CpucClient.getInstance().playTactileClick(1.12f);
                }
                return true;
            }
            if (key == GLFW.GLFW_KEY_UP) {
                focusZone = FocusZone.RAIL;
                railFocusIndex = getActiveRailIndex();
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (isEnter || isSpace) {
                if (headerFocusIndex == 0) {
                    toggleSafeMode();
                } else {
                    searchFocused = true;
                    CpucClient.getInstance().playTactileClick(1.15f);
                }
                return true;
            }
            return false;
        }

        // Zone 3: BODY navigation (MODULES / KEYBINDS / PROFILES)
        if (bodyCount <= 0) {
            return false;
        }
        if (viewMode == ViewMode.MODULES) {
            return handleModulesBodyKey(event, key, isEnter, isSpace);
        }
        if (viewMode == ViewMode.KEYBINDS) {
            return handleKeybindsBodyKey(key, isEnter, isSpace);
        }
        if (viewMode == ViewMode.PROFILES) {
            return handleProfilesBodyKey(key, isEnter, isSpace);
        }
        return false;
    }

    private boolean handleModulesBodyKey(KeyEvent event, int key, boolean isEnter, boolean isSpace) {
        List<Module> modules = getDisplayedModules();
        int count = modules.size();
        if (count == 0) {
            return false;
        }
        bodyFocusIndex = Math.max(0, Math.min(bodyFocusIndex, count - 1));
        int cols = moduleGridColumns();
        int col = bodyFocusIndex % cols;

        if (key == GLFW.GLFW_KEY_LEFT) {
            if (col > 0) {
                bodyFocusIndex--;
                ensureBodyFocusedVisible();
            } else {
                focusZone = FocusZone.RAIL;
                railFocusIndex = getActiveRailIndex();
            }
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            if (col + 1 < cols && bodyFocusIndex + 1 < count) {
                bodyFocusIndex++;
                ensureBodyFocusedVisible();
                CpucClient.getInstance().playTactileClick(1.12f);
            } else {
                // At row end: open Settings Drawer for focused module!
                settingsDrawer.openFor(modules.get(bodyFocusIndex));
                settingsDrawer.focusFirst();
                CpucClient.getInstance().playTactileClick(1.20f);
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_DOWN) {
            if (bodyFocusIndex + cols < count) {
                bodyFocusIndex += cols;
            } else if (bodyFocusIndex < count - 1) {
                bodyFocusIndex = count - 1;
            } else {
                bodyFocusIndex = 0;
            }
            ensureBodyFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP) {
            if (bodyFocusIndex >= cols) {
                bodyFocusIndex -= cols;
                ensureBodyFocusedVisible();
            } else {
                focusZone = FocusZone.HEADER;
                headerFocusIndex = 0;
                if (isTrainingDashboardActive()) {
                    targetScroll = 0.0f;
                }
            }
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        Module focusedModule = modules.get(bodyFocusIndex);
        if (key == GLFW.GLFW_KEY_S || (isEnter && event.hasShiftDown())) {
            settingsDrawer.openFor(focusedModule);
            settingsDrawer.focusFirst();
            CpucClient.getInstance().playTactileClick(1.20f);
            return true;
        }
        if (isEnter || isSpace) {
            focusedModule.toggle();
            CpucClient.getInstance().markHudLayoutDirty();
            CpucClient.getInstance().playTactileClick(focusedModule.isEnabled() ? 1.28f : 0.98f);
            return true;
        }
        return false;
    }

    private boolean handleKeybindsBodyKey(int key, boolean isEnter, boolean isSpace) {
        List<KeybindManager.KeybindEntry> filtered = getFilteredKeybindEntries();
        int count = 1 + filtered.size();
        bodyFocusIndex = Math.max(0, Math.min(bodyFocusIndex, count - 1));

        if (key == GLFW.GLFW_KEY_DOWN) {
            bodyFocusIndex = (bodyFocusIndex + 1) % count;
            ensureBodyFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP) {
            if (bodyFocusIndex > 0) {
                bodyFocusIndex--;
                ensureBodyFocusedVisible();
            } else {
                focusZone = FocusZone.HEADER;
                headerFocusIndex = 0;
            }
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }

        if (bodyFocusIndex == 0) {
            if (key == GLFW.GLFW_KEY_LEFT) {
                focusZone = FocusZone.RAIL;
                railFocusIndex = getActiveRailIndex();
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (isEnter || isSpace) {
                CpucClient client = CpucClient.getInstance();
                client.keybindManager().resetGlobalsToDefaults();
                refreshConflicts();
                client.playTactileClick(1.10f);
                showToast("Reset global keybinds to defaults", false);
                return true;
            }
            return false;
        }

        KeybindManager.KeybindEntry entry = filtered.get(bodyFocusIndex - 1);
        if (isEnter || isSpace) {
            listeningEntry = entry;
            CpucClient.getInstance().playTactileClick(1.22f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT || key == GLFW.GLFW_KEY_M) {
            entry.setting().setBindMode(entry.setting().getBindMode() == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD);
            CpucClient.getInstance().playTactileClick(1.18f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_R) {
            entry.setting().reset();
            refreshConflicts();
            CpucClient.getInstance().playTactileClick(1.10f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
            entry.setting().unbind();
            refreshConflicts();
            CpucClient.getInstance().playTactileClick(0.95f);
            return true;
        }
        return false;
    }

    private boolean handleProfilesBodyKey(int key, boolean isEnter, boolean isSpace) {
        int count = 7 + cachedProfiles.size();
        bodyFocusIndex = Math.max(0, Math.min(bodyFocusIndex, count - 1));

        if (key == GLFW.GLFW_KEY_DOWN) {
            bodyFocusIndex = (bodyFocusIndex + 1) % count;
            ensureBodyFocusedVisible();
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP) {
            if (bodyFocusIndex > 0) {
                bodyFocusIndex--;
                ensureBodyFocusedVisible();
            } else {
                focusZone = FocusZone.HEADER;
                headerFocusIndex = 0;
            }
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT) {
            if (bodyFocusIndex >= 4 && bodyFocusIndex <= 6) {
                bodyFocusIndex--;
                ensureBodyFocusedVisible();
            } else if (bodyFocusIndex <= 2) {
                activateProfileBodyItem(bodyFocusIndex);
                return true;
            } else {
                focusZone = FocusZone.RAIL;
                railFocusIndex = getActiveRailIndex();
            }
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            if (bodyFocusIndex >= 3 && bodyFocusIndex < 6) {
                bodyFocusIndex++;
                ensureBodyFocusedVisible();
                CpucClient.getInstance().playTactileClick(1.12f);
                return true;
            }
            if (bodyFocusIndex <= 2) {
                activateProfileBodyItem(bodyFocusIndex);
                return true;
            }
            return false;
        }
        if (isEnter || isSpace) {
            activateProfileBodyItem(bodyFocusIndex);
            return true;
        }
        if (bodyFocusIndex >= 7 && bodyFocusIndex - 7 < cachedProfiles.size()) {
            String targetProfile = cachedProfiles.get(bodyFocusIndex - 7);
            if (key == GLFW.GLFW_KEY_D) {
                duplicateProfile(targetProfile);
                return true;
            }
            if (key == GLFW.GLFW_KEY_DELETE || key == GLFW.GLFW_KEY_BACKSPACE) {
                deleteProfile(targetProfile);
                bodyFocusIndex = Math.min(bodyFocusIndex, Math.max(0, 7 + cachedProfiles.size() - 1));
                return true;
            }
        }
        return false;
    }

    private void activateProfileBodyItem(int idx) {
        switch (idx) {
            case 0 -> toggleBorderlessPref();
            case 1 -> toggleTitleScreenPref();
            case 2 -> toggleTactileSoundsPref();
            case 3 -> {
                newProfileFocused = true;
                CpucClient.getInstance().playTactileClick(1.15f);
            }
            case 4 -> createNewProfile();
            case 5 -> exportShareCode();
            case 6 -> importShareCode();
            default -> {
                int pi = idx - 7;
                if (pi >= 0 && pi < cachedProfiles.size()) {
                    switchToProfile(cachedProfiles.get(pi));
                }
            }
        }
    }

    static void drawFocusRing(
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

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (settingsDrawer.isOpen() && settingsDrawer.charTyped(event)) {
            return true;
        }
        if (viewMode == ViewMode.KEYBINDS && visualKeyboardVisible && visualKeyboard.charTyped(event)) {
            return true;
        }
        if (searchFocused && event.isAllowedChatCharacter()) {
            if (searchQuery.length() < 48) {
                searchQuery += event.codepointAsString();
                if (viewMode == ViewMode.PROFILES) {
                    viewMode = ViewMode.MODULES;
                }
                resetScrollAndCascade();
            }
            return true;
        }
        if (newProfileFocused && event.isAllowedChatCharacter()) {
            if (newProfileInput.length() < 40) {
                newProfileInput += event.codepointAsString();
            }
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public void removed() {
        super.removed();
        CpucClient.getInstance().saveActiveProfileQuietly();
    }

    @Override
    public void onClose() {
        CpucClient.getInstance().playTactileClick(0.95f);
        CpucClient.getInstance().saveActiveProfileQuietly();
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(parent);
        }
    }
}
