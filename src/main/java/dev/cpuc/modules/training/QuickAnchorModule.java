package dev.cpuc.modules.training;

import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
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
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * <b>Quick Anchoring</b> — Free-flow Respawn Anchor Speed &amp; Cleanliness Tracker.
 * <p>
 * Zero rigid step-locking and zero "wrong slot" interruptions. Automatically detects every real
 * Respawn Anchor sequence ({@code Place -> Glowstone Charge -> Safe-Slot Detonate}) — whether
 * standing or sneaking, holding an offhand Totem, or detonating an already-placed anchor — and
 * displays live ms, {@code P->C / C->D} split breakdown, rolling average, letter grade
 * ({@code S+ <140ms}, {@code S <200ms}, {@code A <300ms}, {@code B >=300ms}), PB badge, and
 * non-blocking Wasted-Glowstone warnings.
 */
public final class QuickAnchorModule extends HudModule {
    public static final String ID = "quick_anchor";

    public static final String MISTAKE_WASTED_GLOWSTONE =
        "Wasted Glowstone! Switch off Glowstone to detonate";

    private static final long TRACKING_EXPIRY_NS = 5_000_000_000L;
    private static final long RESULT_DISPLAY_NS = 4_800_000_000L;
    private static final long MISTAKE_DISPLAY_NS = 2_400_000_000L;
    private static final long DEDUPE_NS = 20_000_000L; // 20ms offhand/mainhand dedup guard
    private static final int ROLLING_WINDOW = 10;
    private static final float BASE_HEIGHT = 26.0f;
    private static final float BREAKDOWN_HEIGHT = 40.0f;

    private static volatile QuickAnchorModule activeInstance;

    private record PendingAnchor(long placedNanos, long chargedNanos) {
    }

    public record AnchorResult(
        long totalMs,
        long placeToChargeMs,
        long chargeToDetonateMs,
        boolean fullSequence,
        boolean isPb,
        String grade,
        long timestampNanos
    ) {
    }

    private final TrainingStatsStore statsStore;
    private final LongSupplier nanoClock;

    private final BoolSetting showBreakdown;
    private final BoolSetting soundFeedback;
    private final BoolSetting wastedGlowstoneAlert;

