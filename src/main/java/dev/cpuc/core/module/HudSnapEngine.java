package dev.cpuc.core.module;

import dev.cpuc.core.theme.ColorMath;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure-math Figma-style magnetic snapping and Magnetic Snap Corner Merging solver for CPUC's HUD Editor.
 * Zero OpenGL/Minecraft runtime dependencies so all layout geometry is 100% unit-testable.
 */
public final class HudSnapEngine {
    public static final float SNAP_THRESHOLD = 6.0f;
    public static final float SCREEN_MARGIN = 8.0f;
    public static final float DEFAULT_DOCK_TOLERANCE = 1.5f;
    private static final float MIN_DOCK_OVERLAP = 4.0f;

    private HudSnapEngine() {
    }

    /**
     * Screen-space axis-aligned rectangle representing a HUD widget.
     */
    public record HudRect(String id, float x, float y, float width, float height) {
        public HudRect {
            Objects.requireNonNull(id, "id");
            width = Math.max(0.0f, width);
            height = Math.max(0.0f, height);
        }

        public float left() {
            return x;
        }

        public float right() {
            return x + width;
        }

        public float top() {
            return y;
        }

        public float bottom() {
            return y + height;
        }

        public float centerX() {
            return x + width * 0.5f;
        }

        public float centerY() {
            return y + height * 0.5f;
        }

        public HudRect withPosition(float newX, float newY) {
            return new HudRect(id, newX, newY, width, height);
        }
    }

    /**
     * Glowing alignment guide segment emitted when a widget snaps to a screen or sibling line.
     */
    public record SnapGuide(float x1, float y1, float x2, float y2, boolean isCenterGuide) {
        public boolean isVertical() {
            return Math.abs(x1 - x2) < 0.001f;
        }

        public boolean isHorizontal() {
            return Math.abs(y1 - y2) < 0.001f;
        }
    }

    /**
     * Resulting snapped position and active alignment guides.
     */
    public record SnapResult(float snappedX, float snappedY, List<SnapGuide> guides) {
        public SnapResult {
            guides = List.copyOf(guides);
        }
    }

    /**
     * Flush-docked edge state for a HUD widget. Touching corners merge to 0px radius and
     * shared boundaries collapse double borders into a single hairline divider.
     */
    public record DockState(boolean dockedTop, boolean dockedRight, boolean dockedBottom, boolean dockedLeft) {
        public static final DockState NONE = new DockState(false, false, false, false);

        public boolean isAnyDocked() {
            return dockedTop || dockedRight || dockedBottom || dockedLeft;
        }

        /**
         * Returns corner radii in clockwise order: [topLeft, topRight, bottomRight, bottomLeft].
         * Any corner touching a flush-docked edge becomes 0px so adjacent widgets fuse cleanly.
         */
        public float[] resolveCornerRadii(float baseRadius) {
            float r = Math.max(0.0f, baseRadius);
            return new float[]{
                (dockedTop || dockedLeft) ? 0.0f : r,
                (dockedTop || dockedRight) ? 0.0f : r,
                (dockedBottom || dockedRight) ? 0.0f : r,
                (dockedBottom || dockedLeft) ? 0.0f : r
            };
        }

        /**
         * Border deduplication rules: draw right/bottom borders normally, and omit top/left borders
         * when flush-docked so touching neighbors produce exactly one hairline divider instead of two.
         */
        public boolean shouldDrawTopBorder() {
            return !dockedTop;
        }

        public boolean shouldDrawLeftBorder() {
            return !dockedLeft;
        }

        public boolean shouldDrawRightBorder() {
            return true;
        }

        public boolean shouldDrawBottomBorder() {
            return true;
        }
    }

    public static float[] clampToScreen(float x, float y, float width, float height, int screenW, int screenH) {
        float maxX = Math.max(0.0f, screenW - width);
        float maxY = Math.max(0.0f, screenH - height);
        return new float[]{
            ColorMath.clamp(x, 0.0f, maxX),
            ColorMath.clamp(y, 0.0f, maxY)
        };
    }

    public static SnapResult snap(HudRect dragged, List<HudRect> siblings, int screenW, int screenH) {
        return snap(dragged, siblings, screenW, screenH, SNAP_THRESHOLD);
    }

