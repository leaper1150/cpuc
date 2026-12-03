package dev.cpuc.modules.hud;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.ModuleManager;

import java.util.Objects;

/**
 * Single-line registration helper for all 7 Milestone 1 CPvP HUD &amp; Combat Counter modules.
 */
public final class M1HudModules {
    private M1HudModules() {
    }

    /**
     * Registers all Milestone 1 CPvP HUD modules with {@code manager} and binds
     * event listeners onto {@code bus}.
     */
    public static void registerAll(ModuleManager manager, EventBus bus) {
        Objects.requireNonNull(manager, "manager");
        Objects.requireNonNull(bus, "bus");

        TotemPopCounterModule totemPop = manager.register(new TotemPopCounterModule());
        totemPop.bind(bus);

        manager.register(new CrystalSupplyHudModule());
        manager.register(new ArmorDurabilityHudModule());
        manager.register(new TargetHudModule());
        manager.register(new PotionEffectsHudModule());
        manager.register(new CooldownHudModule());
        manager.register(new KeystrokesCpsHudModule());
    }
}
