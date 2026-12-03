package dev.cpuc.modules.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.RespawnAnchorBlock;

/**
 * Independent CPvP combat audio mixer hooked into Minecraft 26.2's {@code SoundEngine.play(...)}.
 * Provides per-category volume multipliers (0.0 - 1.0) for End Crystal explosions, Totem of Undying pops,
 * player attack/crit hits, and Respawn Anchor blasts/charges.
 */
public final class CrystalSoundMixerModule extends Module {
    public static final String ID = "crystal_sound_mixer";

    private static final long RECENT_ANCHOR_WINDOW_MS = 2_000L;
    private static final double RECENT_ANCHOR_RADIUS_SQ = 20.25; // 4.5 blocks squared

    private final NumberSetting crystalVolume;
    private final NumberSetting totemVolume;
    private final NumberSetting attackVolume;
    private final NumberSetting anchorVolume;

    // Tracks the most recent respawn anchor sound position so its explosion blast
    // (which plays entity.generic.explode after the block is removed) is routed cleanly to anchorVolume.
    private long lastAnchorSoundMs = 0L;
    private double lastAnchorX = 0.0;
    private double lastAnchorY = 0.0;
    private double lastAnchorZ = 0.0;

    public enum SoundBucket {
        CRYSTAL_EXPLOSION,
        TOTEM_POP,
        ATTACK_HIT,
        ANCHOR_BLAST,
        OTHER
    }

    public CrystalSoundMixerModule() {
        super(
            ID,
            "Crystal Sound Mixer",
            "Independent volume multipliers for End Crystal explosions, Totem pops, attack/crit hits, and Respawn Anchor blasts.",
            Category.CHAT_QOL,
            true
        );

        this.crystalVolume = numberSetting(
            "crystal_volume",
            "Crystal Explosions",
            "Volume multiplier for End Crystal & generic combat explosions.",
            0.55, 0.0, 1.0, 0.05, "x"
        );
        this.totemVolume = numberSetting(
            "totem_volume",
            "Totem Pops",
            "Volume multiplier for Totem of Undying activation pops.",
            0.70, 0.0, 1.0, 0.05, "x"
        );
        this.attackVolume = numberSetting(
            "attack_volume",
            "Attack & Crit Hits",
            "Volume multiplier for melee player attack, sweep, knockback, and critical hit sounds.",
            1.00, 0.0, 1.0, 0.05, "x"
        );
        this.anchorVolume = numberSetting(
            "anchor_volume",
            "Respawn Anchor Blasts",
            "Volume multiplier for Respawn Anchor explosions, charges, and depletion sounds.",
            0.60, 0.0, 1.0, 0.05, "x"
        );
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    /**
     * Resolves the volume multiplier in {@code [0.0, 1.0]} for an incoming {@link SoundInstance}.
     * Returns {@code 1.0f} for sounds outside the four combat mixer categories.
     */
    public float resolveVolumeMultiplier(SoundInstance sound) {
        if (sound == null || !isModuleActive()) {
            return 1.0f;
        }
        Identifier id = sound.getIdentifier();
        if (id == null) {
            return 1.0f;
        }
        String path = id.getPath();
        SoundBucket bucket = classifySound(path, sound.getX(), sound.getY(), sound.getZ());
        return switch (bucket) {
            case CRYSTAL_EXPLOSION -> ColorMath.clamp(crystalVolume.getFloat(), 0.0f, 1.0f);
            case TOTEM_POP -> ColorMath.clamp(totemVolume.getFloat(), 0.0f, 1.0f);
            case ATTACK_HIT -> ColorMath.clamp(attackVolume.getFloat(), 0.0f, 1.0f);
            case ANCHOR_BLAST -> ColorMath.clamp(anchorVolume.getFloat(), 0.0f, 1.0f);
            case OTHER -> 1.0f;
        };
    }

    public SoundBucket classifySound(String soundPath, double x, double y, double z) {
        if (soundPath == null || soundPath.isEmpty()) {
            return SoundBucket.OTHER;
        }

        // 1. Totem of Undying pop
        if ("item.totem.use".equals(soundPath)) {
            return SoundBucket.TOTEM_POP;
        }

        // 2. Player attack / crit / sweep / knockback hit sounds
        if (soundPath.startsWith("entity.player.attack.")) {
            return SoundBucket.ATTACK_HIT;
        }

        // 3. Respawn Anchor direct sounds (record location so follow-up blast routes to ANCHOR_BLAST)
        if (soundPath.startsWith("block.respawn_anchor.")) {
            lastAnchorSoundMs = System.currentTimeMillis();
            lastAnchorX = x;
            lastAnchorY = y;
            lastAnchorZ = z;
            return SoundBucket.ANCHOR_BLAST;
        }

        // 4. Explosions: distinguish Respawn Anchor blasts from End Crystal / generic explosions
        if ("entity.generic.explode".equals(soundPath) || "entity.dragon_fireball.explode".equals(soundPath)) {
            if (isLikelyRespawnAnchorBlast(x, y, z)) {
                return SoundBucket.ANCHOR_BLAST;
            }
            return SoundBucket.CRYSTAL_EXPLOSION;
        }

        return SoundBucket.OTHER;
    }

    private boolean isLikelyRespawnAnchorBlast(double x, double y, double z) {
        long now = System.currentTimeMillis();
        if (now - lastAnchorSoundMs <= RECENT_ANCHOR_WINDOW_MS) {
            double dx = x - lastAnchorX;
            double dy = y - lastAnchorY;
            double dz = z - lastAnchorZ;
            if (dx * dx + dy * dy + dz * dz <= RECENT_ANCHOR_RADIUS_SQ) {
                return true;
            }
        }

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (level == null) {
            return false;
        }
        BlockPos center = BlockPos.containing(x, y, z);
        for (int ox = -1; ox <= 1; ox++) {
            for (int oy = -1; oy <= 1; oy++) {
                for (int oz = -1; oz <= 1; oz++) {
                    if (level.getBlockState(center.offset(ox, oy, oz)).getBlock() instanceof RespawnAnchorBlock) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public NumberSetting crystalVolume() {
        return crystalVolume;
    }

    public NumberSetting totemVolume() {
        return totemVolume;
    }

    public NumberSetting attackVolume() {
        return attackVolume;
    }

    public NumberSetting anchorVolume() {
        return anchorVolume;
    }
}
