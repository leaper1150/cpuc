package dev.cpuc.core.theme;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Manages the active target {@link Theme} and smoothly interpolates the live rendered {@link Theme}
 * across frames using floating-point color channels so transitions converge cleanly at any frame rate
 * (including 240Hz+) without 8-bit integer rounding stalls.
 */
public final class ThemeManager {
    public static final float DEFAULT_TRANSITION_SPEED = 10.0f;
    private static final float COLOR_SNAP_EPSILON = 0.35f;
    private static final float SCALAR_SNAP_EPSILON = 0.0005f;

    private Theme targetTheme;
    private Theme renderedTheme;
    private float transitionSpeed;

    // Floating-point RGB channels (0..255) for stall-free exponential damping at any refresh rate
    private float pR, pG, pB;
    private float sR, sG, sB;
    private float tR, tG, tB;
    private float gR, gG, gB;

    private float glassOpacity;
    private float blurStrength;
    private float grainIntensity;
    private float cornerRadius;
    private float borderOpacity;
    private float shadowOpacity;
    private float cardShaderIntensity;

    private final List<Consumer<Theme>> changeListeners = new CopyOnWriteArrayList<>();

    public ThemeManager() {
        this(ThemePresets.defaultPreset(), DEFAULT_TRANSITION_SPEED);
    }

    public ThemeManager(Theme initialTheme) {
        this(initialTheme, DEFAULT_TRANSITION_SPEED);
    }

    public ThemeManager(Theme initialTheme, float transitionSpeed) {
        this.targetTheme = Objects.requireNonNull(initialTheme, "initialTheme");
        this.renderedTheme = initialTheme;
        this.transitionSpeed = Math.max(0.1f, transitionSpeed);
        syncFloatStateFrom(initialTheme);
    }

    public Theme getTargetTheme() {
        return targetTheme;
    }

    public Theme getRenderedTheme() {
        return renderedTheme;
    }

    public String getActivePresetId() {
        return targetTheme.id();
    }

    public float getTransitionSpeed() {
        return transitionSpeed;
    }

    public void setTransitionSpeed(float transitionSpeed) {
        this.transitionSpeed = Math.max(0.1f, transitionSpeed);
    }

