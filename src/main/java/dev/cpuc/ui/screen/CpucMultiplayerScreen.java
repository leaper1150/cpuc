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
import dev.cpuc.modules.qol.NameProtectModule;
import dev.cpuc.modules.system.ServerListEnhancerModule;
import dev.cpuc.modules.system.ServerListEnhancerModule.DirectConnectEntry;
import dev.cpuc.modules.system.ServerListEnhancerModule.FeaturedServer;
import dev.cpuc.ui.component.UiDraw;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.EventLoopGroupHolder;
import org.lwjgl.glfw.GLFW;

/**
 * Flagship Prismatic Precision frosted-glass Multiplayer Screen for CPUC.
 * Features live parallel multi-threaded server pinging, decoded 32x32 server favicons
 * with themed monogram fallbacks, curated top competitive PvP servers, NameProtect IP masking,
 * inline frosted-glass Add/Edit &amp; Direct Connect modals, and full mouseless Tab/keyboard navigation.
 */
public final class CpucMultiplayerScreen extends Screen {
    private static final float CARD_H = 54.0f;
    private static final float CARD_GAP = 7.0f;
    private static final float CARD_STAGGER_SEC = 0.018f;
    private static final float CARD_ENTRY_DURATION_SEC = 0.16f;
    private static final Pattern LEGACY_FORMATTING = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("\\s+");

    private enum Tab {
        FEATURED("Featured PvP"),
        MY_SERVERS("My Servers"),
        FAVORITES("★ Favorites"),
        HISTORY("History");

        final String label;

