package dev.cpuc.modules.training;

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
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;

/**
 * Ultra-minimal live Crystal &amp; Respawn Anchor combo speed timer.
 * <p>
 * Tracks real player actions in exact milliseconds:
 * <ul>
 *   <li>Crystal Combo: Obsidian placement &rarr; End Crystal placement &rarr; End Crystal detonate
 *       (and standalone End Crystal place &rarr; detonate)</li>
 *   <li>Anchor Combo: Respawn Anchor placement &rarr; Glowstone charge &rarr; Safe-slot detonate</li>
 * </ul>
 * Only appears cleanly for ~4.5s after a completed combo (or always in HUD Editor {@code previewMode}).
 */
public final class CrystalAnchorTimerModule extends HudModule {
    public static final String ID = "crystal_anchor_timer";

    private static final float PILL_HEIGHT = 24.0f;
    private static final float MIN_PILL_WIDTH = 166.0f;
    private static final long CRYSTAL_WINDOW_NS = 2_200_000_000L; // 2.2s
    private static final long ANCHOR_WINDOW_NS = 2_800_000_000L;  // 2.8s

    private static volatile CrystalAnchorTimerModule activeInstance;

    public enum ComboType {
        NONE,
        CRYSTAL,
        ANCHOR
    }

    private final TrainingStatsStore statsStore;
    private final LongSupplier nanoClock;

    private final BoolSetting showCrystal;
    private final BoolSetting showAnchor;
    private final BoolSetting pbSoundCue;
    private final NumberSetting displayDurationSec;

    private final SpringFloat presenceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat pbFlashSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    // Crystal combo state machine
    private long obsidianPlacedNanos = -1L;
    private long obsidianPosKey = 0L;
    private long crystalPlacedNanos = -1L;
    private boolean crystalHadRecentObsidian = false;
    private long crystalComboStartNanos = -1L;

    // Anchor combo state machine
    private long anchorPlacedNanos = -1L;
    private long anchorPlacedPosKey = 0L;
    private long anchorChargedNanos = -1L;
    private long anchorChargedPosKey = 0L;
    private long anchorComboStartNanos = -1L;

    // Last completed combo display state
    private ComboType lastComboType = ComboType.NONE;
    private long lastComboMs = -1L;
    private long lastPlaceToBreakMs = -1L;
    private boolean lastWasPb = false;
    private long lastDisplayNanos = -1L;

    private boolean bound = false;

    public CrystalAnchorTimerModule() {
        this(TrainingStatsStore.getInstance(), System::nanoTime);
    }

    public CrystalAnchorTimerModule(TrainingStatsStore statsStore, LongSupplier nanoClock) {
        super(
            ID,
            "Crystal & Anchor Timer",
            "Live millisecond Crystal & Respawn Anchor combo speed pill with Personal Best tracking.",
            Category.TRAINING,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.0f,
            0.0f, 24.0f,
            1.0f,
            188.0f, PILL_HEIGHT
        );
        this.statsStore = Objects.requireNonNull(statsStore, "statsStore");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");

        this.showCrystal = boolSetting("show_crystal", "Track Crystal Combos", "Measure Obsidian/Crystal placement to detonation time.", true);
        this.showAnchor = boolSetting("show_anchor", "Track Anchor Combos", "Measure Anchor placement, Glowstone charge, and detonation time.", true);
        this.pbSoundCue = boolSetting("pb_sound_cue", "PB Sound Cue", "Play a crisp chime when beating a Personal Best combo.", true);
        this.displayDurationSec = numberSetting("display_duration", "Visible Duration", "How long the pill remains visible after a combo.", 4.5, 1.5, 10.0, 0.5, "s");
    }

    public static CrystalAnchorTimerModule getActive() {
        return activeInstance;
    }

    public void bind(EventBus bus) {
        activeInstance = this;
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(EntityAttackEvent.class, this::onEntityAttack);
    }

    private void onEntityAttack(EntityAttackEvent event) {
        if (!TrainingRenderSupport.isModuleEffectivelyEnabled(this)) {
            return;
        }
        if (event.target() instanceof EndCrystal) {
            onCrystalAttacked();
        }
    }

    // -------------------------------------------------------------------------
    // Action Hooks (Mixin + Pure-Java Testable Overloads)
    // -------------------------------------------------------------------------

