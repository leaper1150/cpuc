package dev.cpuc.ui.screen;

import com.mojang.blaze3d.platform.NativeImage;
import dev.cpuc.CpucClient;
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
import dev.cpuc.modules.training.PracticeArenaManager;
import dev.cpuc.ui.component.UiDraw;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.EditWorldScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelStorageException;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;
import net.minecraft.world.level.validation.ContentValidationException;
import org.lwjgl.glfw.GLFW;

/**
 * Flagship Prismatic Precision frosted-glass Singleplayer World Selector for CPUC.
 * Features async {@link LevelSummary} loading sorted by last-played descending,
 * decoded 32x32 world icons via {@link FaviconTexture#forWorld} with themed monogram fallbacks,
 * pill game-mode filtering, live search, inline frosted-glass delete confirmation modal,
 * and full mouseless Tab/keyboard navigation.
 */
public final class CpucSingleplayerScreen extends Screen {
    private static final float CARD_H = 54.0f;
    private static final float CARD_GAP = 7.0f;
    private static final float CARD_STAGGER_SEC = 0.018f;
    private static final float CARD_ENTRY_DURATION_SEC = 0.16f;
    private static final int COLOR_CREATIVE_CYAN = 0xFF38E8FF;
    private static final int COLOR_SPECTATOR_VIOLET = 0xFFB48CFF;
    private static final Pattern LEGACY_FORMATTING = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("\\s+");
    private static final DateTimeFormatter SHORT_DATE_FMT =
            DateTimeFormatter.ofPattern("MMM d", Locale.US).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter FULL_DATE_FMT =
            DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).withZone(ZoneId.systemDefault());

    private enum FilterTab {
        ALL("All Worlds"),
        CREATIVE("Creative"),
        SURVIVAL("Survival"),
        HARDCORE("Hardcore");

        final String label;

        FilterTab(String label) {
            this.label = label;
        }
    }

    private enum FocusZone {
        NONE,
        TABS,
        SEARCH,
        CARDS,
        ACTIONS
    }

    private record Rect(float x, float y, float w, float h) {
        boolean contains(double mx, double my) {
            return UiDraw.isInside(mx, my, x, y, w, h);
        }
    }

    private record CardHit(
            LevelSummary summary,
            int index,
            Rect card,
            Rect playBtn
    ) {
    }

    private static final class CachedWorldIcon {
        FaviconTexture texture;
        long lastModifiedMs = -1L;
        boolean attempted = false;
        boolean valid = false;

        void close() {
            if (texture != null) {
                try {
                    texture.close();
                } catch (Throwable ignored) {
                    // Best-effort cleanup on screen teardown
                }
                texture = null;
            }
            lastModifiedMs = -1L;
            attempted = false;
            valid = false;
        }
    }

    private final Screen parent;

    private final List<LevelSummary> allWorlds = new ArrayList<>();
    private final List<LevelSummary> visibleWorlds = new ArrayList<>();
    private final Map<String, CachedWorldIcon> iconCache = new HashMap<>();
    private final AtomicInteger loadGeneration = new AtomicInteger(0);
    private volatile boolean loadingWorlds = false;
    private String loadError = null;

    // Motion & choreography springs
    private final SpringFloat openSpring = SpringFloat.of(0.0f, 520.0f, 36.0f);
    private final SpringFloat scrollSpring = SpringFloat.of(0.0f, 520.0f, 38.0f);
    private float targetScroll = 0.0f;
    private float maxScroll = 0.0f;
    private float cascadeElapsed = 0.0f;
    private float caretBlinkTimer = 0.0f;

    // Navigation & selection state
    private FilterTab activeTab = FilterTab.ALL;
    private String searchQuery = "";
    private boolean searchInputFocused = false;
    private String selectedLevelId = null;

    private FocusZone focusZone = FocusZone.NONE;
    private int tabFocusIndex = 0;
    private int searchFocusIndex = 0; // 0 = search box, 1 = reload button, 2 = CPvP Practice button
    private int cardFocusIndex = 0;
    private int actionFocusIndex = 0; // 0..4 = Play World, Create New, Edit, Delete, Back
    private int lastMouseX = -1;
    private int lastMouseY = -1;

    // Double-click tracking
    private long lastCardClickMs = 0L;
    private String lastCardClickId = null;

    // Inline frosted-glass Delete Confirmation modal state
    private LevelSummary pendingDeleteWorld = null;
    private int deleteModalFocus = 1; // 0 = Delete World (crimson), 1 = Cancel (safe default)

    // Toast feedback
    private String toastMessage = "";
    private boolean toastError = false;
    private float toastTimer = 0.0f;

    // Cached layout geometry
    private float shellX, shellY, shellW, shellH;
    private float listX, listY, listW, listH;
    private Rect searchRect = new Rect(0, 0, 0, 0);
    private Rect searchClearRect = new Rect(0, 0, 0, 0);
    private Rect reloadRect = new Rect(0, 0, 0, 0);
    private Rect practiceRect = new Rect(0, 0, 0, 0);
    private Rect emptyPracticeRect = new Rect(0, 0, 0, 0);
    private final Rect[] tabRects = new Rect[FilterTab.values().length];
    private final Rect[] actionRects = new Rect[5];
    private final List<CardHit> cardHits = new ArrayList<>();

    // Delete modal layout geometry
    private Rect modalCardRect = new Rect(0, 0, 0, 0);
    private Rect modalDeleteBtnRect = new Rect(0, 0, 0, 0);
    private Rect modalCancelBtnRect = new Rect(0, 0, 0, 0);

    public CpucSingleplayerScreen(Screen parent) {
        super(Component.literal("CPUC Singleplayer"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        openSpring.snapTo(0.0f);
        openSpring.setTarget(1.0f);
        scrollSpring.snapTo(0.0f);
        targetScroll = 0.0f;
        cascadeElapsed = 0.0f;
        caretBlinkTimer = 0.0f;
        focusZone = FocusZone.NONE;
        searchInputFocused = false;
        pendingDeleteWorld = null;
        lastMouseX = -1;
        lastMouseY = -1;

        reloadWorlds(false);
    }

    @Override
    public void removed() {
        super.removed();
        loadGeneration.incrementAndGet();
        clearIconCache();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        playClick(0.95f);
        if (this.minecraft != null && this.minecraft.gui != null) {
            this.minecraft.gui.setScreen(this.parent != null ? this.parent : new CpucTitleScreen());
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        // Rendered inside extractRenderState with animated prism_card or custom title_bg.png
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
        Theme theme = frame.theme();
        GlassStyle style = frame.style();
        float dt = frame.dt();
        float elapsed = frame.elapsed();

        float open = ColorMath.clamp(openSpring.update(dt), 0.0f, 1.0f);
        cascadeElapsed += dt;
        caretBlinkTimer += dt;
        if (toastTimer > 0.0f) {
            toastTimer = Math.max(0.0f, toastTimer - dt);
        }

        if (lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            if (pendingDeleteWorld == null && !searchInputFocused) {
                focusZone = FocusZone.NONE;
            }
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        rebuildVisibleWorlds();

        // 1. Full-screen Prismatic Precision backdrop
        renderBackdrop(gui, mouseX, mouseY, elapsed, theme, style);

        // 2. Compute responsive shell & sub-region geometry
        computeLayout(open);

        // 3. Main centered frosted-glass shell
        CornerRadii shellRadii = CornerRadii.uniform(Math.max(12.0f, theme.cornerRadius() + 4.0f));
        GlassRenderer.drawGlassPanel(gui, shellX, shellY, shellW, shellH, shellRadii, style, 0.90f, 0.24f * open);
        GlassRenderer.drawRoundedRect(
                gui, shellX, shellY, shellW, shellH, shellRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.56f * open),
                ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.18f, theme.borderOpacity()) * open),
                1.1f
        );

        // Luminous top prismatic specular accent bar
        GlassRenderer.drawRoundedGradient(
                gui, shellX + 26.0f, shellY + 1.0f, shellW - 52.0f, 1.8f, CornerRadii.pill(1.8f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.92f * open),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.78f * open),
                false
        );

        boolean allowMainHover = pendingDeleteWorld == null;

        // 4. Header: Brand + Search + Reload + Pill Filter Tabs + World Count Pill
        renderHeader(gui, mouseX, mouseY, open, elapsed, allowMainHover, theme, style);

        // 5. Scrollable Frosted-Glass World Cards
        renderWorldCards(gui, mouseX, mouseY, open, dt, elapsed, allowMainHover, theme, style);

        // 6. Bottom Action Bar
        renderBottomActionBar(gui, mouseX, mouseY, open, allowMainHover, theme, style);

        // 7. Inline Frosted-Glass Delete Confirmation Modal
        if (pendingDeleteWorld != null) {
            renderDeleteModal(gui, mouseX, mouseY, open, theme, style);
        }

        // 8. Toast banner
        if (toastTimer > 0.0f) {
            float alpha = Math.min(1.0f, toastTimer / 0.35f);
            UiDraw.drawToast(gui, this.width, this.height, toastMessage, toastError, alpha, theme, style);
        }
    }

    private void renderBackdrop(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float elapsed,
            Theme theme, GlassStyle style
    ) {
        if (this.minecraft != null && this.minecraft.level != null) {
            UiDraw.drawBackdropVeil(gui, this.width, this.height, theme, 0.36f);
            return;
        }

        int deepBg = ColorMath.lerpArgb(0xFF050810, theme.glassBaseColor(), 0.55f);
        gui.fill(0, 0, this.width, this.height, deepBg);

        Optional<AssetOverrideManager.LoadedAsset> bgOverride = AssetOverrideManager.getInstance().getTitleBackground();
        if (bgOverride.isPresent()) {
            AssetOverrideManager.LoadedAsset asset = bgOverride.get();
            float srcAspect = (float) asset.width() / Math.max(1, asset.height());
            float dstAspect = (float) this.width / Math.max(1, this.height);
            int drawW;
            int drawH;
            if (dstAspect > srcAspect) {
                drawW = this.width;
                drawH = Math.round(this.width / srcAspect);
            } else {
                drawH = this.height;
                drawW = Math.round(this.height * srcAspect);
            }
            int drawX = (this.width - drawW) / 2;
            int drawY = (this.height - drawH) / 2;
            gui.blit(
                    RenderPipelines.GUI_TEXTURED, asset.textureId(),
                    drawX, drawY, 0.0f, 0.0f,
                    drawW, drawH, asset.width(), asset.height(), asset.width(), asset.height(), 0xFFFFFFFF
            );
            GlassRenderer.drawRoundedGradient(
                    gui, 0.0f, 0.0f, this.width, this.height, CornerRadii.ZERO,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.46f),
                    ColorMath.withAlphaF(0xFF04060C, 0.38f),
                    false
            );
            return;
        }

        GlassStyle backdropStyle = new GlassStyle(
                style.accentPrimary(), style.accentSecondary(), style.accentTertiary(),
                style.glassBaseColor(), style.glassOpacity(), style.blurStrength(),
                style.grainIntensity(), 0.0f, style.borderOpacity(), style.shadowOpacity(),
                Math.max(0.85f, style.cardShaderIntensity())
        );
        float relX = (float) mouseX / Math.max(1, this.width);
        float relY = (float) mouseY / Math.max(1, this.height);
        GlassRenderer.drawPrismCard(
                gui, 0.0f, 0.0f, this.width, this.height,
                CornerRadii.ZERO, backdropStyle, 0.53f,
                0.70f, 0.88f, relX, relY, elapsed * 0.58f
        );
        GlassRenderer.drawRoundedGradient(
                gui, 0.0f, 0.0f, this.width, this.height * 0.42f, CornerRadii.ZERO,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.12f),
                0x00000000,
                true
        );
        GlassRenderer.drawRoundedGradient(
                gui, 0.0f, this.height * 0.52f, this.width, this.height * 0.48f, CornerRadii.ZERO,
                0x00000000,
                ColorMath.withAlphaF(0xFF03050B, 0.64f),
                true
        );
    }

    private void computeLayout(float open) {
        shellW = Math.max(300.0f, Math.min(this.width - 28.0f, 780.0f));
        shellH = Math.max(212.0f, Math.min(this.height - 28.0f, 468.0f));
        shellX = (this.width - shellW) * 0.5f;
        shellY = (this.height - shellH) * 0.5f + (1.0f - open) * 12.0f;

        float pad = 16.0f;
        float rightEdge = shellX + shellW - pad;

        // Top-right: ⚡ CPvP Practice glowing CTA + Reload button + inline Search box on Row 1
        float topCtrlY = shellY + 15.0f;
        float topCtrlH = 22.0f;
        boolean compactHeader = shellW < 560.0f;
        String practiceLabel = compactHeader ? "⚡ Practice" : "⚡ CPvP Practice";
        float practiceW = Math.max(
                compactHeader ? 76.0f : 112.0f,
                CpucFonts.width(CpucFonts.Face.UI_BOLD, practiceLabel) + 18.0f
        );
        practiceRect = new Rect(rightEdge - practiceW, topCtrlY, practiceW, topCtrlH);

        float reloadW = compactHeader ? 58.0f : 72.0f;
        reloadRect = new Rect(practiceRect.x() - reloadW - 6.0f, topCtrlY, reloadW, topCtrlH);

        float brandReserve = compactHeader ? 148.0f : 168.0f;
        float availSearchW = Math.max(76.0f, Math.min(200.0f, reloadRect.x() - (shellX + pad + brandReserve) - 8.0f));
        searchRect = new Rect(reloadRect.x() - availSearchW - 6.0f, topCtrlY, availSearchW, topCtrlH);
        searchClearRect = new Rect(searchRect.x() + searchRect.w() - 18.0f, topCtrlY + 2.0f, 16.0f, topCtrlH - 4.0f);

        // Row 2: Pill filter tabs
        float tabX = shellX + pad;
        float tabY = shellY + 46.0f;
        float tabH = 20.0f;
        boolean compactTabs = shellW < 420.0f;
        float tabGap = compactTabs ? 4.0f : 6.0f;
        FilterTab[] tabs = FilterTab.values();
        for (int i = 0; i < tabs.length; i++) {
            boolean isActive = tabs[i] == activeTab;
            float labelW = CpucFonts.width(CpucFonts.Face.UI_BOLD, tabs[i].label);
            float tw = labelW + (isActive ? (compactTabs ? 18.0f : 24.0f) : (compactTabs ? 11.0f : 16.0f));
            tabRects[i] = new Rect(tabX, tabY, tw, tabH);
            tabX += tw + tabGap;
        }

        // Scrollable card list viewport
        float headerBottom = 78.0f;
        float footerH = 44.0f;
        listX = shellX + pad;
        listY = shellY + headerBottom;
        listW = shellW - pad * 2.0f;
        listH = Math.max(64.0f, shellH - headerBottom - footerH);

        // Bottom Action Bar (5 buttons: Play World, Create New, Edit, Delete, Back)
        float barY = shellY + shellH - 34.0f;
        float barH = 24.0f;
        float gap = 6.0f;
        float innerW = shellW - pad * 2.0f;

        float[] weights = {1.38f, 1.22f, 0.78f, 0.86f, 0.78f};
        float totalWeight = 0.0f;
        for (float w : weights) {
            totalWeight += w;
        }
        float totalGaps = gap * (weights.length - 1);
        float usableW = Math.max(240.0f, innerW - totalGaps);
        float maxRowW = Math.min(usableW, 560.0f);
        float curX = shellX + pad;

        for (int i = 0; i < 4; i++) {
            float bw = Math.round(maxRowW * (weights[i] / totalWeight));
            actionRects[i] = new Rect(curX, barY, bw, barH);
            curX += bw + gap;
        }
        float backW = Math.max(62.0f, Math.round(maxRowW * (weights[4] / totalWeight)));
        float backX = Math.max(curX, shellX + shellW - pad - backW);
        actionRects[4] = new Rect(backX, barY, Math.min(backW, shellX + shellW - pad - backX), barH);
    }

    private void renderHeader(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float open, float elapsed,
            boolean allowHover,
            Theme theme, GlassStyle style
    ) {
        float pad = 16.0f;

        // Faceted monogram + micro-kicker + Space Grotesk title
        GlassRenderer.drawCpucMonogram(gui, shellX + pad + 11.0f, shellY + 26.0f, 22.0f, style);
        float titleX = shellX + pad + 28.0f;
        CpucFonts.drawKicker(
                gui, "CPUC // SINGLEPLAYER",
                titleX, shellY + 12.5f,
                ColorMath.withAlphaF(theme.accentPrimary(), open), 0.64f
        );
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.DISPLAY_BOLD, "SINGLEPLAYER",
                titleX, shellY + 22.5f, 1.18f,
                ColorMath.withAlphaF(theme.textPrimary(), open), false
        );

        // Search input well (bright, high-contrast frosted well)
        boolean hoverSearch = allowHover && searchRect.contains(mouseX, mouseY);
        boolean focusSearch = allowHover && (searchInputFocused || (focusZone == FocusZone.SEARCH && searchFocusIndex == 0));
        CornerRadii searchR = CornerRadii.uniform(6.5f);
        GlassRenderer.drawRoundedRect(
                gui, searchRect.x(), searchRect.y(), searchRect.w(), searchRect.h(), searchR,
                ColorMath.withAlphaF(0xFF0A101E, (focusSearch ? 0.80f : (hoverSearch ? 0.70f : 0.58f)) * open),
                focusSearch
                        ? ColorMath.withAlphaF(theme.accentPrimary(), 0.90f * open)
                        : ColorMath.withAlphaF(0xFFFFFFFF, (hoverSearch ? 0.34f : 0.20f) * open),
                focusSearch ? 1.1f : 0.9f
        );
        if (focusZone == FocusZone.SEARCH && searchFocusIndex == 0) {
            ClickGuiScreen.drawFocusRing(gui, searchRect.x(), searchRect.y(), searchRect.w(), searchRect.h(), searchR, theme, open);
        }
        GlassRenderer.drawProceduralIcon(
                gui, IconId.SEARCH,
                searchRect.x() + 7.0f, searchRect.y() + (searchRect.h() - 10.0f) * 0.5f,
                10.0f,
                ColorMath.withAlphaF(focusSearch ? theme.accentPrimary() : theme.textSecondary(), open)
        );
        float textLeft = searchRect.x() + 21.0f;
        float textMaxW = searchRect.w() - (searchQuery.isEmpty() ? 27.0f : 39.0f);
        boolean showCaret = searchInputFocused && ((int) (caretBlinkTimer * 2.0f) & 1) == 0;
        if (searchQuery.isEmpty() && !searchInputFocused) {
            String placeholder = UiDraw.truncate(CpucFonts.Face.UI, "Search worlds...", textMaxW);
            int placeholderColor = ColorMath.lerpArgb(theme.textSecondary(), theme.textPrimary(), 0.25f);
            CpucFonts.drawUi(
                    gui, placeholder,
                    Math.round(textLeft),
                    Math.round(searchRect.y() + (searchRect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                    ColorMath.withAlphaF(placeholderColor, 0.78f * open)
            );
        } else {
            String display = UiDraw.truncate(CpucFonts.Face.UI, searchQuery, Math.max(8.0f, textMaxW - 4.0f));
            String withCaret = display + (showCaret ? "|" : "");
            CpucFonts.drawUi(
                    gui, withCaret,
                    Math.round(textLeft),
                    Math.round(searchRect.y() + (searchRect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                    ColorMath.withAlphaF(theme.textPrimary(), open)
            );
        }
        if (!searchQuery.isEmpty()) {
            boolean hoverClear = allowHover && searchClearRect.contains(mouseX, mouseY);
            GlassRenderer.drawProceduralIcon(
                    gui, IconId.CLOSE,
                    searchClearRect.x() + 4.0f, searchClearRect.y() + (searchClearRect.h() - 8.0f) * 0.5f,
                    8.0f,
                    ColorMath.withAlphaF(hoverClear ? UiDraw.COLOR_CRIMSON : theme.textSecondary(), open)
            );
        }

        // Reload button (↻ Reload / Load...)
        boolean loading = this.loadingWorlds;
        boolean compactHeader = shellW < 560.0f;
        boolean hoverReload = allowHover && reloadRect.contains(mouseX, mouseY);
        boolean focusReload = allowHover && focusZone == FocusZone.SEARCH && searchFocusIndex == 1;
        String reloadLabel = loading
                ? ("Load" + ".".repeat(((int) (elapsed * 3.0f)) % 3 + 1))
                : (compactHeader ? "↻ Sync" : "↻ Reload");
        CornerRadii refR = CornerRadii.uniform(6.5f);
        int refAccent = loading ? UiDraw.COLOR_EMERALD : theme.accentPrimary();
        int refFill = loading
                ? ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.20f * open)
                : ColorMath.withAlphaF(theme.accentPrimary(), ((hoverReload || focusReload) ? 0.26f : 0.14f) * open);
        int refBorder = ColorMath.withAlphaF(refAccent, (hoverReload || focusReload || loading ? 0.88f : 0.50f) * open);
        GlassRenderer.drawRoundedRect(gui, reloadRect.x(), reloadRect.y(), reloadRect.w(), reloadRect.h(), refR, refFill, refBorder, 0.95f);
        if (hoverReload) {
            GlassRenderer.drawSpotlightBorder(gui, reloadRect.x(), reloadRect.y(), reloadRect.w(), reloadRect.h(), refR, mouseX, mouseY, refAccent, 0.90f * open);
        }
        if (focusReload) {
            ClickGuiScreen.drawFocusRing(gui, reloadRect.x(), reloadRect.y(), reloadRect.w(), reloadRect.h(), refR, theme, open);
        }
        float rw = CpucFonts.width(CpucFonts.Face.UI_BOLD, reloadLabel);
        CpucFonts.drawUiBold(
                gui, reloadLabel,
                Math.round(reloadRect.x() + (reloadRect.w() - rw) * 0.5f),
                Math.round(reloadRect.y() + (reloadRect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                ColorMath.withAlphaF(loading ? UiDraw.COLOR_EMERALD : theme.textPrimary(), open)
        );

        // Glowing 1-click ⚡ CPvP Practice accent button
        boolean hoverPractice = allowHover && practiceRect.contains(mouseX, mouseY);
        boolean focusPractice = allowHover && focusZone == FocusZone.SEARCH && searchFocusIndex == 2;
        String practiceLabel = compactHeader ? "⚡ Practice" : "⚡ CPvP Practice";
        renderPracticeAccentButton(gui, practiceRect, practiceLabel, hoverPractice, focusPractice, mouseX, mouseY, open, elapsed, theme);

        // Row 2: Pill filter tabs
        FilterTab[] tabs = FilterTab.values();
        float lastTabRight = shellX + pad;
        for (int i = 0; i < tabs.length; i++) {
            Rect tr = tabRects[i];
            boolean selected = tabs[i] == activeTab;
            boolean hovered = allowHover && tr.contains(mouseX, mouseY);
            boolean focused = allowHover && focusZone == FocusZone.TABS && tabFocusIndex == i;
            CornerRadii pill = CornerRadii.pill(tr.h());
            int tabAccent = filterAccent(tabs[i], theme);

            int fill = selected
                    ? ColorMath.withAlphaF(tabAccent, 0.24f * open)
                    : ColorMath.withAlphaF(theme.glassBaseColor(), ((hovered || focused) ? 0.62f : 0.36f) * open);
            int border = selected
                    ? ColorMath.withAlphaF(tabAccent, 0.86f * open)
                    : ColorMath.withAlphaF(0xFFFFFFFF, (hovered ? 0.30f : 0.13f) * open);
            GlassRenderer.drawRoundedRect(gui, tr.x(), tr.y(), tr.w(), tr.h(), pill, fill, border, selected ? 1.05f : 0.85f);
            if (hovered && !selected) {
                GlassRenderer.drawSpotlightBorder(gui, tr.x(), tr.y(), tr.w(), tr.h(), pill, mouseX, mouseY, tabAccent, 0.72f * open);
            }
            if (focused) {
                ClickGuiScreen.drawFocusRing(gui, tr.x(), tr.y(), tr.w(), tr.h(), pill, theme, open);
            }

            float labelX = tr.x() + 8.0f;
            if (selected) {
                GlassRenderer.drawDiamondAccent(
                        gui, tr.x() + 8.5f, tr.y() + tr.h() * 0.5f, 4.8f,
                        ColorMath.withAlphaF(tabAccent, open)
                );
                labelX = tr.x() + 15.0f;
            }
            CpucFonts.drawUiBold(
                    gui, tabs[i].label,
                    Math.round(labelX),
                    Math.round(tr.y() + (tr.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                    ColorMath.withAlphaF(selected || hovered || focused ? theme.textPrimary() : theme.textSecondary(), open)
            );
            lastTabRight = tr.x() + tr.w();
        }

        // Right-aligned world count telemetry pill on Row 2
        String telemetry = buildHeaderTelemetry();
        float telW = CpucFonts.width(CpucFonts.Face.MONO, telemetry) + 14.0f;
        float telX = shellX + shellW - pad - telW;
        if (telX > lastTabRight + 10.0f) {
            UiDraw.drawPillBadge(
                    gui, telX, shellY + 47.0f, telemetry, CpucFonts.Face.MONO,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.52f * open),
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.14f * open),
                    ColorMath.withAlphaF(theme.textSecondary(), open),
                    18.0f
            );
        }

        // Hairline header divider
        GlassRenderer.drawRoundedRect(
                gui, shellX + pad, shellY + 72.0f, shellW - pad * 2.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * open)
        );
    }

    private String buildHeaderTelemetry() {
        if (loadingWorlds && allWorlds.isEmpty()) {
            return "SCANNING WORLDS...";
        }
        int shown = visibleWorlds.size();
        int total = allWorlds.size();
        if (shown != total) {
            return shown + " / " + total + (total == 1 ? " WORLD" : " WORLDS");
        }
        return total + (total == 1 ? " WORLD" : " WORLDS") + " // SHIFT FOR VANILLA";
    }

    private void renderWorldCards(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float open, float dt, float elapsed,
            boolean allowHover,
            Theme theme, GlassStyle style
    ) {
        cardHits.clear();
        int count = visibleWorlds.size();
        float totalContentH = count == 0 ? 0.0f : count * (CARD_H + CARD_GAP) - CARD_GAP;
        maxScroll = Math.max(0.0f, totalContentH - listH);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);
        scrollSpring.setTarget(targetScroll);
        float scroll = ColorMath.clamp(scrollSpring.update(dt), 0.0f, Math.max(0.0f, maxScroll + 16.0f));

        if (count == 0) {
            renderEmptyOrLoadingState(gui, mouseX, mouseY, open, elapsed, allowHover, theme);
            return;
        }
        emptyPracticeRect = new Rect(0, 0, 0, 0);

        float cardW = maxScroll > 0.5f ? listW - 8.0f : listW;

        gui.enableScissor(
                Math.round(listX - 3.0f), Math.round(listY - 2.0f),
                Math.round(listX + listW + 3.0f), Math.round(listY + listH + 2.0f)
        );

        float curY = listY - scroll;
        for (int i = 0; i < count; i++) {
            LevelSummary summary = visibleWorlds.get(i);
            float delay = Math.min(i, 12) * CARD_STAGGER_SEC;
            float entryT = Easings.easeOutCubic(ColorMath.clamp((cascadeElapsed - delay) / CARD_ENTRY_DURATION_SEC, 0.0f, 1.0f));
            float drawY = curY + (1.0f - entryT) * 9.0f;
            float cardAlpha = open * entryT;

            if (drawY + CARD_H >= listY - 8.0f && drawY <= listY + listH + 8.0f) {
                renderSingleWorldCard(
                        gui, summary, i,
                        listX, drawY, cardW, CARD_H,
                        mouseX, mouseY, cardAlpha, elapsed,
                        allowHover, theme, style
                );
            }
            curY += CARD_H + CARD_GAP;
        }

        gui.disableScissor();

        // Sleek vertical scrollbar
        if (maxScroll > 0.5f) {
            float trackX = listX + listW - 3.5f;
            GlassRenderer.drawRoundedRect(
                    gui, trackX, listY + 2.0f, 3.0f, listH - 4.0f, 1.5f,
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.08f * open)
            );
            float thumbH = Math.max(24.0f, (listH - 4.0f) * (listH / (listH + maxScroll)));
            float thumbY = listY + 2.0f + ((listH - 4.0f) - thumbH) * (scroll / maxScroll);
            GlassRenderer.drawRoundedRect(
                    gui, trackX, thumbY, 3.0f, thumbH, 1.5f,
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.72f * open)
            );
        }
    }

    private void renderSingleWorldCard(
            GuiGraphicsExtractor gui,
            LevelSummary summary, int index,
            float x, float y, float w, float h,
            int mouseX, int mouseY,
            float alpha, float elapsed,
            boolean allowHover,
            Theme theme, GlassStyle style
    ) {
        String levelId = summary.getLevelId();
        boolean selected = levelId.equals(selectedLevelId);
        boolean inViewport = UiDraw.isInside(mouseX, mouseY, listX, listY, listW, listH);
        boolean hovered = allowHover && inViewport && UiDraw.isInside(mouseX, mouseY, x, y, w, h);
        boolean focused = allowHover && focusZone == FocusZone.CARDS && cardFocusIndex == index;
        boolean playable = summary.primaryActionActive();

        CornerRadii cardR = CornerRadii.uniform(9.0f);

        // Seeded prism_card shimmer for selected or hovered cards
        if (selected || hovered) {
            float seed = ((levelId.hashCode() & 0xFFFF) / 65535.0f);
            float relX = ColorMath.clamp((mouseX - x) / Math.max(1.0f, w), 0.0f, 1.0f);
            float relY = ColorMath.clamp((mouseY - y) / Math.max(1.0f, h), 0.0f, 1.0f);
            GlassRenderer.drawPrismCard(
                    gui, x, y, w, h, cardR, style, seed,
                    (selected ? 0.55f : 0.34f) * alpha,
                    (selected ? 0.28f : 0.18f) * alpha,
                    relX, relY, elapsed * 0.6f
            );
        }

        int fill = selected
                ? ColorMath.withAlphaF(theme.accentPrimary(), 0.14f * alpha)
                : ColorMath.withAlphaF(theme.glassBaseColor(), ((hovered || focused) ? 0.62f : 0.44f) * alpha);
        int border = selected
                ? ColorMath.withAlphaF(theme.accentPrimary(), 0.82f * alpha)
                : ColorMath.withAlphaF(0xFFFFFFFF, (hovered ? 0.30f : 0.13f) * alpha);

        GlassRenderer.drawRoundedRect(gui, x, y, w, h, cardR, fill, border, selected ? 1.15f : 0.9f);

        if (hovered) {
            GlassRenderer.drawSpotlightBorder(gui, x, y, w, h, cardR, mouseX, mouseY, theme.accentPrimary(), 0.84f * alpha);
        }
        if (focused) {
            ClickGuiScreen.drawFocusRing(gui, x, y, w, h, cardR, theme, alpha);
        }

        // Active selection chamfered aurora accent bar on left edge
        if (selected) {
            GlassRenderer.drawRoundedGradient(
                    gui, x + 2.0f, y + 9.0f, 2.6f, h - 18.0f, CornerRadii.pill(2.6f),
                    ColorMath.withAlphaF(theme.accentPrimary(), alpha),
                    ColorMath.withAlphaF(theme.accentSecondary(), alpha),
                    true
            );
        }

        // 1. Left: 32x32 world thumbnail decoded from summary.getIcon() or themed monogram fallback
        float iconX = x + 10.0f;
        float iconY = y + (h - 32.0f) * 0.5f;
        renderWorldIcon(gui, summary, iconX, iconY, alpha, theme);

        // 2. Right cluster layout (Top row: [CHEATS] [GAME MODE] [VERSION]; Bottom row: [Play])
        float rightPad = 10.0f;
        float rightEdge = x + w - rightPad;
        float badgeY = y + 8.0f;
        float badgeH = 15.5f;
        float badgeCursor = rightEdge;
        float minBadgeLeft = x + 152.0f;

        // Version pill (e.g. 26.2)
        String versionText = resolveVersionLabel(summary);
        if (!versionText.isEmpty()) {
            boolean warnVersion = !summary.isCompatible() || summary.isDowngrade();
            int verColor = warnVersion ? UiDraw.COLOR_AMBER : theme.textSecondary();
            float vw = CpucFonts.width(CpucFonts.Face.MONO, versionText) + 12.0f;
            float vx = badgeCursor - vw;
            if (vx >= minBadgeLeft) {
                UiDraw.drawPillBadge(
                        gui, vx, badgeY, versionText, CpucFonts.Face.MONO,
                        warnVersion
                                ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.16f * alpha)
                                : ColorMath.withAlphaF(theme.glassBaseColor(), 0.64f * alpha),
                        warnVersion
                                ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.56f * alpha)
                                : ColorMath.withAlphaF(0xFFFFFFFF, 0.18f * alpha),
                        ColorMath.withAlphaF(verColor, alpha),
                        badgeH
                );
                badgeCursor = vx - 5.0f;
            }
        }

        // Game mode badge (CREATIVE cyan / SURVIVAL emerald / HARDCORE crimson / etc.)
        ModeBadge modeBadge = resolveModeBadge(summary);
        float mw = CpucFonts.width(CpucFonts.Face.MONO, modeBadge.label()) + 12.0f;
        float mx = badgeCursor - mw;
        if (mx >= minBadgeLeft) {
            UiDraw.drawPillBadge(
                    gui, mx, badgeY, modeBadge.label(), CpucFonts.Face.MONO,
                    ColorMath.withAlphaF(modeBadge.color(), 0.16f * alpha),
                    ColorMath.withAlphaF(modeBadge.color(), 0.58f * alpha),
                    ColorMath.withAlphaF(modeBadge.color(), alpha),
                    badgeH
            );
            badgeCursor = mx - 5.0f;
        }

        // Optional PRACTICE / CHEATS / LOCKED badge
        if (PracticeArenaManager.getInstance().isPracticeWorld(levelId)) {
            String practiceTag = "PRACTICE";
            float pw = CpucFonts.width(CpucFonts.Face.MONO, practiceTag) + 12.0f;
            float px = badgeCursor - pw;
            if (px >= minBadgeLeft + 24.0f) {
                UiDraw.drawPillBadge(
                        gui, px, badgeY, practiceTag, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(theme.accentPrimary(), 0.20f * alpha),
                        ColorMath.withAlphaF(theme.accentPrimary(), 0.72f * alpha),
                        ColorMath.withAlphaF(theme.accentPrimary(), alpha),
                        badgeH
                );
                badgeCursor = px - 5.0f;
            }
        }
        if (summary.isLocked()) {
            String lockText = "LOCKED";
            float lw = CpucFonts.width(CpucFonts.Face.MONO, lockText) + 12.0f;
            float lx = badgeCursor - lw;
            if (lx >= minBadgeLeft + 24.0f) {
                UiDraw.drawPillBadge(
                        gui, lx, badgeY, lockText, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, 0.18f * alpha),
                        ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, 0.64f * alpha),
                        ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, alpha),
                        badgeH
                );
                badgeCursor = lx - 5.0f;
            }
        } else if (summary.hasCommands()) {
            String cheatsText = "CHEATS";
            float cw = CpucFonts.width(CpucFonts.Face.MONO, cheatsText) + 12.0f;
            float cx = badgeCursor - cw;
            if (cx >= minBadgeLeft + 24.0f) {
                UiDraw.drawPillBadge(
                        gui, cx, badgeY, cheatsText, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.15f * alpha),
                        ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.54f * alpha),
                        ColorMath.withAlphaF(UiDraw.COLOR_AMBER, alpha),
                        badgeH
                );
                badgeCursor = cx - 5.0f;
            }
        }

        float topRightLeftmost = badgeCursor;

        // Bottom-right quick Play button
        float actY = y + 29.0f;
        float actH = 18.0f;
        float playW = 46.0f;
        Rect playRect = new Rect(rightEdge - playW, actY, playW, actH);
        float quickAlpha = playable
                ? ((hovered || selected || focused) ? alpha : alpha * 0.74f)
                : alpha * 0.34f;
        boolean hoverPlay = playable && allowHover && inViewport && playRect.contains(mouseX, mouseY);
        UiDraw.drawGlassButton(
                gui, playRect.x(), playRect.y(), playRect.w(), playRect.h(),
                "Play", null, hoverPlay, playable && (hovered || selected || focused), false,
                mouseX, mouseY, theme, style, quickAlpha
        );

        // 3. Middle text column (World Name, Folder + Relative Last Played, Info / Status)
        float midX = x + 51.0f;
        float topMaxW = Math.max(60.0f, topRightLeftmost - midX - 8.0f);
        float bottomMaxW = Math.max(60.0f, playRect.x() - midX - 10.0f);

        // Line 1: World Name (Space Grotesk Bold)
        String rawName = (summary.getLevelName() == null || summary.getLevelName().isBlank())
                ? levelId
                : summary.getLevelName();
        String displayName = UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, rawName, topMaxW);
        CpucFonts.drawDisplayBold(
                gui, displayName,
                Math.round(midX), Math.round(y + 8.0f),
                ColorMath.withAlphaF(playable ? theme.textPrimary() : theme.textSecondary(), alpha)
        );

        // Line 2: Folder name + relative last-played time
        String lastPlayedStr = formatLastPlayed(summary.getLastPlayed());
        String metaLine = levelId + "  •  " + lastPlayedStr;
        String clippedMeta = UiDraw.truncate(CpucFonts.Face.MONO, metaLine, Math.min(topMaxW + 40.0f, bottomMaxW + 32.0f));
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.MONO, clippedMeta,
                midX, y + 22.5f, 0.88f,
                ColorMath.withAlphaF(theme.textSecondary(), 0.92f * alpha), false
        );

        // Line 3: World status / info line
        String statusLine = resolveWorldStatusLine(summary);
        int statusColor = summary.isLocked()
                ? UiDraw.COLOR_CRIMSON
                : (summary.isDisabled() || summary.isDowngrade()
                        ? UiDraw.COLOR_AMBER
                        : theme.textMuted());
        String clippedStatus = UiDraw.truncate(CpucFonts.Face.UI, statusLine, bottomMaxW);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.UI, clippedStatus,
                midX, y + 36.5f, 0.90f,
                ColorMath.withAlphaF(statusColor, alpha), false
        );

        cardHits.add(new CardHit(
                summary, index,
                new Rect(x, y, w, h),
                playRect
        ));
    }

    private void renderWorldIcon(
            GuiGraphicsExtractor gui,
            LevelSummary summary,
            float x, float y,
            float alpha,
            Theme theme
    ) {
        CornerRadii frameR = CornerRadii.uniform(7.0f);
        CachedWorldIcon cached = resolveWorldIcon(summary);
        if (cached != null && cached.valid && cached.texture != null) {
            GlassRenderer.drawRoundedRect(
                    gui, x - 1.0f, y - 1.0f, 34.0f, 34.0f, CornerRadii.uniform(6.0f),
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.72f * alpha),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.42f * alpha),
                    0.9f
            );
            gui.blit(
                    RenderPipelines.GUI_TEXTURED,
                    cached.texture.textureLocation(),
                    Math.round(x), Math.round(y),
                    0.0f, 0.0f, 32, 32, 32, 32
            );
            return;
        }

        // Sleek deterministic themed monogram tile fallback
        ModeBadge mode = resolveModeBadge(summary);
        String key = summary.getLevelId() != null ? summary.getLevelId() : "world";
        float hue = ((Math.abs(key.hashCode()) % 360) + 360) % 360;
        int seedTint = ColorMath.hsvToArgb(hue, 0.60f, 0.92f);
        int topCol = ColorMath.lerpArgb(mode.color(), seedTint, 0.42f);
        int botCol = ColorMath.lerpArgb(theme.accentSecondary(), theme.glassBaseColor(), 0.55f);

        GlassRenderer.drawRoundedGradient(
                gui, x, y, 32.0f, 32.0f, frameR,
                ColorMath.withAlphaF(topCol, 0.34f * alpha),
                ColorMath.withAlphaF(botCol, 0.65f * alpha),
                true
        );
        GlassRenderer.drawRoundedRect(
                gui, x, y, 32.0f, 32.0f, frameR,
                0, ColorMath.withAlphaF(topCol, 0.72f * alpha), 1.0f
        );

        String initials = computeMonogram(summary.getLevelName(), summary.getLevelId());
        float scale = 1.15f;
        float iw = CpucFonts.scaledWidth(CpucFonts.Face.DISPLAY_BOLD, initials, scale);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.DISPLAY_BOLD, initials,
                x + (32.0f - iw) * 0.5f,
                y + (32.0f - CpucFonts.lineHeight() * scale) * 0.5f + 0.5f,
                scale, ColorMath.withAlphaF(theme.textPrimary(), alpha), false
        );
    }

    private CachedWorldIcon resolveWorldIcon(LevelSummary summary) {
        if (this.minecraft == null || summary == null) {
            return null;
        }
        String levelId = summary.getLevelId();
        Path iconPath = summary.getIcon();
        if (levelId == null || levelId.isEmpty() || iconPath == null) {
            return null;
        }

        CachedWorldIcon cached = iconCache.computeIfAbsent(levelId, k -> new CachedWorldIcon());
        if (cached.attempted) {
            return cached;
        }
        cached.attempted = true;

        try {
            if (!Files.isRegularFile(iconPath)) {
                cached.valid = false;
                return cached;
            }
            long modMs = Files.getLastModifiedTime(iconPath).toMillis();
            if (cached.valid && cached.texture != null && cached.lastModifiedMs == modMs) {
                return cached;
            }
            cached.lastModifiedMs = modMs;

            try (InputStream in = Files.newInputStream(iconPath)) {
                NativeImage image = NativeImage.read(in);
                if (image.getWidth() != 64 || image.getHeight() != 64) {
                    image.close();
                    cached.valid = false;
                    return cached;
                }
                if (cached.texture == null) {
                    cached.texture = FaviconTexture.forWorld(this.minecraft.getTextureManager(), levelId);
                }
                cached.texture.upload(image);
                cached.valid = true;
            }
        } catch (Throwable ignored) {
            cached.valid = false;
        }
        return cached;
    }

    private void renderPracticeAccentButton(
            GuiGraphicsExtractor gui,
            Rect rect,
            String label,
            boolean hovered,
            boolean focused,
            int mouseX,
            int mouseY,
            float open,
            float elapsed,
            Theme theme
    ) {
        CornerRadii r = CornerRadii.uniform(6.5f);
        float pulse = 0.72f + 0.22f * (float) Math.sin(elapsed * 3.2f);

        // Soft outer luminous halo
        GlassRenderer.drawRoundedRect(
                gui,
                rect.x() - 1.5f, rect.y() - 1.5f, rect.w() + 3.0f, rect.h() + 3.0f,
                CornerRadii.uniform(8.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), ((hovered || focused) ? 0.22f : 0.12f * pulse) * open),
                0,
                0.0f
        );

        // Luminous prismatic gradient fill
        float fillAlpha = (hovered || focused ? 0.44f : 0.28f) * open;
        GlassRenderer.drawRoundedGradient(
                gui,
                rect.x(), rect.y(), rect.w(), rect.h(),
                r,
                ColorMath.withAlphaF(theme.accentPrimary(), fillAlpha),
                ColorMath.withAlphaF(theme.accentSecondary(), fillAlpha * 0.92f),
                false
        );

        // Crisp glowing border
        int borderColor = ColorMath.lerpArgb(theme.accentPrimary(), 0xFFFFFFFF, hovered || focused ? 0.38f : 0.18f);
        GlassRenderer.drawRoundedRect(
                gui,
                rect.x(), rect.y(), rect.w(), rect.h(),
                r,
                0,
                ColorMath.withAlphaF(borderColor, ((hovered || focused) ? 0.98f : 0.78f * pulse) * open),
                hovered || focused ? 1.2f : 1.0f
        );

        if (hovered) {
            GlassRenderer.drawSpotlightBorder(gui, rect.x(), rect.y(), rect.w(), rect.h(), r, mouseX, mouseY, 0xFFFFFFFF, 0.92f * open);
        }
        if (focused) {
            ClickGuiScreen.drawFocusRing(gui, rect.x(), rect.y(), rect.w(), rect.h(), r, theme, open);
        }

        float lw = CpucFonts.width(CpucFonts.Face.UI_BOLD, label);
        CpucFonts.drawUiBold(
                gui, label,
                Math.round(rect.x() + (rect.w() - lw) * 0.5f),
                Math.round(rect.y() + (rect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                ColorMath.withAlphaF(0xFFFFFFFF, open)
        );
    }

    private void renderEmptyOrLoadingState(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float open, float elapsed,
            boolean allowHover,
            Theme theme
    ) {
        boolean showPracticeHeroCta = !loadingWorlds
                && (loadError == null || loadError.isEmpty())
                && searchQuery.isBlank()
                && activeTab == FilterTab.ALL;

        float boxH = showPracticeHeroCta ? 114.0f : 84.0f;
        float boxY = listY + Math.max(8.0f, (listH - boxH) * 0.35f);
        CornerRadii r = CornerRadii.uniform(10.0f);
        GlassRenderer.drawRoundedRect(
                gui, listX, boxY, listW, boxH, r,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.44f * open),
                ColorMath.withAlphaF(showPracticeHeroCta ? theme.accentPrimary() : 0xFFFFFFFF, (showPracticeHeroCta ? 0.28f : 0.13f) * open),
                0.95f
        );

        String heading;
        String subtitle;
        if (loadingWorlds) {
            int dots = ((int) (elapsed * 3.0f)) % 3 + 1;
            heading = "Loading worlds" + ".".repeat(dots);
            subtitle = "Scanning your local saves directory asynchronously.";
        } else if (loadError != null && !loadError.isEmpty()) {
            heading = "Unable to read saved worlds";
            subtitle = loadError;
        } else if (!searchQuery.isBlank()) {
            heading = "No worlds match \"" + UiDraw.truncate(CpucFonts.Face.UI_BOLD, searchQuery, 180.0f) + "\"";
            subtitle = "Clear your search query or switch game-mode filter tabs.";
        } else if (activeTab != FilterTab.ALL) {
            heading = "No " + activeTab.label + " worlds found";
            subtitle = "Switch back to All Worlds or create a new " + activeTab.label.toLowerCase(Locale.ROOT) + " world below.";
        } else {
            heading = "No worlds yet. Launch a Practice Arena or create a world!";
            subtitle = "Drop straight into an auto-stocked Obsidian CPvP Arena in 1 click, or create a custom world below.";
        }

        float textStartY = showPracticeHeroCta ? boxY + 18.0f : boxY + 24.0f;
        float hw = CpucFonts.width(CpucFonts.Face.DISPLAY_BOLD, heading);
        CpucFonts.drawDisplayBold(
                gui, UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, heading, listW - 24.0f),
                Math.round(listX + Math.max(12.0f, (listW - hw) * 0.5f)), Math.round(textStartY),
                ColorMath.withAlphaF(theme.textPrimary(), open)
        );
        float sw = CpucFonts.width(CpucFonts.Face.UI, subtitle);
        CpucFonts.drawUi(
                gui, UiDraw.truncate(CpucFonts.Face.UI, subtitle, listW - 24.0f),
                Math.round(listX + Math.max(12.0f, (listW - sw) * 0.5f)), Math.round(textStartY + 20.0f),
                ColorMath.withAlphaF(loadError != null ? UiDraw.COLOR_CRIMSON : theme.textSecondary(), open)
        );

        if (showPracticeHeroCta) {
            String heroLabel = "⚡ CPvP Practice";
            float btnW = Math.min(listW - 32.0f, Math.max(146.0f, CpucFonts.width(CpucFonts.Face.UI_BOLD, heroLabel) + 34.0f));
            float btnH = 26.0f;
            emptyPracticeRect = new Rect(listX + (listW - btnW) * 0.5f, boxY + boxH - btnH - 16.0f, btnW, btnH);
            boolean hoverHero = allowHover && emptyPracticeRect.contains(mouseX, mouseY);
            renderPracticeAccentButton(gui, emptyPracticeRect, heroLabel, hoverHero, false, mouseX, mouseY, open, elapsed, theme);
        } else {
            emptyPracticeRect = new Rect(0, 0, 0, 0);
        }
    }

    private void renderBottomActionBar(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float open, boolean allowHover,
            Theme theme, GlassStyle style
    ) {
        float pad = 16.0f;
        GlassRenderer.drawRoundedRect(
                gui, shellX + pad, shellY + shellH - 42.0f, shellW - pad * 2.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * open)
        );

        LevelSummary selected = getSelectedWorld();
        boolean canPlay = selected != null && selected.primaryActionActive();
        boolean canEdit = selected != null && selected.canEdit();
        boolean canDelete = selected != null && selected.canDelete();

        boolean compactBar = shellW < 500.0f;
        String[] labels = compactBar
                ? new String[]{"Play", "Create", "Edit", "Delete", "Back"}
                : new String[]{"Play World", "Create New", "Edit", "Delete", "Back"};
        IconId[] icons = {IconId.CRYSTAL, IconId.PIN, IconId.GEAR, IconId.CLOSE, IconId.RESET};
        boolean[] enabled = {canPlay, true, canEdit, canDelete, true};

        for (int i = 0; i < 5; i++) {
            Rect r = actionRects[i];
            boolean hovered = allowHover && enabled[i] && r.contains(mouseX, mouseY);
            boolean focused = allowHover && focusZone == FocusZone.ACTIONS && actionFocusIndex == i;
            boolean primary = i == 0 && canPlay;
            boolean danger = i == 3 && canDelete;
            float btnAlpha = enabled[i] ? open : open * 0.42f;

            UiDraw.drawGlassButton(
                    gui, r.x(), r.y(), r.w(), r.h(),
                    labels[i], compactBar ? null : icons[i],
                    hovered || focused, primary, danger,
                    mouseX, mouseY, theme, style, btnAlpha
            );
            if (focused) {
                ClickGuiScreen.drawFocusRing(gui, r.x(), r.y(), r.w(), r.h(), buttonRadii(r.h(), theme), theme, open);
            }
        }
    }

    private void renderDeleteModal(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float open,
            Theme theme, GlassStyle style
    ) {
        gui.fill(0, 0, this.width, this.height, 0x9604070E);

        LevelSummary target = pendingDeleteWorld;
        String worldName = (target.getLevelName() == null || target.getLevelName().isBlank())
                ? target.getLevelId()
                : target.getLevelName();

        float mw = Math.min(392.0f, this.width - 36.0f);
        float mh = 158.0f;
        float mx = (this.width - mw) * 0.5f;
        float my = (this.height - mh) * 0.5f;
        modalCardRect = new Rect(mx, my, mw, mh);

        CornerRadii cardR = CornerRadii.uniform(12.0f);
        GlassRenderer.drawGlassPanel(gui, mx, my, mw, mh, cardR, style, 0.94f, 0.30f * open);
        GlassRenderer.drawRoundedRect(
                gui, mx, my, mw, mh, cardR,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.84f * open),
                ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, 0.72f * open),
                1.15f
        );
        GlassRenderer.drawRoundedGradient(
                gui, mx + 24.0f, my + 1.0f, mw - 48.0f, 1.8f, CornerRadii.pill(1.8f),
                ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, 0.96f),
                ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.78f),
                false
        );

        float pad = 18.0f;
        float innerW = mw - pad * 2.0f;

        CpucFonts.drawKicker(gui, "CPUC // PERMANENT ACTION", mx + pad, my + 13.0f, UiDraw.COLOR_CRIMSON, 0.64f);
        CpucFonts.drawScaled(gui, CpucFonts.Face.DISPLAY_BOLD, "DELETE WORLD", mx + pad, my + 24.0f, 1.15f, theme.textPrimary(), false);

        GlassRenderer.drawRoundedRect(
                gui, mx + pad, my + 44.0f, innerW, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f)
        );

        String question = "Delete '" + UiDraw.truncate(CpucFonts.Face.UI_BOLD, worldName, innerW - 72.0f) + "'?";
        CpucFonts.drawUiBold(
                gui, question,
                Math.round(mx + pad), Math.round(my + 55.0f),
                theme.textPrimary()
        );
        CpucFonts.drawUi(
                gui, UiDraw.truncate(CpucFonts.Face.UI, "This world will be permanently deleted.", innerW),
                Math.round(mx + pad), Math.round(my + 71.0f),
                theme.textSecondary()
        );
        String folderTag = "FOLDER // " + UiDraw.truncate(CpucFonts.Face.MONO, target.getLevelId(), innerW - 76.0f);
        UiDraw.drawPillBadge(
                gui, mx + pad, my + 90.0f, folderTag, CpucFonts.Face.MONO,
                ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, 0.14f),
                ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, 0.44f),
                ColorMath.withAlphaF(0xFFFFC4CF, 0.96f),
                17.0f
        );

        // Modal bottom buttons: crimson [Delete World] + [Cancel]
        float btnH = 24.0f;
        float btnY = my + mh - 36.0f;
        float gap = 8.0f;
        float halfW = (innerW - gap) * 0.5f;
        modalDeleteBtnRect = new Rect(mx + pad, btnY, halfW, btnH);
        modalCancelBtnRect = new Rect(mx + pad + halfW + gap, btnY, halfW, btnH);

        boolean hoverDel = modalDeleteBtnRect.contains(mouseX, mouseY);
        boolean hoverCancel = modalCancelBtnRect.contains(mouseX, mouseY);
        boolean focusDel = deleteModalFocus == 0;
        boolean focusCancel = deleteModalFocus == 1;

        UiDraw.drawGlassButton(
                gui, modalDeleteBtnRect.x(), modalDeleteBtnRect.y(), modalDeleteBtnRect.w(), modalDeleteBtnRect.h(),
                "Delete World", IconId.CLOSE, hoverDel || focusDel, false, true, mouseX, mouseY, theme, style
        );
        if (focusDel) {
            ClickGuiScreen.drawFocusRing(gui, modalDeleteBtnRect.x(), modalDeleteBtnRect.y(),
                    modalDeleteBtnRect.w(), modalDeleteBtnRect.h(), buttonRadii(btnH, theme), theme, 1.0f);
        }

        UiDraw.drawGlassButton(
                gui, modalCancelBtnRect.x(), modalCancelBtnRect.y(), modalCancelBtnRect.w(), modalCancelBtnRect.h(),
                "Cancel", null, hoverCancel || focusCancel, false, false, mouseX, mouseY, theme, style
        );
        if (focusCancel) {
            ClickGuiScreen.drawFocusRing(gui, modalCancelBtnRect.x(), modalCancelBtnRect.y(),
                    modalCancelBtnRect.w(), modalCancelBtnRect.h(), buttonRadii(btnH, theme), theme, 1.0f);
        }
    }

    // -------------------------------------------------------------------------
    // Input Handling (Mouse + Scroll + Full Mouseless Tab / Keyboard Navigation)
    // -------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != 0) {
            return super.mouseClicked(event, doubleClick);
        }
        double mx = event.x();
        double my = event.y();

        if (pendingDeleteWorld != null) {
            return handleDeleteModalMouseClick(mx, my);
        }

        // Search clear button
        if (!searchQuery.isEmpty() && searchClearRect.contains(mx, my)) {
            playClick(0.95f);
            searchQuery = "";
            searchInputFocused = true;
            focusZone = FocusZone.SEARCH;
            searchFocusIndex = 0;
            targetScroll = 0.0f;
            return true;
        }

        // Search input box
        if (searchRect.contains(mx, my)) {
            playClick(1.14f);
            searchInputFocused = true;
            focusZone = FocusZone.SEARCH;
            searchFocusIndex = 0;
            caretBlinkTimer = 0.0f;
            return true;
        }
        searchInputFocused = false;
        focusZone = FocusZone.NONE;

        // Reload button
        if (reloadRect.contains(mx, my)) {
            playClick(1.28f);
            reloadWorlds(true);
            return true;
        }

        // 1-Click ⚡ CPvP Practice header button
        if (practiceRect.contains(mx, my)) {
            launchPracticeArena();
            return true;
        }

        // Empty-worlds hero card ⚡ CPvP Practice button
        if (emptyPracticeRect.w() > 0.0f && emptyPracticeRect.contains(mx, my)) {
            launchPracticeArena();
            return true;
        }

        // Filter tabs
        FilterTab[] tabs = FilterTab.values();
        for (int i = 0; i < tabs.length; i++) {
            if (tabRects[i] != null && tabRects[i].contains(mx, my)) {
                switchTab(tabs[i]);
                return true;
            }
        }

        // World cards (inside viewport)
        if (UiDraw.isInside(mx, my, listX, listY, listW, listH)) {
            for (CardHit hit : cardHits) {
                if (hit.playBtn().contains(mx, my)) {
                    selectedLevelId = hit.summary().getLevelId();
                    cardFocusIndex = hit.index();
                    launchWorld(hit.summary());
                    return true;
                }
                if (hit.card().contains(mx, my)) {
                    long now = System.currentTimeMillis();
                    String id = hit.summary().getLevelId();
                    boolean isDouble = doubleClick
                            || (id.equals(lastCardClickId) && (now - lastCardClickMs) < 340L);
                    lastCardClickMs = now;
                    lastCardClickId = id;
                    selectedLevelId = id;
                    cardFocusIndex = hit.index();
                    if (isDouble) {
                        launchWorld(hit.summary());
                    } else {
                        playClick(1.16f);
                    }
                    return true;
                }
            }
        }

        // Bottom action buttons
        for (int i = 0; i < actionRects.length; i++) {
            if (actionRects[i] != null && actionRects[i].contains(mx, my)) {
                activateBottomAction(i);
                return true;
            }
        }

        return super.mouseClicked(event, doubleClick);
    }

    private boolean handleDeleteModalMouseClick(double mx, double my) {
        if (!modalCardRect.contains(mx, my) || modalCancelBtnRect.contains(mx, my)) {
            closeDeleteModal();
            return true;
        }
        if (modalDeleteBtnRect.contains(mx, my)) {
            confirmDeleteWorld();
            return true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (pendingDeleteWorld != null) {
            return true;
        }
        if (UiDraw.isInside(mouseX, mouseY, listX, listY, listW, listH) && maxScroll > 0.0f) {
            targetScroll = ColorMath.clamp(targetScroll - (float) scrollY * 32.0f, 0.0f, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();

        if (pendingDeleteWorld != null) {
            return handleDeleteModalKeyPressed(event);
        }

        // Escape: unfocus search first, otherwise return to parent screen
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (searchInputFocused) {
                searchInputFocused = false;
                focusZone = FocusZone.NONE;
                playClick(0.95f);
                return true;
            }
            onClose();
            return true;
        }

        // Inline search text editing when active
        if (searchInputFocused) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (!searchQuery.isEmpty()) {
                    searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                    targetScroll = 0.0f;
                }
                return true;
            }
            if (event.isPaste() && this.minecraft != null) {
                String clip = sanitizeSingleLine(this.minecraft.keyboardHandler.getClipboard());
                if (!clip.isEmpty()) {
                    searchQuery = clampLen(searchQuery + clip, 48);
                    targetScroll = 0.0f;
                }
                return true;
            }
            if (key == GLFW.GLFW_KEY_TAB) {
                searchInputFocused = false;
                cycleFocusTab(event.hasShiftDown());
                return true;
            }
            if (key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                searchInputFocused = false;
                if (!visibleWorlds.isEmpty()) {
                    focusZone = FocusZone.CARDS;
                    cardFocusIndex = 0;
                    syncSelectionToFocusedCard();
                    ensureCardVisible(cardFocusIndex);
                } else {
                    focusZone = FocusZone.ACTIONS;
                    actionFocusIndex = 1;
                }
                playClick(1.12f);
                return true;
            }
            return true;
        }

        // Global shortcut: Ctrl+F focuses inline search
        if (key == GLFW.GLFW_KEY_F && event.hasControlDown()) {
            focusZone = FocusZone.SEARCH;
            searchFocusIndex = 0;
            searchInputFocused = true;
            caretBlinkTimer = 0.0f;
            playClick(1.14f);
            return true;
        }

        // Global shortcut: R reloads worlds
        if (key == GLFW.GLFW_KEY_R && !event.hasControlDown()) {
            playClick(1.28f);
            reloadWorlds(true);
            return true;
        }

        // Global shortcut: Delete opens delete confirmation modal for selected world
        if (key == GLFW.GLFW_KEY_DELETE) {
            LevelSummary selected = getSelectedWorld();
            if (selected != null && selected.canDelete()) {
                openDeleteModal(selected);
                return true;
            }
        }

        // Tab / Shift+Tab full zone navigation: Filter Tabs -> Search -> Reload -> World Cards -> Bottom Actions
        if (key == GLFW.GLFW_KEY_TAB) {
            cycleFocusTab(event.hasShiftDown());
            return true;
        }

        // Arrow navigation
        if (key == GLFW.GLFW_KEY_DOWN) {
            handleDownArrow();
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP) {
            handleUpArrow();
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            handleHorizontalArrow(1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT) {
            handleHorizontalArrow(-1);
            return true;
        }

        // Enter / Space activation
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) {
            return activateCurrentFocus(key == GLFW.GLFW_KEY_SPACE);
        }

        return super.keyPressed(event);
    }

    private boolean handleDeleteModalKeyPressed(KeyEvent event) {
        int key = event.key();
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            closeDeleteModal();
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB || key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT) {
            deleteModalFocus = deleteModalFocus == 0 ? 1 : 0;
            playClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) {
            if (deleteModalFocus == 0) {
                confirmDeleteWorld();
            } else {
                closeDeleteModal();
            }
            return true;
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (pendingDeleteWorld != null) {
            return true;
        }
        if (!event.isAllowedChatCharacter()) {
            return super.charTyped(event);
        }
        if (searchInputFocused) {
            searchQuery = clampLen(searchQuery + event.codepointAsString(), 48);
            targetScroll = 0.0f;
            return true;
        }
        return super.charTyped(event);
    }

    private void cycleFocusTab(boolean reverse) {
        playClick(1.12f);
        if (focusZone == FocusZone.NONE) {
            focusZone = reverse ? FocusZone.ACTIONS : FocusZone.TABS;
            tabFocusIndex = activeTab.ordinal();
            actionFocusIndex = reverse ? 4 : 0;
            return;
        }

        if (!reverse) {
            switch (focusZone) {
                case TABS -> {
                    if (tabFocusIndex + 1 < FilterTab.values().length) {
                        tabFocusIndex++;
                    } else {
                        focusZone = FocusZone.SEARCH;
                        searchFocusIndex = 0;
                        searchInputFocused = true;
                        caretBlinkTimer = 0.0f;
                    }
                }
                case SEARCH -> {
                    if (searchFocusIndex == 0) {
                        searchInputFocused = false;
                        searchFocusIndex = 1;
                    } else if (searchFocusIndex == 1) {
                        searchFocusIndex = 2;
                    } else if (!visibleWorlds.isEmpty()) {
                        focusZone = FocusZone.CARDS;
                        cardFocusIndex = findSelectedCardIndex();
                        syncSelectionToFocusedCard();
                        ensureCardVisible(cardFocusIndex);
                    } else {
                        focusZone = FocusZone.ACTIONS;
                        actionFocusIndex = 0;
                    }
                }
                case CARDS -> {
                    if (cardFocusIndex + 1 < visibleWorlds.size()) {
                        cardFocusIndex++;
                        syncSelectionToFocusedCard();
                        ensureCardVisible(cardFocusIndex);
                    } else {
                        focusZone = FocusZone.ACTIONS;
                        actionFocusIndex = 0;
                    }
                }
                case ACTIONS -> {
                    if (actionFocusIndex + 1 < 5) {
                        actionFocusIndex++;
                    } else {
                        focusZone = FocusZone.TABS;
                        tabFocusIndex = 0;
                    }
                }
                default -> focusZone = FocusZone.TABS;
            }
        } else {
            switch (focusZone) {
                case TABS -> {
                    if (tabFocusIndex > 0) {
                        tabFocusIndex--;
                    } else {
                        focusZone = FocusZone.ACTIONS;
                        actionFocusIndex = 4;
                    }
                }
                case SEARCH -> {
                    if (searchFocusIndex == 2) {
                        searchFocusIndex = 1;
                    } else if (searchFocusIndex == 1) {
                        searchFocusIndex = 0;
                        searchInputFocused = true;
                        caretBlinkTimer = 0.0f;
                    } else {
                        searchInputFocused = false;
                        focusZone = FocusZone.TABS;
                        tabFocusIndex = FilterTab.values().length - 1;
                    }
                }
                case CARDS -> {
                    if (cardFocusIndex > 0) {
                        cardFocusIndex--;
                        syncSelectionToFocusedCard();
                        ensureCardVisible(cardFocusIndex);
                    } else {
                        focusZone = FocusZone.SEARCH;
                        searchFocusIndex = 2;
                    }
                }
                case ACTIONS -> {
                    if (actionFocusIndex > 0) {
                        actionFocusIndex--;
                    } else if (!visibleWorlds.isEmpty()) {
                        focusZone = FocusZone.CARDS;
                        cardFocusIndex = visibleWorlds.size() - 1;
                        syncSelectionToFocusedCard();
                        ensureCardVisible(cardFocusIndex);
                    } else {
                        focusZone = FocusZone.SEARCH;
                        searchFocusIndex = 2;
                    }
                }
                default -> focusZone = FocusZone.ACTIONS;
            }
        }
    }

    private void handleDownArrow() {
        playClick(1.12f);
        if (focusZone == FocusZone.NONE || focusZone == FocusZone.TABS || focusZone == FocusZone.SEARCH) {
            boolean wasNone = focusZone == FocusZone.NONE;
            if (!visibleWorlds.isEmpty()) {
                focusZone = FocusZone.CARDS;
                int sel = findSelectedCardIndex();
                cardFocusIndex = wasNone ? Math.min(visibleWorlds.size() - 1, sel) : 0;
                syncSelectionToFocusedCard();
                ensureCardVisible(cardFocusIndex);
            } else {
                focusZone = FocusZone.ACTIONS;
                actionFocusIndex = 1;
            }
            return;
        }
        if (focusZone == FocusZone.CARDS) {
            if (cardFocusIndex + 1 < visibleWorlds.size()) {
                cardFocusIndex++;
                syncSelectionToFocusedCard();
                ensureCardVisible(cardFocusIndex);
            } else {
                focusZone = FocusZone.ACTIONS;
                actionFocusIndex = 0;
            }
            return;
        }
        if (focusZone == FocusZone.ACTIONS) {
            focusZone = FocusZone.TABS;
            tabFocusIndex = activeTab.ordinal();
        }
    }

    private void handleUpArrow() {
        playClick(1.12f);
        if (focusZone == FocusZone.NONE) {
            if (!visibleWorlds.isEmpty()) {
                focusZone = FocusZone.CARDS;
                cardFocusIndex = Math.max(0, findSelectedCardIndex() - 1);
                syncSelectionToFocusedCard();
                ensureCardVisible(cardFocusIndex);
            }
            return;
        }
        if (focusZone == FocusZone.CARDS) {
            if (cardFocusIndex > 0) {
                cardFocusIndex--;
                syncSelectionToFocusedCard();
                ensureCardVisible(cardFocusIndex);
            } else {
                focusZone = FocusZone.TABS;
                tabFocusIndex = activeTab.ordinal();
            }
            return;
        }
        if (focusZone == FocusZone.ACTIONS) {
            if (!visibleWorlds.isEmpty()) {
                focusZone = FocusZone.CARDS;
                cardFocusIndex = visibleWorlds.size() - 1;
                syncSelectionToFocusedCard();
                ensureCardVisible(cardFocusIndex);
            } else {
                focusZone = FocusZone.TABS;
                tabFocusIndex = activeTab.ordinal();
            }
            return;
        }
        if (focusZone == FocusZone.TABS) {
            focusZone = FocusZone.SEARCH;
            searchFocusIndex = 2;
        } else if (focusZone == FocusZone.SEARCH) {
            focusZone = FocusZone.ACTIONS;
            actionFocusIndex = 0;
        }
    }

    private void handleHorizontalArrow(int dir) {
        playClick(1.12f);
        switch (focusZone) {
            case TABS -> {
                int len = FilterTab.values().length;
                tabFocusIndex = (tabFocusIndex + dir + len) % len;
                switchTab(FilterTab.values()[tabFocusIndex]);
            }
            case SEARCH -> {
                searchFocusIndex = (searchFocusIndex + dir + 3) % 3;
                searchInputFocused = (searchFocusIndex == 0);
            }
            case ACTIONS -> actionFocusIndex = (actionFocusIndex + dir + 5) % 5;
            default -> {
                int len = FilterTab.values().length;
                int next = (activeTab.ordinal() + dir + len) % len;
                focusZone = FocusZone.TABS;
                tabFocusIndex = next;
                switchTab(FilterTab.values()[next]);
            }
        }
    }

    private boolean activateCurrentFocus(boolean isSpace) {
        switch (focusZone) {
            case TABS -> {
                if (tabFocusIndex >= 0 && tabFocusIndex < FilterTab.values().length) {
                    switchTab(FilterTab.values()[tabFocusIndex]);
                }
                return true;
            }
            case SEARCH -> {
                if (searchFocusIndex == 0) {
                    searchInputFocused = true;
                    caretBlinkTimer = 0.0f;
                } else if (searchFocusIndex == 1) {
                    playClick(1.28f);
                    reloadWorlds(true);
                } else {
                    launchPracticeArena();
                }
                return true;
            }
            case CARDS -> {
                LevelSummary selected = getSelectedWorld();
                if (selected != null) {
                    launchWorld(selected);
                }
                return true;
            }
            case ACTIONS -> {
                activateBottomAction(actionFocusIndex);
                return true;
            }
            case NONE -> {
                if (!isSpace) {
                    LevelSummary selected = getSelectedWorld();
                    if (selected != null) {
                        launchWorld(selected);
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // World Loading, Filtering & Lifecycle Actions
    // -------------------------------------------------------------------------

    private void reloadWorlds(boolean showFeedback) {
        if (this.minecraft == null) {
            return;
        }
        int gen = loadGeneration.incrementAndGet();
        loadingWorlds = true;
        loadError = null;
        if (showFeedback) {
            clearIconCache();
            showToast("Reloading saved worlds...", false);
        }

        LevelStorageSource source = this.minecraft.getLevelSource();
        CompletableFuture.supplyAsync(() -> {
            try {
                return source.findLevelCandidates();
            } catch (LevelStorageException e) {
                throw new RuntimeException(e);
            }
        }).thenCompose(source::loadLevelSummaries).whenComplete((summaries, err) -> {
            if (this.minecraft == null) {
                return;
            }
            this.minecraft.execute(() -> {
                if (loadGeneration.get() != gen) {
                    return;
                }
                loadingWorlds = false;
                if (err != null) {
                    Throwable cause = err.getCause() != null ? err.getCause() : err;
                    loadError = cause.getMessage() != null ? cause.getMessage() : "Failed to load saved worlds";
                    showToast("Failed to load worlds", true);
                    return;
                }

                List<LevelSummary> sorted = new ArrayList<>(summaries != null ? summaries : List.of());
                sorted.sort(Comparator.comparingLong(LevelSummary::getLastPlayed).reversed()
                        .thenComparing(s -> s.getLevelName() != null ? s.getLevelName() : s.getLevelId(), String.CASE_INSENSITIVE_ORDER));

                allWorlds.clear();
                allWorlds.addAll(sorted);
                pruneStaleIcons(sorted);
                cascadeElapsed = 0.0f;
                rebuildVisibleWorlds();

                if (selectedLevelId == null && !visibleWorlds.isEmpty()) {
                    selectedLevelId = visibleWorlds.get(0).getLevelId();
                }
                if (showFeedback) {
                    int n = allWorlds.size();
                    showToast("Loaded " + n + (n == 1 ? " world" : " worlds"), false);
                }
            });
        });
    }

    private void switchTab(FilterTab next) {
        if (activeTab == next) {
            return;
        }
        playClick(1.20f);
        activeTab = next;
        targetScroll = 0.0f;
        scrollSpring.snapTo(0.0f);
        cascadeElapsed = 0.0f;
        rebuildVisibleWorlds();
        if (!visibleWorlds.isEmpty()) {
            selectedLevelId = visibleWorlds.get(0).getLevelId();
            cardFocusIndex = 0;
        } else {
            selectedLevelId = null;
            cardFocusIndex = 0;
        }
    }

    private void rebuildVisibleWorlds() {
        visibleWorlds.clear();
        String query = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);

        for (LevelSummary summary : allWorlds) {
            if (!matchesTab(summary, activeTab)) {
                continue;
            }
            if (!matchesSearch(summary, query)) {
                continue;
            }
            visibleWorlds.add(summary);
        }

        if (selectedLevelId != null) {
            boolean stillPresent = false;
            for (LevelSummary s : visibleWorlds) {
                if (s.getLevelId().equals(selectedLevelId)) {
                    stillPresent = true;
                    break;
                }
            }
            if (!stillPresent) {
                selectedLevelId = visibleWorlds.isEmpty() ? null : visibleWorlds.get(0).getLevelId();
            }
        } else if (!visibleWorlds.isEmpty()) {
            selectedLevelId = visibleWorlds.get(0).getLevelId();
        }

        if (cardFocusIndex >= visibleWorlds.size()) {
            cardFocusIndex = Math.max(0, visibleWorlds.size() - 1);
        }
    }

    private static boolean matchesTab(LevelSummary summary, FilterTab tab) {
        if (tab == FilterTab.ALL) {
            return true;
        }
        return switch (tab) {
            case CREATIVE -> !summary.isHardcore() && summary.getGameMode() == GameType.CREATIVE;
            case SURVIVAL -> !summary.isHardcore() && summary.getGameMode() == GameType.SURVIVAL;
            case HARDCORE -> summary.isHardcore();
            default -> true;
        };
    }

    private static boolean matchesSearch(LevelSummary summary, String query) {
        if (query == null || query.isEmpty()) {
            return true;
        }
        String name = summary.getLevelName();
        if (name != null && name.toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        String id = summary.getLevelId();
        if (id != null && id.toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        String ver = resolveVersionLabel(summary);
        if (!ver.isEmpty() && ver.toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        ModeBadge badge = resolveModeBadge(summary);
        return badge.label().toLowerCase(Locale.ROOT).contains(query);
    }

    private void activateBottomAction(int index) {
        LevelSummary selected = getSelectedWorld();
        switch (index) {
            case 0 -> { // Play World
                if (selected != null) {
                    launchWorld(selected);
                } else {
                    showToast("Select a world to play", true);
                }
            }
            case 1 -> { // Create New
                openCreateWorld();
            }
            case 2 -> { // Edit
                if (selected != null && selected.canEdit()) {
                    openEditWorld(selected);
                } else {
                    showToast("Select an unlocked world to edit", true);
                }
            }
            case 3 -> { // Delete
                if (selected != null && selected.canDelete()) {
                    openDeleteModal(selected);
                } else {
                    showToast("Select a world to delete", true);
                }
            }
            case 4 -> onClose();
            default -> {
            }
        }
    }

    private void launchWorld(LevelSummary summary) {
        if (summary == null || this.minecraft == null) {
            return;
        }
        if (!summary.primaryActionActive()) {
            playClick(0.86f);
            showToast(summary.isLocked() ? "World is locked by another session" : "This world cannot be opened", true);
            return;
        }
        playClick(1.30f);
        this.minecraft.createWorldOpenFlows().openWorld(summary.getLevelId(), () -> {
            if (this.minecraft != null && this.minecraft.gui != null) {
                this.minecraft.gui.setScreen(this);
            }
        });
    }

    private void launchPracticeArena() {
        if (this.minecraft == null) {
            return;
        }
        playClick(1.32f);
        PracticeArenaManager.getInstance().launchOrCreatePracticeWorld(this.minecraft, this);
    }

    private void openCreateWorld() {
        if (this.minecraft == null) {
            return;
        }
        playClick(1.24f);
        CreateWorldScreen.openFresh(this.minecraft, () -> {
            if (this.minecraft != null && this.minecraft.gui != null) {
                this.minecraft.gui.setScreen(this);
            }
        });
    }

    private void openEditWorld(LevelSummary summary) {
        if (this.minecraft == null || summary == null) {
            return;
        }
        String levelId = summary.getLevelId();
        playClick(1.20f);
        LevelStorageSource.LevelStorageAccess access;
        try {
            access = this.minecraft.getLevelSource().validateAndCreateAccess(levelId);
        } catch (ContentValidationException e) {
            showToast("World symlink validation failed", true);
            return;
        } catch (IOException e) {
            showToast("Failed to open world for editing", true);
            return;
        }

        try {
            EditWorldScreen editScreen = EditWorldScreen.create(this.minecraft, access, edited -> {
                access.safeClose();
                evictIcon(levelId);
                if (this.minecraft != null && this.minecraft.gui != null) {
                    this.minecraft.gui.setScreen(this);
                }
            });
            if (this.minecraft.gui != null) {
                this.minecraft.gui.setScreen(editScreen);
            } else {
                access.safeClose();
            }
        } catch (IOException e) {
            access.safeClose();
            showToast("Failed to edit world", true);
        }
    }

    private void openDeleteModal(LevelSummary summary) {
        playClick(0.92f);
        pendingDeleteWorld = summary;
        deleteModalFocus = 1; // Safe default: Cancel
    }

    private void closeDeleteModal() {
        playClick(0.95f);
        pendingDeleteWorld = null;
    }

    private void confirmDeleteWorld() {
        LevelSummary target = pendingDeleteWorld;
        pendingDeleteWorld = null;
        if (target == null || this.minecraft == null) {
            return;
        }

        String levelId = target.getLevelId();
        String worldName = (target.getLevelName() == null || target.getLevelName().isBlank())
                ? levelId
                : target.getLevelName();

        evictIcon(levelId);
        LevelStorageSource source = this.minecraft.getLevelSource();
        try (LevelStorageSource.LevelStorageAccess access = source.createAccess(levelId)) {
            access.deleteLevel();
            playClick(0.88f);
            if (levelId.equals(selectedLevelId)) {
                selectedLevelId = null;
            }
            showToast("Deleted " + worldName, false);
            reloadWorlds(false);
        } catch (IOException e) {
            playClick(0.82f);
            showToast("Failed to delete " + worldName, true);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers, Icon Lifecycle & Formatting
    // -------------------------------------------------------------------------

    private void clearIconCache() {
        for (CachedWorldIcon cached : iconCache.values()) {
            cached.close();
        }
        iconCache.clear();
    }

    private void evictIcon(String levelId) {
        if (levelId == null) {
            return;
        }
        CachedWorldIcon removed = iconCache.remove(levelId);
        if (removed != null) {
            removed.close();
        }
    }

    private void pruneStaleIcons(List<LevelSummary> current) {
        Set<String> validIds = new HashSet<>(current.size());
        for (LevelSummary s : current) {
            validIds.add(s.getLevelId());
        }
        iconCache.entrySet().removeIf(entry -> {
            if (!validIds.contains(entry.getKey())) {
                entry.getValue().close();
                return true;
            }
            return false;
        });
    }

    private LevelSummary getSelectedWorld() {
        if (selectedLevelId == null) {
            return null;
        }
        for (LevelSummary s : visibleWorlds) {
            if (s.getLevelId().equals(selectedLevelId)) {
                return s;
            }
        }
        return null;
    }

    private int findSelectedCardIndex() {
        if (selectedLevelId == null) {
            return 0;
        }
        for (int i = 0; i < visibleWorlds.size(); i++) {
            if (visibleWorlds.get(i).getLevelId().equals(selectedLevelId)) {
                return i;
            }
        }
        return 0;
    }

    private void syncSelectionToFocusedCard() {
        if (cardFocusIndex >= 0 && cardFocusIndex < visibleWorlds.size()) {
            selectedLevelId = visibleWorlds.get(cardFocusIndex).getLevelId();
        }
    }

    private void ensureCardVisible(int index) {
        if (index < 0 || index >= visibleWorlds.size() || listH <= 1.0f) {
            return;
        }
        float cardTop = index * (CARD_H + CARD_GAP);
        float margin = 6.0f;
        if (cardTop - margin < targetScroll) {
            targetScroll = ColorMath.clamp(cardTop - margin, 0.0f, maxScroll);
        } else if (cardTop + CARD_H + margin > targetScroll + listH) {
            targetScroll = ColorMath.clamp(cardTop + CARD_H + margin - listH, 0.0f, maxScroll);
        }
    }

    private record ModeBadge(String label, int color) {
    }

    private static ModeBadge resolveModeBadge(LevelSummary summary) {
        if (summary.isHardcore()) {
            return new ModeBadge("HARDCORE", UiDraw.COLOR_CRIMSON);
        }
        GameType mode = summary.getGameMode();
        if (mode == null) {
            return new ModeBadge("UNKNOWN", UiDraw.COLOR_AMBER);
        }
        return switch (mode) {
            case CREATIVE -> new ModeBadge("CREATIVE", COLOR_CREATIVE_CYAN);
            case SURVIVAL -> new ModeBadge("SURVIVAL", UiDraw.COLOR_EMERALD);
            case ADVENTURE -> new ModeBadge("ADVENTURE", UiDraw.COLOR_AMBER);
            case SPECTATOR -> new ModeBadge("SPECTATOR", COLOR_SPECTATOR_VIOLET);
        };
    }

    private static int filterAccent(FilterTab tab, Theme theme) {
        return switch (tab) {
            case CREATIVE -> COLOR_CREATIVE_CYAN;
            case SURVIVAL -> UiDraw.COLOR_EMERALD;
            case HARDCORE -> UiDraw.COLOR_CRIMSON;
            case ALL -> theme.accentPrimary();
        };
    }

    private static String resolveVersionLabel(LevelSummary summary) {
        if (summary == null || summary.getWorldVersionName() == null) {
            return "";
        }
        return cleanFormatting(summary.getWorldVersionName().getString());
    }

    private static String resolveWorldStatusLine(LevelSummary summary) {
        if (summary.isLocked()) {
            return "World is currently locked by another running Minecraft session";
        }
        if (summary.requiresManualConversion()) {
            return "Requires manual format conversion before opening";
        }
        if (!summary.isCompatible()) {
            return "Created in an incompatible Minecraft version";
        }
        if (summary.isDowngrade()) {
            return "Warning: created in a newer version — backup recommended";
        }
        Component info = summary.getInfo();
        String cleaned = info != null ? cleanFormatting(info.getString()) : "";
        if (!cleaned.isEmpty()) {
            return cleaned;
        }
        return summary.isExperimental() ? "Experimental features enabled" : "Ready to launch";
    }

    private static String formatLastPlayed(long lastPlayedMs) {
        if (lastPlayedMs <= 0L) {
            return "Never played";
        }
        long now = System.currentTimeMillis();
        long diffSec = (now - lastPlayedMs) / 1000L;
        if (diffSec < 0L) {
            return SHORT_DATE_FMT.format(Instant.ofEpochMilli(lastPlayedMs));
        }
        if (diffSec < 60L) {
            return "just now";
        }
        if (diffSec < 3600L) {
            return (diffSec / 60L) + "m ago";
        }
        if (diffSec < 86400L) {
            return (diffSec / 3600L) + "h ago";
        }
        if (diffSec < 86400L * 7L) {
            return (diffSec / 86400L) + "d ago";
        }
        if (diffSec < 86400L * 330L) {
            return SHORT_DATE_FMT.format(Instant.ofEpochMilli(lastPlayedMs));
        }
        return FULL_DATE_FMT.format(Instant.ofEpochMilli(lastPlayedMs));
    }

    private static String cleanFormatting(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String stripped = LEGACY_FORMATTING.matcher(text).replaceAll("");
        String singleLine = stripped.replace("\r\n", "  ·  ").replace('\n', ' ').replace('\r', ' ');
        return MULTI_WHITESPACE.matcher(singleLine).replaceAll(" ").trim();
    }

    private static String computeMonogram(String name, String levelId) {
        String source = (name != null && !name.isBlank()) ? name.trim() : (levelId != null ? levelId.trim() : "WL");
        String[] parts = source.split("[\\s._-]+");
        StringBuilder sb = new StringBuilder(2);
        for (String p : parts) {
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (Character.isLetterOrDigit(c)) {
                    sb.append(Character.toUpperCase(c));
                    break;
                }
            }
            if (sb.length() == 2) {
                break;
            }
        }
        if (sb.length() < 2) {
            for (int i = 0; i < source.length() && sb.length() < 2; i++) {
                char c = source.charAt(i);
                if (Character.isLetterOrDigit(c)) {
                    if (sb.length() == 0 || i > 0) {
                        sb.append(Character.toUpperCase(c));
                    }
                }
            }
        }
        return sb.isEmpty() ? "WL" : sb.toString();
    }

    private static String sanitizeSingleLine(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("\r", "").replace("\n", "");
    }

    private static String clampLen(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static CornerRadii buttonRadii(float h, Theme theme) {
        return CornerRadii.uniform(Math.min(theme.cornerRadius() * 0.85f, h * 0.45f));
    }

    private void showToast(String message, boolean isError) {
        this.toastMessage = message;
        this.toastError = isError;
        this.toastTimer = 2.6f;
    }

    private static void playClick(float pitch) {
        CpucClient client = CpucClient.getInstance();
        if (client != null) {
            client.playTactileClick(pitch);
        }
    }
}
