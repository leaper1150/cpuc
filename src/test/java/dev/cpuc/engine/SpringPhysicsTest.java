package dev.cpuc.engine;

import dev.cpuc.engine.anim.Easings;
import dev.cpuc.engine.anim.SpringColor;
import dev.cpuc.engine.anim.SpringFloat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.*;

class SpringPhysicsTest {

    @ParameterizedTest
    @EnumSource(SpringFloat.Preset.class)
    void convergesSmoothlyAt30_60_240Fps(SpringFloat.Preset preset) {
        int[] fpsRates = {30, 60, 240};
        float[] sampleAtQuarterSec = new float[fpsRates.length];

        for (int i = 0; i < fpsRates.length; i++) {
            int fps = fpsRates[i];
            float dt = 1.0f / fps;
            SpringFloat spring = SpringFloat.create(preset, 0.0f);
            spring.setTarget(100.0f);

            // 0.20s is an exact integer frame count at 30 (6), 60 (12), and 240 (48) FPS
            int sampleFrame = Math.round(0.20f * fps);
            int totalFrames = fps * 3; // 3 full seconds

            for (int f = 1; f <= totalFrames; f++) {
                float val = spring.update(dt);
                assertTrue(Float.isFinite(val), "Value must remain finite at frame " + f);
                assertTrue(Float.isFinite(spring.getVelocity()), "Velocity must remain finite at frame " + f);
                if (f == sampleFrame) {
                    sampleAtQuarterSec[i] = val;
                }
            }

            assertEquals(100.0f, spring.getValue(), 0.05f,
                    preset + " should converge to target at " + fps + " FPS");
            assertTrue(spring.isSettled(0.1f),
                    preset + " should be settled after 3s at " + fps + " FPS");
        }

        // Frame-rate independence: analytical solution produces near-identical trajectories across 30/60/240 FPS
        assertEquals(sampleAtQuarterSec[0], sampleAtQuarterSec[1], 0.05f,
                preset + " 30fps vs 60fps trajectory mismatch at t=0.20s");
        assertEquals(sampleAtQuarterSec[1], sampleAtQuarterSec[2], 0.05f,
                preset + " 60fps vs 240fps trajectory mismatch at t=0.20s");
    }

    @Test
    void bouncyOvershootsAndSmoothDoesNot() {
        SpringFloat bouncy = SpringFloat.create(SpringFloat.Preset.BOUNCY, 0.0f);
        SpringFloat smooth = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);
        bouncy.setTarget(1.0f);
        smooth.setTarget(1.0f);

        float maxBouncy = 0.0f;
        float maxSmooth = 0.0f;
        for (int i = 0; i < 180; i++) {
            maxBouncy = Math.max(maxBouncy, bouncy.update(1.0f / 60.0f));
            maxSmooth = Math.max(maxSmooth, smooth.update(1.0f / 60.0f));
        }

        assertTrue(maxBouncy > 1.05f, "BOUNCY should overshoot target slightly, got " + maxBouncy);
        assertTrue(maxSmooth <= 1.005f, "SMOOTH should be critically damped without overshoot, got " + maxSmooth);
    }

    @Test
    void handlesExtremeAndInvalidDeltaTimesWithoutNaN() {
        SpringFloat spring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 10.0f);
        spring.setTarget(250.0f);

        assertEquals(10.0f, spring.update(0.0f));
        assertEquals(10.0f, spring.update(-0.5f));
        assertEquals(10.0f, spring.update(Float.NaN));
        assertEquals(10.0f, spring.update(Float.NEGATIVE_INFINITY));

        // Large dt hitch must clamp to MAX_DT (0.05s) and produce finite, bounded output
        float afterHitch = spring.update(10.0f);
        assertTrue(Float.isFinite(afterHitch));
        assertTrue(afterHitch > 10.0f && afterHitch < 300.0f);

        // Positive infinity dt is rejected gracefully
        float afterInf = spring.update(Float.POSITIVE_INFINITY);
        assertTrue(Float.isFinite(afterInf));

        // Overdamped custom spring must also remain NaN-free
        SpringFloat overdamped = SpringFloat.of(0.0f, 100.0f, 60.0f);
        overdamped.setTarget(50.0f);
        for (int i = 0; i < 300; i++) {
            float v = overdamped.update(1.0f / 60.0f);
            assertTrue(Float.isFinite(v));
        }
        assertEquals(50.0f, overdamped.getValue(), 0.5f);
    }

    @Test
    void springColorTransitionsAllArgbChannelsCleanly() {
        int start = 0x80102030;
        int end = 0xFF67E8F9;
        SpringColor color = SpringColor.create(SpringFloat.Preset.SMOOTH, start);
        color.setTarget(end);

        for (int i = 0; i < 180; i++) {
            int current = color.update(1.0f / 60.0f);
            int a = (current >>> 24) & 0xFF;
            int r = (current >>> 16) & 0xFF;
            int g = (current >>> 8) & 0xFF;
            int b = current & 0xFF;
            assertTrue(a >= 0 && a <= 255);
            assertTrue(r >= 0 && r <= 255);
            assertTrue(g >= 0 && g <= 255);
            assertTrue(b >= 0 && b <= 255);
        }

        assertEquals(end, color.getValue());
        assertTrue(color.isSettled());
    }

    @Test
    void easingsRespectBoundariesAndShape() {
        assertEquals(0.0f, Easings.easeOutCubic(0.0f), 1e-5f);
        assertEquals(1.0f, Easings.easeOutCubic(1.0f), 1e-5f);
        assertEquals(0.0f, Easings.easeInOutCubic(0.0f), 1e-5f);
        assertEquals(1.0f, Easings.easeInOutCubic(1.0f), 1e-5f);
        assertEquals(0.0f, Easings.easeOutExpo(0.0f), 1e-5f);
        assertEquals(1.0f, Easings.easeOutExpo(1.0f), 1e-5f);
        assertEquals(0.0f, Easings.easeOutBack(0.0f), 1e-5f);
        assertEquals(1.0f, Easings.easeOutBack(1.0f), 1e-5f);
        assertTrue(Easings.easeOutBack(0.7f) > 1.0f, "easeOutBack should overshoot before 1.0");
        assertEquals(0.5f, Easings.smoothstep(0.5f), 1e-5f);
        assertEquals(0.0f, Easings.smoothstep(Float.NaN), 1e-5f);
    }
}
