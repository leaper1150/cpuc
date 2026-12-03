package dev.cpuc.core.window;

import java.util.List;
import java.util.Objects;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVidMode;

/**
 * Clean GLFW window helper for seamless Borderless Fullscreen mode (undecorated monitor-bounds window
 * on the active monitor) with windowed-rect save/restore and optional {@code GLFW_RAW_MOUSE_MOTION}.
 * Designed for instant, lag-free alt-tabbing on Linux (Wayland & X11) and Windows.
 */
public final class BorderlessWindowManager {
    private static final int FALLBACK_WINDOW_X = 100;
    private static final int FALLBACK_WINDOW_Y = 100;
    private static final int FALLBACK_WINDOW_WIDTH = 1280;
    private static final int FALLBACK_WINDOW_HEIGHT = 720;

    private boolean borderlessActive;
    private WindowRect savedWindowedRect;

    public record WindowRect(int x, int y, int width, int height) {
        public WindowRect {
            width = Math.max(1, width);
            height = Math.max(1, height);
        }

        public int right() {
            return x + width;
        }

        public int bottom() {
            return y + height;
        }
    }

    public record MonitorRect(long handle, int x, int y, int width, int height, int refreshRate) {
        public int right() {
            return x + width;
        }

        public int bottom() {
            return y + height;
        }

        public long overlapArea(WindowRect window) {
            int ix = Math.max(0, Math.min(right(), window.right()) - Math.max(x, window.x()));
            int iy = Math.max(0, Math.min(bottom(), window.bottom()) - Math.max(y, window.y()));
            return (long) ix * (long) iy;
        }
    }

    public boolean isBorderlessActive() {
        return borderlessActive;
    }

    public WindowRect getSavedWindowedRect() {
        return savedWindowedRect;
    }

    public void setSavedWindowedRect(WindowRect rect) {
        this.savedWindowedRect = rect;
    }

