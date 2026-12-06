package dev.cpuc.ui.screen;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.mojang.blaze3d.shaders.ShaderType;
import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.asset.AssetOverrideManager;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.lang.reflect.Field;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.util.Mth;

/**
 * Unified "Prismatic Precision" renderer for CPUC's startup reload overlay, world loading,
 * server connecting, working progress, and generic message screens in Minecraft 26.2.
 * <p>
 * During initial startup before {@link ShaderManager} finishes compiling {@code cpuc:core/*}
 * shaders and before TTF fonts finish loading, this renderer automatically uses a zero-shader,
 * zero-font obsidian {@code #070B14} geometric fallback driven purely by {@link GuiGraphicsExtractor#fill}
 * so frame 0 can never crash or show missing glyphs. Once shaders and fonts are live, it renders
 * the full animated {@code prism_card} crystal-caustic backdrop, frosted optical-glass card,
 * Space Grotesk / Inter / JetBrains Mono typography, and glowing theme-gradient progress bar.
 */
public final class CpucLoadingRenderer {

    /**
     * Deep obsidian clear color used on initial startup instead of vanilla Mojang red.
     */
    public static final int STARTUP_CLEAR_COLOR = 0xFF070B14;

    private static final int FALLBACK_ACCENT_PRIMARY = 0xFF38BDF8;
    private static final int FALLBACK_ACCENT_SECONDARY = 0xFF8B5CF6;