    /**
     * Snaps {@code dragged} to screen center, thirds, margins, and sibling alignment / flush-docking edges
     * within {@code threshold} pixels, returning clamped coordinates and alignment guides.
     */
    public static SnapResult snap(
        HudRect dragged,
        List<HudRect> siblings,
        int screenW,
        int screenH,
        float threshold
    ) {
        Objects.requireNonNull(dragged, "dragged");
        List<HudRect> others = siblings == null ? List.of() : siblings;
        float thresh = Math.max(0.0f, threshold);

        float w = dragged.width();
        float h = dragged.height();

        // Collect X snap candidates
        AxisSnap bestX = findBestXSnap(dragged, others, screenW, screenH, thresh);
        float snappedX = bestX != null ? bestX.snappedCoord : dragged.x();

        // Collect Y snap candidates
        AxisSnap bestY = findBestYSnap(dragged, others, screenW, screenH, thresh);
        float snappedY = bestY != null ? bestY.snappedCoord : dragged.y();

        // Clamp final coordinates inside the screen viewport
        float[] clamped = clampToScreen(snappedX, snappedY, w, h, screenW, screenH);
        boolean xClamped = Math.abs(clamped[0] - snappedX) > 0.001f;
        boolean yClamped = Math.abs(clamped[1] - snappedY) > 0.001f;
        snappedX = clamped[0];
        snappedY = clamped[1];

        // Build guide lines anchored to the final snapped rect
        HudRect finalRect = dragged.withPosition(snappedX, snappedY);
        List<SnapGuide> guides = new ArrayList<>();

        if (bestX != null && !xClamped) {
            if (bestX.isScreenGuide) {
                guides.add(new SnapGuide(bestX.guideLine, 0.0f, bestX.guideLine, screenH, bestX.isCenterGuide));
            } else {
                float minY = Math.min(finalRect.top(), bestX.sibling.top());
                float maxY = Math.max(finalRect.bottom(), bestX.sibling.bottom());
                guides.add(new SnapGuide(bestX.guideLine, minY, bestX.guideLine, maxY, bestX.isCenterGuide));
            }
        }

        if (bestY != null && !yClamped) {
            if (bestY.isScreenGuide) {
                guides.add(new SnapGuide(0.0f, bestY.guideLine, screenW, bestY.guideLine, bestY.isCenterGuide));
            } else {
                float minX = Math.min(finalRect.left(), bestY.sibling.left());
                float maxX = Math.max(finalRect.right(), bestY.sibling.right());
                guides.add(new SnapGuide(minX, bestY.guideLine, maxX, bestY.guideLine, bestY.isCenterGuide));
            }
        }

        return new SnapResult(snappedX, snappedY, guides);
    }

    private static AxisSnap findBestXSnap(
        HudRect dragged,
        List<HudRect> siblings,
        int screenW,
        int screenH,
        float threshold
    ) {
        AxisSnap best = null;
        float w = dragged.width();

        float[] screenTargets = {
            0.0f,
            SCREEN_MARGIN,
            screenW / 3.0f,
            screenW * 0.5f,
            (2.0f * screenW) / 3.0f,
            Math.max(0.0f, screenW - SCREEN_MARGIN),
            (float) screenW
        };
        boolean[] screenIsCenter = {
            false, false, false, true, false, false, false
        };

        for (int i = 0; i < screenTargets.length; i++) {
            float target = screenTargets[i];
            boolean center = screenIsCenter[i];
            // Dragged left edge -> target
            best = pickCloser(best, dragged.left(), target, target, target, true, false, null, threshold);
            // Dragged center -> target (only for center & thirds)
            if (center || i == 2 || i == 4) {
                best = pickCloser(best, dragged.centerX(), target, target - w * 0.5f, target, true, center, null, threshold);
            }
            // Dragged right edge -> target
            best = pickCloser(best, dragged.right(), target, target - w, target, true, false, null, threshold);
        }

        for (HudRect sibling : siblings) {
            if (sibling.id().equals(dragged.id())) {
                continue;
            }
            // Flush-docking: dragged left == sibling right, dragged right == sibling left
            best = pickCloser(best, dragged.left(), sibling.right(), sibling.right(), sibling.right(), false, false, sibling, threshold);
            best = pickCloser(best, dragged.right(), sibling.left(), sibling.left() - w, sibling.left(), false, false, sibling, threshold);
            // Edge & center alignment
            best = pickCloser(best, dragged.left(), sibling.left(), sibling.left(), sibling.left(), false, false, sibling, threshold);
            best = pickCloser(best, dragged.right(), sibling.right(), sibling.right() - w, sibling.right(), false, false, sibling, threshold);
            best = pickCloser(best, dragged.centerX(), sibling.centerX(), sibling.centerX() - w * 0.5f, sibling.centerX(), false, true, sibling, threshold);
        }

        return best;
    }

    private static AxisSnap findBestYSnap(
        HudRect dragged,
        List<HudRect> siblings,
        int screenW,
        int screenH,
        float threshold
    ) {
        AxisSnap best = null;
        float h = dragged.height();

        float[] screenTargets = {
            0.0f,
            SCREEN_MARGIN,
            screenH / 3.0f,
            screenH * 0.5f,
            (2.0f * screenH) / 3.0f,
            Math.max(0.0f, screenH - SCREEN_MARGIN),
            (float) screenH
        };
        boolean[] screenIsCenter = {
            false, false, false, true, false, false, false
        };

        for (int i = 0; i < screenTargets.length; i++) {
            float target = screenTargets[i];
            boolean center = screenIsCenter[i];
            // Dragged top edge -> target
            best = pickCloser(best, dragged.top(), target, target, target, true, false, null, threshold);
            // Dragged center -> target (center & thirds)
            if (center || i == 2 || i == 4) {
                best = pickCloser(best, dragged.centerY(), target, target - h * 0.5f, target, true, center, null, threshold);
            }
            // Dragged bottom edge -> target
            best = pickCloser(best, dragged.bottom(), target, target - h, target, true, false, null, threshold);
        }

        for (HudRect sibling : siblings) {
            if (sibling.id().equals(dragged.id())) {
                continue;
            }
            // Flush-docking: dragged top == sibling bottom, dragged bottom == sibling top
            best = pickCloser(best, dragged.top(), sibling.bottom(), sibling.bottom(), sibling.bottom(), false, false, sibling, threshold);
            best = pickCloser(best, dragged.bottom(), sibling.top(), sibling.top() - h, sibling.top(), false, false, sibling, threshold);
            // Edge & center alignment
            best = pickCloser(best, dragged.top(), sibling.top(), sibling.top(), sibling.top(), false, false, sibling, threshold);
            best = pickCloser(best, dragged.bottom(), sibling.bottom(), sibling.bottom() - h, sibling.bottom(), false, false, sibling, threshold);
            best = pickCloser(best, dragged.centerY(), sibling.centerY(), sibling.centerY() - h * 0.5f, sibling.centerY(), false, true, sibling, threshold);
        }

        return best;
    }

