package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.KeybindSetting;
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
import dev.cpuc.ui.component.UiDraw;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.ResolvableProfile;
import org.lwjgl.glfw.GLFW;

/**
 * Flagship Prismatic Precision Title Screen for CPUC.
 * Renders a full-screen animated {@code prism_card} crystal-caustic backdrop (or hot-swapped
 * {@code config/cpuc/assets/title_bg.png}), an asymmetric frosted-glass hero card,
 * bottom-left player avatar pill with pluggable M3 {@code accountSwitcherAction} hook,
 * live Theme Studio preview, and bottom-right version badge.
 */
public final class CpucTitleScreen extends Screen {
    private static Runnable accountSwitcherAction = null;

    private final ThemePickerOverlay themePicker = new ThemePickerOverlay();
    private final CpucTutorialOverlay tutorialOverlay = new CpucTutorialOverlay();
    private final SpringFloat introSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);
    private float introElapsed = 0.0f;

    // Feedback toast
    private String toastMessage = "";
    private float toastTimer = 0.0f;

    // Keyboard navigation focus (0:SP, 1:MP, 2:ClickGUI, 3:HUD, 4:Options, 5:Quit, 6:Theme, 7:Account)
    private static final int FOCUS_COUNT = 8;
    private int focusIndex = -1;
    private int lastMouseX = -1;
    private int lastMouseY = -1;

    // Cached interactive rects
    private float cardX, cardY, cardW, cardH;
    private float spX, spY, spW, spH;
    private float mpX, mpY, mpW, mpH;
    private float guiX, guiY, guiW, guiH;
    private float hudX, hudY, hudW, hudH;
    private float optX, optY, optW, optH;
    private float quitX, quitY, quitW, quitH;
    private float themePillX, themePillY, themePillW, themePillH;
    private float avatarX, avatarY, avatarW, avatarH;
    private float guidePillX, guidePillY, guidePillW, guidePillH;

    public CpucTitleScreen() {
        super(Component.literal("CPUC Title Screen"));
    }

    public CpucTutorialOverlay getTutorialOverlay() {
        return tutorialOverlay;
    }

    /**
     * Pluggable hook invoked when clicking the bottom-left Player Avatar pill (used by M3 Account Switcher).
     */
    public static void setAccountSwitcherAction(Runnable action) {
        accountSwitcherAction = action;
    }

    public static Runnable getAccountSwitcherAction() {
        return accountSwitcherAction;
    }

    @Override
    protected void init() {
        super.init();
        introSpring.snapTo(0.0f);
        introSpring.setTarget(1.0f);
        introElapsed = 0.0f;
        focusIndex = -1;
        lastMouseX = -1;
        lastMouseY = -1;
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.profileManager() != null
                && !client.profileManager().getState().isFirstBootTutorialDone()
                && !Boolean.getBoolean("cpuc.selftest")) {
            tutorialOverlay.open();
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        // Rendered directly in extractRenderState with animated prism_card or custom title_bg.png
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
        Theme theme = frame.theme();
        GlassStyle style = frame.style();
        float dt = frame.dt();
        float elapsed = frame.elapsed();

        float intro = ColorMath.clamp(introSpring.update(dt), 0.0f, 1.0f);
        introElapsed += dt;
        if (toastTimer > 0.0f) {
            toastTimer = Math.max(0.0f, toastTimer - dt);
        }
        if (lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            focusIndex = -1;
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        // 1. Full-screen animated crystal-caustic backdrop or hot-swapped title_bg.png
        renderTitleBackdrop(gui, mouseX, mouseY, elapsed, theme, style);

        // 2. Asymmetric left-of-center frosted-glass hero card
        computeLayout(intro);
        renderHeroCard(gui, mouseX, mouseY, intro, theme, style);

        // 3. Subtle right-side ambient telemetry chip on wider displays
        if (this.width >= 600 && !themePicker.isVisible()) {
            renderRightTelemetryChip(gui, intro, theme, style);
        }

        // 4. Bottom-left Player Avatar Pill
        renderPlayerAvatarPill(gui, mouseX, mouseY, intro, theme, style);

        // 5. Bottom-right Version Pill
        renderVersionPill(gui, intro, theme, style);

        // 6. Optional live Theme Studio floating overlay
        if (themePicker.isRendering()) {
            float anchorX = Math.min(this.width - 264.0f, cardX + cardW + 14.0f);
            themePicker.render(gui, this.width, this.height, anchorX, cardY, cardH, mouseX, mouseY, dt, theme, style);
        }

        // 7. Toast banner
        if (toastTimer > 0.0f) {
            float alpha = Math.min(1.0f, toastTimer / 0.35f);
            UiDraw.drawToast(gui, this.width, this.height, toastMessage, false, alpha, theme, style);
        }

        // 8. First-boot / replayable skippable Client Tutorial Overlay
        if (tutorialOverlay.isRendering()) {
            tutorialOverlay.render(gui, this.width, this.height, mouseX, mouseY, dt, theme, style);
        }
    }

    private void renderTitleBackdrop(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float elapsed,
            Theme theme, GlassStyle style
    ) {
        // Deep obsidian canvas base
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
            // Subtle atmospheric gradient scrim for crisp contrast
            GlassRenderer.drawRoundedGradient(
                    gui, 0.0f, 0.0f, this.width, this.height, CornerRadii.ZERO,
                    ColorMath.withAlphaF(theme.glassBaseColor(), 0.42f),
                    ColorMath.withAlphaF(0xFF04060C, 0.28f),
                    false
            );
            return;
        }

        // Procedural full-screen prism_card crystal-caustic backdrop
        GlassStyle backdropStyle = new GlassStyle(
                style.accentPrimary(),
                style.accentSecondary(),
                style.accentTertiary(),
                style.glassBaseColor(),
                style.glassOpacity(),
                style.blurStrength(),
                style.grainIntensity(),
                0.0f,
                style.borderOpacity(),
                style.shadowOpacity(),
                Math.max(0.85f, style.cardShaderIntensity())
        );

        float relX = (float) mouseX / Math.max(1, this.width);
        float relY = (float) mouseY / Math.max(1, this.height);
        GlassRenderer.drawPrismCard(
                gui, 0.0f, 0.0f, this.width, this.height,
                CornerRadii.ZERO, backdropStyle, 0.37f,
                0.72f, 0.90f, relX, relY, elapsed * 0.65f
        );

        // Delicate ambient radial vignette & prismatic upper highlight
        GlassRenderer.drawRoundedGradient(
                gui, 0.0f, 0.0f, this.width, this.height * 0.42f, CornerRadii.ZERO,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.12f),
                0x00000000,
                true
        );
        GlassRenderer.drawRoundedGradient(
                gui, 0.0f, this.height * 0.55f, this.width, this.height * 0.45f, CornerRadii.ZERO,
                0x00000000,
                ColorMath.withAlphaF(0xFF03050B, 0.62f),
                true
        );
    }

    private boolean isCompactHeight() {
        return this.height < 360;
    }

    private void computeLayout(float intro) {
        boolean compact = isCompactHeight();
        float bottomClearance = compact ? 46.0f : 56.0f;
        float maxCardH = Math.max(196.0f, this.height - bottomClearance - 14.0f);

        cardW = Math.min(312.0f, Math.max(240.0f, this.width * 0.36f));
        float pad = compact ? 14.0f : 20.0f;
        float innerW = cardW - pad * 2.0f;
        float btnGap = compact ? 4.5f : 8.0f;
        float halfW = (innerW - btnGap) * 0.5f;

        float headerBlockH = compact ? 78.0f : 114.0f;
        spH = compact ? 24.0f : 34.0f;
        mpH = compact ? 24.0f : 34.0f;
        guiH = compact ? 22.0f : 30.0f;
        hudH = guiH;
        optH = compact ? 22.0f : 28.0f;
        quitH = optH;

        float extraMidGap = compact ? 1.0f : 2.0f;
        float bottomPad = compact ? 12.0f : 18.0f;
        float naturalCardH = headerBlockH + spH + btnGap + mpH + btnGap + extraMidGap + guiH + btnGap + optH + bottomPad;
        cardH = compact ? Math.min(296.0f, Math.min(maxCardH, Math.max(200.0f, naturalCardH))) : Math.min(296.0f, maxCardH);

        float targetX = this.width >= 560 ? Math.max(28.0f, this.width * 0.085f) : (this.width - cardW) * 0.5f;
        cardX = targetX - (1.0f - intro) * 18.0f;
        cardY = Math.max(8.0f, (this.height - bottomClearance - cardH) * 0.5f);

        float curY = cardY + headerBlockH;

        spX = cardX + pad;
        spY = curY;
        spW = innerW;
        curY += spH + btnGap;

        mpX = cardX + pad;
        mpY = curY;
        mpW = innerW;
        curY += mpH + btnGap + extraMidGap;

        guiX = cardX + pad;
        guiY = curY;
        guiW = halfW;

        hudX = guiX + halfW + btnGap;
        hudY = curY;
        hudW = halfW;
        curY += guiH + btnGap;

        optX = cardX + pad;
        optY = curY;
        optW = halfW;

        quitX = optX + halfW + btnGap;
        quitY = curY;
        quitW = halfW;
    }

    private void renderHeroCard(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float intro,
            Theme theme, GlassStyle style
    ) {
        boolean compact = isCompactHeight();
        CornerRadii radii = CornerRadii.uniform(Math.max(10.0f, theme.cornerRadius() + (compact ? 2.0f : 4.0f)));
        GlassRenderer.drawGlassPanel(gui, cardX, cardY, cardW, cardH, radii, style, 0.85f, 0.22f * intro);
        GlassRenderer.drawRoundedRect(
                gui, cardX, cardY, cardW, cardH, radii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.50f * intro),
                ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.18f, theme.borderOpacity()) * intro),
                1.05f
        );

        // Luminous prismatic top specular accent bar
        GlassRenderer.drawRoundedGradient(
                gui, cardX + 20.0f, cardY + 1.0f, cardW - 40.0f, 1.8f, CornerRadii.pill(1.8f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.90f * intro),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.75f * intro),
                false
        );

        // Faceted crystal monogram + Space Grotesk Bold title + tracked subtitle
        float pad = compact ? 14.0f : 20.0f;
        float monoSize = compact ? 24.0f : 34.0f;
        float monoCx = cardX + pad + monoSize * 0.52f;
        float monoCy = cardY + (compact ? 26.0f : 42.0f);
        GlassRenderer.drawCpucMonogram(gui, monoCx, monoCy, monoSize, style);
        float textX = cardX + pad + (compact ? 32.0f : 44.0f);
        CpucFonts.drawScaled(
                gui, CpucFonts.Face.DISPLAY_BOLD, "CPUC",
                textX, cardY + (compact ? 12.0f : 23.0f), compact ? 1.72f : 2.15f,
                ColorMath.withAlphaF(theme.textPrimary(), intro), false
        );
        CpucFonts.drawKicker(
                gui, "CRYSTAL PVP UTILITY CLIENT",
                textX + 1.0f, cardY + (compact ? 31.5f : 47.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), intro), compact ? 0.62f : 0.72f
        );

        // Active Profile & Live Theme pills
        CpucClient client = CpucClient.getInstance();
        String activeProfile = client != null ? client.profileManager().getActiveProfileName() : "default";
        float pillY = cardY + (compact ? 49.0f : 76.0f);
        float pillH = compact ? 16.0f : 18.0f;
        float profW = UiDraw.drawPillBadge(
                gui, cardX + pad, pillY,
                "PROFILE // " + activeProfile.toUpperCase(Locale.ROOT),
                CpucFonts.Face.MONO,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.70f * intro),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.18f * intro),
                ColorMath.withAlphaF(theme.textSecondary(), intro),
                pillH
        );

        String themeLabel = theme.name().toUpperCase(Locale.ROOT);
        themePillW = Math.min(cardW - pad * 2.0f - profW - 6.0f, CpucFonts.width(CpucFonts.Face.MONO, themeLabel) + 24.0f);
        themePillH = pillH;
        themePillX = cardX + pad + profW + 6.0f;
        themePillY = pillY;
        boolean hoverTheme = !themePicker.isVisible() && UiDraw.isInside(mouseX, mouseY, themePillX, themePillY, themePillW, themePillH);
        boolean focusTheme = !themePicker.isVisible() && focusIndex == 6;
        GlassRenderer.drawRoundedRect(
                gui, themePillX, themePillY, themePillW, themePillH, CornerRadii.pill(themePillH),
                ColorMath.withAlphaF(theme.accentPrimary(), ((hoverTheme || focusTheme) ? 0.24f : 0.14f) * intro),
                ColorMath.withAlphaF(theme.accentPrimary(), ((hoverTheme || focusTheme) ? 0.90f : 0.55f) * intro),
                0.9f
        );
        if (focusTheme) {
            ClickGuiScreen.drawFocusRing(gui, themePillX, themePillY, themePillW, themePillH, CornerRadii.pill(themePillH), theme, intro);
        }
        GlassRenderer.drawDiamondAccent(gui, themePillX + 9.0f, themePillY + themePillH * 0.5f, 5.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), intro));
        String clippedTheme = UiDraw.truncate(CpucFonts.Face.MONO, themeLabel, Math.max(16.0f, themePillW - 20.0f));
        CpucFonts.drawMono(gui, clippedTheme, Math.round(themePillX + 16.0f),
                Math.round(themePillY + (themePillH - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                ColorMath.withAlphaF(theme.textPrimary(), intro));

        // Hairline divider
        GlassRenderer.drawRoundedRect(
                gui, cardX + pad, cardY + (compact ? 70.0f : 103.0f), cardW - pad * 2.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * intro)
        );

        boolean allowHover = !themePicker.isVisible();
        float e0 = Easings.easeOutCubic((introElapsed - 0.04f) / 0.24f);
        float e1 = Easings.easeOutCubic((introElapsed - 0.08f) / 0.24f);
        float e2 = Easings.easeOutCubic((introElapsed - 0.12f) / 0.24f);
        float e3 = Easings.easeOutCubic((introElapsed - 0.16f) / 0.24f);

        float spDrawY = spY + (1.0f - e0) * 6.0f;
        float mpDrawY = mpY + (1.0f - e1) * 6.0f;
        float guiDrawY = guiY + (1.0f - e2) * 6.0f;
        float hudDrawY = hudY + (1.0f - e2) * 6.0f;
        float optDrawY = optY + (1.0f - e3) * 6.0f;
        float quitDrawY = quitY + (1.0f - e3) * 6.0f;

        boolean f0 = allowHover && focusIndex == 0;
        boolean f1 = allowHover && focusIndex == 1;
        boolean f2 = allowHover && focusIndex == 2;
        boolean f3 = allowHover && focusIndex == 3;
        boolean f4 = allowHover && focusIndex == 4;
        boolean f5 = allowHover && focusIndex == 5;

        UiDraw.drawGlassButton(gui, spX, spDrawY, spW, spH, "Singleplayer", IconId.CRYSTAL,
                f0 || (allowHover && UiDraw.isInside(mouseX, mouseY, spX, spY, spW, spH)), true, false, mouseX, mouseY, theme, style);
        if (f0) {
            ClickGuiScreen.drawFocusRing(gui, spX, spDrawY, spW, spH, buttonRadii(spH, theme), theme, intro);
        }
        UiDraw.drawGlassButton(gui, mpX, mpDrawY, mpW, mpH, "Multiplayer", IconId.SHIELD,
                f1 || (allowHover && UiDraw.isInside(mouseX, mouseY, mpX, mpY, mpW, mpH)), false, false, mouseX, mouseY, theme, style);
        if (f1) {
            ClickGuiScreen.drawFocusRing(gui, mpX, mpDrawY, mpW, mpH, buttonRadii(mpH, theme), theme, intro);
        }
        UiDraw.drawGlassButton(gui, guiX, guiDrawY, guiW, guiH, "ClickGUI", IconId.HUD,
                f2 || (allowHover && UiDraw.isInside(mouseX, mouseY, guiX, guiY, guiW, guiH)), false, false, mouseX, mouseY, theme, style);
        if (f2) {
            ClickGuiScreen.drawFocusRing(gui, guiX, guiDrawY, guiW, guiH, buttonRadii(guiH, theme), theme, intro);
        }
        UiDraw.drawGlassButton(gui, hudX, hudDrawY, hudW, hudH, "HUD Editor", IconId.PIN,
                f3 || (allowHover && UiDraw.isInside(mouseX, mouseY, hudX, hudY, hudW, hudH)), false, false, mouseX, mouseY, theme, style);
        if (f3) {
            ClickGuiScreen.drawFocusRing(gui, hudX, hudDrawY, hudW, hudH, buttonRadii(hudH, theme), theme, intro);
        }
        UiDraw.drawGlassButton(gui, optX, optDrawY, optW, optH, "Options", IconId.GEAR,
                f4 || (allowHover && UiDraw.isInside(mouseX, mouseY, optX, optY, optW, optH)), false, false, mouseX, mouseY, theme, style);
        if (f4) {
            ClickGuiScreen.drawFocusRing(gui, optX, optDrawY, optW, optH, buttonRadii(optH, theme), theme, intro);
        }
        UiDraw.drawGlassButton(gui, quitX, quitDrawY, quitW, quitH, "Quit", IconId.CLOSE,
                f5 || (allowHover && UiDraw.isInside(mouseX, mouseY, quitX, quitY, quitW, quitH)), false, true, mouseX, mouseY, theme, style);
        if (f5) {
            ClickGuiScreen.drawFocusRing(gui, quitX, quitDrawY, quitW, quitH, buttonRadii(quitH, theme), theme, intro);
        }
    }

    private static CornerRadii buttonRadii(float h, Theme theme) {
        return CornerRadii.uniform(Math.min(theme.cornerRadius() * 0.85f, h * 0.45f));
    }

    private void renderRightTelemetryChip(GuiGraphicsExtractor gui, float intro, Theme theme, GlassStyle style) {
        CpucClient client = CpucClient.getInstance();
        int totalModules = client != null ? client.moduleManager().getAll().size() : 0;
        int activeModules = client != null ? client.moduleManager().getEffectivelyEnabledModules().size() : 0;

        float cw = 176.0f;
        float ch = 70.0f;
        float cx = this.width - cw - 24.0f + (1.0f - intro) * 14.0f;
        float cy = 22.0f;
        CornerRadii r = CornerRadii.uniform(10.0f);

        GlassRenderer.drawGlassPanel(gui, cx, cy, cw, ch, r, style, 0.55f, 0.14f * intro);
        GlassRenderer.drawRoundedRect(
                gui, cx, cy, cw, ch, r,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.44f * intro),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.16f * intro), 0.9f
        );

        CpucFonts.drawKicker(gui, "PRISMATIC ENGINE", cx + 12.0f, cy + 10.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), intro), 0.70f);
        GlassRenderer.drawRoundedGradient(
                gui, cx + 12.0f, cy + 23.0f, cw - 24.0f, 4.0f, CornerRadii.pill(4.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), intro),
                ColorMath.withAlphaF(theme.accentSecondary(), intro),
                false
        );
        CpucFonts.drawMono(gui, activeModules + " / " + totalModules + " MODULES ACTIVE",
                Math.round(cx + 12.0f), Math.round(cy + 34.0f),
                ColorMath.withAlphaF(theme.textPrimary(), intro));
        CpucFonts.drawKicker(gui, "RSHIFT // MENU   RCTRL // HUD", cx + 12.0f, cy + 51.0f,
                ColorMath.withAlphaF(theme.textMuted(), intro), 0.64f);
    }

    private void renderPlayerAvatarPill(
            GuiGraphicsExtractor gui,
            int mouseX, int mouseY,
            float intro,
            Theme theme, GlassStyle style
    ) {
        User user = this.minecraft != null ? this.minecraft.getUser() : null;
        String username = user != null && user.getName() != null ? user.getName() : "Player";
        UUID uuid = user != null && user.getProfileId() != null ? user.getProfileId() : UUID.nameUUIDFromBytes(username.getBytes());

        boolean compact = isCompactHeight();
        float nameW = CpucFonts.width(CpucFonts.Face.UI_BOLD, username);
        avatarW = Math.max(114.0f, nameW + 48.0f);
        avatarH = compact ? 28.0f : 34.0f;
        avatarX = 14.0f;
        avatarY = this.height - avatarH - (compact ? 10.0f : 14.0f) + (1.0f - intro) * 12.0f;

        boolean hovered = !themePicker.isVisible() && UiDraw.isInside(mouseX, mouseY, avatarX, avatarY, avatarW, avatarH);
        boolean focused = !themePicker.isVisible() && focusIndex == 7;
        CornerRadii pill = CornerRadii.pill(avatarH);
        GlassRenderer.drawGlassPanel(gui, avatarX, avatarY, avatarW, avatarH, pill, style, 0.55f, 0.14f * intro);
        GlassRenderer.drawRoundedRect(
                gui, avatarX, avatarY, avatarW, avatarH, pill,
                ColorMath.withAlphaF(theme.glassBaseColor(), ((hovered || focused) ? 0.68f : 0.52f) * intro),
                (hovered || focused) ? ColorMath.withAlphaF(theme.accentPrimary(), 0.78f * intro) : ColorMath.withAlphaF(0xFFFFFFFF, 0.18f * intro),
                0.95f
        );
        if (hovered) {
            GlassRenderer.drawSpotlightBorder(gui, avatarX, avatarY, avatarW, avatarH, pill, mouseX, mouseY, theme.accentPrimary(), 0.90f);
        }
        if (focused) {
            ClickGuiScreen.drawFocusRing(gui, avatarX, avatarY, avatarW, avatarH, pill, theme, intro);
        }

        // Crisp player skin face (8x8 base + hat overlay)
        int headSize = compact ? 17 : 20;
        int hx = Math.round(avatarX + 6.5f);
        int hy = Math.round(avatarY + (avatarH - headSize) * 0.5f);
        Identifier skinTex = resolvePlayerSkinTexture(uuid);
        GlassRenderer.drawRoundedRect(
                gui, hx - 1.0f, hy - 1.0f, headSize + 2.0f, headSize + 2.0f, 4.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.35f * intro)
        );
        gui.blit(RenderPipelines.GUI_TEXTURED, skinTex, hx, hy, 8.0f, 8.0f, headSize, headSize, 8, 8, 64, 64);
        gui.blit(RenderPipelines.GUI_TEXTURED, skinTex, hx, hy, 40.0f, 8.0f, headSize, headSize, 8, 8, 64, 64);

        float textLeft = avatarX + headSize + 13.0f;
        CpucFonts.drawKicker(gui, "ACCOUNT", textLeft, avatarY + (compact ? 5.0f : 7.5f),
                ColorMath.withAlphaF(theme.accentPrimary(), intro), compact ? 0.58f : 0.64f);
        CpucFonts.drawUiBold(gui, UiDraw.truncate(CpucFonts.Face.UI_BOLD, username, avatarW - (textLeft - avatarX) - 10.0f),
                Math.round(textLeft), Math.round(avatarY + (compact ? 14.0f : 17.5f)),
                ColorMath.withAlphaF(theme.textPrimary(), intro));
    }

    private Identifier resolvePlayerSkinTexture(UUID uuid) {
        if (this.minecraft != null && this.minecraft.playerSkinRenderCache() != null && uuid != null) {
            try {
                var info = this.minecraft.playerSkinRenderCache().getOrDefault(ResolvableProfile.createUnresolved(uuid));
                if (info != null && info.playerSkin() != null && info.playerSkin().body() != null) {
                    return info.playerSkin().body().texturePath();
                }
            } catch (Throwable ignored) {
                // Fall back to deterministic default skin
            }
        }
        return DefaultPlayerSkin.get(uuid).body().texturePath();
    }

    private void renderVersionPill(GuiGraphicsExtractor gui, float intro, Theme theme, GlassStyle style) {
        boolean compact = isCompactHeight();
        String verShort = CpucClient.VERSION.replace("+26.2", "");
        String text = "CPUC v" + verShort + " // MC 26.2";
        float scale = compact ? 0.86f : 1.0f;
        float tw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, text, scale);
        float w = tw + 26.0f;
        float h = compact ? 20.0f : 22.0f;
        float x = this.width - w - 14.0f;
        float y = this.height - h - (compact ? 11.0f : 16.0f) + (1.0f - intro) * 10.0f;
        CornerRadii pill = CornerRadii.pill(h);

        GlassRenderer.drawGlassPanel(gui, x, y, w, h, pill, style, 0.45f, 0.12f * intro);
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, pill,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.56f * intro),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.16f * intro), 0.85f
        );
        GlassRenderer.drawDiamondAccent(gui, x + 10.5f, y + h * 0.5f, 5.0f, ColorMath.withAlphaF(theme.accentPrimary(), intro));
        CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, text, x + 18.0f,
                y + (h - CpucFonts.lineHeight() * scale) * 0.5f + 0.5f, scale,
                ColorMath.withAlphaF(theme.textSecondary(), intro));

        // Subtle replayable [? Guide] pill to the left of the Version Pill
        String guideLabel = "? Guide";
        guidePillW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, guideLabel, scale) + 18.0f;
        guidePillH = h;
        guidePillX = x - guidePillW - 7.0f;
        guidePillY = y;
        GlassRenderer.drawRoundedRect(
                gui, guidePillX, guidePillY, guidePillW, guidePillH, pill,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.56f * intro),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.36f * intro), 0.85f
        );
        CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, guideLabel,
                guidePillX + guidePillW * 0.5f,
                guidePillY + (guidePillH - CpucFonts.lineHeight() * scale) * 0.5f + 0.5f,
                scale, ColorMath.withAlphaF(theme.accentPrimary(), intro), false);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (tutorialOverlay.isVisible()) {
            return tutorialOverlay.mouseClicked(event);
        }
        focusIndex = -1;
        if (themePicker.isVisible() && themePicker.mouseClicked(event)) {
            return true;
        }
        if (event.button() != 0) {
            return super.mouseClicked(event, doubleClick);
        }

        double mx = event.x();
        double my = event.y();

        if (UiDraw.isInside(mx, my, guidePillX, guidePillY, guidePillW, guidePillH)) {
            CpucClient.getInstance().playTactileClick(1.22f);
            tutorialOverlay.open();
            return true;
        }

        if (UiDraw.isInside(mx, my, themePillX, themePillY, themePillW, themePillH)) {
            activateFocusIndex(6);
            return true;
        }
        if (UiDraw.isInside(mx, my, spX, spY, spW, spH)) {
            activateFocusIndex(0);
            return true;
        }
        if (UiDraw.isInside(mx, my, mpX, mpY, mpW, mpH)) {
            activateFocusIndex(1);
            return true;
        }
        if (UiDraw.isInside(mx, my, guiX, guiY, guiW, guiH)) {
            activateFocusIndex(2);
            return true;
        }
        if (UiDraw.isInside(mx, my, hudX, hudY, hudW, hudH)) {
            activateFocusIndex(3);
            return true;
        }
        if (UiDraw.isInside(mx, my, optX, optY, optW, optH)) {
            activateFocusIndex(4);
            return true;
        }
        if (UiDraw.isInside(mx, my, quitX, quitY, quitW, quitH)) {
            activateFocusIndex(5);
            return true;
        }
        if (UiDraw.isInside(mx, my, avatarX, avatarY, avatarW, avatarH)) {
            activateFocusIndex(7);
            return true;
        }

        return super.mouseClicked(event, doubleClick);
    }

    private void activateFocusIndex(int idx) {
        CpucClient client = CpucClient.getInstance();
        switch (idx) {
            case 0 -> {
                client.playTactileClick(1.26f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new SelectWorldScreen(this));
                }
            }
            case 1 -> {
                client.playTactileClick(1.24f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new JoinMultiplayerScreen(this));
                }
            }
            case 2 -> {
                client.playTactileClick(1.25f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new ClickGuiScreen(this));
                }
            }
            case 3 -> {
                client.playTactileClick(1.25f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new HudEditorScreen(this));
                }
            }
            case 4 -> {
                client.playTactileClick(1.20f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new OptionsScreen(this, this.minecraft.options, false));
                }
            }
            case 5 -> {
                client.playTactileClick(0.92f);
                if (this.minecraft != null) {
                    this.minecraft.stop();
                }
            }
            case 6 -> {
                themePicker.toggle();
                client.playTactileClick(1.24f);
            }
            case 7 -> {
                client.playTactileClick(1.20f);
                if (accountSwitcherAction != null) {
                    accountSwitcherAction.run();
                } else {
                    this.toastMessage = "Account Switcher hook ready";
                    this.toastTimer = 2.2f;
                }
            }
            default -> {
            }
        }
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (themePicker.isVisible() && themePicker.mouseDragged(event)) {
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (themePicker.mouseReleased(event)) {
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (themePicker.isVisible() && themePicker.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (tutorialOverlay.isVisible()) {
            return tutorialOverlay.keyPressed(event);
        }
        if (themePicker.isVisible() && themePicker.keyPressed(event)) {
            return true;
        }
        int key = event.key();

        // Direct ClickGUI shortcut from Title Screen (RSHIFT by default)
        int menuKey = CpucClient.getInstance().keybindManager()
                .requireGlobalSetting(KeybindManager.BIND_CLICKGUI).getKeyCode();
        if (menuKey != KeybindSetting.UNBOUND && key == menuKey) {
            activateFocusIndex(2);
            return true;
        }

        if (key == GLFW.GLFW_KEY_TAB) {
            if (event.hasShiftDown()) {
                focusIndex = focusIndex <= 0 ? FOCUS_COUNT - 1 : focusIndex - 1;
            } else {
                focusIndex = (focusIndex + 1) % FOCUS_COUNT;
            }
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_RIGHT) {
            focusIndex = (focusIndex + 1) % FOCUS_COUNT;
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_LEFT) {
            focusIndex = focusIndex <= 0 ? FOCUS_COUNT - 1 : focusIndex - 1;
            CpucClient.getInstance().playTactileClick(1.12f);
            return true;
        }
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) && focusIndex >= 0) {
            activateFocusIndex(focusIndex);
            if (focusIndex == 6 && themePicker.isVisible()) {
                themePicker.focusActivePreset();
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && focusIndex >= 0) {
            focusIndex = -1;
            return true;
        }
        return super.keyPressed(event);
    }
}
