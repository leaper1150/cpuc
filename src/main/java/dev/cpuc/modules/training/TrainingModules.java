package dev.cpuc.modules.training;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.ModuleManager;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Registers CPUC's focused 2-mode Crystal PvP Training Suite:
 * <ul>
 *   <li>{@link QuickAnchorModule} — Free-flow Respawn Anchor speed &amp; cleanliness tracker</li>
 *   <li>{@link QuickTotemModule} — Real Auto-Pop Re-Totem, Double-Handing &amp; Escalating trainer</li>
 *   <li>{@link PracticeArenaManager} — Walled indestructible CPvP Practice Arena + strafing Target Bot + hotbar-respecting Auto-Restock</li>
 *   <li>{@link TrainingStatsStore} &amp; {@link TrainingArenaCommand}</li>
 * </ul>
 */
public final class TrainingModules {
    private TrainingModules() {
    }

    public static void registerAll(ModuleManager manager, EventBus bus, KeybindManager keys, Path configDir) {
        Objects.requireNonNull(manager, "manager");
        Objects.requireNonNull(bus, "bus");
        Objects.requireNonNull(keys, "keys");

        TrainingStatsStore.init(configDir);
        PracticeArenaManager.init(configDir, bus);

        QuickAnchorModule quickAnchor = manager.register(new QuickAnchorModule());
        quickAnchor.bind(bus);

        QuickTotemModule quickTotem = manager.register(new QuickTotemModule());
        quickTotem.bind(bus);

        TrainingArenaCommand.register();
    }
}
