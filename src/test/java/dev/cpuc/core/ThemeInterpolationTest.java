package dev.cpuc.core;

import static org.junit.jupiter.api.Assertions.*;

import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemeManager;
import dev.cpuc.core.theme.ThemePresets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ThemeInterpolationTest {

    @Test
    void allTenPresetsAreValidAndDistinct() {
        List<Theme> presets = ThemePresets.all();
        assertEquals(10, presets.size(), "Expected exactly 10 curated theme presets");

        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (Theme t : presets) {
            assertTrue(ids.add(t.id()), "Duplicate preset id: " + t.id());
            assertTrue(names.add(t.name()), "Duplicate preset name: " + t.name());
            assertEquals(255, ColorMath.alpha(t.accentPrimary()));
            assertEquals(255, ColorMath.alpha(t.accentSecondary()));
            assertEquals(255, ColorMath.alpha(t.accentTertiary()));
            assertEquals(255, ColorMath.alpha(t.glassBaseColor()));

            assertTrue(t.glassOpacity() >= Theme.MIN_GLASS_OPACITY && t.glassOpacity() <= Theme.MAX_GLASS_OPACITY);
            assertTrue(t.blurStrength() >= Theme.MIN_BLUR_STRENGTH && t.blurStrength() <= Theme.MAX_BLUR_STRENGTH);
            assertTrue(t.grainIntensity() >= Theme.MIN_GRAIN_INTENSITY && t.grainIntensity() <= Theme.MAX_GRAIN_INTENSITY);
            assertTrue(t.cornerRadius() >= Theme.MIN_CORNER_RADIUS && t.cornerRadius() <= Theme.MAX_CORNER_RADIUS);
            assertTrue(t.borderOpacity() >= Theme.MIN_BORDER_OPACITY && t.borderOpacity() <= Theme.MAX_BORDER_OPACITY);
            assertTrue(t.shadowOpacity() >= Theme.MIN_SHADOW_OPACITY && t.shadowOpacity() <= Theme.MAX_SHADOW_OPACITY);
            assertTrue(t.cardShaderIntensity() >= Theme.MIN_CARD_SHADER_INTENSITY && t.cardShaderIntensity() <= Theme.MAX_CARD_SHADER_INTENSITY);

            assertEquals(t, ThemePresets.byId(t.id().toUpperCase()).orElseThrow());
        }
    }

    @Test
    void themeBuilderClampsOutOfRangeSliders() {
        Theme clamped = Theme.builder("test", "Test")
            .glassOpacity(2.0f)
            .blurStrength(-1.0f)
            .grainIntensity(0.99f)
            .cornerRadius(100.0f)
            .borderOpacity(0.0f)
            .shadowOpacity(5.0f)
            .cardShaderIntensity(-0.5f)
            .build();

        assertEquals(Theme.MAX_GLASS_OPACITY, clamped.glassOpacity(), 1e-6f);
        assertEquals(Theme.MIN_BLUR_STRENGTH, clamped.blurStrength(), 1e-6f);
        assertEquals(Theme.MAX_GRAIN_INTENSITY, clamped.grainIntensity(), 1e-6f);
        assertEquals(Theme.MAX_CORNER_RADIUS, clamped.cornerRadius(), 1e-6f);
        assertEquals(Theme.MIN_BORDER_OPACITY, clamped.borderOpacity(), 1e-6f);
        assertEquals(Theme.MAX_SHADOW_OPACITY, clamped.shadowOpacity(), 1e-6f);
        assertEquals(Theme.MIN_CARD_SHADER_INTENSITY, clamped.cardShaderIntensity(), 1e-6f);
    }

    @Test
    void hsvArgbRoundTripPreservesColorsAndAlpha() {
        int[] samples = {
            0xFFFF0000,
            0xFF00FF00,
            0xFF0000FF,
            0xFF3CF2C8,
            0xFFB87DFF,
            0xFFFF6B57,
            0xFFFFFFFF,
            0xFF000000,
            0x807CD6FF,
            0xC44D7CFE
        };

        for (int argb : samples) {
            float[] hsv = ColorMath.argbToHsv(argb);
            int roundTrip = ColorMath.hsvToArgb(hsv[0], hsv[1], hsv[2], ColorMath.alpha(argb));

            assertEquals(ColorMath.alpha(argb), ColorMath.alpha(roundTrip));
            assertTrue(Math.abs(ColorMath.red(argb) - ColorMath.red(roundTrip)) <= 1, "Red mismatch for " + ColorMath.toHexArgb(argb));
            assertTrue(Math.abs(ColorMath.green(argb) - ColorMath.green(roundTrip)) <= 1, "Green mismatch for " + ColorMath.toHexArgb(argb));
            assertTrue(Math.abs(ColorMath.blue(argb) - ColorMath.blue(roundTrip)) <= 1, "Blue mismatch for " + ColorMath.toHexArgb(argb));
        }

        assertEquals(0xFF3CF2C8, ColorMath.parseHex("#3CF2C8", 0));
        assertEquals(0x803CF2C8, ColorMath.parseHex("#803CF2C8", 0));
        assertEquals(0xFF112233, ColorMath.parseHex("invalid", 0xFF112233));
    }

    @Test
    void themeManagerSmoothlyInterpolatesTowardTargetPreset() {
        ThemeManager manager = new ThemeManager(ThemePresets.AURORA, 10.0f);
        AtomicInteger notifications = new AtomicInteger();
        manager.addChangeListener(t -> notifications.incrementAndGet());

        assertFalse(manager.isTransitioning());
        assertTrue(manager.applyPreset("crimson"));
        assertEquals(1, notifications.get());
        assertTrue(manager.isTransitioning());
        assertEquals(ThemePresets.CRIMSON, manager.getTargetTheme());
        assertEquals(ThemePresets.AURORA, manager.getRenderedTheme());

        // Advance one 60fps frame: should move partially between Aurora and Crimson
        manager.tick(1.0f / 60.0f);
        Theme mid = manager.getRenderedTheme();
        assertNotEquals(ThemePresets.AURORA, mid);
        assertNotEquals(ThemePresets.CRIMSON, mid);

        int auroraR = ColorMath.red(ThemePresets.AURORA.accentPrimary());
        int crimsonR = ColorMath.red(ThemePresets.CRIMSON.accentPrimary());
        int midR = ColorMath.red(mid.accentPrimary());
        assertTrue(midR > auroraR && midR < crimsonR, "Red channel should smoothly interpolate between Aurora and Crimson");

        // Advance ~1.5 seconds of frames: should converge and snap cleanly to Crimson
        for (int i = 0; i < 90; i++) {
            manager.tick(1.0f / 60.0f);
        }
        assertFalse(manager.isTransitioning());
        assertEquals(ThemePresets.CRIMSON, manager.getRenderedTheme());

        // Custom edit triggers custom theme and snapToTarget applies immediately
        manager.setCornerRadius(14.0f);
        assertEquals("custom", manager.getTargetTheme().id());
        assertEquals(14.0f, manager.getTargetTheme().cornerRadius(), 1e-5f);
        manager.snapToTarget();
        assertEquals(14.0f, manager.getRenderedTheme().cornerRadius(), 1e-5f);

        // Verify stall-free convergence at 240Hz refresh rate
        assertTrue(manager.applyPreset("glacier"));
        for (int i = 0; i < 360; i++) {
            manager.tick(1.0f / 240.0f);
        }
        assertFalse(manager.isTransitioning());
        assertEquals(ThemePresets.GLACIER, manager.getRenderedTheme());
    }
}
