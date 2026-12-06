package dev.cpuc.modules.training;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistent Crystal PvP training telemetry store for CPUC.
 * <p>
 * Atomically persists Personal Bests (PBs) and the last 20 {@link MatchSummaryRecord}s
 * to {@code <configDir>/training_stats.json}, while maintaining live current-match/session
 * accumulators for crystal combos, anchor combos, re-totem reaction times, hit accuracy,
 * reach samples, combos, and totem pops.
 * <p>
 * Pure-Java and clock-injectable for deterministic JUnit 5 testing via {@link #createForTest(Path)}.
 */
public final class TrainingStatsStore {
    public static final String FILE_NAME = "training_stats.json";
    public static final int MAX_RECENT_MATCHES = 20;
    public static final long UNSET_MS = -1L;

    private static final Logger LOGGER = LoggerFactory.getLogger("CPUC-Training");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile TrainingStatsStore instance;

    private final Path filePath;
    private final LongSupplier clockMs;

    // Persistent Personal Bests (PBs)
    private long bestCrystalComboMs = UNSET_MS;
    private long bestAnchorComboMs = UNSET_MS;
    private long bestReTotemMs = UNSET_MS;
    private long bestHotkeyCycleMs = UNSET_MS;
    private int bestHotkeyStreak = 0;
    private double bestHitTimingPct = 0.0;
    private double bestAimAccuracyPct = 0.0;
    private int bestMaxCombo = 0;

    // Persistent last-20 match summaries (newest first)
    private final List<MatchSummaryRecord> recentMatches = new ArrayList<>();

    // Live session / current-match accumulators
    private long sessionStartMs;
    private final List<Long> sessionCrystalTimesMs = new ArrayList<>();
    private final List<Long> sessionAnchorTimesMs = new ArrayList<>();
    private final List<Long> sessionReTotemTimesMs = new ArrayList<>();
    private final List<Double> sessionReachSamples = new ArrayList<>();
    private int sessionTotalSwings = 0;
    private int sessionLandedHits = 0;
    private int sessionCritCount = 0;
    private int sessionAimOnTargetSamples = 0;
    private int sessionAimTotalSamples = 0;
    private int sessionMaxCombo = 0;
    private int sessionTotemsPopped = 0;

    private TrainingStatsStore(Path configDir, LongSupplier clockMs) {
        this.filePath = configDir != null ? configDir.resolve(FILE_NAME) : null;
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.sessionStartMs = this.clockMs.getAsLong();
    }

    /**
     * Initializes the global singleton store backed by {@code <configDir>/training_stats.json}
     * and loads any previously saved records.
     */
    public static synchronized TrainingStatsStore init(Path configDir) {
        TrainingStatsStore store = new TrainingStatsStore(configDir, System::currentTimeMillis);
        store.load();
        instance = store;
        return store;
    }

    /**
     * Returns the initialized singleton, or a safe in-memory fallback if accessed prior to {@link #init(Path)}.
     */
    public static TrainingStatsStore getInstance() {
        TrainingStatsStore current = instance;
        if (current != null) {
            return current;
        }
        synchronized (TrainingStatsStore.class) {
            if (instance == null) {
                instance = new TrainingStatsStore(null, System::currentTimeMillis);
            }
            return instance;
        }
    }

    /**
     * Creates an isolated store instance backed by {@code <configDir>/training_stats.json} for JUnit tests.
     */
    public static TrainingStatsStore createForTest(Path configDir) {
        return createForTest(configDir, System::currentTimeMillis);
    }

    /**
     * Creates an isolated store instance with a deterministic clock for JUnit tests.
     */
    public static TrainingStatsStore createForTest(Path configDir, LongSupplier clockMs) {
        TrainingStatsStore store = new TrainingStatsStore(configDir, clockMs);
        store.load();
        return store;
    }

    // -------------------------------------------------------------------------
    // Live Recording & PB Updates
    // -------------------------------------------------------------------------

    /**
     * Records a completed Crystal combo duration in milliseconds.
     *
     * @return {@code true} if this beat (or set) the Personal Best
     */
    public synchronized boolean recordCrystalCombo(long ms) {
        if (ms <= 0L) {
            return false;
        }
        sessionCrystalTimesMs.add(ms);
        if (bestCrystalComboMs == UNSET_MS || ms < bestCrystalComboMs) {
            bestCrystalComboMs = ms;
            save();
            return true;
        }
        return false;
    }

    /**
     * Records a completed Respawn Anchor combo duration in milliseconds.
     *
     * @return {@code true} if this beat (or set) the Personal Best
     */
    public synchronized boolean recordAnchorCombo(long ms) {
        if (ms <= 0L) {
            return false;
        }
        sessionAnchorTimesMs.add(ms);
        if (bestAnchorComboMs == UNSET_MS || ms < bestAnchorComboMs) {
            bestAnchorComboMs = ms;
            save();
            return true;
        }
        return false;
    }

    /**
     * Records a Re-Totem reaction duration in milliseconds.
     *
     * @return {@code true} if this beat (or set) the Personal Best
     */
    public synchronized boolean recordReTotem(long ms) {
        if (ms <= 0L) {
            return false;
        }
        sessionReTotemTimesMs.add(ms);
        if (bestReTotemMs == UNSET_MS || ms < bestReTotemMs) {
            bestReTotemMs = ms;
            save();
            return true;
        }
        return false;
    }

    /**
     * Records a completed Hotkey/Anchor drill cycle and streak.
     *
     * @return {@code true} if either cycle speed PB or streak PB improved
     */
    public synchronized boolean recordHotkeyCycle(long cycleMs, int streak) {
        boolean improved = false;
        if (cycleMs > 0L && (bestHotkeyCycleMs == UNSET_MS || cycleMs < bestHotkeyCycleMs)) {
            bestHotkeyCycleMs = cycleMs;
            improved = true;
        }
        if (streak > bestHotkeyStreak) {
            bestHotkeyStreak = streak;
            improved = true;
        }
        if (improved) {
            save();
        }
        return improved;
    }

    /**
     * Updates the Personal Best hit timing / cooldown efficiency percentage.
     *
     * @return {@code true} if this beat the previous PB
     */
    public synchronized boolean recordHitTimingPct(double pct) {
        if (!Double.isFinite(pct) || pct <= 0.0) {
            return false;
        }
        double clamped = Math.min(100.0, pct);
        if (clamped > bestHitTimingPct) {
            bestHitTimingPct = round1(clamped);
            save();
            return true;
        }
        return false;
    }

    /**
     * Records a melee swing outcome for the current match/session.
     */
    public synchronized void recordSwing(boolean landed, boolean critical, double reach) {
        sessionTotalSwings++;
        if (landed) {
            sessionLandedHits++;
            if (critical) {
                sessionCritCount++;
            }
            if (Double.isFinite(reach) && reach > 0.0 && reach <= 10.0) {
                sessionReachSamples.add(reach);
            }
        }
    }

    /**
     * Records one crosshair-on-player-hitbox tracking sample while an opponent is within range.
     */
    public synchronized void recordAimSample(boolean onTarget) {
        sessionAimTotalSamples++;
        if (onTarget) {
            sessionAimOnTargetSamples++;
        }
    }

    /**
     * Updates current-match max combo and all-time {@code bestMaxCombo} PB.
     */
    public synchronized boolean recordCombo(int combo) {
        if (combo <= 0) {
            return false;
        }
        if (combo > sessionMaxCombo) {
            sessionMaxCombo = combo;
        }
        if (combo > bestMaxCombo) {
            bestMaxCombo = combo;
            save();
            return true;
        }
        return false;
    }

    /**
     * Increments the current match's recorded totem pops count.
     */
    public synchronized void recordTotemPop() {
        sessionTotemsPopped++;
    }

    /**
     * Finalizes the current match, appends a {@link MatchSummaryRecord} (capped at {@value #MAX_RECENT_MATCHES}),
     * updates aim/combo PBs, persists atomically to disk, and resets session accumulators for the next match.
     */
    public synchronized MatchSummaryRecord finalizeMatch() {
        long now = clockMs.getAsLong();
        int durationSec = (int) Math.max(1L, (now - sessionStartMs) / 1_000L);
        double hitAcc = getSessionHitAccuracyPct();
        double avgCrystal = getSessionAvgCrystalMs();
        double avgAnchor = getSessionAvgAnchorMs();
        double avgReTotem = getSessionAvgReTotemMs();
        double avgReach = getSessionAvgReach();

        if (sessionTotalSwings >= 3 && hitAcc > bestAimAccuracyPct) {
            bestAimAccuracyPct = round1(hitAcc);
        }
        if (sessionMaxCombo > bestMaxCombo) {
            bestMaxCombo = sessionMaxCombo;
        }

        MatchSummaryRecord record = new MatchSummaryRecord(
            now,
            round1(hitAcc),
            sessionCritCount,
            sessionLandedHits,
            round1(avgCrystal),
            round1(avgAnchor),
            round1(avgReTotem),
            sessionTotemsPopped,
            sessionMaxCombo,
            round2(avgReach),
            durationSec
        );

        recentMatches.add(0, record);
        while (recentMatches.size() > MAX_RECENT_MATCHES) {
            recentMatches.remove(recentMatches.size() - 1);
        }

        resetSessionInternal();
        save();
        return record;
    }

    /**
     * Clears all Personal Bests and persists the cleared state to disk.
     */
    public synchronized void clearPbs() {
        bestCrystalComboMs = UNSET_MS;
        bestAnchorComboMs = UNSET_MS;
        bestReTotemMs = UNSET_MS;
        bestHotkeyCycleMs = UNSET_MS;
        bestHotkeyStreak = 0;
        bestHitTimingPct = 0.0;
        bestAimAccuracyPct = 0.0;
        bestMaxCombo = 0;
        save();
    }

    /**
     * Resets all live session / current-match accumulators without altering saved PBs or match history.
     */
    public synchronized void resetSession() {
        resetSessionInternal();
    }

    private void resetSessionInternal() {
        sessionStartMs = clockMs.getAsLong();
        sessionCrystalTimesMs.clear();
        sessionAnchorTimesMs.clear();
        sessionReTotemTimesMs.clear();
        sessionReachSamples.clear();
        sessionTotalSwings = 0;
        sessionLandedHits = 0;
        sessionCritCount = 0;
        sessionAimOnTargetSamples = 0;
        sessionAimTotalSamples = 0;
        sessionMaxCombo = 0;
        sessionTotemsPopped = 0;
    }

    // -------------------------------------------------------------------------
    // Queries & Snapshots
    // -------------------------------------------------------------------------

    public synchronized PersonalBests getPersonalBests() {
        return new PersonalBests(
            bestCrystalComboMs,
            bestAnchorComboMs,
            bestReTotemMs,
            bestHotkeyCycleMs,
            bestHotkeyStreak,
            bestHitTimingPct,
            bestAimAccuracyPct,
            bestMaxCombo
        );
    }

    public synchronized long getBestCrystalComboMs() { return bestCrystalComboMs; }
    public synchronized long getBestAnchorComboMs() { return bestAnchorComboMs; }
    public synchronized long getBestReTotemMs() { return bestReTotemMs; }
    public synchronized long getBestHotkeyCycleMs() { return bestHotkeyCycleMs; }
    public synchronized int getBestHotkeyStreak() { return bestHotkeyStreak; }
    public synchronized double getBestHitTimingPct() { return bestHitTimingPct; }
    public synchronized double getBestAimAccuracyPct() { return bestAimAccuracyPct; }
    public synchronized int getBestMaxCombo() { return bestMaxCombo; }

    public synchronized List<MatchSummaryRecord> getRecentMatches() {
        return Collections.unmodifiableList(new ArrayList<>(recentMatches));
    }

    public synchronized double getSessionAvgCrystalMs() {
        return averageLongs(sessionCrystalTimesMs);
    }

    public synchronized double getSessionAvgAnchorMs() {
        return averageLongs(sessionAnchorTimesMs);
    }

    public synchronized double getSessionAvgReTotemMs() {
        return averageLongs(sessionReTotemTimesMs);
    }

    public synchronized double getSessionHitAccuracyPct() {
        if (sessionTotalSwings <= 0) {
            return 0.0;
        }
        return (sessionLandedHits * 100.0) / sessionTotalSwings;
    }

    public synchronized double getSessionAimTrackingPct() {
        if (sessionAimTotalSamples <= 0) {
            return 0.0;
        }
        return (sessionAimOnTargetSamples * 100.0) / sessionAimTotalSamples;
    }

    public synchronized double getSessionAvgReach() {
        if (sessionReachSamples.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (double v : sessionReachSamples) {
            sum += v;
        }
        return sum / sessionReachSamples.size();
    }

    public synchronized int getSessionTotalSwings() { return sessionTotalSwings; }
    public synchronized int getSessionLandedHits() { return sessionLandedHits; }
    public synchronized int getSessionCritCount() { return sessionCritCount; }
    public synchronized int getSessionMaxCombo() { return sessionMaxCombo; }
    public synchronized int getSessionTotemsPopped() { return sessionTotemsPopped; }
    public synchronized int getSessionCrystalCount() { return sessionCrystalTimesMs.size(); }
    public synchronized int getSessionAnchorCount() { return sessionAnchorTimesMs.size(); }
    public synchronized int getSessionReTotemCount() { return sessionReTotemTimesMs.size(); }

    public synchronized boolean hasSessionActivity() {
        return sessionTotalSwings > 0
            || !sessionCrystalTimesMs.isEmpty()
            || !sessionAnchorTimesMs.isEmpty()
            || !sessionReTotemTimesMs.isEmpty()
            || sessionTotemsPopped > 0;
    }

    public synchronized int getSessionDurationSec() {
        return (int) Math.max(0L, (clockMs.getAsLong() - sessionStartMs) / 1_000L);
    }

    public Path getFilePath() {
        return filePath;
    }

    // -------------------------------------------------------------------------
    // Atomic JSON Persistence
    // -------------------------------------------------------------------------

    public synchronized void load() {
        if (filePath == null || !Files.exists(filePath)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(filePath, StandardCharsets.UTF_8)) {
            PersistedState state = GSON.fromJson(reader, PersistedState.class);
            if (state == null) {
                return;
            }
            this.bestCrystalComboMs = sanitizeMs(state.bestCrystalComboMs);
            this.bestAnchorComboMs = sanitizeMs(state.bestAnchorComboMs);
            this.bestReTotemMs = sanitizeMs(state.bestReTotemMs);
            this.bestHotkeyCycleMs = sanitizeMs(state.bestHotkeyCycleMs);
            this.bestHotkeyStreak = Math.max(0, state.bestHotkeyStreak);
            this.bestHitTimingPct = sanitizePct(state.bestHitTimingPct);
            this.bestAimAccuracyPct = sanitizePct(state.bestAimAccuracyPct);
            this.bestMaxCombo = Math.max(0, state.bestMaxCombo);

            this.recentMatches.clear();
            if (state.recentMatches != null) {
                int limit = Math.min(MAX_RECENT_MATCHES, state.recentMatches.size());
                for (int i = 0; i < limit; i++) {
                    MatchSummaryRecord rec = state.recentMatches.get(i);
                    if (rec != null) {
                        this.recentMatches.add(rec);
                    }
                }
            }
        } catch (IOException | JsonParseException e) {
            LOGGER.warn("[CPUC-Training] Failed to load {}; keeping defaults", filePath, e);
        }
    }

    public synchronized void save() {
        if (filePath == null) {
            return;
        }
        PersistedState state = new PersistedState();
        state.bestCrystalComboMs = this.bestCrystalComboMs;
        state.bestAnchorComboMs = this.bestAnchorComboMs;
        state.bestReTotemMs = this.bestReTotemMs;
        state.bestHotkeyCycleMs = this.bestHotkeyCycleMs;
        state.bestHotkeyStreak = this.bestHotkeyStreak;
        state.bestHitTimingPct = this.bestHitTimingPct;
        state.bestAimAccuracyPct = this.bestAimAccuracyPct;
        state.bestMaxCombo = this.bestMaxCombo;
        state.recentMatches = new ArrayList<>(this.recentMatches);

        try {
            Path parent = filePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(state, writer);
            }
            try {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.warn("[CPUC-Training] Failed to persist {}", filePath, e);
        }
    }

    private static long sanitizeMs(long value) {
        return value > 0L ? value : UNSET_MS;
    }

    private static double sanitizePct(double value) {
        if (!Double.isFinite(value) || value < 0.0) {
            return 0.0;
        }
        return Math.min(100.0, value);
    }

    private static double averageLongs(List<Long> values) {
        if (values.isEmpty()) {
            return 0.0;
        }
        long sum = 0L;
        for (long v : values) {
            sum += v;
        }
        return (double) sum / values.size();
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    // -------------------------------------------------------------------------
    // Data Models
    // -------------------------------------------------------------------------

    public record PersonalBests(
        long bestCrystalComboMs,
        long bestAnchorComboMs,
        long bestReTotemMs,
        long bestHotkeyCycleMs,
        int bestHotkeyStreak,
        double bestHitTimingPct,
        double bestAimAccuracyPct,
        int bestMaxCombo
    ) {
    }

    public record MatchSummaryRecord(
        long timestampMs,
        double hitAccuracyPct,
        int critCount,
        int totalHits,
        double avgCrystalMs,
        double avgAnchorMs,
        double avgReTotemMs,
        int totemsPopped,
        int maxCombo,
        double avgReach,
        int durationSec
    ) {
    }

    private static final class PersistedState {
        long bestCrystalComboMs = UNSET_MS;
        long bestAnchorComboMs = UNSET_MS;
        long bestReTotemMs = UNSET_MS;
        long bestHotkeyCycleMs = UNSET_MS;
        int bestHotkeyStreak = 0;
        double bestHitTimingPct = 0.0;
        double bestAimAccuracyPct = 0.0;
        int bestMaxCombo = 0;
        List<MatchSummaryRecord> recentMatches = new ArrayList<>();
    }
}
