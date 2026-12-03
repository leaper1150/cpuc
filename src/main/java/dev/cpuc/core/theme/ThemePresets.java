package dev.cpuc.core.theme;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Curated liquid-glass palettes for CPUC.
 */
public final class ThemePresets {
    public static final Theme AURORA = Theme.builder("aurora", "Aurora")
        .accentPrimary(0xFF3CF2C8)
        .accentSecondary(0xFF58B8FF)
        .accentTertiary(0xFF9E6BFF)
        .glassBaseColor(0xFF0C131C)
        .glassOpacity(0.62f)
        .blurStrength(0.75f)
        .grainIntensity(0.018f)
        .cornerRadius(10.0f)
        .borderOpacity(0.24f)
        .shadowOpacity(0.42f)
        .cardShaderIntensity(0.78f)
        .build();

    public static final Theme GLACIER = Theme.builder("glacier", "Glacier")
        .accentPrimary(0xFF7CD6FF)
        .accentSecondary(0xFFC9E9FF)
        .accentTertiary(0xFF3A7BFF)
        .glassBaseColor(0xFF0B121B)
        .glassOpacity(0.58f)
        .blurStrength(0.82f)
        .grainIntensity(0.014f)
        .cornerRadius(11.0f)
        .borderOpacity(0.28f)
        .shadowOpacity(0.38f)
        .cardShaderIntensity(0.72f)
        .build();

    public static final Theme AMETHYST = Theme.builder("amethyst", "Amethyst")
        .accentPrimary(0xFFB87DFF)
        .accentSecondary(0xFFE56BFF)
        .accentTertiary(0xFF6B5BFF)
        .glassBaseColor(0xFF120D1B)
        .glassOpacity(0.64f)
        .blurStrength(0.78f)
        .grainIntensity(0.020f)
        .cornerRadius(11.0f)
        .borderOpacity(0.26f)
        .shadowOpacity(0.46f)
        .cardShaderIntensity(0.84f)
        .build();

    public static final Theme OBSIDIAN_MONO = Theme.builder("obsidian_mono", "Obsidian Mono")
        .accentPrimary(0xFFE8EDF5)
        .accentSecondary(0xFF9AA6B8)
        .accentTertiary(0xFF5D687A)
        .glassBaseColor(0xFF0A0C10)
        .glassOpacity(0.74f)
        .blurStrength(0.68f)
        .grainIntensity(0.022f)
        .cornerRadius(8.0f)
        .borderOpacity(0.20f)
        .shadowOpacity(0.52f)
        .cardShaderIntensity(0.48f)
        .build();

    public static final Theme SUNSET = Theme.builder("sunset", "Sunset")
        .accentPrimary(0xFFFF6B57)
        .accentSecondary(0xFFFFB454)
        .accentTertiary(0xFFD94E8F)
        .glassBaseColor(0xFF170E14)
        .glassOpacity(0.64f)
        .blurStrength(0.74f)
        .grainIntensity(0.019f)
        .cornerRadius(10.0f)
        .borderOpacity(0.25f)
        .shadowOpacity(0.44f)
        .cardShaderIntensity(0.82f)
        .build();

    public static final Theme CYBER_ROSE = Theme.builder("cyber_rose", "Cyber Rose")
        .accentPrimary(0xFFFF4D8D)
        .accentSecondary(0xFFC85CFF)
        .accentTertiary(0xFF4BE3FF)
        .glassBaseColor(0xFF140B15)
        .glassOpacity(0.63f)
        .blurStrength(0.76f)
        .grainIntensity(0.021f)
        .cornerRadius(10.0f)
        .borderOpacity(0.27f)
        .shadowOpacity(0.45f)
        .cardShaderIntensity(0.88f)
        .build();

    public static final Theme EMERALD = Theme.builder("emerald", "Emerald")
        .accentPrimary(0xFF2CE89A)
        .accentSecondary(0xFF7CFFCB)
        .accentTertiary(0xFF1DA89B)
        .glassBaseColor(0xFF0A1512)
        .glassOpacity(0.64f)
        .blurStrength(0.72f)
        .grainIntensity(0.017f)
        .cornerRadius(9.0f)
        .borderOpacity(0.24f)
        .shadowOpacity(0.43f)
        .cardShaderIntensity(0.74f)
        .build();

    public static final Theme CRIMSON = Theme.builder("crimson", "Crimson")
        .accentPrimary(0xFFFF3B5C)
        .accentSecondary(0xFFFF7A45)
        .accentTertiary(0xFFA81E45)
        .glassBaseColor(0xFF160B0F)
        .glassOpacity(0.66f)
        .blurStrength(0.70f)
        .grainIntensity(0.020f)
        .cornerRadius(9.0f)
        .borderOpacity(0.25f)
        .shadowOpacity(0.48f)
        .cardShaderIntensity(0.80f)
        .build();

    public static final Theme SOLAR = Theme.builder("solar", "Solar")
        .accentPrimary(0xFFFFC93C)
        .accentSecondary(0xFFFF8C42)
        .accentTertiary(0xFFFFE999)
        .glassBaseColor(0xFF16120B)
        .glassOpacity(0.65f)
        .blurStrength(0.72f)
        .grainIntensity(0.018f)
        .cornerRadius(10.0f)
        .borderOpacity(0.26f)
        .shadowOpacity(0.45f)
        .cardShaderIntensity(0.78f)
        .build();

    public static final Theme MIDNIGHT = Theme.builder("midnight", "Midnight")
        .accentPrimary(0xFF4D7CFE)
        .accentSecondary(0xFF879BFF)
        .accentTertiary(0xFF2EC4E6)
        .glassBaseColor(0xFF090D19)
        .glassOpacity(0.68f)
        .blurStrength(0.80f)
        .grainIntensity(0.016f)
        .cornerRadius(10.0f)
        .borderOpacity(0.24f)
        .shadowOpacity(0.48f)
        .cardShaderIntensity(0.76f)
        .build();

    private static final List<Theme> ALL = List.of(
        AURORA,
        GLACIER,
        AMETHYST,
        OBSIDIAN_MONO,
        SUNSET,
        CYBER_ROSE,
        EMERALD,
        CRIMSON,
        SOLAR,
        MIDNIGHT
    );

    private static final Map<String, Theme> BY_ID;

    static {
        Map<String, Theme> map = new LinkedHashMap<>();
        for (Theme preset : ALL) {
            map.put(preset.id().toLowerCase(Locale.ROOT), preset);
        }
        BY_ID = Collections.unmodifiableMap(map);
    }

    private ThemePresets() {
    }

    public static List<Theme> all() {
        return ALL;
    }

    public static Theme defaultPreset() {
        return AURORA;
    }

    public static Optional<Theme> byId(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_ID.get(id.trim().toLowerCase(Locale.ROOT)));
    }
}
