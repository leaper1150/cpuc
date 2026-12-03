package dev.cpuc.modules.hud;

import dev.cpuc.modules.hud.CooldownHudModule.CooldownEntry;
import dev.cpuc.modules.hud.CooldownHudModule.CooldownItem;
import dev.cpuc.modules.hud.CooldownHudModule.CooldownSample;
import dev.cpuc.modules.hud.CooldownHudModule.CooldownSnapshot;
import dev.cpuc.modules.hud.CooldownHudModule.CooldownTracker;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CooldownTrackerTest {

    @Test
    void tracksVanillaCooldownsAndFormatsTimersCleanly() {
        AtomicLong clock = new AtomicLong(1_000L);
        CooldownTracker tracker = new CooldownTracker(clock::get);

        // Shield stunned for vanilla 5.0s
        CooldownEntry start = tracker.sample(CooldownItem.SHIELD, true, 1.0f);
        assertTrue(start.active());
        assertEquals(5.0f, start.remainingSeconds(), 0.05f);
        assertEquals("5.0s", start.formattedTimer());

        // 2.0s elapsed -> 60% remaining = 3.0s
        clock.addAndGet(2_000L);
        CooldownEntry mid = tracker.sample(CooldownItem.SHIELD, true, 0.60f);
        assertTrue(mid.active());
        assertEquals(3.0f, mid.remainingSeconds(), 0.05f);
        assertEquals("3.0s", mid.formattedTimer());

        // Cooldown ends
        clock.addAndGet(3_000L);
        CooldownEntry ready = tracker.sample(CooldownItem.SHIELD, false, 0.0f);
        assertFalse(ready.active());
        assertEquals("READY", ready.formattedTimer());
    }

    @Test
    void calibratesCustomServerPluginCooldownDurations() {
        AtomicLong clock = new AtomicLong(5_000L);
        CooldownTracker tracker = new CooldownTracker(clock::get);

        // Server applies a custom 16.0s Ender Pearl cooldown
        CooldownEntry initial = tracker.sample(CooldownItem.ENDER_PEARL, true, 1.0f);
        assertTrue(initial.active());
        assertEquals(1.0f, initial.estimatedTotalSeconds(), 0.05f); // Vanilla fallback on frame 1

        // After 4.0s, Minecraft reports 75% remaining -> inferred total = 4.0 / 0.25 = 16.0s
        clock.addAndGet(4_000L);
        CooldownEntry calibrated = tracker.sample(CooldownItem.ENDER_PEARL, true, 0.75f);
        assertEquals(16.0f, calibrated.estimatedTotalSeconds(), 0.05f);
        assertEquals(12.0f, calibrated.remainingSeconds(), 0.05f);
        assertEquals("12.0s", calibrated.formattedTimer());

        // Retriggering cooldown resets start timestamp cleanly
        clock.addAndGet(1_000L);
        CooldownEntry retriggered = tracker.sample(CooldownItem.ENDER_PEARL, true, 0.99f);
        assertTrue(retriggered.active());
        assertEquals(1.0f, retriggered.estimatedTotalSeconds(), 0.05f);
    }

    @Test
    void buildsSnapshotAcrossAllFourTrackedItems() {
        AtomicLong clock = new AtomicLong(20_000L);
        CooldownTracker tracker = new CooldownTracker(clock::get);

        CooldownSnapshot snap = tracker.snapshot(item -> switch (item) {
            case ENDER_PEARL -> new CooldownSample(true, 0.70f);
            case WIND_CHARGE -> new CooldownSample(true, 0.60f);
            case SHIELD, CHORUS_FRUIT -> CooldownSample.READY;
        });

        assertTrue(snap.hasAnyActive());
        assertEquals(4, snap.entries().size());
        assertEquals(2, snap.activeEntries().size());
        assertTrue(snap.entryFor(CooldownItem.ENDER_PEARL).active());
        assertTrue(snap.entryFor(CooldownItem.WIND_CHARGE).active());
        assertFalse(snap.entryFor(CooldownItem.SHIELD).active());
        assertFalse(snap.entryFor(CooldownItem.CHORUS_FRUIT).active());
    }
}
