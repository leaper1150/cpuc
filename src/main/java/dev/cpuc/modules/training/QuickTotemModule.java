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
import dev.cpuc.core.module.ModeSetting;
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
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * <b>Quick Toteming</b> — Unified Re-Totem, Double-Handing (Hotbar Totem), &amp; Escalating Speed Trainer.
 * <ul>
 *   <li><b>Real Auto-Pop (Practice World)</b>: Automatically pops your offhand Totem at random
 *       intervals and times with nanosecond precision until you actually re-equip a fresh Totem
 *       (via {@code F}-swap, inventory hover+{@code F}, or click-drag) and/or hotkey to a hotbar Totem.</li>
 *   <li><b>Double-Handing Mode</b>: Trains instant hotbar Totem hotkeying (mainhand + offhand protection)
 *       with optional rapid 2nd follow-up pop in Practice World so you feel real double-pop pressure.</li>
 *   <li><b>Escalating Speed Mode</b>: Pops accelerate with every clean rep in your streak.</li>
 *   <li><b>Anywhere Mode (Multiplayer / Survival)</b>: Passively times every real combat Totem pop
 *       and offers a 1-click Flash Reflex Drill when outside the Practice World.</li>
 * </ul>
 */
public final class QuickTotemModule extends HudModule {
    public static final String ID = "quick_totem";

    public static final long FLASH_MIN_DELAY_MS = 1_600L;
    public static final long FLASH_MAX_DELAY_MS = 4_000L;
    private static final long LIVE_TIMEOUT_NS = 3_500_000_000L;
    private static final long ESCALATING_LIMIT_NS = 2_500_000_000L;
    private static final long PACKET_SYNC_GUARD_NS = 60_000_000L; // 60ms guard if offhand slot packet lags behind entity event 35
    private static final long PILL_VISIBLE_NS = 4_800_000_000L;
    private static final long DRILL_BREATHER_NS = 1_100_000_000L;
    private static final int ROLLING_WINDOW = 10;
    private static final float BASE_HEIGHT = 26.0f;
    private static final float DETAIL_HEIGHT = 40.0f;

    private static volatile QuickTotemModule activeInstance;

    public enum PracticeMode {
        OFFHAND_RETOTEM("Offhand Re-Totem"),
        DOUBLE_HAND("Double-Handing"),
        ESCALATING("Escalating Speed");

        private final String displayName;

        PracticeMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum FlashState {
        IDLE,
        ARMED,
        TRIGGERED
    }

    private final TrainingStatsStore statsStore;
    private final LongSupplier nanoClock;

    private final ModeSetting<PracticeMode> practiceMode;
    private final NumberSetting popSpeed;
    private final BoolSetting doublePopFollowUp;
    private final BoolSetting soundCue;
    private final BoolSetting edgeFlash;
    private final KeybindSetting drillKeybind;

    private final SpringFloat presenceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat flashEdgeSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    // Live Totem Pop tracking (works in both Practice World Real Auto-Pop AND live Multiplayer!)
    private long livePopStartNanos = -1L;
    private boolean sawOffhandEmptyAfterPop = false;
    private boolean liveMainhandDone = false;
    private long liveDoubleHandMs = -1L;
    private boolean awaitingDoubleHandOnThisPop = false;
    private boolean startedHoldingMainhandTotem = false;

    // Anywhere Flash Drill state (used when starting drill outside Practice World)
    private FlashState flashState = FlashState.IDLE;
    private long flashNextTriggerNanos = -1L;
    private long flashTriggeredAtNanos = -1L;
    private int flashSlotAtTrigger = -1;

    // Practice World Real Auto-Pop flag synced with PracticeArenaManager
    private boolean practiceSessionActive = false;

    // Streaks, rolling history & HUD result state
    private final Deque<Long> recentReTotemMs = new ArrayDeque<>();
    private final Deque<Long> recentDoubleHandMs = new ArrayDeque<>();
    private long lastPrimaryMs = -1L;
    private long lastSecondaryMs = -1L; // Double-Hand ms shown alongside offhand ms
    private String lastResultTag = "TOTEM";
    private String lastNoticeText = "";
    private long lastNoticeNanos = -1L;
    private boolean lastWasPb = false;
    private long lastResultDisplayNanos = -1L;
    private int currentStreak = 0;

    private boolean bound = false;

    public QuickTotemModule() {
        this(TrainingStatsStore.getInstance(), System::nanoTime);
    }

