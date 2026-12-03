package dev.cpuc.modules.visuals;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.modules.clarity.FogCleanerModule;
import dev.cpuc.modules.clarity.FullbrightModule;
import dev.cpuc.modules.clarity.HurtCamModule;
import dev.cpuc.modules.clarity.LowFireModule;
import dev.cpuc.modules.clarity.NoScreenOverlaysModule;
import dev.cpuc.modules.clarity.ParticleCleanerModule;
import dev.cpuc.modules.clarity.TimeWeatherModule;

/**
 * Registration helper for all 14 Milestone 1 Combat Visuals & Combat Clarity modules.
 */
public final class M1VisualsClarityModules {
    private M1VisualsClarityModules() {
    }

    public static void registerAll(ModuleManager manager, EventBus bus) {
        // Combat & Visuals (7 modules)
        CleanTotemOverlayModule cleanTotem = manager.register(new CleanTotemOverlayModule());
        manager.register(new LowShieldModule());
        CrystalSmoothingModule crystalSmoothing = manager.register(new CrystalSmoothingModule());
        manager.register(new CustomHitboxModule());
        manager.register(new CrystalVisualsModule());
        manager.register(new HitColorModule());
        manager.register(new BlockOutlineModule());

        // Combat Clarity (7 modules)
        manager.register(new LowFireModule());
        manager.register(new HurtCamModule());
        manager.register(new ParticleCleanerModule());
        manager.register(new NoScreenOverlaysModule());
        manager.register(new FullbrightModule());
        manager.register(new TimeWeatherModule());
        manager.register(new FogCleanerModule());

        if (bus != null) {
            cleanTotem.bindEvents(bus);
            crystalSmoothing.bindEvents(bus);
        }
    }
}
