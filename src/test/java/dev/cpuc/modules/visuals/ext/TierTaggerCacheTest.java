package dev.cpuc.modules.visuals.ext;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ModuleManager;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TierTaggerCacheTest {

    private static final String SAMPLE_MCTIERS_JSON = """
        {
          "uuid": "069a79f444e94726a5befca90e38aaf5",
          "name": "CrystalAce",
          "region": "NA",
          "points": 310,
          "overall": 12,
          "rankings": {
            "vanilla": { "tier": 1, "pos": 0, "peak_tier": 1, "peak_pos": 0, "retired": false },
            "nethop":  { "tier": 2, "pos": 1, "retired": true },
            "sword":   { "tier": 3, "pos": 0, "retired": false },
            "axe":     { "tier": 4, "pos": 1, "retired": false },
            "uhc":     { "tier": 5, "pos": 0, "retired": false },
            "smp":     { "tier": 5, "pos": 1, "retired": true }
          }
        }
        """;

    @Test
    void parsesStandardMcTiersProfileJsonAccurately() {
        Map<String, TierTaggerService.TierRank> parsed = TierTaggerService.parseProfileJson(SAMPLE_MCTIERS_JSON);

        assertEquals(6, parsed.size());

        TierTaggerService.TierRank vanilla = parsed.get("vanilla");
        assertNotNull(vanilla);
        assertEquals("HT1", vanilla.code());
        assertEquals("HT1", vanilla.displayLabel());
        assertFalse(vanilla.retired());
        assertEquals(TierTaggerService.COLOR_HT1, vanilla.colorArgb());

        TierTaggerService.TierRank nethop = parsed.get("nethop");
        assertNotNull(nethop);
        assertEquals("LT2", nethop.code());
        assertEquals("RLT2", nethop.displayLabel());
        assertTrue(nethop.retired());
        assertEquals(TierTaggerService.COLOR_LT2, nethop.colorArgb());
        assertNotEquals(nethop.colorArgb(), nethop.displayColorArgb(), "Retired rank should have a distinct cooled display color");

        assertEquals("HT3", parsed.get("sword").code());
        assertEquals("LT4", parsed.get("axe").code());
        assertEquals("HT5", parsed.get("uhc").code());
        assertEquals("LT5", parsed.get("smp").code());
        assertTrue(parsed.get("smp").retired());
    }

    @Test
    void parsesAlternateStringAndNethpotAliasFormats() {
        String altJson = """
            {
              "rankings": {
                "nethpot": "HT2",
                "crystal": { "rank": "RLT1" },
                "sword": { "rank": "LT3", "retired": true }
              }
            }
            """;
        Map<String, TierTaggerService.TierRank> parsed = TierTaggerService.parseProfileJson(altJson);
        assertEquals(3, parsed.size());
        assertEquals("HT2", parsed.get("nethop").code());
        assertFalse(parsed.get("nethop").retired());

        assertEquals("LT1", parsed.get("vanilla").code());
        assertTrue(parsed.get("vanilla").retired());

        assertEquals("LT3", parsed.get("sword").code());
        assertTrue(parsed.get("sword").retired());
    }

    @Test
    void mapsEveryTierRankColorAndPrestigeOrderingCleanly() {
        int[] tiers = {1, 2, 3, 4, 5};
        Set<Integer> uniqueColors = new HashSet<>();
        int prevOrder = -1;

        for (int tier : tiers) {
            for (boolean high : new boolean[]{true, false}) {
                TierTaggerService.TierRank rank = new TierTaggerService.TierRank("vanilla", tier, high, false);
                int argb = rank.colorArgb();
                assertEquals(0xFF, (argb >>> 24) & 0xFF, "Rank color must be fully opaque ARGB");
                uniqueColors.add(argb);
                assertTrue(rank.sortOrder() > prevOrder, "Sort order must strictly increase from HT1 to LT5");
                prevOrder = rank.sortOrder();
            }
        }
        assertEquals(10, uniqueColors.size(), "All 10 ranks HT1..LT5 should map to distinct ARGB colors");
    }

    @Test
    void selectsPreferredModeRespectsRetiredAndFallsBackToHighestTier() {
        Map<String, TierTaggerService.TierRank> rankings = TierTaggerService.parseProfileJson("""
            {
              "rankings": {
                "nethop": { "tier": 1, "pos": 1, "retired": true },
                "sword":  { "tier": 2, "pos": 0, "retired": false },
                "axe":    { "tier": 4, "pos": 0, "retired": false }
              }
            }
            """);

        // Direct hit on NETHPOT (normalized to nethop) when retired allowed
        Optional<TierTaggerService.TierBadge> nethRetired = TierTaggerService.selectBadge(
            rankings, TierTaggerModule.Gamemode.NETHPOT, true, true
        );
        assertTrue(nethRetired.isPresent());
        assertEquals("RLT1", nethRetired.get().label());
        assertFalse(nethRetired.get().fallback());

        // When retired hidden, NETHPOT falls back to highest active tier (HT2 sword)
        Optional<TierTaggerService.TierBadge> nethFallback = TierTaggerService.selectBadge(
            rankings, TierTaggerModule.Gamemode.NETHPOT, false, true
        );
        assertTrue(nethFallback.isPresent());
        assertEquals("HT2", nethFallback.get().label());
        assertTrue(nethFallback.get().fallback());

        // Unranked in VANILLA with fallback disabled -> empty
        Optional<TierTaggerService.TierBadge> vanillaNoFallback = TierTaggerService.selectBadge(
            rankings, TierTaggerModule.Gamemode.VANILLA, true, false
        );
        assertTrue(vanillaNoFallback.isEmpty());

        // Unranked in VANILLA with fallback enabled & retired enabled -> highest overall (RLT1)
        Optional<TierTaggerService.TierBadge> vanillaFallback = TierTaggerService.selectBadge(
            rankings, TierTaggerModule.Gamemode.VANILLA, true, true
        );
        assertTrue(vanillaFallback.isPresent());
        assertEquals("RLT1", vanillaFallback.get().label());
        assertTrue(vanillaFallback.get().fallback());
    }

    @Test
    void enforcesThirtyMinuteTtlExpiryAndLruEviction() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        TierTaggerService service = new TierTaggerService(clock::get, 2, TierTaggerService.DEFAULT_TTL_MS);

        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        Map<String, TierTaggerService.TierRank> sample = TierTaggerService.parseProfileJson(SAMPLE_MCTIERS_JSON);

        service.putCached(p1, sample);
        service.putCached(p2, sample);
        assertEquals(2, service.cacheSize());

        // Access p1 so p2 becomes least-recently-used
        assertTrue(service.getCachedIfFresh(p1).isPresent());
        service.putCached(p3, sample);
        assertEquals(2, service.cacheSize());
        assertTrue(service.getCachedIfFresh(p2).isEmpty(), "Least-recently-used entry p2 should be evicted");
        assertTrue(service.getCachedIfFresh(p1).isPresent());
        assertTrue(service.getCachedIfFresh(p3).isPresent());

        // Still fresh at 29m59s
        clock.addAndGet(TierTaggerService.DEFAULT_TTL_MS - 1_000L);
        assertTrue(service.getCachedIfFresh(p1).isPresent());

        // Expired at exactly 30m00s
        clock.addAndGet(1_000L);
        assertTrue(service.getCachedIfFresh(p1).isEmpty(), "Entry must expire after 30-minute TTL");
    }

    @Test
    void fetchesAsynchronouslyWithoutBlockingAndDeduplicatesInFlight() throws Exception {
        AtomicLong clock = new AtomicLong(5_000L);
        AtomicInteger fetchCalls = new AtomicInteger(0);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            TierTaggerService service = new TierTaggerService(
                clock::get,
                64,
                TierTaggerService.DEFAULT_TTL_MS,
                uuid -> {
                    fetchCalls.incrementAndGet();
                    started.countDown();
                    release.await(2, TimeUnit.SECONDS);
                    return Optional.of(SAMPLE_MCTIERS_JSON);
                },
                exec
            );

            UUID player = UUID.randomUUID();
            // Multiple render-thread calls return empty immediately and trigger only ONE fetch
            assertTrue(service.getRankings(player).isEmpty());
            assertTrue(service.getRankings(player).isEmpty());
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertTrue(service.getRankings(player).isEmpty());
            assertEquals(1, fetchCalls.get());

            release.countDown();
            exec.shutdown();
            assertTrue(exec.awaitTermination(2, TimeUnit.SECONDS));

            Optional<TierTaggerService.TierBadge> badge = service.resolveBadge(
                player, TierTaggerModule.Gamemode.VANILLA, true, true
            );
            assertTrue(badge.isPresent());
            assertEquals("HT1", badge.get().label());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void handlesMalformedAndHostileJsonWithoutThrowing() {
        String[] badPayloads = {
            null,
            "",
            "   ",
            "{",
            "not json at all",
            "[]",
            "12345",
            "{\"rankings\": null}",
            "{\"rankings\": \"oops\"}",
            "{\"rankings\": {\"vanilla\": {\"tier\": 0, \"pos\": 0}}}",
            "{\"rankings\": {\"vanilla\": {\"tier\": 6, \"pos\": 0}}}",
            "{\"rankings\": {\"vanilla\": {\"tier\": \"abc\", \"pos\": \"xyz\"}}}",
            "{\"rankings\": {\"vanilla\": [1, 2, 3]}}"
        };

        for (String payload : badPayloads) {
            Map<String, TierTaggerService.TierRank> parsed = assertDoesNotThrow(
                () -> TierTaggerService.parseProfileJson(payload),
                "Parser must never throw for payload: " + payload
            );
            assertTrue(parsed.isEmpty(), "Expected empty map for invalid payload: " + payload);
        }

        // Partial validity: valid entries survive alongside malformed siblings
        String mixed = """
            {
              "rankings": {
                "vanilla": { "tier": 99, "pos": 0 },
                "sword":   { "tier": 2, "pos": 0, "retired": false },
                "broken":  null
              }
            }
            """;
        Map<String, TierTaggerService.TierRank> mixedParsed = TierTaggerService.parseProfileJson(mixed);
        assertEquals(1, mixedParsed.size());
        assertEquals("HT2", mixedParsed.get("sword").code());
    }

    @Test
    void detectsObfuscatedHealthAndRegistersAllFiveM2Modules() {
        // Normal reliable health
        assertTrue(EnhancedNametagsModule.isHealthReliable(16.0f, 20.0f, 4.0f, false, false, null));
        // Obfuscated NaN / zero while alive / sentinel values
        assertFalse(EnhancedNametagsModule.isHealthReliable(Float.NaN, 20.0f, 0.0f, false, false, null));
        assertFalse(EnhancedNametagsModule.isHealthReliable(0.0f, 20.0f, 0.0f, false, false, null));
        assertFalse(EnhancedNametagsModule.isHealthReliable(999.0f, 20.0f, 0.0f, false, false, null));
        // Dummy below-name health objective mismatching frozen 20.0 entity health
        assertFalse(EnhancedNametagsModule.isHealthReliable(20.0f, 20.0f, 0.0f, false, true, 7));
        // Legitimate below-name health objective matching real health
        assertTrue(EnhancedNametagsModule.isHealthReliable(14.0f, 20.0f, 0.0f, false, true, 14));

        // Verify M2VisualsModules registration & exact default states
        ModuleManager manager = new ModuleManager();
        M2VisualsModules.registerAll(manager, new EventBus());
        assertEquals(5, manager.getAll().size());

        TierTaggerModule tier = manager.require(TierTaggerModule.class);
        assertTrue(tier.isDefaultEnabled());
        assertEquals(Category.COMBAT, tier.getCategory());
        assertFalse(tier.isServerSensitive());

        EnhancedNametagsModule nametags = manager.require(EnhancedNametagsModule.class);
        assertFalse(nametags.isDefaultEnabled());
        assertTrue(nametags.isServerSensitive());
        assertEquals(Category.COMBAT, nametags.getCategory());
        assertEquals(EnhancedNametagsModule.SERVER_WARNING, nametags.getServerSensitiveWarning());

        LegacyVisualsModule legacy = manager.require(LegacyVisualsModule.class);
        assertFalse(legacy.isDefaultEnabled());
        assertEquals(Category.ANIMATIONS, legacy.getCategory());

        ItemPhysicsModule physics = manager.require(ItemPhysicsModule.class);
        assertFalse(physics.isDefaultEnabled());
        assertEquals(Category.VISUALS, physics.getCategory());

        ProjectileOpacityModule proj = manager.require(ProjectileOpacityModule.class);
        assertTrue(proj.isDefaultEnabled());
        assertEquals(Category.CLARITY, proj.getCategory());
        assertEquals(0.65f, proj.getBobberOpacity(), 0.001f);
        assertEquals(0.85f, proj.getArrowOpacity(), 0.001f);
        assertEquals(0.90f, proj.getProjectileOpacity(), 0.001f);
    }
}
