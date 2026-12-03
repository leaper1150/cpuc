package dev.cpuc.modules.qol;

/**
 * Pure-Java 3D-to-2D perspective projection engine matching Minecraft 26.2's exact
 * {@code Camera.setRotation(yRot, xRot)} basis conventions:
 * <ul>
 *   <li>{@code yRot = 0°} faces South ({@code +Z}), {@code +90°} West ({@code -X}),
 *       {@code 180°} North ({@code -Z}), {@code -90°} East ({@code +X})</li>
 *   <li>{@code xRot = +90°} looks straight down ({@code -Y}), {@code -90°} straight up ({@code +Y})</li>
 *   <li>Screen origin {@code (0, 0)} is top-left, {@code (screenW, screenH)} is bottom-right</li>
 * </ul>
 * Completely free of OpenGL/Minecraft runtime dependencies so it is 100% unit-testable headlessly.
 */
public final class WaypointProjector {
    private static final double MIN_DEPTH = 0.05;
    private static final double DEG_TO_RAD = Math.PI / 180.0;

    private WaypointProjector() {
    }

    /**
     * Result of projecting a 3D world point onto a 2D viewport.
     *
     * @param screenX      projected GUI X coordinate in pixels
     * @param screenY      projected GUI Y coordinate in pixels
     * @param distance     3D Euclidean distance from camera to target in meters (blocks)
     * @param inFront      {@code true} when target lies strictly in front of the camera near plane
     * @param onScreen     {@code true} when target is in front and within viewport bounds
     * @param clamped      {@code true} when coordinates were clamped to viewport edges
     */
    public record Projection(
        float screenX,
        float screenY,
        double distance,
        boolean inFront,
        boolean onScreen,
        boolean clamped
    ) {
        public boolean isVisible() {
            return inFront && onScreen;
        }
    }

    /**
     * Projects a 3D world position {@code (targetX, targetY, targetZ)} into 2D GUI screen coordinates.
     */
    public static Projection project(
        double camX, double camY, double camZ,
        float yawDeg, float pitchDeg,
        double verticalFovDeg,
        int screenWidth, int screenHeight,
        double targetX, double targetY, double targetZ,
        boolean clampToEdge,
        float edgeMarginPx
    ) {
        double dx = targetX - camX;
        double dy = targetY - camY;
        double dz = targetZ - camZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (screenWidth <= 0 || screenHeight <= 0 || verticalFovDeg <= 1.0 || verticalFovDeg >= 179.0) {
            return new Projection(0.0f, 0.0f, distance, false, false, false);
        }

        // Compute orthonormal camera basis matching MC 26.2 Camera.setRotation(yRot, xRot):
        // rotation = R_y(PI - yaw) * R_x(-pitch)
        // Applied to FORWARDS=(0,0,-1), UP=(0,1,0), RIGHT=(+1,0,0) = -LEFT
        double yawRad = yawDeg * DEG_TO_RAD;
        double pitchRad = pitchDeg * DEG_TO_RAD;
        double sinY = Math.sin(yawRad);
        double cosY = Math.cos(yawRad);
        double sinP = Math.sin(pitchRad);
        double cosP = Math.cos(pitchRad);

        // Forward vector: (-sin(yaw)*cos(pitch), -sin(pitch), cos(yaw)*cos(pitch))
        double fwdX = -sinY * cosP;
        double fwdY = -sinP;
        double fwdZ = cosY * cosP;

        // Right vector (horizontal cross product, roll = 0): (-cos(yaw), 0, -sin(yaw))
        double rightX = -cosY;
        double rightY = 0.0;
        double rightZ = -sinY;

        // Up vector = right x forward (ensures right-handed screen +Y = up):
        // (-sin(yaw)*sin(pitch), cos(pitch), cos(yaw)*sin(pitch))
        double upX = -sinY * sinP;
        double upY = cosP;
        double upZ = cosY * sinP;

        // Transform world delta into camera basis
        double viewForward = dx * fwdX + dy * fwdY + dz * fwdZ;
        double viewRight = dx * rightX + dy * rightY + dz * rightZ;
        double viewUp = dx * upX + dy * upY + dz * upZ;

        boolean inFront = viewForward > MIN_DEPTH;
        double aspect = (double) screenWidth / (double) screenHeight;
        double tanHalfFovY = Math.tan(verticalFovDeg * 0.5 * DEG_TO_RAD);
        double tanHalfFovX = tanHalfFovY * aspect;

        double depth = inFront ? viewForward : Math.max(MIN_DEPTH, -viewForward);
        double ndcX = viewRight / (depth * tanHalfFovX);
        double ndcY = viewUp / (depth * tanHalfFovY);

        if (!inFront) {
            // Flip behind-camera direction onto screen perimeter so edge-clamp points toward it
            ndcX = -ndcX;
            ndcY = -ndcY;
            double maxAbs = Math.max(Math.abs(ndcX), Math.abs(ndcY));
            if (maxAbs < 1.0e-5) {
                ndcX = 0.0;
                ndcY = -2.0;
            } else {
                ndcX = (ndcX / maxAbs) * 1.5;
                ndcY = (ndcY / maxAbs) * 1.5;
            }
        }

        double rawScreenX = (ndcX + 1.0) * 0.5 * screenWidth;
        double rawScreenY = (1.0 - ndcY) * 0.5 * screenHeight;

        boolean onScreen = inFront
            && rawScreenX >= 0.0 && rawScreenX <= screenWidth
            && rawScreenY >= 0.0 && rawScreenY <= screenHeight;

        if (clampToEdge && (!onScreen || !inFront)) {
            float margin = Math.max(0.0f, Math.min(edgeMarginPx, Math.min(screenWidth, screenHeight) * 0.45f));
            double cx = screenWidth * 0.5;
            double cy = screenHeight * 0.5;
            double vx = rawScreenX - cx;
            double vy = rawScreenY - cy;
            double halfW = Math.max(1.0, cx - margin);
            double halfH = Math.max(1.0, cy - margin);
            double scale = Math.max(Math.abs(vx) / halfW, Math.abs(vy) / halfH);
            if (scale > 1.0) {
                vx /= scale;
                vy /= scale;
            }
            float clampedX = (float) Math.max(margin, Math.min(screenWidth - margin, cx + vx));
            float clampedY = (float) Math.max(margin, Math.min(screenHeight - margin, cy + vy));
            return new Projection(clampedX, clampedY, distance, inFront, false, true);
        }

        return new Projection((float) rawScreenX, (float) rawScreenY, distance, inFront, onScreen, false);
    }

    /**
     * Convenience overload without edge clamping.
     */
    public static Projection project(
        double camX, double camY, double camZ,
        float yawDeg, float pitchDeg,
        double verticalFovDeg,
        int screenWidth, int screenHeight,
        double targetX, double targetY, double targetZ
    ) {
        return project(
            camX, camY, camZ,
            yawDeg, pitchDeg,
            verticalFovDeg,
            screenWidth, screenHeight,
            targetX, targetY, targetZ,
            false, 0.0f
        );
    }
}
