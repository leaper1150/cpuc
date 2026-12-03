package dev.cpuc.modules.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.particle.AttackSweepParticle;
import net.minecraft.client.particle.BaseAshSmokeParticle;
import net.minecraft.client.particle.CampfireSmokeParticle;
import net.minecraft.client.particle.CritParticle;
import net.minecraft.client.particle.ExplodeParticle;
import net.minecraft.client.particle.FireworkParticles;
import net.minecraft.client.particle.FlameParticle;
import net.minecraft.client.particle.GustParticle;
import net.minecraft.client.particle.GustSeedParticle;
import net.minecraft.client.particle.HugeExplosionParticle;
import net.minecraft.client.particle.HugeExplosionSeedParticle;
import net.minecraft.client.particle.LavaParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SpellParticle;
import net.minecraft.client.particle.TotemParticle;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;

/**
 * Combat particle remover and density/scale cleaner for blinding PvP clutter:
 * Explosions, Fire & Smoke, Totem Pops, Potion Swirls, and Critical Hits.
 */
public final class ParticleCleanerModule extends Module {
    public enum ParticleGroup {
        EXPLOSION,
        FIRE_SMOKE,
        TOTEM,
        CRIT,
        POTION,
        OTHER
    }

    private final BoolSetting removeExplosions;
    private final BoolSetting removeFireSmoke;

    private final BoolSetting removeTotemParticles;
    private final NumberSetting totemDensity;
    private final NumberSetting totemScale;

    private final BoolSetting removePotionSwirls;

    private final BoolSetting critsEnabled;
    private final NumberSetting critDensity;
    private final NumberSetting critScale;

    public ParticleCleanerModule() {
        super(
            "particle_cleaner",
            "Particle Cleaner",
            "Removes blinding explosion blasts, fire/smoke clutter, and potion swirls with totem & crit density/scale controls.",
            Category.CLARITY,
            true
        );

        this.removeExplosions = boolSetting(
            "remove_explosions",
            "Remove Explosions",
            "Completely remove blinding crystal explosion blasts, shockwaves, poof, and flash particles.",
            true
        );
        this.removeFireSmoke = boolSetting(
            "remove_fire_smoke",
            "Remove Fire & Smoke",
            "Completely remove blinding smoke, flame, campfire smoke, lava spark, and ash particles.",
            true
        );

        this.removeTotemParticles = boolSetting(
            "remove_totem_particles",
            "Remove Totem Particles",
            "Completely remove Totem of Undying pop particles.",
            false
        );
        this.totemDensity = numberSetting("totem_density", "Totem Density", "Fraction of totem pop particles kept.", 0.25, 0.0, 1.0, 0.05, "");
        this.totemScale = numberSetting("totem_scale", "Totem Scale", "Visual size multiplier for totem pop particles.", 0.60, 0.10, 2.0, 0.05, "x");

        this.removePotionSwirls = boolSetting(
            "remove_potion_swirls",
            "Remove Potion Swirls",
            "Completely remove intrusive potion effect swirl particles in first-person combat.",
            true
        );

        this.critsEnabled = boolSetting("crits", "Critical Hits", "Render critical and enchanted hit particles.", true);
        this.critDensity = numberSetting("crit_density", "Crit Density", "Fraction of critical hit particles kept.", 1.0, 0.0, 1.0, 0.05, "");
        this.critScale = numberSetting("crit_scale", "Crit Scale", "Visual size multiplier for critical hit particles.", 0.90, 0.10, 2.0, 0.05, "x");
    }

