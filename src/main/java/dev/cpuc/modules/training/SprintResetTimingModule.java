package dev.cpuc.modules.training;

import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EntityAttackEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.KeyInputEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * Ultra-minimal Sprint-Reset &amp; Hit-Timing feedback pill.
 * <p>
 * Measures attack cooldown charge ({@code player.getAttackStrengthScale(0.0f) * 100%})
 * and tracks {@code W-tap} / {@code S-tap} sprint-reset timing within {@code ±140ms}
 * of landing a melee hit, fading out cleanly after 2.5s idle.
 */
public final class SprintResetTimingModule extends HudModule {
    public static final String ID = "sprint_reset_timing";

    public static final long PERFECT_WINDOW_MS = 140L;
    public static final long EARLY_LATE_WINDOW_MS = 320L;
    private static final int ROLLING_EFFICIENCY_WINDOW = 20;
    private static final float PILL_HEIGHT = 22.0f;

    public enum ResetRating {
        PERFECT_WTAP("PERFECT W-TAP", TrainingRenderSupport.COLOR_EMERALD),
        PERFECT_STAP("PERFECT S-TAP", TrainingRenderSupport.COLOR_EMERALD),
        EARLY("EARLY", TrainingRenderSupport.COLOR_AMBER),
        LATE("LATE", TrainingRenderSupport.COLOR_AMBER),
        NO_RESET("NO RESET", TrainingRenderSupport.COLOR_SLATE);

        private final String label;
        private final int color;

        ResetRating(String label, int color) {
            this.label = label;
            this.color = color;
        }

        public String label() { return label; }
        public int color() { return color; }
    }

    public record HitTimingSample(
        int cooldownPct,
        ResetRating rating,
        long deltaMs,
        long timestampMs
    ) {
    }

    private final TrainingStatsStore statsStore;
    private final LongSupplier clockMs;

    private final NumberSetting displayDurationSec;
    private final BoolSetting showEfficiencyPct;

