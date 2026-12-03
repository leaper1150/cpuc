package dev.cpuc.core.theme;

import java.util.Objects;

/**
 * Immutable snapshot of CPUC's liquid-glass visual theme.
 * All numeric sliders are clamped to their valid aesthetic bounds upon construction.
 */
public final class Theme {
    public static final float MIN_GLASS_OPACITY = 0.35f;
    public static final float MAX_GLASS_OPACITY = 0.85f;
    public static final float MIN_BLUR_STRENGTH = 0.0f;
    public static final float MAX_BLUR_STRENGTH = 1.0f;
    public static final float MIN_GRAIN_INTENSITY = 0.0f;
    public static final float MAX_GRAIN_INTENSITY = 0.05f;
    public static final float MIN_CORNER_RADIUS = 4.0f;
    public static final float MAX_CORNER_RADIUS = 16.0f;
    public static final float MIN_BORDER_OPACITY = 0.05f;
    public static final float MAX_BORDER_OPACITY = 0.65f;
    public static final float MIN_SHADOW_OPACITY = 0.0f;
    public static final float MAX_SHADOW_OPACITY = 0.70f;
    public static final float MIN_CARD_SHADER_INTENSITY = 0.0f;
    public static final float MAX_CARD_SHADER_INTENSITY = 1.0f;

    private final String id;
    private final String name;
    private final int accentPrimary;
    private final int accentSecondary;
    private final int accentTertiary;
    private final int glassBaseColor;
    private final float glassOpacity;
    private final float blurStrength;
    private final float grainIntensity;
    private final float cornerRadius;
    private final float borderOpacity;
    private final float shadowOpacity;
    private final float cardShaderIntensity;

    public Theme(
        String id,
        String name,
        int accentPrimary,
        int accentSecondary,
        int accentTertiary,
        int glassBaseColor,
        float glassOpacity,
        float blurStrength,
        float grainIntensity,
        float cornerRadius,
        float borderOpacity,
        float shadowOpacity,
        float cardShaderIntensity
    ) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.accentPrimary = ColorMath.withAlpha(accentPrimary, 255);
        this.accentSecondary = ColorMath.withAlpha(accentSecondary, 255);
        this.accentTertiary = ColorMath.withAlpha(accentTertiary, 255);
        this.glassBaseColor = ColorMath.withAlpha(glassBaseColor, 255);
        this.glassOpacity = ColorMath.clamp(glassOpacity, MIN_GLASS_OPACITY, MAX_GLASS_OPACITY);
        this.blurStrength = ColorMath.clamp(blurStrength, MIN_BLUR_STRENGTH, MAX_BLUR_STRENGTH);
        this.grainIntensity = ColorMath.clamp(grainIntensity, MIN_GRAIN_INTENSITY, MAX_GRAIN_INTENSITY);
        this.cornerRadius = ColorMath.clamp(cornerRadius, MIN_CORNER_RADIUS, MAX_CORNER_RADIUS);
        this.borderOpacity = ColorMath.clamp(borderOpacity, MIN_BORDER_OPACITY, MAX_BORDER_OPACITY);
        this.shadowOpacity = ColorMath.clamp(shadowOpacity, MIN_SHADOW_OPACITY, MAX_SHADOW_OPACITY);
        this.cardShaderIntensity = ColorMath.clamp(cardShaderIntensity, MIN_CARD_SHADER_INTENSITY, MAX_CARD_SHADER_INTENSITY);
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public int accentPrimary() {
        return accentPrimary;
    }

    public int accentSecondary() {
        return accentSecondary;
    }

    public int accentTertiary() {
        return accentTertiary;
    }

    public int glassBaseColor() {
        return glassBaseColor;
    }

    public float glassOpacity() {
        return glassOpacity;
    }

    public float blurStrength() {
        return blurStrength;
    }

    public float grainIntensity() {
        return grainIntensity;
    }

    public float cornerRadius() {
        return cornerRadius;
    }

    public float borderOpacity() {
        return borderOpacity;
    }