    public QuickTotemModule(TrainingStatsStore statsStore, LongSupplier nanoClock) {
        super(
            ID,
            "Quick Toteming",
            "Real Auto-Pop Re-Totem & Double-Handing (hotbar Totem) trainer with escalating speed, grades & live fight stopwatch.",
            Category.TRAINING,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.0f,
            0.0f, 68.0f,
            1.0f,
            196.0f, DETAIL_HEIGHT
        );
        this.statsStore = Objects.requireNonNull(statsStore, "statsStore");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");

        this.practiceMode = modeSetting(
            "practice_mode",
            "Totem Mode",
            "Offhand Re-Totem (F/inv swap), Double-Handing (hotkey to hotbar Totem), or Escalating Speed.",
            PracticeMode.OFFHAND_RETOTEM
        );
        this.popSpeed = numberSetting(
            "pop_speed",
            "Pop Speed",
            "Speed multiplier for Auto-Pop & Double-Handing cadence (1.0x default, 2.0x rapid sweat).",
            1.0, 0.5, 2.0, 0.1, "x"
        );
        this.doublePopFollowUp = boolSetting(
            "double_pop_followup",
            "Double-Pop Follow-Up",
            "In Double-Handing mode inside Practice World, fire a rapid 2nd pop 0.25–0.45s after the first.",
            true
        );
        this.soundCue = boolSetting("sound_cue", "Sound Cues", "Play crisp chimes on alert, double-hand, and re-totem completion.", true);
        this.edgeFlash = boolSetting("edge_flash", "Crimson Edge Flash", "Render a crisp crimson screen edge pulse when a pop/cue triggers.", true);
        this.drillKeybind = register(new KeybindSetting(
            "drill_key",
            "Quick Totem Drill Key",
            "Start or stop Quick Toteming practice (Real Auto-Pop in Practice World, Flash Drill anywhere).",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE
        ));
    }

    public static QuickTotemModule getActive() {
        return activeInstance;
    }

    public void bind(EventBus bus) {
        activeInstance = this;
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(TotemPopEvent.class, this::onTotemPop);
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
        bus.subscribe(KeyInputEvent.class, this::onKeyInput);
    }

    @Override
    public void onDisable() {
        stopPractice();
    }

    // -------------------------------------------------------------------------
    // Public Control API (ClickGUI Training Lab + Commands + Keybind + Tests)
    // -------------------------------------------------------------------------

    /**
     * Starts Quick Toteming practice in the given mode:
     * <ul>
     *   <li>Inside the CPUC Practice World: activates Real Auto-Pop directly on {@link PracticeArenaManager}.</li>
     *   <li>Anywhere else: activates the Anywhere Flash Reflex Drill.</li>
     * </ul>
     */
    public synchronized void startPractice(PracticeMode mode) {
        if (mode != null) {
            practiceMode.set(mode);
        }
        if (!isEnabled()) {
            setEnabled(true);
        }
        this.currentStreak = 0;
        this.lastNoticeText = "";
        this.lastNoticeNanos = -1L;

        Minecraft mc = null;
        try {
            mc = Minecraft.getInstance();
        } catch (Throwable ignored) {
        }

        PracticeArenaManager arena = PracticeArenaManager.getInstance();
        if (mc != null && arena.isCurrentlyInPracticeWorld(mc)) {
            this.practiceSessionActive = true;
            this.flashState = FlashState.IDLE;
            this.flashNextTriggerNanos = -1L;
            this.flashTriggeredAtNanos = -1L;
            arena.setAutoPopPressure(true);
        } else {
            this.practiceSessionActive = false;
            armNextFlash(nanoClock.getAsLong(), 0L);
        }
    }

    public synchronized void stopPractice() {
        boolean wasRealAutoPop = this.practiceSessionActive;
        this.practiceSessionActive = false;
        this.flashState = FlashState.IDLE;
        this.flashNextTriggerNanos = -1L;
        this.flashTriggeredAtNanos = -1L;
        this.flashEdgeSpring.setTarget(0.0f);
        if (wasRealAutoPop) {
            PracticeArenaManager.getInstance().setAutoPopPressure(false);
        }
    }

    public synchronized boolean isPracticeRunning() {
        return isEnabled() && (practiceSessionActive || flashState != FlashState.IDLE);
    }

    public synchronized boolean isRealAutoPopRunning() {
        return isEnabled() && practiceSessionActive && PracticeArenaManager.getInstance().isAutoPopPressure();
    }

    public synchronized FlashState getFlashState() {
        return flashState;
    }

    public PracticeMode getPracticeMode() {
        return practiceMode.get();
    }

    public void setPracticeMode(PracticeMode mode) {
        if (mode != null) {
            practiceMode.set(mode);
        }
    }

    public boolean isDoublePopFollowUp() {
        return doublePopFollowUp.isEnabled();
    }

