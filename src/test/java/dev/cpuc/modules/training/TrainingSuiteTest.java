package dev.cpuc.modules.training;

import static org.junit.jupiter.api.Assertions.*;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ModuleManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TrainingSuiteTest {

    // -------------------------------------------------------------------------
    // 1. TrainingStatsStore Tests
    // -------------------------------------------------------------------------

    @Test
    void statsStoreTracksPbsRolling20MatchesAndPersistsJson(@TempDir Path tempDir) {
        AtomicLong clockMs = new AtomicLong(1_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir, clockMs::get);

        // Unset ms PBs start at -1
        assertEquals(-1L, store.getBestCrystalComboMs());
        assertEquals(-1L, store.getBestAnchorComboMs());
        assertEquals(-1L, store.getBestReTotemMs());
        assertEquals(-1L, store.getBestHotkeyCycleMs());
        assertEquals(0, store.getBestHotkeyStreak());

        // Record PBs (lower ms is better; slower time must NOT overwrite PB)
        assertTrue(store.recordCrystalCombo(82L));
        assertFalse(store.recordCrystalCombo(95L));
        assertTrue(store.recordCrystalCombo(54L));
        assertEquals(54L, store.getBestCrystalComboMs());

        assertTrue(store.recordAnchorCombo(110L));
        assertTrue(store.recordAnchorCombo(78L));
        assertFalse(store.recordAnchorCombo(80L));
        assertEquals(78L, store.getBestAnchorComboMs());

        assertTrue(store.recordReTotem(165L));
        assertTrue(store.recordReTotem(138L));
        assertEquals(138L, store.getBestReTotemMs());

        assertTrue(store.recordHotkeyCycle(210L, 4));
        assertTrue(store.recordHotkeyCycle(190L, 9));
        assertFalse(store.recordHotkeyCycle(240L, 5));
        assertEquals(190L, store.getBestHotkeyCycleMs());
        assertEquals(9, store.getBestHotkeyStreak());

        assertTrue(store.recordHitTimingPct(94.5));
        assertFalse(store.recordHitTimingPct(91.0));
        assertEquals(94.5, store.getBestHitTimingPct(), 0.01);

        // Push 25 matches -> must cap strictly at 20 newest-first
        for (int i = 1; i <= 25; i++) {
            clockMs.addAndGet(30_000L);
            store.recordSwing(true, true, 2.80);
            store.recordSwing(true, false, 2.90);
            store.recordSwing(false, false, 0.0);
            store.recordCombo(i);
            store.recordTotemPop();
            store.recordCrystalCombo(70L + i);
            store.finalizeMatch();
        }

        List<TrainingStatsStore.MatchSummaryRecord> matches = store.getRecentMatches();
        assertEquals(20, matches.size());
        // Newest match (i=25) is first
        assertEquals(25, matches.get(0).maxCombo());
        assertEquals(2, matches.get(0).totalHits());
        assertEquals(1, matches.get(0).critCount());
        assertEquals(1, matches.get(0).totemsPopped());
        assertEquals(2.85, matches.get(0).avgReach(), 0.01);
        assertEquals(66.7, matches.get(0).hitAccuracyPct(), 0.1);
        // Oldest retained match is i=6
        assertEquals(6, matches.get(19).maxCombo());
        assertEquals(25, store.getBestMaxCombo());
        assertEquals(66.7, store.getBestAimAccuracyPct(), 0.1);

        // Verify JSON file exists and reloads identically in a fresh instance
        Path jsonFile = tempDir.resolve(TrainingStatsStore.FILE_NAME);
        assertTrue(Files.exists(jsonFile));

        TrainingStatsStore reloaded = TrainingStatsStore.createForTest(tempDir, clockMs::get);
        assertEquals(54L, reloaded.getBestCrystalComboMs());
        assertEquals(78L, reloaded.getBestAnchorComboMs());
        assertEquals(138L, reloaded.getBestReTotemMs());
        assertEquals(190L, reloaded.getBestHotkeyCycleMs());
        assertEquals(9, reloaded.getBestHotkeyStreak());
        assertEquals(94.5, reloaded.getBestHitTimingPct(), 0.01);
        assertEquals(25, reloaded.getBestMaxCombo());
        assertEquals(20, reloaded.getRecentMatches().size());
        assertEquals(25, reloaded.getRecentMatches().get(0).maxCombo());

        // Clear PBs persists reset PBs while retaining match history
        reloaded.clearPbs();
        TrainingStatsStore afterClear = TrainingStatsStore.createForTest(tempDir, clockMs::get);
        assertEquals(-1L, afterClear.getBestCrystalComboMs());
        assertEquals(0, afterClear.getBestHotkeyStreak());
        assertEquals(20, afterClear.getRecentMatches().size());
    }

    // -------------------------------------------------------------------------
    // 2. CrystalAnchorTimerModule State Machine Tests
    // -------------------------------------------------------------------------

    @Test
    void crystalAnchorTimerMeasuresObsidianCrystalAndAnchorCombos(@TempDir Path tempDir) {
        AtomicLong nanos = new AtomicLong(10_000_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);
        CrystalAnchorTimerModule timer = new CrystalAnchorTimerModule(store, nanos::get);

        assertEquals(Category.TRAINING, timer.getCategory());
        assertTrue(timer.isEnabled());

        // 1. Full Obsidian -> Crystal -> Detonate combo (24ms + 44ms = 68ms)
        long blockKey = 42_001L;
        timer.onObsidianPlaced(blockKey, nanos.get());
        nanos.addAndGet(24_000_000L);
        timer.onCrystalPlaced(blockKey, nanos.get());
        nanos.addAndGet(44_000_000L);
        long crystalComboMs = timer.onCrystalAttacked(nanos.get());

        assertEquals(68L, crystalComboMs);
        assertEquals(44L, timer.getLastPlaceToBreakMs());
        assertEquals(CrystalAnchorTimerModule.ComboType.CRYSTAL, timer.getLastComboType());
        assertTrue(timer.wasLastComboPb());
        assertEquals(68L, store.getBestCrystalComboMs());

        // 2. Standalone Crystal Place -> Detonate (faster: 52ms -> beats PB!)
        nanos.addAndGet(500_000_000L);
        timer.onCrystalPlaced(blockKey, nanos.get());
        nanos.addAndGet(52_000_000L);
        long standaloneMs = timer.onCrystalAttacked(nanos.get());
        assertEquals(52L, standaloneMs);
        assertTrue(timer.wasLastComboPb());
        assertEquals(52L, store.getBestCrystalComboMs());

        // Duplicate attack without new crystal must return -1
        assertEquals(-1L, timer.onCrystalAttacked(nanos.get() + 10_000_000L));

        // 3. Full Anchor -> Glowstone Charge -> Detonate combo (32ms + 60ms = 92ms)
        long anchorKey = 99_123L;
        nanos.addAndGet(1_000_000_000L);
        timer.onAnchorPlaced(anchorKey, nanos.get());
        nanos.addAndGet(32_000_000L);
        timer.onAnchorCharged(anchorKey, nanos.get());
        nanos.addAndGet(60_000_000L);
        long anchorComboMs = timer.onAnchorDetonated(anchorKey, nanos.get());

        assertEquals(92L, anchorComboMs);
        assertEquals(CrystalAnchorTimerModule.ComboType.ANCHOR, timer.getLastComboType());
        assertTrue(timer.wasLastComboPb());
        assertEquals(92L, store.getBestAnchorComboMs());
    }

    // -------------------------------------------------------------------------
    // 3. HotkeyAnchorDrillModule Step Progression & Mistake Detection Tests
    // -------------------------------------------------------------------------

    @Test
    void hotkeyAnchorDrillProgressesStepsDetectsDoubleGlowstoneMistakeAndTracksStreak(@TempDir Path tempDir) {
        AtomicLong nanos = new AtomicLong(50_000_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);
        HotkeyAnchorDrillModule drill = new HotkeyAnchorDrillModule(store, nanos::get);

        assertEquals(Category.TRAINING, drill.getCategory());
        assertFalse(drill.isEnabled());
        assertFalse(drill.isDrillRunning());

        // Configure deterministic slots: sword=0, pearl=1, gapple=2, anchor=3, glowstone=4, obby=5, crystal=6, totem=8, safe=0
        drill.setHotbarSlotsForTest(0, 1, 2, 3, 4, 5, 6, 8, 0);
        drill.setVerifyMode(HotkeyAnchorDrillModule.VerifyMode.FULL_ACTION);
        drill.startDrill(HotkeyAnchorDrillModule.DrillMode.ANCHOR_SPAM);

        assertTrue(drill.isEnabled());
        assertTrue(drill.isDrillRunning());
        assertEquals(3, drill.getActiveSteps().size());
        assertEquals(0, drill.getCurrentStepIndex());

        // Cycle 1: Anchor place -> Glowstone charge (existingCharge=0) -> Safe slot detonate (150ms total)
        drill.onSlotSelected(3, nanos.get());
        drill.onAnchorPlacedAction(nanos.get());
        assertEquals(1, drill.getCurrentStepIndex());

        nanos.addAndGet(70_000_000L);
        drill.onSlotSelected(4, nanos.get());
        drill.onAnchorChargedAction(0, nanos.get());
        assertEquals(2, drill.getCurrentStepIndex());

        nanos.addAndGet(80_000_000L);
        drill.onSlotSelected(0, nanos.get());
        drill.onAnchorDetonatedAction(false, nanos.get());

        assertEquals(0, drill.getCurrentStepIndex());
        assertEquals(1, drill.getCurrentStreak());
        assertEquals(150L, drill.getLastCycleMs());
        assertEquals(150L, store.getBestHotkeyCycleMs());
        assertEquals(1, store.getBestHotkeyStreak());

        // Cycle 2: Faster 120ms cycle increments streak to 2 and beats PB
        nanos.addAndGet(500_000_000L);
        drill.onAnchorPlacedAction(nanos.get());
        nanos.addAndGet(55_000_000L);
        drill.onAnchorChargedAction(0, nanos.get());
        nanos.addAndGet(65_000_000L);
        drill.onAnchorDetonatedAction(false, nanos.get());

        assertEquals(2, drill.getCurrentStreak());
        assertEquals(120L, drill.getLastCycleMs());
        assertEquals(120L, store.getBestHotkeyCycleMs());
        assertEquals(2, store.getBestHotkeyStreak());

        // Mistake Test: Double-clicking Glowstone on already-charged anchor (charge=1) -> flags mistake & resets streak!
        nanos.addAndGet(300_000_000L);
        drill.onAnchorPlacedAction(nanos.get());
        nanos.addAndGet(50_000_000L);
        drill.onAnchorChargedAction(0, nanos.get());
        assertEquals(2, drill.getCurrentStepIndex());

        nanos.addAndGet(40_000_000L);
        drill.onAnchorChargedAction(1, nanos.get());
        assertEquals(HotkeyAnchorDrillModule.MISTAKE_WASTED_GLOWSTONE, drill.getLastMistakeMessage());
        assertEquals(0, drill.getCurrentStreak());

        // Dry-fire (KEY_ONLY) mode test on RE_TOTEM_FLOW: Totem (8) -> Offhand -> Sword (0)
        drill.setVerifyMode(HotkeyAnchorDrillModule.VerifyMode.KEY_ONLY);
        drill.startDrill(HotkeyAnchorDrillModule.DrillMode.RE_TOTEM_FLOW);
        nanos.addAndGet(100_000_000L);
        drill.onSlotSelected(8, nanos.get());
        assertEquals(1, drill.getCurrentStepIndex());
        nanos.addAndGet(45_000_000L);
        drill.onOffhandSwapPressed(nanos.get());
        assertEquals(2, drill.getCurrentStepIndex());
        nanos.addAndGet(55_000_000L);
        drill.onSlotSelected(0, nanos.get());
        assertEquals(0, drill.getCurrentStepIndex());
        assertEquals(1, drill.getCurrentStreak());
        assertEquals(100L, drill.getLastCycleMs());

        drill.stopDrill();
        assertFalse(drill.isDrillRunning());
    }

    // -------------------------------------------------------------------------
    // 4. SprintResetTimingModule Classification & Efficiency Tests
    // -------------------------------------------------------------------------

    @Test
    void sprintResetTimingClassifiesPerfectEarlyLateAndNoResetAndTracksEfficiency(@TempDir Path tempDir) {
        AtomicLong clockMs = new AtomicLong(5_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir, clockMs::get);
        SprintResetTimingModule sprint = new SprintResetTimingModule(store, clockMs::get);

        assertEquals(Category.TRAINING, sprint.getCategory());
        assertTrue(sprint.isEnabled());

        // 1. PERFECT W-TAP: hit at t=5000ms, W released 45ms later (within +140ms)
        sprint.recordMovementState(true, false, true, 4_900L);
        SprintResetTimingModule.HitTimingSample hit1 = sprint.recordHit(0.99f, 5_000L);
        assertEquals(SprintResetTimingModule.ResetRating.NO_RESET, hit1.rating());
        sprint.recordMovementState(false, false, false, 5_045L);
        assertEquals(SprintResetTimingModule.ResetRating.PERFECT_WTAP, sprint.getLastRating());
        assertEquals(99, sprint.getLastCooldownPct());

        // 2. EARLY: W released 210ms before hit (outside 140ms, inside 320ms)
        clockMs.set(6_000L);
        sprint.recordMovementState(true, false, true, 5_700L);
        sprint.recordMovementState(false, false, false, 5_790L);
        SprintResetTimingModule.HitTimingSample hit2 = sprint.recordHit(0.84f, 6_000L);
        assertEquals(SprintResetTimingModule.ResetRating.EARLY, hit2.rating());
        assertEquals(84, hit2.cooldownPct());

        // 3. LATE: hit at t=7000ms, W released 200ms after hit (141..320ms)
        clockMs.set(7_000L);
        sprint.recordMovementState(true, false, true, 6_800L);
        sprint.recordHit(1.00f, 7_000L);
        sprint.recordMovementState(false, false, false, 7_200L);
        assertEquals(SprintResetTimingModule.ResetRating.LATE, sprint.getLastRating());

        // 4. PERFECT S-TAP: S pressed 60ms after hit
        clockMs.set(8_000L);
        sprint.recordMovementState(true, false, true, 7_900L);
        sprint.recordHit(1.00f, 8_000L);
        sprint.recordMovementState(true, true, false, 8_060L);
        assertEquals(SprintResetTimingModule.ResetRating.PERFECT_STAP, sprint.getLastRating());

        // Rolling efficiency average of (99, 84, 100, 100) = 95.75 -> 95.8%
        assertEquals(95.8, sprint.getRollingCooldownEfficiencyPct(), 0.1);
        assertEquals(95.8, store.getBestHitTimingPct(), 0.1);
    }

    // -------------------------------------------------------------------------
    // 5. Re-Totem Trainer & Aim Analytics + Registration Smoke Tests
    // -------------------------------------------------------------------------

    @Test
    void reTotemTrainerGradesAndLiveStopwatchWork(@TempDir Path tempDir) {
        AtomicLong nanos = new AtomicLong(1_000_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);
        ReTotemTrainerModule trainer = new ReTotemTrainerModule(store, nanos::get);

        assertEquals("S+", ReTotemTrainerModule.gradeForMs(142L));
        assertEquals("S", ReTotemTrainerModule.gradeForMs(180L));
        assertEquals("A", ReTotemTrainerModule.gradeForMs(280L));
        assertEquals("B", ReTotemTrainerModule.gradeForMs(350L));

        // Live pop -> offhand restored 136ms later
        trainer.onLocalTotemPop(nanos.get());
        nanos.addAndGet(50_000_000L);
        assertEquals(-1L, trainer.pollLiveOffhand(false, nanos.get()));
        nanos.addAndGet(86_000_000L);
        long ms = trainer.pollLiveOffhand(true, nanos.get());
        assertEquals(136L, ms);
        assertEquals(136L, store.getBestReTotemMs());

        // Simulated flash drill rep completion
        trainer.forceTriggerDrillForTest(nanos.get());
        assertTrue(trainer.isDrillActive());
        nanos.addAndGet(118_000_000L);
        long drillMs = trainer.completeDrillRep(nanos.get());
        assertEquals(118L, drillMs);
        assertEquals(118L, store.getBestReTotemMs());
        assertEquals(1, trainer.getDrillRepCount());
        trainer.stopFlashDrill();
        assertFalse(trainer.isDrillActive());
    }

    @Test
    void aimAnalyticsMatchesServerEndAndCorrelatesSwings(@TempDir Path tempDir) {
        AtomicLong clockMs = new AtomicLong(20_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir, clockMs::get);
        AimAnalyticsMatchSummaryModule aim = new AimAnalyticsMatchSummaryModule(store, clockMs::get);

        assertFalse(aim.showLiveAimPillSetting().isEnabled());
        assertTrue(aim.showPostMatchCardSetting().isEnabled());

        assertTrue(AimAnalyticsMatchSummaryModule.matchesMatchEnd("§aVictory! You won the match!"));
        assertTrue(AimAnalyticsMatchSummaryModule.matchesMatchEnd("Winner: CrystalPro"));
        assertFalse(AimAnalyticsMatchSummaryModule.matchesMatchEnd("<Player1> winner: gg"));

        // Swing + hit within correlation window counts as 1 hit (not hit + miss)
        aim.onAttackLanded(10, true, 2.85, 20_000L);
        aim.onLocalMainHandSwing(20_015L);
        // Missed swing flushed after window
        aim.onLocalMainHandSwing(20_500L);
        aim.flushExpiredPendingSwing(20_700L);

        assertEquals(50.0, aim.getLiveHitAccuracyPct(), 0.1);
        TrainingStatsStore.MatchSummaryRecord summary = aim.triggerMatchSummary();
        assertEquals(1, summary.totalHits());
        assertEquals(1, summary.critCount());
        assertEquals(50.0, summary.hitAccuracyPct(), 0.1);
        assertEquals(1, store.getRecentMatches().size());
    }

    @Test
    void trainingModulesRegistersAllFiveWidgetsUnderTrainingCategory(@TempDir Path tempDir) {
        ModuleManager mm = new ModuleManager();
        EventBus bus = new EventBus();
        KeybindManager km = new KeybindManager(mm);

        TrainingModules.registerAll(mm, bus, km, tempDir);

        assertEquals(5, mm.getByCategory(Category.TRAINING).size());
        assertEquals(5, mm.getHudModules().size());
        assertTrue(mm.getByClass(CrystalAnchorTimerModule.class).isPresent());
        assertTrue(mm.getByClass(ReTotemTrainerModule.class).isPresent());
        assertTrue(mm.getByClass(HotkeyAnchorDrillModule.class).isPresent());
        assertTrue(mm.getByClass(SprintResetTimingModule.class).isPresent());
        assertTrue(mm.getByClass(AimAnalyticsMatchSummaryModule.class).isPresent());
    }
}
