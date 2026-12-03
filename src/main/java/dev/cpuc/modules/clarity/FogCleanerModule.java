package dev.cpuc.modules.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;

/**
 * Softens or disables terrain, Nether, lava, water, and powder-snow fog via Minecraft 26.2's
 * FogRenderer / FogData pipeline with individual per-environment toggles and distance multiplier.
 */
public final class FogCleanerModule extends Module {
    private static final float CLEAR_FOG_DISTANCE = 1_000_000.0f;

    private final BoolSetting disableTerrainFog;
    private final BoolSetting disableNetherFog;
    private final BoolSetting disableLavaFog;
    private final BoolSetting disableWaterFog;
    private final BoolSetting disablePowderSnowFog;
    private final NumberSetting distanceMultiplier;

    public FogCleanerModule() {
        super(
            "fog_cleaner",
            "Fog Cleaner",
            "Softens or disables terrain, Nether, lava, water, and powder-snow fog with independent toggles.",
            Category.CLARITY,
            true
        );

        this.disableTerrainFog = boolSetting(
            "disable_terrain_fog",
            "Disable Terrain Fog",
            "Clear atmospheric and render-distance terrain fog in the Overworld and End.",
            true
        );
        this.disableNetherFog = boolSetting(
            "disable_nether_fog",
            "Disable Nether Fog",
            "Clear thick biome haze and near fog inside the Nether.",
            true
        );
        this.disableLavaFog = boolSetting(
            "disable_lava_fog",
            "Disable Lava Fog",
            "Clear blinding close-range fog when submerged in lava.",
            true
        );
        this.disableWaterFog = boolSetting(
            "disable_water_fog",
            "Disable Water Fog",
            "Clear underwater fog for improved ocean and river visibility.",
            false
        );
        this.disablePowderSnowFog = boolSetting(
            "disable_powder_snow_fog",
            "Disable Powder Snow Fog",
            "Clear whiteout fog when inside powder snow blocks.",
            true
        );
        this.distanceMultiplier = numberSetting(
            "distance_multiplier",
            "Fog Distance Multiplier",
            "Pushes fog farther away when a fog environment is not completely disabled.",
            2.5, 1.0, 8.0, 0.25, "x"
        );
    }

    public void applyToFogData(FogData fogData, Camera camera, ClientLevel level) {
        if (fogData == null || camera == null) {
            return;
        }
        FogType fogType = camera.getFluidInCamera();
        boolean isNether = level != null && Level.NETHER.equals(level.dimension());

        boolean disableCompletely = switch (fogType) {
            case LAVA -> disableLavaFog.isEnabled();
            case WATER -> disableWaterFog.isEnabled();
            case POWDER_SNOW -> disablePowderSnowFog.isEnabled();
            case ATMOSPHERIC, NONE -> isNether ? disableNetherFog.isEnabled() : disableTerrainFog.isEnabled();
        };

        if (disableCompletely) {
            fogData.environmentalStart = CLEAR_FOG_DISTANCE;
            fogData.environmentalEnd = CLEAR_FOG_DISTANCE;
            fogData.renderDistanceStart = CLEAR_FOG_DISTANCE;
            fogData.renderDistanceEnd = CLEAR_FOG_DISTANCE;
            return;
        }

        float mult = distanceMultiplier.getFloat();
        if (mult > 1.001f) {
            fogData.environmentalStart = Math.max(fogData.environmentalStart, 0.0f) * mult;
            fogData.environmentalEnd = Math.max(fogData.environmentalEnd, 1.0f) * mult;
            fogData.renderDistanceStart = Math.max(fogData.renderDistanceStart, 0.0f) * mult;
            fogData.renderDistanceEnd = Math.max(fogData.renderDistanceEnd, 1.0f) * mult;
        }
    }

    public static FogCleanerModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        FogCleanerModule module = client.moduleManager().getByClass(FogCleanerModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
