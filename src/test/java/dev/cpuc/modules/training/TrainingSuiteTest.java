package dev.cpuc.modules.training;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ModuleManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deterministic pure-Java JUnit 5 verification suite for CPUC's focused 2-mode Training Suite:
 * Quick Anchoring, Quick Toteming (Offhand, Double-Handing, Escalating), TrainingStatsStore,
 * and PracticeArenaManager.
 */
final class TrainingSuiteTest {

    // -------------------------------------------------------------------------
    // 1. TrainingStatsStore Atomic Persistence & PBs
    // -------------------------------------------------------------------------

    @Test
    void statsStorePersistsAnchorReTotemDoubleHandAndStreakPbs(@TempDir Path tempDir) {
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);

        assertTrue(store.recordAnchorCombo(165L));
        assertFalse(store.recordAnchorCombo(190L));
        assertTrue(store.recordAnchorCombo(128L));

        assertTrue(store.recordReTotem(210L));
        assertTrue(store.recordReTotem(142L));

        assertTrue(store.recordDoubleHand(115L));
        assertTrue(store.recordDoubleHand(84L));

        assertTrue(store.recordTotemStreak(9));
        assertFalse(store.recordTotemStreak(4));

        assertTrue(Files.exists(tempDir.resolve(TrainingStatsStore.FILE_NAME)));

        TrainingStatsStore reloaded = TrainingStatsStore.createForTest(tempDir);
        assertEquals(128L, reloaded.getBestAnchorComboMs());
        assertEquals(142L, reloaded.getBestReTotemMs());
        assertEquals(84L, reloaded.getBestDoubleHandMs());
        assertEquals(9, reloaded.getBestTotemStreak());

