package dev.cpuc.engine.render;

/**
 * Pure data descriptor for CPUC's Prismatic Precision optical-glass surfaces.
 * Intentionally has zero dependencies on {@code dev.cpuc.core.*}.
 */
public record GlassStyle(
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
    /** Default Prismatic Precision dark obsidian glass with cyan/violet/teal accents. */
    public static final GlassStyle PRISM_DEFAULT = new GlassStyle(
            0xFF38BDF8, // accentPrimary (Prismatic Cyan)
            0xFFA78BFA, // accentSecondary (Crystal Violet)
            0xFF2DD4BF, // accentTertiary (Aurora Teal)
            0xFF0C101C, // glassBaseColor (Deep Midnight Obsidian)
            0.76f,      // glassOpacity
            0.85f,      // blurStrength
            0.015f,     // grainIntensity (~1.5% micro-noise frost grain)
            8.0f,       // cornerRadius
            0.34f,      // borderOpacity
            0.42f,      // shadowOpacity
            0.75f       // cardShaderIntensity
    );

    public GlassStyle withGlassOpacity(float opacity) {
        return new GlassStyle(accentPrimary, accentSecondary, accentTertiary, glassBaseColor,
                opacity, blurStrength, grainIntensity, cornerRadius, borderOpacity, shadowOpacity, cardShaderIntensity);
    }

    public GlassStyle withBlurStrength(float blur) {
        return new GlassStyle(accentPrimary, accentSecondary, accentTertiary, glassBaseColor,
                glassOpacity, blur, grainIntensity, cornerRadius, borderOpacity, shadowOpacity, cardShaderIntensity);
    }

    public GlassStyle withCornerRadius(float radius) {
        return new GlassStyle(accentPrimary, accentSecondary, accentTertiary, glassBaseColor,
                glassOpacity, blurStrength, grainIntensity, radius, borderOpacity, shadowOpacity, cardShaderIntensity);
    }

    public GlassStyle withBorderOpacity(float border) {
        return new GlassStyle(accentPrimary, accentSecondary, accentTertiary, glassBaseColor,
                glassOpacity, blurStrength, grainIntensity, cornerRadius, border, shadowOpacity, cardShaderIntensity);
    }

    public GlassStyle withShadowOpacity(float shadow) {
        return new GlassStyle(accentPrimary, accentSecondary, accentTertiary, glassBaseColor,
                glassOpacity, blurStrength, grainIntensity, cornerRadius, borderOpacity, shadow, cardShaderIntensity);
    }

    public GlassStyle withAccents(int primary, int secondary, int tertiary) {
        return new GlassStyle(primary, secondary, tertiary, glassBaseColor,
                glassOpacity, blurStrength, grainIntensity, cornerRadius, borderOpacity, shadowOpacity, cardShaderIntensity);
    }
}
