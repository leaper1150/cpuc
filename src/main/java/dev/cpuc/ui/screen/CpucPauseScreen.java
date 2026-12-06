package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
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

    // Keyboard navigation focus (0:Back, 1:ClickGUI, 2:HUD Editor, 3:Themes, 4:Options, 5:Disconnect)
    private static final int FOCUS_COUNT = 6;
    private int focusIndex = -1;
    private int lastMouseX = -1;
    private int lastMouseY = -1;

    public CpucPauseScreen() {
        super(Component.literal("CPUC Pause Menu"));
    }

    @Override
    protected void init() {
        super.init();
        openSpring.snapTo(0.84f);
        openSpring.setTarget(1.0f);
        focusIndex = -1;
        lastMouseX = -1;
        lastMouseY = -1;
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
        if (lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            focusIndex = -1;
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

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

        boolean f0 = allowHover && focusIndex == 0;
        boolean f1 = allowHover && focusIndex == 1;
        boolean f2 = allowHover && focusIndex == 2;
        boolean f3 = allowHover && focusIndex == 3;
        boolean f4 = allowHover && focusIndex == 4;
        boolean f5 = allowHover && focusIndex == 5;

        UiDraw.drawGlassButton(gui, backX, backY, backW, backH, "Back to Game", IconId.CRYSTAL,
                f0 || (allowHover && UiDraw.isInside(mouseX, mouseY, backX, backY, backW, backH)), true, false, mouseX, mouseY, theme, style);
        if (f0) {
            ClickGuiScreen.drawFocusRing(gui, backX, backY, backW, backH, buttonRadii(backH, theme), theme, open);
        }
        UiDraw.drawGlassButton(gui, guiX, guiY, guiW, guiH, "ClickGUI", IconId.HUD,
                f1 || (allowHover && UiDraw.isInside(mouseX, mouseY, guiX, guiY, guiW, guiH)), false, false, mouseX, mouseY, theme, style);
        if (f1) {
            ClickGuiScreen.drawFocusRing(gui, guiX, guiY, guiW, guiH, buttonRadii(guiH, theme), theme, open);
        }
        UiDraw.drawGlassButton(gui, hudX, hudY, hudW, hudH, "HUD Editor", IconId.PIN,
                f2 || (allowHover && UiDraw.isInside(mouseX, mouseY, hudX, hudY, hudW, hudH)), false, false, mouseX, mouseY, theme, style);
        if (f2) {
            ClickGuiScreen.drawFocusRing(gui, hudX, hudY, hudW, hudH, buttonRadii(hudH, theme), theme, open);
        }
        UiDraw.drawGlassButton(gui, themeX, themeY, themeW, themeH, "Themes", IconId.THEME,
                f3 || (allowHover && UiDraw.isInside(mouseX, mouseY, themeX, themeY, themeW, themeH)), themePicker.isVisible(), false, mouseX, mouseY, theme, style);
        if (f3) {
            ClickGuiScreen.drawFocusRing(gui, themeX, themeY, themeW, themeH, buttonRadii(themeH, theme), theme, open);
        }
        UiDraw.drawGlassButton(gui, optX, optY, optW, optH, "Options", IconId.GEAR,
                f4 || (allowHover && UiDraw.isInside(mouseX, mouseY, optX, optY, optW, optH)), false, false, mouseX, mouseY, theme, style);
        if (f4) {
            ClickGuiScreen.drawFocusRing(gui, optX, optY, optW, optH, buttonRadii(optH, theme), theme, open);
        }
        UiDraw.drawGlassButton(gui, discX, discY, discW, discH, disconnectLabel, IconId.CLOSE,
                f5 || (allowHover && UiDraw.isInside(mouseX, mouseY, discX, discY, discW, discH)), false, true, mouseX, mouseY, theme, style);
        if (f5) {
            ClickGuiScreen.drawFocusRing(gui, discX, discY, discW, discH, buttonRadii(discH, theme), theme, open);
        }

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

    private static CornerRadii buttonRadii(float h, Theme theme) {
        return CornerRadii.uniform(Math.min(theme.cornerRadius() * 0.85f, h * 0.45f));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        focusIndex = -1;
        if (themePicker.isVisible() && themePicker.mouseClicked(event)) {
            return true;
        }
        if (event.button() != 0) {
            return super.mouseClicked(event, doubleClick);
        }

        double mx = event.x();
        double my = event.y();

        if (UiDraw.isInside(mx, my, backX, backY, backW, backH)) {
            activateFocusIndex(0);
            return true;
        }
        if (UiDraw.isInside(mx, my, guiX, guiY, guiW, guiH)) {
            activateFocusIndex(1);
            return true;
        }
        if (UiDraw.isInside(mx, my, hudX, hudY, hudW, hudH)) {
            activateFocusIndex(2);
            return true;
        }
        if (UiDraw.isInside(mx, my, themeX, themeY, themeW, themeH)) {
            activateFocusIndex(3);
            return true;
        }
        if (UiDraw.isInside(mx, my, optX, optY, optW, optH)) {
            activateFocusIndex(4);
            return true;
        }
        if (UiDraw.isInside(mx, my, discX, discY, discW, discH)) {
            activateFocusIndex(5);
            return true;
        }

        return super.mouseClicked(event, doubleClick);
    }

    private void activateFocusIndex(int idx) {
        CpucClient client = CpucClient.getInstance();
        switch (idx) {
            case 0 -> onClose();
            case 1 -> {
                client.playTactileClick(1.24f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new ClickGuiScreen(this));
                }
            }
            case 2 -> {
                client.playTactileClick(1.24f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new HudEditorScreen(this));
                }
            }
            case 3 -> {
                themePicker.toggle();
                client.playTactileClick(1.24f);
            }
            case 4 -> {
                client.playTactileClick(1.20f);
                if (this.minecraft != null) {
                    this.minecraft.gui.setScreen(new OptionsScreen(this, this.minecraft.options, true));
                }
            }
            case 5 -> {
                client.playTactileClick(0.92f);
                client.saveActiveProfileQuietly();
                if (this.minecraft != null) {
                    this.minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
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
        if (themePicker.isVisible() && themePicker.keyPressed(event)) {
            return true;
        }
        int key = event.key();
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }

        // Direct ClickGUI shortcut from Pause Screen (RSHIFT by default)
        int menuKey = CpucClient.getInstance().keybindManager()
                .requireGlobalSetting(KeybindManager.BIND_CLICKGUI).getKeyCode();
        if (menuKey != KeybindSetting.UNBOUND && key == menuKey) {
            activateFocusIndex(1);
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
            if (focusIndex == 3 && themePicker.isVisible()) {
                themePicker.focusActivePreset();
            }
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
