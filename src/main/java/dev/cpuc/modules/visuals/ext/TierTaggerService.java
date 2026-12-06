package dev.cpuc.modules.visuals.ext;

import com.google.gson.JsonArray;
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
 * Asynchronous PvPHQ Tiers (via EloTiers public API, plus optional MCTiers / MCPvP fallback)
 * profile fetcher and LRU+TTL cache.
 * <p>
 * All network I/O runs on a single shared background daemon executor with a strict 4-second
 * timeout so the Minecraft render thread is never blocked. Pure-Java JSON parsing, tier
 * color mapping, LRU eviction, and TTL expiration are fully clock-injectable for unit tests.
 */
public final class TierTaggerService {
    public static final String ELOTIERS_API_URL = "https://elotiers.com/api/profile?q=";
    public static final String MCTIERS_API_BASE_URL = "https://mctiers.com/api/profile/";
    public static final String API_BASE_URL = ELOTIERS_API_URL;

    public static final long DEFAULT_TTL_MS = 30L * 60L * 1000L;
    public static final long ERROR_BACKOFF_MS = 60_000L;
    public static final int DEFAULT_MAX_ENTRIES = 1024;
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(4);

    // Iconic PvPHQ / tier rank palette (ARGB) covering HT, MT, and LT divisions
    public static final int COLOR_HT1 = 0xFFE8BA3A;
    public static final int COLOR_MT1 = 0xFFDFB748;
    public static final int COLOR_LT1 = 0xFFD5B355;

    public static final int COLOR_HT2 = 0xFFC4D3E7;
    public static final int COLOR_MT2 = 0xFFB2BDCB;
    public static final int COLOR_LT2 = 0xFFA0A7B2;

    public static final int COLOR_HT3 = 0xFFF89F5A;
    public static final int COLOR_MT3 = 0xFFDF8D4E;
    public static final int COLOR_LT3 = 0xFFC67B42;

    public static final int COLOR_HT4 = 0xFF81749A;
    public static final int COLOR_MT4 = 0xFF736789;
    public static final int COLOR_LT4 = 0xFF655B79;

    public static final int COLOR_HT5 = 0xFF8F82A8;
    public static final int COLOR_MT5 = 0xFF7E7692;
    public static final int COLOR_LT5 = 0xFF6E6A7C;

    public static final int COLOR_RETIRED_TINT = 0xFF9EA7B8;

    private static volatile TierTaggerService instance;

    private final LongSupplier clockMs;
    private final int maxEntries;
    private final long ttlMs;
    private final ProfileFetcher fetcher;
    private final ProfileFetcher legacyMcTiersFetcher;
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
     * Tier sub-division supporting High (HT), Mid (MT), and Low (LT) ranks.
     */
    public enum TierDivision {
        HIGH("HT", 0),
        MID("MT", 1),
        LOW("LT", 2);

        private final String prefix;
        private final int orderOffset;

        TierDivision(String prefix, int orderOffset) {
            this.prefix = prefix;
            this.orderOffset = orderOffset;
        }

        public String prefix() {
            return prefix;
        }

        public int orderOffset() {
            return orderOffset;
        }
    }

    /**
     * Parsed ranking entry for a single gamemode (HT1..LT5, including MT1..MT5 + retired flag + ARGB color).
     */
    public record TierRank(String gamemode, int tier, TierDivision division, boolean retired) {
        public TierRank {
            gamemode = normalizeGamemodeKey(gamemode);
            division = Objects.requireNonNull(division, "division");
            if (tier < 1 || tier > 5) {
                throw new IllegalArgumentException("Tier must be between 1 and 5, got " + tier);
            }
        }

        /**
         * Backwards-compatible constructor mapping {@code high = true -> HIGH, false -> LOW}.
         */
        public TierRank(String gamemode, int tier, boolean high, boolean retired) {
            this(gamemode, tier, high ? TierDivision.HIGH : TierDivision.LOW, retired);
        }

        public boolean high() {
            return division == TierDivision.HIGH;
        }

        /**
         * Standard tier code, e.g. {@code HT1}, {@code MT2}, {@code LT3}, {@code HT5}.
         */
        public String code() {
            return division.prefix() + tier;
        }