    public void onObsidianPlaced(long blockPosKey) {
        onObsidianPlaced(blockPosKey, nanoClock.getAsLong());
    }

    public synchronized void onObsidianPlaced(long blockPosKey, long nowNanos) {
        if (!showCrystal.isEnabled()) {
            return;
        }
        this.obsidianPlacedNanos = nowNanos;
        this.obsidianPosKey = blockPosKey;
    }

    public void onCrystalPlaced(long supportBlockPosKey) {
        onCrystalPlaced(supportBlockPosKey, nanoClock.getAsLong());
    }

    public synchronized void onCrystalPlaced(long supportBlockPosKey, long nowNanos) {
        if (!showCrystal.isEnabled()) {
            return;
        }
        this.crystalPlacedNanos = nowNanos;
        boolean recentObby = obsidianPlacedNanos > 0L
            && (nowNanos - obsidianPlacedNanos) >= 0L
            && (nowNanos - obsidianPlacedNanos) <= CRYSTAL_WINDOW_NS;
        // Prefer exact block match, or any very recent obsidian placement (< 1.5s) in fast double-crystal chains
        boolean matchedObby = recentObby && (supportBlockPosKey == obsidianPosKey || (nowNanos - obsidianPlacedNanos) <= 1_500_000_000L);
        this.crystalHadRecentObsidian = matchedObby;
        this.crystalComboStartNanos = matchedObby ? obsidianPlacedNanos : nowNanos;
        // Consume obsidian timestamp so subsequent standalone crystals don't reuse stale obsidian
        this.obsidianPlacedNanos = -1L;
    }

    public void onCrystalAttacked() {
        onCrystalAttacked(nanoClock.getAsLong());
    }

