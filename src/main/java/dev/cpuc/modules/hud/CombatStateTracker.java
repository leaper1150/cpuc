package dev.cpuc.modules.hud;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Shared combat telemetry tracker powering CPUC's CPvP HUD modules:
 * <ul>
 *   <li>Live Totem of Undying pop counts per player UUID + recent toast queue</li>
 *   <li>Active combat target (last attacked player with smooth 6s decay window)</li>
 *   <li>Rolling 1-second LMB &amp; RMB click timestamps for accurate CPS calculation</li>
 * </ul>
 * <p>
 * Pure-Java and clock-injectable for deterministic JUnit 5 testing.
 */
public final class CombatStateTracker {
    public static final long TARGET_DECAY_MS = 6_000L;
    public static final long TARGET_FADE_WINDOW_MS = 1_000L;
    public static final long CPS_WINDOW_MS = 1_000L;
    public static final int MAX_RECENT_TOASTS = 8;

    private static final CombatStateTracker INSTANCE = new CombatStateTracker(System::currentTimeMillis);

    private final LongSupplier clockMs;

    private final Map<UUID, Integer> totemPops = new HashMap<>();
    private final Map<UUID, String> lastKnownNames = new HashMap<>();
    private final Deque<PopToast> recentToasts = new ArrayDeque<>();

    private TargetRecord activeTarget;

    private final Deque<Long> leftClicks = new ArrayDeque<>();
    private final Deque<Long> rightClicks = new ArrayDeque<>();
    private long lastLeftClickMs = 0L;
    private long lastRightClickMs = 0L;

    public CombatStateTracker(LongSupplier clockMs) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    public static CombatStateTracker getInstance() {
        return INSTANCE;
    }

    // -------------------------------------------------------------------------
    // Totem Pop State Machine
    // -------------------------------------------------------------------------

    /**
     * Records a Totem of Undying pop for {@code playerUuid}, increments their live counter,
     * and pushes a toast entry onto the recent toast queue.
     *
     * @return the updated pop count for this player
     */
    public synchronized int recordPop(UUID playerUuid, String playerName) {
        Objects.requireNonNull(playerUuid, "playerUuid");
        String safeName = (playerName == null || playerName.isBlank()) ? "Unknown" : playerName;
        int nextCount = totemPops.getOrDefault(playerUuid, 0) + 1;
        totemPops.put(playerUuid, nextCount);
        lastKnownNames.put(playerUuid, safeName);

        long now = clockMs.getAsLong();
        // Replace any existing toast for the same player so rapid pops stay clean and consolidated
        recentToasts.removeIf(t -> t.playerUuid().equals(playerUuid));
        recentToasts.addFirst(new PopToast(playerUuid, safeName, nextCount, now));
        while (recentToasts.size() > MAX_RECENT_TOASTS) {
            recentToasts.removeLast();
        }
        return nextCount;
    }

    public synchronized int getPops(UUID playerUuid) {
        if (playerUuid == null) {
            return 0;
        }
        return totemPops.getOrDefault(playerUuid, 0);
    }

    public synchronized String getLastKnownName(UUID playerUuid) {
        if (playerUuid == null) {
            return "";
        }
        return lastKnownNames.getOrDefault(playerUuid, "");
    }

    public synchronized Map<UUID, Integer> getAllPops() {
        return Collections.unmodifiableMap(new HashMap<>(totemPops));
    }

    /**
     * Clears a player's tracked totem pops upon death.
     *
     * @return the pop count that was cleared (0 if player had none)
     */
    public synchronized int onPlayerDeath(UUID playerUuid) {
        if (playerUuid == null) {
            return 0;
        }
        Integer removed = totemPops.remove(playerUuid);
        return removed != null ? removed : 0;
    }

    /**
     * Returns all recent pop toasts still within {@code maxAgeMs} (newest first).
     */
    public synchronized List<PopToast> getActiveToasts(long maxAgeMs) {
        long now = clockMs.getAsLong();
        long safeMaxAge = Math.max(0L, maxAgeMs);
        recentToasts.removeIf(toast -> (now - toast.timestampMs()) > safeMaxAge);
        if (recentToasts.isEmpty()) {
            return List.of();
        }
        return List.copyOf(recentToasts);
    }

    public synchronized List<PopToast> getRecentToasts() {
        if (recentToasts.isEmpty()) {
            return List.of();
        }
        return List.copyOf(recentToasts);
    }

    public synchronized void clearToasts() {
        recentToasts.clear();
    }

