package dev.cpuc.modules.camera;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Input;
import org.joml.Matrix3x2fStack;

/**
 * Persistent Toggle Sprint & Toggle Sneak with optional Creative/Spectator fly-speed
 * multiplier and a minimal frosted-glass HUD status pill that supports Magnetic Snap
 * Corner Merging.
 */
public final class ToggleSprintModule extends HudModule {
    public static final String ID = "toggle_sprint";
    private static final float VANILLA_FLY_SPEED = 0.05f;

    private final BoolSetting toggleSprint;
    private final BoolSetting toggleSneak;
    private final BoolSetting sprintDefaultOn;
    private final BoolSetting creativeFlyBoost;
    private final NumberSetting flySpeedMultiplier;
    private final BoolSetting showStatusPill;
    private final BoolSetting hideWhenIdle;

    private boolean sprintToggled = true;
    private boolean sneakToggled = false;
    private boolean prevSprintKeyDown = false;
    private boolean prevSneakKeyDown = false;
    private boolean flySpeedModified = false;

    public ToggleSprintModule() {
        super(
            ID,
            "Toggle Sprint",
            "Persistent Toggle Sprint & Toggle Sneak with optional Creative/Spectator fly boost and compact glass status pill.",
            Category.CAMERA,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f,
            1.0f,
            0.0f,
            -28.0f,
            0.80f,
            116.0f,
            20.0f
        );

        this.toggleSprint = boolSetting("toggle_sprint", "Toggle Sprint", "Keep sprinting active without holding your sprint key.", true);
        this.toggleSneak = boolSetting("toggle_sneak", "Toggle Sneak", "Toggle sneaking on/off by tapping your sneak key.", false);
        this.sprintDefaultOn = boolSetting("sprint_default_on", "Start Toggled On", "Begin sessions with Toggle Sprint already engaged.", true);
        this.creativeFlyBoost = boolSetting(
            "creative_fly_boost",
            "Creative Fly Boost",
            "Multiply flight speed strictly in Creative or Spectator mode.",
            false
        );
        this.flySpeedMultiplier = numberSetting(
            "fly_speed_multiplier",
            "Fly Speed",
            "Flight speed multiplier applied only in Creative or Spectator mode.",
            1.5, 1.0, 4.0, 0.25, "x"
        );
        this.showStatusPill = boolSetting("show_status_pill", "Show Status Pill", "Display a minimal frosted-glass sprint/sneak indicator.", true);
        this.hideWhenIdle = boolSetting("hide_when_idle", "Hide When Idle", "Hide the status pill when neither sprint, sneak, nor fly boost is active.", false);

        this.sprintToggled = sprintDefaultOn.get();
    }

    @Override
    public void onEnable() {
        this.sprintToggled = sprintDefaultOn.get();
        this.sneakToggled = false;
    }

    @Override
    public void onDisable() {
        this.sneakToggled = false;
        restoreVanillaFlySpeed();
    }

    public boolean isActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    /**
     * Called from {@code PlayerKeyboardInputMixin} at the tail of {@code KeyboardInput.tick()}.
     */
    public Input processPlayerInput(Input rawInput) {
        if (!isActive() || rawInput == null) {
            prevSprintKeyDown = false;
            prevSneakKeyDown = false;
            return rawInput;
        }

        Minecraft mc = Minecraft.getInstance();
        boolean screenOpen = mc != null && mc.gui != null && mc.gui.screen() != null;
        boolean sprintKeyDown = !screenOpen && rawInput.sprint();
        boolean sneakKeyDown = !screenOpen && rawInput.shift();

        // Detect rising edge of Sprint key to toggle persistent sprint state
        if (toggleSprint.get()) {
            if (sprintKeyDown && !prevSprintKeyDown) {
                sprintToggled = !sprintToggled;
            }
        } else {
            sprintToggled = false;
        }
        prevSprintKeyDown = sprintKeyDown;

        // Detect rising edge of Sneak key to toggle persistent sneak state
        if (toggleSneak.get()) {
            if (sneakKeyDown && !prevSneakKeyDown) {
                sneakToggled = !sneakToggled;
            }
        } else {
            sneakToggled = false;
        }
        prevSneakKeyDown = sneakKeyDown;

        // Disable toggled sneak automatically if flying (so descending isn't stuck)
        boolean isFlying = mc != null && mc.player != null && mc.player.getAbilities().flying;
        boolean effectiveSneak = rawInput.shift() || (toggleSneak.get() && sneakToggled && !isFlying && !screenOpen);
        boolean effectiveSprint = rawInput.sprint() || (toggleSprint.get() && sprintToggled && !screenOpen);

        if (effectiveSneak == rawInput.shift() && effectiveSprint == rawInput.sprint()) {
            return rawInput;
        }
        return new Input(
            rawInput.forward(),
            rawInput.backward(),
            rawInput.left(),
            rawInput.right(),
            rawInput.jump(),
            effectiveSneak,
            effectiveSprint
        );
    }