    /**
     * Completes a pending crystal combo and records elapsed ms if a crystal was placed recently.
     *
     * @return completed combo duration in ms, or {@code -1L} if no pending crystal placement was active
     */
    public synchronized long onCrystalAttacked(long nowNanos) {
        if (!showCrystal.isEnabled() || crystalPlacedNanos <= 0L) {
            return -1L;
        }
        long sincePlaceNs = nowNanos - crystalPlacedNanos;
        long startNs = crystalComboStartNanos > 0L ? crystalComboStartNanos : crystalPlacedNanos;
        long totalNs = nowNanos - startNs;

        // Clear pending state immediately to avoid double-recording
        crystalPlacedNanos = -1L;
        crystalComboStartNanos = -1L;
        crystalHadRecentObsidian = false;

        if (sincePlaceNs < 0L || sincePlaceNs > CRYSTAL_WINDOW_NS || totalNs < 0L || totalNs > CRYSTAL_WINDOW_NS * 2L) {
            return -1L;
        }

        long totalMs = Math.max(1L, Math.round(totalNs / 1_000_000.0));
        long placeBreakMs = Math.max(1L, Math.round(sincePlaceNs / 1_000_000.0));
        boolean isPb = statsStore.recordCrystalCombo(totalMs);

        this.lastComboType = ComboType.CRYSTAL;
        this.lastComboMs = totalMs;
        this.lastPlaceToBreakMs = placeBreakMs;
        this.lastWasPb = isPb;
        this.lastDisplayNanos = nowNanos;

        if (isPb) {
            pbFlashSpring.snapTo(1.0f);
            pbFlashSpring.setTarget(0.0f);
            if (pbSoundCue.isEnabled()) {
                TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.PB_CHIME);
            }
        }
        return totalMs;
    }

    public void onAnchorPlaced(long blockPosKey) {
        onAnchorPlaced(blockPosKey, nanoClock.getAsLong());
    }

    public synchronized void onAnchorPlaced(long blockPosKey, long nowNanos) {
        if (!showAnchor.isEnabled()) {
            return;
        }
        this.anchorPlacedNanos = nowNanos;
        this.anchorPlacedPosKey = blockPosKey;
        this.anchorChargedNanos = -1L;
        this.anchorComboStartNanos = nowNanos;
    }

    public void onAnchorCharged(long blockPosKey) {
        onAnchorCharged(blockPosKey, nanoClock.getAsLong());
    }

    public synchronized void onAnchorCharged(long blockPosKey, long nowNanos) {
        if (!showAnchor.isEnabled()) {
            return;
        }
        this.anchorChargedNanos = nowNanos;
        this.anchorChargedPosKey = blockPosKey;

        boolean hasRecentPlace = anchorPlacedNanos > 0L
            && (nowNanos - anchorPlacedNanos) >= 0L
            && (nowNanos - anchorPlacedNanos) <= ANCHOR_WINDOW_NS
            && (blockPosKey == anchorPlacedPosKey || (nowNanos - anchorPlacedNanos) <= 1_800_000_000L);
        this.anchorComboStartNanos = hasRecentPlace ? anchorPlacedNanos : nowNanos;
    }

    public void onAnchorDetonated(long blockPosKey) {
        onAnchorDetonated(blockPosKey, nanoClock.getAsLong());
    }

    /**
     * Completes a pending Respawn Anchor combo and records elapsed ms.
     *
     * @return completed combo duration in ms, or {@code -1L} if no pending anchor charge was active
     */
    public synchronized long onAnchorDetonated(long blockPosKey, long nowNanos) {
        if (!showAnchor.isEnabled() || anchorChargedNanos <= 0L) {
            return -1L;
        }
        long sinceChargeNs = nowNanos - anchorChargedNanos;
        long startNs = anchorComboStartNanos > 0L ? anchorComboStartNanos : anchorChargedNanos;
        long totalNs = nowNanos - startNs;
        boolean posMatches = (blockPosKey == anchorChargedPosKey || blockPosKey == 0L || anchorChargedPosKey == 0L);

        // Reset pending anchor state
        anchorPlacedNanos = -1L;
        anchorChargedNanos = -1L;
        anchorComboStartNanos = -1L;

        if (!posMatches && sinceChargeNs > 1_200_000_000L) {
            return -1L;
        }
        if (sinceChargeNs < 0L || sinceChargeNs > ANCHOR_WINDOW_NS || totalNs < 0L || totalNs > ANCHOR_WINDOW_NS * 2L) {
            return -1L;
        }

        long totalMs = Math.max(1L, Math.round(totalNs / 1_000_000.0));
        boolean isPb = statsStore.recordAnchorCombo(totalMs);

        this.lastComboType = ComboType.ANCHOR;
        this.lastComboMs = totalMs;
        this.lastPlaceToBreakMs = Math.max(1L, Math.round(sinceChargeNs / 1_000_000.0));
        this.lastWasPb = isPb;
        this.lastDisplayNanos = nowNanos;

        if (isPb) {
            pbFlashSpring.snapTo(1.0f);
            pbFlashSpring.setTarget(0.0f);
            if (pbSoundCue.isEnabled()) {
                TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.ANCHOR_PB_CHIME);
            }
        }
        return totalMs;
    }

    // -------------------------------------------------------------------------
    // HUD Rendering
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = TrainingRenderSupport.frameDelta();
        long nowNs = nanoClock.getAsLong();
        long visibleWindowNs = Math.round(displayDurationSec.getDouble() * 1_000_000_000.0);

        ComboType type;
        long ms;
        long pbMs;
        boolean isPb;
        float fadeAlpha;

        if (previewMode) {
            type = ComboType.CRYSTAL;
            ms = 68L;
            pbMs = 54L;
            isPb = false;
            fadeAlpha = 1.0f;
        } else {
            synchronized (this) {
                type = this.lastComboType;
                ms = this.lastComboMs;
                isPb = this.lastWasPb;
                long ageNs = lastDisplayNanos > 0L ? (nowNs - lastDisplayNanos) : Long.MAX_VALUE;
                if (type == ComboType.NONE || ms <= 0L || ageNs < 0L || ageNs > visibleWindowNs) {
                    fadeAlpha = 0.0f;
                } else {
                    float ageFrac = (float) ageNs / Math.max(1.0f, (float) visibleWindowNs);
                    fadeAlpha = ageFrac > 0.80f ? ColorMath.clamp(1.0f - (ageFrac - 0.80f) / 0.20f, 0.0f, 1.0f) : 1.0f;
                }
            }
            pbMs = type == ComboType.ANCHOR ? statsStore.getBestAnchorComboMs() : statsStore.getBestCrystalComboMs();
        }

        presenceSpring.setTarget(fadeAlpha > 0.01f ? 1.0f : 0.0f);
        float presence = ColorMath.clamp(presenceSpring.update(dt), 0.0f, 1.0f);
        float pbFlash = ColorMath.clamp(pbFlashSpring.update(dt), 0.0f, 1.0f);

        String label = type == ComboType.ANCHOR ? "ANCHOR" : "CRYSTAL";
        String mainText = "⚡ " + label + " " + Math.max(0L, ms) + "ms";
        String pbText = pbMs > 0L ? ("PB " + pbMs + "ms") : "PB --";
        if (isPb && !previewMode) {
            pbText = "NEW PB";
        }

        float mainW = CpucFonts.width(CpucFonts.Face.MONO, mainText);
        float pbW = CpucFonts.width(CpucFonts.Face.MONO, pbText);
        float pillW = Math.max(MIN_PILL_WIDTH, 14.0f + mainW + 14.0f + pbW + 12.0f);
        TrainingRenderSupport.updateSize(this, pillW, PILL_HEIGHT);

        float alpha = previewMode ? 1.0f : (presence * fadeAlpha);
        if (alpha <= 0.02f) {
            return;
        }

        Theme theme = TrainingRenderSupport.theme();
        GlassStyle style = TrainingRenderSupport.glassStyle();
        CornerRadii radii = TrainingRenderSupport.cornerRadii(this);
        int typeAccent = type == ComboType.ANCHOR ? TrainingRenderSupport.COLOR_VIOLET : theme.accentPrimary();
        int rimAccent = isPb ? TrainingRenderSupport.COLOR_GOLD : typeAccent;

        TrainingRenderSupport.beginTransform(graphics, this);
        try {
            GlassRenderer.drawGlassPanel(
                graphics,
                0.0f, 0.0f, pillW, PILL_HEIGHT,
                radii,
                style.withGlassOpacity(style.glassOpacity() * alpha),
                0.50f,
                0.28f + pbFlash * 0.65f
            );

            // Subtle gold PB flash rim or type accent rim
            float rimAlpha = isPb ? Math.max(0.45f, pbFlash * 0.95f) : 0.30f;
            GlassRenderer.drawRoundedRect(
                graphics,
                0.0f, 0.0f, pillW, PILL_HEIGHT,
                radii,
                isPb ? ColorMath.withAlphaF(TrainingRenderSupport.COLOR_GOLD, (0.06f + pbFlash * 0.14f) * alpha) : 0,
                ColorMath.withAlphaF(rimAccent, rimAlpha * alpha),
                isPb ? 1.2f : 0.85f
            );

            // Left luminous vertical indicator bar
            GlassRenderer.drawRoundedRect(
                graphics,
                3.0f, 5.0f, 2.5f, PILL_HEIGHT - 10.0f,
                1.25f,
                ColorMath.withAlphaF(rimAccent, alpha)
            );

            int textY = Math.round((PILL_HEIGHT - CpucFonts.lineHeight()) * 0.5f) + 1;
            int mainColor = ColorMath.withAlphaF(theme.textPrimary(), alpha);
            CpucFonts.drawMono(graphics, mainText, 11, textY, mainColor);

            // PB chip on right
            int pbColor = isPb
                ? ColorMath.withAlphaF(TrainingRenderSupport.COLOR_GOLD, alpha)
                : ColorMath.withAlphaF(theme.textSecondary(), alpha * 0.92f);
            CpucFonts.drawMono(graphics, pbText, Math.round(pillW - pbW - 10.0f), textY, pbColor);
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    // -------------------------------------------------------------------------
    // Public Getters & Settings
    // -------------------------------------------------------------------------

    public synchronized ComboType getLastComboType() { return lastComboType; }
    public synchronized long getLastComboMs() { return lastComboMs; }
    public synchronized long getLastPlaceToBreakMs() { return lastPlaceToBreakMs; }
    public synchronized boolean wasLastComboPb() { return lastWasPb; }
    public boolean isCrystalObsidianChained() { return crystalHadRecentObsidian; }

    public BoolSetting showCrystalSetting() { return showCrystal; }
    public BoolSetting showAnchorSetting() { return showAnchor; }
    public BoolSetting pbSoundCueSetting() { return pbSoundCue; }
    public NumberSetting displayDurationSecSetting() { return displayDurationSec; }
}
