package dev.cpuc.modules.visuals.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.Module;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Displays live PvPHQ (and optional MCTiers) combat rankings beside player nametags (and exposes
 * badges to {@link EnhancedNametagsModule}) via {@link TierTaggerService}'s non-blocking LRU+TTL cache.
 */
public final class TierTaggerModule extends Module {

    public enum TierSource {
        PVPHQ,
        AUTO,
        MCTIERS
    }

    public enum Gamemode {
        VANILLA("vanilla", "crystal"),
        SWORD("sword"),
        AXE("axe"),
        MACE("mace"),
        NETHPOT("nethop", "neth_pot", "nethpot"),
        POT("pot", "diamond_pot", "diapot"),
        UHC("uhc"),
        SMP("smp");

        private final List<String> apiKeys;

        Gamemode(String... apiKeys) {
            this.apiKeys = List.of(apiKeys);
        }

        public List<String> apiKeys() {
            return apiKeys;
        }
    }

    private final ModeSetting<TierSource> tierSource;
    private final ModeSetting<Gamemode> gamemode;
    private final BoolSetting showRetired;
    private final BoolSetting fallbackHighestTier;
    private final BoolSetting showInVanillaNametags;

    public TierTaggerModule() {
        super(
            "tier_tagger",
            "PvPHQ Tiers",
            "Displays live PvPHQ (and optional MCTiers) PvP rank badges next to player nametags.",
            Category.COMBAT,
            true
        );
        this.tierSource = modeSetting(
            "tier_source",
            "Tier Source",
            "Ranking source: PVPHQ (default), AUTO (PvPHQ with MCTiers/MCPvP fallback), or legacy MCTIERS.",
            TierSource.PVPHQ
        );
        this.gamemode = modeSetting(
            "gamemode",
            "Gamemode",
            "Primary PvPHQ / tier ladder to display (VANILLA = Crystal PvP).",
            Gamemode.VANILLA
        );
        this.showRetired = boolSetting(
            "show_retired",
            "Show Retired",
            "Display retired tier ranks (prefixed with R) when available.",
            true
        );
        this.fallbackHighestTier = boolSetting(
            "fallback_highest_tier",
            "Fallback Highest Tier",
            "If a player is unranked in the chosen gamemode, show their highest available tier.",
            true
        );
        this.showInVanillaNametags = boolSetting(
            "show_in_vanilla_nametags",
            "Decorate Vanilla Nametags",
            "Prepend a crisp colored [HT3] tier prefix to vanilla player nametags even when Enhanced Nametags is OFF.",
            true
        );
    }

    public TierSource getTierSource() {
        return tierSource.get();
    }

    public Gamemode getGamemode() {
        return gamemode.get();
    }

    public boolean isShowRetired() {
        return showRetired.get();
    }

    public boolean isFallbackHighestTier() {
        return fallbackHighestTier.get();
    }

    public boolean isShowInVanillaNametags() {
        return showInVanillaNametags.get();
    }

    public boolean isActive() {
        CpucClient client = CpucClient.getInstance();
        return client != null && client.moduleManager().isEffectivelyEnabled(this);
    }

    /**
     * Returns the cached {@link TierTaggerService.TierBadge} for {@code uuid} if available,
     * scheduling a non-blocking background HTTP lookup on cache miss.
     */
    public Optional<TierTaggerService.TierBadge> getBadgeFor(UUID uuid) {
        if (uuid == null || !isEnabled()) {
            return Optional.empty();
        }
        return TierTaggerService.getInstance().resolveBadge(
            uuid,
            tierSource.get(),
            gamemode.get(),
            showRetired.get(),
            fallbackHighestTier.get()
        );
    }

    public static TierTaggerModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return null;
        }
        TierTaggerModule module = client.moduleManager().getByClass(TierTaggerModule.class).orElse(null);
        return (module != null && client.moduleManager().isEffectivelyEnabled(module)) ? module : null;
    }

    public static Optional<TierTaggerService.TierBadge> resolveBadgeFor(UUID uuid) {
        TierTaggerModule module = getActive();
        if (module == null || uuid == null) {
            return Optional.empty();
        }
        return module.getBadgeFor(uuid);
    }
}