        Tab(String label) {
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

    private enum ModalMode {
        NONE,
        ADD_SERVER,
        EDIT_SERVER,
        DIRECT_CONNECT
    }

    private record DisplayItem(
            String key,
            ServerData serverData,
            int savedIndex,
            FeaturedServer featured,
            DirectConnectEntry historyEntry
    ) {
        boolean isSaved() {
            return savedIndex >= 0;
        }
    }

    private record Rect(float x, float y, float w, float h) {
        boolean contains(double mx, double my) {
            return UiDraw.isInside(mx, my, x, y, w, h);
        }
    }

    private record CardHit(
            DisplayItem item,
            int index,
            Rect card,
            Rect favBtn,
            Rect secondaryBtn,
            Rect joinBtn
    ) {
    }

    private record ModalHistoryHit(
            DirectConnectEntry entry,
            Rect row,
            Rect deleteBtn
    ) {
    }

    private static final class CachedFavicon {
        FaviconTexture texture;
        byte[] lastBytes;
        boolean valid;

        void close() {
            if (texture != null) {
                try {
                    texture.close();
                } catch (Throwable ignored) {
                    // Best-effort cleanup on screen teardown
                }
                texture = null;
            }
            lastBytes = null;
            valid = false;
        }
    }

    private final Screen parent;
    private final ServerStatusPinger pinger = new ServerStatusPinger();
    private ServerList serverList;

    private final Map<String, ServerData> featuredDataMap = new LinkedHashMap<>();
    private final Map<String, ServerData> historyDataMap = new LinkedHashMap<>();
    private final Map<String, CachedFavicon> faviconCache = new HashMap<>();

    private ExecutorService pingPool;
    private final AtomicInteger activePings = new AtomicInteger(0);
    private final AtomicInteger pingGeneration = new AtomicInteger(0);

    // Motion & choreography springs
    private final SpringFloat openSpring = SpringFloat.of(0.0f, 520.0f, 36.0f);
    private final SpringFloat scrollSpring = SpringFloat.of(0.0f, 520.0f, 38.0f);
    private float targetScroll = 0.0f;
    private float maxScroll = 0.0f;
    private float cascadeElapsed = 0.0f;
    private float caretBlinkTimer = 0.0f;

    // Navigation & selection state (starts on Featured on first boot, remembers last used tab)
    private Tab activeTab = Tab.FEATURED;
    private String searchQuery = "";
    private boolean searchInputFocused = false;
    private String selectedKey = null;

    private FocusZone focusZone = FocusZone.NONE;
    private int tabFocusIndex = 0;
    private int searchFocusIndex = 0; // 0 = search box, 1 = refresh button
    private int cardFocusIndex = 0;
    private int actionFocusIndex = 0; // 0..5 = Join, Direct, Add, Edit, Remove, Back
    private int lastMouseX = -1;
    private int lastMouseY = -1;

    // Double-click tracking
    private long lastCardClickMs = 0L;
    private String lastCardClickKey = null;

    // Inline frosted-glass modal state
    private ModalMode modalMode = ModalMode.NONE;
    private int editingServerIndex = -1;
    private String modalNameInput = "";
    private String modalIpInput = "";
    private String modalError = "";
    private int modalFocusIndex = 0;
    // ADD/EDIT modal focus: 0 = Name, 1 = Address, 2 = Save, 3 = Cancel
    // DIRECT_CONNECT modal focus: 0 = Address, 1 = Join, 2 = Cancel, 3..3+N-1 = recent history entries

    // Toast feedback
    private String toastMessage = "";
    private boolean toastError = false;
    private float toastTimer = 0.0f;

    // Cached layout geometry
    private float shellX, shellY, shellW, shellH;
    private float listX, listY, listW, listH;
    private Rect searchRect = new Rect(0, 0, 0, 0);
    private Rect searchClearRect = new Rect(0, 0, 0, 0);
    private Rect refreshRect = new Rect(0, 0, 0, 0);
    private final Rect[] tabRects = new Rect[Tab.values().length];
    private final Rect[] actionRects = new Rect[6];
    private final List<CardHit> cardHits = new ArrayList<>();
    private final List<DisplayItem> currentItems = new ArrayList<>();

    // Modal layout geometry
    private Rect modalCardRect = new Rect(0, 0, 0, 0);
    private Rect modalNameRect = new Rect(0, 0, 0, 0);
    private Rect modalIpRect = new Rect(0, 0, 0, 0);
    private Rect modalPrimaryBtnRect = new Rect(0, 0, 0, 0);
    private Rect modalCancelBtnRect = new Rect(0, 0, 0, 0);
    private final List<ModalHistoryHit> modalHistoryHits = new ArrayList<>();

    public CpucMultiplayerScreen(Screen parent) {
        super(Component.literal("CPUC Multiplayer"));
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
        lastMouseX = -1;
        lastMouseY = -1;

        if (this.serverList == null && this.minecraft != null) {
            this.serverList = new ServerList(this.minecraft);
            this.serverList.load();
            ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
            if (module != null) {
                module.seedDefaultServersIfEmpty(this.serverList);
            }
        }
        restoreLastUsedTab();
        ensureFeaturedDataInitialized();
        rebuildVisibleItems();
        if (selectedKey == null && !currentItems.isEmpty()) {
            selectedKey = currentItems.get(0).key();
        }
        triggerParallelPingRefresh(false);
    }

    @Override
    public void tick() {
        super.tick();
        this.pinger.tick();
    }

    @Override
    public void removed() {
        super.removed();
        shutdownPinger();
        for (CachedFavicon cached : faviconCache.values()) {
            cached.close();
        }
        faviconCache.clear();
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
            if (modalMode == ModalMode.NONE && !searchInputFocused) {
                focusZone = FocusZone.NONE;
            }
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        rebuildVisibleItems();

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

        boolean allowMainHover = modalMode == ModalMode.NONE;

        // 4. Header: Brand + Search + Refresh + Pill Tabs + Telemetry
        renderHeader(gui, mouseX, mouseY, open, elapsed, allowMainHover, theme, style);

        // 5. Scrollable Glass Server Cards
        renderServerCards(gui, mouseX, mouseY, open, dt, elapsed, allowMainHover, theme, style);

        // 6. Bottom Action Bar
        renderBottomActionBar(gui, mouseX, mouseY, open, allowMainHover, theme, style);

        // 7. Inline Frosted-Glass Modals (Add / Edit Server or Direct Connect)
        if (modalMode != ModalMode.NONE) {
            renderModal(gui, mouseX, mouseY, open, theme, style);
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
                CornerRadii.ZERO, backdropStyle, 0.47f,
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

        // Top-right: Refresh button + Search box on Row 1
        float topCtrlY = shellY + 15.0f;
        float topCtrlH = 22.0f;
        float refreshW = 78.0f;
        refreshRect = new Rect(rightEdge - refreshW, topCtrlY, refreshW, topCtrlH);

        float brandReserve = 162.0f;
        float availSearchW = Math.max(96.0f, Math.min(220.0f, refreshRect.x() - (shellX + pad + brandReserve) - 10.0f));
        searchRect = new Rect(refreshRect.x() - availSearchW - 7.0f, topCtrlY, availSearchW, topCtrlH);
        searchClearRect = new Rect(searchRect.x() + searchRect.w() - 18.0f, topCtrlY + 2.0f, 16.0f, topCtrlH - 4.0f);

        // Row 2: Pill tabs (tighter padding on narrow shells so History never clips)
        float tabX = shellX + pad;
        float tabY = shellY + 46.0f;
        float tabH = 20.0f;
        boolean compactTabs = shellW < 420.0f;
        float tabGap = compactTabs ? 4.0f : 6.0f;
        Tab[] tabs = Tab.values();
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

        // Bottom Action Bar (6 buttons: Join Server, Direct Connect, Add Server, Edit, Remove, Back)
        float barY = shellY + shellH - 34.0f;
        float barH = 24.0f;
        float gap = 6.0f;
        float innerW = shellW - pad * 2.0f;

        float[] weights = {1.35f, 1.25f, 1.05f, 0.72f, 0.84f, 0.78f};
        float totalWeight = 0.0f;
        for (float w : weights) {
            totalWeight += w;
        }
        float totalGaps = gap * (weights.length - 1);
        float usableW = Math.max(240.0f, innerW - totalGaps);
        float maxRowW = Math.min(usableW, 620.0f);
        float curX = shellX + pad;

        for (int i = 0; i < 5; i++) {
            float bw = Math.round(maxRowW * (weights[i] / totalWeight));
            actionRects[i] = new Rect(curX, barY, bw, barH);
            curX += bw + gap;
        }
        float backW = Math.max(62.0f, Math.round(maxRowW * (weights[5] / totalWeight)));
        float backX = Math.max(curX, shellX + shellW - pad - backW);
        actionRects[5] = new Rect(backX, barY, Math.min(backW, shellX + shellW - pad - backX), barH);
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
                gui, "CPUC // MULTIPLAYER",
                titleX, shellY + 12.5f,
                ColorMath.withAlphaF(theme.accentPrimary(), open), 0.64f
        );
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.DISPLAY_BOLD, "MULTIPLAYER",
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
            String placeholder = UiDraw.truncate(CpucFonts.Face.UI, "Search servers...", textMaxW);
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

        // Refresh button (⚡ Refresh / Pinging...)
        boolean pinging = activePings.get() > 0;
        boolean hoverRefresh = allowHover && refreshRect.contains(mouseX, mouseY);
        boolean focusRefresh = allowHover && focusZone == FocusZone.SEARCH && searchFocusIndex == 1;
        String refreshLabel = pinging ? ("Ping" + ".".repeat(((int) (elapsed * 3.0f)) % 3 + 1)) : "⚡ Refresh";
        CornerRadii refR = CornerRadii.uniform(6.5f);
        int refAccent = pinging ? UiDraw.COLOR_EMERALD : theme.accentPrimary();
        int refFill = pinging
                ? ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.20f * open)
                : ColorMath.withAlphaF(theme.accentPrimary(), ((hoverRefresh || focusRefresh) ? 0.26f : 0.14f) * open);
        int refBorder = ColorMath.withAlphaF(refAccent, (hoverRefresh || focusRefresh || pinging ? 0.88f : 0.50f) * open);
        GlassRenderer.drawRoundedRect(gui, refreshRect.x(), refreshRect.y(), refreshRect.w(), refreshRect.h(), refR, refFill, refBorder, 0.95f);
        if (hoverRefresh) {
            GlassRenderer.drawSpotlightBorder(gui, refreshRect.x(), refreshRect.y(), refreshRect.w(), refreshRect.h(), refR, mouseX, mouseY, refAccent, 0.90f * open);
        }
        if (focusRefresh) {
            ClickGuiScreen.drawFocusRing(gui, refreshRect.x(), refreshRect.y(), refreshRect.w(), refreshRect.h(), refR, theme, open);
        }
        float rw = CpucFonts.width(CpucFonts.Face.UI_BOLD, refreshLabel);
        CpucFonts.drawUiBold(
                gui, refreshLabel,
                Math.round(refreshRect.x() + (refreshRect.w() - rw) * 0.5f),
                Math.round(refreshRect.y() + (refreshRect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                ColorMath.withAlphaF(pinging ? UiDraw.COLOR_EMERALD : theme.textPrimary(), open)
        );

        // Row 2: Pill tabs
        Tab[] tabs = Tab.values();
        float lastTabRight = shellX + pad;
        for (int i = 0; i < tabs.length; i++) {
            Rect tr = tabRects[i];
            boolean selected = tabs[i] == activeTab;
            boolean hovered = allowHover && tr.contains(mouseX, mouseY);
            boolean focused = allowHover && focusZone == FocusZone.TABS && tabFocusIndex == i;
            CornerRadii pill = CornerRadii.pill(tr.h());

            int fill = selected
                    ? ColorMath.withAlphaF(theme.accentPrimary(), 0.24f * open)
                    : ColorMath.withAlphaF(theme.glassBaseColor(), ((hovered || focused) ? 0.62f : 0.36f) * open);
            int border = selected
                    ? ColorMath.withAlphaF(theme.accentPrimary(), 0.86f * open)
                    : ColorMath.withAlphaF(0xFFFFFFFF, (hovered ? 0.30f : 0.13f) * open);
            GlassRenderer.drawRoundedRect(gui, tr.x(), tr.y(), tr.w(), tr.h(), pill, fill, border, selected ? 1.05f : 0.85f);
            if (hovered && !selected) {
                GlassRenderer.drawSpotlightBorder(gui, tr.x(), tr.y(), tr.w(), tr.h(), pill, mouseX, mouseY, theme.accentPrimary(), 0.72f * open);
            }
            if (focused) {
                ClickGuiScreen.drawFocusRing(gui, tr.x(), tr.y(), tr.w(), tr.h(), pill, theme, open);
            }

            float labelX = tr.x() + 8.0f;
            if (selected) {
                GlassRenderer.drawDiamondAccent(
                        gui, tr.x() + 8.5f, tr.y() + tr.h() * 0.5f, 4.8f,
                        ColorMath.withAlphaF(theme.accentPrimary(), open)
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

        // Right-aligned live server telemetry pill on Row 2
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
        int total = currentItems.size();
        int online = 0;
        for (DisplayItem item : currentItems) {
            ServerData.State st = item.serverData().state();
            if (st == ServerData.State.SUCCESSFUL || st == ServerData.State.INCOMPATIBLE) {
                online++;
            }
        }
        if (online > 0) {
            return total + (total == 1 ? " SERVER // " : " SERVERS // ") + online + " ONLINE";
        }
        return total + (total == 1 ? " SERVER" : " SERVERS") + " // SHIFT FOR VANILLA";
    }

    private void renderServerCards(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float open, float dt, float elapsed,
            boolean allowHover,
            Theme theme, GlassStyle style
    ) {
        cardHits.clear();
        int count = currentItems.size();
        float totalContentH = count == 0 ? 0.0f : count * (CARD_H + CARD_GAP) - CARD_GAP;
        maxScroll = Math.max(0.0f, totalContentH - listH);
        targetScroll = ColorMath.clamp(targetScroll, 0.0f, maxScroll);
        scrollSpring.setTarget(targetScroll);
        float scroll = ColorMath.clamp(scrollSpring.update(dt), 0.0f, Math.max(0.0f, maxScroll + 16.0f));

        if (count == 0) {
            renderEmptyState(gui, open, theme);
            return;
        }

        boolean maskIps = isNameProtectActive();
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        float cardW = maxScroll > 0.5f ? listW - 8.0f : listW;

        gui.enableScissor(
                Math.round(listX - 3.0f), Math.round(listY - 2.0f),
                Math.round(listX + listW + 3.0f), Math.round(listY + listH + 2.0f)
        );

        float curY = listY - scroll;
        for (int i = 0; i < count; i++) {
            DisplayItem item = currentItems.get(i);
            float delay = Math.min(i, 12) * CARD_STAGGER_SEC;
            float entryT = Easings.easeOutCubic(ColorMath.clamp((cascadeElapsed - delay) / CARD_ENTRY_DURATION_SEC, 0.0f, 1.0f));
            float drawY = curY + (1.0f - entryT) * 9.0f;
            float cardAlpha = open * entryT;

            if (drawY + CARD_H >= listY - 8.0f && drawY <= listY + listH + 8.0f) {
                renderSingleServerCard(
                        gui, item, i,
                        listX, drawY, cardW, CARD_H,
                        mouseX, mouseY, cardAlpha, elapsed,
                        allowHover, maskIps, module, theme, style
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

    private void renderSingleServerCard(
            GuiGraphicsExtractor gui,
            DisplayItem item, int index,
            float x, float y, float w, float h,
            int mouseX, int mouseY,
            float alpha, float elapsed,
            boolean allowHover, boolean maskIps,
            ServerListEnhancerModule module,
            Theme theme, GlassStyle style
    ) {
        ServerData data = item.serverData();
        boolean selected = item.key().equals(selectedKey);
        boolean inViewport = UiDraw.isInside(mouseX, mouseY, listX, listY, listW, listH);
        boolean hovered = allowHover && inViewport && UiDraw.isInside(mouseX, mouseY, x, y, w, h);
        boolean focused = allowHover && focusZone == FocusZone.CARDS && cardFocusIndex == index;
        boolean fav = module != null && module.isFavorite(data.ip);

        CornerRadii cardR = CornerRadii.uniform(9.0f);

        // Seeded prism_card shimmer for selected or hovered cards
        if (selected || hovered) {
            float seed = ((item.key().hashCode() & 0xFFFF) / 65535.0f);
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

        // Active selection chamfered accent bar on left edge
        if (selected) {
            GlassRenderer.drawRoundedGradient(
                    gui, x + 2.0f, y + 9.0f, 2.6f, h - 18.0f, CornerRadii.pill(2.6f),
                    ColorMath.withAlphaF(theme.accentPrimary(), alpha),
                    ColorMath.withAlphaF(theme.accentSecondary(), alpha),
                    true
            );
        }

        // 1. Left: 32x32 server favicon or sleek themed monogram tile
        float iconX = x + 10.0f;
        float iconY = y + (h - 32.0f) * 0.5f;
        renderServerIcon(gui, data, iconX, iconY, alpha, theme);

        // 2. Right cluster layout (live ping + player count on top row; quick actions on bottom row)
        float rightPad = 10.0f;
        float rightEdge = x + w - rightPad;

        // Ping badge
        PingBadgeInfo pingBadge = buildPingBadge(data, elapsed, theme);
        float pingW = CpucFonts.width(CpucFonts.Face.MONO, pingBadge.text()) + 14.0f;
        float pingH = 16.0f;
        float pingX = rightEdge - pingW;
        float pingY = y + 8.0f;
        UiDraw.drawPillBadge(
                gui, pingX, pingY, pingBadge.text(), CpucFonts.Face.MONO,
                ColorMath.withAlphaF(pingBadge.color(), 0.16f * alpha),
                ColorMath.withAlphaF(pingBadge.color(), 0.58f * alpha),
                ColorMath.withAlphaF(pingBadge.color(), alpha),
                pingH
        );

        // Player count pill to the left of ping badge
        float topRightLeftmost = pingX;
        String playersText = formatPlayerCount(data);
        if (!playersText.isEmpty()) {
            float pW = CpucFonts.width(CpucFonts.Face.MONO, playersText) + 14.0f;
            float pX = pingX - pW - 5.0f;
            if (pX > x + 190.0f) {
                UiDraw.drawPillBadge(
                        gui, pX, pingY, playersText, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(theme.glassBaseColor(), 0.64f * alpha),
                        ColorMath.withAlphaF(0xFFFFFFFF, 0.18f * alpha),
                        ColorMath.withAlphaF(theme.textPrimary(), alpha),
                        pingH
                );
                topRightLeftmost = pX;
            }
        }

        // Bottom-right quick action buttons: [★] [+ Save / Saved / ×] [Join]
        float actY = y + 29.0f;
        float actH = 18.0f;
        float joinW = 42.0f;
        Rect joinRect = new Rect(rightEdge - joinW, actY, joinW, actH);
        float actionCursor = joinRect.x() - 4.0f;

        Rect secondaryRect = new Rect(0, 0, 0, 0);
        boolean showSaveBtn = activeTab == Tab.FEATURED;
        boolean showDelHistBtn = activeTab == Tab.HISTORY && item.historyEntry() != null;
        if (showSaveBtn) {
            float sw = item.isSaved() ? 46.0f : 48.0f;
            secondaryRect = new Rect(actionCursor - sw, actY, sw, actH);
            actionCursor = secondaryRect.x() - 4.0f;
        } else if (showDelHistBtn) {
            float dw = 20.0f;
            secondaryRect = new Rect(actionCursor - dw, actY, dw, actH);
            actionCursor = secondaryRect.x() - 4.0f;
        }

        float favW = 20.0f;
        Rect favRect = new Rect(actionCursor - favW, actY, favW, actH);
        float bottomRightLeftmost = favRect.x();

        // Draw quick action buttons (always clean & legible, intensified on hover/selection)
        float quickAlpha = (hovered || selected || focused) ? alpha : alpha * 0.72f;
        boolean hoverFav = allowHover && inViewport && favRect.contains(mouseX, mouseY);
        CornerRadii qR = CornerRadii.uniform(5.0f);
        GlassRenderer.drawRoundedRect(
                gui, favRect.x(), favRect.y(), favRect.w(), favRect.h(), qR,
                fav ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.24f * alpha)
                        : ColorMath.withAlphaF(theme.glassBaseColor(), (hoverFav ? 0.80f : 0.52f) * quickAlpha),
                fav ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.82f * alpha)
                        : ColorMath.withAlphaF(0xFFFFFFFF, (hoverFav ? 0.42f : 0.14f) * quickAlpha),
                0.85f
        );
        CpucFonts.drawUiBold(
                gui, "★",
                Math.round(favRect.x() + (favRect.w() - CpucFonts.width(CpucFonts.Face.UI_BOLD, "★")) * 0.5f),
                Math.round(favRect.y() + (favRect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                fav ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, alpha)
                        : ColorMath.withAlphaF(hoverFav ? theme.textPrimary() : theme.textMuted(), quickAlpha)
        );

        if (showSaveBtn) {
            boolean hoverSec = allowHover && inViewport && secondaryRect.contains(mouseX, mouseY);
            if (item.isSaved()) {
                GlassRenderer.drawRoundedRect(
                        gui, secondaryRect.x(), secondaryRect.y(), secondaryRect.w(), secondaryRect.h(), qR,
                        ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.16f * alpha),
                        ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.58f * alpha),
                        0.85f
                );
                String lbl = "Saved";
                float lw = CpucFonts.width(CpucFonts.Face.UI_BOLD, lbl);
                CpucFonts.drawUiBold(
                        gui, lbl,
                        Math.round(secondaryRect.x() + (secondaryRect.w() - lw) * 0.5f),
                        Math.round(secondaryRect.y() + (secondaryRect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                        ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, alpha)
                );
            } else {
                UiDraw.drawGlassButton(
                        gui, secondaryRect.x(), secondaryRect.y(), secondaryRect.w(), secondaryRect.h(),
                        "+ Save", null, hoverSec, false, false, mouseX, mouseY, theme, style, quickAlpha
                );
            }
        } else if (showDelHistBtn) {
            boolean hoverDel = allowHover && inViewport && secondaryRect.contains(mouseX, mouseY);
            GlassRenderer.drawRoundedRect(
                    gui, secondaryRect.x(), secondaryRect.y(), secondaryRect.w(), secondaryRect.h(), qR,
                    ColorMath.withAlphaF(hoverDel ? UiDraw.COLOR_CRIMSON : theme.glassBaseColor(), (hoverDel ? 0.28f : 0.50f) * quickAlpha),
                    ColorMath.withAlphaF(hoverDel ? UiDraw.COLOR_CRIMSON : 0xFFFFFFFF, (hoverDel ? 0.85f : 0.15f) * quickAlpha),
                    0.85f
            );
            GlassRenderer.drawProceduralIcon(
                    gui, IconId.CLOSE,
                    secondaryRect.x() + 6.0f, secondaryRect.y() + 5.0f, 8.0f,
                    ColorMath.withAlphaF(hoverDel ? UiDraw.COLOR_CRIMSON : theme.textMuted(), quickAlpha)
            );
        }

        boolean hoverJoin = allowHover && inViewport && joinRect.contains(mouseX, mouseY);
        UiDraw.drawGlassButton(
                gui, joinRect.x(), joinRect.y(), joinRect.w(), joinRect.h(),
                "Join", null, hoverJoin, hovered || selected || focused, false,
                mouseX, mouseY, theme, style, quickAlpha
        );

        // 3. Middle text column (Name + Tag pill, IP address, 1-line MOTD preview)
        float midX = x + 51.0f;
        float topMaxW = Math.max(60.0f, topRightLeftmost - midX - 10.0f);
        float bottomMaxW = Math.max(60.0f, bottomRightLeftmost - midX - 10.0f);

        // Line 1: Server Name + optional Featured tag pill
        String rawName = (data.name == null || data.name.isBlank()) ? data.ip : data.name;
        FeaturedServer feat = item.featured();
        String tagText = feat != null ? feat.tag() : null;
        float tagPillW = tagText != null ? (CpucFonts.scaledWidth(CpucFonts.Face.MONO, tagText, 0.78f) + 12.0f) : 0.0f;
        boolean drawTag = tagText != null && (topMaxW - tagPillW - 10.0f) >= 68.0f;
        float nameMaxW = drawTag ? (topMaxW - tagPillW - 8.0f) : topMaxW;
        String displayName = UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, rawName, nameMaxW);

        CpucFonts.drawDisplayBold(
                gui, displayName,
                Math.round(midX), Math.round(y + 8.0f),
                ColorMath.withAlphaF(theme.textPrimary(), alpha)
        );
        if (drawTag) {
            float tagX = midX + CpucFonts.width(CpucFonts.Face.DISPLAY_BOLD, displayName) + 7.0f;
            float tagY = y + 7.5f;
            float tagH = 13.5f;
            GlassRenderer.drawRoundedRect(
                    gui, tagX, tagY, tagPillW, tagH, CornerRadii.pill(tagH),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.16f * alpha),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.52f * alpha),
                    0.8f
            );
            CpucFonts.drawScaled(
                    gui, CpucFonts.Face.MONO, tagText,
                    tagX + 6.0f, tagY + (tagH - CpucFonts.lineHeight() * 0.78f) * 0.5f + 0.5f,
                    0.78f, ColorMath.withAlphaF(theme.accentPrimary(), alpha), false
            );
        }

        // Line 2: Monospace IP address (masked when NameProtect is active) + History relative time
        String shownIp = maskIps ? "••••••" : (data.ip != null ? data.ip : "");
        if (item.historyEntry() != null && item.historyEntry().lastJoinedMs() > 0L) {
            shownIp = shownIp + "  •  " + formatRelativeAge(item.historyEntry().lastJoinedMs());
        }
        String clippedIp = UiDraw.truncate(CpucFonts.Face.MONO, shownIp, Math.min(topMaxW, bottomMaxW + 40.0f));
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.MONO, clippedIp,
                midX, y + 22.5f, 0.88f,
                ColorMath.withAlphaF(maskIps ? UiDraw.COLOR_AMBER : theme.textSecondary(), 0.92f * alpha), false
        );

        // Line 3: Live 1-line MOTD preview (or curated description fallback)
        String motdLine = resolveMotdPreview(data, feat, elapsed);
        int motdColor = data.state() == ServerData.State.UNREACHABLE && feat == null
                ? ColorMath.lerpArgb(theme.textMuted(), UiDraw.COLOR_CRIMSON, 0.45f)
                : theme.textMuted();
        String clippedMotd = UiDraw.truncate(CpucFonts.Face.UI, motdLine, bottomMaxW);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.UI, clippedMotd,
                midX, y + 36.5f, 0.90f,
                ColorMath.withAlphaF(motdColor, alpha), false
        );

        cardHits.add(new CardHit(
                item, index,
                new Rect(x, y, w, h),
                favRect,
                secondaryRect,
                joinRect
        ));
    }

    private void renderServerIcon(
            GuiGraphicsExtractor gui,
            ServerData data,
            float x, float y,
            float alpha,
            Theme theme
    ) {
        CornerRadii frameR = CornerRadii.uniform(7.0f);
        CachedFavicon cached = resolveFavicon(data);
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

        // Sleek deterministic themed monogram badge fallback
        String key = ServerListEnhancerModule.normalizeIp(data.ip);
        float hue = ((Math.abs(key.hashCode()) % 360) + 360) % 360;
        int seedTint = ColorMath.hsvToArgb(hue, 0.62f, 0.92f);
        int topCol = ColorMath.lerpArgb(theme.accentPrimary(), seedTint, 0.45f);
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

        String initials = computeMonogram(data.name, data.ip);
        float scale = 1.15f;
        float iw = CpucFonts.scaledWidth(CpucFonts.Face.DISPLAY_BOLD, initials, scale);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.DISPLAY_BOLD, initials,
                x + (32.0f - iw) * 0.5f,
                y + (32.0f - CpucFonts.lineHeight() * scale) * 0.5f + 0.5f,
                scale, ColorMath.withAlphaF(theme.textPrimary(), alpha), false
        );
    }

    private CachedFavicon resolveFavicon(ServerData data) {
        if (this.minecraft == null || data == null) {
            return null;
        }
        byte[] iconBytes = data.getIconBytes();
        if (iconBytes == null || iconBytes.length == 0) {
            return null;
        }
        String key = ServerListEnhancerModule.normalizeIp(data.ip);
        if (key.isEmpty()) {
            return null;
        }
        CachedFavicon cached = faviconCache.computeIfAbsent(key, k -> new CachedFavicon());
        if (cached.lastBytes != null && Arrays.equals(cached.lastBytes, iconBytes)) {
            return cached;
        }
        cached.lastBytes = Arrays.copyOf(iconBytes, iconBytes.length);
        try {
            NativeImage image = NativeImage.read(iconBytes);
            if (image.getWidth() != 64 || image.getHeight() != 64) {
                image.close();
                cached.valid = false;
                return cached;
            }
            if (cached.texture == null) {
                cached.texture = FaviconTexture.forServer(this.minecraft.getTextureManager(), key);
            }
            cached.texture.upload(image);
            cached.valid = true;
        } catch (Throwable ignored) {
            cached.valid = false;
        }
        return cached;
    }

    private void renderEmptyState(GuiGraphicsExtractor gui, float open, Theme theme) {
        float boxH = 82.0f;
        float boxY = listY + Math.max(8.0f, (listH - boxH) * 0.35f);
        CornerRadii r = CornerRadii.uniform(10.0f);
        GlassRenderer.drawRoundedRect(
                gui, listX, boxY, listW, boxH, r,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.44f * open),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.13f * open),
                0.9f
        );

        String heading;
        String subtitle;
        if (!searchQuery.isBlank()) {
            heading = "No servers match \"" + UiDraw.truncate(CpucFonts.Face.UI_BOLD, searchQuery, 180.0f) + "\"";
            subtitle = "Clear your search query or switch tabs to browse other servers.";
        } else {
            switch (activeTab) {
                case FAVORITES -> {
                    heading = "No favorite servers pinned yet";
                    subtitle = "Click the ★ button on any server card to pin your go-to networks here.";
                }
                case HISTORY -> {
                    heading = "No recently joined servers yet";
                    subtitle = "Connect to any server or use Direct Connect to build 1-click reconnect history.";
                }
                case FEATURED -> {
                    heading = "No featured servers available";
                    subtitle = "Try clearing your filter query.";
                }
                default -> {
                    heading = "Your server list is empty";
                    subtitle = "Click Add Server below or browse Featured PvP to save top competitive networks.";
                }
            }
        }

        float hw = CpucFonts.width(CpucFonts.Face.DISPLAY_BOLD, heading);
        CpucFonts.drawDisplayBold(
                gui, heading,
                Math.round(listX + (listW - hw) * 0.5f), Math.round(boxY + 24.0f),
                ColorMath.withAlphaF(theme.textPrimary(), open)
        );
        float sw = CpucFonts.width(CpucFonts.Face.UI, subtitle);
        CpucFonts.drawUi(
                gui, UiDraw.truncate(CpucFonts.Face.UI, subtitle, listW - 24.0f),
                Math.round(listX + Math.max(12.0f, (listW - sw) * 0.5f)), Math.round(boxY + 44.0f),
                ColorMath.withAlphaF(theme.textSecondary(), open)
        );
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

        DisplayItem selected = getSelectedItem();
        boolean canJoin = selected != null;
        boolean canEdit = selected != null && selected.isSaved();
        boolean canRemove = selected != null && (selected.isSaved() || (activeTab == Tab.HISTORY && selected.historyEntry() != null));

        boolean compactBar = shellW < 500.0f;
        String[] labels = compactBar
                ? new String[]{"Join", "Direct", "Add", "Edit", "Del", "Back"}
                : new String[]{"Join Server", "Direct Connect", "Add Server", "Edit", "Remove", "Back"};
        IconId[] icons = {IconId.CRYSTAL, IconId.SHIELD, IconId.PIN, IconId.GEAR, IconId.CLOSE, IconId.RESET};
        boolean[] enabled = {canJoin, true, true, canEdit, canRemove, true};

        for (int i = 0; i < 6; i++) {
            Rect r = actionRects[i];
            boolean hovered = allowHover && enabled[i] && r.contains(mouseX, mouseY);
            boolean focused = allowHover && focusZone == FocusZone.ACTIONS && actionFocusIndex == i;
            boolean primary = i == 0 && canJoin;
            boolean danger = i == 4 && canRemove;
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

    private void renderModal(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float open,
            Theme theme, GlassStyle style
    ) {
        gui.fill(0, 0, this.width, this.height, 0x9204070E);

        boolean isDirect = modalMode == ModalMode.DIRECT_CONNECT;
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        List<DirectConnectEntry> recentHistory = isDirect && module != null
                ? module.getDirectConnectHistory()
                : List.of();
        int shownHistory = isDirect ? Math.min(5, recentHistory.size()) : 0;

        float mw = Math.min(410.0f, this.width - 36.0f);
        float mh = isDirect
                ? (140.0f + (shownHistory > 0 ? 18.0f + shownHistory * 23.0f : 26.0f))
                : 192.0f;
        float mx = (this.width - mw) * 0.5f;
        float my = (this.height - mh) * 0.5f;
        modalCardRect = new Rect(mx, my, mw, mh);

        CornerRadii cardR = CornerRadii.uniform(12.0f);
        GlassRenderer.drawGlassPanel(gui, mx, my, mw, mh, cardR, style, 0.94f, 0.30f * open);
        GlassRenderer.drawRoundedRect(
                gui, mx, my, mw, mh, cardR,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.80f * open),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.72f * open),
                1.15f
        );
        GlassRenderer.drawRoundedGradient(
                gui, mx + 24.0f, my + 1.0f, mw - 48.0f, 1.8f, CornerRadii.pill(1.8f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.95f),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.80f),
                false
        );

