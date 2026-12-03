package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Frosted-glass Prismatic Precision Pause Screen over the live Kawase-blurred game world.
 * Includes quick access to Back to Game, ClickGUI, HUD Editor, live Theme Studio, Options,
 * and Save & Quit / Disconnect.
 */
public final class CpucPauseScreen extends Screen {
    private final ThemePickerOverlay themePicker = new ThemePickerOverlay();
    private final SpringFloat openSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    private float cardX, cardY, cardW, cardH;
    private float backX, backY, backW, backH;
    private float guiX, guiY, guiW, guiH;
    private float hudX, hudY, hudW, hudH;
    private float themeX, themeY, themeW, themeH;
    private float optX, optY, optW, optH;
    private float discX, discY, discW, discH;

    public CpucPauseScreen() {
        super(Component.literal("CPUC Pause Menu"));
    }

    @Override
    protected void init() {
        super.init();
        openSpring.snapTo(0.84f);
        openSpring.setTarget(1.0f);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        // Non-destructive so live blurred world shines cleanly through frosted glass
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
        Theme theme = frame.theme();
        GlassStyle style = frame.style();
        float dt = frame.dt();

        float open = ColorMath.clamp(openSpring.update(dt), 0.0f, 1.0f);

        // Delicate frosted scrim over blurred game world
        UiDraw.drawBackdropVeil(gui, this.width, this.height, theme, 0.24f * open);

        computeLayout(open);

        CornerRadii radii = CornerRadii.uniform(Math.max(12.0f, theme.cornerRadius() + 3.0f));
        GlassRenderer.drawGlassPanel(gui, cardX, cardY, cardW, cardH, radii, style, 0.85f, 0.20f * open);
        GlassRenderer.drawRoundedRect(
                gui, cardX, cardY, cardW, cardH, radii,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.44f * open),
                ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.18f, theme.borderOpacity()) * open),
                1.05f
        );

        // Top prismatic specular rim
        GlassRenderer.drawRoundedGradient(
                gui, cardX + 24.0f, cardY + 1.0f, cardW - 48.0f, 1.8f, CornerRadii.pill(1.8f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.90f * open),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.72f * open),
                false
        );

        // Header: monogram + kicker + title + session pill
        float pad = 18.0f;
        GlassRenderer.drawCpucMonogram(gui, cardX + pad + 13.0f, cardY + 30.0f, 24.0f, style);
        CpucFonts.drawKicker(gui, "CPUC // PAUSED", cardX + pad + 32.0f, cardY + 18.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), open), 0.72f);
        CpucFonts.drawDisplayBold(gui, "Game Paused", Math.round(cardX + pad + 32.0f), Math.round(cardY + 30.0f),
                ColorMath.withAlphaF(theme.textPrimary(), open));

        String sessionBadge = resolveSessionLabel();
        CpucFonts.drawKicker(gui, sessionBadge, cardX + pad, cardY + 56.0f,
                ColorMath.withAlphaF(theme.textMuted(), open), 0.66f);

        // Hairline divider
        GlassRenderer.drawRoundedRect(
                gui, cardX + pad, cardY + 70.0f, cardW - pad * 2.0f, 1.0f, 0.5f,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * open)
        );

        boolean allowHover = !themePicker.isVisible();
        boolean isLocal = this.minecraft != null && this.minecraft.isLocalServer();
        String disconnectLabel = isLocal ? "Save & Quit" : "Disconnect";

        UiDraw.drawGlassButton(gui, backX, backY, backW, backH, "Back to Game", IconId.CRYSTAL,
                allowHover && UiDraw.isInside(mouseX, mouseY, backX, backY, backW, backH), true, false, mouseX, mouseY, theme, style);
        UiDraw.drawGlassButton(gui, guiX, guiY, guiW, guiH, "ClickGUI", IconId.HUD,
                allowHover && UiDraw.isInside(mouseX, mouseY, guiX, guiY, guiW, guiH), false, false, mouseX, mouseY, theme, style);
        UiDraw.drawGlassButton(gui, hudX, hudY, hudW, hudH, "HUD Editor", IconId.PIN,
                allowHover && UiDraw.isInside(mouseX, mouseY, hudX, hudY, hudW, hudH), false, false, mouseX, mouseY, theme, style);
        UiDraw.drawGlassButton(gui, themeX, themeY, themeW, themeH, "Themes", IconId.THEME,
                allowHover && UiDraw.isInside(mouseX, mouseY, themeX, themeY, themeW, themeH), themePicker.isVisible(), false, mouseX, mouseY, theme, style);
        UiDraw.drawGlassButton(gui, optX, optY, optW, optH, "Options", IconId.GEAR,
                allowHover && UiDraw.isInside(mouseX, mouseY, optX, optY, optW, optH), false, false, mouseX, mouseY, theme, style);
        UiDraw.drawGlassButton(gui, discX, discY, discW, discH, disconnectLabel, IconId.CLOSE,
                allowHover && UiDraw.isInside(mouseX, mouseY, discX, discY, discW, discH), false, true, mouseX, mouseY, theme, style);

        // Vanilla escape hatch footer hint
        String hint = "SHIFT + ESC FOR VANILLA MENU";
        float hw = CpucFonts.kickerWidth(hint, 0.64f);
        CpucFonts.drawKicker(gui, hint, cardX + (cardW - hw) * 0.5f, cardY + cardH - 14.0f,
                ColorMath.withAlphaF(theme.textMuted(), 0.85f * open), 0.64f);

        // Live floating Theme Studio overlay beside the pause card
        if (themePicker.isRendering()) {
            float anchorX = cardX >= 274.0f ? (cardX - 264.0f) : Math.max(12.0f, cardX + cardW + 10.0f);
            themePicker.render(gui, this.width, this.height, anchorX, Math.max(16.0f, cardY - 24.0f),
                    Math.min(410.0f, this.height - 32.0f), mouseX, mouseY, dt, theme, style);
        }
    }

    private void computeLayout(float open) {
        cardW = Math.min(286.0f, this.width - 32.0f);
        cardH = 264.0f;
        cardX = (this.width - cardW) * 0.5f;
        cardY = (this.height - cardH) * 0.5f + (1.0f - open) * 14.0f;

        float pad = 18.0f;
        float innerW = cardW - pad * 2.0f;
        float gap = 8.0f;
        float halfW = (innerW - gap) * 0.5f;
        float y = cardY + 82.0f;

        backX = cardX + pad;
        backY = y;
        backW = innerW;
        backH = 32.0f;
        y += backH + gap;

        guiX = cardX + pad;
        guiY = y;
        guiW = halfW;
        guiH = 30.0f;

        hudX = guiX + halfW + gap;
        hudY = y;
        hudW = halfW;
        hudH = 30.0f;
        y += guiH + gap;

        themeX = cardX + pad;
        themeY = y;
        themeW = halfW;
        themeH = 30.0f;

        optX = themeX + halfW + gap;
        optY = y;
        optW = halfW;
        optH = 30.0f;
        y += themeH + gap + 4.0f;

        discX = cardX + pad;
        discY = y;
        discW = innerW;
        discH = 28.0f;
    }

    private String resolveSessionLabel() {
        CpucClient client = CpucClient.getInstance();
        String profile = client != null ? client.profileManager().getActiveProfileName().toUpperCase(Locale.ROOT) : "DEFAULT";
        if (this.minecraft == null) {
            return "PROFILE // " + profile;
        }
        if (this.minecraft.isLocalServer()) {
            return "SINGLEPLAYER  //  PROFILE: " + profile;
        }
        ServerData srv = this.minecraft.getCurrentServer();
        String host = srv != null && srv.ip != null ? srv.ip.toUpperCase(Locale.ROOT) : "MULTIPLAYER";
        return host + "  //  " + profile;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (themePicker.isVisible() && themePicker.mouseClicked(event)) {
            return true;
        }
        if (event.button() != 0) {
            return super.mouseClicked(event, doubleClick);
        }

        double mx = event.x();
        double my = event.y();
        CpucClient client = CpucClient.getInstance();

        if (UiDraw.isInside(mx, my, backX, backY, backW, backH)) {
            onClose();
            return true;
        }
        if (UiDraw.isInside(mx, my, guiX, guiY, guiW, guiH)) {
            client.playTactileClick(1.24f);
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(new ClickGuiScreen(this));
            }
            return true;
        }
        if (UiDraw.isInside(mx, my, hudX, hudY, hudW, hudH)) {
            client.playTactileClick(1.24f);
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(new HudEditorScreen(this));
            }
            return true;
        }
        if (UiDraw.isInside(mx, my, themeX, themeY, themeW, themeH)) {
            themePicker.toggle();
            client.playTactileClick(1.24f);
            return true;
        }
        if (UiDraw.isInside(mx, my, optX, optY, optW, optH)) {
            client.playTactileClick(1.20f);
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(new OptionsScreen(this, this.minecraft.options, true));
            }
            return true;
        }
        if (UiDraw.isInside(mx, my, discX, discY, discW, discH)) {
            client.playTactileClick(0.92f);
            client.saveActiveProfileQuietly();
            if (this.minecraft != null) {
                this.minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
            }
            return true;
        }

        return super.mouseClicked(event, doubleClick);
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
        if (themePicker.isVisible() && themePicker.keyPressed(event)) {
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        CpucClient.getInstance().playTactileClick(0.96f);
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(null);
        }
    }
}