    // -------------------------------------------------------------------------
    // Active Combat Target Tracking
    // -------------------------------------------------------------------------

    public synchronized void recordPlayerAttack(UUID targetUuid, int entityId, String targetName, double reachDistance) {
        Objects.requireNonNull(targetUuid, "targetUuid");
        String safeName = (targetName == null || targetName.isBlank()) ? "Player" : targetName;
        double safeReach = Double.isFinite(reachDistance) ? Math.max(0.0, reachDistance) : 0.0;
        this.activeTarget = new TargetRecord(targetUuid, entityId, safeName, safeReach, clockMs.getAsLong());
    }

    public synchronized void recordPlayerAttack(UUID targetUuid, int entityId, String targetName) {
        recordPlayerAttack(targetUuid, entityId, targetName, 0.0);
    }

    public synchronized Optional<TargetRecord> getActiveTarget() {
        if (activeTarget == null) {
            return Optional.empty();
        }
        long ageMs = clockMs.getAsLong() - activeTarget.lastAttackMs();
        if (ageMs < 0L || ageMs > TARGET_DECAY_MS) {
            activeTarget = null;
            return Optional.empty();
        }
        return Optional.of(activeTarget);
    }

    /**
     * Smooth normalized visibility in {@code [0, 1]} for the active combat target.
     * Stays {@code 1.0} for the first 5 seconds after the last hit, then fades smoothly to {@code 0.0} at 6 seconds.
     */
    public synchronized float getTargetFadeFactor() {
        if (activeTarget == null) {
            return 0.0f;
        }
        long ageMs = clockMs.getAsLong() - activeTarget.lastAttackMs();
        if (ageMs < 0L || ageMs >= TARGET_DECAY_MS) {
            activeTarget = null;
            return 0.0f;
        }
        long holdMs = TARGET_DECAY_MS - TARGET_FADE_WINDOW_MS;
        if (ageMs <= holdMs) {
            return 1.0f;
        }
        float t = (float) (ageMs - holdMs) / (float) TARGET_FADE_WINDOW_MS;
        return Math.max(0.0f, Math.min(1.0f, 1.0f - t));
    }

    public synchronized void clearTarget() {
        this.activeTarget = null;
    }

    // -------------------------------------------------------------------------
    // Rolling 1-Second CPS Tracker
    // -------------------------------------------------------------------------

    public synchronized void recordLeftClick() {
        long now = clockMs.getAsLong();
        leftClicks.addLast(now);
        lastLeftClickMs = now;
        pruneClicks(leftClicks, now);
    }

    public synchronized void recordRightClick() {
        long now = clockMs.getAsLong();
        rightClicks.addLast(now);
        lastRightClickMs = now;
        pruneClicks(rightClicks, now);
    }

    public synchronized int getLeftCps() {
        long now = clockMs.getAsLong();
        pruneClicks(leftClicks, now);
        return leftClicks.size();
    }

    public synchronized int getRightCps() {
        long now = clockMs.getAsLong();
        pruneClicks(rightClicks, now);
        return rightClicks.size();
    }

    public synchronized long getLastLeftClickMs() {
        return lastLeftClickMs;
    }

    public synchronized long getLastRightClickMs() {
        return lastRightClickMs;
    }

    public synchronized long nowMs() {
        return clockMs.getAsLong();
    }

    private static void pruneClicks(Deque<Long> deque, long nowMs) {
        long cutoff = nowMs - CPS_WINDOW_MS;
        while (!deque.isEmpty() && deque.peekFirst() < cutoff) {
            deque.removeFirst();
        }
    }

    // -------------------------------------------------------------------------
    // Global Reset (Disconnect / World Leave)
    // -------------------------------------------------------------------------

    public synchronized void resetAll() {
        totemPops.clear();
        lastKnownNames.clear();
        recentToasts.clear();
        activeTarget = null;
        leftClicks.clear();
        rightClicks.clear();
        lastLeftClickMs = 0L;
        lastRightClickMs = 0L;
    }

    /**
     * Immutable toast banner entry emitted on each totem pop.
     */
    public record PopToast(UUID playerUuid, String playerName, int popCount, long timestampMs) {
        public String formatMessage() {
            return playerName + " popped " + popCount + (popCount == 1 ? " totem" : " totems");
        }
    }

    /**
     * Immutable snapshot of the last attacked player.
     */
    public record TargetRecord(UUID playerUuid, int entityId, String playerName, double lastReach, long lastAttackMs) {
    }
}