    private static final Identifier SHADER_PRISM_CARD = Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, "core/prism_card");
    private static final Identifier SHADER_SDF_RECT = Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, "core/sdf_rect");
    private static final Identifier SHADER_GLASS_PANEL = Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, "core/glass_panel");

    private static final long START_NANOS = System.nanoTime();

    // Cached reflective field accessors for MC 26.2 unobfuscated screen state
    private static final Field F_LEVEL_LOAD_TRACKER = findField(LevelLoadingScreen.class, "loadTracker");
    private static final Field F_LEVEL_REASON = findField(LevelLoadingScreen.class, "reason");
    private static final Field F_LEVEL_SMOOTHED_PROGRESS = findField(LevelLoadingScreen.class, "smoothedProgress");
    private static final Field F_TRACKER_SERVER_STAGE = findField(LevelLoadTracker.class, "serverStage");

    private static final Field F_CONNECT_STATUS = findField(ConnectScreen.class, "status");
    private static final Field F_CONNECT_ABORTED = findField(ConnectScreen.class, "aborted");

    private static final Field F_PROGRESS_HEADER = findField(ProgressScreen.class, "header");
    private static final Field F_PROGRESS_STAGE = findField(ProgressScreen.class, "stage");
    private static final Field F_PROGRESS_VALUE = findField(ProgressScreen.class, "progress");
    private static final Field F_PROGRESS_STOP = findField(ProgressScreen.class, "stop");
    private static final Field F_PROGRESS_CLEAR_AFTER_STOP = findField(ProgressScreen.class, "clearScreenAfterStop");

    private CpucLoadingRenderer() {
    }

    private record StatusSpec(
            String kicker,
            String headline,
            String stage,
            float progress, // [0, 1] for determinate, < 0 for indeterminate animated sweep
            float bgAlpha,
            float contentAlpha,
            float barAlpha,
            boolean showCancelSlot,
            int accentOverride // 0 = use theme primary
    ) {
    }

    // -------------------------------------------------------------------------
    // Public Entry Points
    // -------------------------------------------------------------------------

    /**
     * Renders the startup / resource-reload {@code LoadingOverlay} with automatic safety gating.
     */
    public static void renderLoadingOverlay(
            GuiGraphicsExtractor gui,
            Minecraft mc,
            ReloadInstance reload,
            float progress,
            float bgAlpha,
            float contentAlpha,
            float barAlpha,
            boolean isFadeIn,
            int mouseX,
            int mouseY
    ) {
        int width = gui.guiWidth();
        int height = gui.guiHeight();
        float clampedProgress = Mth.clamp(progress, 0.0f, 1.0f);

        boolean reloadDone = reload != null && reload.isDone();
        if (areCustomResourcesReady(mc, reloadDone, isFadeIn)) {
            try {
                String kicker = isFadeIn ? "CPUC // RELOADING ASSETS" : "CPUC // INITIALIZING";
                String headline = reloadDone ? "Ready" : (isFadeIn ? "Reloading Resources" : "Loading Resources");
                String stage = reloadDone
                        ? "Prismatic engine synchronized"
                        : (isFadeIn ? "Refreshing shaders, textures & fonts..." : "Compiling shaders, atlases & fonts...");
                StatusSpec spec = new StatusSpec(
                        kicker,
                        headline,
                        stage,
                        clampedProgress,
                        Mth.clamp(bgAlpha, 0.0f, 1.0f),
                        Mth.clamp(contentAlpha, 0.0f, 1.0f),
                        Mth.clamp(barAlpha, 0.0f, 1.0f),
                        false,
                        0
                );
                renderPrismaticScreen(gui, width, height, mouseX, mouseY, spec, null);
                return;
            } catch (Throwable ignored) {
                // Fall through to zero-shader obsidian fallback so startup can never crash
            }
        }

        renderSafeStartupFallback(gui, width, height, clampedProgress, bgAlpha, contentAlpha, barAlpha);
    }

    /**
     * Renders MC 26.2 {@link LevelLoadingScreen} (world load / dimension portal transition).
     */
    public static void renderLevelLoadingScreen(
            GuiGraphicsExtractor gui,
            LevelLoadingScreen screen,
            int mouseX,
            int mouseY,
            float delta
    ) {
        LevelLoadTracker tracker = readField(F_LEVEL_LOAD_TRACKER, screen, LevelLoadTracker.class);
        LevelLoadingScreen.Reason reason = readField(F_LEVEL_REASON, screen, LevelLoadingScreen.Reason.class);
        float smoothed = readFloatField(F_LEVEL_SMOOTHED_PROGRESS, screen, 0.0f);

        String kicker = "CPUC // LOADING WORLD";
        String headline = "Loading World";
        int accentOverride = 0;

        if (reason == LevelLoadingScreen.Reason.NETHER_PORTAL) {
            kicker = "CPUC // ENTERING NETHER";
            headline = "Entering The Nether";
            accentOverride = 0xFFFF6B4A;
        } else if (reason == LevelLoadingScreen.Reason.END_PORTAL) {
            kicker = "CPUC // ENTERING THE END";
            headline = "Entering The End";
            accentOverride = 0xFFA855F7;
        }

        boolean hasProgress = tracker != null && tracker.hasProgress();
        float progress = hasProgress ? Mth.clamp(smoothed, 0.0f, 1.0f) : -1.0f;
        String stage = resolveLevelStage(tracker, reason, hasProgress);

        StatusSpec spec = new StatusSpec(kicker, headline, stage, progress, 1.0f, 1.0f, 1.0f, false, accentOverride);
        renderScreenSafe(gui, screen.width, screen.height, mouseX, mouseY, spec, null);
    }

    /**
     * Renders MC 26.2 {@link ConnectScreen} while preserving the real Cancel button hitbox & keyboard focus.
     */
    public static void renderConnectScreen(
            GuiGraphicsExtractor gui,
            ConnectScreen screen,
            int mouseX,
            int mouseY,
            float delta
    ) {
        Component statusComp = readField(F_CONNECT_STATUS, screen, Component.class);
        boolean aborted = readBooleanField(F_CONNECT_ABORTED, screen, false);

        String statusText = statusComp != null ? statusComp.getString().trim() : "";
        String headline = !statusText.isEmpty() ? statusText : "Connecting to Server";
        String stage = aborted ? "Aborting connection..." : "Establishing encrypted network session...";

        AbstractWidget cancelButton = findFirstWidget(screen);
        StatusSpec spec = new StatusSpec(
                "CPUC // CONNECTING",
                headline,
                stage,
                -1.0f,
                1.0f,
                1.0f,
                1.0f,
                cancelButton != null,
                0
        );
        renderScreenSafe(gui, screen.width, screen.height, mouseX, mouseY, spec, cancelButton);
    }

    /**
     * Renders MC 26.2 {@link ProgressScreen} while preserving its exact {@code stop} / {@code clearScreenAfterStop}
     * lifecycle semantics.
     */
    public static void renderProgressScreen(
            GuiGraphicsExtractor gui,
            ProgressScreen screen,
            int mouseX,
            int mouseY,
            float delta
    ) {
        boolean stopped = readBooleanField(F_PROGRESS_STOP, screen, false);
        if (stopped) {
            boolean clearAfterStop = readBooleanField(F_PROGRESS_CLEAR_AFTER_STOP, screen, false);
            if (clearAfterStop) {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.gui != null) {
                    mc.gui.setScreen(null);
                }
            }
            return;
        }

        Component headerComp = readField(F_PROGRESS_HEADER, screen, Component.class);
        Component stageComp = readField(F_PROGRESS_STAGE, screen, Component.class);
        int rawProgress = readIntField(F_PROGRESS_VALUE, screen, 0);

        String headerText = headerComp != null ? headerComp.getString().trim() : "";
        String stageText = stageComp != null ? stageComp.getString().trim() : "";

        String headline = !headerText.isEmpty() ? headerText : "Working";
        String stage = !stageText.isEmpty() ? stageText : "Processing world state...";
        float progress = rawProgress > 0 ? Mth.clamp(rawProgress / 100.0f, 0.0f, 1.0f) : -1.0f;

        StatusSpec spec = new StatusSpec(
                "CPUC // WORKING",
                headline,
                stage,
                progress,
                1.0f,
                1.0f,
                1.0f,
                false,
                0
        );
        renderScreenSafe(gui, screen.width, screen.height, mouseX, mouseY, spec, null);
    }

    /**
     * Renders MC 26.2 {@link GenericMessageScreen} (e.g. Saving World / Joining World / Disconnecting).
     */
    public static void renderGenericMessageScreen(
            GuiGraphicsExtractor gui,
            GenericMessageScreen screen,
            int mouseX,
            int mouseY,
            float delta
    ) {
        Component title = screen.getTitle();
        String titleText = title != null ? title.getString().trim() : "";
        String headline = !titleText.isEmpty() ? titleText : "Please Wait";
        String lower = headline.toLowerCase(Locale.ROOT);

        String kicker = "CPUC // WORKING";
        String stage = "Synchronizing client state...";
        if (lower.contains("saving")) {
            kicker = "CPUC // SAVING WORLD";
            stage = "Flushing chunks & player data...";
        } else if (lower.contains("reading") || lower.contains("loading")) {
            kicker = "CPUC // LOADING WORLD";
            stage = "Preparing world metadata...";
        } else if (lower.contains("disconnect") || lower.contains("shutting")) {
            kicker = "CPUC // DISCONNECTING";
            stage = "Closing active session...";
        } else if (lower.contains("reconfigur")) {
            kicker = "CPUC // RECONFIGURING";
            stage = "Applying server configuration...";
        }

        StatusSpec spec = new StatusSpec(kicker, headline, stage, -1.0f, 1.0f, 1.0f, 1.0f, false, 0);
        renderScreenSafe(gui, screen.width, screen.height, mouseX, mouseY, spec, null);
    }

    // -------------------------------------------------------------------------
    // Resource Readiness Check
    // -------------------------------------------------------------------------

    /**
     * Verifies that CPUC's client instance, theme manager, TTF font engine, and compiled GLSL
     * core shaders ({@code prism_card}, {@code sdf_rect}, {@code glass_panel}) are all live.
     */
    public static boolean areCustomResourcesReady(Minecraft mc, boolean reloadDone, boolean isFadeIn) {
        try {
            if (!reloadDone && !isFadeIn) {
                return false;
            }
            CpucClient client = CpucClient.getInstance();
            if (client == null || client.themeManager() == null) {
                return false;
            }
            if (mc == null || mc.font == null) {
                return false;
            }
            ShaderManager shaderManager = mc.getShaderManager();
            if (shaderManager == null) {
                return false;
            }
            return shaderManager.getShader(SHADER_PRISM_CARD, ShaderType.FRAGMENT) != null
                    && shaderManager.getShader(SHADER_SDF_RECT, ShaderType.FRAGMENT) != null
                    && shaderManager.getShader(SHADER_GLASS_PANEL, ShaderType.FRAGMENT) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Tier B: Full Prismatic Precision Optical-Glass Renderer
    // -------------------------------------------------------------------------

    private static void renderScreenSafe(
            GuiGraphicsExtractor gui,
            int width,
            int height,
            int mouseX,
            int mouseY,
            StatusSpec spec,
            AbstractWidget cancelButton
    ) {
        Minecraft mc = Minecraft.getInstance();
        if (areCustomResourcesReady(mc, true, true)) {
            try {
                renderPrismaticScreen(gui, width, height, mouseX, mouseY, spec, cancelButton);
                return;
            } catch (Throwable ignored) {
                // Fall back cleanly if shader pipeline or font state is transiently unavailable
            }
        }
        renderSafeStartupFallback(gui, width, height, Math.max(0.0f, spec.progress()), spec.bgAlpha(), spec.contentAlpha(), spec.barAlpha());
        if (cancelButton != null) {
            cancelButton.extractRenderState(gui, mouseX, mouseY, 0.0f);
        }
    }

    private static void renderPrismaticScreen(
            GuiGraphicsExtractor gui,
            int width,
            int height,
            int mouseX,
            int mouseY,
            StatusSpec spec,
            AbstractWidget cancelButton
    ) {
        UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
        Theme theme = frame.theme();
        GlassStyle baseStyle = frame.style();
        float elapsed = frame.elapsed();

        float bgAlpha = Mth.clamp(spec.bgAlpha(), 0.0f, 1.0f);
        float contentAlpha = Mth.clamp(spec.contentAlpha(), 0.0f, 1.0f);
        float barAlpha = Mth.clamp(spec.barAlpha(), 0.0f, 1.0f) * contentAlpha;

        int accentPrimary = spec.accentOverride() != 0 ? spec.accentOverride() : theme.accentPrimary();
        int accentSecondary = theme.accentSecondary();

        // 1. Full-screen animated crystal-caustic backdrop (or custom title_bg.png override)
        if (bgAlpha > 0.005f) {
            renderBackdrop(gui, width, height, mouseX, mouseY, elapsed, bgAlpha, theme, baseStyle, accentPrimary);
        }

        if (contentAlpha <= 0.005f) {
            return;
        }

        // 2. Centered responsive frosted optical-glass status card (340x142 base, 340x178 with Cancel button)
        float cardW = Math.min(340.0f, Math.max(244.0f, width - 32.0f));
        float baseH = spec.showCancelSlot() ? 178.0f : 142.0f;
        float cardH = Math.min(baseH, Math.max(122.0f, height - 36.0f));
        float cardX = (width - cardW) * 0.5f;
        float cardY = (height - cardH) * 0.5f;

        CornerRadii cardRadii = CornerRadii.uniform(Math.max(11.0f, theme.cornerRadius() + 3.0f));
        GlassStyle fadedStyle = new GlassStyle(
                accentPrimary,
                accentSecondary,
                baseStyle.accentTertiary(),
                baseStyle.glassBaseColor(),
                baseStyle.glassOpacity() * contentAlpha,
                baseStyle.blurStrength() * contentAlpha,
                baseStyle.grainIntensity() * contentAlpha,
                baseStyle.cornerRadius(),
                baseStyle.borderOpacity() * contentAlpha,
                baseStyle.shadowOpacity() * contentAlpha,
                baseStyle.cardShaderIntensity() * contentAlpha
        );

        GlassRenderer.drawGlassPanel(gui, cardX, cardY, cardW, cardH, cardRadii, fadedStyle, 0.85f * contentAlpha, 0.24f * contentAlpha);
        GlassRenderer.drawRoundedRect(
                gui, cardX, cardY, cardW, cardH, cardRadii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.56f * contentAlpha),
                ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.18f, theme.borderOpacity()) * contentAlpha),
                1.05f
        );

        // Subtle cursor-tracked border spotlight on hover/proximity
        if (UiDraw.isInside(mouseX, mouseY, cardX - 28.0f, cardY - 28.0f, cardW + 56.0f, cardH + 56.0f)) {
            GlassRenderer.drawSpotlightBorder(
                    gui, cardX, cardY, cardW, cardH, cardRadii,
                    mouseX, mouseY, accentPrimary, 0.62f * contentAlpha
            );
        }

        // Luminous top specular gradient hairline
        GlassRenderer.drawRoundedGradient(
                gui, cardX + 22.0f, cardY + 1.0f, cardW - 44.0f, 1.8f, CornerRadii.pill(1.8f),
                ColorMath.withAlphaF(accentPrimary, 0.92f * contentAlpha),
                ColorMath.withAlphaF(accentSecondary, 0.78f * contentAlpha),
                false
        );

        // Subtle animated corner chamfer micro-diamond on top-right
        float pulse = 0.62f + 0.38f * (float) Math.sin(elapsed * 3.1f);
        GlassRenderer.drawDiamondAccent(
                gui, cardX + cardW - 18.0f, cardY + 18.0f, 5.2f,
                ColorMath.withAlphaF(accentPrimary, pulse * 0.88f * contentAlpha)
        );

        // 3. Header row: CPUC faceted monogram + tracked kicker + Space Grotesk headline + Inter stage
        float padX = 20.0f;
        float monoSize = 30.0f;
        float monoCx = cardX + padX + monoSize * 0.5f;
        float monoCy = cardY + 40.0f;

        if (contentAlpha > 0.15f) {
            GlassRenderer.drawCpucMonogram(gui, monoCx, monoCy, monoSize, fadedStyle);
        }

        float textX = cardX + padX + monoSize + 14.0f;
        float textMaxW = Math.max(80.0f, cardX + cardW - padX - textX - 10.0f);

        CpucFonts.drawKicker(
                gui, spec.kicker(), textX, cardY + 18.0f,
                ColorMath.withAlphaF(accentPrimary, contentAlpha), 0.68f
        );

        float titleScale = 1.22f;
        String headline = UiDraw.truncate(CpucFonts.Face.DISPLAY_BOLD, spec.headline(), textMaxW / titleScale);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.DISPLAY_BOLD, headline,
                textX, cardY + 30.0f, titleScale,
                ColorMath.withAlphaF(theme.textPrimary(), contentAlpha), false
        );

        if (spec.stage() != null && !spec.stage().isEmpty()) {
            String stage = UiDraw.truncate(CpucFonts.Face.UI, spec.stage(), textMaxW);
            CpucFonts.drawUi(
                    gui, stage,
                    Math.round(textX), Math.round(cardY + 49.0f),
                    ColorMath.withAlphaF(theme.textSecondary(), 0.92f * contentAlpha)
            );
        }

        // 4. Hairline divider
        float dividerY = cardY + 72.0f;
        GlassRenderer.drawRoundedRect(
                gui, cardX + padX, dividerY, cardW - padX * 2.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.11f * contentAlpha)
        );

        // 5. Progress telemetry row + silky glowing theme-gradient bar
        float barX = cardX + padX;
        float barW = cardW - padX * 2.0f;
        float telemetryY = dividerY + 11.0f;
        float barY = telemetryY + 16.0f;
        float barH = 7.0f;

        if (barAlpha > 0.01f) {
            boolean determinate = spec.progress() >= 0.0f;

            // Left status diamond + micro-label
            GlassRenderer.drawDiamondAccent(
                    gui, barX + 3.5f, telemetryY + 3.8f, 4.6f,
                    ColorMath.withAlphaF(accentPrimary, (determinate ? 0.92f : pulse) * barAlpha)
            );
            String leftLabel = determinate ? "PROGRESS" : "STATUS // SYNC";
            CpucFonts.drawKicker(
                    gui, leftLabel, barX + 11.0f, telemetryY + 1.0f,
                    ColorMath.withAlphaF(theme.textMuted(), barAlpha), 0.62f
            );

            // Right JetBrains Mono percentage / live readout
            String rightReadout;
            if (determinate) {
                int pct = Math.round(Mth.clamp(spec.progress(), 0.0f, 1.0f) * 100.0f);
                rightReadout = pct + "%";
            } else {
                int dots = ((int) Math.floor(elapsed * 2.4f)) % 4;
                rightReadout = "ACTIVE" + ".".repeat(dots);
            }
            float monoW = CpucFonts.width(CpucFonts.Face.MONO, rightReadout);
            CpucFonts.drawMono(
                    gui, rightReadout,
                    Math.round(barX + barW - monoW), Math.round(telemetryY - 1.0f),
                    ColorMath.withAlphaF(determinate ? theme.textPrimary() : accentPrimary, barAlpha)
            );

            // Progress bar track + glowing fill
            renderGlowingProgressBar(
                    gui, barX, barY, barW, barH,
                    spec.progress(), elapsed, barAlpha,
                    accentPrimary, accentSecondary
            );
        }

        // 6. Optional embedded glass Cancel button (ConnectScreen)
        if (spec.showCancelSlot() && cancelButton != null) {
            int btnW = Math.min(156, Math.round(barW));
            int btnH = 26;
            int btnX = Math.round(cardX + (cardW - btnW) * 0.5f);
            int btnY = Math.round(cardY + cardH - btnH - 18.0f);

            // Sync real vanilla Button bounds so click hit-testing & Tab/Enter navigation work natively
            cancelButton.setRectangle(btnW, btnH, btnX, btnY);
            boolean hovered = UiDraw.isInside(mouseX, mouseY, btnX, btnY, btnW, btnH);
            boolean focused = cancelButton.isFocused();
            if (hovered) {
                gui.requestCursor(CursorTypes.POINTING_HAND);
            }
            String label = cancelButton.getMessage() != null && !cancelButton.getMessage().getString().isBlank()
                    ? cancelButton.getMessage().getString()
                    : "Cancel";
            UiDraw.drawGlassButton(
                    gui, btnX, btnY, btnW, btnH,
                    label, IconId.CLOSE,
                    hovered || focused, false, true,
                    mouseX, mouseY, theme, fadedStyle, contentAlpha
            );
        }

        // 7. Subtle bottom-right CPUC version badge (matches CpucTitleScreen continuity)
        if (height >= 220 && width >= 340) {
            renderVersionPill(gui, width, height, contentAlpha, theme, fadedStyle, accentPrimary);
        }
    }

    private static void renderBackdrop(
            GuiGraphicsExtractor gui,
            int width,
            int height,
            int mouseX,
            int mouseY,
            float elapsed,
            float bgAlpha,
            Theme theme,
            GlassStyle style,
            int accentPrimary
    ) {
        int deepBg = ColorMath.withAlphaF(ColorMath.lerpArgb(0xFF050810, theme.glassBaseColor(), 0.55f), bgAlpha);
        gui.fill(0, 0, width, height, deepBg);

        Optional<AssetOverrideManager.LoadedAsset> bgOverride = AssetOverrideManager.getInstance().getTitleBackground();
        if (bgOverride.isPresent()) {
            AssetOverrideManager.LoadedAsset asset = bgOverride.get();
            float srcAspect = (float) asset.width() / Math.max(1, asset.height());
            float dstAspect = (float) width / Math.max(1, height);
            int drawW;
            int drawH;
            if (dstAspect > srcAspect) {
                drawW = width;
                drawH = Math.round(width / srcAspect);
            } else {
                drawH = height;
                drawW = Math.round(height * srcAspect);
            }
            int drawX = (width - drawW) / 2;
            int drawY = (height - drawH) / 2;
            int tint = ColorMath.withAlphaF(0xFFFFFFFF, bgAlpha);
            gui.blit(
                    RenderPipelines.GUI_TEXTURED, asset.textureId(),
                    drawX, drawY, 0.0f, 0.0f,
                    drawW, drawH, asset.width(), asset.height(), asset.width(), asset.height(), tint
            );
            GlassRenderer.drawRoundedGradient(
                    gui, 0.0f, 0.0f, width, height, CornerRadii.ZERO,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.46f * bgAlpha),
                    ColorMath.withAlphaF(0xFF04060C, 0.34f * bgAlpha),
                    false
            );
            return;
        }

        GlassStyle backdropStyle = new GlassStyle(
                accentPrimary,
                style.accentSecondary(),
                style.accentTertiary(),
                style.glassBaseColor(),
                style.glassOpacity(),
                style.blurStrength(),
                style.grainIntensity(),
                0.0f,
                style.borderOpacity(),
                style.shadowOpacity(),
                Math.max(0.85f, style.cardShaderIntensity()) * bgAlpha
        );

        float relX = mouseX > 0 ? (float) mouseX / Math.max(1, width) : 0.5f + 0.08f * (float) Math.sin(elapsed * 0.45f);
        float relY = mouseY > 0 ? (float) mouseY / Math.max(1, height) : 0.5f + 0.06f * (float) Math.cos(elapsed * 0.35f);
        GlassRenderer.drawPrismCard(
                gui, 0.0f, 0.0f, width, height,
                CornerRadii.ZERO, backdropStyle, 0.37f,
                0.72f, 0.90f, relX, relY, elapsed * 0.65f
        );

        // Upper prismatic atmospheric tint + bottom obsidian vignette
        GlassRenderer.drawRoundedGradient(
                gui, 0.0f, 0.0f, width, height * 0.42f, CornerRadii.ZERO,
                ColorMath.withAlphaF(accentPrimary, 0.12f * bgAlpha),
                0x00000000,
                true
        );
        GlassRenderer.drawRoundedGradient(
                gui, 0.0f, height * 0.55f, width, height * 0.45f, CornerRadii.ZERO,
                0x00000000,
                ColorMath.withAlphaF(0xFF03050B, 0.64f * bgAlpha),
                true
        );
    }

    private static void renderGlowingProgressBar(
            GuiGraphicsExtractor gui,
            float x,
            float y,
            float w,
            float h,
            float progress,
            float elapsed,
            float alpha,
            int accentPrimary,
            int accentSecondary
    ) {
        CornerRadii pill = CornerRadii.pill(h);
        // Recessed obsidian pill track
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, pill,
                ColorMath.withAlphaF(0xFF101727, 0.92f * alpha),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.14f * alpha),
                0.8f
        );

        if (progress >= 0.0f) {
            float t = Mth.clamp(progress, 0.0f, 1.0f);
            float fillW = w * t;
            if (fillW > 1.0f) {
                float effW = Math.min(w, Math.max(h, fillW));
                // Soft luminous bloom halo behind active bar
                GlassRenderer.drawRoundedGradient(
                        gui, x - 1.5f, y - 2.0f, Math.min(w + 3.0f, effW + 3.0f), h + 4.0f,
                        CornerRadii.pill(h + 4.0f),
                        ColorMath.withAlphaF(accentPrimary, 0.24f * alpha),
                        ColorMath.withAlphaF(accentSecondary, 0.22f * alpha),
                        false
                );
                // Primary theme-gradient progress bar fill
                GlassRenderer.drawRoundedGradient(
                        gui, x, y, effW, h, pill,
                        ColorMath.withAlphaF(accentPrimary, alpha),
                        ColorMath.withAlphaF(accentSecondary, alpha),
                        false
                );
                // Crisp upper specular highlight ribbon
                if (effW > 6.0f) {
                    float sheenH = Math.max(1.2f, h * 0.26f);
                    GlassRenderer.drawRoundedRect(
                            gui, x + 2.0f, y + 1.0f, effW - 4.0f, sheenH,
                            sheenH * 0.5f,
                            ColorMath.withAlphaF(0xFFFFFFFF, 0.30f * alpha)
                    );
                }
                // Luminous leading-edge diamond glint
                if (t > 0.02f && t < 0.995f) {
                    float tipX = x + effW - h * 0.5f;
                    float tipY = y + h * 0.5f;
                    GlassRenderer.drawDiamondAccent(gui, tipX, tipY, h * 0.95f, ColorMath.withAlphaF(0xFFFFFFFF, 0.85f * alpha));
                }
            }
        } else {
            // Silky sinusoidal indeterminate prismatic sweep
            float segW = Math.max(32.0f, w * 0.36f);
            float cycle = 0.5f - 0.5f * (float) Math.cos(elapsed * 2.55f);
            float segX = x + (w - segW) * cycle;
            CornerRadii segPill = CornerRadii.pill(h);

            // Soft bloom halo
            GlassRenderer.drawRoundedGradient(
                    gui, segX - 2.0f, y - 2.0f, segW + 4.0f, h + 4.0f,
                    CornerRadii.pill(h + 4.0f),
                    ColorMath.withAlphaF(accentPrimary, 0.22f * alpha),
                    ColorMath.withAlphaF(accentSecondary, 0.22f * alpha),
                    false
            );
            // Core luminous bar
            GlassRenderer.drawRoundedGradient(
                    gui, segX, y, segW, h, segPill,
                    ColorMath.withAlphaF(accentPrimary, 0.95f * alpha),
                    ColorMath.withAlphaF(accentSecondary, 0.95f * alpha),
                    false
            );
            // Center alabaster specular core
            float coreW = segW * 0.42f;
            float coreH = Math.max(1.2f, h * 0.28f);
            GlassRenderer.drawRoundedRect(
                    gui, segX + (segW - coreW) * 0.5f, y + 1.0f, coreW, coreH,
                    coreH * 0.5f,
                    ColorMath.withAlphaF(0xFFFFFFFF, 0.38f * alpha)
            );
        }
    }

    private static void renderVersionPill(
            GuiGraphicsExtractor gui,
            int width,
            int height,
            float alpha,
            Theme theme,
            GlassStyle style,
            int accentPrimary
    ) {
        String text = "CPUC v1.0.0 // MC 26.2";
        float scale = 0.92f;
        float tw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, text, scale);
        float w = tw + 24.0f;
        float h = 20.0f;
        float x = width - w - 14.0f;
        float y = height - h - 14.0f;
        CornerRadii pill = CornerRadii.pill(h);

        GlassRenderer.drawGlassPanel(gui, x, y, w, h, pill, style, 0.40f * alpha, 0.10f * alpha);
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, pill,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.54f * alpha),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.15f * alpha),
                0.85f
        );
        GlassRenderer.drawDiamondAccent(gui, x + 10.0f, y + h * 0.5f, 4.8f, ColorMath.withAlphaF(accentPrimary, alpha));
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.MONO, text,
                x + 17.5f, y + (h - CpucFonts.lineHeight() * scale) * 0.5f + 0.5f,
                scale, ColorMath.withAlphaF(theme.textSecondary(), alpha)
        );
    }

    // -------------------------------------------------------------------------
    // Tier A: Ultra-Safe Zero-Shader / Zero-Font Obsidian Fallback
    // -------------------------------------------------------------------------

    /**
     * Pure {@code gui.fill} / {@code gui.fillGradient} startup screen rendered safely on frame 0
     * before shaders or TTF fonts have loaded. Matches the {@code 340x142} card geometry of
     * {@link #renderPrismaticScreen} so transition into full shaders is seamless.
     */
    public static void renderSafeStartupFallback(
            GuiGraphicsExtractor gui,
            int width,
            int height,
            float progress,
            float bgAlpha,
            float contentAlpha,
            float barAlpha
    ) {
        float bgA = Mth.clamp(bgAlpha, 0.0f, 1.0f);
        float cA = Mth.clamp(contentAlpha, 0.0f, 1.0f);
        float bA = Mth.clamp(barAlpha, 0.0f, 1.0f) * cA;
        float tSec = (System.nanoTime() - START_NANOS) / 1_000_000_000.0f;

        int accent1 = FALLBACK_ACCENT_PRIMARY;
        int accent2 = FALLBACK_ACCENT_SECONDARY;
        try {
            CpucClient client = CpucClient.getInstance();
            if (client != null && client.themeManager() != null) {
                Theme theme = client.themeManager().getRenderedTheme();
                accent1 = theme.accentPrimary();
                accent2 = theme.accentSecondary();
            }
        } catch (Throwable ignored) {
            // Keep default prismatic cyan -> violet accents
        }

        // Deep obsidian vertical gradient backdrop (#070B14)
        if (bgA > 0.005f) {
            int topCol = withAlpha(0xFF060A13, bgA);
            int botCol = withAlpha(0xFF0C1222, bgA);
            gui.fillGradient(0, 0, width, height, topCol, botCol);
            // Subtle upper cyan atmospheric mist band
            gui.fillGradient(0, 0, width, Math.max(1, height / 3), withAlpha(accent1, 0.09f * bgA), 0x00000000);
        }

        if (cA <= 0.005f) {
            return;
        }

        // Centered 340x142 obsidian glass-style card
        int cardW = Math.min(340, Math.max(240, width - 32));
        int cardH = Math.min(142, Math.max(118, height - 36));
        int cardX = (width - cardW) / 2;
        int cardY = (height - cardH) / 2;

        // Soft 2-ring shadow
        gui.fill(cardX - 4, cardY - 2, cardX + cardW + 4, cardY + cardH + 6, withAlpha(0xFF02040A, 0.42f * cA));
        gui.fill(cardX - 2, cardY - 1, cardX + cardW + 2, cardY + cardH + 3, withAlpha(0xFF02040A, 0.56f * cA));

        // Card fill
        gui.fillGradient(cardX, cardY, cardX + cardW, cardY + cardH,
                withAlpha(0xFF10182B, 0.92f * cA), withAlpha(0xFF0B1120, 0.95f * cA));

        // 1px crisp hairline border
        int border = withAlpha(0xFFFFFFFF, 0.16f * cA);
        gui.fill(cardX, cardY, cardX + cardW, cardY + 1, border);
        gui.fill(cardX, cardY + cardH - 1, cardX + cardW, cardY + cardH, border);
        gui.fill(cardX, cardY, cardX + 1, cardY + cardH, border);
        gui.fill(cardX + cardW - 1, cardY, cardX + cardW, cardY + cardH, border);

        // Top prismatic cyan -> violet accent bar
        drawHorizontalGradientFill(gui, cardX + 20, cardY + 1, cardW - 40, 2,
                withAlpha(accent1, 0.95f * cA), withAlpha(accent2, 0.85f * cA));

        // Centered geometric faceted CPUC diamond crystal logo
        int logoCx = cardX + cardW / 2;
        int logoCy = cardY + 46;
        drawPixelDiamond(gui, logoCx, logoCy, 24, withAlpha(accent1, 0.16f * cA));
        drawPixelDiamond(gui, logoCx, logoCy, 19, withAlpha(accent1, 0.95f * cA));
        drawPixelDiamond(gui, logoCx + 2, logoCy + 1, 14, withAlpha(accent2, 0.88f * cA));
        drawPixelDiamond(gui, logoCx, logoCy, 9, withAlpha(0xFF0A0F1D, 0.96f * cA));
        drawPixelDiamond(gui, logoCx, logoCy, 4, withAlpha(0xFFF8FAFC, cA));
        gui.fill(logoCx - 4, logoCy - 4, logoCx - 2, logoCy - 2, withAlpha(0xFFFFFFFF, 0.85f * cA));

        // Subtle animated micro-diamond pulse indicators flanking the logo
        float pulse = 0.45f + 0.55f * (float) Math.sin(tSec * 3.5f);
        drawPixelDiamond(gui, logoCx - 44, logoCy, 3, withAlpha(accent1, pulse * 0.72f * cA));
        drawPixelDiamond(gui, logoCx + 44, logoCy, 3, withAlpha(accent2, (1.15f - pulse * 0.65f) * 0.72f * cA));

        // Hairline divider
        int divY = cardY + 78;
        gui.fill(cardX + 20, divY, cardX + cardW - 20, divY + 1, withAlpha(0xFFFFFFFF, 0.10f * cA));

        // Sleek cyan -> violet gradient progress bar
        if (bA > 0.01f) {
            int barX = cardX + 22;
            int barW = cardW - 44;
            int barH = 7;
            int barY = cardY + 98;

            // Track background & 1px border
            gui.fill(barX - 1, barY - 1, barX + barW + 1, barY + barH + 1, withAlpha(0xFFFFFFFF, 0.14f * bA));
            gui.fill(barX, barY, barX + barW, barY + barH, withAlpha(0xFF0D1424, 0.95f * bA));

            float clamped = Mth.clamp(progress, 0.0f, 1.0f);
            int fillW = Math.round(barW * clamped);
            if (fillW > 0) {
                // Soft glow band above/below active bar
                drawHorizontalGradientFill(gui, barX, barY - 2, fillW, barH + 4,
                        withAlpha(accent1, 0.18f * bA), withAlpha(accent2, 0.18f * bA));
                // Crisp gradient progress bar
                drawHorizontalGradientFill(gui, barX, barY, fillW, barH,
                        withAlpha(accent1, bA), withAlpha(accent2, bA));
                // Top specular sheen
                gui.fill(barX, barY + 1, barX + fillW, barY + 2, withAlpha(0xFFFFFFFF, 0.30f * bA));
                // Luminous leading edge tip
                if (fillW < barW && fillW >= 2) {
                    gui.fill(barX + fillW - 2, barY, barX + fillW, barY + barH, withAlpha(0xFFF8FAFC, 0.90f * bA));
                }
            } else {
                // Frame-0 minimal animated shimmer before progress advances
                int segW = Math.max(28, barW / 3);
                float cycle = 0.5f - 0.5f * (float) Math.cos(tSec * 2.6f);
                int segX = barX + Math.round((barW - segW) * cycle);
                drawHorizontalGradientFill(gui, segX, barY, segW, barH,
                        withAlpha(accent1, 0.85f * bA), withAlpha(accent2, 0.85f * bA));
            }

            // Three pulsing micro-dots centered below bar
            int dotY = barY + 17;
            for (int i = 0; i < 3; i++) {
                float phase = 0.35f + 0.65f * Math.max(0.0f, (float) Math.sin(tSec * 4.0f - i * 0.9f));
                int dx = logoCx + (i - 1) * 10;
                int col = i == 1 ? accent1 : accent2;
                gui.fill(dx - 1, dotY - 1, dx + 2, dotY + 2, withAlpha(col, phase * bA));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Geometric Fill Helpers (Zero-Shader Safe)
    // -------------------------------------------------------------------------

    private static void drawPixelDiamond(GuiGraphicsExtractor gui, int cx, int cy, int radius, int argb) {
        if (radius <= 0 || ((argb >>> 24) & 0xFF) == 0) {
            return;
        }
        for (int dy = -radius; dy <= radius; dy++) {
            int span = radius - Math.abs(dy);
            gui.fill(cx - span, cy + dy, cx + span + 1, cy + dy + 1, argb);
        }
    }

    private static void drawHorizontalGradientFill(
            GuiGraphicsExtractor gui,
            int x,
            int y,
            int w,
            int h,
            int colorLeft,
            int colorRight
    ) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int steps = Math.min(w, 32);
        for (int i = 0; i < steps; i++) {
            int sx0 = x + (i * w) / steps;
            int sx1 = x + ((i + 1) * w) / steps;
            if (sx1 <= sx0) {
                continue;
            }
            float t = steps <= 1 ? 0.0f : (float) i / (steps - 1);
            int col = lerpArgb(colorLeft, colorRight, t);
            gui.fill(sx0, y, sx1, y + h, col);
        }
    }

    private static int withAlpha(int argb, float alpha01) {
        int a = Math.max(0, Math.min(255, Math.round(Mth.clamp(alpha01, 0.0f, 1.0f) * 255.0f)));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    private static int lerpArgb(int c0, int c1, float t) {
        float f = Mth.clamp(t, 0.0f, 1.0f);
        int a = Math.round(((c0 >>> 24) & 0xFF) + (((c1 >>> 24) & 0xFF) - ((c0 >>> 24) & 0xFF)) * f);
        int r = Math.round(((c0 >>> 16) & 0xFF) + (((c1 >>> 16) & 0xFF) - ((c0 >>> 16) & 0xFF)) * f);
        int g = Math.round(((c0 >>> 8) & 0xFF) + (((c1 >>> 8) & 0xFF) - ((c0 >>> 8) & 0xFF)) * f);
        int b = Math.round((c0 & 0xFF) + ((c1 & 0xFF) - (c0 & 0xFF)) * f);
        return ((a & 0xFF) << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    // -------------------------------------------------------------------------
    // Screen State Inspection Helpers
    // -------------------------------------------------------------------------

    private static String resolveLevelStage(
            LevelLoadTracker tracker,
            LevelLoadingScreen.Reason reason,
            boolean hasProgress
    ) {
        if (tracker != null) {
            LevelLoadListener.Stage stage = readField(F_TRACKER_SERVER_STAGE, tracker, LevelLoadListener.Stage.class);
            if (stage != null) {
                return switch (stage) {
                    case START_SERVER -> "Starting integrated server...";
                    case PREPARE_GLOBAL_SPAWN -> "Preparing global spawn region...";
                    case LOAD_INITIAL_CHUNKS -> "Loading initial spawn chunks...";
                    case LOAD_PLAYER_CHUNKS -> "Compiling surrounding chunks...";
                };
            }
        }
        if (reason == LevelLoadingScreen.Reason.NETHER_PORTAL) {
            return "Synchronizing Nether dimension chunks...";
        }
        if (reason == LevelLoadingScreen.Reason.END_PORTAL) {
            return "Synchronizing End dimension chunks...";
        }
        return hasProgress ? "Generating terrain..." : "Downloading terrain data...";
    }

    private static AbstractWidget findFirstWidget(Screen screen) {
        if (screen == null) {
            return null;
        }
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget widget) {
                return widget;
            }
        }
        return null;
    }

    private static Field findField(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static <T> T readField(Field field, Object target, Class<T> type) {
        if (field == null || target == null) {
            return null;
        }
        try {
            Object v = field.get(target);
            return type.isInstance(v) ? type.cast(v) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static float readFloatField(Field field, Object target, float fallback) {
        if (field == null || target == null) {
            return fallback;
        }
        try {
            return field.getFloat(target);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int readIntField(Field field, Object target, int fallback) {
        if (field == null || target == null) {
            return fallback;
        }
        try {
            return field.getInt(target);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static boolean readBooleanField(Field field, Object target, boolean fallback) {
        if (field == null || target == null) {
            return fallback;
        }
        try {
            return field.getBoolean(target);
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
