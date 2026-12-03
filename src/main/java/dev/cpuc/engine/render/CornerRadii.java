package dev.cpuc.engine.render;

/**
 * Per-corner SDF border radii in GUI pixels: {@code vec4(topLeft, topRight, bottomRight, bottomLeft)}.
 * Supports HUD Magnetic Snap Corner Merging where docked edges square off flush into seamless joints.
 */
public record CornerRadii(
        float topLeft,
        float topRight,
        float bottomRight,
        float bottomLeft
) {
    public static final CornerRadii ZERO = new CornerRadii(0.0f, 0.0f, 0.0f, 0.0f);

    public CornerRadii {
        topLeft = Math.max(0.0f, topLeft);
        topRight = Math.max(0.0f, topRight);
        bottomRight = Math.max(0.0f, bottomRight);
        bottomLeft = Math.max(0.0f, bottomLeft);
    }

    public static CornerRadii uniform(float radius) {
        float r = Math.max(0.0f, radius);
        return new CornerRadii(r, r, r, r);
    }

    /**
     * Computes merged corner radii for HUD Magnetic Snap Corner Merging.
     * Any corner touching a docked edge is squared off to {@code 0.0f}.
     */
    public static CornerRadii merged(float baseRadius, boolean dockTop, boolean dockRight, boolean dockBottom, boolean dockLeft) {
        float r = Math.max(0.0f, baseRadius);
        return new CornerRadii(
                (dockTop || dockLeft) ? 0.0f : r,
                (dockTop || dockRight) ? 0.0f : r,
                (dockBottom || dockRight) ? 0.0f : r,
                (dockBottom || dockLeft) ? 0.0f : r
        );
    }

    public static CornerRadii topOnly(float radius) {
        float r = Math.max(0.0f, radius);
        return new CornerRadii(r, r, 0.0f, 0.0f);
    }

    public static CornerRadii bottomOnly(float radius) {
        float r = Math.max(0.0f, radius);
        return new CornerRadii(0.0f, 0.0f, r, r);
    }

    public static CornerRadii leftOnly(float radius) {
        float r = Math.max(0.0f, radius);
        return new CornerRadii(r, 0.0f, 0.0f, r);
    }

    public static CornerRadii rightOnly(float radius) {
        float r = Math.max(0.0f, radius);
        return new CornerRadii(0.0f, r, r, 0.0f);
    }

    public static CornerRadii pill(float height) {
        return uniform(Math.max(0.0f, height * 0.5f));
    }
}