    private final SpringFloat presenceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat mistakeSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);

    // Tracked anchors by BlockPos.asLong() so even multi-anchor chains work seamlessly
    private final Map<Long, PendingAnchor> trackedAnchors = new HashMap<>();
    private long lastEventPosKey = Long.MIN_VALUE;
    private int lastEventKind = 0; // 1=place, 2=charge, 3=detonate, 4=wasted
    private long lastEventNanos = -1L;

    // Live stage indicator (for active in-progress anchor feedback)
    private int liveStage = 0; // 0=idle, 1=placed, 2=charged
    private long liveStageNanos = -1L;
    private long livePlaceToChargeMs = -1L;

    // Completed results & mistakes
    private final Deque<Long> recentTotalMs = new ArrayDeque<>();
    private AnchorResult lastResult = null;
    private String lastMistake = "";
    private long lastMistakeNanos = -1L;
    private int cleanStreak = 0;

    private boolean bound = false;

    public QuickAnchorModule() {
        this(TrainingStatsStore.getInstance(), System::nanoTime);
    }

    public QuickAnchorModule(TrainingStatsStore statsStore, LongSupplier nanoClock) {
        super(
            ID,
            "Quick Anchoring",
            "Free-flow Respawn Anchor speed tracker (Place -> Charge -> Detonate) with split ms, grades, PB & wasted-glowstone warning.",
            Category.TRAINING,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.0f,
            0.0f, 22.0f,
            1.0f,
            210.0f, BREAKDOWN_HEIGHT
        );
        this.statsStore = Objects.requireNonNull(statsStore, "statsStore");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");

        this.showBreakdown = boolSetting("show_breakdown", "Split Breakdown", "Show Place->Charge and Charge->Detonate split times plus rolling average.", true);
        this.soundFeedback = boolSetting("sound_feedback", "Audio Feedback", "Play crisp chimes on clean detonations and a low tone on wasted glowstone.", true);
        this.wastedGlowstoneAlert = boolSetting("wasted_glowstone_alert", "Wasted Glowstone Alert", "Warn when clicking an already-charged anchor with Glowstone.", true);
    }

    public static QuickAnchorModule getActive() {
        return activeInstance;
    }

    public void bind(EventBus bus) {
        activeInstance = this;
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            synchronized (this) {
                trackedAnchors.clear();
                liveStage = 0;
                liveStageNanos = -1L;
            }
            return;
        }
        long now = nanoClock.getAsLong();
        synchronized (this) {
            if (!trackedAnchors.isEmpty()) {
                Iterator<Map.Entry<Long, PendingAnchor>> it = trackedAnchors.entrySet().iterator();
                while (it.hasNext()) {
                    PendingAnchor p = it.next().getValue();
                    long ref = p.chargedNanos() > 0L ? p.chargedNanos() : p.placedNanos();
                    if (now - ref > TRACKING_EXPIRY_NS) {
                        it.remove();
                    }
                }
            }
            if (liveStage > 0 && liveStageNanos > 0L && (now - liveStageNanos) > TRACKING_EXPIRY_NS) {
                liveStage = 0;
                liveStageNanos = -1L;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Grade Rubric
    // -------------------------------------------------------------------------

    public static String gradeForMs(long ms) {
        if (ms < 140L) {
            return "S+";
        }
        if (ms < 200L) {
            return "S";
        }
        if (ms < 300L) {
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
    // Mixin & Pure-Java Action Hooks
    // -------------------------------------------------------------------------

    public void onAnchorPlaced(long posKey) {
        onAnchorPlaced(posKey, nanoClock.getAsLong());
    }

    public synchronized void onAnchorPlaced(long posKey, long nowNanos) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        if (isDuplicate(posKey, 1, nowNanos)) {
            return;
        }
        trackedAnchors.put(posKey, new PendingAnchor(nowNanos, -1L));
        liveStage = 1;
        liveStageNanos = nowNanos;
        livePlaceToChargeMs = -1L;
    }

    public void onAnchorCharged(long posKey, int existingCharge) {
        onAnchorCharged(posKey, existingCharge, nanoClock.getAsLong());
    }

    /**
     * Reports a Glowstone right-click on a Respawn Anchor.
     * If {@code existingCharge > 0}, fires a non-blocking Wasted-Glowstone alert without locking the tracker.
     */
    public synchronized void onAnchorCharged(long posKey, int existingCharge, long nowNanos) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        if (existingCharge > 0) {
            if (isDuplicate(posKey, 4, nowNanos)) {
                return;
            }
            flagWastedGlowstone(nowNanos);
            return;
        }
        if (isDuplicate(posKey, 2, nowNanos)) {
            return;
        }
        PendingAnchor existing = trackedAnchors.get(posKey);
        long placedNs = (existing != null && existing.placedNanos() > 0L && (nowNanos - existing.placedNanos()) <= TRACKING_EXPIRY_NS)
            ? existing.placedNanos()
            : -1L;
        trackedAnchors.put(posKey, new PendingAnchor(placedNs, nowNanos));
        liveStage = 2;
        liveStageNanos = nowNanos;
        livePlaceToChargeMs = placedNs > 0L ? toPositiveMs(nowNanos - placedNs) : -1L;

        if (soundFeedback.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.STEP_CLICK, 1.18f);
        }
    }

    public void onAnchorDetonated(long posKey) {
        onAnchorDetonated(posKey, nanoClock.getAsLong());
    }

    /**
     * Reports a safe-slot (non-Glowstone) right-click detonation on a charged Respawn Anchor.
     */
    public synchronized AnchorResult onAnchorDetonated(long posKey, long nowNanos) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return null;
        }
        if (isDuplicate(posKey, 3, nowNanos)) {
            return null;
        }
        PendingAnchor pending = trackedAnchors.remove(posKey);
        if (pending == null && !trackedAnchors.isEmpty()) {
            // Fallback: match the most recently charged anchor within 3s in case blockpos shifted slightly
            long bestKey = Long.MIN_VALUE;
            long bestTime = -1L;
            for (Map.Entry<Long, PendingAnchor> e : trackedAnchors.entrySet()) {
                long t = e.getValue().chargedNanos() > 0L ? e.getValue().chargedNanos() : e.getValue().placedNanos();
                if (t > bestTime && (nowNanos - t) <= 3_000_000_000L) {
                    bestTime = t;
                    bestKey = e.getKey();
                }
            }
            if (bestKey != Long.MIN_VALUE) {
                pending = trackedAnchors.remove(bestKey);
            }
        }

        liveStage = 0;
        liveStageNanos = -1L;
        livePlaceToChargeMs = -1L;

        if (pending == null) {
            return null;
        }

        long placedNs = pending.placedNanos();
        long chargedNs = pending.chargedNanos();
        long startNs = placedNs > 0L ? placedNs : chargedNs;
        if (startNs <= 0L || (nowNanos - startNs) > TRACKING_EXPIRY_NS) {
            return null;
        }

        boolean fullSeq = placedNs > 0L && chargedNs > 0L;
        long totalMs = toPositiveMs(nowNanos - startNs);
        long p2cMs = fullSeq ? toPositiveMs(chargedNs - placedNs) : -1L;
        long c2dMs = chargedNs > 0L ? toPositiveMs(nowNanos - chargedNs) : -1L;

        boolean isPb = fullSeq && statsStore.recordAnchorCombo(totalMs);
        if (!fullSeq && statsStore.getBestAnchorComboMs() == TrainingStatsStore.UNSET_MS) {
            // Don't pollute full-sequence PB with charge-only detonations; still track rolling avg
        }

        recentTotalMs.addLast(totalMs);
        while (recentTotalMs.size() > ROLLING_WINDOW) {
            recentTotalMs.removeFirst();
        }
        cleanStreak++;

        String grade = gradeForMs(totalMs);
        AnchorResult result = new AnchorResult(totalMs, p2cMs, c2dMs, fullSeq, isPb, grade, nowNanos);
        this.lastResult = result;

        if (soundFeedback.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.CYCLE_COMPLETE);
        }
        return result;
    }

    private void flagWastedGlowstone(long nowNanos) {
        statsStore.recordWastedGlowstone();
        cleanStreak = 0;
        if (!wastedGlowstoneAlert.isEnabled()) {
            return;
        }
        lastMistake = MISTAKE_WASTED_GLOWSTONE;
        lastMistakeNanos = nowNanos;
        mistakeSpring.snapTo(1.0f);
        mistakeSpring.setTarget(0.0f);
        if (soundFeedback.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.MISTAKE_BASS);
        }
    }

    private boolean isDuplicate(long posKey, int kind, long nowNanos) {
        if (posKey == lastEventPosKey && kind == lastEventKind && lastEventNanos > 0L
            && (nowNanos - lastEventNanos) < DEDUPE_NS) {
            return true;
        }
        lastEventPosKey = posKey;
        lastEventKind = kind;
        lastEventNanos = nowNanos;
        return false;
    }

    private static long toPositiveMs(long deltaNanos) {
        return Math.max(1L, Math.round(Math.max(1_000_000L, deltaNanos) / 1_000_000.0));
    }

    // -------------------------------------------------------------------------
    // HUD Rendering (Ultra-Clean Free-Flow Anchor Speed Card)
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = TrainingRenderSupport.frameDelta();
        long nowNs = nanoClock.getAsLong();

        AnchorResult res;
        int stage;
        long stageP2C;
        String mistake;
        long mistakeAgeNs;
        double avgMs;
        int streak;

        synchronized (this) {
            res = this.lastResult;
            stage = this.liveStage;
            stageP2C = this.livePlaceToChargeMs;
            mistake = this.lastMistake;
            mistakeAgeNs = this.lastMistakeNanos > 0L ? (nowNs - this.lastMistakeNanos) : Long.MAX_VALUE;
            avgMs = getRollingAvgMs();
            streak = this.cleanStreak;
        }

        boolean showMistake = !previewMode && !mistake.isEmpty() && mistakeAgeNs >= 0L && mistakeAgeNs <= MISTAKE_DISPLAY_NS;
        float mistakeGlow = ColorMath.clamp(mistakeSpring.update(dt), 0.0f, 1.0f);

        boolean showCard;
        float fadeAlpha = 1.0f;
        String primaryLine;
        String secondaryLine = null;
        String badgeText;
        int accentCol;

        if (previewMode) {
            showCard = true;
            primaryLine = "ANCHOR 134ms";
            secondaryLine = showBreakdown.isEnabled() ? "P→C 62ms · C→D 72ms · AVG 152ms" : null;
            badgeText = "S+";
            accentCol = TrainingRenderSupport.COLOR_GOLD;
        } else if (showMistake) {
            showCard = true;
            float frac = (float) mistakeAgeNs / (float) MISTAKE_DISPLAY_NS;
            fadeAlpha = frac > 0.78f ? ColorMath.clamp(1.0f - (frac - 0.78f) / 0.22f, 0.0f, 1.0f) : 1.0f;
            primaryLine = "WASTED GLOWSTONE!";
            secondaryLine = "Switch off Glowstone before detonating";
            badgeText = "WARN";
            accentCol = TrainingRenderSupport.COLOR_CRIMSON;
        } else if (stage == 2) {
            showCard = true;
            primaryLine = stageP2C > 0L
                ? ("CHARGED " + stageP2C + "ms • DETONATE")
                : "ANCHOR CHARGED • DETONATE";
            secondaryLine = showBreakdown.isEnabled() && avgMs > 0.0
                ? String.format("AVG %.0fms · STREAK %dx", avgMs, streak)
                : null;
            badgeText = "GO";
            accentCol = TrainingRenderSupport.COLOR_AMBER;
        } else if (stage == 1) {
            showCard = true;
            primaryLine = "ANCHOR PLACED • CHARGE";
            secondaryLine = showBreakdown.isEnabled() && avgMs > 0.0
                ? String.format("AVG %.0fms · STREAK %dx", avgMs, streak)
                : null;
            badgeText = "1/3";
            accentCol = TrainingRenderSupport.COLOR_CYAN;
        } else if (res != null && (nowNs - res.timestampNanos()) <= RESULT_DISPLAY_NS) {
            showCard = true;
            long ageNs = nowNs - res.timestampNanos();
            float frac = (float) ageNs / (float) RESULT_DISPLAY_NS;
            fadeAlpha = frac > 0.80f ? ColorMath.clamp(1.0f - (frac - 0.80f) / 0.20f, 0.0f, 1.0f) : 1.0f;
            primaryLine = (res.fullSequence() ? "ANCHOR " : "DET ") + res.totalMs() + "ms";
            if (showBreakdown.isEnabled()) {
                if (res.fullSequence()) {
                    secondaryLine = String.format("P→C %dms · C→D %dms · AVG %.0fms",
                        res.placeToChargeMs(), res.chargeToDetonateMs(), avgMs > 0.0 ? avgMs : (double) res.totalMs());
                } else {
                    secondaryLine = String.format("CHARGE→DET %dms · AVG %.0fms",
                        res.totalMs(), avgMs > 0.0 ? avgMs : (double) res.totalMs());
                }
            }
            badgeText = res.isPb() ? "PB" : res.grade();
            accentCol = res.isPb() ? TrainingRenderSupport.COLOR_GOLD : gradeColor(res.grade());
        } else {
            showCard = false;
            fadeAlpha = 0.0f;
            primaryLine = "ANCHOR 134ms";
            badgeText = "S+";
            accentCol = TrainingRenderSupport.COLOR_GOLD;
        }

        presenceSpring.setTarget(showCard ? 1.0f : 0.0f);
        float presence = ColorMath.clamp(presenceSpring.update(dt), 0.0f, 1.0f);

        float primaryW = CpucFonts.width(CpucFonts.Face.MONO, primaryLine);
        float badgeW = Math.max(26.0f, CpucFonts.width(CpucFonts.Face.MONO, badgeText) + 10.0f);
        float topRowW = 12.0f + primaryW + 10.0f + badgeW + 8.0f;
        float subRowW = secondaryLine != null
            ? (12.0f + CpucFonts.scaledWidth(CpucFonts.Face.MONO, secondaryLine, 0.78f) + 10.0f)
            : 0.0f;
        float cardW = Math.max(166.0f, Math.max(topRowW, subRowW));
        float cardH = secondaryLine != null ? BREAKDOWN_HEIGHT : BASE_HEIGHT;
        TrainingRenderSupport.updateSize(this, cardW, cardH);

        float alpha = previewMode ? 1.0f : (presence * fadeAlpha);
        if (!showCard || alpha <= 0.02f) {
            return;
        }

        Theme theme = TrainingRenderSupport.theme();
        GlassStyle style = TrainingRenderSupport.glassStyle();
        CornerRadii radii = TrainingRenderSupport.cornerRadii(this);

        TrainingRenderSupport.beginTransform(graphics, this);
        try {
            GlassRenderer.drawGlassPanel(
                graphics, 0.0f, 0.0f, cardW, cardH, radii,
                style.withGlassOpacity(style.glassOpacity() * alpha),
                0.50f, showMistake ? (0.55f + 0.35f * mistakeGlow) : 0.30f
            );

            GlassRenderer.drawRoundedRect(
                graphics, 0.0f, 0.0f, cardW, cardH, radii,
                showMistake ? ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.16f * alpha) : 0,
                ColorMath.withAlphaF(accentCol, (showMistake ? 0.85f : 0.45f) * alpha),
                1.0f
            );

            // Left accent bar
            GlassRenderer.drawRoundedRect(
                graphics, 3.0f, 5.0f, 2.5f, cardH - 10.0f, 1.25f,
                ColorMath.withAlphaF(accentCol, alpha)
            );

            int topTextY = secondaryLine != null ? 7 : Math.round((cardH - CpucFonts.lineHeight()) * 0.5f) + 1;
            CpucFonts.drawMono(graphics, primaryLine, 11, topTextY, ColorMath.withAlphaF(theme.textPrimary(), alpha));

            // Grade / status chip
            float chipH = 15.0f;
            float chipX = cardW - badgeW - 6.0f;
            float chipY = secondaryLine != null ? 5.5f : (cardH - chipH) * 0.5f;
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
                    ColorMath.withAlphaF(showMistake ? 0xFFFCA5A5 : theme.textSecondary(), alpha),
                    false
                );
            }
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    // -------------------------------------------------------------------------
    // Public Getters & Settings
    // -------------------------------------------------------------------------

    public synchronized AnchorResult getLastResult() { return lastResult; }
    public synchronized String getLastMistake() { return lastMistake; }
    public synchronized int getCleanStreak() { return cleanStreak; }
    public synchronized int getLiveStage() { return liveStage; }

    public synchronized double getRollingAvgMs() {
        if (recentTotalMs.isEmpty()) {
            return 0.0;
        }
        long sum = 0L;
        for (long v : recentTotalMs) {
            sum += v;
        }
        return (double) sum / recentTotalMs.size();
    }

    public BoolSetting showBreakdownSetting() { return showBreakdown; }
    public BoolSetting soundFeedbackSetting() { return soundFeedback; }
    public BoolSetting wastedGlowstoneAlertSetting() { return wastedGlowstoneAlert; }
}