    private static AxisSnap pickCloser(
        AxisSnap current,
        float edgePos,
        float targetPos,
        float candidateOrigin,
        float guideLine,
        boolean isScreenGuide,
        boolean isCenterGuide,
        HudRect sibling,
        float threshold
    ) {
        float dist = Math.abs(edgePos - targetPos);
        if (dist > threshold) {
            return current;
        }
        if (current == null || dist < current.distance - 0.0001f) {
            return new AxisSnap(dist, candidateOrigin, guideLine, isScreenGuide, isCenterGuide, sibling);
        }
        // Tie-breaker: prefer center guide over generic guide, or sibling flush-dock over distant guide
        if (Math.abs(dist - current.distance) <= 0.0001f && isCenterGuide && !current.isCenterGuide) {
            return new AxisSnap(dist, candidateOrigin, guideLine, isScreenGuide, true, sibling);
        }
        return current;
    }

    /**
     * Computes flush-docked edge states for every widget in {@code rects}.
     * Two widgets are flush-docked along a shared boundary if their opposing edges lie within
     * {@code tolerance} pixels AND they share meaningful overlap along the perpendicular axis.
     */
    public static Map<String, DockState> computeMergedDockStates(List<HudRect> rects, float tolerance) {
        if (rects == null || rects.isEmpty()) {
            return Collections.emptyMap();
        }
        float tol = Math.max(0.0f, tolerance);
        Map<String, DockState> result = new LinkedHashMap<>(rects.size());

        for (int i = 0; i < rects.size(); i++) {
            HudRect a = rects.get(i);
            boolean top = false;
            boolean right = false;
            boolean bottom = false;
            boolean left = false;

            for (int j = 0; j < rects.size(); j++) {
                if (i == j) {
                    continue;
                }
                HudRect b = rects.get(j);

                float horizOverlap = Math.min(a.right(), b.right()) - Math.max(a.left(), b.left());
                float minWidth = Math.min(a.width(), b.width());
                float requiredHoriz = Math.min(MIN_DOCK_OVERLAP, minWidth * 0.25f);
                if (horizOverlap > requiredHoriz && horizOverlap > 0.0f) {
                    if (Math.abs(a.top() - b.bottom()) <= tol) {
                        top = true;
                    }
                    if (Math.abs(a.bottom() - b.top()) <= tol) {
                        bottom = true;
                    }
                }

                float vertOverlap = Math.min(a.bottom(), b.bottom()) - Math.max(a.top(), b.top());
                float minHeight = Math.min(a.height(), b.height());
                float requiredVert = Math.min(MIN_DOCK_OVERLAP, minHeight * 0.25f);
                if (vertOverlap > requiredVert && vertOverlap > 0.0f) {
                    if (Math.abs(a.left() - b.right()) <= tol) {
                        left = true;
                    }
                    if (Math.abs(a.right() - b.left()) <= tol) {
                        right = true;
                    }
                }
            }

            result.put(a.id(), new DockState(top, right, bottom, left));
        }

        return Collections.unmodifiableMap(result);
    }

    /**
     * Convenience helper that computes and pushes merged dock states onto all enabled {@link HudModule}s.
     */
    public static Map<String, DockState> applyMergedDockStates(
        List<HudModule> modules,
        int screenW,
        int screenH,
        float tolerance
    ) {
        List<HudRect> activeRects = new ArrayList<>();
        for (HudModule module : modules) {
            if (module.isEnabled()) {
                activeRects.add(module.toHudRect(screenW, screenH));
            } else {
                module.setDockState(DockState.NONE);
            }
        }
        Map<String, DockState> states = computeMergedDockStates(activeRects, tolerance);
        for (HudModule module : modules) {
            if (module.isEnabled()) {
                module.setDockState(states.getOrDefault(module.getId(), DockState.NONE));
            }
        }
        return states;
    }

    private record AxisSnap(
        float distance,
        float snappedCoord,
        float guideLine,
        boolean isScreenGuide,
        boolean isCenterGuide,
        HudRect sibling
    ) {
    }
}