    /**
     * Pure-math monitor selection: returns the monitor sharing the largest intersection area
     * with {@code window}, falling back to the first monitor in {@code monitors}.
     */
    public static MonitorRect findBestMonitor(WindowRect window, List<MonitorRect> monitors) {
        Objects.requireNonNull(window, "window");
        if (monitors == null || monitors.isEmpty()) {
            return null;
        }
        MonitorRect best = monitors.get(0);
        long bestArea = best.overlapArea(window);
        for (int i = 1; i < monitors.size(); i++) {
            MonitorRect candidate = monitors.get(i);
            long area = candidate.overlapArea(window);
            if (area > bestArea) {
                bestArea = area;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * Enables or disables Borderless Fullscreen mode for the given GLFW window handle.
     */
    public boolean setBorderlessEnabled(long windowHandle, boolean enabled) {
        if (windowHandle == 0L) {
            return false;
        }
        if (enabled) {
            return applyBorderless(windowHandle);
        } else {
            return restoreWindowed(windowHandle);
        }
    }

    public boolean toggleBorderless(long windowHandle) {
        return setBorderlessEnabled(windowHandle, !borderlessActive);
    }

    /**
     * Transitions the GLFW window into undecorated monitor-bounds Borderless Fullscreen on the
     * monitor currently containing the largest portion of the window.
     */
    public boolean applyBorderless(long windowHandle) {
        if (windowHandle == 0L) {
            return false;
        }
        boolean isWayland = isWaylandPlatform();

        // Save current windowed bounds before switching (only when currently in normal windowed mode)
        if (!borderlessActive && GLFW.glfwGetWindowMonitor(windowHandle) == 0L) {
            this.savedWindowedRect = captureCurrentWindowRect(windowHandle, isWayland);
        } else if (this.savedWindowedRect == null) {
            this.savedWindowedRect = new WindowRect(
                FALLBACK_WINDOW_X, FALLBACK_WINDOW_Y, FALLBACK_WINDOW_WIDTH, FALLBACK_WINDOW_HEIGHT
            );
        }

        MonitorRect targetMonitor = resolveTargetMonitor(windowHandle, isWayland);
        if (targetMonitor == null) {
            return false;
        }

        // Disable OS window chrome & auto-iconify for seamless alt-tabbing
        GLFW.glfwSetWindowAttrib(windowHandle, GLFW.GLFW_DECORATED, GLFW.GLFW_FALSE);
        GLFW.glfwSetWindowAttrib(windowHandle, GLFW.GLFW_AUTO_ICONIFY, GLFW.GLFW_FALSE);
        GLFW.glfwSetWindowAttrib(windowHandle, GLFW.GLFW_FLOATING, GLFW.GLFW_FALSE);

        if (isWayland) {
            // Wayland does not allow clients to set global window coordinates; detach exclusive fullscreen and size to monitor
            if (GLFW.glfwGetWindowMonitor(windowHandle) != 0L) {
                GLFW.glfwSetWindowMonitor(
                    windowHandle, 0L, 0, 0, targetMonitor.width(), targetMonitor.height(), GLFW.GLFW_DONT_CARE
                );
            } else {
                GLFW.glfwSetWindowSize(windowHandle, targetMonitor.width(), targetMonitor.height());
            }
        } else {
            // Detach exclusive fullscreen (if active) and place undecorated window exactly over target monitor bounds
            GLFW.glfwSetWindowMonitor(
                windowHandle,
                0L,
                targetMonitor.x(),
                targetMonitor.y(),
                targetMonitor.width(),
                targetMonitor.height(),
                GLFW.GLFW_DONT_CARE
            );
        }

        this.borderlessActive = true;
        applyRawMouseMotion(windowHandle, true);
        return true;
    }

    /**
     * Restores window decorations and saved windowed position/dimensions.
     */
    public boolean restoreWindowed(long windowHandle) {
        if (windowHandle == 0L) {
            return false;
        }
        boolean isWayland = isWaylandPlatform();
        WindowRect rect = this.savedWindowedRect != null
            ? this.savedWindowedRect
            : new WindowRect(FALLBACK_WINDOW_X, FALLBACK_WINDOW_Y, FALLBACK_WINDOW_WIDTH, FALLBACK_WINDOW_HEIGHT);

        GLFW.glfwSetWindowAttrib(windowHandle, GLFW.GLFW_DECORATED, GLFW.GLFW_TRUE);
        GLFW.glfwSetWindowAttrib(windowHandle, GLFW.GLFW_AUTO_ICONIFY, GLFW.GLFW_TRUE);

        if (isWayland) {
            if (GLFW.glfwGetWindowMonitor(windowHandle) != 0L) {
                GLFW.glfwSetWindowMonitor(windowHandle, 0L, 0, 0, rect.width(), rect.height(), GLFW.GLFW_DONT_CARE);
            } else {
                GLFW.glfwSetWindowSize(windowHandle, rect.width(), rect.height());
            }
        } else {
            GLFW.glfwSetWindowMonitor(
                windowHandle,
                0L,
                rect.x(),
                rect.y(),
                rect.width(),
                rect.height(),
                GLFW.GLFW_DONT_CARE
            );
        }

        this.borderlessActive = false;
        return true;
    }

    /**
     * Enables or disables {@code GLFW_RAW_MOUSE_MOTION} when supported by the host OS/display server.
     *
     * @return true if raw mouse motion is supported and was updated
     */
    public static boolean applyRawMouseMotion(long windowHandle, boolean enabled) {
        if (windowHandle == 0L) {
            return false;
        }
        if (!GLFW.glfwRawMouseMotionSupported()) {
            return false;
        }
        GLFW.glfwSetInputMode(windowHandle, GLFW.GLFW_RAW_MOUSE_MOTION, enabled ? GLFW.GLFW_TRUE : GLFW.GLFW_FALSE);
        return true;
    }

    private static boolean isWaylandPlatform() {
        try {
            return GLFW.glfwGetPlatform() == GLFW.GLFW_PLATFORM_WAYLAND;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static WindowRect captureCurrentWindowRect(long windowHandle, boolean isWayland) {
        int[] w = new int[1];
        int[] h = new int[1];
        GLFW.glfwGetWindowSize(windowHandle, w, h);
        int x = FALLBACK_WINDOW_X;
        int y = FALLBACK_WINDOW_Y;
        if (!isWayland) {
            int[] px = new int[1];
            int[] py = new int[1];
            GLFW.glfwGetWindowPos(windowHandle, px, py);
            x = px[0];
            y = py[0];
        }
        return new WindowRect(
            x,
            y,
            w[0] > 0 ? w[0] : FALLBACK_WINDOW_WIDTH,
            h[0] > 0 ? h[0] : FALLBACK_WINDOW_HEIGHT
        );
    }

    private static MonitorRect resolveTargetMonitor(long windowHandle, boolean isWayland) {
        long currentExclusive = GLFW.glfwGetWindowMonitor(windowHandle);
        if (currentExclusive != 0L) {
            MonitorRect exclusiveRect = queryMonitorRect(currentExclusive);
            if (exclusiveRect != null) {
                return exclusiveRect;
            }
        }

        if (isWayland) {
            long primary = GLFW.glfwGetPrimaryMonitor();
            return primary != 0L ? queryMonitorRect(primary) : null;
        }

        PointerBuffer monitorsBuf = GLFW.glfwGetMonitors();
        if (monitorsBuf == null || monitorsBuf.remaining() == 0) {
            long primary = GLFW.glfwGetPrimaryMonitor();
            return primary != 0L ? queryMonitorRect(primary) : null;
        }

        WindowRect currentWin = captureCurrentWindowRect(windowHandle, false);
        java.util.List<MonitorRect> monitors = new java.util.ArrayList<>(monitorsBuf.remaining());
        for (int i = monitorsBuf.position(); i < monitorsBuf.limit(); i++) {
            MonitorRect rect = queryMonitorRect(monitorsBuf.get(i));
            if (rect != null) {
                monitors.add(rect);
            }
        }
        MonitorRect best = findBestMonitor(currentWin, monitors);
        if (best != null) {
            return best;
        }
        long primary = GLFW.glfwGetPrimaryMonitor();
        return primary != 0L ? queryMonitorRect(primary) : null;
    }

    private static MonitorRect queryMonitorRect(long monitorHandle) {
        if (monitorHandle == 0L) {
            return null;
        }
        GLFWVidMode mode = GLFW.glfwGetVideoMode(monitorHandle);
        if (mode == null) {
            return null;
        }
        int[] mx = new int[1];
        int[] my = new int[1];
        GLFW.glfwGetMonitorPos(monitorHandle, mx, my);
        return new MonitorRect(monitorHandle, mx[0], my[0], mode.width(), mode.height(), mode.refreshRate());
    }
}