    public float shadowOpacity() {
        return shadowOpacity;
    }

    public float cardShaderIntensity() {
        return cardShaderIntensity;
    }

    // Derived convenience colors for UI & HUD renderers

    public int glassFillColor() {
        return ColorMath.withAlphaF(glassBaseColor, glassOpacity);
    }

    public int glassFillColor(float opacityMultiplier) {
        return ColorMath.withAlphaF(glassBaseColor, ColorMath.clamp(glassOpacity * opacityMultiplier, 0.0f, 1.0f));
    }

    public int borderColor() {
        return ColorMath.withAlphaF(0xFFFFFFFF, borderOpacity);
    }

    public int accentBorderColor() {
        return ColorMath.withAlphaF(accentPrimary, ColorMath.clamp(borderOpacity * 1.45f, 0.0f, 1.0f));
    }

    public int shadowColor() {
        return ColorMath.withAlphaF(0xFF000000, shadowOpacity);
    }

    public int textPrimary() {
        return 0xFFF4F7FB;
    }

    public int textSecondary() {
        return 0xFFB8C2D4;
    }

    public int textMuted() {
        return 0xFF7B879E;
    }

    public Theme lerp(Theme target, float t) {
        float clamped = ColorMath.clamp(t, 0.0f, 1.0f);
        if (clamped <= 0.0f) {
            return this;
        }
        if (clamped >= 1.0f) {
            return target;
        }
        return new Theme(
            target.id,
            target.name,
            ColorMath.lerpArgb(this.accentPrimary, target.accentPrimary, clamped),
            ColorMath.lerpArgb(this.accentSecondary, target.accentSecondary, clamped),
            ColorMath.lerpArgb(this.accentTertiary, target.accentTertiary, clamped),
            ColorMath.lerpArgb(this.glassBaseColor, target.glassBaseColor, clamped),
            ColorMath.lerp(this.glassOpacity, target.glassOpacity, clamped),
            ColorMath.lerp(this.blurStrength, target.blurStrength, clamped),
            ColorMath.lerp(this.grainIntensity, target.grainIntensity, clamped),
            ColorMath.lerp(this.cornerRadius, target.cornerRadius, clamped),
            ColorMath.lerp(this.borderOpacity, target.borderOpacity, clamped),
            ColorMath.lerp(this.shadowOpacity, target.shadowOpacity, clamped),
            ColorMath.lerp(this.cardShaderIntensity, target.cardShaderIntensity, clamped)
        );
    }

