package dev.cpuc.modules.hud;

import dev.cpuc.modules.hud.CrystalSupplyHudModule.ItemCountEntry;
import dev.cpuc.modules.hud.CrystalSupplyHudModule.SupplyItem;
import dev.cpuc.modules.hud.CrystalSupplyHudModule.SupplySnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrystalSupplyCounterTest {

    @Test
    void sumsAllEightCrystalPvpSuppliesAcrossStacksAndOffhand() {
        List<ItemCountEntry> entries = List.of(
            // Offhand + inventory totems
            new ItemCountEntry(SupplyItem.TOTEM, 1),
            new ItemCountEntry(SupplyItem.TOTEM, 1),
            new ItemCountEntry(SupplyItem.TOTEM, 1),
            new ItemCountEntry(SupplyItem.TOTEM, 1),
            new ItemCountEntry(SupplyItem.TOTEM, 1),
            // Multiple crystal stacks
            new ItemCountEntry(SupplyItem.END_CRYSTAL, 64),
            new ItemCountEntry(SupplyItem.END_CRYSTAL, 32),
            // Obsidian stacks
            new ItemCountEntry(SupplyItem.OBSIDIAN, 64),
            new ItemCountEntry(SupplyItem.OBSIDIAN, 64),
            // Anchors & glowstone
            new ItemCountEntry(SupplyItem.RESPAWN_ANCHOR, 12),
            new ItemCountEntry(SupplyItem.GLOWSTONE, 48),
            // Gapples (regular + enchanted merged)
            new ItemCountEntry(SupplyItem.GOLDEN_APPLE, 18),
            new ItemCountEntry(SupplyItem.GOLDEN_APPLE, 6),
            // Pearls & XP
            new ItemCountEntry(SupplyItem.ENDER_PEARL, 16),
            new ItemCountEntry(SupplyItem.XP_BOTTLE, 64),
            new ItemCountEntry(SupplyItem.XP_BOTTLE, 32),
            // Invalid/zero entries ignored safely
            new ItemCountEntry(SupplyItem.TOTEM, 0),
            new ItemCountEntry(SupplyItem.END_CRYSTAL, -5)
        );

        SupplySnapshot snapshot = SupplySnapshot.fromEntries(entries);

        assertEquals(5, snapshot.totems());
        assertEquals(96, snapshot.crystals());
        assertEquals(128, snapshot.obsidian());
        assertEquals(12, snapshot.anchors());
        assertEquals(48, snapshot.glowstone());
        assertEquals(24, snapshot.goldenApples());
        assertEquals(16, snapshot.enderPearls());
        assertEquals(96, snapshot.xpBottles());

        assertEquals(5, snapshot.countOf(SupplyItem.TOTEM));
        assertEquals(96, snapshot.countOf(SupplyItem.END_CRYSTAL));
        assertFalse(snapshot.isWarning(4, 16));
        assertFalse(snapshot.isCritical(4, 16));
    }

    @Test
    void detectsLowTotemAndLowCrystalThresholdsAccurately() {
        // Exactly at default thresholds (4 totems, 16 crystals) -> NOT low
        SupplySnapshot atThreshold = new SupplySnapshot(4, 16, 64, 8, 16, 12, 8, 32);
        assertFalse(atThreshold.isLowTotems(4));
        assertFalse(atThreshold.isLowCrystals(16));
        assertFalse(atThreshold.isWarning(4, 16));

        // 3 totems (< 4) -> warning triggered
        SupplySnapshot lowTotems = new SupplySnapshot(3, 40, 64, 8, 16, 12, 8, 32);
        assertTrue(lowTotems.isLowTotems(4));
        assertFalse(lowTotems.isLowCrystals(16));
        assertTrue(lowTotems.isWarning(4, 16));
        assertFalse(lowTotems.isCritical(4, 16));

        // 15 crystals (< 16) -> warning triggered
        SupplySnapshot lowCrystals = new SupplySnapshot(8, 15, 64, 8, 16, 12, 8, 32);
        assertFalse(lowCrystals.isLowTotems(4));
        assertTrue(lowCrystals.isLowCrystals(16));
        assertTrue(lowCrystals.isWarning(4, 16));

        // 1 totem -> critical warning triggered
        SupplySnapshot criticalTotems = new SupplySnapshot(1, 32, 64, 8, 16, 12, 8, 32);
        assertTrue(criticalTotems.isWarning(4, 16));
        assertTrue(criticalTotems.isCritical(4, 16));
    }
}
