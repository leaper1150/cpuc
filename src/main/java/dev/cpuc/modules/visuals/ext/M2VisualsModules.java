package dev.cpuc.modules.visuals.ext;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.ModuleManager;

/**
 * Registration helper for all 5 Milestone 2 Nametags, TierTagger &amp; World Visuals modules.
 */
public final class M2VisualsModules {
    private M2VisualsModules() {
    }

    public static void registerAll(ModuleManager manager, EventBus bus) {
        manager.register(new TierTaggerModule());
        manager.register(new EnhancedNametagsModule());
        manager.register(new LegacyVisualsModule());
        manager.register(new ItemPhysicsModule());
        manager.register(new ProjectileOpacityModule());
    }
}
