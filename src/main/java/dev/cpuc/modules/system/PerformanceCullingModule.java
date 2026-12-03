package dev.cpuc.modules.system;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Granular Block Entity &amp; smart ambient entity distance culling suite for maximum FPS
 * in dense Crystal PvP arenas and bases.
 *
 * <p>100% compatible with Sodium 0.9, Iris 1.11, and ImmediatelyFast 1.16 (uses clean
 * {@code @Inject} early-return checks, zero {@code @Overwrite}). Never culls Players,
 * End Crystals, projectiles, TNT, or boss entities.
 */
public final class PerformanceCullingModule extends Module {
    public static final String ID = "performance_culling";
    private static volatile PerformanceCullingModule instance;

    public final BoolSetting blockEntityCulling = boolSetting(
        "block_entity_culling", "Block Entity Culling",
        "Skip rendering distant block entities beyond their per-category distance slider.",
        true
    );
    public final NumberSetting chestShulkerDistance = numberSetting(
        "chest_shulker_distance", "Chests & Shulkers",
        "Max render distance for chests, trapped chests, ender chests, and shulker boxes.",
        64, 16, 128, 4, "m"
    );
    public final NumberSetting signDistance = numberSetting(
        "sign_distance", "Signs",
        "Max render distance for standing, wall, and hanging signs.",
        48, 16, 128, 4, "m"
    );
    public final NumberSetting itemFrameDistance = numberSetting(
        "item_frame_distance", "Item Frames",
        "Max render distance for regular and glow item frames.",
        48, 16, 128, 4, "m"
    );
    public final NumberSetting skullDistance = numberSetting(
        "skull_distance", "Skulls & Heads",
        "Max render distance for mob heads and player skulls.",
        48, 16, 128, 4, "m"
    );
    public final NumberSetting enchantBeaconDistance = numberSetting(
        "enchant_beacon_distance", "Enchanting & Beacons",
        "Max render distance for enchanting tables and beacons.",
        96, 16, 128, 4, "m"
    );

    public final BoolSetting smartEntityCulling = boolSetting(
        "smart_entity_culling", "Smart Entity Culling",
        "Skip rendering distant ambient mobs and dropped items (never culls players or End Crystals).",
        true
    );
    public final NumberSetting entityCullDistance = numberSetting(
        "entity_cull_distance", "Ambient / Item Distance",
        "Max render distance for non-player ambient mobs, dropped items, and XP orbs.",
        64, 16, 128, 4, "m"
    );
    public final BoolSetting cullAmbientMobs = boolSetting(
        "cull_ambient_mobs", "Cull Ambient Mobs",
        "Apply smart distance culling to non-boss mobs beyond the entity culling distance.",
        true
    );
    public final BoolSetting cullDroppedItems = boolSetting(
        "cull_dropped_items", "Cull Dropped Items & XP",
        "Apply smart distance culling to distant dropped items and experience orbs.",
        true
    );

    public PerformanceCullingModule() {
        super(
            ID,
            "Performance & Culling",
            "Granular block entity distance sliders and PvP-safe entity distance culling (never culls players or End Crystals).",
            Category.SYSTEM,
            true
        );
        instance = this;
    }

    public static PerformanceCullingModule getInstance() {
        return instance;
    }

    public boolean isEffectivelyActive() {
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        return isEffectivelyEnabled(safe);
    }

    /**
     * Evaluates whether a {@link BlockEntity} should be skipped based on its category slider.
     * Allocation-free primitive squared-distance check.
     */
    public boolean shouldCullBlockEntity(BlockEntity blockEntity, Vec3 cameraPos) {
        if (!blockEntityCulling.isEnabled() || blockEntity == null || cameraPos == null || !isEffectivelyActive()) {
            return false;
        }
        double maxDist = resolveBlockEntityLimit(blockEntity);
        if (maxDist <= 0.0) {
            return false;
        }
        BlockPos pos = blockEntity.getBlockPos();
        double dx = (pos.getX() + 0.5) - cameraPos.x;
        double dy = (pos.getY() + 0.5) - cameraPos.y;
        double dz = (pos.getZ() + 0.5) - cameraPos.z;
        return (dx * dx + dy * dy + dz * dz) > (maxDist * maxDist);
    }

    private double resolveBlockEntityLimit(BlockEntity be) {
        if (be instanceof ChestBlockEntity || be instanceof EnderChestBlockEntity || be instanceof ShulkerBoxBlockEntity) {
            return chestShulkerDistance.getDouble();
        }
        if (be instanceof SignBlockEntity) {
            return signDistance.getDouble();
        }
        if (be instanceof SkullBlockEntity) {
            return skullDistance.getDouble();
        }
        if (be instanceof EnchantingTableBlockEntity || be instanceof BeaconBlockEntity) {
            return enchantBeaconDistance.getDouble();
        }
        return -1.0;
    }

    /**
     * Evaluates whether an {@link Entity} should be skipped for rendering.
     * STRICT PVP SAFETY: NEVER culls {@link Player}, {@link EndCrystal}, {@link Projectile},
     * {@link PrimedTnt}, {@link AreaEffectCloud}, or boss entities.
     */
    public boolean shouldCullEntity(Entity entity, double camX, double camY, double camZ) {
        if (entity == null || !isEffectivelyActive()) {
            return false;
        }
        // PvP-critical entities are ALWAYS rendered regardless of distance
        if (entity instanceof Player
            || entity instanceof EndCrystal
            || entity instanceof Projectile
            || entity instanceof PrimedTnt
            || entity instanceof AreaEffectCloud
            || entity instanceof EnderDragon
            || entity instanceof WitherBoss) {
            return false;
        }

        double maxDist = -1.0;
        if (entity instanceof ItemFrame) {
            if (blockEntityCulling.isEnabled()) {
                maxDist = itemFrameDistance.getDouble();
            }
        } else if (smartEntityCulling.isEnabled()) {
            if ((entity instanceof ItemEntity || entity instanceof ExperienceOrb) && cullDroppedItems.isEnabled()) {
                maxDist = entityCullDistance.getDouble();
            } else if (entity instanceof Mob && cullAmbientMobs.isEnabled()) {
                maxDist = entityCullDistance.getDouble();
            }
        }

        if (maxDist <= 0.0) {
            return false;
        }

        double dx = entity.getX() - camX;
        double dy = entity.getY() - camY;
        double dz = entity.getZ() - camZ;
        return (dx * dx + dy * dy + dz * dz) > (maxDist * maxDist);
    }
}