    public double getPopSpeedMultiplier() {
        return Math.max(0.5, Math.min(2.0, popSpeed.getDouble()));
    }

    public NumberSetting popSpeedSetting() {
        return popSpeed;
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

    /**
     * Computes escalating Auto-Pop delay in ticks (20 ticks/sec) based on current streak.
     * Starts comfortable (~72t = 3.6s) and speeds up smoothly down to ~24t (1.2s).
     */
    public static long escalatingDelayTicks(int streak) {
        int s = Math.max(0, streak);
        long base = Math.max(24L, 72L - (s * 4L));
        long jitter = ThreadLocalRandom.current().nextLong(-4L, 9L);
        return Math.max(22L, base + jitter);
    }

    /**
     * Called by {@link PracticeArenaManager} when a Double-Pop follow-up misses (player wasn't holding a Totem).
     */
    public synchronized void onDoublePopMissed() {
        this.currentStreak = 0;
        this.lastNoticeText = "MISSED DOUBLE-HAND! Hotkey your Totem faster";
        this.lastNoticeNanos = nanoClock.getAsLong();
        if (soundCue.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.MISTAKE_BASS);
        }
    }

    /**
     * Called by {@link PracticeArenaManager} when a Double-Pop follow-up is survived by Double-Handing.
     */
    public synchronized void onDoublePopSurvived() {
        this.lastNoticeText = "2x POP SURVIVED! Clean Double-Hand";
        this.lastNoticeNanos = nanoClock.getAsLong();
        if (soundCue.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.CYCLE_COMPLETE);
        }
    }

    // -------------------------------------------------------------------------
    // Event Handlers & Pure-Java State Machine
    // -------------------------------------------------------------------------

