package dev.cpuc.modules.hud.ext;

import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EntityAttackEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;

import java.util.Locale;

/**
 * Compact frosted-glass Attack Reach &amp; Combo Streak HUD badge.
 * Subscribes to {@link EntityAttackEvent} for live reach &amp; hit streak tracking,
 * resets the active combo when the local player takes damage or decays out of combat,
 * and plays a tactile {@link SpringFloat} pop accent on every landed hit.
 */
public final class AttackReachComboHudModule extends HudModule {
    private static final float BADGE_HEIGHT = 24.0f;
    private static final long MIN_COMBO_STEP_MS = 140L;

    private final BoolSetting showReach;
    private final BoolSetting showCombo;
    private final NumberSetting decaySeconds;
    private final BoolSetting onlyInCombat;

    private final SpringFloat hitPopSpring = SpringFloat.create(SpringFloat.Preset.BOUNCY, 0.0f);
    private final SpringFloat hitGlowSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat visibilitySpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 1.0f);

    private double lastReachBlocks = 0.0;
    private int comboStreak = 0;
    private int lastTargetEntityId = Integer.MIN_VALUE;
    private long lastHitMs = 0L;
    private long lastComboStepMs = 0L;
    private int lastPlayerHurtTime = 0;

    public AttackReachComboHudModule() {
        super(
            "attack_reach_combo",
            "Reach & Combo",
            "Compact glass badge showing last attack reach distance and active combo streak with spring hit-pop accent.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 1.0f,
            0.0f, -56.0f,
            0.80f,
            122.0f, BADGE_HEIGHT
        );

        this.showReach = boolSetting("show_reach", "Show Reach", "Display last attack reach distance in blocks.", true);
        this.showCombo = boolSetting("show_combo", "Show Combo", "Display active unbroken hit streak counter.", true);
        this.decaySeconds = numberSetting("decay_seconds", "Combo Decay", "Seconds without landing a hit before combo resets.", 4.5, 1.5, 10.0, 0.5, "s");
        this.onlyInCombat = boolSetting("only_in_combat", "Only In Combat", "Hide the badge automatically while outside combat.", false);
    }

    public void bind(EventBus bus) {
        bus.subscribe(EntityAttackEvent.class, this::onEntityAttack);
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
    }

    public void onEntityAttack(EntityAttackEvent event) {
        if (event == null) {
            return;
        }
        long now = event.timestampMs() > 0L ? event.timestampMs() : System.currentTimeMillis();
        long decayMs = Math.round(decaySeconds.getDouble() * 1000.0);

        double reach = event.reachDistance();
        if (Double.isFinite(reach) && reach > 0.0) {
            this.lastReachBlocks = Math.min(reach, 9.99);
        }

        boolean expired = lastHitMs == 0L || (now - lastHitMs) > decayMs;
        if (expired || event.targetEntityId() != lastTargetEntityId) {
            comboStreak = 1;
            lastTargetEntityId = event.targetEntityId();
            lastComboStepMs = now;
        } else if ((now - lastComboStepMs) >= MIN_COMBO_STEP_MS) {
            comboStreak++;
            lastComboStepMs = now;
        }
        lastHitMs = now;

        // Tactile spring pop + luminous rim pulse on landed hit
        hitPopSpring.setTarget(0.0f);
        hitPopSpring.impulse(10.5f);
        hitGlowSpring.snapTo(1.0f);
        hitGlowSpring.setTarget(0.0f);
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            resetCombatState();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            resetCombatState();
            return;
        }

        int hurtTime = mc.player.hurtTime;
        if (hurtTime > lastPlayerHurtTime && comboStreak > 0) {
            // Player took damage — reset unbroken combo streak
            comboStreak = 0;
            lastTargetEntityId = Integer.MIN_VALUE;
        }
        lastPlayerHurtTime = hurtTime;

        long decayMs = Math.round(decaySeconds.getDouble() * 1000.0);
        if (comboStreak > 0 && lastHitMs > 0L && (System.currentTimeMillis() - lastHitMs) > decayMs) {
            comboStreak = 0;
            lastTargetEntityId = Integer.MIN_VALUE;
        }
    }

    public void resetCombatState() {
        this.lastReachBlocks = 0.0;
        this.comboStreak = 0;
        this.lastTargetEntityId = Integer.MIN_VALUE;
        this.lastHitMs = 0L;
        this.lastComboStepMs = 0L;
        this.lastPlayerHurtTime = 0;
    }

    public int getComboStreak() {
        return comboStreak;
    }

    public double getLastReachBlocks() {
        return lastReachBlocks;
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        boolean reachOn = showReach.isEnabled();
        boolean comboOn = showCombo.isEnabled();
        if (!reachOn && !comboOn) {
            reachOn = true;
        }

        float dt = ExtHudSupport.frameDelta();
        float pop = hitPopSpring.update(dt);
        float glow = ColorMath.clamp(hitGlowSpring.update(dt), 0.0f, 1.0f);

        long now = System.currentTimeMillis();
        long decayMs = Math.round(decaySeconds.getDouble() * 1000.0);
        boolean combatActive = previewMode || (lastHitMs > 0L && (now - lastHitMs) <= decayMs);

        visibilitySpring.setTarget((previewMode || !onlyInCombat.isEnabled() || combatActive) ? 1.0f : 0.0f);
        float vis = ColorMath.clamp(visibilitySpring.update(dt), 0.0f, 1.0f);
        if (!previewMode && vis <= 0.02f) {
            return;
        }

        double displayReach = previewMode ? 2.84 : (combatActive ? lastReachBlocks : 0.0);
        int displayCombo = previewMode ? 4 : (combatActive ? comboStreak : 0);

        String reachText = String.format(Locale.ROOT, "%.2fb", displayReach);
        String comboCountText = displayCombo + "x";
        String comboLabel = "COMBO";

        float reachScale = 0.88f;
        float comboNumScale = 0.90f;
        float kickerScale = 0.64f;

        float padX = 9.0f;
        float sectionGap = 8.0f;
        float totalW = padX * 2.0f;

        float reachSectionW = 0.0f;
        if (reachOn) {
            reachSectionW = 8.0f + CpucFonts.scaledWidth(CpucFonts.Face.MONO, reachText, reachScale);
            totalW += reachSectionW;
        }

        float comboSectionW = 0.0f;
        if (comboOn) {
            float numW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, comboCountText, comboNumScale);
            float lblW = CpucFonts.kickerWidth(comboLabel, kickerScale);
            comboSectionW = numW + 4.0f + lblW;
            if (reachOn) {
                totalW += sectionGap * 2.0f + 1.0f;
            }
            totalW += comboSectionW;
        }

        float w = Math.max(62.0f, totalW);
        float h = BADGE_HEIGHT;
        ExtHudSupport.updateSize(this, w, h);

        Theme theme = ExtHudSupport.theme();
        float popScale = 1.0f + ColorMath.clamp(pop * 0.08f, -0.04f, 0.14f);
        float accentGlow = ColorMath.clamp(
            (displayCombo >= 3 ? 0.24f : 0.08f) + glow * 0.55f,
            0.0f,
            0.85f
        );

        ExtHudSupport.beginTransform(graphics, this);
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        if (Math.abs(popScale - 1.0f) > 0.001f || vis < 0.99f) {
            float s = popScale * (0.92f + 0.08f * vis);
            pose.translate(w * 0.5f, h * 0.5f);
            pose.scale(s, s);
            pose.translate(-w * 0.5f, -h * 0.5f);
        }

        ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.48f, accentGlow);

        // Luminous left accent strip when on an active streak
        if (displayCombo >= 2 || glow > 0.05f) {
            int stripColor = displayCombo >= 5
                ? ExtHudSupport.COLOR_GOLD
                : ColorMath.lerpArgb(theme.accentPrimary(), theme.accentSecondary(), 0.35f);
            GlassRenderer.drawRoundedRect(
                graphics,
                2.0f,
                5.0f,
                2.0f,
                h - 10.0f,
                1.0f,
                ColorMath.withAlphaF(stripColor, (0.55f + 0.45f * glow) * vis)
            );
        }

        float cursorX = padX;
        float textCenterY = (h - CpucFonts.lineHeight() * reachScale) * 0.5f + 0.5f;

        if (reachOn) {
            int dotCol = combatActive
                ? ColorMath.lerpArgb(theme.accentPrimary(), 0xFFFFFFFF, glow * 0.45f)
                : ColorMath.withAlphaF(theme.textSecondary(), 0.55f);
            GlassRenderer.drawDiamondAccent(graphics, cursorX + 2.5f, h * 0.5f, 4.4f, ColorMath.withAlphaF(dotCol, vis));

            int reachCol = combatActive
                ? ColorMath.lerpArgb(theme.textPrimary(), theme.accentPrimary(), glow * 0.35f)
                : ColorMath.withAlphaF(theme.textSecondary(), 0.78f);
            CpucFonts.drawScaled(
                graphics,
                CpucFonts.Face.MONO,
                reachText,
                cursorX + 8.0f,
                textCenterY,
                reachScale,
                ColorMath.withAlphaF(reachCol, vis),
                false
            );
            cursorX += reachSectionW;
        }

        if (reachOn && comboOn) {
            cursorX += sectionGap;
            ExtHudSupport.drawHairlineDivider(graphics, cursorX, 5.5f, h - 11.0f);
            cursorX += 1.0f + sectionGap;
        }

        if (comboOn) {
            int streakColor;
            if (displayCombo >= 5) {
                streakColor = ColorMath.lerpArgb(ExtHudSupport.COLOR_GOLD, 0xFFFFFFFF, glow * 0.35f);
            } else if (displayCombo >= 2) {
                streakColor = ColorMath.lerpArgb(theme.accentPrimary(), theme.accentSecondary(), 0.25f);
            } else if (displayCombo == 1) {
                streakColor = theme.textPrimary();
            } else {
                streakColor = ColorMath.withAlphaF(theme.textSecondary(), 0.72f);
            }

            float numY = (h - CpucFonts.lineHeight() * comboNumScale) * 0.5f + 0.5f;
            CpucFonts.drawScaled(
                graphics,
                CpucFonts.Face.MONO,
                comboCountText,
                cursorX,
                numY,
                comboNumScale,
                ColorMath.withAlphaF(streakColor, vis),
                false
            );
            float numW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, comboCountText, comboNumScale);
            float kickerY = (h - CpucFonts.lineHeight() * kickerScale) * 0.5f + 0.6f;
            int kickerCol = ColorMath.lerpArgb(theme.textSecondary(), streakColor, displayCombo >= 2 ? 0.30f : 0.0f);
            CpucFonts.drawKicker(
                graphics,
                comboLabel,
                cursorX + numW + 4.0f,
                kickerY,
                ColorMath.withAlphaF(kickerCol, 0.88f * vis),
                kickerScale
            );
        }

        pose.popMatrix();
        ExtHudSupport.endTransform(graphics);
    }
}
