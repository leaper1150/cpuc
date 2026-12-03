package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.config.ProfileManager;
import dev.cpuc.core.input.KeybindManager;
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
import dev.cpuc.ui.component.ModuleSettingsDrawer;
import dev.cpuc.ui.component.UiDraw;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    private ViewMode viewMode = ViewMode.MODULES;
    private Category selectedCategory = Category.HUD;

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
    private KeybindManager.KeybindEntry listeningEntry = null;
    private List<KeybindManager.VanillaKeyInfo> cachedVanillaKeys = List.of();
    private List<KeybindManager.KeyConflict> cachedConflicts = List.of();
    private final Map<String, List<KeybindManager.KeyConflict>> conflictsByEntry = new HashMap<>();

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
        resetScrollAndCascade();
    }

    public void selectKeybindsTab() {
        viewMode = ViewMode.KEYBINDS;
        listeningEntry = null;
        searchFocused = false;
        refreshConflicts();
        resetScrollAndCascade();
    }

    public void selectProfilesTab() {
        viewMode = ViewMode.PROFILES;
        listeningEntry = null;
        searchFocused = false;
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
        cachedVanillaKeys = (minecraft != null && minecraft.options != null)
                ? KeybindManager.extractVanillaKeys(minecraft.options)
                : List.of();
        cachedConflicts = client.keybindManager().detectConflicts(cachedVanillaKeys);
        conflictsByEntry.clear();
        for (KeybindManager.KeyConflict c : cachedConflicts) {
            conflictsByEntry.computeIfAbsent(c.sourceId(), k -> new ArrayList<>()).add(c);
            if (c.type() == KeybindManager.ConflictType.CPUC_VS_CPUC) {
                conflictsByEntry.computeIfAbsent(c.otherId(), k -> new ArrayList<>()).add(c);
            }
        }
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

        // Main scissored body
        int scX0 = Math.round(bodyX);
        int scY0 = Math.round(bodyY);
        int scX1 = Math.round(bodyX + bodyW);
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

        // Deferred rail hover tooltip
        if (deferredTooltip != null && !themePicker.isVisible() && !settingsDrawer.isOpen()) {
            drawHoverTooltip(gui, deferredTipX, deferredTipY, deferredTooltip, theme);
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

        // Responsive rail spacing so all 8 categories + 5 utilities always fit cleanly
        float availRailH = Math.max(120.0f, shellH - 50.0f);
        float pitch = Math.min(29.0f, (availRailH - 14.0f) / 13.0f);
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
        for (int i = 0; i < categories.length; i++) {
            Category cat = categories[i];
            float y = railCatStartY + i * railCatPitch;
            boolean active = viewMode == ViewMode.MODULES && selectedCategory == cat && searchQuery.isEmpty();
            boolean hovered = canHoverRail && UiDraw.isInside(mouseX, mouseY, btnX - 3.0f, y - 1.0f, railBtnSize + 6.0f, railBtnSize + 2.0f);

            if (hovered && !active) {
                GlassRenderer.drawRoundedRect(
                        gui, btnX - 2.0f, y - 1.0f, railBtnSize + 4.0f, railBtnSize + 2.0f,
                        CornerRadii.uniform(7.0f), ColorMath.withAlphaF(0xFFFFFFFF, 0.08f), 0, 0.0f
                );
            }
            float iconS = Math.min(13.0f, railBtnSize * 0.56f);
            int col = active ? theme.accentPrimary() : (hovered ? theme.textPrimary() : theme.textMuted());
            GlassRenderer.drawProceduralIcon(
                    gui, UiDraw.categoryIcon(cat),
                    btnX + (railBtnSize - iconS) * 0.5f, y + (railBtnSize - iconS) * 0.5f,
                    iconS, col
            );
            if (hovered) {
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

            if (hovered && !active) {
                GlassRenderer.drawRoundedRect(
                        gui, btnX - 2.0f, y - 1.0f, railBtnSize + 4.0f, railBtnSize + 2.0f,
                        CornerRadii.uniform(7.0f), ColorMath.withAlphaF(0xFFFFFFFF, 0.08f), 0, 0.0f
                );
            }
            float iconS = Math.min(12.5f, railBtnSize * 0.54f);
            int col = active ? theme.accentPrimary() : (hovered ? theme.textPrimary() : theme.textSecondary());
            GlassRenderer.drawProceduralIcon(
                    gui, utilIcons[i],
                    btnX + (railBtnSize - iconS) * 0.5f, y + (railBtnSize - iconS) * 0.5f,
                    iconS, col
            );
            if (hovered) {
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

        boolean hoverSafe = !themePicker.isVisible() && !settingsDrawer.isOpen()
                && UiDraw.isInside(mouseX, mouseY, safePillX, safePillY, safePillW, safePillH);
        CornerRadii safeRadii = CornerRadii.pill(safePillH);
        int safeFill = safeMode
                ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, hoverSafe ? 0.28f : 0.20f)
                : ColorMath.withAlphaF(theme.glassBaseColor(), hoverSafe ? 0.78f : 0.60f);
        int safeBorder = safeMode
                ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.88f)
                : ColorMath.withAlphaF(0xFFFFFFFF, hoverSafe ? 0.34f : 0.16f);
        GlassRenderer.drawRoundedRect(gui, safePillX, safePillY, safePillW, safePillH, safeRadii, safeFill, safeBorder, 0.95f);
        if (hoverSafe) {
            GlassRenderer.drawSpotlightBorder(gui, safePillX, safePillY, safePillW, safePillH, safeRadii,
                    mouseX, mouseY, safeMode ? UiDraw.COLOR_AMBER : theme.accentPrimary(), 0.85f);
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
        boolean hoverSearch = !themePicker.isVisible() && !settingsDrawer.isOpen()
                && UiDraw.isInside(mouseX, mouseY, searchBoxX, searchBoxY, searchBoxW, searchBoxH);
        CornerRadii searchRadii = CornerRadii.pill(searchBoxH);
        GlassRenderer.drawRoundedRect(
                gui, searchBoxX, searchBoxY, searchBoxW, searchBoxH, searchRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), searchFocused ? 0.82f : 0.62f),
                searchFocused
                        ? ColorMath.withAlphaF(theme.accentPrimary(), 0.88f)
                        : ColorMath.withAlphaF(0xFFFFFFFF, hoverSearch ? 0.34f : 0.16f),
                searchFocused ? 1.15f : 0.9f
        );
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

    private void renderModulesGrid(
            GuiGraphicsExtractor gui,
            float scroll,
            int mouseX, int mouseY,
            boolean allowHover,
            float dt, float elapsed,
            Theme theme, GlassStyle style
    ) {
        List<Module> modules = getDisplayedModules();
        boolean safeMode = CpucClient.getInstance().moduleManager().isCompetitiveSafeMode();

        if (modules.isEmpty()) {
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
        CornerRadii cardRadii = CornerRadii.uniform(theme.cornerRadius());
        GlassStyle safeCardStyle = safeMode
                ? style.withAccents(UiDraw.COLOR_AMBER, UiDraw.COLOR_AMBER, UiDraw.COLOR_AMBER)
                : style;

        for (int i = 0; i < modules.size(); i++) {
            Module module = modules.get(i);
            int col = i % cols;
            int row = i / cols;

            // Crisp 4ms staggered cascade entry choreography (~0.08s total)
            float rawT = (cascadeElapsed - i * CARD_STAGGER_SEC) / CARD_ENTRY_DURATION_SEC;
            float entry = Easings.easeOutCubic(rawT);
            if (entry <= 0.005f) {
                continue;
            }

            float cx = bodyX + col * (cardW + gap);
            float cy = bodyY + 4.0f + row * (cardH + gap) - scroll + (1.0f - entry) * 8.0f;

            // Frustum cull off-screen cards
            if (cy + cardH < bodyY - 8.0f || cy > bodyY + bodyH + 8.0f) {
                continue;
            }

            boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, cx, cy, cardW, cardH);
            boolean lockedBySafeMode = module.isServerSensitive() && safeMode;
            boolean effectivelyOn = module.isEffectivelyEnabled(safeMode);

            SpringFloat hoverSp = cardHoverSprings.computeIfAbsent(
                    module.getId(), k -> SpringFloat.of(0.0f, 520.0f, 38.0f));
            hoverSp.setTarget(hovered ? 1.0f : 0.0f);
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
        }

        int rows = (modules.size() + cols - 1) / cols;
        float totalH = rows * (cardH + gap) + 8.0f;
        maxScroll = Math.max(0.0f, totalH - bodyH);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);
    }

    private void renderKeybindsBody(
            GuiGraphicsExtractor gui,
            float scroll,
            int mouseX, int mouseY,
            boolean allowHover,
            float elapsed,
            Theme theme, GlassStyle style
    ) {
        CpucClient client = CpucClient.getInstance();
        List<KeybindManager.KeybindEntry> all = client.keybindManager().getAllEntries();
        String needle = searchQuery.trim().toLowerCase(Locale.ROOT);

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
        int conflictCount = cachedConflicts.size();

        float stripH = 28.0f;
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, innerW, stripH, CornerRadii.uniform(8.0f),
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.60f),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.14f), 0.9f
        );

        float cx = leftX + 10.0f;
        cx += UiDraw.drawPillBadge(
                gui, cx, curY + 6.5f, boundCount + " BOUND", CpucFonts.Face.MONO,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.16f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.55f),
                theme.accentPrimary(), 15.0f
        ) + 6.0f;

        boolean hasConflicts = conflictCount > 0;
        int confCol = hasConflicts ? UiDraw.COLOR_AMBER : UiDraw.COLOR_EMERALD;
        UiDraw.drawPillBadge(
                gui, cx, curY + 6.5f,
                hasConflicts ? conflictCount + " CONFLICTS" : "0 CONFLICTS",
                CpucFonts.Face.MONO,
                ColorMath.withAlphaF(confCol, 0.16f),
                ColorMath.withAlphaF(confCol, 0.62f),
                confCol, 15.0f
        );

        // Reset Globals button
        float resetW = 92.0f;
        float resetX = leftX + innerW - resetW - 6.0f;
        boolean hoverResetAll = allowHover && UiDraw.isInside(mouseX, mouseY, resetX, curY + 4.0f, resetW, 20.0f);
        UiDraw.drawGlassButton(gui, resetX, curY + 4.0f, resetW, 20.0f, "Reset Globals", IconId.RESET,
                hoverResetAll, false, false, mouseX, mouseY, theme, style);

        curY += stripH + 10.0f;

        boolean drewGlobalsHeader = false;
        boolean drewModulesHeader = false;
        float rowH = 30.0f;
        float rowGap = 5.0f;

        for (KeybindManager.KeybindEntry entry : all) {
            if (!needle.isEmpty()
                    && !entry.displayName().toLowerCase(Locale.ROOT).contains(needle)
                    && !entry.category().toLowerCase(Locale.ROOT).contains(needle)
                    && !KeybindManager.getKeyDisplayName(entry.setting().getKeyCode()).toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }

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

            if (curY + rowH >= bodyY - 6.0f && curY <= bodyY + bodyH + 6.0f) {
                List<KeybindManager.KeyConflict> entryConflicts = conflictsByEntry.getOrDefault(entry.id(), List.of());
                boolean hasConflict = !entryConflicts.isEmpty();
                boolean listening = listeningEntry != null && listeningEntry.id().equals(entry.id());
                boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, leftX, curY, innerW, rowH);

                CornerRadii r = CornerRadii.uniform(7.0f);
                int border = listening ? theme.accentPrimary()
                        : (hasConflict ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.72f)
                        : ColorMath.withAlphaF(0xFFFFFFFF, hovered ? 0.28f : 0.12f));
                GlassRenderer.drawRoundedRect(
                        gui, leftX, curY, innerW, rowH, r,
                        ColorMath.withAlphaF(theme.glassBaseColor(), hovered ? 0.72f : 0.56f),
                        border, listening || hasConflict ? 1.05f : 0.85f
                );
                if (hovered) {
                    GlassRenderer.drawSpotlightBorder(gui, leftX, curY, innerW, rowH, r, mouseX, mouseY,
                            hasConflict ? UiDraw.COLOR_AMBER : theme.accentPrimary(), 0.78f);
                }

                // Right-side controls: [Keycap] [HOLD/TOGGLE] [Reset]
                float resetS = 18.0f;
                float modeW = 50.0f;
                float keyW = 64.0f;
                float ctrlY = curY + 6.0f;
                float rBtnX = leftX + innerW - resetS - 7.0f;
                float modeX = rBtnX - modeW - 5.0f;
                float keyX = modeX - keyW - 5.0f;

                // Left label + category + conflict badge
                float nameX = leftX + 10.0f;
                String nameStr = UiDraw.truncate(CpucFonts.Face.UI_BOLD, entry.displayName(), Math.max(40.0f, keyX - nameX - 10.0f));
                CpucFonts.drawUiBold(gui, nameStr, Math.round(nameX), Math.round(curY + 6.5f), theme.textPrimary());

                String catStr = entry.category().toUpperCase(Locale.ROOT);
                CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, catStr, nameX, curY + 18.0f, 0.74f, theme.textMuted());

                if (hasConflict) {
                    KeybindManager.KeyConflict first = entryConflicts.get(0);
                    String otherName = entry.id().equals(first.sourceId()) ? first.otherName() : first.sourceName();
                    if (first.type() == KeybindManager.ConflictType.CPUC_VS_VANILLA) {
                        otherName = "Vanilla: " + prettifyVanillaKey(otherName);
                    }
                    String warnText = "! " + UiDraw.truncate(CpucFonts.Face.MONO, otherName, Math.max(40.0f, keyX - (nameX + 90.0f)));
                    float warnW = CpucFonts.width(CpucFonts.Face.MONO, warnText) + 14.0f;
                    float warnX = Math.max(nameX + CpucFonts.width(CpucFonts.Face.UI_BOLD, nameStr) + 8.0f, keyX - warnW - 8.0f);
                    if (warnX + warnW < keyX - 4.0f) {
                        UiDraw.drawPillBadge(
                                gui, warnX, curY + 7.5f, warnText, CpucFonts.Face.MONO,
                                ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.18f),
                                ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.72f),
                                UiDraw.COLOR_AMBER, 15.0f
                        );
                    }
                }

                // Keycap button
                String keyText = listening
                        ? (((int) (elapsed * 3.0f) % 2 == 0) ? "PRESS..." : "...")
                        : KeybindManager.getKeyDisplayName(entry.setting().getKeyCode());
                boolean hoverKey = allowHover && UiDraw.isInside(mouseX, mouseY, keyX, ctrlY, keyW, resetS);
                GlassRenderer.drawRoundedRect(
                        gui, keyX, ctrlY, keyW, resetS, CornerRadii.uniform(5.0f),
                        ColorMath.withAlphaF(listening ? theme.accentPrimary() : theme.glassBaseColor(), listening ? 0.25f : 0.76f),
                        ColorMath.withAlphaF(listening || hoverKey ? theme.accentPrimary() : 0xFFFFFFFF, listening || hoverKey ? 0.88f : 0.22f),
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
        CpucClient client = CpucClient.getInstance();
        ProfileManager pm = client.profileManager();
        float leftX = bodyX;
        float innerW = bodyW - 10.0f;
        float curY = bodyY + 4.0f - scroll;

        // 1. Client Preferences glass card
        CpucFonts.drawKicker(gui, "CLIENT PREFERENCES", leftX + 2.0f, curY, theme.accentPrimary(), 0.70f);
        curY += 13.0f;

        float prefCardH = 88.0f;
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, innerW, prefCardH, CornerRadii.uniform(theme.cornerRadius()),
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.58f),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.14f), 0.9f
        );

        drawPrefRow(gui, leftX + 12.0f, curY + 8.0f, innerW - 24.0f, "Borderless Fullscreen",
                "Instant alt-tab undecorated monitor fullscreen", "pref_borderless",
                pm.isBorderlessFullscreen(), dt, theme, style);
        drawPrefRow(gui, leftX + 12.0f, curY + 35.0f, innerW - 24.0f, "Custom Title Screen",
                "Use CPUC's Prismatic Precision Title & Pause menus", "pref_title",
                pm.isCustomTitleScreen(), dt, theme, style);
        drawPrefRow(gui, leftX + 12.0f, curY + 62.0f, innerW - 24.0f, "Tactile UI Sounds",
                "Crisp micro-click feedback on UI toggles & snaps", "pref_sounds",
                pm.isTactileUiSounds(), dt, theme, style);

        curY += prefCardH + 12.0f;

        // 2. Create & CPUC1: Share Code bar (responsive 1-row or 2-row layout)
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

        // New profile name input
        CornerRadii inR = CornerRadii.uniform(6.0f);
        GlassRenderer.drawRoundedRect(
                gui, leftX, curY, inputW, barH, inR,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.78f),
                newProfileFocused ? ColorMath.withAlphaF(theme.accentPrimary(), 0.90f) : ColorMath.withAlphaF(0xFFFFFFFF, 0.18f),
                newProfileFocused ? 1.1f : 0.85f
        );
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

        UiDraw.drawGlassButton(gui, createX, curY, createW, barH, "Create", null,
                allowHover && UiDraw.isInside(mouseX, mouseY, createX, curY, createW, barH),
                true, false, mouseX, mouseY, theme, style);
        UiDraw.drawGlassButton(gui, copyX, shareY, copyW, barH, "Copy CPUC1:", IconId.PROFILES,
                allowHover && UiDraw.isInside(mouseX, mouseY, copyX, shareY, copyW, barH),
                false, false, mouseX, mouseY, theme, style);
        UiDraw.drawGlassButton(gui, importX, shareY, importW, barH, "Import Code", IconId.CRYSTAL,
                allowHover && UiDraw.isInside(mouseX, mouseY, importX, shareY, importW, barH),
                false, false, mouseX, mouseY, theme, style);

        curY = shareY + barH + 14.0f;

        // 3. Saved Profiles list
        String activeName = pm.getActiveProfileName();
        CpucFonts.drawKicker(gui, "SAVED PROFILES (" + cachedProfiles.size() + ")", leftX + 2.0f, curY, theme.textMuted(), 0.70f);
        curY += 13.0f;

        float rowH = 34.0f;
        float rowGap = 6.0f;
        for (String profileName : cachedProfiles) {
            boolean isActive = profileName.equalsIgnoreCase(activeName);
            boolean hovered = allowHover && UiDraw.isInside(mouseX, mouseY, leftX, curY, innerW, rowH);
            CornerRadii r = CornerRadii.uniform(7.0f);
            GlassRenderer.drawRoundedRect(
                    gui, leftX, curY, innerW, rowH, r,
                    ColorMath.withAlphaF(theme.glassBaseColor(), isActive ? 0.74f : (hovered ? 0.68f : 0.54f)),
                    isActive ? ColorMath.withAlphaF(theme.accentPrimary(), 0.80f) : ColorMath.withAlphaF(0xFFFFFFFF, hovered ? 0.28f : 0.12f),
                    isActive ? 1.1f : 0.85f
            );
            if (hovered) {
                GlassRenderer.drawSpotlightBorder(gui, leftX, curY, innerW, rowH, r, mouseX, mouseY, theme.accentPrimary(), 0.78f);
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
        if (themePicker.isVisible() && themePicker.mouseClicked(event)) {
            return true;
        }
        if (settingsDrawer.isOpen() && settingsDrawer.mouseClicked(event)) {
            refreshConflicts();
            return true;
        }

        double mx = event.x();
        double my = event.y();

        // Keybind listener capture for mouse buttons
        if (viewMode == ViewMode.KEYBINDS && listeningEntry != null) {
            if (event.button() >= 0 && event.button() <= KeybindSetting.MAX_MOUSE_BUTTON
                    && UiDraw.isInside(mx, my, shellX, shellY, shellW, shellH)) {
                listeningEntry.setting().set(event.button());
                listeningEntry = null;
                refreshConflicts();
                CpucClient.getInstance().playTactileClick(1.30f);
                return true;
            }
            listeningEntry = null;
        }

        // Reset focus flags before checking targeted fields
        searchFocused = false;
        newProfileFocused = false;

        // 1. Header controls
        if (event.button() == 0) {
            if (UiDraw.isInside(mx, my, safePillX, safePillY, safePillW, safePillH)) {
                ProfileManager pm = CpucClient.getInstance().profileManager();
                boolean next = !pm.isCompetitiveSafeMode();
                pm.setCompetitiveSafeMode(next);
                CpucClient.getInstance().markHudLayoutDirty();
                CpucClient.getInstance().saveActiveProfileQuietly();
                CpucClient.getInstance().playTactileClick(next ? 1.28f : 0.96f);
                showToast(next ? "Competitive Safe Mode ENABLED" : "Competitive Safe Mode disabled", false);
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
            float cy = bodyY + 4.0f + row * (cardH + gap) - scroll;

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

    private boolean handleKeybindsClick(double mx, double my, int button, float scroll) {
        CpucClient client = CpucClient.getInstance();
        float leftX = bodyX;
        float innerW = bodyW - 10.0f;
        float curY = bodyY + 4.0f - scroll;

        float stripH = 28.0f;
        float resetW = 92.0f;
        float resetX = leftX + innerW - resetW - 6.0f;
        if (button == 0 && UiDraw.isInside(mx, my, resetX, curY + 4.0f, resetW, 20.0f)) {
            client.keybindManager().resetGlobalsToDefaults();
            refreshConflicts();
            client.playTactileClick(1.10f);
            showToast("Reset global keybinds to defaults", false);
            return true;
        }
        curY += stripH + 10.0f;

        List<KeybindManager.KeybindEntry> all = client.keybindManager().getAllEntries();
        String needle = searchQuery.trim().toLowerCase(Locale.ROOT);
        boolean drewGlobalsHeader = false;
        boolean drewModulesHeader = false;
        float rowH = 30.0f;
        float rowGap = 5.0f;

        for (KeybindManager.KeybindEntry entry : all) {
            if (!needle.isEmpty()
                    && !entry.displayName().toLowerCase(Locale.ROOT).contains(needle)
                    && !entry.category().toLowerCase(Locale.ROOT).contains(needle)
                    && !KeybindManager.getKeyDisplayName(entry.setting().getKeyCode()).toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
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
                        client.playTactileClick(0.95f);
                    } else if (button == 0) {
                        listeningEntry = entry;
                        client.playTactileClick(1.22f);
                    }
                    return true;
                }
                if (button == 0 && UiDraw.isInside(mx, my, modeX, ctrlY, modeW, resetS)) {
                    entry.setting().setBindMode(entry.setting().getBindMode() == BindMode.HOLD ? BindMode.TOGGLE : BindMode.HOLD);
                    client.playTactileClick(1.18f);
                    return true;
                }
                if (button == 0 && UiDraw.isInside(mx, my, rBtnX, ctrlY, resetS, resetS)) {
                    entry.setting().reset();
                    refreshConflicts();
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
            boolean next = !pm.isBorderlessFullscreen();
            pm.setBorderlessFullscreen(next);
            if (this.minecraft != null && this.minecraft.getWindow() != null) {
                client.windowManager().setBorderlessEnabled(this.minecraft.getWindow().handle(), next);
            }
            client.saveActiveProfileQuietly();
            client.playTactileClick(next ? 1.25f : 0.98f);
            showToast(next ? "Borderless Fullscreen ON" : "Restored Windowed Mode", false);
            return true;
        }
        if (UiDraw.isInside(mx, my, leftX, curY + 31.0f, innerW, 25.0f)) {
            boolean next = !pm.isCustomTitleScreen();
            pm.setCustomTitleScreen(next);
            client.saveActiveProfileQuietly();
            client.playTactileClick(next ? 1.25f : 0.98f);
            showToast(next ? "CPUC Title Screen enabled" : "Vanilla Title Screen enabled", false);
            return true;
        }
        if (UiDraw.isInside(mx, my, leftX, curY + 58.0f, innerW, 25.0f)) {
            boolean next = !pm.isTactileUiSounds();
            pm.setTactileUiSounds(next);
            client.saveActiveProfileQuietly();
            if (next) {
                client.playTactileClick(1.25f);
            }
            showToast(next ? "Tactile UI Sounds ON" : "Tactile UI Sounds muted", false);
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
            return true;
        }
        if (UiDraw.isInside(mx, my, importX, shareY, importW, barH)) {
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
                    return true;
                }
                if (UiDraw.isInside(mx, my, dupX, bY, dupW, bH)) {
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
                    return true;
                }
                if (UiDraw.isInside(mx, my, delX, bY, delW, bH)) {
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
                    return true;
                }
                return true;
            }
            curY += rowH + rowGap;
        }
        return false;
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

        // Keybind tab capture
        if (viewMode == ViewMode.KEYBINDS && listeningEntry != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                listeningEntry = null;
                CpucClient.getInstance().playTactileClick(0.95f);
            } else if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
                listeningEntry.setting().unbind();
                listeningEntry = null;
                refreshConflicts();
                CpucClient.getInstance().playTactileClick(0.95f);
            } else {
                listeningEntry.setting().set(key);
                listeningEntry = null;
                refreshConflicts();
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
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (!newProfileInput.isEmpty()) {
                    newProfileInput = newProfileInput.substring(0, newProfileInput.length() - 1);
                }
                return true;
            }
            return true;
        }

        // Close on ClickGUI keybind or ESC
        int menuKey = CpucClient.getInstance().keybindManager()
                .requireGlobalSetting(KeybindManager.BIND_CLICKGUI).getKeyCode();
        if (key == GLFW.GLFW_KEY_ESCAPE || (menuKey != KeybindSetting.UNBOUND && key == menuKey)) {
            onClose();
            return true;
        }

        // Ctrl+F focuses search instantly
        if (key == GLFW.GLFW_KEY_F && event.hasControlDown()) {
            searchFocused = true;
            CpucClient.getInstance().playTactileClick(1.15f);
            return true;
        }

        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (settingsDrawer.isOpen() && settingsDrawer.charTyped(event)) {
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
