package dev.cpuc.modules.visuals.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import java.util.Locale;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ReadOnlyScoreInfo;
import net.minecraft.world.scores.Scoreboard;

/**
 * Renders sleek frosted-glass rounded nametag pills above players with optional MCTiers badge,
 * ping latency, live Totem Pop count, and hearts HP with automatic obfuscated-health hiding.
 * <p>
 * Marked {@code serverSensitive = true} and defaulted OFF so Competitive Safe Mode automatically
 * disables it when required.
 */
public final class EnhancedNametagsModule extends Module {
    public static final String SERVER_WARNING =
        "Health & pop pills on nametags may be restricted on competitive networks; auto-hides obfuscated health.";

    private final BoolSetting showTierBadge;
    private final BoolSetting showHealth;
    private final BoolSetting showPing;
    private final BoolSetting showTotemPops;
    private final BoolSetting hideObfuscatedHealth;
    private final BoolSetting showSelf;
    private final BoolSetting throughWalls;
    private final NumberSetting scale;
    private final NumberSetting backgroundOpacity;

    public EnhancedNametagsModule() {
        super(
            "enhanced_nametags",
            "Enhanced Nametags",
            "Frosted-glass rounded nametag pills showing MCTiers badge, ping, live totem pops, and hearts HP.",
            Category.COMBAT,
            false,
            true,
            SERVER_WARNING,
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE
        );
        this.showTierBadge = boolSetting(
            "show_tier_badge",
            "Show Tier Badge",
            "Include color-coded MCTiers badge from Tier Tagger on the pill.",
            true
        );
        this.showHealth = boolSetting(
            "show_health",
            "Show Health",
            "Display player hearts HP pill (automatically hidden when server obfuscates health).",
            true
        );
        this.showPing = boolSetting(
            "show_ping",
            "Show Ping",
            "Display latency in milliseconds next to the player name.",
            true
        );
        this.showTotemPops = boolSetting(
            "show_totem_pops",
            "Show Totem Pops",
            "Display live Totem of Undying pop counter pill when the player has popped.",
            true
        );
        this.hideObfuscatedHealth = boolSetting(
            "hide_obfuscated_health",
            "Auto-Hide Obfuscated HP",
            "Automatically suppress the HP pill if health metadata is NaN, 0, or obscured by dummy scoreboard plugins.",
            true
        );
        this.showSelf = boolSetting(
            "show_self",
            "Show Own Nametag",
            "Render the enhanced nametag pill above yourself in third-person camera.",
            false
        );
        this.throughWalls = boolSetting(
            "through_walls",
            "See Through Walls",
            "Allow nametag pills to stay legible through translucent/occluding blocks (dimmed when sneaking).",
            false
        );
        this.scale = numberSetting(
            "scale",
            "Pill Scale",
            "Overall scale multiplier for enhanced nametag pills.",
            1.0,
            0.60,
            1.80,
            0.05,
            "x"
        );
        this.backgroundOpacity = numberSetting(
            "background_opacity",
            "Glass Opacity",
            "Frosted-glass backdrop opacity for nametag pills.",
            0.72,
            0.20,
            1.00,
            0.05,
            ""
        );
    }

    public boolean isShowTierBadge() {
        return showTierBadge.get();
    }

    public boolean isShowHealth() {
        return showHealth.get();
    }

    public boolean isShowPing() {
        return showPing.get();
    }

    public boolean isShowTotemPops() {
        return showTotemPops.get();
    }

    public boolean isHideObfuscatedHealth() {
        return hideObfuscatedHealth.get();
    }

    public boolean isShowSelf() {
        return showSelf.get();
    }

    public boolean isThroughWalls() {
        return throughWalls.get();
    }

    public float getScale() {
        return scale.getFloat();
    }

    public float getBackgroundOpacity() {
        return backgroundOpacity.getFloat();
    }

