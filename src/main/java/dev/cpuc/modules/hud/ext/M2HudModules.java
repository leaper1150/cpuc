package dev.cpuc.modules.hud.ext;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.ModuleManager;

import java.util.Objects;

/**
 * Single-line registration helper for all Milestone 2 Extended HUD Widgets,
 * including Fabric {@code HudElementRegistry} hooks for Scoreboard, Bossbar,
 * Saturation &amp; Exhaustion overlay, and the {@link KeybindManager#BIND_SCOREBOARD_TOGGLE} quick-toggle binding.
 */
public final class M2HudModules {
    private M2HudModules() {
    }

    public static void registerAll(ModuleManager manager, EventBus bus, KeybindManager keys) {
        Objects.requireNonNull(manager, "manager");
        Objects.requireNonNull(bus, "bus");
        Objects.requireNonNull(keys, "keys");

        AttackReachComboHudModule attackReachCombo = manager.register(new AttackReachComboHudModule());
        attackReachCombo.bind(bus);

        manager.register(new TelemetryPillsHudModule());
        manager.register(new CoordsCompassHudModule());

        ScoreboardBossbarModule scoreboardBossbar = manager.register(new ScoreboardBossbarModule());
        scoreboardBossbar.installHooks(keys);

        manager.register(new PackDisplayHudModule());
        manager.register(new InventoryPreviewHudModule());

        MiniMapRadarHudModule miniMapRadar = manager.register(new MiniMapRadarHudModule());
        miniMapRadar.bind(bus);

        SaturationHudModule saturationHud = manager.register(new SaturationHudModule());
        saturationHud.installHooks();
    }
}