    /**
     * Applies Creative/Spectator-only fly speed multiplier cleanly on client tick,
     * and restores vanilla speed immediately outside Creative/Spectator or when disabled.
     */
    public void onClientTick(ClientTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || !event.inWorld()) {
            flySpeedModified = false;
            return;
        }

        LocalPlayer player = mc.player;
        Abilities abilities = player.getAbilities();
        boolean allowedGameMode = player.isCreative() || player.isSpectator();

        if (isActive() && creativeFlyBoost.get() && allowedGameMode) {
            float mult = flySpeedMultiplier.getFloat();
            float desired = VANILLA_FLY_SPEED * mult;
            if (Math.abs(abilities.getFlyingSpeed() - desired) > 0.0005f) {
                abilities.setFlyingSpeed(desired);
            }
            flySpeedModified = true;
        } else if (flySpeedModified) {
            abilities.setFlyingSpeed(VANILLA_FLY_SPEED);
            flySpeedModified = false;
        }
    }

    private void restoreVanillaFlySpeed() {
        if (!flySpeedModified) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            mc.player.getAbilities().setFlyingSpeed(VANILLA_FLY_SPEED);
        }
        flySpeedModified = false;
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        CpucClient cpuc = CpucClient.getInstance();
        Minecraft mc = Minecraft.getInstance();
        if (cpuc == null || mc == null) {
            return;
        }
        if (!previewMode && (!showStatusPill.get() || (mc.gui != null && mc.gui.hud != null && mc.gui.hud.isHidden()))) {
            return;
        }

        String statusText;
        boolean highlighted;
        if (previewMode) {
            statusText = "SPRINT [TOGGLED]";
            highlighted = true;
        } else {
            LocalPlayer player = mc.player;
            if (player == null) {
                return;
            }
            boolean creativeFly = creativeFlyBoost.get()
                && (player.isCreative() || player.isSpectator())
                && player.getAbilities().flying;
            boolean sneakingToggled = toggleSneak.get() && sneakToggled && !player.getAbilities().flying;
            boolean sneakingHeld = player.isShiftKeyDown() && !sneakingToggled;
            boolean sprintingToggled = toggleSprint.get() && sprintToggled;
            boolean sprintingHeld = mc.options.keySprint.isDown() && !sprintingToggled;

            if (creativeFly) {
                statusText = String.format("FLY [%.2fx]", flySpeedMultiplier.getFloat());
                highlighted = true;
            } else if (sneakingToggled) {
                statusText = "SNEAK [TOGGLED]";
                highlighted = true;
            } else if (sneakingHeld) {
                statusText = "SNEAK [HELD]";
                highlighted = true;
            } else if (sprintingToggled) {
                statusText = "SPRINT [TOGGLED]";
                highlighted = true;
            } else if (sprintingHeld) {
                statusText = "SPRINT [HELD]";
                highlighted = true;
            } else {
                if (hideWhenIdle.get()) {
                    return;
                }
                statusText = "SPRINT [OFF]";
                highlighted = false;
            }
        }

        float textScale = 0.82f;
        float textW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, statusText, textScale);
        float textH = CpucFonts.lineHeight() * textScale;
        float padX = 8.0f;
        float padY = 5.0f;
        float dotSpace = 9.0f;
        float boxW = Math.max(76.0f, padX * 2.0f + dotSpace + textW);
        float boxH = Math.max(18.0f, padY * 2.0f + textH);
        setSize(boxW, boxH);

        int screenW = graphics.guiWidth();
        int screenH = graphics.guiHeight();
        float x = resolveScreenX(screenW);
        float y = resolveScreenY(screenH);
        float sc = getScale();

        Theme theme = cpuc.themeManager().getRenderedTheme();
        GlassStyle style = CpucClient.toGlassStyle(theme);
        CornerRadii radii = cpuc.cornerRadii(this);

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(sc, sc);

        GlassRenderer.drawGlassPanel(
            graphics,
            0.0f,
            0.0f,
            boxW,
            boxH,
            radii,
            style,
            0.42f,
            highlighted ? 0.22f : 0.0f
        );

        int dotCol = highlighted ? theme.accentPrimary() : theme.textMuted();
        GlassRenderer.drawDiamondAccent(graphics, padX + 2.5f, boxH * 0.5f, 4.4f, dotCol);

        int labelCol = highlighted ? theme.textPrimary() : theme.textSecondary();
        float textY = (boxH - textH) * 0.5f + 0.5f;
        CpucFonts.drawScaled(graphics, CpucFonts.Face.MONO, statusText, padX + dotSpace, textY, textScale, labelCol, false);

        pose.popMatrix();
    }

    public boolean isSprintToggled() {
        return sprintToggled;
    }

    public boolean isSneakToggled() {
        return sneakToggled;
    }

    public BoolSetting toggleSprint() {
        return toggleSprint;
    }

    public BoolSetting toggleSneak() {
        return toggleSneak;
    }

    public BoolSetting creativeFlyBoost() {
        return creativeFlyBoost;
    }

    public NumberSetting flySpeedMultiplier() {
        return flySpeedMultiplier;
    }

    public BoolSetting showStatusPill() {
        return showStatusPill;
    }
}