    public static EnhancedNametagsModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return null;
        }
        EnhancedNametagsModule module = client.moduleManager().getByClass(EnhancedNametagsModule.class).orElse(null);
        return (module != null && client.moduleManager().isEffectivelyEnabled(module)) ? module : null;
    }

    /**
     * Checks whether a player's client-visible health metadata is reliable or obfuscated by
     * anti-health-indicator server plugins (NaN, 0 while alive, sentinel max, or conflicting
     * dummy below-name health scoreboard).
     */
    public static boolean isPlayerHealthReliable(Player player) {
        if (player == null) {
            return false;
        }
        float health = player.getHealth();
        float maxHealth = player.getMaxHealth();
        float absorption = player.getAbsorptionAmount();
        boolean deadOrDying = player.isDeadOrDying();

        Integer belowNameHealthScore = null;
        boolean belowNameIsHealthDummy = false;
        Scoreboard scoreboard = player.level() != null ? player.level().getScoreboard() : null;
        if (scoreboard != null) {
            Objective belowName = scoreboard.getDisplayObjective(DisplaySlot.BELOW_NAME);
            if (belowName != null) {
                String objName = belowName.getName().toLowerCase(Locale.ROOT);
                String displayText = belowName.getDisplayName().getString().toLowerCase(Locale.ROOT);
                boolean looksLikeHealth = objName.contains("health")
                    || objName.contains("hp")
                    || displayText.contains("hp")
                    || displayText.contains("health")
                    || displayText.contains("❤")
                    || displayText.contains("♥");
                if (looksLikeHealth) {
                    belowNameIsHealthDummy = true;
                    ReadOnlyScoreInfo scoreInfo = scoreboard.getPlayerScoreInfo(player, belowName);
                    if (scoreInfo != null) {
                        belowNameHealthScore = scoreInfo.value();
                    }
                }
            }
        }

        return isHealthReliable(health, maxHealth, absorption, deadOrDying, belowNameIsHealthDummy, belowNameHealthScore);
    }

    /**
     * Pure-Java testable obfuscated-health heuristic.
     */
    public static boolean isHealthReliable(
        float health,
        float maxHealth,
        float absorption,
        boolean deadOrDying,
        boolean belowNameHealthObjectivePresent,
        Integer belowNameScoreValue
    ) {
        if (!Float.isFinite(health) || !Float.isFinite(maxHealth) || maxHealth <= 0.0f) {
            return false;
        }
        if (health <= 0.0f && !deadOrDying) {
            return false;
        }
        if (health > maxHealth * 4.0f) {
            return false;
        }
        if (Float.isNaN(absorption) || Float.isInfinite(absorption) || absorption < 0.0f) {
            return false;
        }
        if (belowNameHealthObjectivePresent && belowNameScoreValue != null) {
            // Classic server health obfuscation leaves entity metadata stuck at maxHealth (e.g. 20)
            // or 1.0 while a dummy scoreboard displays a different or zeroed score.
            int reportedTotal = Math.round(health + Math.max(0.0f, absorption));
            int rawHp = Math.round(health);
            int score = belowNameScoreValue;
            if (score <= 0 && !deadOrDying) {
                return false;
            }
            boolean matchesRaw = Math.abs(score - rawHp) <= 2;
            boolean matchesTotal = Math.abs(score - reportedTotal) <= 2;
            boolean matchesPercent = Math.abs(score - Math.round((health / maxHealth) * 100.0f)) <= 5;
            if (!matchesRaw && !matchesTotal && !matchesPercent && Math.abs(health - maxHealth) < 0.01f) {
                return false;
            }
        }
        return true;
    }

    /**
     * Formats HP in hearts (e.g. {@code 10.0❤} or {@code 9.5+2❤} with golden absorption).
     */
    public static String formatHearts(float health, float absorption) {
        float safeHealth = Float.isFinite(health) ? Math.max(0.0f, health) : 0.0f;
        float safeAbs = Float.isFinite(absorption) ? Math.max(0.0f, absorption) : 0.0f;
        float hearts = safeHealth * 0.5f;
        float absHearts = safeAbs * 0.5f;
        if (absHearts >= 0.25f) {
            return String.format(Locale.ROOT, "%.1f+%.0f❤", hearts, Math.ceil(absHearts));
        }
        return String.format(Locale.ROOT, "%.1f❤", hearts);
    }

    /**
     * Resolves a semantic ARGB color for a health fraction in {@code [0, 1]}.
     */
    public static int healthColorArgb(float health, float maxHealth) {
        float ratio = (maxHealth > 0.0f) ? Math.max(0.0f, Math.min(1.0f, health / maxHealth)) : 0.0f;
        if (ratio >= 0.65f) {
            return 0xFF5EE89A; // Crisp emerald green
        }
        if (ratio >= 0.35f) {
            return 0xFFF7C948; // Amber warning
        }
        return 0xFFFF5C6C; // Critical coral red
    }

    /**
     * Resolves a semantic ARGB color for player latency in ms.
     */
    public static int pingColorArgb(int pingMs) {
        if (pingMs < 70) {
            return 0xFF7BE8B4;
        }
        if (pingMs < 140) {
            return 0xFFF5D061;
        }
        return 0xFFFF7A7A;
    }
}
