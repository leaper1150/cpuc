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
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistent Personal Best (PB) and live session store for CPUC's focused 2-mode training suite:
 * <ul>
 *   <li><b>Quick Anchoring</b>: {@code bestAnchorComboMs} + session anchor times</li>
 *   <li><b>Quick Toteming</b>: {@code bestReTotemMs}, {@code bestDoubleHandMs}, {@code bestTotemStreak}</li>
 * </ul>
 * Atomically persisted to {@code <configDir>/training_stats.json}.
 */
public final class TrainingStatsStore {
    public static final String FILE_NAME = "training_stats.json";
    public static final long UNSET_MS = -1L;

    private static final Logger LOGGER = LoggerFactory.getLogger("CPUC-Training");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile TrainingStatsStore instance;

    private final Path filePath;
    private final LongSupplier clockMs;

    // Persistent Personal Bests
    private long bestAnchorComboMs = UNSET_MS;
    private long bestReTotemMs = UNSET_MS;
    private long bestDoubleHandMs = UNSET_MS;
    private int bestTotemStreak = 0;

    // Live session accumulators
    private final List<Long> sessionAnchorTimesMs = new ArrayList<>();
    private final List<Long> sessionReTotemTimesMs = new ArrayList<>();
    private final List<Long> sessionDoubleHandTimesMs = new ArrayList<>();
    private int sessionWastedGlowstoneCount = 0;

    private TrainingStatsStore(Path configDir, LongSupplier clockMs) {
        this.filePath = configDir != null ? configDir.resolve(FILE_NAME) : null;
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    public static synchronized TrainingStatsStore init(Path configDir) {
        TrainingStatsStore store = new TrainingStatsStore(configDir, System::currentTimeMillis);
        store.load();
        instance = store;
        return store;
    }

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

    public static TrainingStatsStore createForTest(Path configDir) {
        return createForTest(configDir, System::currentTimeMillis);
    }

    public static TrainingStatsStore createForTest(Path configDir, LongSupplier clockMs) {
        TrainingStatsStore store = new TrainingStatsStore(configDir, clockMs);
        store.load();
        return store;
    }

    // -------------------------------------------------------------------------
    // Recording & PB Updates
    // -------------------------------------------------------------------------

    /**
     * Records a completed Respawn Anchor combo duration (Place -> Charge -> Detonate) in ms.
     *
     * @return {@code true} if this beat or set the Personal Best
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

    public synchronized void recordWastedGlowstone() {
        sessionWastedGlowstoneCount++;
    }

    /**
     * Records an Offhand Re-Totem duration in ms.
     *
     * @return {@code true} if this beat or set the Personal Best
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
     * Records a Double-Handing (hotbar Totem hotkey) reaction duration in ms.
     *
     * @return {@code true} if this beat or set the Personal Best
     */
    public synchronized boolean recordDoubleHand(long ms) {
        if (ms <= 0L) {
            return false;
        }
        sessionDoubleHandTimesMs.add(ms);
        if (bestDoubleHandMs == UNSET_MS || ms < bestDoubleHandMs) {
            bestDoubleHandMs = ms;
            save();
            return true;
        }
        return false;
    }

    /**
     * Records a totem training streak count.
     *
     * @return {@code true} if this beat the all-time streak PB
     */
    public synchronized boolean recordTotemStreak(int streak) {
        if (streak <= bestTotemStreak) {
            return false;
        }
        bestTotemStreak = streak;
        save();
        return true;
    }

    public synchronized void clearPbs() {
        bestAnchorComboMs = UNSET_MS;
        bestReTotemMs = UNSET_MS;
        bestDoubleHandMs = UNSET_MS;
        bestTotemStreak = 0;
        save();
    }

    public synchronized void resetSession() {
        sessionAnchorTimesMs.clear();
        sessionReTotemTimesMs.clear();
        sessionDoubleHandTimesMs.clear();
        sessionWastedGlowstoneCount = 0;
    }

    // -------------------------------------------------------------------------
    // Queries & Snapshots
    // -------------------------------------------------------------------------

    public synchronized PersonalBests getPersonalBests() {
        return new PersonalBests(
            bestAnchorComboMs,
            bestReTotemMs,
            bestDoubleHandMs,
            bestTotemStreak
        );
    }

    public synchronized long getBestAnchorComboMs() { return bestAnchorComboMs; }
    public synchronized long getBestReTotemMs() { return bestReTotemMs; }
    public synchronized long getBestDoubleHandMs() { return bestDoubleHandMs; }
    public synchronized int getBestTotemStreak() { return bestTotemStreak; }

    public synchronized double getSessionAvgAnchorMs() { return averageLongs(sessionAnchorTimesMs); }
    public synchronized double getSessionAvgReTotemMs() { return averageLongs(sessionReTotemTimesMs); }
    public synchronized double getSessionAvgDoubleHandMs() { return averageLongs(sessionDoubleHandTimesMs); }

    public synchronized int getSessionAnchorCount() { return sessionAnchorTimesMs.size(); }
    public synchronized int getSessionReTotemCount() { return sessionReTotemTimesMs.size(); }
    public synchronized int getSessionDoubleHandCount() { return sessionDoubleHandTimesMs.size(); }
    public synchronized int getSessionWastedGlowstoneCount() { return sessionWastedGlowstoneCount; }

    public Path getFilePath() {
        return filePath;
    }

    public long currentClockMs() {
        return clockMs.getAsLong();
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
            this.bestAnchorComboMs = sanitizeMs(state.bestAnchorComboMs);
            this.bestReTotemMs = sanitizeMs(state.bestReTotemMs);
            this.bestDoubleHandMs = sanitizeMs(state.bestDoubleHandMs);
            this.bestTotemStreak = Math.max(0, state.bestTotemStreak);
        } catch (IOException | JsonParseException e) {
            LOGGER.warn("[CPUC-Training] Failed to load {}; keeping defaults", filePath, e);
        }
    }

    public synchronized void save() {
        if (filePath == null) {
            return;
        }
        PersistedState state = new PersistedState();
        state.bestAnchorComboMs = this.bestAnchorComboMs;
        state.bestReTotemMs = this.bestReTotemMs;
        state.bestDoubleHandMs = this.bestDoubleHandMs;
        state.bestTotemStreak = this.bestTotemStreak;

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

    public record PersonalBests(
        long bestAnchorComboMs,
        long bestReTotemMs,
        long bestDoubleHandMs,
        int bestTotemStreak
    ) {
    }

    private static final class PersistedState {
        long bestAnchorComboMs = UNSET_MS;
        long bestReTotemMs = UNSET_MS;
        long bestDoubleHandMs = UNSET_MS;
        int bestTotemStreak = 0;
    }
}
