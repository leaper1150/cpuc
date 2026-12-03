package dev.cpuc.modules.qol;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-Java, headless-testable deduplication, timestamp formatting, and search matching engine
 * for {@link CompactChatModule}.
 */
public final class CompactChatDeduplicator {
    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern LEGACY_COLOR_CODES = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final Pattern LEADING_TIMESTAMP = Pattern.compile("^\\[\\d{2}:\\d{2}(?::\\d{2})?]\\s+");
    private static final Pattern TRAILING_COUNTER = Pattern.compile("\\s+\\[x\\d+]$");

    private String lastNormalizedKey = null;
    private int consecutiveCount = 0;

    /**
     * Result of feeding a single incoming chat message through the consecutive deduplicator.
     */
    public record DedupeResult(
        boolean duplicate,
        int count,
        String normalizedKey,
        String suffix
    ) {
    }

    /**
     * Processes an incoming message and reports whether it collapses into the immediately preceding message.
     * Blank/whitespace-only messages are never collapsed so chat separators remain intact.
     */
    public DedupeResult process(String rawMessage) {
        String key = normalizeKey(rawMessage);
        if (key.isEmpty()) {
            reset();
            return new DedupeResult(false, 1, "", "");
        }

        if (key.equals(lastNormalizedKey)) {
            consecutiveCount++;
            return new DedupeResult(true, consecutiveCount, key, formatCountSuffix(consecutiveCount));
        }

        lastNormalizedKey = key;
        consecutiveCount = 1;
        return new DedupeResult(false, 1, key, "");
    }

    /**
     * Resets consecutive duplicate tracking (e.g. when chat is manually cleared).
     */
    public void reset() {
        lastNormalizedKey = null;
        consecutiveCount = 0;
    }

    public String getLastNormalizedKey() {
        return lastNormalizedKey;
    }

    public int getConsecutiveCount() {
        return consecutiveCount;
    }

    /**
     * Strips legacy section-sign color codes, leading {@code [HH:mm]} timestamps,
     * and trailing {@code [xN]} counters so identical messages match reliably.
     */
    public static String normalizeKey(String rawMessage) {
        if (rawMessage == null) {
            return "";
        }
        String stripped = LEGACY_COLOR_CODES.matcher(rawMessage).replaceAll("");
        stripped = LEADING_TIMESTAMP.matcher(stripped).replaceFirst("");
        stripped = TRAILING_COUNTER.matcher(stripped).replaceFirst("");
        return stripped.trim();
    }

    /**
     * Formats the duplicate counter suffix (e.g. {@code " [x3]"} for count 3, empty string for count &lt;= 1).
     */
    public static String formatCountSuffix(int count) {
        return count > 1 ? " [x" + count + "]" : "";
    }

    /**
     * Appends the {@code [xN]} badge to a message string when {@code count > 1}.
     */
    public static String formatCollapsed(String baseMessage, int count) {
        String safe = baseMessage == null ? "" : baseMessage;
        return count > 1 ? safe + formatCountSuffix(count) : safe;
    }

    /**
     * Formats a {@link LocalTime} as {@code "[HH:mm] "}.
     */
    public static String formatTimestamp(LocalTime time) {
        LocalTime effective = time == null ? LocalTime.now() : time;
        return "[" + TIMESTAMP_FORMAT.format(effective) + "] ";
    }

    /**
     * Case-insensitive multi-term search matcher for the in-chat search filter bar.
     * Blank queries match every message; multiple space-separated tokens must all appear.
     */
    public static boolean matchesSearch(String messageText, String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        if (messageText == null || messageText.isEmpty()) {
            return false;
        }
        String haystack = LEGACY_COLOR_CODES.matcher(messageText).replaceAll("").toLowerCase(Locale.ROOT);
        String[] terms = query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        for (String term : terms) {
            if (!term.isEmpty() && !haystack.contains(term)) {
                return false;
            }
        }
        return true;
    }
}
