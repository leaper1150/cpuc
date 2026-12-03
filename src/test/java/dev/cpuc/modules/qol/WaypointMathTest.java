package dev.cpuc.modules.qol;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-Java unit tests for {@link WaypointProjector} 3D-to-2D projection math
 * and {@link WaypointsModule} persistence &amp; Death Marker lifecycle.
 */
class WaypointMathTest {

    @Test
    void projectsPointDirectlyAheadToExactScreenCenter() {
        // Facing South (+Z): yaw = 0, pitch = 0
        WaypointProjector.Projection p = WaypointProjector.project(
            0.0, 64.0, 0.0,
            0.0f, 0.0f,
            70.0,
            1920, 1080,
            0.0, 64.0, 50.0
        );

        assertTrue(p.inFront());
        assertTrue(p.onScreen());
        assertTrue(p.isVisible());
        assertFalse(p.clamped());
        assertEquals(960.0f, p.screenX(), 0.05f);
        assertEquals(540.0f, p.screenY(), 0.05f);
        assertEquals(50.0, p.distance(), 1.0e-6);
    }

    @Test
    void alignsCardinalYawOrientationsWithMinecraftConvention() {
        // Yaw +90 = West (-X)
        WaypointProjector.Projection west = WaypointProjector.project(
            0.0, 0.0, 0.0, 90.0f, 0.0f, 70.0, 1000, 500, -25.0, 0.0, 0.0
        );
        assertTrue(west.isVisible());
        assertEquals(500.0f, west.screenX(), 0.05f);
        assertEquals(250.0f, west.screenY(), 0.05f);

        // Yaw 180 = North (-Z)
        WaypointProjector.Projection north = WaypointProjector.project(
            0.0, 0.0, 0.0, 180.0f, 0.0f, 70.0, 1000, 500, 0.0, 0.0, -40.0
        );
        assertTrue(north.isVisible());
        assertEquals(500.0f, north.screenX(), 0.05f);
        assertEquals(250.0f, north.screenY(), 0.05f);

        // Yaw -90 = East (+X)
        WaypointProjector.Projection east = WaypointProjector.project(
            0.0, 0.0, 0.0, -90.0f, 0.0f, 70.0, 1000, 500, 30.0, 0.0, 0.0
        );
        assertTrue(east.isVisible());
        assertEquals(500.0f, east.screenX(), 0.05f);
        assertEquals(250.0f, east.screenY(), 0.05f);
    }

    @Test
    void respectsLeftRightAndUpDownScreenAxes() {
        // Facing South (+Z): West (-X) is RIGHT on screen, East (+X) is LEFT on screen
        WaypointProjector.Projection rightTarget = WaypointProjector.project(
            0.0, 64.0, 0.0, 0.0f, 0.0f, 90.0, 1000, 1000, -10.0, 64.0, 20.0
        );
        assertTrue(rightTarget.isVisible());
        assertTrue(rightTarget.screenX() > 500.0f, "West (-X) must project to right half when facing South (+Z)");
        // At 90° FOV and 1:1 aspect, tan(45°)=1, ndcX = 10/20 = +0.5 -> screenX = 750
        assertEquals(750.0f, rightTarget.screenX(), 0.05f);
        assertEquals(500.0f, rightTarget.screenY(), 0.05f);

        // Point above horizon projects to upper half (screenY < centerY)
        WaypointProjector.Projection upperTarget = WaypointProjector.project(
            0.0, 64.0, 0.0, 0.0f, 0.0f, 90.0, 1000, 1000, 0.0, 74.0, 20.0
        );
        assertTrue(upperTarget.isVisible());
        // ndcY = +10/20 = +0.5 -> screenY = (1 - 0.5) * 500 = 250
        assertEquals(250.0f, upperTarget.screenY(), 0.05f);

        // Looking straight down 45° toward South (+Z): point at (0, -20, +20) lands dead center
        WaypointProjector.Projection pitched = WaypointProjector.project(
            0.0, 0.0, 0.0, 0.0f, 45.0f, 70.0, 1280, 720, 0.0, -20.0, 20.0
        );
        assertTrue(pitched.isVisible());
        assertEquals(640.0f, pitched.screenX(), 0.05f);
        assertEquals(360.0f, pitched.screenY(), 0.05f);
    }

    @Test
    void rejectsBehindCameraAndClampsWhenRequested() {
        WaypointProjector.Projection behind = WaypointProjector.project(
            0.0, 64.0, 0.0, 0.0f, 0.0f, 70.0, 1920, 1080, 0.0, 64.0, -30.0
        );
        assertFalse(behind.inFront());
        assertFalse(behind.isVisible());
        assertFalse(behind.clamped());

        WaypointProjector.Projection clamped = WaypointProjector.project(
            0.0, 64.0, 0.0, 0.0f, 0.0f, 70.0, 1920, 1080, 0.0, 64.0, -30.0, true, 24.0f
        );
        assertFalse(clamped.inFront());
        assertTrue(clamped.clamped());
        assertTrue(clamped.screenX() >= 24.0f && clamped.screenX() <= 1920.0f - 24.0f);
        assertTrue(clamped.screenY() >= 24.0f && clamped.screenY() <= 1080.0f - 24.0f);
    }

    @Test
    void persistsWaypointsAndUpdatesDeathMarker(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("waypoints.json");
        WaypointsModule module = new WaypointsModule(file);

        Waypoint home = module.createWaypoint("Home", "minecraft:overworld", 120.5, 65.0, -88.25, 0xFF38BDF8);
        Waypoint death = module.updateDeathMarker("minecraft:the_end", 12.0, 70.0, 44.0);

        assertEquals("Home • 142m", home.formatPillLabel(142.3, true));
        assertEquals("☠ Death • 84m", death.formatPillLabel(83.6, true));
        assertTrue(death.isDeathMarker());
        assertEquals(Waypoint.DEATH_MARKER_COLOR, death.color());

        // Reload into fresh module instance from disk
        WaypointsModule reloaded = new WaypointsModule(file);
        assertEquals(2, reloaded.getAllWaypoints().size());
        assertEquals(1, reloaded.getWaypointsForDimension("minecraft:overworld").size());
        assertEquals(1, reloaded.getWaypointsForDimension("minecraft:the_end").size());
        assertEquals("Home", reloaded.getWaypointsForDimension("minecraft:overworld").getFirst().name());
        assertTrue(reloaded.getWaypointsForDimension("minecraft:the_end").getFirst().isDeathMarker());

        // Updating death marker replaces the single death_marker entry cleanly
        reloaded.updateDeathMarker("minecraft:overworld", -5.0, 64.0, 10.0);
        assertEquals(2, reloaded.getAllWaypoints().size());
        assertEquals(2, reloaded.getWaypointsForDimension("minecraft:overworld").size());
    }
}
