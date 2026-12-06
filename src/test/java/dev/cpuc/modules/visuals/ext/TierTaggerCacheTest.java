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

    private static final String SAMPLE_ELOTIERS_JSON = """
        {
          "flowpvp": [
            {"gamemode":"vanilla","is_ranked":true,"pos":0,"tier":1,"tier_display":"H1","tier_label":"H1","source":"flowpvp"},
            {"gamemode":"sword","is_ranked":true,"pos":0,"tier":2,"tier_display":"M2","tier_label":"MT2","source":"flowpvp"},
            {"gamemode":"neth_pot","is_ranked":true,"pos":1,"tier":3,"tier_display":"L3","tier_label":"L3","source":"flowpvp"},
            {"gamemode":"mace","is_ranked":true,"pos":0,"tier":2,"tier_display":"H2","tier_label":"H2","source":"flowpvp"},
            {"gamemode":"pot","is_ranked":true,"pos":1,"tier":4,"tier_display":"L4","tier_label":"L4","source":"flowpvp"},
            {"gamemode":"axe","is_ranked":false,"pos":0,"tier":0,"tier_display":"","tier_label":"","source":"flowpvp"}
          ],
          "mctiers": [
            {"gamemode":"vanilla","is_ranked":true,"pos":1,"tier":2,"tier_display":"L2","tier_label":"L2","source":"mctiers"},
            {"gamemode":"uhc","is_ranked":true,"pos":0,"tier":3,"tier_display":"H3","tier_label":"H3","source":"mctiers"}
          ],
          "mcpvp": [
            {"gamemode":"smp","is_ranked":true,"pos":0,"tier":1,"tier_display":"H1","tier_label":"H1","source":"mcpvp"}
          ]
        }
        """;

    private static final String SAMPLE_LEGACY_MCTIERS_JSON = """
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
    void parsesRealEloTiersFlowPvpAndPvpHqPayloadsAccurately() {
        TierTaggerService.PlayerTierProfile profile = TierTaggerService.parseProfilePayload(SAMPLE_ELOTIERS_JSON);

        assertFalse(profile.isEmpty());
        assertEquals(5, profile.pvphq().size(), "Unranked axe entry (is_ranked=false) must be ignored");

        TierTaggerService.TierRank vanilla = profile.pvphq().get("vanilla");
        assertNotNull(vanilla);
        assertEquals("HT1", vanilla.code());
        assertEquals("HT1", vanilla.displayLabel());
        assertEquals(TierTaggerService.TierDivision.HIGH, vanilla.division());
        assertEquals(TierTaggerService.COLOR_HT1, vanilla.colorArgb());
        assertFalse(vanilla.retired());

        TierTaggerService.TierRank sword = profile.pvphq().get("sword");
        assertNotNull(sword);
        assertEquals("MT2", sword.code());
        assertEquals(TierTaggerService.TierDivision.MID, sword.division());
        assertEquals(TierTaggerService.COLOR_MT2, sword.colorArgb());

        TierTaggerService.TierRank nethPot = profile.pvphq().get("nethop");
        assertNotNull(nethPot);
        assertEquals("LT3", nethPot.code());
        assertEquals(TierTaggerService.COLOR_LT3, nethPot.colorArgb());

        assertEquals("HT2", profile.pvphq().get("mace").code());
        assertEquals("LT4", profile.pvphq().get("pot").code());
        assertNull(profile.pvphq().get("axe"));

        // Verify secondary sources parsed into their own slots
        assertEquals("LT2", profile.mctiers().get("vanilla").code());
        assertEquals("HT3", profile.mctiers().get("uhc").code());
        assertEquals("HT1", profile.mcpvp().get("smp").code());

        // Verify explicit "pvphq" key alias works and takes precedence over "flowpvp"
        String aliasedJson = """
            {
              "flowpvp": [
                {"gamemode":"vanilla","is_ranked":true,"pos":1,"tier":3,"tier_label":"L3"}
              ],
              "pvphq": [
                {"gamemode":"vanilla","is_ranked":true,"pos":0,"tier":1,"tier_label":"H1"},
                {"gamemode":"sword","is_ranked":true,"tier":2,"tier_display":"M2","retired":true}
              ]
            }
            """;
        TierTaggerService.PlayerTierProfile aliased = TierTaggerService.parseProfilePayload(aliasedJson);
        assertEquals("HT1", aliased.pvphq().get("vanilla").code());
        assertEquals("MT2", aliased.pvphq().get("sword").code());
        assertEquals("RMT2", aliased.pvphq().get("sword").displayLabel());
        assertTrue(aliased.pvphq().get("sword").retired());
    }

    @Test
    void supportsPvpHqOnlyAutoFallbackAndLegacyMcTiersSourceModes() {
        // Player unranked on PvPHQ, ranked on MCTiers & MCPvP
        String noPvpHqJson = """
            {
              "flowpvp": [],
              "mctiers": [
                {"gamemode":"vanilla","is_ranked":true,"pos":0,"tier":2,"tier_label":"H2"}
              ],
              "mcpvp": [
                {"gamemode":"sword","is_ranked":true,"pos":0,"tier":1,"tier_label":"H1"}
              ]
            }
            """;
        TierTaggerService.PlayerTierProfile noPvpHq = TierTaggerService.parseProfilePayload(noPvpHqJson);

        // PVPHQ strict -> empty
        assertTrue(TierTaggerService.selectBadge(
            noPvpHq, TierTaggerModule.TierSource.PVPHQ, TierTaggerModule.Gamemode.VANILLA, true, true
        ).isEmpty());

        // AUTO -> falls back to MCTiers HT2
        Optional<TierTaggerService.TierBadge> autoFromMcTiers = TierTaggerService.selectBadge(
            noPvpHq, TierTaggerModule.TierSource.AUTO, TierTaggerModule.Gamemode.VANILLA, true, true
        );
        assertTrue(autoFromMcTiers.isPresent());
        assertEquals("HT2", autoFromMcTiers.get().label());

        // Player unranked on both PvPHQ and MCTiers -> AUTO falls back to MCPvP
        String onlyMcPvpJson = """
            {
              "flowpvp": [],
              "mctiers": [],
              "mcpvp": [
                {"gamemode":"mace","is_ranked":true,"pos":1,"tier":3,"tier_label":"L3"}
              ]
            }
            """;
        TierTaggerService.PlayerTierProfile onlyMcPvp = TierTaggerService.parseProfilePayload(onlyMcPvpJson);
        Optional<TierTaggerService.TierBadge> autoFromMcPvp = TierTaggerService.selectBadge(
            onlyMcPvp, TierTaggerModule.TierSource.AUTO, TierTaggerModule.Gamemode.MACE, true, true
        );
        assertTrue(autoFromMcPvp.isPresent());
        assertEquals("LT3", autoFromMcPvp.get().label());

        // When ranked on PvPHQ, both PVPHQ and AUTO prefer PvPHQ over MCTiers
        TierTaggerService.PlayerTierProfile full = TierTaggerService.parseProfilePayload(SAMPLE_ELOTIERS_JSON);
        assertEquals("HT1", TierTaggerService.selectBadge(
            full, TierTaggerModule.TierSource.PVPHQ, TierTaggerModule.Gamemode.VANILLA, true, true
        ).orElseThrow().label());
        assertEquals("HT1", TierTaggerService.selectBadge(
            full, TierTaggerModule.TierSource.AUTO, TierTaggerModule.Gamemode.VANILLA, true, true
        ).orElseThrow().label());
        assertEquals("LT2", TierTaggerService.selectBadge(
            full, TierTaggerModule.TierSource.MCTIERS, TierTaggerModule.Gamemode.VANILLA, true, true
        ).orElseThrow().label());
    }

    @Test
    void parsesLegacyMcTiersProfileJsonAccurately() {
        Map<String, TierTaggerService.TierRank> parsed = TierTaggerService.parseProfileJson(
            SAMPLE_LEGACY_MCTIERS_JSON, TierTaggerModule.TierSource.MCTIERS
        );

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
    void parsesAlternateStringAndGamemodeAliasFormats() {
        String altJson = """
            {
              "rankings": {
                "nethpot": "HT2",
                "crystal": { "rank": "RLT1" },
                "sword": { "rank": "MT3", "retired": true },
                "diamond_pot": { "tier": 4, "pos": 0 }
              }
            }
            """;
        Map<String, TierTaggerService.TierRank> parsed = TierTaggerService.parseProfileJson(altJson);
        assertEquals(4, parsed.size());
        assertEquals("HT2", parsed.get("nethop").code());
        assertFalse(parsed.get("nethop").retired());

        assertEquals("LT1", parsed.get("vanilla").code());
        assertTrue(parsed.get("vanilla").retired());

        assertEquals("MT3", parsed.get("sword").code());
        assertEquals("RMT3", parsed.get("sword").displayLabel());
        assertTrue(parsed.get("sword").retired());

        assertEquals("HT4", parsed.get("pot").code());
    }

    @Test
    void mapsEveryHtMtLtTierRankColorAndPrestigeOrderingCleanly() {
        int[] tiers = {1, 2, 3, 4, 5};
        TierTaggerService.TierDivision[] divisions = {
            TierTaggerService.TierDivision.HIGH,
            TierTaggerService.TierDivision.MID,
            TierTaggerService.TierDivision.LOW
        };
        Set<Integer> uniqueColors = new HashSet<>();
        int prevOrder = -1;

        for (int tier : tiers) {
            for (TierTaggerService.TierDivision division : divisions) {
                TierTaggerService.TierRank rank = new TierTaggerService.TierRank("vanilla", tier, division, false);
                int argb = rank.colorArgb();
                assertEquals(0xFF, (argb >>> 24) & 0xFF, "Rank color must be fully opaque ARGB");
                uniqueColors.add(argb);
                assertTrue(rank.sortOrder() > prevOrder, "Sort order must strictly increase from HT1 through MT/LT to LT5");
                prevOrder = rank.sortOrder();
            }
        }
        assertEquals(15, uniqueColors.size(), "All 15 ranks HT1..MT5..LT5 should map to distinct ARGB colors");
    }

    @Test
    void selectsPreferredModeRespectsRetiredAndFallsBackToHighestTier() {
        Map<String, TierTaggerService.TierRank> rankings = TierTaggerService.parseProfileJson("""
            {
              "flowpvp": [
                {"gamemode":"neth_pot","is_ranked":true,"pos":1,"tier":1,"tier_label":"RL1","retired":true},
                {"gamemode":"sword","is_ranked":true,"pos":0,"tier":2,"tier_label":"M2","retired":false},
                {"gamemode":"axe","is_ranked":true,"pos":0,"tier":4,"tier_label":"H4","retired":false}
              ]
            }
            """, TierTaggerModule.TierSource.PVPHQ);

        // Direct hit on NETHPOT (normalized to nethop) when retired allowed
        Optional<TierTaggerService.TierBadge> nethRetired = TierTaggerService.selectBadge(
            rankings, TierTaggerModule.Gamemode.NETHPOT, true, true
        );
        assertTrue(nethRetired.isPresent());
        assertEquals("RLT1", nethRetired.get().label());
        assertFalse(nethRetired.get().fallback());

        // When retired hidden, NETHPOT falls back to highest active tier (MT2 sword)
        Optional<TierTaggerService.TierBadge> nethFallback = TierTaggerService.selectBadge(
            rankings, TierTaggerModule.Gamemode.NETHPOT, false, true
        );
        assertTrue(nethFallback.isPresent());
        assertEquals("MT2", nethFallback.get().label());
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
        TierTaggerService.PlayerTierProfile sample = TierTaggerService.parseProfilePayload(SAMPLE_ELOTIERS_JSON);

        service.putCachedProfile(p1, sample);
        service.putCachedProfile(p2, sample);
        assertEquals(2, service.cacheSize());

        // Access p1 so p2 becomes least-recently-used
        assertTrue(service.getCachedIfFresh(p1).isPresent());
        service.putCachedProfile(p3, sample);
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
                    return Optional.of(SAMPLE_ELOTIERS_JSON);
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

            // PvPHQ default resolves HT1 Vanilla and MT2 Sword from cached EloTiers payload
            Optional<TierTaggerService.TierBadge> vanillaBadge = service.resolveBadge(
                player, TierTaggerModule.TierSource.PVPHQ, TierTaggerModule.Gamemode.VANILLA, true, true
            );
            assertTrue(vanillaBadge.isPresent());
            assertEquals("HT1", vanillaBadge.get().label());

            Optional<TierTaggerService.TierBadge> swordBadge = service.resolveBadge(
                player, TierTaggerModule.TierSource.PVPHQ, TierTaggerModule.Gamemode.SWORD, true, true
            );
            assertTrue(swordBadge.isPresent());
            assertEquals("MT2", swordBadge.get().label());

            // Switching to MCTIERS resolves LT2 Vanilla immediately from the same cached profile
            Optional<TierTaggerService.TierBadge> mcTiersBadge = service.resolveBadge(
                player, TierTaggerModule.TierSource.MCTIERS, TierTaggerModule.Gamemode.VANILLA, true, true
            );
            assertTrue(mcTiersBadge.isPresent());
            assertEquals("LT2", mcTiersBadge.get().label());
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
            "{\"flowpvp\": null, \"mctiers\": \"oops\"}",
            "{\"flowpvp\": [null, 123, \"bad\", {\"gamemode\": \"vanilla\", \"tier\": 0, \"pos\": 0}]}",
            "{\"flowpvp\": [{\"gamemode\": \"vanilla\", \"tier\": 6, \"tier_label\": \"H6\"}]}",
            "{\"flowpvp\": [{\"gamemode\": \"vanilla\", \"is_ranked\": false, \"tier\": 1, \"tier_label\": \"H1\"}]}",
            "{\"rankings\": null}",
            "{\"rankings\": \"oops\"}",
            "{\"rankings\": {\"vanilla\": {\"tier\": 0, \"pos\": 0}}}",
            "{\"rankings\": {\"vanilla\": {\"tier\": 6, \"pos\": 0}}}",
            "{\"rankings\": {\"vanilla\": {\"tier\": \"abc\", \"pos\": \"xyz\"}}}",
            "{\"rankings\": {\"vanilla\": [1, 2, 3]}}"
        };

        for (String payload : badPayloads) {
            TierTaggerService.PlayerTierProfile parsed = assertDoesNotThrow(
                () -> TierTaggerService.parseProfilePayload(payload),
                "Parser must never throw for payload: " + payload
            );
            assertTrue(parsed.isEmpty(), "Expected empty profile for invalid payload: " + payload);
        }

        // Partial validity: valid entries survive alongside malformed siblings in EloTiers arrays
        String mixed = """
            {
              "flowpvp": [
                {"gamemode": "vanilla", "tier": 99, "pos": 0},
                {"gamemode": "sword", "is_ranked": true, "tier": 2, "pos": 0, "tier_label": "H2"},
                null,
                {"gamemode": "", "tier": 1, "pos": 0}
              ]
            }
            """;
        Map<String, TierTaggerService.TierRank> mixedParsed = TierTaggerService.parseProfileJson(
            mixed, TierTaggerModule.TierSource.PVPHQ
        );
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
        assertEquals("PvPHQ Tiers", tier.getName());
        assertEquals(TierTaggerModule.TierSource.PVPHQ, tier.getTierSource());
        assertEquals(TierTaggerModule.Gamemode.VANILLA, tier.getGamemode());
        assertEquals(8, TierTaggerModule.Gamemode.values().length);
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
