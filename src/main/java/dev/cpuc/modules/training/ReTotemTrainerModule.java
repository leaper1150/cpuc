package dev.cpuc.modules.training;

import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.KeyInputEvent;
import dev.cpuc.core.event.TotemPopEvent;
import dev.cpuc.core.input.KeybindManager;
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
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Live Re-Totem Stopwatch &amp; Simulated Reflex Flash Drill.
 * <ul>
 *   <li><b>Live Fight Mode</b>: Subscribes to {@link TotemPopEvent} for the local player,
 *       starts a nanosecond stopwatch, and records exact ms when {@code Items.TOTEM_OF_UNDYING}
 *       returns to offhand with letter grade ({@code S+ <150ms}, {@code S <220ms},
 *       {@code A <320ms}, {@code B >=320ms}).</li>
 *   <li><b>Simulated Reflex Flash Drill</b>: Waits a randomized {@code 1.5s–4.2s} delay,
 *       triggers a crisp crimson edge flash + sound cue ({@code RE-TOTEM!}), and times
 *       how fast you swap to a Totem slot and/or press offhand swap ({@code F}).</li>
 * </ul>
 */
public final class ReTotemTrainerModule extends HudModule {
    public static final String ID = "retotem_trainer";

    public static final long MIN_DRILL_DELAY_MS = 1_500L;
    public static final long MAX_DRILL_DELAY_MS = 4_200L;
    private static final long LIVE_TIMEOUT_NS = 3_500_000_000L;
    private static final long PILL_VISIBLE_NS = 4_500_000_000L;
    private static final long DRILL_BREATHER_NS = 1_200_000_000L;
    private static final int ROLLING_WINDOW = 10;
    private static final float PILL_HEIGHT = 24.0f;

    public enum DrillState {
        IDLE,
        ARMED,
        TRIGGERED
    }

    private final TrainingStatsStore statsStore;
    private final LongSupplier nanoClock;

    private final BoolSetting soundCue;
    private final BoolSetting edgeFlash;
    private final BoolSetting autoRepeatDrill;
    private final KeybindSetting flashDrillKey;

    private final SpringFloat presenceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat flashEdgeSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    // Live fight stopwatch state
    private long livePopStartNanos = -1L;

    // Simulated Reflex Flash Drill state
    private DrillState drillState = DrillState.IDLE;
    private long drillNextTriggerNanos = -1L;
    private long drillTriggeredAtNanos = -1L;
    private int drillSelectedSlotAtTrigger = -1;
    private int drillRepCount = 0;

    // Rolling results & display state
    private final Deque<Long> recentReTotemsMs = new ArrayDeque<>();
    private long lastReTotemMs = -1L;
    private boolean lastWasPb = false;
    private long lastResultDisplayNanos = -1L;

    private boolean bound = false;

    public ReTotemTrainerModule() {
        this(TrainingStatsStore.getInstance(), System::nanoTime);
    }

    public ReTotemTrainerModule(TrainingStatsStore statsStore, LongSupplier nanoClock) {
        super(
            ID,
            "Re-Totem Trainer",
            "Live offhand re-totem speed stopwatch with grades (S+/S/A/B) plus Simulated Reflex Flash Drill.",
            Category.TRAINING,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.0f,
            0.0f, 54.0f,
            1.0f,
            172.0f, PILL_HEIGHT
        );
        this.statsStore = Objects.requireNonNull(statsStore, "statsStore");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");

        this.soundCue = boolSetting("sound_cue", "Sound Cues", "Play audio alert on Reflex Drill flash and completion.", true);
        this.edgeFlash = boolSetting("edge_flash", "Crimson Edge Flash", "Render a crisp crimson screen edge pulse during Reflex Flash Drill.", true);
        this.autoRepeatDrill = boolSetting("auto_repeat", "Auto-Repeat Drill", "Automatically arm the next randomized reflex flash after each rep.", true);
        this.flashDrillKey = register(new KeybindSetting(
            "flash_drill_key",
            "Flash Drill Keybind",
            "Start or stop the Simulated Re-Totem Reflex Flash Drill.",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE
        ));
    }

    public void bind(EventBus bus) {
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(TotemPopEvent.class, this::onTotemPop);
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
        bus.subscribe(KeyInputEvent.class, this::onKeyInput);
    }

