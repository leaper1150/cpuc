package dev.cpuc.modules.hud;

import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Frosted glass Keystrokes &amp; CPS HUD rendering WASD, LMB/RMB with live rolling
 * 1-second CPS counters, and Spacebar with spring press-ripple accent glows.
 */
public final class KeystrokesCpsHudModule extends HudModule {
    private static final float PAD = 6.0f;
    private static final float GAP = 4.0f;
    private static final float KEY_SIZE = 28.0f;
    private static final float MOUSE_HEIGHT = 26.0f;
    private static final float SPACE_HEIGHT = 17.0f;
    private static final float INNER_WIDTH = KEY_SIZE * 3.0f + GAP * 2.0f;
    private static final float TOTAL_WIDTH = PAD * 2.0f + INNER_WIDTH;

    private final BoolSetting showMouseButtons;
    private final BoolSetting showSpacebar;
    private final BoolSetting showCps;
    private final BoolSetting prismaticRipple;

    private final SpringFloat wSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat aSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat sSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat dSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat lmbSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat rmbSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat spaceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);

    private final SpringFloat lmbClickRipple = SpringFloat.create(SpringFloat.Preset.BOUNCY, 0.0f);
    private final SpringFloat rmbClickRipple = SpringFloat.create(SpringFloat.Preset.BOUNCY, 0.0f);

    private long seenLeftClickMs = 0L;
    private long seenRightClickMs = 0L;

    public KeystrokesCpsHudModule() {
        super(
            "keystrokes_cps",
            "Keystrokes & CPS",
            "Frosted glass WASD, LMB/RMB with rolling CPS counters, and Spacebar with spring press-ripple glow.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.0f, 0.0f,
            8.0f, 32.0f,
            0.78f,
            TOTAL_WIDTH, 118.0f
        );

        this.showMouseButtons = boolSetting("show_mouse_buttons", "Show LMB / RMB", "Render mouse button keycaps.", true);
        this.showSpacebar = boolSetting("show_spacebar", "Show Spacebar", "Render jump bar below keys.", true);
        this.showCps = boolSetting("show_cps", "Show CPS", "Display live LMB and RMB clicks-per-second readouts.", true);
        this.prismaticRipple = boolSetting("prismatic_ripple", "Prismatic Ripple", "Render expanding gradient press-ripple glow inside active keys.", true);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = HudRenderSupport.frameDelta();
        Minecraft mc = Minecraft.getInstance();
        CombatStateTracker tracker = CombatStateTracker.getInstance();

        boolean wDown;
        boolean aDown;
        boolean sDown;
        boolean dDown;
        boolean lmbDown;
        boolean rmbDown;
        boolean spaceDown;
        int leftCps;
        int rightCps;

        if (previewMode) {
            float elapsed = HudRenderSupport.elapsedSeconds();
            wDown = true;
            aDown = false;
            sDown = false;
            dDown = ((int) (elapsed * 1.2f) % 3) == 1;
            lmbDown = Math.sin(elapsed * 5.0f) > -0.15;
            rmbDown = false;
            spaceDown = false;
            leftCps = 12;
            rightCps = 8;
        } else if (mc != null && mc.options != null) {
            wDown = mc.options.keyUp.isDown();
            aDown = mc.options.keyLeft.isDown();
            sDown = mc.options.keyDown.isDown();
            dDown = mc.options.keyRight.isDown();
            spaceDown = mc.options.keyJump.isDown();
            lmbDown = mc.options.keyAttack.isDown() || (mc.mouseHandler != null && mc.mouseHandler.isLeftPressed());
            rmbDown = mc.options.keyUse.isDown() || (mc.mouseHandler != null && mc.mouseHandler.isRightPressed());
            leftCps = tracker.getLeftCps();
            rightCps = tracker.getRightCps();

            long lastL = tracker.getLastLeftClickMs();
            if (lastL > seenLeftClickMs) {
                seenLeftClickMs = lastL;
                lmbClickRipple.snapTo(1.0f);
                lmbClickRipple.setTarget(0.0f);
            }
            long lastR = tracker.getLastRightClickMs();
            if (lastR > seenRightClickMs) {
                seenRightClickMs = lastR;
                rmbClickRipple.snapTo(1.0f);
                rmbClickRipple.setTarget(0.0f);
            }
        } else {
            wDown = aDown = sDown = dDown = lmbDown = rmbDown = spaceDown = false;
            leftCps = 0;
            rightCps = 0;
        }

        float wVal = updateKey(wSpring, wDown, dt);
        float aVal = updateKey(aSpring, aDown, dt);
        float sVal = updateKey(sSpring, sDown, dt);
        float dVal = updateKey(dSpring, dDown, dt);
        float lmbVal = Math.max(updateKey(lmbSpring, lmbDown, dt), ColorMath.clamp(lmbClickRipple.update(dt), 0.0f, 1.0f));
        float rmbVal = Math.max(updateKey(rmbSpring, rmbDown, dt), ColorMath.clamp(rmbClickRipple.update(dt), 0.0f, 1.0f));
        float spaceVal = updateKey(spaceSpring, spaceDown, dt);

        float totalH = PAD * 2.0f + KEY_SIZE * 2.0f + GAP;
        if (showMouseButtons.isEnabled()) {
            totalH += GAP + MOUSE_HEIGHT;
        }
        if (showSpacebar.isEnabled()) {
            totalH += GAP + SPACE_HEIGHT;
        }
        HudRenderSupport.updateSize(this, TOTAL_WIDTH, totalH);

        Theme theme = HudRenderSupport.theme();

        HudRenderSupport.beginTransform(graphics, this);
        try {
            HudRenderSupport.drawBackdrop(graphics, this, TOTAL_WIDTH, totalH, 0.42f, 0.08f);

            // Row 1: W centered
            float wX = PAD + KEY_SIZE + GAP;
            float row1Y = PAD;
            drawKeyCap(graphics, wX, row1Y, KEY_SIZE, KEY_SIZE, "W", null, wVal, theme);

            // Row 2: A S D
            float row2Y = row1Y + KEY_SIZE + GAP;
            drawKeyCap(graphics, PAD, row2Y, KEY_SIZE, KEY_SIZE, "A", null, aVal, theme);
            drawKeyCap(graphics, PAD + KEY_SIZE + GAP, row2Y, KEY_SIZE, KEY_SIZE, "S", null, sVal, theme);
            drawKeyCap(graphics, PAD + (KEY_SIZE + GAP) * 2.0f, row2Y, KEY_SIZE, KEY_SIZE, "D", null, dVal, theme);

            float cursorY = row2Y + KEY_SIZE;

            // Row 3: LMB | RMB with live CPS
            if (showMouseButtons.isEnabled()) {
                cursorY += GAP;
                float mouseW = (INNER_WIDTH - GAP) * 0.5f;
                String lSub = showCps.isEnabled() ? (leftCps + " CPS") : null;
                String rSub = showCps.isEnabled() ? (rightCps + " CPS") : null;
                drawKeyCap(graphics, PAD, cursorY, mouseW, MOUSE_HEIGHT, "LMB", lSub, lmbVal, theme);
                drawKeyCap(graphics, PAD + mouseW + GAP, cursorY, mouseW, MOUSE_HEIGHT, "RMB", rSub, rmbVal, theme);
                cursorY += MOUSE_HEIGHT;
            }

            // Row 4: Spacebar
            if (showSpacebar.isEnabled()) {
                cursorY += GAP;
                drawSpaceKey(graphics, PAD, cursorY, INNER_WIDTH, SPACE_HEIGHT, spaceVal, theme);
            }
        } finally {
            HudRenderSupport.endTransform(graphics);
        }
    }

    private float updateKey(SpringFloat spring, boolean pressed, float dt) {
        spring.setTarget(pressed ? 1.0f : 0.0f);
        return ColorMath.clamp(spring.update(dt), 0.0f, 1.0f);
    }

    private void drawKeyCap(
        GuiGraphicsExtractor graphics,
        float x,
        float y,
        float w,
        float h,
        String label,
        String subLabel,
        float press,
        Theme theme
    ) {
        CornerRadii radii = CornerRadii.uniform(6.0f);
        int idleFill = ColorMath.withAlphaF(theme.glassBaseColor(), 0.52f);
        int activeFill = ColorMath.withAlphaF(theme.accentPrimary(), 0.30f);
        int fill = ColorMath.lerpArgb(idleFill, activeFill, press);

        int idleBorder = ColorMath.withAlphaF(0xFFFFFFFF, 0.14f);
        int activeBorder = ColorMath.withAlphaF(theme.accentPrimary(), 0.92f);
        int border = ColorMath.lerpArgb(idleBorder, activeBorder, press);

        GlassRenderer.drawRoundedRect(graphics, x, y, w, h, radii, fill, border, 0.9f);

        // Expanding prismatic press-ripple glow
        if (press > 0.02f && prismaticRipple.isEnabled()) {
            float inset = ColorMath.lerp(Math.min(w, h) * 0.32f, 1.2f, press);
            float rw = Math.max(2.0f, w - inset * 2.0f);
            float rh = Math.max(2.0f, h - inset * 2.0f);
            GlassRenderer.drawRoundedGradient(
                graphics,
                x + inset,
                y + inset,
                rw,
                rh,
                CornerRadii.uniform(Math.max(2.0f, 5.0f * press)),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.38f * press),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.34f * press)
            );
        }

        int labelColor = ColorMath.lerpArgb(theme.textSecondary(), 0xFFFFFFFF, press);
        if (subLabel == null) {
            float tw = CpucFonts.width(CpucFonts.Face.UI_BOLD, label);
            CpucFonts.drawUiBold(
                graphics,
                label,
                Math.round(x + (w - tw) * 0.5f),
                Math.round(y + (h - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                labelColor
            );
        } else {
            float topScale = 0.84f;
            float topW = CpucFonts.scaledWidth(CpucFonts.Face.UI_BOLD, label, topScale);
            CpucFonts.drawScaled(
                graphics,
                CpucFonts.Face.UI_BOLD,
                label,
                x + (w - topW) * 0.5f,
                y + 4.0f,
                topScale,
                labelColor,
                false
            );

            float subScale = 0.72f;
            float subW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, subLabel, subScale);
            int subColor = ColorMath.lerpArgb(theme.textMuted(), theme.accentPrimary(), 0.45f + 0.55f * press);
            CpucFonts.drawScaled(
                graphics,
                CpucFonts.Face.MONO,
                subLabel,
                x + (w - subW) * 0.5f,
                y + 14.5f,
                subScale,
                subColor,
                false
            );
        }
    }

    private void drawSpaceKey(
        GuiGraphicsExtractor graphics,
        float x,
        float y,
        float w,
        float h,
        float press,
        Theme theme
    ) {
        CornerRadii radii = CornerRadii.uniform(5.5f);
        int fill = ColorMath.lerpArgb(
            ColorMath.withAlphaF(theme.glassBaseColor(), 0.52f),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.28f),
            press
        );
        int border = ColorMath.lerpArgb(
            ColorMath.withAlphaF(0xFFFFFFFF, 0.14f),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.90f),
            press
        );
        GlassRenderer.drawRoundedRect(graphics, x, y, w, h, radii, fill, border, 0.9f);

        if (press > 0.02f && prismaticRipple.isEnabled()) {
            float barW = ColorMath.lerp(w * 0.35f, w - 3.0f, press);
            GlassRenderer.drawRoundedGradient(
                graphics,
                x + (w - barW) * 0.5f,
                y + 1.5f,
                barW,
                h - 3.0f,
                CornerRadii.uniform(4.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.34f * press),
                ColorMath.withAlphaF(theme.accentSecondary(), 0.34f * press)
            );
        }

        // Sleek horizontal spacebar indicator pill
        float indW = ColorMath.lerp(w * 0.36f, w * 0.54f, press);
        float indH = 2.4f;
        GlassRenderer.drawRoundedRect(
            graphics,
            x + (w - indW) * 0.5f,
            y + (h - indH) * 0.5f,
            indW,
            indH,
            CornerRadii.pill(indH),
            ColorMath.lerpArgb(ColorMath.withAlphaF(theme.textSecondary(), 0.72f), 0xFFFFFFFF, press),
            0,
            0.0f
        );
    }

    public BoolSetting showMouseButtonsSetting() {
        return showMouseButtons;
    }

    public BoolSetting showSpacebarSetting() {
        return showSpacebar;
    }

    public BoolSetting showCpsSetting() {
        return showCps;
    }

    public BoolSetting prismaticRippleSetting() {
        return prismaticRipple;
    }
}
