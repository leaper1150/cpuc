package dev.cpuc.core.theme;

/**
 * Pure-math ARGB, HSV, hex, and interpolation utilities for CPUC's theme engine.
 * Designed for zero-allocation hot paths and full testability without an OpenGL context.
 */
public final class ColorMath {
    private ColorMath() {
    }

    public static int argb(int a, int r, int g, int b) {
        return ((clampInt(a, 0, 255) & 0xFF) << 24)
            | ((clampInt(r, 0, 255) & 0xFF) << 16)
            | ((clampInt(g, 0, 255) & 0xFF) << 8)
            | (clampInt(b, 0, 255) & 0xFF);
    }

    public static int rgb(int r, int g, int b) {
        return argb(255, r, g, b);
    }

    public static int alpha(int argb) {
        return (argb >>> 24) & 0xFF;
    }

    public static int red(int argb) {
        return (argb >>> 16) & 0xFF;
    }

    public static int green(int argb) {
        return (argb >>> 8) & 0xFF;
    }

    public static int blue(int argb) {
        return argb & 0xFF;
    }

    public static float alphaF(int argb) {
        return alpha(argb) / 255.0f;
    }

    public static float redF(int argb) {
        return red(argb) / 255.0f;
    }

    public static float greenF(int argb) {
        return green(argb) / 255.0f;
    }

    public static float blueF(int argb) {
        return blue(argb) / 255.0f;
    }

    public static int withAlpha(int argb, int alpha) {
        return ((clampInt(alpha, 0, 255) & 0xFF) << 24) | (argb & 0x00FFFFFF);
    }

    public static int withAlphaF(int argb, float alpha01) {
        return withAlpha(argb, Math.round(clamp(alpha01, 0.0f, 1.0f) * 255.0f));
    }

    public static int mulAlpha(int argb, float factor) {
        int a = Math.round(alpha(argb) * clamp(factor, 0.0f, 1.0f));
        return withAlpha(argb, a);
    }