    // -------------------------------------------------------------------------
    // Public Control API (ClickGUI Training Lab + Keybind + Tests)
    // -------------------------------------------------------------------------

    public synchronized void startFlashDrill() {
        if (!isEnabled()) {
            setEnabled(true);
        }
        armNextFlash(nanoClock.getAsLong(), 0L);
    }

    public synchronized void stopFlashDrill() {
        this.drillState = DrillState.IDLE;
        this.drillNextTriggerNanos = -1L;
        this.drillTriggeredAtNanos = -1L;
        this.flashEdgeSpring.setTarget(0.0f);
    }

    public synchronized boolean isDrillActive() {
        return drillState != DrillState.IDLE;
    }

    public synchronized DrillState getDrillState() {
        return drillState;
    }

    /**
     * Pure-Java grade rubric: {@code S+ <150ms}, {@code S <220ms}, {@code A <320ms}, {@code B >=320ms}.
     */
    public static String gradeForMs(long ms) {
        if (ms < 150L) {
            return "S+";
        }
        if (ms < 220L) {
            return "S";
        }
        if (ms < 320L) {
            return "A";
        }
        return "B";
    }

    public static int gradeColor(String grade) {
        if ("S+".equals(grade)) {
            return TrainingRenderSupport.COLOR_GOLD;
        }
        if ("S".equals(grade)) {
            return TrainingRenderSupport.COLOR_EMERALD;
        }
        if ("A".equals(grade)) {
            return TrainingRenderSupport.COLOR_CYAN;
        }
        return TrainingRenderSupport.COLOR_AMBER;
    }

    // -------------------------------------------------------------------------
    // Event Handlers & Pure-Java State Machine
    // -------------------------------------------------------------------------

    private void onTotemPop(TotemPopEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        if (!event.isLocalPlayer()) {
            return;
        }
        onLocalTotemPop(nanoClock.getAsLong());
    }

    public synchronized void onLocalTotemPop(long nowNanos) {
        this.livePopStartNanos = nowNanos;
    }

    /**
     * Pure-Java completion check for live fight mode.
     *
     * @return completed re-totem time in ms, or {@code -1L} if still waiting / idle
     */
    public synchronized long pollLiveOffhand(boolean hasTotemInOffhand, long nowNanos) {
        if (livePopStartNanos <= 0L) {
            return -1L;
        }
        long elapsedNs = nowNanos - livePopStartNanos;
        if (elapsedNs > LIVE_TIMEOUT_NS) {
            livePopStartNanos = -1L;
            return -1L;
        }
        if (!hasTotemInOffhand) {
            return -1L;
        }
        livePopStartNanos = -1L;
        long ms = Math.max(1L, Math.round(elapsedNs / 1_000_000.0));
        recordResult(ms, nowNanos);
        return ms;
    }

