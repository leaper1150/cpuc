package dev.cpuc.modules.visuals.ext;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Asynchronous MCTiers profile fetcher and LRU+TTL cache.
 * <p>
 * All network I/O runs on a single shared background daemon executor with a strict 4-second
 * timeout so the Minecraft render thread is never blocked. Pure-Java JSON parsing, tier
 * color mapping, LRU eviction, and TTL expiration are fully clock-injectable for unit tests.
 */
public final class TierTaggerService {
    public static final String API_BASE_URL = "https://mctiers.com/api/profile/";
    public static final long DEFAULT_TTL_MS = 30L * 60L * 1000L;
    public static final long ERROR_BACKOFF_MS = 60_000L;
    public static final int DEFAULT_MAX_ENTRIES = 1024;
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(4);

    // Iconic MCTiers rank palette (ARGB)
    public static final int COLOR_HT1 = 0xFFE8BA3A;
    public static final int COLOR_LT1 = 0xFFD5B355;
    public static final int COLOR_HT2 = 0xFFC4D3E7;
    public static final int COLOR_LT2 = 0xFFA0A7B2;
    public static final int COLOR_HT3 = 0xFFF89F5A;
    public static final int COLOR_LT3 = 0xFFC67B42;
    public static final int COLOR_HT4 = 0xFF81749A;
    public static final int COLOR_LT4 = 0xFF655B79;
    public static final int COLOR_HT5 = 0xFF8F82A8;
    public static final int COLOR_LT5 = 0xFF6E6A7C;
    public static final int COLOR_RETIRED_TINT = 0xFF9EA7B8;

    private static volatile TierTaggerService instance;

    private final LongSupplier clockMs;
    private final int maxEntries;
    private final long ttlMs;
    private final ProfileFetcher fetcher;
    private final ExecutorService executor;

    private final Map<UUID, CacheEntry> cache;
    private final Set<UUID> inFlight = new HashSet<>();

    /**
     * Functional abstraction over HTTP profile fetching so tests can inject deterministic stubs.
     */
    @FunctionalInterface
    public interface ProfileFetcher {
        /**
         * Fetches raw JSON for a player UUID (stripped or dashed), returning {@link Optional#empty()}
         * when unranked/404, or throwing on transient I/O errors.
         */
        Optional<String> fetchProfileJson(UUID uuid) throws Exception;
    }

    /**
     * Parsed ranking entry for a single gamemode (HT1..LT5 + retired flag + ARGB color).
     */
    public record TierRank(String gamemode, int tier, boolean high, boolean retired) {
        public TierRank {
            gamemode = normalizeGamemodeKey(gamemode);
            if (tier < 1 || tier > 5) {
                throw new IllegalArgumentException("Tier must be between 1 and 5, got " + tier);
            }
        }

        /**
         * Standard MCTiers code, e.g. {@code HT1}, {@code LT3}, {@code HT5}.
         */
        public String code() {
            return (high ? "HT" : "LT") + tier;
        }

        /**
         * Display label that prefixes {@code R} for retired tiers (e.g. {@code RHT1}).
         */
        public String displayLabel() {
            return retired ? "R" + code() : code();
        }

        /**
         * Lower value = higher prestige ({@code HT1 = 2 < LT1 = 3 < HT2 = 4 ... < LT5 = 11}).
         */
        public int sortOrder() {
            return tier * 2 + (high ? 0 : 1);
        }

        /**
         * Canonical MCTiers rank ARGB color.
         */
        public int colorArgb() {
            return colorForTier(tier, high);
        }

        /**
         * Display ARGB color, gently cooled for retired ranks so active ranks pop visually.
         */
        public int displayColorArgb() {
            int base = colorArgb();
            if (!retired) {
                return base;
            }
            return blendArgb(base, COLOR_RETIRED_TINT, 0.42f);
        }
    }

    /**
     * Resolved tier badge ready for nametag or HUD display.
     */
    public record TierBadge(
        String gamemode,
        String label,
        TierRank rank,
        int colorArgb,
        boolean retired,
        boolean fallback
    ) {
        public String formatTag() {
            return "[" + label + "]";
        }

        public MutableComponent toPrefixComponent() {
            int rgb = colorArgb & 0x00FFFFFF;
            return Component.literal("[" + label + "] ")
                .withStyle(style -> style.withColor(rgb).withBold(rank.tier() == 1 && !retired));
        }
    }