        /**
         * Display label that prefixes {@code R} for retired tiers (e.g. {@code RHT1}, {@code RMT2}).
         */
        public String displayLabel() {
            return retired ? "R" + code() : code();
        }

        /**
         * Lower value = higher prestige ({@code HT1 = 3 < MT1 = 4 < LT1 = 5 < HT2 = 6 ... < LT5 = 17}).
         */
        public int sortOrder() {
            return tier * 3 + division.orderOffset();
        }

        /**
         * Canonical rank ARGB color.
         */
        public int colorArgb() {
            return colorForTier(tier, division);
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
     * Multi-source tier profile parsed from EloTiers (PvPHQ/FlowPvP + MCTiers + MCPvP) or legacy MCTiers.
     */
    public record PlayerTierProfile(
        Map<String, TierRank> pvphq,
        Map<String, TierRank> mctiers,
        Map<String, TierRank> mcpvp
    ) {
        public static final PlayerTierProfile EMPTY = new PlayerTierProfile(
            Collections.emptyMap(),
            Collections.emptyMap(),
            Collections.emptyMap()
        );

        public PlayerTierProfile {
            pvphq = safeImmutableCopy(pvphq);
            mctiers = safeImmutableCopy(mctiers);
            mcpvp = safeImmutableCopy(mcpvp);
        }

        public boolean isEmpty() {
            return pvphq.isEmpty() && mctiers.isEmpty() && mcpvp.isEmpty();
        }

        public Map<String, TierRank> rankingsFor(TierTaggerModule.TierSource source) {
            TierTaggerModule.TierSource effective = source != null ? source : TierTaggerModule.TierSource.PVPHQ;
            return switch (effective) {
                case PVPHQ -> pvphq;
                case MCTIERS -> mctiers;
                case AUTO -> {
                    if (!pvphq.isEmpty()) {
                        yield pvphq;
                    }
                    if (!mctiers.isEmpty()) {
                        yield mctiers;
                    }
                    yield mcpvp;
                }
            };
        }

        public PlayerTierProfile withMcTiers(Map<String, TierRank> extraMcTiers) {
            if (extraMcTiers == null || extraMcTiers.isEmpty()) {
                return this;
            }
            Map<String, TierRank> merged = new LinkedHashMap<>(mctiers);
            for (Map.Entry<String, TierRank> e : extraMcTiers.entrySet()) {
                merged.putIfAbsent(e.getKey(), e.getValue());
            }
            return new PlayerTierProfile(pvphq, merged, mcpvp);
        }

        private static Map<String, TierRank> safeImmutableCopy(Map<String, TierRank> map) {
            if (map == null || map.isEmpty()) {
                return Collections.emptyMap();
            }
            return Collections.unmodifiableMap(new LinkedHashMap<>(map));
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

    private record CacheEntry(PlayerTierProfile profile, long cachedAtMs, long customTtlMs) {
        boolean isExpired(long nowMs) {
            long age = nowMs - cachedAtMs;
            return age < 0L || age >= customTtlMs;
        }
    }

    public TierTaggerService(
        LongSupplier clockMs,
        int maxEntries,
        long ttlMs,
        ProfileFetcher fetcher,
        ProfileFetcher legacyMcTiersFetcher,
        ExecutorService executor
    ) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.maxEntries = Math.max(1, maxEntries);
        this.ttlMs = Math.max(1L, ttlMs);
        this.fetcher = fetcher;
        this.legacyMcTiersFetcher = legacyMcTiersFetcher;
        this.executor = executor;
        this.cache = new LinkedHashMap<>(Math.min(64, this.maxEntries + 1), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<UUID, CacheEntry> eldest) {
                return size() > TierTaggerService.this.maxEntries;
            }
        };
    }

    public TierTaggerService(LongSupplier clockMs, int maxEntries, long ttlMs, ProfileFetcher fetcher, ExecutorService executor) {
        this(clockMs, maxEntries, ttlMs, fetcher, null, executor);
    }

    /**
     * Pure-Java cache-only constructor useful for unit tests without background threads.
     */
    public TierTaggerService(LongSupplier clockMs, int maxEntries, long ttlMs) {
        this(clockMs, maxEntries, ttlMs, null, null, null);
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

        ProfileFetcher eloTiersFetcher = uuid -> fetchUrlJson(httpClient, ELOTIERS_API_URL + stripUuid(uuid), "EloTiers");
        ProfileFetcher legacyMcTiers = uuid -> fetchUrlJson(httpClient, MCTIERS_API_BASE_URL + stripUuid(uuid), "MCTiers");

        return new TierTaggerService(
            System::currentTimeMillis,
            DEFAULT_MAX_ENTRIES,
            DEFAULT_TTL_MS,
            eloTiersFetcher,
            legacyMcTiers,
            backgroundExecutor
        );
    }

    private static Optional<String> fetchUrlJson(HttpClient httpClient, String url, String label) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(url))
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
        throw new IllegalStateException(label + " HTTP " + status);
    }