    private void onTotemPop(TotemPopEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this) || !event.isLocalPlayer()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc != null ? mc.player : null;
        boolean holdingMainhandTotem = player != null && player.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
        boolean offhandEmpty = player == null || !player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        onLocalTotemPop(nanoClock.getAsLong(), holdingMainhandTotem, offhandEmpty);
    }

    /**
     * Starts live re-totem / double-hand timing on a real local Totem pop.
     */
    public synchronized void onLocalTotemPop(long nowNanos, boolean holdingMainhandTotem, boolean offhandCurrentlyEmpty) {
        // If this is a rapid 2nd pop during an active Double-Hand attempt where the player DID hotkey a totem,
        // keep timing offhand recovery cleanly without wiping their double-hand ms!
        boolean isSecondPop = livePopStartNanos > 0L
            && (nowNanos - livePopStartNanos) < 1_800_000_000L
            && liveMainhandDone;

        if (isSecondPop) {
            onDoublePopSurvived();
            return;
        }

        this.livePopStartNanos = nowNanos;
        this.sawOffhandEmptyAfterPop = offhandCurrentlyEmpty;
        this.startedHoldingMainhandTotem = holdingMainhandTotem;
        this.liveMainhandDone = holdingMainhandTotem;
        this.liveDoubleHandMs = -1L;
        this.awaitingDoubleHandOnThisPop = (practiceMode.get() == PracticeMode.DOUBLE_HAND) && !holdingMainhandTotem;

        if (edgeFlash.isEnabled()) {
            flashEdgeSpring.snapTo(0.85f);
            flashEdgeSpring.setTarget(0.22f);
        }
    }

    /**
     * Pure-Java polling step for live pop timing (offhand re-equip + mainhand double-hand hotkey).
     *
     * @return completed primary ms (offhand re-totem ms), or {@code -1L} if still waiting / idle
     */
    public synchronized long pollLiveTotemState(boolean hasOffhandTotem, boolean hasMainhandTotem, long nowNanos) {
        if (livePopStartNanos <= 0L) {
            return -1L;
        }
        long elapsedNs = nowNanos - livePopStartNanos;
        long limitNs = practiceMode.get() == PracticeMode.ESCALATING ? ESCALATING_LIMIT_NS : LIVE_TIMEOUT_NS;

        if (elapsedNs > limitNs) {
            livePopStartNanos = -1L;
            sawOffhandEmptyAfterPop = false;
            awaitingDoubleHandOnThisPop = false;
            flashEdgeSpring.setTarget(0.0f);
            if (currentStreak > 0) {
                currentStreak = 0;
                lastNoticeText = "TOO SLOW — STREAK RESET";
                lastNoticeNanos = nowNanos;
                if (soundCue.isEnabled()) {
                    TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.MISTAKE_BASS);
                }
            }
            return -1L;
        }

        if (!hasOffhandTotem) {
            sawOffhandEmptyAfterPop = true;
        }

        // 1. DOUBLE-HANDING MODE (completely separate from Offhand Re-Totem!):
        //    Completes & grades purely on how fast you hotkey to a Totem in your hotbar (mainhand)!
        if (practiceMode.get() == PracticeMode.DOUBLE_HAND) {
            if (awaitingDoubleHandOnThisPop && !liveMainhandDone && hasMainhandTotem) {
                long dhMs = toPositiveMs(elapsedNs);
                liveMainhandDone = true;
                liveDoubleHandMs = dhMs;
                livePopStartNanos = -1L;
                sawOffhandEmptyAfterPop = false;
                awaitingDoubleHandOnThisPop = false;
                flashEdgeSpring.setTarget(0.0f);

                boolean dhPb = statsStore.recordDoubleHand(dhMs);
                addRolling(recentDoubleHandMs, dhMs);
                currentStreak++;
                statsStore.recordTotemStreak(currentStreak);

                this.lastPrimaryMs = dhMs;
                this.lastSecondaryMs = -1L;
                this.lastResultTag = "2-HAND";
                this.lastWasPb = dhPb;
                this.lastResultDisplayNanos = nowNanos;
                if (soundCue.isEnabled()) {
                    TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.DRILL_SUCCESS);
                }
                return dhMs;
            }
            // If player was already holding mainhand totem when popped, complete cleanly when they hold it through the burst
            if (!awaitingDoubleHandOnThisPop && hasMainhandTotem && elapsedNs >= PACKET_SYNC_GUARD_NS) {
                livePopStartNanos = -1L;
                sawOffhandEmptyAfterPop = false;
                flashEdgeSpring.setTarget(0.0f);
                return -1L;
            }
            return -1L;
        }

        // 2. OFFHAND RE-TOTEM & ESCALATING MODES (completely separate from Double-Handing!):
        //    Completes & grades purely when a fresh Totem lands back in your OFFHAND (F-swap or inv hover+F)!
        boolean readyToAcceptOffhand = sawOffhandEmptyAfterPop || elapsedNs >= PACKET_SYNC_GUARD_NS;
        if (!readyToAcceptOffhand || !hasOffhandTotem) {
            return -1L;
        }

        livePopStartNanos = -1L;
        sawOffhandEmptyAfterPop = false;
        awaitingDoubleHandOnThisPop = false;
        flashEdgeSpring.setTarget(0.0f);

        long offhandMs = toPositiveMs(elapsedNs);
        boolean pb = statsStore.recordReTotem(offhandMs);
        addRolling(recentReTotemMs, offhandMs);

        currentStreak++;
        statsStore.recordTotemStreak(currentStreak);

        this.lastPrimaryMs = offhandMs;
        this.lastSecondaryMs = -1L;
        this.lastResultTag = "TOTEM";
        this.lastWasPb = pb;
        this.lastResultDisplayNanos = nowNanos;

        if (soundCue.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.DRILL_SUCCESS);
        }
        return offhandMs;
    }

    private void onKeyInput(KeyInputEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)
            || event.isScreenOpen()
            || event.getAction() != KeybindManager.ACTION_PRESS) {
            return;
        }

        // Dedicated Quick Totem Drill toggle keybind
        if (drillKeybind.isBound() && drillKeybind.getKeyCode() == event.getKeyCode()) {
            if (isPracticeRunning()) {
                stopPractice();
            } else {
                startPractice(practiceMode.get());
            }
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.options == null || mc.player == null) {
            return;
        }
        long nowNs = nanoClock.getAsLong();

        // Sub-tick Double-Handing capture when live pop is active AND player presses a hotbar key holding a Totem
        if (livePopStartNanos > 0L && awaitingDoubleHandOnThisPop && !liveMainhandDone) {
            if (pressedTotemHotbarKey(mc, event)) {
                pollLiveTotemState(mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING), true, nowNs);
                return;
            }
        }

        // Sub-tick capture for Anywhere Flash Reflex Drill
        if (getFlashState() != FlashState.TRIGGERED) {
            return;
        }

        PracticeMode mode = practiceMode.get();
        if (mode == PracticeMode.DOUBLE_HAND) {
            // Double-Handing flash drill requires hotkeying to a Totem slot in your hotbar!
            if (pressedTotemHotbarKey(mc, event)) {
                completeFlashRep(nowNs, true);
            }
        } else {
            // Offhand Re-Totem / Escalating flash drill accepts Offhand Swap (F) OR Totem hotbar key
            int swapCode = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keySwapOffhand);
            boolean swapMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keySwapOffhand);
            if ((swapCode >= 0 && swapCode == event.getKeyCode() && swapMouse == event.isMouse())
                || pressedTotemHotbarKey(mc, event)) {
                completeFlashRep(nowNs, false);
            }
        }
    }

    private static boolean pressedTotemHotbarKey(Minecraft mc, KeyInputEvent event) {
        if (mc.options.keyHotbarSlots == null || mc.player == null) {
            return false;
        }
        int len = Math.min(9, mc.options.keyHotbarSlots.length);
        for (int slot = 0; slot < len; slot++) {
            int code = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keyHotbarSlots[slot]);
            boolean isMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keyHotbarSlots[slot]);
            if (code >= 0 && code == event.getKeyCode() && isMouse == event.isMouse()) {
                ItemStack stack = mc.player.getInventory().getItem(slot);
                if (stack.is(Items.TOTEM_OF_UNDYING)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            synchronized (this) {
                livePopStartNanos = -1L;
                sawOffhandEmptyAfterPop = false;
                awaitingDoubleHandOnThisPop = false;
                if (flashState != FlashState.IDLE) {
                    flashState = FlashState.IDLE;
                }
                practiceSessionActive = false;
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

        // Sync practiceSessionActive with PracticeArenaManager when in Practice World
        PracticeArenaManager arena = PracticeArenaManager.getInstance();
        if (arena.isCurrentlyInPracticeWorld(mc)) {
            synchronized (this) {
                practiceSessionActive = arena.isAutoPopPressure();
            }
        }

        // 1. Live Pop Stopwatch poll (works in Practice World Auto-Pop AND live Multiplayer!)
        if (livePopStartNanos > 0L) {
            boolean hasOffhand = player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
            boolean hasMainhand = player.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
            pollLiveTotemState(hasOffhand, hasMainhand, nowNs);
        }

        // 2. Anywhere Flash Reflex Drill tick
        tickFlashDrill(player, nowNs);
    }

    private synchronized void tickFlashDrill(LocalPlayer player, long nowNs) {
        if (flashState == FlashState.ARMED && flashNextTriggerNanos > 0L && nowNs >= flashNextTriggerNanos) {
            flashState = FlashState.TRIGGERED;
            flashTriggeredAtNanos = nowNs;
            flashSlotAtTrigger = player.getInventory().getSelectedSlot();
            flashEdgeSpring.snapTo(1.0f);
            flashEdgeSpring.setTarget(0.28f);
            if (soundCue.isEnabled()) {
                TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.DRILL_ALERT);
            }
        } else if (flashState == FlashState.TRIGGERED) {
            long limitNs = practiceMode.get() == PracticeMode.ESCALATING ? ESCALATING_LIMIT_NS : LIVE_TIMEOUT_NS;
            if (nowNs - flashTriggeredAtNanos > limitNs) {
                currentStreak = 0;
                armNextFlash(nowNs, DRILL_BREATHER_NS);
                return;
            }
            int currentSlot = player.getInventory().getSelectedSlot();
            if (currentSlot != flashSlotAtTrigger && player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
                completeFlashRep(nowNs, practiceMode.get() == PracticeMode.DOUBLE_HAND);
            }
        }
    }

    public synchronized void forceTriggerFlashForTest(long nowNanos) {
        this.flashState = FlashState.TRIGGERED;
        this.flashTriggeredAtNanos = nowNanos;
        this.flashNextTriggerNanos = -1L;
    }

    public synchronized long completeFlashRep(long nowNanos, boolean asDoubleHand) {
        if (flashState != FlashState.TRIGGERED || flashTriggeredAtNanos <= 0L) {
            return -1L;
        }
        long ms = toPositiveMs(nowNanos - flashTriggeredAtNanos);
        currentStreak++;
        statsStore.recordTotemStreak(currentStreak);

        boolean pb;
        if (asDoubleHand) {
            pb = statsStore.recordDoubleHand(ms);
            addRolling(recentDoubleHandMs, ms);
            this.lastResultTag = "2-HAND";
        } else {
            pb = statsStore.recordReTotem(ms);
            addRolling(recentReTotemMs, ms);
            this.lastResultTag = "TOTEM";
        }
        this.lastPrimaryMs = ms;
        this.lastSecondaryMs = -1L;
        this.lastWasPb = pb;
        this.lastResultDisplayNanos = nowNanos;
        this.flashEdgeSpring.setTarget(0.0f);

        if (soundCue.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.DRILL_SUCCESS);
        }

        armNextFlash(nowNanos, DRILL_BREATHER_NS);
        return ms;
    }

    private void armNextFlash(long nowNanos, long breatherNs) {
        long minMs = practiceMode.get() == PracticeMode.ESCALATING
            ? Math.max(900L, 2_400L - (currentStreak * 140L))
            : FLASH_MIN_DELAY_MS;
        long maxMs = Math.max(minMs + 400L, practiceMode.get() == PracticeMode.ESCALATING
            ? Math.max(1_400L, 3_600L - (currentStreak * 180L))
            : FLASH_MAX_DELAY_MS);
        long delayMs = ThreadLocalRandom.current().nextLong(minMs, maxMs + 1L);
        this.flashState = FlashState.ARMED;
        this.flashNextTriggerNanos = nowNanos + breatherNs + (delayMs * 1_000_000L);
        this.flashTriggeredAtNanos = -1L;
        this.flashEdgeSpring.setTarget(0.0f);
    }

    private static void addRolling(Deque<Long> deque, long value) {
        deque.addLast(value);
        while (deque.size() > ROLLING_WINDOW) {
            deque.removeFirst();
        }
    }

    private static long toPositiveMs(long deltaNanos) {
        return Math.max(1L, Math.round(Math.max(1_000_000L, deltaNanos) / 1_000_000.0));
    }

    // -------------------------------------------------------------------------
    // HUD Rendering
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = TrainingRenderSupport.frameDelta();
        long nowNs = nanoClock.getAsLong();

        PracticeMode mode = practiceMode.get();
        FlashState fState;
        boolean realPopActive;
        boolean waitingLivePop;
        boolean awaitingDh;
        long primMs;
        long secMs;
        String resTag;
        boolean isPb;
        long resAgeNs;
        String notice;
        long noticeAgeNs;
        int streak;
        double avgMs;

        synchronized (this) {
            fState = this.flashState;
            realPopActive = this.practiceSessionActive;
            waitingLivePop = this.livePopStartNanos > 0L;
            awaitingDh = this.awaitingDoubleHandOnThisPop && !this.liveMainhandDone;
            primMs = this.lastPrimaryMs;
            secMs = this.lastSecondaryMs;
            resTag = this.lastResultTag;
            isPb = this.lastWasPb;
            resAgeNs = lastResultDisplayNanos > 0L ? (nowNs - lastResultDisplayNanos) : Long.MAX_VALUE;
            notice = this.lastNoticeText;
            noticeAgeNs = lastNoticeNanos > 0L ? (nowNs - lastNoticeNanos) : Long.MAX_VALUE;
            streak = this.currentStreak;
            avgMs = mode == PracticeMode.DOUBLE_HAND ? getRollingAvgDoubleHandMs() : getRollingAvgReTotemMs();
        }

        // 1. Edge flash overlay + center prompt when popped or Flash Drill triggered
        boolean showUrgentPrompt = !previewMode && (waitingLivePop || fState == FlashState.TRIGGERED);
        float edgeIntensity = ColorMath.clamp(flashEdgeSpring.update(dt), 0.0f, 1.0f);
        if (!previewMode && edgeFlash.isEnabled() && (showUrgentPrompt || edgeIntensity > 0.02f)) {
            float pulse = showUrgentPrompt
                ? Math.max(edgeIntensity, 0.34f + 0.16f * (float) Math.sin(TrainingRenderSupport.elapsedSeconds() * 14.0f))
                : edgeIntensity;
            String centerCue = (mode == PracticeMode.DOUBLE_HAND && (awaitingDh || fState == FlashState.TRIGGERED))
                ? "DOUBLE-HAND!"
                : "RE-TOTEM!";
            renderEdgeFlash(graphics, pulse, showUrgentPrompt, centerCue);
        }

        // 2. Frosted-glass HUD Pill
        boolean showPill;
        float fadeAlpha = 1.0f;
        String primaryLine;
        String secondaryLine = null;
        String badgeText;
        int accentCol;

        boolean showNotice = !previewMode && !notice.isEmpty() && noticeAgeNs >= 0L && noticeAgeNs <= 2_400_000_000L;

        if (previewMode) {
            showPill = true;
            primaryLine = "TOTEM 138ms";
            secondaryLine = "2-HAND 94ms · STREAK 6x";
            badgeText = "S+";
            accentCol = TrainingRenderSupport.COLOR_GOLD;
        } else if (waitingLivePop) {
            showPill = true;
            if (mode == PracticeMode.DOUBLE_HAND) {
                primaryLine = "DOUBLE-HAND! Press hotbar Totem";
                secondaryLine = "Hold Totem in mainhand for the 2nd pop!";
                badgeText = "2-HAND";
                accentCol = TrainingRenderSupport.COLOR_AMBER;
            } else {
                primaryLine = "RE-TOTEM OFFHAND! [" + TrainingRenderSupport.offhandKeyLabel() + "]";
                secondaryLine = "F-swap or inventory hover+F";
                badgeText = "NOW";
                accentCol = TrainingRenderSupport.COLOR_CRIMSON;
            }
        } else if (fState == FlashState.TRIGGERED) {
            showPill = true;
            if (mode == PracticeMode.DOUBLE_HAND) {
                primaryLine = "DOUBLE-HAND! Press Totem key";
                badgeText = "2-HAND";
                accentCol = TrainingRenderSupport.COLOR_AMBER;
            } else {
                primaryLine = "RE-TOTEM!  [" + TrainingRenderSupport.offhandKeyLabel() + "]";
                badgeText = "NOW";
                accentCol = TrainingRenderSupport.COLOR_CRIMSON;
            }
        } else if (showNotice) {
            showPill = true;
            primaryLine = notice;
            secondaryLine = streak > 0 ? ("STREAK " + streak + "x") : null;
            boolean positive = notice.contains("SURVIVED");
            badgeText = positive ? "2x OK" : "MISS";
            accentCol = positive ? TrainingRenderSupport.COLOR_EMERALD : TrainingRenderSupport.COLOR_CRIMSON;
        } else if (primMs > 0L && resAgeNs >= 0L && resAgeNs <= PILL_VISIBLE_NS) {
            showPill = true;
            float frac = (float) resAgeNs / (float) PILL_VISIBLE_NS;
            fadeAlpha = frac > 0.80f ? ColorMath.clamp(1.0f - (frac - 0.80f) / 0.20f, 0.0f, 1.0f) : 1.0f;
            String grade = gradeForMs(primMs);
            primaryLine = resTag + " " + primMs + "ms";
            if (secMs > 0L) {
                secondaryLine = String.format("OFFHAND %dms · STREAK %dx", secMs, streak);
            } else if (avgMs > 0.0 || streak > 0) {
                secondaryLine = avgMs > 0.0
                    ? String.format("AVG %.0fms · STREAK %dx", avgMs, streak)
                    : ("STREAK " + streak + "x");
            }
            badgeText = isPb ? "PB" : grade;
            accentCol = isPb ? TrainingRenderSupport.COLOR_GOLD : gradeColor(grade);
        } else if (realPopActive || fState == FlashState.ARMED) {
            showPill = true;
            fadeAlpha = 0.90f;
            String modeLabel = switch (mode) {
                case OFFHAND_RETOTEM -> "AUTO-POP ARMED";
                case DOUBLE_HAND -> "DOUBLE-HAND ARMED";
                case ESCALATING -> "ESCALATING ARMED";
            };
            primaryLine = realPopActive ? modeLabel : ("FLASH " + mode.displayName().toUpperCase());
            secondaryLine = streak > 0
                ? String.format("STREAK %dx · AVG %.0fms", streak, avgMs > 0.0 ? avgMs : 0.0)
                : (realPopActive ? "Hold offhand Totem · Wait for pop" : "Wait for crimson flash");
            badgeText = "LIVE";
            accentCol = TrainingRenderSupport.COLOR_AMBER;
        } else {
            showPill = false;
            fadeAlpha = 0.0f;
            primaryLine = "TOTEM 138ms";
            badgeText = "S+";
            accentCol = TrainingRenderSupport.COLOR_GOLD;
        }

        presenceSpring.setTarget(showPill ? 1.0f : 0.0f);
        float presence = ColorMath.clamp(presenceSpring.update(dt), 0.0f, 1.0f);

        float textW = CpucFonts.width(CpucFonts.Face.MONO, primaryLine);
        float badgeW = Math.max(28.0f, CpucFonts.width(CpucFonts.Face.MONO, badgeText) + 10.0f);
        float topW = 12.0f + textW + 10.0f + badgeW + 8.0f;
        float subW = secondaryLine != null
            ? (12.0f + CpucFonts.scaledWidth(CpucFonts.Face.MONO, secondaryLine, 0.78f) + 10.0f)
            : 0.0f;
        float pillW = Math.max(166.0f, Math.max(topW, subW));
        float pillH = secondaryLine != null ? DETAIL_HEIGHT : BASE_HEIGHT;
        TrainingRenderSupport.updateSize(this, pillW, pillH);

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
                graphics, 0.0f, 0.0f, pillW, pillH, radii,
                style.withGlassOpacity(style.glassOpacity() * alpha),
                0.50f, showUrgentPrompt ? 0.72f : 0.30f
            );

            GlassRenderer.drawRoundedRect(
                graphics, 0.0f, 0.0f, pillW, pillH, radii,
                showUrgentPrompt ? ColorMath.withAlphaF(accentCol, 0.14f * alpha) : 0,
                ColorMath.withAlphaF(accentCol, (showUrgentPrompt ? 0.85f : 0.45f) * alpha),
                1.0f
            );

            GlassRenderer.drawRoundedRect(
                graphics, 3.0f, 5.0f, 2.5f, pillH - 10.0f, 1.25f,
                ColorMath.withAlphaF(accentCol, alpha)
            );

            int topY = secondaryLine != null ? 7 : Math.round((pillH - CpucFonts.lineHeight()) * 0.5f) + 1;
            CpucFonts.drawMono(graphics, primaryLine, 11, topY, ColorMath.withAlphaF(theme.textPrimary(), alpha));

            float chipH = 15.0f;
            float chipX = pillW - badgeW - 6.0f;
            float chipY = secondaryLine != null ? 5.5f : (pillH - chipH) * 0.5f;
            GlassRenderer.drawRoundedRect(
                graphics, chipX, chipY, badgeW, chipH, CornerRadii.pill(chipH),
                ColorMath.withAlphaF(accentCol, 0.22f * alpha),
                ColorMath.withAlphaF(accentCol, 0.78f * alpha),
                0.85f
            );
            float bw = CpucFonts.width(CpucFonts.Face.MONO, badgeText);
            CpucFonts.drawMono(
                graphics, badgeText,
                Math.round(chipX + (badgeW - bw) * 0.5f),
                Math.round(chipY + 3.5f),
                ColorMath.withAlphaF(0xFFF8FAFC, alpha)
            );

            if (secondaryLine != null) {
                CpucFonts.drawScaled(
                    graphics, CpucFonts.Face.MONO, secondaryLine,
                    11.0f, 25.0f, 0.78f,
                    ColorMath.withAlphaF(theme.textSecondary(), alpha),
                    false
                );
            }
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    private static void renderEdgeFlash(GuiGraphicsExtractor graphics, float intensity, boolean showCenterCue, String cueText) {
        int sw = graphics.guiWidth();
        int sh = graphics.guiHeight();
        float t = ColorMath.clamp(intensity, 0.0f, 1.0f);
        float edge = 18.0f + 10.0f * t;
        int outer = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.42f * t);
        int clear = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.0f);

        GlassRenderer.drawRoundedGradient(graphics, 0.0f, 0.0f, sw, edge, CornerRadii.ZERO, outer, clear, true);
        GlassRenderer.drawRoundedGradient(graphics, 0.0f, sh - edge, sw, edge, CornerRadii.ZERO, clear, outer, true);
        GlassRenderer.drawRoundedGradient(graphics, 0.0f, 0.0f, edge, sh, CornerRadii.ZERO, outer, clear, false);
        GlassRenderer.drawRoundedGradient(graphics, sw - edge, 0.0f, edge, sh, CornerRadii.ZERO, clear, outer, false);

        if (showCenterCue) {
            CpucFonts.drawCentered(
                graphics, CpucFonts.Face.DISPLAY_BOLD, cueText,
                sw * 0.5f, sh * 0.5f - 28.0f, 1.25f,
                ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.95f),
                true
            );
        }
    }

    // -------------------------------------------------------------------------
    // Public Getters & Settings
    // -------------------------------------------------------------------------

    public synchronized long getLastPrimaryMs() { return lastPrimaryMs; }
    public synchronized long getLastSecondaryMs() { return lastSecondaryMs; }
    public synchronized boolean wasLastPb() { return lastWasPb; }
    public synchronized int getCurrentStreak() { return currentStreak; }
    public synchronized boolean isAwaitingLiveRecovery() { return livePopStartNanos > 0L; }

    public synchronized double getRollingAvgReTotemMs() {
        return average(recentReTotemMs);
    }

    public synchronized double getRollingAvgDoubleHandMs() {
        return average(recentDoubleHandMs);
    }

    private static double average(Deque<Long> values) {
        if (values.isEmpty()) {
            return 0.0;
        }
        long sum = 0L;
        for (long v : values) {
            sum += v;
        }
        return (double) sum / values.size();
    }

    public ModeSetting<PracticeMode> practiceModeSetting() { return practiceMode; }
    public BoolSetting doublePopFollowUpSetting() { return doublePopFollowUp; }
    public BoolSetting soundCueSetting() { return soundCue; }
    public BoolSetting edgeFlashSetting() { return edgeFlash; }
    public KeybindSetting drillKeybindSetting() { return drillKeybind; }
}