    private record CacheEntry(Map<String, TierRank> rankings, long cachedAtMs, long customTtlMs) {
        boolean isExpired(long nowMs) {
            long age = nowMs - cachedAtMs;
            return age < 0L || age >= customTtlMs;
        }
    }

    public TierTaggerService(LongSupplier clockMs, int maxEntries, long ttlMs, ProfileFetcher fetcher, ExecutorService executor) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.maxEntries = Math.max(1, maxEntries);
        this.ttlMs = Math.max(1L, ttlMs);
        this.fetcher = fetcher;
        this.executor = executor;
        this.cache = new LinkedHashMap<>(Math.min(64, this.maxEntries + 1), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<UUID, CacheEntry> eldest) {
                return size() > TierTaggerService.this.maxEntries;
            }
        };
    }

    /**
     * Pure-Java cache-only constructor useful for unit tests without background threads.
     */
    public TierTaggerService(LongSupplier clockMs, int maxEntries, long ttlMs) {
        this(clockMs, maxEntries, ttlMs, null, null);
    }

    public static TierTaggerService getInstance() {
        TierTaggerService local = instance;
        if (local == null) {
            synchronized (TierTaggerService.class) {
                local = instance;
                if (local == null) {
                    local = createDefault();
                    instance = local;
                }
            }
        }
        return local;
    }

    private static TierTaggerService createDefault() {
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(REQUEST_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

        ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread t = new Thread(runnable, "cpuc-tiertagger-http");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY + 1);
            return t;
        });

        ProfileFetcher httpFetcher = uuid -> {
            String stripped = stripUuid(uuid);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(API_BASE_URL + stripped))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .header("User-Agent", "CPUC/1.0 (Minecraft 26.2)")
                .GET()
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 200) {
                return Optional.ofNullable(response.body());
            }
            if (status == 404 || status == 204) {
                return Optional.empty();
            }
            throw new IllegalStateException("MCTiers HTTP " + status);
        };

        return new TierTaggerService(System::currentTimeMillis, DEFAULT_MAX_ENTRIES, DEFAULT_TTL_MS, httpFetcher, backgroundExecutor);
    }

    /**
     * Non-blocking cache lookup. If the entry is missing or expired and an async fetcher is configured,
     * schedules a single background HTTP request and returns {@link Optional#empty()} immediately.
     */
    public Optional<Map<String, TierRank>> getRankings(UUID uuid) {
        if (uuid == null) {
            return Optional.empty();
        }
        long now = clockMs.getAsLong();
        boolean shouldSchedule = false;
        synchronized (this) {
            CacheEntry entry = cache.get(uuid);
            if (entry != null && !entry.isExpired(now)) {
                return Optional.of(entry.rankings());
            }
            if (entry != null) {
                cache.remove(uuid);
            }
            if (fetcher != null && executor != null && !executor.isShutdown() && !inFlight.contains(uuid)) {
                inFlight.add(uuid);
                shouldSchedule = true;
            }
        }
        if (shouldSchedule) {
            scheduleFetch(uuid);
        }
        return Optional.empty();
    }

    /**
     * Non-blocking badge resolution for a player UUID using preferred gamemode, retired visibility,
     * and highest-tier fallback rules.
     */
    public Optional<TierBadge> resolveBadge(
        UUID uuid,
        TierTaggerModule.Gamemode preferredMode,
        boolean showRetired,
        boolean fallbackHighestTier
    ) {
        Optional<Map<String, TierRank>> cached = getRankings(uuid);
        if (cached.isEmpty() || cached.get().isEmpty()) {
            return Optional.empty();
        }
        return selectBadge(cached.get(), preferredMode, showRetired, fallbackHighestTier);
    }

    /**
     * Pure selection logic operating on a parsed gamemode->rank map.
     */
    public static Optional<TierBadge> selectBadge(
        Map<String, TierRank> rankings,
        TierTaggerModule.Gamemode preferredMode,
        boolean showRetired,
        boolean fallbackHighestTier
    ) {
        if (rankings == null || rankings.isEmpty()) {
            return Optional.empty();
        }
        if (preferredMode != null) {
            for (String key : preferredMode.apiKeys()) {
                TierRank direct = rankings.get(key);
                if (direct != null && (showRetired || !direct.retired())) {
                    return Optional.of(toBadge(direct, false));
                }
            }
        }
        if (!fallbackHighestTier) {
            return Optional.empty();
        }
        return rankings.values().stream()
            .filter(rank -> showRetired || !rank.retired())
            .min(Comparator.comparingInt(TierRank::sortOrder)
                .thenComparing(TierRank::retired)
                .thenComparing(TierRank::gamemode))
            .map(rank -> toBadge(rank, true));
    }

    private static TierBadge toBadge(TierRank rank, boolean fallback) {
        return new TierBadge(
            rank.gamemode(),
            rank.displayLabel(),
            rank,
            rank.displayColorArgb(),
            rank.retired(),
            fallback
        );
    }

    private void scheduleFetch(UUID uuid) {
        try {
            executor.execute(() -> {
                try {
                    Optional<String> body = fetcher.fetchProfileJson(uuid);
                    Map<String, TierRank> parsed = body.map(TierTaggerService::parseProfileJson)
                        .orElse(Collections.emptyMap());
                    putCached(uuid, parsed, ttlMs);
                } catch (Exception ignored) {
                    // Cache transient failure briefly so we do not hammer the API every frame
                    putCached(uuid, Collections.emptyMap(), Math.min(ttlMs, ERROR_BACKOFF_MS));
                } finally {
                    synchronized (TierTaggerService.this) {
                        inFlight.remove(uuid);
                    }
                }
            });
        } catch (RuntimeException rejected) {
            synchronized (this) {
                inFlight.remove(uuid);
            }
        }
    }

    /**
     * Directly stores a parsed ranking map into the LRU+TTL cache at the current clock timestamp.
     */
    public synchronized void putCached(UUID uuid, Map<String, TierRank> rankings) {
        putCached(uuid, rankings, ttlMs);
    }

    private synchronized void putCached(UUID uuid, Map<String, TierRank> rankings, long entryTtlMs) {
        Objects.requireNonNull(uuid, "uuid");
        Map<String, TierRank> safeCopy = (rankings == null || rankings.isEmpty())
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(rankings));
        cache.put(uuid, new CacheEntry(safeCopy, clockMs.getAsLong(), Math.max(1L, entryTtlMs)));
    }

    /**
     * Pure cache read without scheduling any background fetch (primarily for tests/diagnostics).
     */
    public synchronized Optional<Map<String, TierRank>> getCachedIfFresh(UUID uuid) {
        if (uuid == null) {
            return Optional.empty();
        }
        CacheEntry entry = cache.get(uuid);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.isExpired(clockMs.getAsLong())) {
            cache.remove(uuid);
            return Optional.empty();
        }
        return Optional.of(entry.rankings());
    }

    public synchronized int cacheSize() {
        return cache.size();
    }

    public synchronized void clearCache() {
        cache.clear();
        inFlight.clear();
    }

    // -------------------------------------------------------------------------
    // Pure-Java JSON Parser & Rank Utilities
    // -------------------------------------------------------------------------

    /**
     * Parses an MCTiers profile JSON payload into a normalized map of gamemode key -> {@link TierRank}.
     * <p>
     * Resilient to null, empty, truncated, malformed, or partially valid JSON: never throws.
     */
    public static Map<String, TierRank> parseProfileJson(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            JsonElement rootElem = JsonParser.parseString(json);
            if (rootElem == null || !rootElem.isJsonObject()) {
                return Collections.emptyMap();
            }
            JsonObject root = rootElem.getAsJsonObject();
            JsonObject rankingsObj = null;
            if (root.has("rankings") && root.get("rankings").isJsonObject()) {
                rankingsObj = root.getAsJsonObject("rankings");
            } else if (root.has("gamemodes") && root.get("gamemodes").isJsonObject()) {
                rankingsObj = root.getAsJsonObject("gamemodes");
            }
            if (rankingsObj == null) {
                return Collections.emptyMap();
            }

            Map<String, TierRank> result = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : rankingsObj.entrySet()) {
                String normalizedKey = normalizeGamemodeKey(entry.getKey());
                if (normalizedKey.isEmpty()) {
                    continue;
                }
                TierRank parsed = parseRankElement(normalizedKey, entry.getValue());
                if (parsed != null) {
                    result.put(normalizedKey, parsed);
                }
            }
            return result.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(result);
        } catch (RuntimeException ignored) {
            return Collections.emptyMap();
        }
    }

    private static TierRank parseRankElement(String gamemode, JsonElement elem) {
        if (elem == null || elem.isJsonNull()) {
            return null;
        }
        if (elem.isJsonPrimitive() && elem.getAsJsonPrimitive().isString()) {
            return parseCodeString(gamemode, elem.getAsString(), false);
        }
        if (!elem.isJsonObject()) {
            return null;
        }
        JsonObject obj = elem.getAsJsonObject();
        boolean retired = readBoolean(obj, "retired", false);

        // Standard mctiers.com v2 format: { "tier": 1, "pos": 0, "retired": false }
        Integer tier = readInt(obj, "tier");
        if (tier != null) {
            if (tier < 1 || tier > 5) {
                return null;
            }
            Integer pos = readInt(obj, "pos");
            boolean high;
            if (pos != null) {
                high = (pos == 0);
            } else if (obj.has("high") && obj.get("high").isJsonPrimitive()) {
                high = readBoolean(obj, "high", false);
            } else {
                high = false;
            }
            return new TierRank(gamemode, tier, high, retired);
        }

        // Alternate string rank format: { "rank": "HT2", "retired": true }
        if (obj.has("rank") && obj.get("rank").isJsonPrimitive() && obj.get("rank").getAsJsonPrimitive().isString()) {
            return parseCodeString(gamemode, obj.get("rank").getAsString(), retired);
        }
        return null;
    }

    private static TierRank parseCodeString(String gamemode, String rawCode, boolean retiredFlag) {
        if (rawCode == null) {
            return null;
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        boolean retired = retiredFlag;
        if (code.startsWith("R") && code.length() == 4) {
            retired = true;
            code = code.substring(1);
        }
        if (code.length() != 3) {
            return null;
        }
        boolean high;
        if (code.startsWith("HT")) {
            high = true;
        } else if (code.startsWith("LT")) {
            high = false;
        } else {
            return null;
        }
        char digit = code.charAt(2);
        if (digit < '1' || digit > '5') {
            return null;
        }
        return new TierRank(gamemode, digit - '0', high, retired);
    }

    private static Integer readInt(JsonObject obj, String key) {
        if (!obj.has(key)) {
            return null;
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive prim = el.getAsJsonPrimitive();
        if (prim.isNumber()) {
            return prim.getAsInt();
        }
        if (prim.isString()) {
            try {
                return Integer.parseInt(prim.getAsString().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static boolean readBoolean(JsonObject obj, String key, boolean fallback) {
        if (!obj.has(key)) {
            return fallback;
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive()) {
            return fallback;
        }
        JsonPrimitive prim = el.getAsJsonPrimitive();
        if (prim.isBoolean()) {
            return prim.getAsBoolean();
        }
        if (prim.isString()) {
            return Boolean.parseBoolean(prim.getAsString().trim());
        }
        return fallback;
    }

    /**
     * Maps a tier (1..5) and high/low split to its canonical MCTiers ARGB color.
     */
    public static int colorForTier(int tier, boolean high) {
        return switch (tier) {
            case 1 -> high ? COLOR_HT1 : COLOR_LT1;
            case 2 -> high ? COLOR_HT2 : COLOR_LT2;
            case 3 -> high ? COLOR_HT3 : COLOR_LT3;
            case 4 -> high ? COLOR_HT4 : COLOR_LT4;
            case 5 -> high ? COLOR_HT5 : COLOR_LT5;
            default -> COLOR_LT5;
        };
    }

    public static String normalizeGamemodeKey(String key) {
        if (key == null) {
            return "";
        }
        String norm = key.trim().toLowerCase(Locale.ROOT);
        if ("nethpot".equals(norm) || "neth_pot".equals(norm) || "netherite_pot".equals(norm)) {
            return "nethop";
        }
        if ("crystal".equals(norm) || "cpvp".equals(norm)) {
            return "vanilla";
        }
        return norm;
    }

    public static String stripUuid(UUID uuid) {
        return uuid.toString().replace("-", "");
    }

    private static int blendArgb(int a, int b, float t) {
        float clamped = Math.max(0.0f, Math.min(1.0f, t));
        float inv = 1.0f - clamped;
        int aa = (a >>> 24) & 0xFF;
        int ar = (a >>> 16) & 0xFF;
        int ag = (a >>> 8) & 0xFF;
        int ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF;
        int br = (b >>> 16) & 0xFF;
        int bg = (b >>> 8) & 0xFF;
        int bb = b & 0xFF;
        int oa = Math.round(aa * inv + ba * clamped);
        int or = Math.round(ar * inv + br * clamped);
        int og = Math.round(ag * inv + bg * clamped);
        int ob = Math.round(ab * inv + bb * clamped);
        return (oa << 24) | (or << 16) | (og << 8) | ob;
    }
}
