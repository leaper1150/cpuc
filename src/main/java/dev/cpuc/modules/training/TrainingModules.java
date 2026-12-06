package dev.cpuc.modules.training;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.ModuleManager;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Single-line registration helper for CPUC's 100% legit Crystal PvP Training Suite:
 * <ul>
 *   <li>{@link TrainingStatsStore} (atomic JSON PB &amp; match history store)</li>
 *   <li>{@link PracticeArenaManager} (1-Click CPvP Practice World, auto-restock kit &amp; auto-totem dummy)</li>
 *   <li>{@link CrystalAnchorTimerModule}</li>
 *   <li>{@link ReTotemTrainerModule}</li>
 *   <li>{@link HotkeyAnchorDrillModule}</li>
 *   <li>{@link SprintResetTimingModule}</li>
 *   <li>{@link AimAnalyticsMatchSummaryModule}</li>
 *   <li>{@link TrainingArenaCommand} ({@code /cpuc train}, singleplayer-only)</li>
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

        CrystalAnchorTimerModule crystalAnchorTimer = manager.register(new CrystalAnchorTimerModule());
        crystalAnchorTimer.bind(bus);

        ReTotemTrainerModule reTotemTrainer = manager.register(new ReTotemTrainerModule());
        reTotemTrainer.bind(bus);

        HotkeyAnchorDrillModule hotkeyAnchorDrill = manager.register(new HotkeyAnchorDrillModule());
        hotkeyAnchorDrill.bind(bus);

        SprintResetTimingModule sprintResetTiming = manager.register(new SprintResetTimingModule());
        sprintResetTiming.bind(bus);

        AimAnalyticsMatchSummaryModule aimAnalyticsSummary = manager.register(new AimAnalyticsMatchSummaryModule());
        aimAnalyticsSummary.bind(bus);

        TrainingArenaCommand.register();
    }
}