    /**
     * Advances live theme interpolation by {@code dt} seconds.
     */
    public void tick(float dt) {
        if (dt <= 0.0f || renderedTheme.equals(targetTheme)) {
            return;
        }
        float alpha = ColorMath.dampFactor(transitionSpeed, dt);
        if (alpha >= 0.999f) {
            snapToTarget();
            return;
        }

        Theme dst = targetTheme;
        pR = ColorMath.lerp(pR, ColorMath.red(dst.accentPrimary()), alpha);
        pG = ColorMath.lerp(pG, ColorMath.green(dst.accentPrimary()), alpha);
        pB = ColorMath.lerp(pB, ColorMath.blue(dst.accentPrimary()), alpha);

        sR = ColorMath.lerp(sR, ColorMath.red(dst.accentSecondary()), alpha);
        sG = ColorMath.lerp(sG, ColorMath.green(dst.accentSecondary()), alpha);
        sB = ColorMath.lerp(sB, ColorMath.blue(dst.accentSecondary()), alpha);

        tR = ColorMath.lerp(tR, ColorMath.red(dst.accentTertiary()), alpha);
        tG = ColorMath.lerp(tG, ColorMath.green(dst.accentTertiary()), alpha);
        tB = ColorMath.lerp(tB, ColorMath.blue(dst.accentTertiary()), alpha);

        gR = ColorMath.lerp(gR, ColorMath.red(dst.glassBaseColor()), alpha);
        gG = ColorMath.lerp(gG, ColorMath.green(dst.glassBaseColor()), alpha);
        gB = ColorMath.lerp(gB, ColorMath.blue(dst.glassBaseColor()), alpha);

        glassOpacity = ColorMath.lerp(glassOpacity, dst.glassOpacity(), alpha);
        blurStrength = ColorMath.lerp(blurStrength, dst.blurStrength(), alpha);
        grainIntensity = ColorMath.lerp(grainIntensity, dst.grainIntensity(), alpha);
        cornerRadius = ColorMath.lerp(cornerRadius, dst.cornerRadius(), alpha);
        borderOpacity = ColorMath.lerp(borderOpacity, dst.borderOpacity(), alpha);
        shadowOpacity = ColorMath.lerp(shadowOpacity, dst.shadowOpacity(), alpha);
        cardShaderIntensity = ColorMath.lerp(cardShaderIntensity, dst.cardShaderIntensity(), alpha);

        if (isFloatStateCloseTo(dst)) {
            snapToTarget();
        } else {
            renderedTheme = new Theme(
                dst.id(),
                dst.name(),
                ColorMath.rgb(Math.round(pR), Math.round(pG), Math.round(pB)),
                ColorMath.rgb(Math.round(sR), Math.round(sG), Math.round(sB)),
                ColorMath.rgb(Math.round(tR), Math.round(tG), Math.round(tB)),
                ColorMath.rgb(Math.round(gR), Math.round(gG), Math.round(gB)),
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

    /**
     * Immediately snaps the rendered theme to match the target theme without waiting for interpolation.
     */
    public void snapToTarget() {
        this.renderedTheme = this.targetTheme;
        syncFloatStateFrom(this.targetTheme);
    }

    public boolean isTransitioning() {
        return !renderedTheme.equals(targetTheme);
    }

    public boolean applyPreset(String presetId) {
        return ThemePresets.byId(presetId)
            .map(preset -> {
                setTargetTheme(preset);
                return true;
            })
            .orElse(false);
    }

    public void applyPreset(Theme preset) {
        setTargetTheme(Objects.requireNonNull(preset, "preset"));
    }

    public void setTargetTheme(Theme theme) {
        Objects.requireNonNull(theme, "theme");
        if (this.targetTheme.equals(theme)) {
            return;
        }
        this.targetTheme = theme;
        notifyListeners();
    }

    public void updateCustom(UnaryOperator<Theme.Builder> mutator) {
        Objects.requireNonNull(mutator, "mutator");
        Theme.Builder builder = targetTheme.toBuilder().id("custom").name("Custom");
        Theme updated = mutator.apply(builder).build();
        setTargetTheme(updated);
    }

    public void setAccentPrimary(int argb) {
        updateCustom(b -> b.accentPrimary(argb));
    }

    public void setAccentSecondary(int argb) {
        updateCustom(b -> b.accentSecondary(argb));
    }

    public void setAccentTertiary(int argb) {
        updateCustom(b -> b.accentTertiary(argb));
    }

    public void setGlassBaseColor(int argb) {
        updateCustom(b -> b.glassBaseColor(argb));
    }

    public void setGlassOpacity(float value) {
        updateCustom(b -> b.glassOpacity(value));
    }

    public void setBlurStrength(float value) {
        updateCustom(b -> b.blurStrength(value));
    }

    public void setGrainIntensity(float value) {
        updateCustom(b -> b.grainIntensity(value));
    }

    public void setCornerRadius(float value) {
        updateCustom(b -> b.cornerRadius(value));
    }

    public void setBorderOpacity(float value) {
        updateCustom(b -> b.borderOpacity(value));
    }

    public void setShadowOpacity(float value) {
        updateCustom(b -> b.shadowOpacity(value));
    }

    public void setCardShaderIntensity(float value) {
        updateCustom(b -> b.cardShaderIntensity(value));
    }

    public void addChangeListener(Consumer<Theme> listener) {
        changeListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeChangeListener(Consumer<Theme> listener) {
        changeListeners.remove(listener);
    }

    private void syncFloatStateFrom(Theme theme) {
        pR = ColorMath.red(theme.accentPrimary());
        pG = ColorMath.green(theme.accentPrimary());
        pB = ColorMath.blue(theme.accentPrimary());

        sR = ColorMath.red(theme.accentSecondary());
        sG = ColorMath.green(theme.accentSecondary());
        sB = ColorMath.blue(theme.accentSecondary());

        tR = ColorMath.red(theme.accentTertiary());
        tG = ColorMath.green(theme.accentTertiary());
        tB = ColorMath.blue(theme.accentTertiary());

        gR = ColorMath.red(theme.glassBaseColor());
        gG = ColorMath.green(theme.glassBaseColor());
        gB = ColorMath.blue(theme.glassBaseColor());

        glassOpacity = theme.glassOpacity();
        blurStrength = theme.blurStrength();
        grainIntensity = theme.grainIntensity();
        cornerRadius = theme.cornerRadius();
        borderOpacity = theme.borderOpacity();
        shadowOpacity = theme.shadowOpacity();
        cardShaderIntensity = theme.cardShaderIntensity();
    }

    private boolean isFloatStateCloseTo(Theme dst) {
        return Math.abs(pR - ColorMath.red(dst.accentPrimary())) <= COLOR_SNAP_EPSILON
            && Math.abs(pG - ColorMath.green(dst.accentPrimary())) <= COLOR_SNAP_EPSILON
            && Math.abs(pB - ColorMath.blue(dst.accentPrimary())) <= COLOR_SNAP_EPSILON
            && Math.abs(sR - ColorMath.red(dst.accentSecondary())) <= COLOR_SNAP_EPSILON
            && Math.abs(sG - ColorMath.green(dst.accentSecondary())) <= COLOR_SNAP_EPSILON
            && Math.abs(sB - ColorMath.blue(dst.accentSecondary())) <= COLOR_SNAP_EPSILON
            && Math.abs(tR - ColorMath.red(dst.accentTertiary())) <= COLOR_SNAP_EPSILON
            && Math.abs(tG - ColorMath.green(dst.accentTertiary())) <= COLOR_SNAP_EPSILON
            && Math.abs(tB - ColorMath.blue(dst.accentTertiary())) <= COLOR_SNAP_EPSILON
            && Math.abs(gR - ColorMath.red(dst.glassBaseColor())) <= COLOR_SNAP_EPSILON
            && Math.abs(gG - ColorMath.green(dst.glassBaseColor())) <= COLOR_SNAP_EPSILON
            && Math.abs(gB - ColorMath.blue(dst.glassBaseColor())) <= COLOR_SNAP_EPSILON
            && Math.abs(glassOpacity - dst.glassOpacity()) <= SCALAR_SNAP_EPSILON
            && Math.abs(blurStrength - dst.blurStrength()) <= SCALAR_SNAP_EPSILON
            && Math.abs(grainIntensity - dst.grainIntensity()) <= SCALAR_SNAP_EPSILON
            && Math.abs(cornerRadius - dst.cornerRadius()) <= SCALAR_SNAP_EPSILON
            && Math.abs(borderOpacity - dst.borderOpacity()) <= SCALAR_SNAP_EPSILON
            && Math.abs(shadowOpacity - dst.shadowOpacity()) <= SCALAR_SNAP_EPSILON
            && Math.abs(cardShaderIntensity - dst.cardShaderIntensity()) <= SCALAR_SNAP_EPSILON;
    }

    private void notifyListeners() {
        for (Consumer<Theme> listener : changeListeners) {
            listener.accept(targetTheme);
        }
    }
}