    private final SpringFloat presenceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);

    // Movement & sprint transition tracking
    private boolean prevWDown = false;
    private boolean prevSDown = false;
    private boolean prevSprinting = false;
    private long lastWReleaseMs = -1L;
    private long lastSPressMs = -1L;
    private long lastSprintDropMs = -1L;

    // Pending post-hit sprint reset window (allows W-tap/S-tap up to +140ms / +320ms after hit)
    private boolean pendingPostHitCheck = false;
    private long pendingHitMs = -1L;
    private int pendingHitCooldownPct = 100;

    // Rolling cooldown efficiency
    private final Deque<Integer> recentCooldownPcts = new ArrayDeque<>();

    // Last displayed sample
    private HitTimingSample lastSample;
    private boolean bound = false;

    public SprintResetTimingModule() {
        this(TrainingStatsStore.getInstance(), System::currentTimeMillis);
    }

    public SprintResetTimingModule(TrainingStatsStore statsStore, LongSupplier clockMs) {
        super(
            ID,
            "Sprint Reset & Hit Timing",
            "Minimal hit-cooldown charge and W-tap / S-tap sprint-reset timing indicator (±140ms window).",
            Category.TRAINING,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 1.0f,
            0.0f, -72.0f,
            1.0f,
            188.0f, PILL_HEIGHT
        );
        this.statsStore = Objects.requireNonNull(statsStore, "statsStore");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");

        this.displayDurationSec = numberSetting("display_duration", "Idle Fade Delay", "How long the pill stays visible after a hit.", 2.5, 1.0, 6.0, 0.5, "s");
        this.showEfficiencyPct = boolSetting("show_efficiency", "Show Efficiency %", "Show rolling 20-hit attack cooldown efficiency percentage.", true);
    }

    public void bind(EventBus bus) {
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(EntityAttackEvent.class, this::onEntityAttack);
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
        bus.subscribe(KeyInputEvent.class, this::onKeyInput);
    }

    // -------------------------------------------------------------------------
    // Event Hooks
    // -------------------------------------------------------------------------

    private void onKeyInput(KeyInputEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this) || event.isScreenOpen()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.options == null) {
            return;
        }
        long now = clockMs.getAsLong();

        int upCode = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keyUp);
        boolean upMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keyUp);
        if (upCode >= 0 && upCode == event.getKeyCode() && upMouse == event.isMouse()) {
            if (event.getAction() == KeybindManager.ACTION_RELEASE) {
                onWReleased(now);
            } else if (event.getAction() == KeybindManager.ACTION_PRESS) {
                prevWDown = true;
            }
        }

        int downCode = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keyDown);
        boolean downMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keyDown);
        if (downCode >= 0 && downCode == event.getKeyCode() && downMouse == event.isMouse()) {
            if (event.getAction() == KeybindManager.ACTION_PRESS) {
                onSPressed(now);
            } else if (event.getAction() == KeybindManager.ACTION_RELEASE) {
                prevSDown = false;
            }
        }
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            pendingPostHitCheck = false;
            prevWDown = false;
            prevSDown = false;
            prevSprinting = false;
            return;
        }
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.options == null) {
            return;
        }
        LocalPlayer player = mc.player;
        long now = clockMs.getAsLong();
        recordMovementState(mc.options.keyUp.isDown(), mc.options.keyDown.isDown(), player.isSprinting(), now);
        evaluatePendingPostHit(now);
    }

    private void onEntityAttack(EntityAttackEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        if (!(event.target() instanceof LivingEntity)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        float charge = mc.player.getAttackStrengthScale(0.0f);
        recordHit(charge, clockMs.getAsLong());
    }

    // -------------------------------------------------------------------------
    // Pure-Java State Machine (Headless Testable)
    // -------------------------------------------------------------------------

    /**
     * Records live W-key, S-key, and sprinting transitions at {@code nowMs}.
     */
    public synchronized void recordMovementState(boolean wPressed, boolean sPressed, boolean sprinting, long nowMs) {
        if (prevWDown && !wPressed) {
            onWReleased(nowMs);
        }
        if (!prevSDown && sPressed) {
            onSPressed(nowMs);
        }
        if (prevSprinting && !sprinting) {
            onSprintDropped(nowMs);
        }
        prevWDown = wPressed;
        prevSDown = sPressed;
        prevSprinting = sprinting;
    }

    public synchronized void onWReleased(long nowMs) {
        this.prevWDown = false;
        this.lastWReleaseMs = nowMs;
        resolvePendingPostHitWithReset(nowMs, false);
    }

    public synchronized void onSPressed(long nowMs) {
        this.prevSDown = true;
        this.lastSPressMs = nowMs;
        resolvePendingPostHitWithReset(nowMs, true);
    }

    private void onSprintDropped(long nowMs) {
        this.lastSprintDropMs = nowMs;
        resolvePendingPostHitWithReset(nowMs, false);
    }

    /**
     * Evaluates a landed melee hit with attack cooldown scale {@code [0..1]} at {@code nowMs}.
     */
    public synchronized HitTimingSample recordHit(float attackStrengthScale, long nowMs) {
        int pct = Math.max(0, Math.min(100, Math.round(attackStrengthScale * 100.0f)));
        recentCooldownPcts.addLast(pct);
        while (recentCooldownPcts.size() > ROLLING_EFFICIENCY_WINDOW) {
            recentCooldownPcts.removeFirst();
        }
        if (recentCooldownPcts.size() >= 3) {
            statsStore.recordHitTimingPct(getRollingCooldownEfficiencyPct());
        }

        // Check pre-hit sprint reset signals (W release, S press, or sprint drop right before hit)
        long sinceW = lastWReleaseMs > 0L ? (nowMs - lastWReleaseMs) : Long.MAX_VALUE;
        long sinceS = lastSPressMs > 0L ? (nowMs - lastSPressMs) : Long.MAX_VALUE;
        long sinceSprintDrop = lastSprintDropMs > 0L ? (nowMs - lastSprintDropMs) : Long.MAX_VALUE;

        ResetRating rating;
        long deltaMs = 0L;
        boolean needPostWindow = false;

        if (sinceS >= 0L && sinceS <= PERFECT_WINDOW_MS) {
            rating = ResetRating.PERFECT_STAP;
            deltaMs = -sinceS;
        } else if ((sinceW >= 0L && sinceW <= PERFECT_WINDOW_MS) || (sinceSprintDrop >= 0L && sinceSprintDrop <= PERFECT_WINDOW_MS)) {
            rating = ResetRating.PERFECT_WTAP;
            deltaMs = -Math.min(sinceW, sinceSprintDrop);
        } else if (sinceW > PERFECT_WINDOW_MS && sinceW <= EARLY_LATE_WINDOW_MS) {
            rating = ResetRating.EARLY;
            deltaMs = -sinceW;
            needPostWindow = true; // Still allow a crisp post-hit reset to upgrade
        } else if (sinceS > PERFECT_WINDOW_MS && sinceS <= EARLY_LATE_WINDOW_MS) {
            rating = ResetRating.EARLY;
            deltaMs = -sinceS;
            needPostWindow = true;
        } else if (pct < 88) {
            rating = ResetRating.EARLY;
            deltaMs = 0L;
            needPostWindow = true;
        } else {
            rating = ResetRating.NO_RESET;
            deltaMs = 0L;
            needPostWindow = true;
        }

        this.pendingPostHitCheck = needPostWindow;
        this.pendingHitMs = needPostWindow ? nowMs : -1L;
        this.pendingHitCooldownPct = pct;

        this.lastSample = new HitTimingSample(pct, rating, deltaMs, nowMs);
        return this.lastSample;
    }

    private void resolvePendingPostHitWithReset(long resetNowMs, boolean isSTap) {
        if (!pendingPostHitCheck || pendingHitMs <= 0L) {
            return;
        }
        long afterHitMs = resetNowMs - pendingHitMs;
        if (afterHitMs < 0L) {
            return;
        }
        if (afterHitMs <= PERFECT_WINDOW_MS) {
            ResetRating upgraded = isSTap ? ResetRating.PERFECT_STAP : ResetRating.PERFECT_WTAP;
            this.lastSample = new HitTimingSample(pendingHitCooldownPct, upgraded, afterHitMs, resetNowMs);
            this.pendingPostHitCheck = false;
            this.pendingHitMs = -1L;
        } else if (afterHitMs <= EARLY_LATE_WINDOW_MS) {
            this.lastSample = new HitTimingSample(pendingHitCooldownPct, ResetRating.LATE, afterHitMs, resetNowMs);
            this.pendingPostHitCheck = false;
            this.pendingHitMs = -1L;
        } else {
            this.pendingPostHitCheck = false;
            this.pendingHitMs = -1L;
        }
    }

    public synchronized void evaluatePendingPostHit(long nowMs) {
        if (pendingPostHitCheck && pendingHitMs > 0L && (nowMs - pendingHitMs) > EARLY_LATE_WINDOW_MS) {
            pendingPostHitCheck = false;
            pendingHitMs = -1L;
        }
    }

    public synchronized double getRollingCooldownEfficiencyPct() {
        if (recentCooldownPcts.isEmpty()) {
            return 0.0;
        }
        int sum = 0;
        for (int v : recentCooldownPcts) {
            sum += v;
        }
        return Math.round(((double) sum / recentCooldownPcts.size()) * 10.0) / 10.0;
    }

    public synchronized HitTimingSample getLastSample() {
        return lastSample;
    }

    public synchronized ResetRating getLastRating() {
        return lastSample != null ? lastSample.rating() : ResetRating.NO_RESET;
    }

    public synchronized int getLastCooldownPct() {
        return lastSample != null ? lastSample.cooldownPct() : 0;
    }

    // -------------------------------------------------------------------------
    // HUD Rendering
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = TrainingRenderSupport.frameDelta();
        long nowMs = clockMs.getAsLong();
        long visibleMs = Math.round(displayDurationSec.getDouble() * 1_000.0);

        HitTimingSample sample;
        double effPct;
        float fadeAlpha;

        if (previewMode) {
            sample = new HitTimingSample(99, ResetRating.PERFECT_WTAP, 42L, nowMs);
            effPct = 97.4;
            fadeAlpha = 1.0f;
        } else {
            synchronized (this) {
                sample = this.lastSample;
                effPct = getRollingCooldownEfficiencyPct();
            }
            if (sample == null) {
                fadeAlpha = 0.0f;
            } else {
                long age = nowMs - sample.timestampMs();
                if (age < 0L || age > visibleMs) {
                    fadeAlpha = 0.0f;
                } else {
                    float frac = (float) age / Math.max(1.0f, (float) visibleMs);
                    fadeAlpha = frac > 0.78f ? ColorMath.clamp(1.0f - (frac - 0.78f) / 0.22f, 0.0f, 1.0f) : 1.0f;
                }
            }
        }

        presenceSpring.setTarget(fadeAlpha > 0.01f ? 1.0f : 0.0f);
        float presence = ColorMath.clamp(presenceSpring.update(dt), 0.0f, 1.0f);

        ResetRating rating = sample != null ? sample.rating() : ResetRating.PERFECT_WTAP;
        int chargePct = sample != null ? sample.cooldownPct() : 99;
        String mainText = chargePct + "% • " + rating.label();
        String effText = (showEfficiencyPct.isEnabled() && effPct > 0.0)
            ? String.format("%.0f%% AVG", effPct)
            : "";

        float mainW = CpucFonts.width(CpucFonts.Face.MONO, mainText);
        float effW = effText.isEmpty() ? 0.0f : CpucFonts.width(CpucFonts.Face.MONO, effText);
        float pillW = Math.max(132.0f, 16.0f + mainW + (effW > 0.0f ? (10.0f + effW) : 0.0f) + 10.0f);
        TrainingRenderSupport.updateSize(this, pillW, PILL_HEIGHT);

        float alpha = previewMode ? 1.0f : (presence * fadeAlpha);
        if (alpha <= 0.02f) {
            return;
        }

        Theme theme = TrainingRenderSupport.theme();
        GlassStyle style = TrainingRenderSupport.glassStyle();
        CornerRadii radii = TrainingRenderSupport.cornerRadii(this);
        int accent = rating.color();

        TrainingRenderSupport.beginTransform(graphics, this);
        try {
            GlassRenderer.drawGlassPanel(
                graphics,
                0.0f, 0.0f, pillW, PILL_HEIGHT,
                radii,
                style.withGlassOpacity(style.glassOpacity() * alpha),
                0.45f,
                rating == ResetRating.PERFECT_WTAP || rating == ResetRating.PERFECT_STAP ? 0.36f : 0.16f
            );

            GlassRenderer.drawRoundedRect(
                graphics,
                0.0f, 0.0f, pillW, PILL_HEIGHT,
                radii,
                0,
                ColorMath.withAlphaF(accent, 0.55f * alpha),
                0.9f
            );

            // Status dot
            GlassRenderer.drawCircle(
                graphics,
                9.5f, PILL_HEIGHT * 0.5f, 3.0f,
                ColorMath.withAlphaF(accent, alpha),
                0, 0.0f
            );

            int textY = Math.round((PILL_HEIGHT - CpucFonts.lineHeight()) * 0.5f) + 1;
            CpucFonts.drawMono(graphics, mainText, 16, textY, ColorMath.withAlphaF(accent, alpha));

            if (!effText.isEmpty()) {
                CpucFonts.drawMono(
                    graphics,
                    effText,
                    Math.round(pillW - effW - 8.0f),
                    textY,
                    ColorMath.withAlphaF(theme.textSecondary(), alpha * 0.90f)
                );
            }
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    public NumberSetting displayDurationSecSetting() { return displayDurationSec; }
    public BoolSetting showEfficiencyPctSetting() { return showEfficiencyPct; }
}