        float pad = 18.0f;
        float innerW = mw - pad * 2.0f;

        String kicker = isDirect ? "CPUC // DIRECT CONNECT" : "CPUC // SERVER VAULT";
        String title = switch (modalMode) {
            case ADD_SERVER -> "ADD SERVER";
            case EDIT_SERVER -> "EDIT SERVER";
            case DIRECT_CONNECT -> "DIRECT CONNECT";
            default -> "";
        };
        CpucFonts.drawKicker(gui, kicker, mx + pad, my + 13.0f, theme.accentPrimary(), 0.64f);
        CpucFonts.drawScaled(gui, CpucFonts.Face.DISPLAY_BOLD, title, mx + pad, my + 24.0f, 1.15f, theme.textPrimary(), false);

        GlassRenderer.drawRoundedRect(
                gui, mx + pad, my + 44.0f, innerW, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f)
        );

        boolean showCaret = ((int) (caretBlinkTimer * 2.0f) & 1) == 0;
        float curY = my + 54.0f;

        modalHistoryHits.clear();
        if (!isDirect) {
            // Field 0: Server Name
            CpucFonts.drawKicker(gui, "SERVER NAME", mx + pad, curY, theme.textSecondary(), 0.62f);
            curY += 11.0f;
            modalNameRect = new Rect(mx + pad, curY, innerW, 24.0f);
            drawModalInputField(gui, modalNameRect, modalNameInput, "e.g. PvPHQ Competitive",
                    CpucFonts.Face.UI, modalFocusIndex == 0, showCaret, theme);
            curY += 34.0f;

            // Field 1: Server Address
            CpucFonts.drawKicker(gui, "SERVER ADDRESS", mx + pad, curY, theme.textSecondary(), 0.62f);
            curY += 11.0f;
            modalIpRect = new Rect(mx + pad, curY, innerW, 24.0f);
            drawModalInputField(gui, modalIpRect, modalIpInput, "play.pvphq.com",
                    CpucFonts.Face.MONO, modalFocusIndex == 1, showCaret, theme);
            curY += 29.0f;
        } else {
            // Direct Connect Field 0: Server Address
            CpucFonts.drawKicker(gui, "SERVER ADDRESS", mx + pad, curY, theme.textSecondary(), 0.62f);
            curY += 11.0f;
            modalIpRect = new Rect(mx + pad, curY, innerW, 24.0f);
            drawModalInputField(gui, modalIpRect, modalIpInput, "play.pvphq.com",
                    CpucFonts.Face.MONO, modalFocusIndex == 0, showCaret, theme);
            curY += 32.0f;

            // Recent Direct-Connect History entries
            CpucFonts.drawKicker(gui, "RECENT DIRECT-CONNECT HISTORY", mx + pad, curY, theme.accentPrimary(), 0.60f);
            curY += 12.0f;
            boolean maskIps = isNameProtectActive();
            if (shownHistory == 0) {
                CpucFonts.drawUi(gui, "No recent servers yet — type an IP above to join.",
                        Math.round(mx + pad), Math.round(curY + 3.0f), theme.textMuted());
            } else {
                for (int i = 0; i < shownHistory; i++) {
                    DirectConnectEntry entry = recentHistory.get(i);
                    float rh = 21.0f;
                    Rect rowR = new Rect(mx + pad, curY, innerW, rh);
                    Rect delR = new Rect(rowR.x() + rowR.w() - 20.0f, curY + 2.0f, 18.0f, rh - 4.0f);
                    boolean rowHover = rowR.contains(mouseX, mouseY);
                    boolean delHover = delR.contains(mouseX, mouseY);
                    boolean rowFocus = modalFocusIndex == 3 + i;

                    CornerRadii rr = CornerRadii.uniform(5.5f);
                    GlassRenderer.drawRoundedRect(
                            gui, rowR.x(), rowR.y(), rowR.w(), rowR.h(), rr,
                            (rowHover || rowFocus) ? ColorMath.withAlphaF(theme.accentPrimary(), 0.20f)
                                    : ColorMath.withAlphaF(0xFF070C18, 0.56f),
                            (rowHover || rowFocus) ? ColorMath.withAlphaF(theme.accentPrimary(), 0.72f)
                                    : ColorMath.withAlphaF(0xFFFFFFFF, 0.12f),
                            0.85f
                    );
                    if (rowFocus) {
                        ClickGuiScreen.drawFocusRing(gui, rowR.x(), rowR.y(), rowR.w(), rowR.h(), rr, theme, 1.0f);
                    }
                    String ipDisplay = maskIps ? "••••••" : entry.ip();
                    String label = entry.name() != null && !entry.name().isBlank() && !entry.name().equalsIgnoreCase(entry.ip())
                            ? entry.name() + "  ·  " + ipDisplay
                            : ipDisplay;
                    CpucFonts.drawMono(
                            gui, UiDraw.truncate(CpucFonts.Face.MONO, label, innerW - 34.0f),
                            Math.round(rowR.x() + 7.0f),
                            Math.round(rowR.y() + (rowR.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                            theme.textPrimary()
                    );
                    GlassRenderer.drawProceduralIcon(
                            gui, IconId.CLOSE,
                            delR.x() + 5.0f, delR.y() + 4.5f, 8.0f,
                            delHover ? UiDraw.COLOR_CRIMSON : theme.textMuted()
                    );
                    modalHistoryHits.add(new ModalHistoryHit(entry, rowR, delR));
                    curY += rh + 2.0f;
                }
            }
        }

        if (!modalError.isEmpty()) {
            CpucFonts.drawUi(
                    gui, UiDraw.truncate(CpucFonts.Face.UI, modalError, innerW),
                    Math.round(mx + pad), Math.round(my + mh - 50.0f), UiDraw.COLOR_CRIMSON
            );
        }

        // Modal bottom buttons
        float btnH = 24.0f;
        float btnY = my + mh - 36.0f;
        float gap = 8.0f;
        float halfW = (innerW - gap) * 0.5f;
        modalPrimaryBtnRect = new Rect(mx + pad, btnY, halfW, btnH);
        modalCancelBtnRect = new Rect(mx + pad + halfW + gap, btnY, halfW, btnH);

        int primaryFocusSlot = isDirect ? 1 : 2;
        int cancelFocusSlot = isDirect ? 2 : 3;
        boolean hoverPrimary = modalPrimaryBtnRect.contains(mouseX, mouseY);
        boolean hoverCancel = modalCancelBtnRect.contains(mouseX, mouseY);
        boolean focusPrimary = modalFocusIndex == primaryFocusSlot;
        boolean focusCancel = modalFocusIndex == cancelFocusSlot;

        String primaryText = isDirect ? "Join Server" : (modalMode == ModalMode.EDIT_SERVER ? "Save Changes" : "Save Server");
        UiDraw.drawGlassButton(
                gui, modalPrimaryBtnRect.x(), modalPrimaryBtnRect.y(), modalPrimaryBtnRect.w(), modalPrimaryBtnRect.h(),
                primaryText, IconId.CRYSTAL, hoverPrimary || focusPrimary, true, false, mouseX, mouseY, theme, style
        );
        if (focusPrimary) {
            ClickGuiScreen.drawFocusRing(gui, modalPrimaryBtnRect.x(), modalPrimaryBtnRect.y(),
                    modalPrimaryBtnRect.w(), modalPrimaryBtnRect.h(), buttonRadii(btnH, theme), theme, 1.0f);
        }

        UiDraw.drawGlassButton(
                gui, modalCancelBtnRect.x(), modalCancelBtnRect.y(), modalCancelBtnRect.w(), modalCancelBtnRect.h(),
                "Cancel", IconId.CLOSE, hoverCancel || focusCancel, false, true, mouseX, mouseY, theme, style
        );
        if (focusCancel) {
            ClickGuiScreen.drawFocusRing(gui, modalCancelBtnRect.x(), modalCancelBtnRect.y(),
                    modalCancelBtnRect.w(), modalCancelBtnRect.h(), buttonRadii(btnH, theme), theme, 1.0f);
        }
    }

    private void drawModalInputField(
            GuiGraphicsExtractor gui,
            Rect rect,
            String value,
            String placeholder,
            CpucFonts.Face face,
            boolean focused,
            boolean showCaret,
            Theme theme
    ) {
        CornerRadii r = CornerRadii.uniform(6.5f);
        GlassRenderer.drawRoundedRect(
                gui, rect.x(), rect.y(), rect.w(), rect.h(), r,
                ColorMath.withAlphaF(0xFF070C18, focused ? 0.88f : 0.70f),
                focused ? ColorMath.withAlphaF(theme.accentPrimary(), 0.92f) : ColorMath.withAlphaF(0xFFFFFFFF, 0.20f),
                focused ? 1.15f : 0.9f
        );
        if (focused) {
            ClickGuiScreen.drawFocusRing(gui, rect.x(), rect.y(), rect.w(), rect.h(), r, theme, 1.0f);
        }
        float maxW = rect.w() - 16.0f;
        int ty = Math.round(rect.y() + (rect.h() - CpucFonts.lineHeight()) * 0.5f + 0.5f);
        if (value.isEmpty() && !focused) {
            CpucFonts.draw(gui, face, UiDraw.truncate(face, placeholder, maxW),
                    Math.round(rect.x() + 8.0f), ty, ColorMath.withAlphaF(theme.textSecondary(), 0.65f), false);
        } else {
            String shown = value;
            while (!shown.isEmpty() && CpucFonts.width(face, shown) > maxW - 6.0f) {
                shown = shown.substring(1);
            }
            CpucFonts.draw(gui, face, shown + (focused && showCaret ? "|" : ""),
                    Math.round(rect.x() + 8.0f), ty, theme.textPrimary(), false);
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

        if (modalMode != ModalMode.NONE) {
            return handleModalMouseClick(mx, my);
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

        // Refresh button
        if (refreshRect.contains(mx, my)) {
            playClick(1.28f);
            triggerParallelPingRefresh(true);
            return true;
        }

        // Tabs
        Tab[] tabs = Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            if (tabRects[i] != null && tabRects[i].contains(mx, my)) {
                switchTab(tabs[i]);
                return true;
            }
        }

        // Server cards (inside viewport)
        if (UiDraw.isInside(mx, my, listX, listY, listW, listH)) {
            for (CardHit hit : cardHits) {
                if (hit.favBtn().contains(mx, my)) {
                    toggleFavoriteFor(hit.item().serverData());
                    return true;
                }
                if (hit.secondaryBtn().w() > 0.0f && hit.secondaryBtn().contains(mx, my)) {
                    if (activeTab == Tab.FEATURED && hit.item().featured() != null) {
                        saveFeaturedServer(hit.item().featured());
                    } else if (activeTab == Tab.HISTORY && hit.item().historyEntry() != null) {
                        removeHistoryEntry(hit.item().historyEntry());
                    }
                    return true;
                }
                if (hit.joinBtn().contains(mx, my)) {
                    connectToServer(hit.item().serverData());
                    return true;
                }
                if (hit.card().contains(mx, my)) {
                    long now = System.currentTimeMillis();
                    boolean isDouble = doubleClick
                            || (hit.item().key().equals(lastCardClickKey) && (now - lastCardClickMs) < 340L);
                    lastCardClickMs = now;
                    lastCardClickKey = hit.item().key();
                    selectedKey = hit.item().key();
                    cardFocusIndex = hit.index();
                    if (isDouble) {
                        connectToServer(hit.item().serverData());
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

    private boolean handleModalMouseClick(double mx, double my) {
        if (!modalCardRect.contains(mx, my)) {
            closeModal();
            return true;
        }
        boolean isDirect = modalMode == ModalMode.DIRECT_CONNECT;
        if (!isDirect && modalNameRect.contains(mx, my)) {
            modalFocusIndex = 0;
            caretBlinkTimer = 0.0f;
            return true;
        }
        if (modalIpRect.contains(mx, my)) {
            modalFocusIndex = isDirect ? 0 : 1;
            caretBlinkTimer = 0.0f;
            return true;
        }
        if (isDirect) {
            for (ModalHistoryHit hit : modalHistoryHits) {
                if (hit.deleteBtn().contains(mx, my)) {
                    removeHistoryEntry(hit.entry());
                    return true;
                }
                if (hit.row().contains(mx, my)) {
                    DirectConnectEntry e = hit.entry();
                    closeModal();
                    connectToServer(new ServerData(e.name(), e.ip(), ServerData.Type.OTHER));
                    return true;
                }
            }
        }
        if (modalPrimaryBtnRect.contains(mx, my)) {
            submitModal();
            return true;
        }
        if (modalCancelBtnRect.contains(mx, my)) {
            closeModal();
            return true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (modalMode != ModalMode.NONE) {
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

        if (modalMode != ModalMode.NONE) {
            return handleModalKeyPressed(event);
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

        // Search input text editing when active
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
                if (!currentItems.isEmpty()) {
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

        // Global shortcut: R refreshes pings
        if (key == GLFW.GLFW_KEY_R && !event.hasControlDown()) {
            playClick(1.28f);
            triggerParallelPingRefresh(true);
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

        // Tab / Shift+Tab full zone navigation: Tabs -> Search -> Refresh -> Server Cards -> Bottom Actions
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

    private void cycleFocusTab(boolean reverse) {
        playClick(1.12f);
        if (focusZone == FocusZone.NONE) {
            focusZone = reverse ? FocusZone.ACTIONS : FocusZone.TABS;
            tabFocusIndex = activeTab.ordinal();
            actionFocusIndex = reverse ? 5 : 0;
            return;
        }

        if (!reverse) {
            switch (focusZone) {
                case TABS -> {
                    if (tabFocusIndex + 1 < Tab.values().length) {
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
                    } else if (!currentItems.isEmpty()) {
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
                    if (cardFocusIndex + 1 < currentItems.size()) {
                        cardFocusIndex++;
                        syncSelectionToFocusedCard();
                        ensureCardVisible(cardFocusIndex);
                    } else {
                        focusZone = FocusZone.ACTIONS;
                        actionFocusIndex = 0;
                    }
                }
                case ACTIONS -> {
                    if (actionFocusIndex + 1 < 6) {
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
                        actionFocusIndex = 5;
                    }
                }
                case SEARCH -> {
                    if (searchFocusIndex == 1) {
                        searchFocusIndex = 0;
                        searchInputFocused = true;
                        caretBlinkTimer = 0.0f;
                    } else {
                        searchInputFocused = false;
                        focusZone = FocusZone.TABS;
                        tabFocusIndex = Tab.values().length - 1;
                    }
                }
                case CARDS -> {
                    if (cardFocusIndex > 0) {
                        cardFocusIndex--;
                        syncSelectionToFocusedCard();
                        ensureCardVisible(cardFocusIndex);
                    } else {
                        focusZone = FocusZone.SEARCH;
                        searchFocusIndex = 1;
                    }
                }
                case ACTIONS -> {
                    if (actionFocusIndex > 0) {
                        actionFocusIndex--;
                    } else if (!currentItems.isEmpty()) {
                        focusZone = FocusZone.CARDS;
                        cardFocusIndex = currentItems.size() - 1;
                        syncSelectionToFocusedCard();
                        ensureCardVisible(cardFocusIndex);
                    } else {
                        focusZone = FocusZone.SEARCH;
                        searchFocusIndex = 1;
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
            if (!currentItems.isEmpty()) {
                focusZone = FocusZone.CARDS;
                int sel = findSelectedCardIndex();
                cardFocusIndex = wasNone ? Math.min(currentItems.size() - 1, sel) : 0;
                syncSelectionToFocusedCard();
                ensureCardVisible(cardFocusIndex);
            } else {
                focusZone = FocusZone.ACTIONS;
                actionFocusIndex = 1;
            }
            return;
        }
        if (focusZone == FocusZone.CARDS) {
            if (cardFocusIndex + 1 < currentItems.size()) {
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
            if (!currentItems.isEmpty()) {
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
            if (!currentItems.isEmpty()) {
                focusZone = FocusZone.CARDS;
                cardFocusIndex = currentItems.size() - 1;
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
            searchFocusIndex = 1;
        } else if (focusZone == FocusZone.SEARCH) {
            focusZone = FocusZone.ACTIONS;
            actionFocusIndex = 0;
        }
    }

    private void handleHorizontalArrow(int dir) {
        playClick(1.12f);
        switch (focusZone) {
            case TABS -> {
                int len = Tab.values().length;
                tabFocusIndex = (tabFocusIndex + dir + len) % len;
                switchTab(Tab.values()[tabFocusIndex]);
            }
            case SEARCH -> {
                searchFocusIndex = searchFocusIndex == 0 ? 1 : 0;
                searchInputFocused = (searchFocusIndex == 0);
            }
            case ACTIONS -> actionFocusIndex = (actionFocusIndex + dir + 6) % 6;
            default -> {
                int len = Tab.values().length;
                int next = (activeTab.ordinal() + dir + len) % len;
                focusZone = FocusZone.TABS;
                tabFocusIndex = next;
                switchTab(Tab.values()[next]);
            }
        }
    }

    private boolean activateCurrentFocus(boolean isSpace) {
        switch (focusZone) {
            case TABS -> {
                if (tabFocusIndex >= 0 && tabFocusIndex < Tab.values().length) {
                    switchTab(Tab.values()[tabFocusIndex]);
                }
                return true;
            }
            case SEARCH -> {
                if (searchFocusIndex == 0) {
                    searchInputFocused = true;
                    caretBlinkTimer = 0.0f;
                } else {
                    playClick(1.28f);
                    triggerParallelPingRefresh(true);
                }
                return true;
            }
            case CARDS -> {
                DisplayItem item = getSelectedItem();
                if (item != null) {
                    connectToServer(item.serverData());
                }
                return true;
            }
            case ACTIONS -> {
                activateBottomAction(actionFocusIndex);
                return true;
            }
            case NONE -> {
                if (!isSpace) {
                    DisplayItem item = getSelectedItem();
                    if (item != null) {
                        connectToServer(item.serverData());
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    private boolean handleModalKeyPressed(KeyEvent event) {
        int key = event.key();
        boolean isDirect = modalMode == ModalMode.DIRECT_CONNECT;
        int historyCount = modalHistoryHits.size();
        int totalSlots = isDirect ? (3 + historyCount) : 4;

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            closeModal();
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB) {
            if (event.hasShiftDown()) {
                modalFocusIndex = modalFocusIndex <= 0 ? totalSlots - 1 : modalFocusIndex - 1;
            } else {
                modalFocusIndex = (modalFocusIndex + 1) % totalSlots;
            }
            caretBlinkTimer = 0.0f;
            playClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_DOWN) {
            modalFocusIndex = (modalFocusIndex + 1) % totalSlots;
            playClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP) {
            modalFocusIndex = modalFocusIndex <= 0 ? totalSlots - 1 : modalFocusIndex - 1;
            playClick(1.12f);
            return true;
        }

        boolean onNameField = !isDirect && modalFocusIndex == 0;
        boolean onIpField = (isDirect && modalFocusIndex == 0) || (!isDirect && modalFocusIndex == 1);

        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (onNameField && !modalNameInput.isEmpty()) {
                modalNameInput = modalNameInput.substring(0, modalNameInput.length() - 1);
                modalError = "";
            } else if (onIpField && !modalIpInput.isEmpty()) {
                modalIpInput = modalIpInput.substring(0, modalIpInput.length() - 1);
                modalError = "";
            }
            return true;
        }
        if (event.isPaste() && this.minecraft != null) {
            String clip = sanitizeSingleLine(this.minecraft.keyboardHandler.getClipboard());
            if (!clip.isEmpty()) {
                if (onNameField) {
                    modalNameInput = clampLen(modalNameInput + clip, 48);
                } else if (onIpField) {
                    modalIpInput = clampLen(modalIpInput + clip.trim(), 128);
                }
                modalError = "";
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER
                || (key == GLFW.GLFW_KEY_SPACE && !onNameField && !onIpField)) {
            int cancelSlot = isDirect ? 2 : 3;
            if (modalFocusIndex == cancelSlot) {
                closeModal();
            } else if (isDirect && modalFocusIndex >= 3) {
                int idx = modalFocusIndex - 3;
                if (idx < modalHistoryHits.size()) {
                    DirectConnectEntry entry = modalHistoryHits.get(idx).entry();
                    closeModal();
                    connectToServer(new ServerData(entry.name(), entry.ip(), ServerData.Type.OTHER));
                }
            } else {
                submitModal();
            }
            return true;
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (!event.isAllowedChatCharacter()) {
            return super.charTyped(event);
        }
        String ch = event.codepointAsString();
        if (modalMode != ModalMode.NONE) {
            boolean isDirect = modalMode == ModalMode.DIRECT_CONNECT;
            if (!isDirect && modalFocusIndex == 0) {
                modalNameInput = clampLen(modalNameInput + ch, 48);
                modalError = "";
                return true;
            }
            if ((isDirect && modalFocusIndex == 0) || (!isDirect && modalFocusIndex == 1)) {
                if (!ch.isBlank()) {
                    modalIpInput = clampLen(modalIpInput + ch, 128);
                    modalError = "";
                }
                return true;
            }
            return true;
        }

        if (searchInputFocused) {
            searchQuery = clampLen(searchQuery + ch, 48);
            targetScroll = 0.0f;
            return true;
        }
        return super.charTyped(event);
    }

    // -------------------------------------------------------------------------
    // Server List Actions, Modals & Multi-Threaded Parallel Pinging
    // -------------------------------------------------------------------------

    private void restoreLastUsedTab() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.profileManager() == null) {
            activeTab = Tab.FEATURED;
            return;
        }
        String saved = client.profileManager().getState().getMultiplayerLastTab();
        try {
            activeTab = Tab.valueOf(saved);
        } catch (IllegalArgumentException ignored) {
            activeTab = Tab.FEATURED;
        }
    }

    private void persistLastUsedTab(Tab tab) {
        if (tab == null) {
            return;
        }
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.profileManager() != null) {
            client.profileManager().getState().setMultiplayerLastTab(tab.name());
            try {
                client.profileManager().saveState();
            } catch (Exception ignored) {
            }
        }
    }

    public String getActiveTabName() {
        return activeTab.name();
    }

    public void selectTabByName(String name) {
        try {
            switchTab(Tab.valueOf(name));
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void switchTab(Tab next) {
        if (activeTab == next) {
            return;
        }
        playClick(1.20f);
        activeTab = next;
        persistLastUsedTab(next);
        targetScroll = 0.0f;
        scrollSpring.snapTo(0.0f);
        cascadeElapsed = 0.0f;
        rebuildVisibleItems();
        if (!currentItems.isEmpty()) {
            selectedKey = currentItems.get(0).key();
            cardFocusIndex = 0;
        } else {
            selectedKey = null;
            cardFocusIndex = 0;
        }
        if (next == Tab.FEATURED || next == Tab.HISTORY) {
            pingUnpingedVisibleServers();
        }
    }

    private void activateBottomAction(int index) {
        DisplayItem selected = getSelectedItem();
        switch (index) {
            case 0 -> { // Join Server
                if (selected != null) {
                    connectToServer(selected.serverData());
                } else {
                    showToast("Select a server to join", true);
                }
            }
            case 1 -> { // Direct Connect
                playClick(1.22f);
                openDirectConnectModal();
            }
            case 2 -> { // Add Server
                playClick(1.22f);
                openAddServerModal();
            }
            case 3 -> { // Edit
                if (selected != null && selected.isSaved()) {
                    playClick(1.20f);
                    openEditServerModal(selected);
                } else {
                    showToast("Select a saved server to edit", true);
                }
            }
            case 4 -> { // Remove
                if (selected != null && selected.isSaved() && serverList != null) {
                    playClick(0.90f);
                    String removedName = selected.serverData().name;
                    serverList.remove(selected.serverData());
                    serverList.save();
                    selectedKey = null;
                    rebuildVisibleItems();
                    if (!currentItems.isEmpty()) {
                        selectedKey = currentItems.get(Math.min(cardFocusIndex, currentItems.size() - 1)).key();
                    }
                    showToast("Removed " + removedName, false);
                } else if (selected != null && activeTab == Tab.HISTORY && selected.historyEntry() != null) {
                    removeHistoryEntry(selected.historyEntry());
                }
            }
            case 5 -> onClose();
            default -> {
            }
        }
    }

    private void openAddServerModal() {
        modalMode = ModalMode.ADD_SERVER;
        editingServerIndex = -1;
        modalNameInput = "";
        modalIpInput = "";
        modalError = "";
        modalFocusIndex = 0;
        caretBlinkTimer = 0.0f;
    }

    private void openEditServerModal(DisplayItem item) {
        modalMode = ModalMode.EDIT_SERVER;
        editingServerIndex = item.savedIndex();
        modalNameInput = item.serverData().name != null ? item.serverData().name : "";
        modalIpInput = item.serverData().ip != null ? item.serverData().ip : "";
        modalError = "";
        modalFocusIndex = 0;
        caretBlinkTimer = 0.0f;
    }

    private void openDirectConnectModal() {
        modalMode = ModalMode.DIRECT_CONNECT;
        editingServerIndex = -1;
        modalNameInput = "";
        modalIpInput = "";
        modalError = "";
        modalFocusIndex = 0;
        caretBlinkTimer = 0.0f;
    }

    private void closeModal() {
        playClick(0.95f);
        modalMode = ModalMode.NONE;
        modalError = "";
    }

    private void submitModal() {
        String ip = modalIpInput.trim();
        if (ip.isEmpty() || !ServerAddress.isValidAddress(ip)) {
            modalError = "Enter a valid server address (e.g. play.pvphq.com)";
            playClick(0.86f);
            return;
        }

        if (modalMode == ModalMode.DIRECT_CONNECT) {
            playClick(1.28f);
            modalMode = ModalMode.NONE;
            ServerData directData = new ServerData(ip, ip, ServerData.Type.OTHER);
            connectToServer(directData);
            return;
        }

        if (serverList == null) {
            closeModal();
            return;
        }

        String name = modalNameInput.trim().isEmpty() ? ip : modalNameInput.trim();
        if (modalMode == ModalMode.ADD_SERVER) {
            ServerData added = new ServerData(name, ip, ServerData.Type.OTHER);
            serverList.add(added, false);
            serverList.save();
            playClick(1.28f);
            modalMode = ModalMode.NONE;
            activeTab = Tab.MY_SERVERS;
            persistLastUsedTab(Tab.MY_SERVERS);
            selectedKey = ServerListEnhancerModule.normalizeIp(ip) + "#" + (serverList.size() - 1);
            rebuildVisibleItems();
            pingSingleServer(added, true);
            showToast("Added " + name, false);
        } else if (modalMode == ModalMode.EDIT_SERVER && editingServerIndex >= 0 && editingServerIndex < serverList.size()) {
            ServerData existing = serverList.get(editingServerIndex);
            existing.name = name;
            existing.ip = ip;
            serverList.save();
            playClick(1.26f);
            modalMode = ModalMode.NONE;
            selectedKey = ServerListEnhancerModule.normalizeIp(ip) + "#" + editingServerIndex;
            rebuildVisibleItems();
            pingSingleServer(existing, true);
            showToast("Updated " + name, false);
        }
    }

    private void connectToServer(ServerData data) {
        if (data == null || data.ip == null || data.ip.isBlank() || this.minecraft == null) {
            return;
        }
        playClick(1.30f);
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        if (module != null) {
            module.recordJoin(data.ip, data.name);
        }
        shutdownPinger();
        ConnectScreen.startConnecting(
                this,
                this.minecraft,
                ServerAddress.parseString(data.ip),
                data,
                false,
                null
        );
    }

    private void toggleFavoriteFor(ServerData data) {
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        if (module == null || data == null) {
            return;
        }
        boolean nowFav = module.toggleFavorite(data.ip);
        playClick(nowFav ? 1.28f : 0.96f);
        showToast(nowFav ? ("Pinned " + data.name + " to Favorites") : ("Unpinned " + data.name), false);
    }

    private void saveFeaturedServer(FeaturedServer featured) {
        if (serverList == null || featured == null) {
            return;
        }
        String norm = ServerListEnhancerModule.normalizeIp(featured.ip());
        for (int i = 0; i < serverList.size(); i++) {
            if (ServerListEnhancerModule.normalizeIp(serverList.get(i).ip).equals(norm)) {
                showToast(featured.name() + " is already in My Servers", false);
                return;
            }
        }
        ServerData added = new ServerData(featured.name(), featured.ip(), ServerData.Type.OTHER);
        ServerData cached = featuredDataMap.get(norm);
        if (cached != null) {
            added.copyFrom(cached);
            added.name = featured.name();
            added.ip = featured.ip();
            added.motd = cached.motd;
            added.status = cached.status;
            added.players = cached.players;
            added.ping = cached.ping;
            added.protocol = cached.protocol;
            added.setState(cached.state());
        }
        serverList.add(added, false);
        serverList.save();
        playClick(1.28f);
        showToast("Saved " + featured.name() + " to My Servers", false);
    }

    private void removeHistoryEntry(DirectConnectEntry entry) {
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        if (module == null || entry == null) {
            return;
        }
        playClick(0.92f);
        module.removeHistoryEntry(entry.ip());
        showToast("Removed " + entry.ip() + " from History", false);
    }

    private void ensureFeaturedDataInitialized() {
        for (FeaturedServer f : ServerListEnhancerModule.FEATURED_SERVERS) {
            String key = ServerListEnhancerModule.normalizeIp(f.ip());
            featuredDataMap.computeIfAbsent(key, k -> new ServerData(f.name(), f.ip(), ServerData.Type.OTHER));
        }
    }

    private void rebuildVisibleItems() {
        currentItems.clear();
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        String query = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);

        Map<String, Integer> savedIndexByIp = new HashMap<>();
        if (serverList != null) {
            for (int i = 0; i < serverList.size(); i++) {
                savedIndexByIp.putIfAbsent(ServerListEnhancerModule.normalizeIp(serverList.get(i).ip), i);
            }
        }

        switch (activeTab) {
            case MY_SERVERS -> {
                if (serverList != null) {
                    for (int i = 0; i < serverList.size(); i++) {
                        ServerData d = serverList.get(i);
                        FeaturedServer feat = ServerListEnhancerModule.findFeaturedByIp(d.ip);
                        if (matchesSearch(d.name, d.ip, feat, query)) {
                            currentItems.add(new DisplayItem(
                                    ServerListEnhancerModule.normalizeIp(d.ip) + "#" + i,
                                    d, i, feat, null
                            ));
                        }
                    }
                }
            }
            case FAVORITES -> {
                Set<String> addedIps = new LinkedHashSet<>();
                if (serverList != null && module != null) {
                    for (int i = 0; i < serverList.size(); i++) {
                        ServerData d = serverList.get(i);
                        String norm = ServerListEnhancerModule.normalizeIp(d.ip);
                        if (module.isFavorite(norm)) {
                            FeaturedServer feat = ServerListEnhancerModule.findFeaturedByIp(d.ip);
                            if (matchesSearch(d.name, d.ip, feat, query)) {
                                currentItems.add(new DisplayItem(norm + "#" + i, d, i, feat, null));
                                addedIps.add(norm);
                            }
                        }
                    }
                }
                if (module != null) {
                    for (FeaturedServer feat : ServerListEnhancerModule.FEATURED_SERVERS) {
                        String norm = ServerListEnhancerModule.normalizeIp(feat.ip());
                        if (!addedIps.contains(norm) && module.isFavorite(norm)
                                && matchesSearch(feat.name(), feat.ip(), feat, query)) {
                            ServerData d = featuredDataMap.computeIfAbsent(
                                    norm, k -> new ServerData(feat.name(), feat.ip(), ServerData.Type.OTHER)
                            );
                            currentItems.add(new DisplayItem("feat:" + norm, d, -1, feat, null));
                        }
                    }
                }
            }
            case FEATURED -> {
                for (FeaturedServer feat : ServerListEnhancerModule.FEATURED_SERVERS) {
                    if (!matchesSearch(feat.name(), feat.ip(), feat, query)) {
                        continue;
                    }
                    String norm = ServerListEnhancerModule.normalizeIp(feat.ip());
                    Integer savedIdx = savedIndexByIp.get(norm);
                    ServerData data;
                    int idx = -1;
                    if (savedIdx != null && serverList != null) {
                        data = serverList.get(savedIdx);
                        idx = savedIdx;
                    } else {
                        data = featuredDataMap.computeIfAbsent(
                                norm, k -> new ServerData(feat.name(), feat.ip(), ServerData.Type.OTHER)
                        );
                    }
                    currentItems.add(new DisplayItem("feat:" + norm, data, idx, feat, null));
                }
            }
            case HISTORY -> {
                if (module != null) {
                    for (DirectConnectEntry entry : module.getDirectConnectHistory()) {
                        String norm = ServerListEnhancerModule.normalizeIp(entry.ip());
                        FeaturedServer feat = ServerListEnhancerModule.findFeaturedByIp(entry.ip());
                        if (!matchesSearch(entry.name(), entry.ip(), feat, query)) {
                            continue;
                        }
                        Integer savedIdx = savedIndexByIp.get(norm);
                        ServerData data;
                        int idx = -1;
                        if (savedIdx != null && serverList != null) {
                            data = serverList.get(savedIdx);
                            idx = savedIdx;
                        } else {
                            data = historyDataMap.computeIfAbsent(
                                    norm, k -> new ServerData(entry.name(), entry.ip(), ServerData.Type.OTHER)
                            );
                        }
                        currentItems.add(new DisplayItem("hist:" + norm, data, idx, feat, entry));
                    }
                }
            }
        }

        if (selectedKey != null) {
            boolean stillPresent = false;
            for (DisplayItem item : currentItems) {
                if (item.key().equals(selectedKey)) {
                    stillPresent = true;
                    break;
                }
            }
            if (!stillPresent) {
                selectedKey = currentItems.isEmpty() ? null : currentItems.get(0).key();
            }
        }
        if (cardFocusIndex >= currentItems.size()) {
            cardFocusIndex = Math.max(0, currentItems.size() - 1);
        }
    }

    private void triggerParallelPingRefresh(boolean showFeedback) {
        if (this.minecraft == null) {
            return;
        }
        Set<ServerData> targets = new LinkedHashSet<>();
        if (serverList != null) {
            for (int i = 0; i < serverList.size(); i++) {
                targets.add(serverList.get(i));
            }
        }
        for (DisplayItem item : currentItems) {
            targets.add(item.serverData());
        }
        if (targets.isEmpty()) {
            return;
        }

        int gen = pingGeneration.incrementAndGet();
        this.pinger.removeAll();
        if (pingPool != null) {
            pingPool.shutdownNow();
        }
        int threads = Math.min(12, Math.max(4, targets.size()));
        pingPool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "CPUC-Multiplayer-Pinger");
            t.setDaemon(true);
            return t;
        });

        activePings.set(targets.size());
        EventLoopGroupHolder eventLoop = resolveEventLoop();

        for (ServerData data : targets) {
            boolean isSaved = isInServerList(data);
            submitPingTask(data, isSaved, gen, eventLoop);
        }
        if (showFeedback) {
            showToast("Pinging " + targets.size() + " servers in parallel...", false);
        }
    }

    private void pingUnpingedVisibleServers() {
        if (this.minecraft == null) {
            return;
        }
        List<ServerData> unpinged = new ArrayList<>();
        for (DisplayItem item : currentItems) {
            if (item.serverData().state() == ServerData.State.INITIAL) {
                unpinged.add(item.serverData());
            }
        }
        if (unpinged.isEmpty()) {
            return;
        }
        if (pingPool == null || pingPool.isShutdown()) {
            pingPool = Executors.newFixedThreadPool(Math.min(8, Math.max(4, unpinged.size())), r -> {
                Thread t = new Thread(r, "CPUC-Multiplayer-Pinger");
                t.setDaemon(true);
                return t;
            });
        }
        int gen = pingGeneration.get();
        EventLoopGroupHolder eventLoop = resolveEventLoop();
        activePings.addAndGet(unpinged.size());
        for (ServerData data : unpinged) {
            submitPingTask(data, isInServerList(data), gen, eventLoop);
        }
    }

    private void pingSingleServer(ServerData data, boolean isSaved) {
        if (this.minecraft == null || data == null) {
            return;
        }
        if (pingPool == null || pingPool.isShutdown()) {
            pingPool = Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "CPUC-Multiplayer-Pinger");
                t.setDaemon(true);
                return t;
            });
        }
        int gen = pingGeneration.get();
        activePings.incrementAndGet();
        submitPingTask(data, isSaved, gen, resolveEventLoop());
    }

    private void submitPingTask(ServerData data, boolean isSaved, int gen, EventLoopGroupHolder eventLoop) {
        data.setState(ServerData.State.PINGING);
        data.motd = CommonComponents.EMPTY;
        data.status = CommonComponents.EMPTY;
        data.ping = -1L;

        ExecutorService pool = this.pingPool;
        if (pool == null || pool.isShutdown()) {
            activePings.decrementAndGet();
            return;
        }
        pool.submit(() -> {
            try {
                if (pingGeneration.get() != gen) {
                    return;
                }
                this.pinger.pingServer(
                        data,
                        () -> {
                            if (isSaved && this.minecraft != null) {
                                this.minecraft.execute(() -> ServerList.saveSingleServer(data));
                            }
                        },
                        () -> {
                            int currentProtocol = SharedConstants.getCurrentVersion().protocolVersion();
                            data.setState(data.protocol == currentProtocol
                                    ? ServerData.State.SUCCESSFUL
                                    : ServerData.State.INCOMPATIBLE);
                        },
                        eventLoop
                );
            } catch (UnknownHostException e) {
                data.setState(ServerData.State.UNREACHABLE);
                data.motd = Component.literal("Can't resolve hostname");
            } catch (Exception e) {
                data.setState(ServerData.State.UNREACHABLE);
                data.motd = Component.literal("Can't connect to server");
            } finally {
                if (pingGeneration.get() == gen) {
                    activePings.updateAndGet(v -> Math.max(0, v - 1));
                }
            }
        });
    }

    private EventLoopGroupHolder resolveEventLoop() {
        boolean nativeTransport = this.minecraft != null && this.minecraft.options != null
                && this.minecraft.options.useNativeTransport();
        return EventLoopGroupHolder.remote(nativeTransport);
    }

    private void shutdownPinger() {
        pingGeneration.incrementAndGet();
        this.pinger.removeAll();
        if (pingPool != null) {
            pingPool.shutdownNow();
            pingPool = null;
        }
        activePings.set(0);
    }

    private boolean isInServerList(ServerData data) {
        if (serverList == null || data == null) {
            return false;
        }
        for (int i = 0; i < serverList.size(); i++) {
            if (serverList.get(i) == data) {
                return true;
            }
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Helpers & Formatting
    // -------------------------------------------------------------------------

    private DisplayItem getSelectedItem() {
        if (selectedKey == null) {
            return null;
        }
        for (DisplayItem item : currentItems) {
            if (item.key().equals(selectedKey)) {
                return item;
            }
        }
        return null;
    }

    private int findSelectedCardIndex() {
        if (selectedKey == null) {
            return 0;
        }
        for (int i = 0; i < currentItems.size(); i++) {
            if (currentItems.get(i).key().equals(selectedKey)) {
                return i;
            }
        }
        return 0;
    }

    private void syncSelectionToFocusedCard() {
        if (cardFocusIndex >= 0 && cardFocusIndex < currentItems.size()) {
            selectedKey = currentItems.get(cardFocusIndex).key();
        }
    }

    private void ensureCardVisible(int index) {
        if (index < 0 || index >= currentItems.size() || listH <= 1.0f) {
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

    private boolean isNameProtectActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return false;
        }
        return client.moduleManager().getByClass(NameProtectModule.class)
                .map(NameProtectModule::isModuleActive)
                .orElse(false);
    }

    private static boolean matchesSearch(String name, String ip, FeaturedServer feat, String query) {
        if (query == null || query.isEmpty()) {
            return true;
        }
        if (name != null && name.toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (ip != null && ip.toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (feat != null) {
            if (feat.tag().toLowerCase(Locale.ROOT).contains(query)) {
                return true;
            }
            if (feat.description().toLowerCase(Locale.ROOT).contains(query)) {
                return true;
            }
        }
        return false;
    }

    private record PingBadgeInfo(String text, int color) {
    }

    private static PingBadgeInfo buildPingBadge(ServerData data, float elapsed, Theme theme) {
        ServerData.State state = data.state();
        if (state == ServerData.State.PINGING || state == ServerData.State.INITIAL) {
            int dots = ((int) (elapsed * 3.0f)) % 3 + 1;
            return new PingBadgeInfo(".".repeat(dots), theme.textSecondary());
        }
        if (state == ServerData.State.UNREACHABLE) {
            return new PingBadgeInfo("OFFLINE", UiDraw.COLOR_CRIMSON);
        }
        long ms = Math.max(0L, data.ping);
        int col = ms < 60L ? UiDraw.COLOR_EMERALD : (ms <= 140L ? UiDraw.COLOR_AMBER : UiDraw.COLOR_CRIMSON);
        return new PingBadgeInfo(ms + "ms", col);
    }

    private static String formatPlayerCount(ServerData data) {
        if (data == null) {
            return "";
        }
        ServerData.State state = data.state();
        if (state != ServerData.State.SUCCESSFUL && state != ServerData.State.INCOMPATIBLE) {
            return "";
        }
        if (data.players != null) {
            return String.format(Locale.US, "%,d / %,d", data.players.online(), data.players.max());
        }
        if (data.status != null) {
            String raw = cleanFormatting(data.status.getString());
            if (!raw.isEmpty() && raw.contains("/")) {
                return raw;
            }
        }
        return "";
    }

    private static String resolveMotdPreview(ServerData data, FeaturedServer feat, float elapsed) {
        ServerData.State state = data.state();
        if (state == ServerData.State.PINGING || state == ServerData.State.INITIAL) {
            if (feat != null) {
                return feat.description();
            }
            return "Pinging server" + ".".repeat(((int) (elapsed * 3.0f)) % 3 + 1);
        }
        String liveMotd = data.motd != null ? cleanFormatting(data.motd.getString()) : "";
        if (!liveMotd.isEmpty() && state != ServerData.State.UNREACHABLE) {
            return liveMotd;
        }
        if (feat != null) {
            return feat.description();
        }
        if (!liveMotd.isEmpty()) {
            return liveMotd;
        }
        return state == ServerData.State.UNREACHABLE ? "Can't connect to server" : "Ready to connect";
    }

    private static String cleanFormatting(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String stripped = LEGACY_FORMATTING.matcher(text).replaceAll("");
        String singleLine = stripped.replace("\r\n", "  ·  ").replace('\n', ' ').replace('\r', ' ');
        return MULTI_WHITESPACE.matcher(singleLine).replaceAll(" ").trim();
    }

    private static String computeMonogram(String name, String ip) {
        String source = (name != null && !name.isBlank()) ? name.trim() : (ip != null ? ip.trim() : "SV");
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
        return sb.isEmpty() ? "SV" : sb.toString();
    }

    private static String formatRelativeAge(long timestampMs) {
        long diffSec = Math.max(0L, (System.currentTimeMillis() - timestampMs) / 1000L);
        if (diffSec < 60L) {
            return "just now";
        }
        if (diffSec < 3600L) {
            return (diffSec / 60L) + "m ago";
        }
        if (diffSec < 86400L) {
            return (diffSec / 3600L) + "h ago";
        }
        return (diffSec / 86400L) + "d ago";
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