    public static ParticleGroup classify(ParticleOptions options) {
        if (options == null) {
            return ParticleGroup.OTHER;
        }
        ParticleType<?> type = options.getType();
        if (type == ParticleTypes.EXPLOSION
            || type == ParticleTypes.EXPLOSION_EMITTER
            || type == ParticleTypes.FLASH
            || type == ParticleTypes.POOF
            || type == ParticleTypes.GUST
            || type == ParticleTypes.SMALL_GUST
            || type == ParticleTypes.GUST_EMITTER_LARGE
            || type == ParticleTypes.GUST_EMITTER_SMALL) {
            return ParticleGroup.EXPLOSION;
        }
        if (type == ParticleTypes.SMOKE
            || type == ParticleTypes.LARGE_SMOKE
            || type == ParticleTypes.WHITE_SMOKE
            || type == ParticleTypes.FLAME
            || type == ParticleTypes.SMALL_FLAME
            || type == ParticleTypes.SOUL_FIRE_FLAME
            || type == ParticleTypes.COPPER_FIRE_FLAME
            || type == ParticleTypes.CAMPFIRE_COSY_SMOKE
            || type == ParticleTypes.CAMPFIRE_SIGNAL_SMOKE
            || type == ParticleTypes.LAVA
            || type == ParticleTypes.ASH
            || type == ParticleTypes.WHITE_ASH) {
            return ParticleGroup.FIRE_SMOKE;
        }
        if (type == ParticleTypes.TOTEM_OF_UNDYING) {
            return ParticleGroup.TOTEM;
        }
        if (type == ParticleTypes.CRIT || type == ParticleTypes.ENCHANTED_HIT || type == ParticleTypes.SWEEP_ATTACK) {
            return ParticleGroup.CRIT;
        }
        if (type == ParticleTypes.ENTITY_EFFECT
            || type == ParticleTypes.EFFECT
            || type == ParticleTypes.INSTANT_EFFECT
            || type == ParticleTypes.WITCH) {
            return ParticleGroup.POTION;
        }
        return ParticleGroup.OTHER;
    }

    public static ParticleGroup classify(Particle particle) {
        if (particle == null) {
            return ParticleGroup.OTHER;
        }
        if (particle instanceof HugeExplosionParticle
            || particle instanceof HugeExplosionSeedParticle
            || particle instanceof ExplodeParticle
            || particle instanceof FireworkParticles.OverlayParticle
            || particle instanceof GustParticle
            || particle instanceof GustSeedParticle) {
            return ParticleGroup.EXPLOSION;
        }
        if (particle instanceof BaseAshSmokeParticle
            || particle instanceof CampfireSmokeParticle
            || particle instanceof FlameParticle
            || particle instanceof LavaParticle) {
            return ParticleGroup.FIRE_SMOKE;
        }
        if (particle instanceof TotemParticle) {
            return ParticleGroup.TOTEM;
        }
        if (particle instanceof CritParticle || particle instanceof AttackSweepParticle) {
            return ParticleGroup.CRIT;
        }
        if (particle instanceof SpellParticle) {
            return ParticleGroup.POTION;
        }
        return ParticleGroup.OTHER;
    }

    /**
     * Returns true when a particle group is configured to be 100% removed (no RNG involved).
     */
    public boolean isHardRemoved(ParticleGroup group) {
        return switch (group) {
            case EXPLOSION -> removeExplosions.isEnabled();
            case FIRE_SMOKE -> removeFireSmoke.isEnabled();
            case TOTEM -> removeTotemParticles.isEnabled() || totemDensity.getFloat() <= 0.001f;
            case POTION -> removePotionSwirls.isEnabled();
            case CRIT -> !critsEnabled.isEnabled() || critDensity.getFloat() <= 0.001f;
            case OTHER -> false;
        };
    }

    public boolean shouldSpawn(ParticleGroup group) {
        if (group == ParticleGroup.OTHER) {
            return true;
        }
        if (isHardRemoved(group)) {
            return false;
        }
        float density = switch (group) {
            case TOTEM -> totemDensity.getFloat();
            case CRIT -> critDensity.getFloat();
            default -> 1.0f;
        };
        if (density >= 0.999f) {
            return true;
        }
        return ThreadLocalRandom.current().nextFloat() <= density;
    }

    public float getScale(ParticleGroup group) {
        return switch (group) {
            case TOTEM -> totemScale.getFloat();
            case CRIT -> critScale.getFloat();
            case EXPLOSION, FIRE_SMOKE, POTION, OTHER -> 1.0f;
        };
    }

    public static ParticleCleanerModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        ParticleCleanerModule module = client.moduleManager().getByClass(ParticleCleanerModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