    private void onKeyInput(KeyInputEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)
            || event.isScreenOpen()
            || event.getAction() != KeybindManager.ACTION_PRESS) {
            return;
        }

        // Toggle flash drill via dedicated keybind
        if (flashDrillKey.isBound() && flashDrillKey.getKeyCode() == event.getKeyCode()) {
            if (isDrillActive()) {
                stopFlashDrill();
            } else {
                startFlashDrill();
            }
            return;
        }

        // Sub-tick reaction capture during TRIGGERED drill state
        if (getDrillState() != DrillState.TRIGGERED) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.options == null || mc.player == null) {
            return;
        }

        int swapCode = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keySwapOffhand);
        boolean swapMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keySwapOffhand);
        if (swapCode >= 0 && swapCode == event.getKeyCode() && swapMouse == event.isMouse()) {
            completeDrillRep(nanoClock.getAsLong());
            return;
        }

        // Also detect pressing a hotbar key bound to a slot that contains a Totem of Undying
        if (mc.options.keyHotbarSlots != null) {
            int len = Math.min(9, mc.options.keyHotbarSlots.length);
            for (int slot = 0; slot < len; slot++) {
                int code = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keyHotbarSlots[slot]);
                boolean isMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keyHotbarSlots[slot]);
                if (code >= 0 && code == event.getKeyCode() && isMouse == event.isMouse()) {
                    ItemStack stack = mc.player.getInventory().getItem(slot);
                    if (stack.is(Items.TOTEM_OF_UNDYING)) {
                        completeDrillRep(nanoClock.getAsLong());
                        return;
                    }
                }
            }
        }
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            livePopStartNanos = -1L;
            if (isDrillActive()) {
                stopFlashDrill();
            }
            return;
        }
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc != null ? mc.player : null;
        if (player == null) {
            return;
        }

        long nowNs = nanoClock.getAsLong();

        // 1. Live fight offhand poll
        if (livePopStartNanos > 0L) {
            boolean totemInOffhand = player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
            pollLiveOffhand(totemInOffhand, nowNs);
        }

        // 2. Simulated Reflex Flash Drill state machine
        tickFlashDrill(player, nowNs);
    }

    private synchronized void tickFlashDrill(LocalPlayer player, long nowNs) {
        if (drillState == DrillState.ARMED && drillNextTriggerNanos > 0L && nowNs >= drillNextTriggerNanos) {
            drillState = DrillState.TRIGGERED;
            drillTriggeredAtNanos = nowNs;
            drillSelectedSlotAtTrigger = player.getInventory().getSelectedSlot();
            flashEdgeSpring.snapTo(1.0f);
            flashEdgeSpring.setTarget(0.28f);
            if (soundCue.isEnabled()) {
                TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.DRILL_ALERT);
            }
        } else if (drillState == DrillState.TRIGGERED) {
            // Timeout after 3.5s
            if (nowNs - drillTriggeredAtNanos > LIVE_TIMEOUT_NS) {
                if (autoRepeatDrill.isEnabled()) {
                    armNextFlash(nowNs, DRILL_BREATHER_NS);
                } else {
                    stopFlashDrill();
                }
                return;
            }
            // Detect slot change onto a totem slot (e.g. scroll wheel or slot key)
            int currentSlot = player.getInventory().getSelectedSlot();
            if (currentSlot != drillSelectedSlotAtTrigger && player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
                completeDrillRep(nowNs);
            }
        }
    }

    /**
     * Pure-Java drill trigger helper (for deterministic tests).
     */
    public synchronized void forceTriggerDrillForTest(long nowNanos) {
        this.drillState = DrillState.TRIGGERED;
        this.drillTriggeredAtNanos = nowNanos;
        this.drillNextTriggerNanos = -1L;
    }

    /**
     * Completes an active {@link DrillState#TRIGGERED} reflex rep and records exact ms.
     */
    public synchronized long completeDrillRep(long nowNanos) {
        if (drillState != DrillState.TRIGGERED || drillTriggeredAtNanos <= 0L) {
            return -1L;
        }
        long elapsedNs = Math.max(1_000_000L, nowNanos - drillTriggeredAtNanos);
        long ms = Math.max(1L, Math.round(elapsedNs / 1_000_000.0));
        drillRepCount++;
        recordResult(ms, nowNanos);

        flashEdgeSpring.setTarget(0.0f);
        if (soundCue.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.DRILL_SUCCESS);
        }

        if (autoRepeatDrill.isEnabled()) {
            armNextFlash(nowNanos, DRILL_BREATHER_NS);
        } else {
            drillState = DrillState.IDLE;
            drillTriggeredAtNanos = -1L;
        }
        return ms;
    }

    private void armNextFlash(long nowNanos, long extraBreatherNanos) {
        long randomDelayMs = ThreadLocalRandom.current().nextLong(MIN_DRILL_DELAY_MS, MAX_DRILL_DELAY_MS + 1L);
        this.drillState = DrillState.ARMED;
        this.drillNextTriggerNanos = nowNanos + extraBreatherNanos + (randomDelayMs * 1_000_000L);
        this.drillTriggeredAtNanos = -1L;
        this.flashEdgeSpring.setTarget(0.0f);
    }

    private void recordResult(long ms, long nowNanos) {
        this.lastReTotemMs = ms;
        this.lastResultDisplayNanos = nowNanos;
        this.lastWasPb = statsStore.recordReTotem(ms);

        recentReTotemsMs.addLast(ms);
        while (recentReTotemsMs.size() > ROLLING_WINDOW) {
            recentReTotemsMs.removeFirst();
        }
    }

    // -------------------------------------------------------------------------
    // HUD Rendering
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = TrainingRenderSupport.frameDelta();
        long nowNs = nanoClock.getAsLong();

        DrillState currentDrill;
        long ms;
        boolean isPb;
        long ageNs;
        double avgMs;

        synchronized (this) {
            currentDrill = this.drillState;
            ms = this.lastReTotemMs;
            isPb = this.lastWasPb;
            ageNs = lastResultDisplayNanos > 0L ? (nowNs - lastResultDisplayNanos) : Long.MAX_VALUE;
            avgMs = getRollingAvgMs();
        }

        // 1. Render simulated crimson edge flash overlay + RE-TOTEM! cue when drill is TRIGGERED
        float edgeIntensity = ColorMath.clamp(flashEdgeSpring.update(dt), 0.0f, 1.0f);
        if (!previewMode && edgeFlash.isEnabled() && (currentDrill == DrillState.TRIGGERED || edgeIntensity > 0.02f)) {
            float pulse = currentDrill == DrillState.TRIGGERED
                ? Math.max(edgeIntensity, 0.35f + 0.18f * (float) Math.sin(TrainingRenderSupport.elapsedSeconds() * 14.0f))
                : edgeIntensity;
            renderCrimsonEdgeFlash(graphics, pulse, currentDrill == DrillState.TRIGGERED);
        }

        // 2. Render ultra-minimal HUD pill
        boolean showPill;
        float fadeAlpha;
        String primaryText;
        String gradeText;
        int badgeColor;

        if (previewMode) {
            showPill = true;
            fadeAlpha = 1.0f;
            primaryText = "TOTEM 142ms";
            gradeText = "S+";
            badgeColor = gradeColor(gradeText);
        } else if (currentDrill == DrillState.TRIGGERED) {
            showPill = true;
            fadeAlpha = 1.0f;
            primaryText = "RE-TOTEM!  [" + TrainingRenderSupport.offhandKeyLabel() + "]";
            gradeText = "NOW";
            badgeColor = TrainingRenderSupport.COLOR_CRIMSON;
        } else if (currentDrill == DrillState.ARMED && (ms <= 0L || ageNs > PILL_VISIBLE_NS)) {
            showPill = true;
            fadeAlpha = 0.88f;
            primaryText = avgMs > 0.0
                ? String.format("DRILL ARMED  AVG %.0fms", avgMs)
                : "DRILL ARMED • WAIT";
            gradeText = "READY";
            badgeColor = TrainingRenderSupport.COLOR_AMBER;
        } else if (ms > 0L && ageNs >= 0L && ageNs <= PILL_VISIBLE_NS) {
            showPill = true;
            float frac = (float) ageNs / (float) PILL_VISIBLE_NS;
            fadeAlpha = frac > 0.80f ? ColorMath.clamp(1.0f - (frac - 0.80f) / 0.20f, 0.0f, 1.0f) : 1.0f;
            gradeText = gradeForMs(ms);
            primaryText = currentDrill == DrillState.ARMED && avgMs > 0.0
                ? String.format("TOTEM %dms  AVG %.0fms", ms, avgMs)
                : ("TOTEM " + ms + "ms");
            badgeColor = isPb ? TrainingRenderSupport.COLOR_GOLD : gradeColor(gradeText);
        } else {
            showPill = false;
            fadeAlpha = 0.0f;
            primaryText = "TOTEM 142ms";
            gradeText = "S+";
            badgeColor = TrainingRenderSupport.COLOR_GOLD;
        }

        presenceSpring.setTarget(showPill ? 1.0f : 0.0f);
        float presence = ColorMath.clamp(presenceSpring.update(dt), 0.0f, 1.0f);

        float textW = CpucFonts.width(CpucFonts.Face.MONO, primaryText);
        float badgeW = Math.max(26.0f, CpucFonts.width(CpucFonts.Face.MONO, gradeText) + 10.0f);
        float pillW = Math.max(148.0f, 12.0f + textW + 10.0f + badgeW + 8.0f);
        TrainingRenderSupport.updateSize(this, pillW, PILL_HEIGHT);

        float alpha = previewMode ? 1.0f : (presence * fadeAlpha);
        if (!showPill || alpha <= 0.02f) {
            return;
        }

        Theme theme = TrainingRenderSupport.theme();
        GlassStyle style = TrainingRenderSupport.glassStyle();
        CornerRadii radii = TrainingRenderSupport.cornerRadii(this);

        TrainingRenderSupport.beginTransform(graphics, this);
        try {
            GlassRenderer.drawGlassPanel(
                graphics,
                0.0f, 0.0f, pillW, PILL_HEIGHT,
                radii,
                style.withGlassOpacity(style.glassOpacity() * alpha),
                0.50f,
                currentDrill == DrillState.TRIGGERED ? 0.72f : 0.28f
            );

            GlassRenderer.drawRoundedRect(
                graphics,
                0.0f, 0.0f, pillW, PILL_HEIGHT,
                radii,
                currentDrill == DrillState.TRIGGERED ? ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.14f * alpha) : 0,
                ColorMath.withAlphaF(badgeColor, (currentDrill == DrillState.TRIGGERED ? 0.85f : 0.42f) * alpha),
                1.0f
            );

            // Left accent bar
            GlassRenderer.drawRoundedRect(
                graphics,
                3.0f, 5.0f, 2.5f, PILL_HEIGHT - 10.0f,
                1.25f,
                ColorMath.withAlphaF(badgeColor, alpha)
            );

            int textY = Math.round((PILL_HEIGHT - CpucFonts.lineHeight()) * 0.5f) + 1;
            CpucFonts.drawMono(graphics, primaryText, 11, textY, ColorMath.withAlphaF(theme.textPrimary(), alpha));

            // Grade chip
            float chipH = 15.0f;
            float chipX = pillW - badgeW - 6.0f;
            float chipY = (PILL_HEIGHT - chipH) * 0.5f;
            GlassRenderer.drawRoundedRect(
                graphics,
                chipX, chipY, badgeW, chipH,
                CornerRadii.pill(chipH),
                ColorMath.withAlphaF(badgeColor, 0.22f * alpha),
                ColorMath.withAlphaF(badgeColor, 0.78f * alpha),
                0.85f
            );
            float gw = CpucFonts.width(CpucFonts.Face.MONO, gradeText);
            CpucFonts.drawMono(
                graphics,
                gradeText,
                Math.round(chipX + (badgeW - gw) * 0.5f),
                Math.round(chipY + 3.5f),
                ColorMath.withAlphaF(0xFFF8FAFC, alpha)
            );
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    private static void renderCrimsonEdgeFlash(GuiGraphicsExtractor graphics, float intensity, boolean showCenterCue) {
        int sw = graphics.guiWidth();
        int sh = graphics.guiHeight();
        float t = ColorMath.clamp(intensity, 0.0f, 1.0f);
        float edge = 18.0f + 10.0f * t;
        int outer = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.42f * t);
        int clear = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.0f);

        // Top, bottom, left, right subtle gradient vignette edges
        GlassRenderer.drawRoundedGradient(graphics, 0.0f, 0.0f, sw, edge, CornerRadii.ZERO, outer, clear, true);
        GlassRenderer.drawRoundedGradient(graphics, 0.0f, sh - edge, sw, edge, CornerRadii.ZERO, clear, outer, true);
        GlassRenderer.drawRoundedGradient(graphics, 0.0f, 0.0f, edge, sh, CornerRadii.ZERO, outer, clear, false);
        GlassRenderer.drawRoundedGradient(graphics, sw - edge, 0.0f, edge, sh, CornerRadii.ZERO, clear, outer, false);

        if (showCenterCue) {
            String cue = "RE-TOTEM!";
            CpucFonts.drawCentered(
                graphics,
                CpucFonts.Face.DISPLAY_BOLD,
                cue,
                sw * 0.5f,
                sh * 0.5f - 28.0f,
                1.25f,
                ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.95f),
                true
            );
        }
    }

    // -------------------------------------------------------------------------
    // Public Getters & Settings
    // -------------------------------------------------------------------------

    public synchronized long getLastReTotemMs() { return lastReTotemMs; }
    public synchronized boolean wasLastPb() { return lastWasPb; }
    public synchronized int getDrillRepCount() { return drillRepCount; }

    public synchronized double getRollingAvgMs() {
        if (recentReTotemsMs.isEmpty()) {
            return 0.0;
        }
        long sum = 0L;
        for (long v : recentReTotemsMs) {
            sum += v;
        }
        return (double) sum / recentReTotemsMs.size();
    }

    public BoolSetting soundCueSetting() { return soundCue; }
    public BoolSetting edgeFlashSetting() { return edgeFlash; }
    public BoolSetting autoRepeatDrillSetting() { return autoRepeatDrill; }
    public KeybindSetting flashDrillKeySetting() { return flashDrillKey; }
}
