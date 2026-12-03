package dev.cpuc.modules.qol;

import java.util.Objects;

/**
 * Immutable 3D waypoint data model persisted to {@code config/cpuc/waypoints.json}.
 */
public record Waypoint(
    String id,
    String name,
    String dimension,
    double x,
    double y,
    double z,
    int color,
    boolean isDeathMarker,
    boolean enabled
) {
    public static final String DEATH_MARKER_ID = "death_marker";
    public static final int DEFAULT_COLOR = 0xFF38BDF8;
    public static final int DEATH_MARKER_COLOR = 0xFFF43F5E;

    public Waypoint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(dimension, "dimension");
        if (id.isBlank()) {
            throw new IllegalArgumentException("Waypoint id must not be blank");
        }
        if (name.isBlank()) {
            name = isDeathMarker ? "Death" : "Waypoint";
        }
    }

    public Waypoint(String id, String name, String dimension, double x, double y, double z, int color, boolean isDeathMarker) {
        this(id, name, dimension, x, y, z, color, isDeathMarker, true);
    }

    public static Waypoint deathMarker(String dimension, double x, double y, double z) {
        return new Waypoint(DEATH_MARKER_ID, "Death", dimension, x, y, z, DEATH_MARKER_COLOR, true, true);
    }

    public Waypoint withEnabled(boolean nextEnabled) {
        return new Waypoint(id, name, dimension, x, y, z, color, isDeathMarker, nextEnabled);
    }

    public double distanceTo(double px, double py, double pz) {
        double dx = x - px;
        double dy = y - py;
        double dz = z - pz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public String formatPillLabel(double distanceMeters, boolean showDistance) {
        String prefix = isDeathMarker ? "☠ " : "";
        if (!showDistance) {
            return prefix + name;
        }
        return prefix + name + " • " + Math.round(distanceMeters) + "m";
    }
}