    public static float clamp(float value, float min, float max) {
        if (Float.isNaN(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    public static double clampDouble(double value, double min, double max) {
        if (Double.isNaN(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    public static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static float lerp(float a, float b, float t) {
        float clamped = clamp(t, 0.0f, 1.0f);
        return a + (b - a) * clamped;
    }

    /**
     * Frame-rate independent exponential smoothing factor: 1 - exp(-speed * dt).
     */
    public static float dampFactor(float speed, float dt) {
        if (dt <= 0.0f) {
            return 0.0f;
        }
        if (speed <= 0.0f) {
            return 1.0f;
        }
        return clamp(1.0f - (float) Math.exp(-speed * dt), 0.0f, 1.0f);
    }

    public static float damp(float current, float target, float speed, float dt) {
        return lerp(current, target, dampFactor(speed, dt));
    }

    public static int lerpArgb(int a, int b, float t) {
        float clamped = clamp(t, 0.0f, 1.0f);
        if (clamped <= 0.0f) {
            return a;
        }
        if (clamped >= 1.0f) {
            return b;
        }
        int alpha = Math.round(alpha(a) + (alpha(b) - alpha(a)) * clamped);
        int red = Math.round(red(a) + (red(b) - red(a)) * clamped);
        int green = Math.round(green(a) + (green(b) - green(a)) * clamped);
        int blue = Math.round(blue(a) + (blue(b) - blue(a)) * clamped);
        return argb(alpha, red, green, blue);
    }

    /**
     * Converts packed ARGB to HSV array: [hue (0..360), saturation (0..1), value (0..1)].
     */
    public static float[] argbToHsv(int argb) {
        float r = redF(argb);
        float g = greenF(argb);
        float b = blueF(argb);

        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float delta = max - min;

        float h;
        if (delta == 0.0f) {
            h = 0.0f;
        } else if (max == r) {
            h = 60.0f * (((g - b) / delta) % 6.0f);
        } else if (max == g) {
            h = 60.0f * (((b - r) / delta) + 2.0f);
        } else {
            h = 60.0f * (((r - g) / delta) + 4.0f);
        }
        if (h < 0.0f) {
            h += 360.0f;
        }

        float s = (max == 0.0f) ? 0.0f : (delta / max);
        float v = max;
        return new float[]{h, s, v};
    }

    /**
     * Converts HSV (hue in degrees, saturation 0..1, value 0..1) to opaque ARGB.
     */
    public static int hsvToArgb(float h, float s, float v) {
        return hsvToArgb(h, s, v, 255);
    }

    /**
     * Converts HSV (hue in degrees, saturation 0..1, value 0..1) and alpha (0..255) to packed ARGB.
     */
    public static int hsvToArgb(float h, float s, float v, int alpha) {
        float sat = clamp(s, 0.0f, 1.0f);
        float val = clamp(v, 0.0f, 1.0f);
        float hue = ((h % 360.0f) + 360.0f) % 360.0f;

        float c = val * sat;
        float x = c * (1.0f - Math.abs(((hue / 60.0f) % 2.0f) - 1.0f));
        float m = val - c;

        float rPrime;
        float gPrime;
        float bPrime;
        if (hue < 60.0f) {
            rPrime = c; gPrime = x; bPrime = 0.0f;
        } else if (hue < 120.0f) {
            rPrime = x; gPrime = c; bPrime = 0.0f;
        } else if (hue < 180.0f) {
            rPrime = 0.0f; gPrime = c; bPrime = x;
        } else if (hue < 240.0f) {
            rPrime = 0.0f; gPrime = x; bPrime = c;
        } else if (hue < 300.0f) {
            rPrime = x; gPrime = 0.0f; bPrime = c;
        } else {
            rPrime = c; gPrime = 0.0f; bPrime = x;
        }

        int r = Math.round((rPrime + m) * 255.0f);
        int g = Math.round((gPrime + m) * 255.0f);
        int b = Math.round((bPrime + m) * 255.0f);
        return argb(alpha, r, g, b);
    }

    public static String toHexRgb(int argb) {
        return String.format("#%06X", argb & 0x00FFFFFF);
    }

    public static String toHexArgb(int argb) {
        return String.format("#%08X", argb);
    }

    /**
     * Parses #RRGGBB, RRGGBB, #AARRGGBB, or AARRGGBB strings, returning {@code fallback} on failure.
     */
    public static int parseHex(String hex, int fallback) {
        if (hex == null) {
            return fallback;
        }
        String clean = hex.trim();
        if (clean.startsWith("#")) {
            clean = clean.substring(1);
        } else if (clean.startsWith("0x") || clean.startsWith("0X")) {
            clean = clean.substring(2);
        }
        try {
            if (clean.length() == 6) {
                int rgb = Integer.parseUnsignedInt(clean, 16);
                return 0xFF000000 | rgb;
            }
            if (clean.length() == 8) {
                return Integer.parseUnsignedInt(clean, 16);
            }
        } catch (NumberFormatException ignored) {
            // Fall through to fallback
        }
        return fallback;
    }

    /**
     * Relative luminance in [0, 1] per sRGB luma coefficients.
     */
    public static float relativeLuminance(int argb) {
        return 0.2126f * redF(argb) + 0.7152f * greenF(argb) + 0.0722f * blueF(argb);
    }

    /**
     * Alpha-composites {@code src} over {@code dst} (standard Porter-Duff source-over).
     */
    public static int blendOver(int dst, int src) {
        float sa = alphaF(src);
        float da = alphaF(dst);
        float outA = sa + da * (1.0f - sa);
        if (outA <= 0.0f) {
            return 0;
        }
        float r = (redF(src) * sa + redF(dst) * da * (1.0f - sa)) / outA;
        float g = (greenF(src) * sa + greenF(dst) * da * (1.0f - sa)) / outA;
        float b = (blueF(src) * sa + blueF(dst) * da * (1.0f - sa)) / outA;
        return argb(
            Math.round(outA * 255.0f),
            Math.round(r * 255.0f),
            Math.round(g * 255.0f),
            Math.round(b * 255.0f)
        );
    }
}
