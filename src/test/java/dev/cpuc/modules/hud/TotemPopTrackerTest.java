package dev.cpuc.modules.hud;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.ModuleManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TotemPopTrackerTest {

    @Test
    void tracksIndependentPlayerPopsAndResetsOnDeath() {
        AtomicLong clock = new AtomicLong(1_000L);
        CombatStateTracker tracker = new CombatStateTracker(clock::get);

        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        assertEquals(0, tracker.getPops(alice));
        assertEquals(1, tracker.recordPop(alice, "Alice"));
        assertEquals(2, tracker.recordPop(alice, "Alice"));
        assertEquals(1, tracker.recordPop(bob, "Bob"));
        assertEquals(3, tracker.recordPop(alice, "Alice"));

        assertEquals(3, tracker.getPops(alice));
        assertEquals(1, tracker.getPops(bob));

        // Dying clears only Alice
        assertEquals(3, tracker.onPlayerDeath(alice));
        assertEquals(0, tracker.getPops(alice));
        assertEquals(1, tracker.getPops(bob));

        // Reset clears everything
        tracker.resetAll();
        assertEquals(0, tracker.getPops(bob));
        assertTrue(tracker.getAllPops().isEmpty());
    }

    @Test
    void consolidatesAndExpiresPopToasts() {
        AtomicLong clock = new AtomicLong(10_000L);
        CombatStateTracker tracker = new CombatStateTracker(clock::get);

        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();

        tracker.recordPop(p1, "Vortex");
        clock.addAndGet(400L);
        tracker.recordPop(p2, "CrystalPro");
        clock.addAndGet(400L);
        tracker.recordPop(p1, "Vortex");

        List<CombatStateTracker.PopToast> active = tracker.getActiveToasts(3_000L);
        assertEquals(2, active.size());
        assertEquals("Vortex popped 2 totems", active.get(0).formatMessage());
        assertEquals("CrystalPro popped 1 totem", active.get(1).formatMessage());

        // Advance past p2's 3s expiry, p1 still fresh
        clock.addAndGet(2_800L);
        List<CombatStateTracker.PopToast> afterPartialExpiry = tracker.getActiveToasts(3_000L);
        assertEquals(1, afterPartialExpiry.size());
        assertEquals(p1, afterPartialExpiry.get(0).playerUuid());

        // Advance past all toasts
        clock.addAndGet(500L);
        assertTrue(tracker.getActiveToasts(3_000L).isEmpty());
    }

    @Test
    void tracksTargetSmoothDecayAndRollingCpsWindow() {
        AtomicLong clock = new AtomicLong(50_000L);
        CombatStateTracker tracker = new CombatStateTracker(clock::get);

        UUID enemy = UUID.randomUUID();
        tracker.recordPlayerAttack(enemy, 42, "Opponent", 2.9);

        assertTrue(tracker.getActiveTarget().isPresent());
        assertEquals(1.0f, tracker.getTargetFadeFactor(), 1.0e-4f);

        // At 5.5s, halfway through the 1s fade tail
        clock.addAndGet(5_500L);
        assertTrue(tracker.getActiveTarget().isPresent());
        assertEquals(0.5f, tracker.getTargetFadeFactor(), 1.0e-3f);

        // At 6.1s, fully decayed
        clock.addAndGet(600L);
        assertFalse(tracker.getActiveTarget().isPresent());
        assertEquals(0.0f, tracker.getTargetFadeFactor(), 1.0e-4f);

        // Rolling 1-second CPS window
        for (int i = 0; i < 6; i++) {
            tracker.recordLeftClick();
            clock.addAndGet(100L);
        }
        tracker.recordRightClick();
        tracker.recordRightClick();

        assertEquals(6, tracker.getLeftCps());
        assertEquals(2, tracker.getRightCps());

        // Advance 700ms so earliest 3 left clicks expire (> 1000ms ago)
        clock.addAndGet(700L);
        assertEquals(3, tracker.getLeftCps());
        assertEquals(2, tracker.getRightCps());

        // Advance another 500ms so all clicks expire
        clock.addAndGet(500L);
        assertEquals(0, tracker.getLeftCps());
        assertEquals(0, tracker.getRightCps());
    }

    @Test
    void registersAllSevenMilestoneOneHudModules() {
        ModuleManager manager = new ModuleManager();
        EventBus bus = new EventBus();

        M1HudModules.registerAll(manager, bus);

        List<HudModule> huds = manager.getHudModules();
        assertEquals(7, huds.size());
        for (HudModule hud : huds) {
            assertTrue(hud.isEnabled(), "Expected M1 HUD module to default ON: " + hud.getId());
            assertFalse(hud.isServerSensitive(), "HUD modules must not be server-sensitive: " + hud.getId());
        }
    }
}