        reloaded.clearPbs();
        assertEquals(TrainingStatsStore.UNSET_MS, reloaded.getBestAnchorComboMs());
        assertEquals(TrainingStatsStore.UNSET_MS, reloaded.getBestReTotemMs());
        assertEquals(TrainingStatsStore.UNSET_MS, reloaded.getBestDoubleHandMs());
        assertEquals(0, reloaded.getBestTotemStreak());
    }

    // -------------------------------------------------------------------------
    // 2. QuickAnchorModule Free-Flow Detection, Splits & Wasted Glowstone
    // -------------------------------------------------------------------------

    @Test
    void quickAnchorTracksFreeFlowSplitsAndNonBlockingWastedGlowstone(@TempDir Path tempDir) {
        AtomicLong nanos = new AtomicLong(1_000_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);
        QuickAnchorModule anchor = new QuickAnchorModule(store, nanos::get);
        anchor.setEnabled(true);

        long pos1 = 1001L;
        anchor.onAnchorPlaced(pos1, nanos.get());
        assertEquals(1, anchor.getLiveStage());

        // Duplicate within 20ms guard is ignored
        nanos.addAndGet(5_000_000L);
        anchor.onAnchorPlaced(pos1, nanos.get());

        // Charge 60ms after place
        nanos.addAndGet(55_000_000L);
        anchor.onAnchorCharged(pos1, 0, nanos.get());
        assertEquals(2, anchor.getLiveStage());

        // Detonate 72ms after charge => total 132ms (S+ < 140ms)
        nanos.addAndGet(72_000_000L);
        QuickAnchorModule.AnchorResult res = anchor.onAnchorDetonated(pos1, nanos.get());
        assertNotNull(res);
        assertTrue(res.fullSequence());
        assertEquals(132L, res.totalMs());
        assertEquals(60L, res.placeToChargeMs());
        assertEquals(72L, res.chargeToDetonateMs());
        assertEquals("S+", res.grade());
        assertTrue(res.isPb());
        assertEquals(132L, store.getBestAnchorComboMs());
        assertEquals(1, anchor.getCleanStreak());

        // Wasted glowstone on already-charged anchor warns without breaking the next anchor!
        long pos2 = 2002L;
        nanos.addAndGet(100_000_000L);
        anchor.onAnchorPlaced(pos2, nanos.get());
        nanos.addAndGet(50_000_000L);
        anchor.onAnchorCharged(pos2, 0, nanos.get());
        nanos.addAndGet(30_000_000L);
        anchor.onAnchorCharged(pos2, 1, nanos.get());
        assertEquals(QuickAnchorModule.MISTAKE_WASTED_GLOWSTONE, anchor.getLastMistake());
        assertEquals(0, anchor.getCleanStreak());
        assertEquals(1, store.getSessionWastedGlowstoneCount());

        // Detonating pos2 right after still records cleanly!
        nanos.addAndGet(110_000_000L);
        QuickAnchorModule.AnchorResult res2 = anchor.onAnchorDetonated(pos2, nanos.get());
        assertNotNull(res2);
        assertEquals(190L, res2.totalMs());
        assertEquals("S", res2.grade());
        assertEquals(1, anchor.getCleanStreak());
    }

    // -------------------------------------------------------------------------
    // 3. QuickTotemModule: Offhand Re-Totem, Double-Handing & Escalating Speed
    // -------------------------------------------------------------------------

    @Test
    void quickTotemTracksOffhandReTotemAndWaitsForPacketSync(@TempDir Path tempDir) {
        AtomicLong nanos = new AtomicLong(5_000_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);
        QuickTotemModule totem = new QuickTotemModule(store, nanos::get);
        totem.setEnabled(true);
        totem.setPracticeMode(QuickTotemModule.PracticeMode.OFFHAND_RETOTEM);

        assertEquals("S+", QuickTotemModule.gradeForMs(135L));
        assertEquals("S", QuickTotemModule.gradeForMs(195L));
        assertEquals("A", QuickTotemModule.gradeForMs(295L));
        assertEquals("B", QuickTotemModule.gradeForMs(360L));

        // Simulate pop where offhand slot packet hasn't cleared yet (offhandCurrentlyEmpty=false)
        totem.onLocalTotemPop(nanos.get(), false, false);
        nanos.addAndGet(10_000_000L);
        // Must NOT falsely complete at 10ms while stale totem is still in offhand!
        assertEquals(-1L, totem.pollLiveTotemState(true, false, nanos.get()));

        // Offhand clears at 25ms
        nanos.addAndGet(15_000_000L);
        assertEquals(-1L, totem.pollLiveTotemState(false, false, nanos.get()));

        // Player equips fresh totem in offhand at 148ms total
        nanos.addAndGet(123_000_000L);
        long ms = totem.pollLiveTotemState(true, false, nanos.get());
        assertEquals(148L, ms);
        assertEquals(148L, store.getBestReTotemMs());
        assertEquals(1, totem.getCurrentStreak());
    }

    @Test
    void quickTotemDoubleHandingTracksMainhandHotkeyAndOffhandRecovery(@TempDir Path tempDir) {
        AtomicLong nanos = new AtomicLong(9_000_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);
        QuickTotemModule totem = new QuickTotemModule(store, nanos::get);
        totem.setEnabled(true);
        totem.setPracticeMode(QuickTotemModule.PracticeMode.DOUBLE_HAND);

        // Pop occurs while holding sword (mainhand != totem) and offhand is consumed
        totem.onLocalTotemPop(nanos.get(), false, true);

        // Player hotkeys to hotbar Totem (mainhand) in 88ms!
        nanos.addAndGet(88_000_000L);
        assertEquals(-1L, totem.pollLiveTotemState(false, true, nanos.get()));
        assertEquals(88L, store.getBestDoubleHandMs());
        assertEquals(88L, totem.getLastPrimaryMs());

        // Player restores offhand Totem at 205ms total
        nanos.addAndGet(117_000_000L);
        long offhandMs = totem.pollLiveTotemState(true, false, nanos.get());
        assertEquals(205L, offhandMs);
        assertEquals(205L, store.getBestReTotemMs());
        assertEquals(88L, totem.getLastPrimaryMs());
        assertEquals(205L, totem.getLastSecondaryMs());
        assertEquals(1, totem.getCurrentStreak());

        // Escalating delay shrinks as streak climbs
        long earlyDelay = QuickTotemModule.escalatingDelayTicks(0);
        long lateDelay = QuickTotemModule.escalatingDelayTicks(15);
        assertTrue(earlyDelay > lateDelay, "Escalating delay should get faster at higher streaks");
    }

    @Test
    void quickTotemFlashDrillWorksForDoubleHandAndOffhand(@TempDir Path tempDir) {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        TrainingStatsStore store = TrainingStatsStore.createForTest(tempDir);
        QuickTotemModule totem = new QuickTotemModule(store, nanos::get);
        totem.setEnabled(true);
        totem.setPracticeMode(QuickTotemModule.PracticeMode.DOUBLE_HAND);

        totem.forceTriggerFlashForTest(nanos.get());
        nanos.addAndGet(112_000_000L);
        long ms = totem.completeFlashRep(nanos.get(), true);
        assertEquals(112L, ms);
        assertEquals(112L, store.getBestDoubleHandMs());
        assertEquals(QuickTotemModule.FlashState.ARMED, totem.getFlashState());
    }

    // -------------------------------------------------------------------------
    // 4. PracticeArenaManager Settings Persistence & Bot Modes
    // -------------------------------------------------------------------------

    @Test
    void practiceArenaPersistsBotModeAndSettings(@TempDir Path tempDir) {
        PracticeArenaManager mgr = PracticeArenaManager.createForTest(tempDir);
        assertEquals(PracticeArenaManager.BotMode.STRAFE, mgr.getBotMode());
        assertTrue(mgr.isAutoRestock());
        assertFalse(mgr.isAutoPopPressure());

        assertEquals(PracticeArenaManager.BotMode.STAND, mgr.cycleBotMode(null));
        assertEquals(PracticeArenaManager.BotMode.OFF, mgr.cycleBotMode(null));
        assertEquals(PracticeArenaManager.BotMode.STRAFE, mgr.cycleBotMode(null));

        mgr.setBotMode(PracticeArenaManager.BotMode.STAND, null);
        mgr.setAutoPopPressure(true);
        mgr.markPracticeWorld("custom_duel_world");

        PracticeArenaManager reloaded = PracticeArenaManager.createForTest(tempDir);
        assertEquals(PracticeArenaManager.BotMode.STAND, reloaded.getBotMode());
        assertTrue(reloaded.isAutoPopPressure());
        assertTrue(reloaded.isPracticeWorld("custom_duel_world"));
        assertTrue(reloaded.isPracticeWorld(PracticeArenaManager.DEFAULT_PRACTICE_WORLD_ID));
    }

    // -------------------------------------------------------------------------
    // 5. TrainingModules Registration: Exactly 2 Focused Modules
    // -------------------------------------------------------------------------

    @Test
    void trainingModulesRegistersOnlyQuickAnchorAndQuickTotem(@TempDir Path tempDir) {
        ModuleManager mm = new ModuleManager();
        EventBus bus = new EventBus();
        KeybindManager km = new KeybindManager(mm);

        TrainingModules.registerAll(mm, bus, km, tempDir);

        assertEquals(2, mm.getByCategory(Category.TRAINING).size());
        assertTrue(mm.getByClass(QuickAnchorModule.class).isPresent());
        assertTrue(mm.getByClass(QuickTotemModule.class).isPresent());
    }

    // -------------------------------------------------------------------------
    // 6. Rapid Double-Handing Speed Scaling & Vanilla Key Friendly Names
    // -------------------------------------------------------------------------

    @Test
    void doubleHandingPopCadenceIsFasterAndScalesWithSpeed() {
        long sumNormal = 0L;
        long sumDoubleHand = 0L;
        long sumFastDoubleHand = 0L;
        for (int i = 0; i < 40; i++) {
            sumNormal += PracticeArenaManager.computePopDelayTicks(QuickTotemModule.PracticeMode.OFFHAND_RETOTEM, 0, 1.0);
            sumDoubleHand += PracticeArenaManager.computePopDelayTicks(QuickTotemModule.PracticeMode.DOUBLE_HAND, 0, 1.0);
            sumFastDoubleHand += PracticeArenaManager.computePopDelayTicks(QuickTotemModule.PracticeMode.DOUBLE_HAND, 0, 2.0);
        }
        assertTrue(sumDoubleHand < sumNormal, "Double-Handing cadence should be faster than regular Offhand Re-Totem");
        assertTrue(sumFastDoubleHand < sumDoubleHand, "2.0x Pop Speed should accelerate Double-Handing further");

        assertEquals("Hotbar Slot 9", KeybindManager.friendlyVanillaName("key.hotbar.9"));
        assertEquals("Swap Offhand", KeybindManager.friendlyVanillaName("key.swapOffhand"));
    }
}
