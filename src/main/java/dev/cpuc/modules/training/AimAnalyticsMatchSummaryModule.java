package dev.cpuc.modules.training;

import dev.cpuc.core.event.ChatReceiveEvent;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EntityAttackEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.TotemPopEvent;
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
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Real-time Aim Analytics &amp; Post-Match Breakdown Card.
 * <p>
 * Tracks swings landed vs missed (correlating {@code LocalPlayer.swing} with
 * {@link EntityAttackEvent}), crosshair-on-player-hitbox tracking percentage while an
 * opponent is within 6.0 blocks, crits, reach distance, combo streaks, and totem pops.
 * <p>
 * By default {@code showLiveAimPill} is {@code false} (zero combat clutter) while
 * {@code showPostMatchCard} is {@code true} (slides in a frosted-glass Match Breakdown
 * Card for 8 seconds after a match ends on PvPHQ/Hypixel/MCPvP/etc. and auto-saves the
 * match to {@link TrainingStatsStore}).
 */
public final class AimAnalyticsMatchSummaryModule extends HudModule {
    public static final String ID = "aim_analytics_summary";

    private static final float CARD_WIDTH = 224.0f;
    private static final float CARD_HEIGHT = 122.0f;
    private static final float PILL_HEIGHT = 22.0f;

    private static final long SWING_HIT_CORRELATION_MS = 85L;
    private static final long BLOCK_INTERACT_SUPPRESS_MS = 90L;
    private static final long COMBO_TIMEOUT_MS = 4_000L;
    private static final long MATCH_END_DEBOUNCE_MS = 10_000L;

    private static final Pattern LEGACY_COLOR_CODES = Pattern.compile("§[0-9a-fk-orA-FK-OR]");

    public static final List<String> MATCH_END_TRIGGERS = List.of(
        "match report",
        "victory!",
        "defeat!",
        "you won",
        "you lost",
        "winner:",
        "game over",
        "1st killer",
        "reward summary",
        "match ended",
        "match complete",
        "duel ended",
        "won the match",
        "won the duel",
        "won the game",
        "elo changes"
    );

    private static volatile AimAnalyticsMatchSummaryModule activeInstance;

    private final TrainingStatsStore statsStore;
    private final LongSupplier clockMs;

    private final BoolSetting showLiveAimPill;
    private final BoolSetting showPostMatchCard;
    private final NumberSetting cardDurationSec;
    private final NumberSetting trackingRange;

    private final SpringFloat cardPresenceSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    // Swing vs Hit correlation state
    private long lastAttackHitMs = -1L;
    private long pendingSwingMs = -1L;
    private long lastBlockInteractMs = -1L;

    // Live combo state
    private int currentCombo = 0;
    private int lastTargetEntityId = -1;
    private long lastComboHitMs = -1L;
    private int lastLocalHurtTime = 0;

    // Match summary card display state
    private TrainingStatsStore.MatchSummaryRecord lastMatchSummary;
    private long lastMatchSummaryShownMs = -1L;
    private long lastMatchEndTriggerMs = -1L;

    private boolean bound = false;

    public AimAnalyticsMatchSummaryModule() {
        this(TrainingStatsStore.getInstance(), System::currentTimeMillis);
    }

    public AimAnalyticsMatchSummaryModule(TrainingStatsStore statsStore, LongSupplier clockMs) {
        super(
            ID,
            "Aim Analytics & Summary",
            "Tracks hit accuracy, crosshair-on-target %, crits, reach, and slides in a post-match breakdown card.",
            Category.TRAINING,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            1.0f, 0.0f,
            -14.0f, 76.0f,
            1.0f,
            CARD_WIDTH, CARD_HEIGHT
        );
        this.statsStore = Objects.requireNonNull(statsStore, "statsStore");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");

        this.showLiveAimPill = boolSetting("show_live_aim_pill", "Live Aim Pill", "Show a compact live accuracy & tracking pill during combat (off by default for zero clutter).", false);
        this.showPostMatchCard = boolSetting("show_post_match_card", "Post-Match Card", "Slide in a frosted-glass Match Breakdown Card for 8s after a match ends.", true);
        this.cardDurationSec = numberSetting("card_duration", "Card Duration", "How long the Post-Match Breakdown Card stays visible.", 8.0, 4.0, 15.0, 1.0, "s");
        this.trackingRange = numberSetting("tracking_range", "Tracking Range", "Maximum distance to sample crosshair-on-player-hitbox tracking %.", 6.0, 3.0, 10.0, 0.5, "b");
    }