    /**
     * Non-blocking multi-source profile lookup. If the entry is missing or expired and an async fetcher
     * is configured, schedules a single background HTTP request and returns {@link Optional#empty()} immediately.
     */
    public Optional<PlayerTierProfile> getProfile(UUID uuid, TierTaggerModule.TierSource source) {
        if (uuid == null) {
            return Optional.empty();
        }
        long now = clockMs.getAsLong();
        boolean shouldSchedule = false;
        synchronized (this) {
            CacheEntry entry = cache.get(uuid);
            if (entry != null && !entry.isExpired(now)) {
                return Optional.of(entry.profile());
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
            scheduleFetch(uuid, source != null ? source : TierTaggerModule.TierSource.PVPHQ);
        }
        return Optional.empty();
    }

    /**
     * Non-blocking cache lookup for a specific tier source.
     */
    public Optional<Map<String, TierRank>> getRankings(UUID uuid, TierTaggerModule.TierSource source) {
        return getProfile(uuid, source).map(p -> p.rankingsFor(source));
    }

    /**
     * Non-blocking cache lookup using {@link TierTaggerModule.TierSource#PVPHQ} (default).
     */
    public Optional<Map<String, TierRank>> getRankings(UUID uuid) {
        return getRankings(uuid, TierTaggerModule.TierSource.PVPHQ);
    }

    /**
     * Non-blocking badge resolution for a player UUID using tier source, preferred gamemode,
     * retired visibility, and highest-tier fallback rules.
     */
    public Optional<TierBadge> resolveBadge(
        UUID uuid,
        TierTaggerModule.TierSource source,
        TierTaggerModule.Gamemode preferredMode,
        boolean showRetired,
        boolean fallbackHighestTier
    ) {
        Optional<PlayerTierProfile> cached = getProfile(uuid, source);
        if (cached.isEmpty() || cached.get().isEmpty()) {
            return Optional.empty();
        }
        return selectBadge(cached.get(), source, preferredMode, showRetired, fallbackHighestTier);
    }

    /**
     * Backwards-compatible non-blocking badge resolution defaulting to {@link TierTaggerModule.TierSource#PVPHQ}.
     */
    public Optional<TierBadge> resolveBadge(
        UUID uuid,
        TierTaggerModule.Gamemode preferredMode,
        boolean showRetired,
        boolean fallbackHighestTier
    ) {
        return resolveBadge(uuid, TierTaggerModule.TierSource.PVPHQ, preferredMode, showRetired, fallbackHighestTier);
    }

    /**
     * Pure multi-source badge selection logic operating on a parsed {@link PlayerTierProfile}.
     */
    public static Optional<TierBadge> selectBadge(
        PlayerTierProfile profile,
        TierTaggerModule.TierSource source,
        TierTaggerModule.Gamemode preferredMode,
        boolean showRetired,
        boolean fallbackHighestTier
    ) {
        if (profile == null || profile.isEmpty()) {
            return Optional.empty();
        }
        TierTaggerModule.TierSource effective = source != null ? source : TierTaggerModule.TierSource.PVPHQ;
        return switch (effective) {
            case PVPHQ -> selectBadge(profile.pvphq(), preferredMode, showRetired, fallbackHighestTier);
            case MCTIERS -> selectBadge(profile.mctiers(), preferredMode, showRetired, fallbackHighestTier);
            case AUTO -> {
                Optional<TierBadge> pvphqBadge = selectBadge(profile.pvphq(), preferredMode, showRetired, fallbackHighestTier);
                if (pvphqBadge.isPresent()) {
                    yield pvphqBadge;
                }
                Optional<TierBadge> mcTiersBadge = selectBadge(profile.mctiers(), preferredMode, showRetired, fallbackHighestTier);
                if (mcTiersBadge.isPresent()) {
                    yield mcTiersBadge;
                }
                yield selectBadge(profile.mcpvp(), preferredMode, showRetired, fallbackHighestTier);
            }
        };
    }

    /**
     * Pure selection logic operating on a single source's parsed gamemode->rank map.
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
            for (String rawKey : preferredMode.apiKeys()) {
                String key = normalizeGamemodeKey(rawKey);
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

    private void scheduleFetch(UUID uuid, TierTaggerModule.TierSource requestedSource) {
        try {
            executor.execute(() -> {
                try {
                    PlayerTierProfile parsed = PlayerTierProfile.EMPTY;
                    boolean primaryFailed = false;
                    try {
                        Optional<String> body = fetcher.fetchProfileJson(uuid);
                        parsed = body.map(TierTaggerService::parseProfilePayload)
                            .orElse(PlayerTierProfile.EMPTY);
                    } catch (Exception ignored) {
                        primaryFailed = true;
                    }

                    // If user explicitly picked legacy MCTIERS and EloTiers failed or returned no mctiers data,
                    // optionally query legacy mctiers.com endpoint as fallback.
                    if (requestedSource == TierTaggerModule.TierSource.MCTIERS
                        && parsed.mctiers().isEmpty()
                        && legacyMcTiersFetcher != null
                    ) {
                        try {
                            Optional<String> legacyBody = legacyMcTiersFetcher.fetchProfileJson(uuid);
                            if (legacyBody.isPresent()) {
                                PlayerTierProfile legacyProfile = parseProfilePayload(legacyBody.get());
                                parsed = parsed.withMcTiers(legacyProfile.mctiers());
                                primaryFailed = false;
                            }
                        } catch (Exception ignored) {
                            // Fall through to backoff if primary also failed
                        }
                    }

                    if (primaryFailed) {
                        putCachedProfile(uuid, PlayerTierProfile.EMPTY, Math.min(ttlMs, ERROR_BACKOFF_MS));
                    } else {
                        putCachedProfile(uuid, parsed, ttlMs);
                    }
                } catch (Exception ignored) {
                    putCachedProfile(uuid, PlayerTierProfile.EMPTY, Math.min(ttlMs, ERROR_BACKOFF_MS));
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
     * Directly stores a multi-source {@link PlayerTierProfile} into the LRU+TTL cache at the current clock timestamp.
     */
    public synchronized void putCachedProfile(UUID uuid, PlayerTierProfile profile) {
        putCachedProfile(uuid, profile, ttlMs);
    }

    /**
     * Directly stores a parsed ranking map (as PvPHQ rankings) into the LRU+TTL cache at the current clock timestamp.
     */
    public synchronized void putCached(UUID uuid, Map<String, TierRank> rankings) {
        PlayerTierProfile profile = (rankings == null || rankings.isEmpty())
            ? PlayerTierProfile.EMPTY
            : new PlayerTierProfile(rankings, Collections.emptyMap(), Collections.emptyMap());
        putCachedProfile(uuid, profile, ttlMs);
    }

    private synchronized void putCachedProfile(UUID uuid, PlayerTierProfile profile, long entryTtlMs) {
        Objects.requireNonNull(uuid, "uuid");
        PlayerTierProfile safeProfile = profile != null ? profile : PlayerTierProfile.EMPTY;
        cache.put(uuid, new CacheEntry(safeProfile, clockMs.getAsLong(), Math.max(1L, entryTtlMs)));
    }

    /**
     * Pure cache read returning the cached {@link PlayerTierProfile} without scheduling any background fetch.
     */
    public synchronized Optional<PlayerTierProfile> getCachedProfileIfFresh(UUID uuid) {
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
        return Optional.of(entry.profile());
    }

    /**
     * Pure cache read without scheduling any background fetch (primarily for tests/diagnostics).
     */
    public synchronized Optional<Map<String, TierRank>> getCachedIfFresh(UUID uuid) {
        return getCachedProfileIfFresh(uuid).map(p -> p.rankingsFor(TierTaggerModule.TierSource.AUTO));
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
     * Parses either an EloTiers multi-source payload ({@code flowpvp} / {@code pvphq}, {@code mctiers},
     * {@code mcpvp}) or a legacy MCTiers profile JSON ({@code rankings} / {@code gamemodes}) into a
     * {@link PlayerTierProfile}.
     * <p>
     * Resilient to null, empty, truncated, malformed, or partially valid JSON: never throws.
     */
    public static PlayerTierProfile parseProfilePayload(String json) {
        if (json == null || json.isBlank()) {
            return PlayerTierProfile.EMPTY;
        }
        try {
            JsonElement rootElem = JsonParser.parseString(json);
            if (rootElem == null || !rootElem.isJsonObject()) {
                return PlayerTierProfile.EMPTY;
            }
            JsonObject root = rootElem.getAsJsonObject();

            Map<String, TierRank> pvphqMap = new LinkedHashMap<>();
            if (root.has("flowpvp")) {
                mergeRankings(pvphqMap, parseRankCollection(root.get("flowpvp")), false);
            }
            if (root.has("pvphq")) {
                // Explicit "pvphq" key takes precedence over "flowpvp" if both exist
                mergeRankings(pvphqMap, parseRankCollection(root.get("pvphq")), true);
            }

            Map<String, TierRank> mcTiersMap = new LinkedHashMap<>();
            if (root.has("mctiers")) {
                mergeRankings(mcTiersMap, parseRankCollection(root.get("mctiers")), false);
            }
            if (root.has("rankings") && root.get("rankings").isJsonObject()) {
                mergeRankings(mcTiersMap, parseRankCollection(root.get("rankings")), false);
            } else if (root.has("gamemodes") && root.get("gamemodes").isJsonObject()) {
                mergeRankings(mcTiersMap, parseRankCollection(root.get("gamemodes")), false);
            }

            Map<String, TierRank> mcpvpMap = new LinkedHashMap<>();
            if (root.has("mcpvp")) {
                mergeRankings(mcpvpMap, parseRankCollection(root.get("mcpvp")), false);
            }

            if (pvphqMap.isEmpty() && mcTiersMap.isEmpty() && mcpvpMap.isEmpty()) {
                return PlayerTierProfile.EMPTY;
            }
            return new PlayerTierProfile(pvphqMap, mcTiersMap, mcpvpMap);
        } catch (RuntimeException ignored) {
            return PlayerTierProfile.EMPTY;
        }
    }

    /**
     * Parses a profile JSON payload and extracts the gamemode->rank map for the requested {@code source}.
     */
    public static Map<String, TierRank> parseProfileJson(String json, TierTaggerModule.TierSource source) {
        return parseProfilePayload(json).rankingsFor(source);
    }

    /**
     * Parses a profile JSON payload using {@link TierTaggerModule.TierSource#AUTO} (PvPHQ first,
     * falling back to MCTiers / MCPvP). Never throws.
     */
    public static Map<String, TierRank> parseProfileJson(String json) {
        return parseProfileJson(json, TierTaggerModule.TierSource.AUTO);
    }

    private static Map<String, TierRank> parseRankCollection(JsonElement collectionElem) {
        if (collectionElem == null || collectionElem.isJsonNull()) {
            return Collections.emptyMap();
        }
        Map<String, TierRank> result = new LinkedHashMap<>();
        if (collectionElem.isJsonArray()) {
            JsonArray arr = collectionElem.getAsJsonArray();
            for (JsonElement elem : arr) {
                if (elem == null || !elem.isJsonObject()) {
                    continue;
                }
                JsonObject obj = elem.getAsJsonObject();
                if (obj.has("is_ranked") && !readBoolean(obj, "is_ranked", true)) {
                    continue;
                }
                String rawMode = readString(obj, "gamemode");
                if (rawMode == null || rawMode.isBlank()) {
                    rawMode = readString(obj, "mode");
                }
                if (rawMode == null || rawMode.isBlank()) {
                    rawMode = readString(obj, "kit");
                }
                String normalizedKey = normalizeGamemodeKey(rawMode);
                if (normalizedKey.isEmpty()) {
                    continue;
                }
                TierRank parsed = parseRankElement(normalizedKey, obj);
                if (parsed != null) {
                    putBestRank(result, normalizedKey, parsed);
                }
            }
        } else if (collectionElem.isJsonObject()) {
            JsonObject rankingsObj = collectionElem.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : rankingsObj.entrySet()) {
                String normalizedKey = normalizeGamemodeKey(entry.getKey());
                if (normalizedKey.isEmpty()) {
                    continue;
                }
                TierRank parsed = parseRankElement(normalizedKey, entry.getValue());
                if (parsed != null) {
                    putBestRank(result, normalizedKey, parsed);
                }
            }
        }
        return result.isEmpty() ? Collections.emptyMap() : result;
    }

    private static void mergeRankings(Map<String, TierRank> target, Map<String, TierRank> incoming, boolean overwrite) {
        for (Map.Entry<String, TierRank> e : incoming.entrySet()) {
            if (overwrite) {
                target.put(e.getKey(), e.getValue());
            } else {
                putBestRank(target, e.getKey(), e.getValue());
            }
        }
    }

    private static void putBestRank(Map<String, TierRank> target, String key, TierRank candidate) {
        TierRank existing = target.get(key);
        if (existing == null) {
            target.put(key, candidate);
            return;
        }
        // Prefer active ranks over retired; otherwise prefer higher prestige (lower sortOrder)
        if (existing.retired() && !candidate.retired()) {
            target.put(key, candidate);
        } else if (existing.retired() == candidate.retired() && candidate.sortOrder() < existing.sortOrder()) {
            target.put(key, candidate);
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
        if (obj.has("is_ranked") && !readBoolean(obj, "is_ranked", true)) {
            return null;
        }
        boolean retired = readBoolean(obj, "retired", false);

        // If an explicit "tier" field is present, validate it is within [1..5]
        Integer explicitTier = null;
        if (obj.has("tier") && !obj.get("tier").isJsonNull()) {
            explicitTier = readInt(obj, "tier");
            if (explicitTier == null || explicitTier < 1 || explicitTier > 5) {
                return null;
            }
        }

        // First try explicit label strings (supports H1..H5, M1..M5, L1..L5, HT1..LT5, MT1..MT5, RHT1..)
        String[] labelKeys = {"tier_label", "tier_display", "rank"};
        for (String labelKey : labelKeys) {
            String rawLabel = readString(obj, labelKey);
            if (rawLabel != null && !rawLabel.isBlank()) {
                TierRank fromLabel = parseCodeString(gamemode, rawLabel, retired);
                if (fromLabel != null) {
                    return fromLabel;
                }
            }
        }

        // Standard numeric format: { "tier": 1, "pos": 0, "retired": false }
        if (explicitTier != null) {
            TierDivision division = resolveDivision(obj);
            return new TierRank(gamemode, explicitTier, division, retired);
        }
        return null;
    }

    private static TierDivision resolveDivision(JsonObject obj) {
        String divStr = readString(obj, "division");
        if (divStr == null) {
            divStr = readString(obj, "subtier");
        }
        if (divStr != null) {
            String norm = divStr.trim().toUpperCase(Locale.ROOT);
            if (norm.equals("HIGH") || norm.equals("H") || norm.equals("HT")) {
                return TierDivision.HIGH;
            }
            if (norm.equals("MID") || norm.equals("MIDDLE") || norm.equals("M") || norm.equals("MT")) {
                return TierDivision.MID;
            }
            if (norm.equals("LOW") || norm.equals("L") || norm.equals("LT")) {
                return TierDivision.LOW;
            }
        }
        Integer pos = readInt(obj, "pos");
        if (pos != null) {
            return pos == 0 ? TierDivision.HIGH : TierDivision.LOW;
        }
        if (obj.has("high") && obj.get("high").isJsonPrimitive()) {
            return readBoolean(obj, "high", false) ? TierDivision.HIGH : TierDivision.LOW;
        }
        return TierDivision.LOW;
    }

    /**
     * Parses short or full tier codes:
     * {@code H1..H5 / HT1..HT5 -> HIGH}, {@code M1..M5 / MT1..MT5 -> MID}, {@code L1..L5 / LT1..LT5 -> LOW},
     * with optional leading {@code R} for retired ranks (e.g. {@code RH1}, {@code RMT2}, {@code RLT3}).
     */
    public static TierRank parseCodeString(String gamemode, String rawCode, boolean retiredFlag) {
        if (rawCode == null) {
            return null;
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        boolean retired = retiredFlag;
        if (code.startsWith("R") && (code.length() == 3 || code.length() == 4)) {
            retired = true;
            code = code.substring(1);
        }
        TierDivision division;
        char digit;
        if (code.length() == 3) {
            if (code.startsWith("HT")) {
                division = TierDivision.HIGH;
            } else if (code.startsWith("MT")) {
                division = TierDivision.MID;
            } else if (code.startsWith("LT")) {
                division = TierDivision.LOW;
            } else {
                return null;
            }
            digit = code.charAt(2);
        } else if (code.length() == 2) {
            char first = code.charAt(0);
            if (first == 'H') {
                division = TierDivision.HIGH;
            } else if (first == 'M') {
                division = TierDivision.MID;
            } else if (first == 'L') {
                division = TierDivision.LOW;
            } else {
                return null;
            }
            digit = code.charAt(1);
        } else {
            return null;
        }
        if (digit < '1' || digit > '5') {
            return null;
        }
        return new TierRank(gamemode, digit - '0', division, retired);
    }

    private static String readString(JsonObject obj, String key) {
        if (!obj.has(key)) {
            return null;
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive prim = el.getAsJsonPrimitive();
        return prim.isString() ? prim.getAsString() : null;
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
     * Maps a tier (1..5) and division (HT/MT/LT) to its canonical ARGB color.
     */
    public static int colorForTier(int tier, TierDivision division) {
        TierDivision div = division != null ? division : TierDivision.LOW;
        return switch (tier) {
            case 1 -> switch (div) {
                case HIGH -> COLOR_HT1;
                case MID -> COLOR_MT1;
                case LOW -> COLOR_LT1;
            };
            case 2 -> switch (div) {
                case HIGH -> COLOR_HT2;
                case MID -> COLOR_MT2;
                case LOW -> COLOR_LT2;
            };
            case 3 -> switch (div) {
                case HIGH -> COLOR_HT3;
                case MID -> COLOR_MT3;
                case LOW -> COLOR_LT3;
            };
            case 4 -> switch (div) {
                case HIGH -> COLOR_HT4;
                case MID -> COLOR_MT4;
                case LOW -> COLOR_LT4;
            };
            case 5 -> switch (div) {
                case HIGH -> COLOR_HT5;
                case MID -> COLOR_MT5;
                case LOW -> COLOR_LT5;
            };
            default -> COLOR_LT5;
        };
    }

    /**
     * Backwards-compatible tier color mapping for High/Low divisions.
     */
    public static int colorForTier(int tier, boolean high) {
        return colorForTier(tier, high ? TierDivision.HIGH : TierDivision.LOW);
    }

    public static String normalizeGamemodeKey(String key) {
        if (key == null) {
            return "";
        }
        String norm = key.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "nethpot", "neth_pot", "netherite_pot", "netheritepot", "nethop" -> "nethop";
            case "crystal", "cpvp", "vanilla" -> "vanilla";
            case "pot", "diamond_pot", "diamondpot", "diapot", "dpot" -> "pot";
            default -> norm;
        };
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