    public boolean isCloseTo(Theme other, float floatEpsilon) {
        return this.accentPrimary == other.accentPrimary
            && this.accentSecondary == other.accentSecondary
            && this.accentTertiary == other.accentTertiary
            && this.glassBaseColor == other.glassBaseColor
            && Math.abs(this.glassOpacity - other.glassOpacity) <= floatEpsilon
            && Math.abs(this.blurStrength - other.blurStrength) <= floatEpsilon
            && Math.abs(this.grainIntensity - other.grainIntensity) <= floatEpsilon
            && Math.abs(this.cornerRadius - other.cornerRadius) <= floatEpsilon
            && Math.abs(this.borderOpacity - other.borderOpacity) <= floatEpsilon
            && Math.abs(this.shadowOpacity - other.shadowOpacity) <= floatEpsilon
            && Math.abs(this.cardShaderIntensity - other.cardShaderIntensity) <= floatEpsilon;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static Builder builder(String id, String name) {
        return new Builder(id, name);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Theme other)) return false;
        return accentPrimary == other.accentPrimary
            && accentSecondary == other.accentSecondary
            && accentTertiary == other.accentTertiary
            && glassBaseColor == other.glassBaseColor
            && Float.compare(glassOpacity, other.glassOpacity) == 0
            && Float.compare(blurStrength, other.blurStrength) == 0
            && Float.compare(grainIntensity, other.grainIntensity) == 0
            && Float.compare(cornerRadius, other.cornerRadius) == 0
            && Float.compare(borderOpacity, other.borderOpacity) == 0
            && Float.compare(shadowOpacity, other.shadowOpacity) == 0
            && Float.compare(cardShaderIntensity, other.cardShaderIntensity) == 0
            && id.equals(other.id)
            && name.equals(other.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            id, name, accentPrimary, accentSecondary, accentTertiary, glassBaseColor,
            glassOpacity, blurStrength, grainIntensity, cornerRadius, borderOpacity,
            shadowOpacity, cardShaderIntensity
        );
    }

    @Override
    public String toString() {
        return "Theme[id=" + id + ", name=" + name + ", primary=" + ColorMath.toHexRgb(accentPrimary) + "]";
    }

    public static final class Builder {
        private String id;
        private String name;
        private int accentPrimary = 0xFF3CF2C8;
        private int accentSecondary = 0xFF58B8FF;
        private int accentTertiary = 0xFF9E6BFF;
        private int glassBaseColor = 0xFF0C131C;
        private float glassOpacity = 0.62f;
        private float blurStrength = 0.72f;
        private float grainIntensity = 0.018f;
        private float cornerRadius = 10.0f;
        private float borderOpacity = 0.24f;
        private float shadowOpacity = 0.42f;
        private float cardShaderIntensity = 0.75f;

        public Builder(String id, String name) {
            this.id = Objects.requireNonNull(id, "id");
            this.name = Objects.requireNonNull(name, "name");
        }

        public Builder(Theme source) {
            this.id = source.id;
            this.name = source.name;
            this.accentPrimary = source.accentPrimary;
            this.accentSecondary = source.accentSecondary;
            this.accentTertiary = source.accentTertiary;
            this.glassBaseColor = source.glassBaseColor;
            this.glassOpacity = source.glassOpacity;
            this.blurStrength = source.blurStrength;
            this.grainIntensity = source.grainIntensity;
            this.cornerRadius = source.cornerRadius;
            this.borderOpacity = source.borderOpacity;
            this.shadowOpacity = source.shadowOpacity;
            this.cardShaderIntensity = source.cardShaderIntensity;
        }

        public Builder id(String id) {
            this.id = Objects.requireNonNull(id, "id");
            return this;
        }

        public Builder name(String name) {
            this.name = Objects.requireNonNull(name, "name");
            return this;
        }

        public Builder accentPrimary(int accentPrimary) {
            this.accentPrimary = accentPrimary;
            return this;
        }

        public Builder accentSecondary(int accentSecondary) {
            this.accentSecondary = accentSecondary;
            return this;
        }

        public Builder accentTertiary(int accentTertiary) {
            this.accentTertiary = accentTertiary;
            return this;
        }

        public Builder glassBaseColor(int glassBaseColor) {
            this.glassBaseColor = glassBaseColor;
            return this;
        }

        public Builder glassOpacity(float glassOpacity) {
            this.glassOpacity = glassOpacity;
            return this;
        }

        public Builder blurStrength(float blurStrength) {
            this.blurStrength = blurStrength;
            return this;
        }

        public Builder grainIntensity(float grainIntensity) {
            this.grainIntensity = grainIntensity;
            return this;
        }

        public Builder cornerRadius(float cornerRadius) {
            this.cornerRadius = cornerRadius;
            return this;
        }

        public Builder borderOpacity(float borderOpacity) {
            this.borderOpacity = borderOpacity;
            return this;
        }

        public Builder shadowOpacity(float shadowOpacity) {
            this.shadowOpacity = shadowOpacity;
            return this;
        }

        public Builder cardShaderIntensity(float cardShaderIntensity) {
            this.cardShaderIntensity = cardShaderIntensity;
            return this;
        }

        public Theme build() {
            return new Theme(
                id,
                name,
                accentPrimary,
                accentSecondary,
                accentTertiary,
                glassBaseColor,
                glassOpacity,
                blurStrength,
                grainIntensity,
                cornerRadius,
                borderOpacity,
                shadowOpacity,
                cardShaderIntensity
            );
        }
    }
}
