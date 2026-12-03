package dev.cpuc.engine.anim;

/**
 * Pure, allocation-free easing functions for UI motion choreography.
 * All functions accept a normalized progress {@code t} (clamped to [0, 1] unless noted).
 */
public final class Easings {
    private static final float DEFAULT_BACK_OVERSHOOT = 1.70158f;

    private Easings() {
    }

    public static float clamp01(float t) {
        if (Float.isNaN(t)) {
            return 0.0f;
        }
        return t < 0.0f ? 0.0f : (Math.min(t, 1.0f));
    }

    public static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    public static float linear(float t) {
        return clamp01(t);
    }

    public static float easeInCubic(float t) {
        float x = clamp01(t);
        return x * x * x;
    }

    public static float easeOutCubic(float t) {
        float x = 1.0f - clamp01(t);
        return 1.0f - x * x * x;
    }

    public static float easeInOutCubic(float t) {
        float x = clamp01(t);
        if (x < 0.5f) {
            return 4.0f * x * x * x;
        }
        float inv = -2.0f * x + 2.0f;
        return 1.0f - (inv * inv * inv) * 0.5f;
    }

    public static float easeInExpo(float t) {
        float x = clamp01(t);
        return x <= 0.0f ? 0.0f : (float) Math.pow(2.0, 10.0 * x - 10.0);
    }

    public static float easeOutExpo(float t) {
        float x = clamp01(t);
        return x >= 1.0f ? 1.0f : 1.0f - (float) Math.pow(2.0, -10.0 * x);
    }

    public static float easeInOutExpo(float t) {
        float x = clamp01(t);
        if (x <= 0.0f) {
            return 0.0f;
        }
        if (x >= 1.0f) {
            return 1.0f;
        }
        if (x < 0.5f) {
            return (float) (Math.pow(2.0, 20.0 * x - 10.0) * 0.5);
        }
        return (float) ((2.0 - Math.pow(2.0, -20.0 * x + 10.0)) * 0.5);
    }

    public static float easeOutBack(float t) {
        return easeOutBack(t, DEFAULT_BACK_OVERSHOOT);
    }

    public static float easeOutBack(float t, float overshoot) {
        float x = clamp01(t);
        if (x <= 0.0f) {
            return 0.0f;
        }
        if (x >= 1.0f) {
            return 1.0f;
        }
        float c3 = overshoot + 1.0f;
        float xm1 = x - 1.0f;
        return 1.0f + c3 * xm1 * xm1 * xm1 + overshoot * xm1 * xm1;
    }

    public static float smoothstep(float t) {
        float x = clamp01(t);
        return x * x * (3.0f - 2.0f * x);
    }

    public static float smoothstep(float edge0, float edge1, float x) {
        if (edge0 == edge1) {
            return x < edge0 ? 0.0f : 1.0f;
        }
        return smoothstep((x - edge0) / (edge1 - edge0));
    }

    public static float smootherstep(float t) {
        float x = clamp01(t);
        return x * x * x * (x * (x * 6.0f - 15.0f) + 10.0f);
    }
}