    public static AimAnalyticsMatchSummaryModule getActive() {
        return activeInstance;
    }

    public void bind(EventBus bus) {
        activeInstance = this;
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(EntityAttackEvent.class, this::onEntityAttack);
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
        bus.subscribe(ChatReceiveEvent.class, this::onChatReceive);
        bus.subscribe(TotemPopEvent.class, this::onTotemPop);
    }

    // -------------------------------------------------------------------------
    // Mixin & Event Hooks
    // -------------------------------------------------------------------------

    /**
     * Called by {@code TrainingActionMixin} when a block interaction occurs so block-placement
     * arm swings are not counted as missed melee swings.
     */
    public synchronized void onBlockInteract() {
        this.lastBlockInteractMs = clockMs.getAsLong();
        this.pendingSwingMs = -1L;
    }

    /**
     * Called by {@code TrainingSwingMixin} on {@code LocalPlayer.swing(InteractionHand)}.
     */
    public void onLocalSwing(InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) {
            return;
        }
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        onLocalMainHandSwing(clockMs.getAsLong());
    }

    public synchronized void onLocalMainHandSwing(long nowMs) {
        // Ignore right-click block placement swings
        if (lastBlockInteractMs > 0L && (nowMs - lastBlockInteractMs) <= BLOCK_INTERACT_SUPPRESS_MS) {
            return;
        }
        // If an attack hit already landed within correlation window, this swing was already recorded as a hit
        if (lastAttackHitMs > 0L && (nowMs - lastAttackHitMs) <= SWING_HIT_CORRELATION_MS) {
            lastAttackHitMs = -1L;
            return;
        }
        // Flush any previous unmatched swing as a miss before recording a new pending swing
        if (pendingSwingMs > 0L && (nowMs - pendingSwingMs) > SWING_HIT_CORRELATION_MS) {
            statsStore.recordSwing(false, false, 0.0);
        }
        pendingSwingMs = nowMs;
    }

    private void onEntityAttack(EntityAttackEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        if (!(event.target() instanceof LivingEntity)) {
            return;
        }
        onAttackLanded(event.targetEntityId(), event.critical(), event.reachDistance(), clockMs.getAsLong());
    }

    public synchronized void onAttackLanded(int targetEntityId, boolean critical, double reach, long nowMs) {
        // Consume any pending unmatched swing so this hit isn't double-counted as miss + hit
        pendingSwingMs = -1L;
        lastAttackHitMs = nowMs;

        statsStore.recordSwing(true, critical, reach);

        if (targetEntityId == lastTargetEntityId && lastComboHitMs > 0L && (nowMs - lastComboHitMs) <= COMBO_TIMEOUT_MS) {
            currentCombo++;
        } else {
            currentCombo = 1;
            lastTargetEntityId = targetEntityId;
        }
        lastComboHitMs = nowMs;
        statsStore.recordCombo(currentCombo);
    }

    private void onTotemPop(TotemPopEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        statsStore.recordTotemPop();
    }

    private void onChatReceive(ChatReceiveEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this) || event.isOverlay() || event.isCancelled()) {
            return;
        }
        if (!matchesMatchEnd(event.getRawText())) {
            return;
        }
        long now = clockMs.getAsLong();
        if (lastMatchEndTriggerMs > 0L && (now - lastMatchEndTriggerMs) < MATCH_END_DEBOUNCE_MS) {
            return;
        }
        if (!statsStore.hasSessionActivity()) {
            return;
        }
        lastMatchEndTriggerMs = now;
        triggerMatchSummary();
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            resetTransientState();
            return;
        }
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }

        long now = clockMs.getAsLong();
        flushExpiredPendingSwing(now);

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }
        LocalPlayer player = mc.player;

        // Reset combo if local player takes damage or combo timed out
        if (player.hurtTime > lastLocalHurtTime && player.hurtTime > 0) {
            currentCombo = 0;
        }
        lastLocalHurtTime = player.hurtTime;
        if (lastComboHitMs > 0L && (now - lastComboHitMs) > COMBO_TIMEOUT_MS) {
            currentCombo = 0;
        }

        // Crosshair-on-player-hitbox tracking % while an opponent is within range
        double maxDist = trackingRange.getDouble();
        double maxDistSq = maxDist * maxDist;
        AbstractClientPlayer nearest = null;
        double nearestDistSq = maxDistSq;
        for (AbstractClientPlayer other : mc.level.players()) {
            if (other == player || other.isSpectator() || !other.isAlive()) {
                continue;
            }
            double dSq = player.distanceToSqr(other);
            if (dSq <= nearestDistSq) {
                nearestDistSq = dSq;
                nearest = other;
            }
        }
        if (nearest != null) {
            Vec3 eye = player.getEyePosition();
            Vec3 end = eye.add(player.getLookAngle().scale(maxDist + 0.5));
            AABB targetBox = nearest.getBoundingBox().inflate(0.10);
            Optional<Vec3> hit = targetBox.clip(eye, end);
            statsStore.recordAimSample(hit.isPresent());
        }
    }

    public synchronized void flushExpiredPendingSwing(long nowMs) {
        if (pendingSwingMs > 0L && (nowMs - pendingSwingMs) > SWING_HIT_CORRELATION_MS) {
            pendingSwingMs = -1L;
            statsStore.recordSwing(false, false, 0.0);
        }
    }

    private synchronized void resetTransientState() {
        pendingSwingMs = -1L;
        lastAttackHitMs = -1L;
        currentCombo = 0;
        lastTargetEntityId = -1;
        lastComboHitMs = -1L;
        lastLocalHurtTime = 0;
    }

    /**
     * Finalizes the current match in {@link TrainingStatsStore}, persists it to disk,
     * and triggers the frosted-glass Post-Match Breakdown Card.
     */
    public synchronized TrainingStatsStore.MatchSummaryRecord triggerMatchSummary() {
        flushExpiredPendingSwing(clockMs.getAsLong());
        TrainingStatsStore.MatchSummaryRecord record = statsStore.finalizeMatch();
        this.lastMatchSummary = record;
        this.lastMatchSummaryShownMs = clockMs.getAsLong();
        this.currentCombo = 0;
        return record;
    }

    /**
     * Pure-Java check matching standard match-end announcements across PvPHQ, Hypixel, MCPvP, etc.
     */
    public static boolean matchesMatchEnd(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return false;
        }
        String clean = LEGACY_COLOR_CODES.matcher(rawMessage).replaceAll("").trim().toLowerCase(Locale.ROOT);
        if (clean.startsWith("<") && clean.contains(">")) {
            return false;
        }
        int colon = clean.indexOf(':');
        if (colon > 0 && colon < 24) {
            String before = clean.substring(0, colon).trim();
            boolean isServerBanner = before.contains("winner") || before.contains("match")
                || before.contains("elo") || before.contains("►") || before.contains("»");
            if (!isServerBanner && !before.contains(" ")) {
                return false;
            }
        }
        for (String trigger : MATCH_END_TRIGGERS) {
            if (clean.contains(trigger)) {
                return true;
            }
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // HUD Rendering
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = TrainingRenderSupport.frameDelta();
        long nowMs = clockMs.getAsLong();
        long cardWindowMs = Math.round(cardDurationSec.getDouble() * 1_000.0);

        TrainingStatsStore.MatchSummaryRecord cardRecord = null;
        float cardFade = 0.0f;

        if (previewMode) {
            cardRecord = new TrainingStatsStore.MatchSummaryRecord(
                nowMs, 78.4, 14, 38, 66.0, 88.0, 146.0, 4, 6, 2.86, 124
            );
            cardFade = 1.0f;
        } else if (showPostMatchCard.isEnabled()) {
            synchronized (this) {
                if (lastMatchSummary != null && lastMatchSummaryShownMs > 0L) {
                    long age = nowMs - lastMatchSummaryShownMs;
                    if (age >= 0L && age <= cardWindowMs) {
                        cardRecord = lastMatchSummary;
                        float frac = (float) age / Math.max(1.0f, (float) cardWindowMs);
                        cardFade = frac > 0.85f ? ColorMath.clamp(1.0f - (frac - 0.85f) / 0.15f, 0.0f, 1.0f) : 1.0f;
                    }
                }
            }
        }

        boolean showingCard = cardRecord != null && cardFade > 0.01f;
        cardPresenceSpring.setTarget(showingCard ? 1.0f : 0.0f);
        float cardPresence = ColorMath.clamp(cardPresenceSpring.update(dt), 0.0f, 1.0f);

        if (showingCard && (previewMode || cardPresence > 0.02f)) {
            TrainingRenderSupport.updateSize(this, CARD_WIDTH, CARD_HEIGHT);
            float alpha = previewMode ? 1.0f : (cardPresence * cardFade);
            float slideX = previewMode ? 0.0f : ((1.0f - cardPresence) * 18.0f);
            renderMatchCard(graphics, cardRecord, alpha, slideX);
            return;
        }

        // Optional live aim pill (OFF by default for zero combat clutter)
        if (!previewMode && showLiveAimPill.isEnabled()) {
            renderLiveAimPill(graphics);
        } else {
            TrainingRenderSupport.updateSize(this, CARD_WIDTH, CARD_HEIGHT);
        }
    }

    private void renderMatchCard(
        GuiGraphicsExtractor graphics,
        TrainingStatsStore.MatchSummaryRecord rec,
        float alpha,
        float slideX
    ) {
        Theme theme = TrainingRenderSupport.theme();
        GlassStyle style = TrainingRenderSupport.glassStyle();
        CornerRadii radii = TrainingRenderSupport.cornerRadii(this);

        TrainingRenderSupport.beginTransform(graphics, this);
        try {
            graphics.pose().translate(slideX, 0.0f);

            GlassRenderer.drawGlassPanel(
                graphics,
                0.0f, 0.0f, CARD_WIDTH, CARD_HEIGHT,
                radii,
                style.withGlassOpacity(style.glassOpacity() * alpha),
                0.62f,
                0.42f
            );

            GlassRenderer.drawRoundedRect(
                graphics,
                0.0f, 0.0f, CARD_WIDTH, CARD_HEIGHT,
                radii,
                0,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.48f * alpha),
                1.0f
            );

            // Top prismatic accent bar
            GlassRenderer.drawRoundedGradient(
                graphics,
                10.0f, 3.0f, CARD_WIDTH - 20.0f, 2.0f,
                CornerRadii.pill(2.0f),
                ColorMath.withAlphaF(theme.accentPrimary(), alpha),
                ColorMath.withAlphaF(theme.accentSecondary(), alpha)
            );

            // Header
            CpucFonts.drawKicker(graphics, "MATCH BREAKDOWN", 10.0f, 10.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), alpha), 0.78f);
            String dur = TrainingRenderSupport.formatDurationMmSs(rec.durationSec());
            float durW = CpucFonts.width(CpucFonts.Face.MONO, dur);
            CpucFonts.drawMono(graphics, dur, Math.round(CARD_WIDTH - durW - 10.0f), 9,
                ColorMath.withAlphaF(theme.textMuted(), alpha));

            // 2-column metric grid
            int labelCol = ColorMath.withAlphaF(theme.textSecondary(), alpha);
            int valCol = ColorMath.withAlphaF(theme.textPrimary(), alpha);
            int accentVal = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_EMERALD, alpha);
            int goldVal = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_GOLD, alpha);

            float col1 = 10.0f;
            float col2 = 118.0f;
            float rowY = 26.0f;
            float rowStep = 22.0f;

            drawMetricCell(graphics, col1, rowY, "ACCURACY", String.format(Locale.ROOT, "%.1f%%", rec.hitAccuracyPct()), labelCol, accentVal);
            drawMetricCell(graphics, col2, rowY, "CRITS", rec.critCount() + " / " + rec.totalHits(), labelCol, valCol);

            rowY += rowStep;
            drawMetricCell(graphics, col1, rowY, "AVG CRYSTAL", formatMsOrDash(rec.avgCrystalMs()), labelCol, valCol);
            drawMetricCell(graphics, col2, rowY, "AVG ANCHOR", formatMsOrDash(rec.avgAnchorMs()), labelCol, valCol);

            rowY += rowStep;
            drawMetricCell(graphics, col1, rowY, "RE-TOTEM", formatMsOrDash(rec.avgReTotemMs()), labelCol, goldVal);
            drawMetricCell(graphics, col2, rowY, "MAX COMBO", rec.maxCombo() + "x", labelCol, valCol);

            rowY += rowStep;
            drawMetricCell(graphics, col1, rowY, "TOTEM POPS", Integer.toString(rec.totemsPopped()), labelCol, goldVal);
            drawMetricCell(graphics, col2, rowY, "AVG REACH", rec.avgReach() > 0.0 ? String.format(Locale.ROOT, "%.2fb", rec.avgReach()) : "--", labelCol, valCol);
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    private static void drawMetricCell(
        GuiGraphicsExtractor graphics,
        float x,
        float y,
        String label,
        String value,
        int labelColor,
        int valueColor
    ) {
        CpucFonts.drawScaled(graphics, CpucFonts.Face.MONO, label, x, y, 0.72f, labelColor, false);
        CpucFonts.drawMono(graphics, value, Math.round(x), Math.round(y + 8.0f), valueColor);
    }

    private void renderLiveAimPill(GuiGraphicsExtractor graphics) {
        double hitAcc = statsStore.getSessionHitAccuracyPct();
        double trackPct = statsStore.getSessionAimTrackingPct();
        String text = String.format(Locale.ROOT, "ACC %.0f%%  TRK %.0f%%", hitAcc, trackPct);
        float tw = CpucFonts.width(CpucFonts.Face.MONO, text);
        float pillW = Math.max(124.0f, tw + 20.0f);
        TrainingRenderSupport.updateSize(this, pillW, PILL_HEIGHT);

        Theme theme = TrainingRenderSupport.theme();
        GlassStyle style = TrainingRenderSupport.glassStyle();
        CornerRadii radii = TrainingRenderSupport.cornerRadii(this);

        TrainingRenderSupport.beginTransform(graphics, this);
        try {
            GlassRenderer.drawGlassPanel(graphics, 0.0f, 0.0f, pillW, PILL_HEIGHT, radii, style, 0.45f, 0.20f);
            int textY = Math.round((PILL_HEIGHT - CpucFonts.lineHeight()) * 0.5f) + 1;
            CpucFonts.drawMono(graphics, text, 10, textY, theme.textPrimary());
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    private static String formatMsOrDash(double ms) {
        return ms > 0.0 ? String.format(Locale.ROOT, "%.0fms", ms) : "--";
    }

    // -------------------------------------------------------------------------
    // Public Getters & Settings
    // -------------------------------------------------------------------------

    public synchronized TrainingStatsStore.MatchSummaryRecord getLastMatchSummary() {
        return lastMatchSummary;
    }

    public double getLiveHitAccuracyPct() {
        return statsStore.getSessionHitAccuracyPct();
    }

    public double getLiveAimTrackingPct() {
        return statsStore.getSessionAimTrackingPct();
    }

    public BoolSetting showLiveAimPillSetting() { return showLiveAimPill; }
    public BoolSetting showPostMatchCardSetting() { return showPostMatchCard; }
    public NumberSetting cardDurationSecSetting() { return cardDurationSec; }
    public NumberSetting trackingRangeSetting() { return trackingRange; }
}
