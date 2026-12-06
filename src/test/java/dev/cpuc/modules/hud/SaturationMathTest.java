package dev.cpuc.modules.hud;

import dev.cpuc.modules.hud.ext.SaturationHudModule;
import dev.cpuc.modules.hud.ext.SaturationHudModule.DrumstickState;
import dev.cpuc.modules.hud.ext.SaturationHudModule.FoodPreview;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaturationMathTest {

    @Test
    void goldenAppleRestoresFourHungerAndNinePointSixSaturation() {
        // MC 26.2 Foods.GOLDEN_APPLE: nutrition = 4, saturationModifier = 1.2f -> saturation = 9.6f
        assertEquals(9.6f, SaturationHudModule.saturationByModifier(4, 1.2f), 1.0e-4f);

        FoodPreview preview = FoodPreview.computePreview(16, 4.0f, 4, 9.6f);
        assertEquals(16, preview.currentFood());
        assertEquals(4.0f, preview.currentSat(), 1.0e-4f);
        assertEquals(4, preview.restoredFood());
        assertEquals(9.6f, preview.restoredSat(), 1.0e-4f);
        assertEquals(20, preview.projectedFood());
        assertEquals(13.6f, preview.projectedSat(), 1.0e-4f);
        assertTrue(preview.hasGain());

        // Convenience modifier overload produces identical values
        FoodPreview fromMod = FoodPreview.computePreviewFromModifier(16, 4.0f, 4, 1.2f);
        assertEquals(preview, fromMod);
    }

    @Test
    void clampsProjectedSaturationToProjectedFoodLevel() {
        // Low hunger + high saturation food: projectedFood = 10 + 4 = 14, so projectedSat MUST clamp to 14.0f
        FoodPreview clamped = FoodPreview.computePreview(10, 6.0f, 4, 9.6f);
        assertEquals(14, clamped.projectedFood());
        assertEquals(14.0f, clamped.projectedSat(), 1.0e-4f);
        assertEquals(4, clamped.restoredFood());
        assertEquals(8.0f, clamped.restoredSat(), 1.0e-4f);
        assertTrue(clamped.projectedSat() <= clamped.projectedFood());

        // Golden Carrot at low hunger (food = 6, sat = 2.0, nutrition = 6, saturation = 14.4)
        FoodPreview carrot = FoodPreview.computePreview(6, 2.0f, 6, 14.4f);
        assertEquals(12, carrot.projectedFood());
        assertEquals(12.0f, carrot.projectedSat(), 1.0e-4f);
        assertEquals(6, carrot.restoredFood());
        assertEquals(10.0f, carrot.restoredSat(), 1.0e-4f);
        assertTrue(carrot.projectedSat() <= carrot.projectedFood());
    }

    @Test
    void handlesFullHungerAndMaxSaturationBehavior() {
        // Full hunger (20), partial saturation (15.0) eating Golden Apple (alwaysEdible) -> +0 food, +5.0 sat -> 20.0
        FoodPreview gappleAtFullFood = FoodPreview.computePreview(20, 15.0f, 4, 9.6f);
        assertEquals(0, gappleAtFullFood.restoredFood());
        assertEquals(5.0f, gappleAtFullFood.restoredSat(), 1.0e-4f);
        assertEquals(20, gappleAtFullFood.projectedFood());
        assertEquals(20.0f, gappleAtFullFood.projectedSat(), 1.0e-4f);
        assertTrue(gappleAtFullFood.hasGain());

        // Already completely topped off (20 food, 20.0 saturation) -> zero gain
        FoodPreview alreadyMaxed = FoodPreview.computePreview(20, 20.0f, 4, 9.6f);
        assertEquals(0, alreadyMaxed.restoredFood());
        assertEquals(0.0f, alreadyMaxed.restoredSat(), 1.0e-4f);
        assertEquals(20, alreadyMaxed.projectedFood());
        assertEquals(20.0f, alreadyMaxed.projectedSat(), 1.0e-4f);
        assertFalse(alreadyMaxed.hasGain());

        // Defensive clamping on out-of-range inputs
        FoodPreview sanitized = FoodPreview.computePreview(25, 30.0f, -5, Float.NaN);
        assertEquals(20, sanitized.currentFood());
        assertEquals(20.0f, sanitized.currentSat(), 1.0e-4f);
        assertEquals(20, sanitized.projectedFood());
        assertEquals(20.0f, sanitized.projectedSat(), 1.0e-4f);
        assertFalse(sanitized.hasGain());
    }

    @Test
    void resolvesHalfAndFullDrumstickIconStatesAcrossAllTenSlots() {
        // 0.0 -> all 10 drumsticks empty
        for (int i = 0; i < SaturationHudModule.DRUMSTICK_COUNT; i++) {
            assertEquals(DrumstickState.EMPTY, SaturationHudModule.drumstickState(0.0f, i));
        }

        // Default spawn saturation 5.0 -> slots 0, 1 FULL; slot 2 HALF; slots 3..9 EMPTY
        assertEquals(DrumstickState.FULL, SaturationHudModule.drumstickState(5.0f, 0));
        assertEquals(DrumstickState.FULL, SaturationHudModule.drumstickState(5.0f, 1));
        assertEquals(DrumstickState.HALF, SaturationHudModule.drumstickState(5.0f, 2));
        for (int i = 3; i < SaturationHudModule.DRUMSTICK_COUNT; i++) {
            assertEquals(DrumstickState.EMPTY, SaturationHudModule.drumstickState(5.0f, i));
        }

        // Golden Apple saturation 9.6 -> slots 0..3 FULL (8.0), slot 4 HALF (1.6 / 2.0 = 0.8), slots 5..9 EMPTY
        for (int i = 0; i < 4; i++) {
            assertEquals(DrumstickState.FULL, SaturationHudModule.drumstickState(9.6f, i));
            assertEquals(1.0f, SaturationHudModule.drumstickFraction(9.6f, i), 1.0e-4f);
        }
        assertEquals(DrumstickState.HALF, SaturationHudModule.drumstickState(9.6f, 4));
        assertEquals(0.8f, SaturationHudModule.drumstickFraction(9.6f, 4), 1.0e-4f);
        for (int i = 5; i < SaturationHudModule.DRUMSTICK_COUNT; i++) {
            assertEquals(DrumstickState.EMPTY, SaturationHudModule.drumstickState(9.6f, i));
            assertEquals(0.0f, SaturationHudModule.drumstickFraction(9.6f, i), 1.0e-4f);
        }

        // Full 20.0 -> all 10 drumsticks FULL
        for (int i = 0; i < SaturationHudModule.DRUMSTICK_COUNT; i++) {
            assertEquals(DrumstickState.FULL, SaturationHudModule.drumstickState(20.0f, i));
        }

        // Out-of-bounds indices return EMPTY
        assertEquals(DrumstickState.EMPTY, SaturationHudModule.drumstickState(20.0f, -1));
        assertEquals(DrumstickState.EMPTY, SaturationHudModule.drumstickState(20.0f, 10));
    }

    @Test
    void computesExactRightToLeftDrumstickCoordinatesAndBarRatios() {
        // MC 26.2 Hud.extractFood: right = width / 2 + 91, x = right - i * 8 - 9
        int right = 311;
        assertEquals(302, SaturationHudModule.drumstickX(right, 0));
        assertEquals(294, SaturationHudModule.drumstickX(right, 1));
        assertEquals(230, SaturationHudModule.drumstickX(right, 9));
        assertEquals(SaturationHudModule.FOOD_BAR_WIDTH, right - SaturationHudModule.drumstickX(right, 9));

        // Saturation & exhaustion ratio clamping
        assertEquals(0.0f, SaturationHudModule.saturationRatio(-1.0f), 1.0e-4f);
        assertEquals(0.725f, SaturationHudModule.saturationRatio(14.5f), 1.0e-4f);
        assertEquals(1.0f, SaturationHudModule.saturationRatio(25.0f), 1.0e-4f);

        assertEquals(0.0f, SaturationHudModule.exhaustionRatio(-0.5f), 1.0e-4f);
        assertEquals(0.5f, SaturationHudModule.exhaustionRatio(2.0f), 1.0e-4f);
        assertEquals(1.0f, SaturationHudModule.exhaustionRatio(4.0f), 1.0e-4f);
        assertEquals(1.0f, SaturationHudModule.exhaustionRatio(8.0f), 1.0e-4f);

        // Bar pixel widths across 81px food bar
        assertEquals(0, SaturationHudModule.barFillPixels(0.0f, SaturationHudModule.FOOD_BAR_WIDTH));
        assertEquals(41, SaturationHudModule.barFillPixels(0.5f, SaturationHudModule.FOOD_BAR_WIDTH));
        assertEquals(81, SaturationHudModule.barFillPixels(1.0f, SaturationHudModule.FOOD_BAR_WIDTH));
    }
}
