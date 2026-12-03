package dev.cpuc.core;

import static org.junit.jupiter.api.Assertions.*;

import dev.cpuc.core.event.ChatReceiveEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.HudSnapEngine;
import dev.cpuc.core.module.HudSnapEngine.DockState;
import dev.cpuc.core.module.HudSnapEngine.HudRect;
import dev.cpuc.core.module.HudSnapEngine.SnapResult;
import dev.cpuc.core.window.BorderlessWindowManager;
import dev.cpuc.core.window.BorderlessWindowManager.MonitorRect;
import dev.cpuc.core.window.BorderlessWindowManager.WindowRect;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.junit.jupiter.api.Test;

class HudSnapCornerMergeTest {

    @Test
    void snapsToScreenCenterAndEmitsCenterGuides() {
        int screenW = 1920;
        int screenH = 1080;
        // Center of 100x40 rect at (913, 524) is (963, 544) -> within 6px of (960, 540)
        HudRect dragged = new HudRect("fps", 913.0f, 524.0f, 100.0f, 40.0f);

        SnapResult result = HudSnapEngine.snap(dragged, List.of(), screenW, screenH);
        assertEquals(910.0f, result.snappedX(), 0.01f);
        assertEquals(520.0f, result.snappedY(), 0.01f);
        assertEquals(2, result.guides().size());
        assertTrue(result.guides().stream().allMatch(HudSnapEngine.SnapGuide::isCenterGuide));
        assertTrue(result.guides().stream().anyMatch(HudSnapEngine.SnapGuide::isVertical));
        assertTrue(result.guides().stream().anyMatch(HudSnapEngine.SnapGuide::isHorizontal));
    }

    @Test
    void snapsFlushToSiblingEdgesAndDoesNotSnapBeyondThreshold() {
        HudRect anchor = new HudRect("armor", 100.0f, 200.0f, 120.0f, 30.0f);
        // Dragged left at 224 (4px right of anchor.right=220) and top at 203 (3px below anchor.top=200)
        HudRect near = new HudRect("totems", 224.0f, 203.0f, 80.0f, 30.0f);

        SnapResult snapped = HudSnapEngine.snap(near, List.of(anchor), 1920, 1080);
        assertEquals(220.0f, snapped.snappedX(), 0.01f, "Should flush-dock left edge to sibling right edge");
        assertEquals(200.0f, snapped.snappedY(), 0.01f, "Should align top edge with sibling top edge");
        assertEquals(2, snapped.guides().size());

        // Outside threshold (> 6px away from anchor and screen lines)
        HudRect far = new HudRect("totems", 250.0f, 250.0f, 80.0f, 30.0f);
        SnapResult unsnapped = HudSnapEngine.snap(far, List.of(anchor), 1920, 1080);
        assertEquals(250.0f, unsnapped.snappedX(), 0.01f);
        assertEquals(250.0f, unsnapped.snappedY(), 0.01f);
        assertTrue(unsnapped.guides().isEmpty());
    }

    @Test
    void clampsCoordinatesInsideScreenBounds() {
        HudRect offscreenTopLeft = new HudRect("a", -50.0f, -30.0f, 100.0f, 40.0f);
        SnapResult clampedTL = HudSnapEngine.snap(offscreenTopLeft, List.of(), 1280, 720);
        assertEquals(0.0f, clampedTL.snappedX(), 0.01f);
        assertEquals(0.0f, clampedTL.snappedY(), 0.01f);

        HudRect offscreenBottomRight = new HudRect("b", 1250.0f, 700.0f, 100.0f, 40.0f);
        SnapResult clampedBR = HudSnapEngine.snap(offscreenBottomRight, List.of(), 1280, 720);
        assertEquals(1180.0f, clampedBR.snappedX(), 0.01f);
        assertEquals(680.0f, clampedBR.snappedY(), 0.01f);
    }

    @Test
    void computesMergedDockStatesOnAllFourSidesAndResolvesCornerRadii() {
        // 2x2 flush-docked grid + one diagonal corner-only neighbor (must NOT falsely dock!)
        //   [TL] [TR]
        //   [BL] [BR]
        //              [DIAG] (only touches BR at single point (200, 100))
        HudRect tl = new HudRect("tl", 0.0f, 0.0f, 100.0f, 50.0f);
        HudRect tr = new HudRect("tr", 100.0f, 0.0f, 100.0f, 50.0f);
        HudRect bl = new HudRect("bl", 0.0f, 50.0f, 100.0f, 50.0f);
        HudRect br = new HudRect("br", 100.0f, 50.0f, 100.0f, 50.0f);
        HudRect diag = new HudRect("diag", 200.0f, 100.0f, 60.0f, 40.0f);

        Map<String, DockState> states = HudSnapEngine.computeMergedDockStates(
            List.of(tl, tr, bl, br, diag),
            HudSnapEngine.DEFAULT_DOCK_TOLERANCE
        );

        // Top-Left: docked right & bottom -> only top-left corner stays rounded
        DockState dTL = states.get("tl");
        assertEquals(new DockState(false, true, true, false), dTL);
        assertArrayEquals(new float[]{10.0f, 0.0f, 0.0f, 0.0f}, dTL.resolveCornerRadii(10.0f), 1e-5f);
        assertTrue(dTL.shouldDrawTopBorder());
        assertTrue(dTL.shouldDrawLeftBorder());

        // Top-Right: docked left & bottom -> only top-right corner stays rounded; left border collapsed
        DockState dTR = states.get("tr");
        assertEquals(new DockState(false, false, true, true), dTR);
        assertArrayEquals(new float[]{0.0f, 10.0f, 0.0f, 0.0f}, dTR.resolveCornerRadii(10.0f), 1e-5f);
        assertFalse(dTR.shouldDrawLeftBorder(), "Touching left border collapses to avoid double border");

        // Bottom-Left: docked top & right -> only bottom-left corner stays rounded; top border collapsed
        DockState dBL = states.get("bl");
        assertEquals(new DockState(true, true, false, false), dBL);
        assertArrayEquals(new float[]{0.0f, 0.0f, 0.0f, 10.0f}, dBL.resolveCornerRadii(10.0f), 1e-5f);
        assertFalse(dBL.shouldDrawTopBorder(), "Touching top border collapses to avoid double border");

        // Bottom-Right: docked top & left -> only bottom-right corner stays rounded; both top & left borders collapsed
        DockState dBR = states.get("br");
        assertEquals(new DockState(true, false, false, true), dBR);
        assertArrayEquals(new float[]{0.0f, 0.0f, 10.0f, 0.0f}, dBR.resolveCornerRadii(10.0f), 1e-5f);
        assertFalse(dBR.shouldDrawTopBorder());
        assertFalse(dBR.shouldDrawLeftBorder());

        // Diagonal widget only touching at corner point must NOT be docked
        DockState dDiag = states.get("diag");
        assertEquals(DockState.NONE, dDiag);
        assertArrayEquals(new float[]{10.0f, 10.0f, 10.0f, 10.0f}, dDiag.resolveCornerRadii(10.0f), 1e-5f);
    }

    @Test
    void middleWidgetInVerticalStackMergesAllFourCornersAndAppliesToHudModules() {
        HudModule top = createTestHud("top", 10.0f, 10.0f, 100.0f, 24.0f);
        HudModule mid = createTestHud("mid", 10.0f, 34.0f, 100.0f, 24.0f);
        HudModule bot = createTestHud("bot", 10.0f, 58.0f, 100.0f, 24.0f);

        HudSnapEngine.applyMergedDockStates(List.of(top, mid, bot), 1920, 1080, 1.5f);

        assertEquals(new DockState(false, false, true, false), top.getDockState());
        assertEquals(new DockState(true, false, true, false), mid.getDockState());
        assertEquals(new DockState(true, false, false, false), bot.getDockState());

        // Middle widget has all 4 corners squared off (0px)
        assertArrayEquals(new float[]{0.0f, 0.0f, 0.0f, 0.0f}, mid.resolveCornerRadii(12.0f), 1e-5f);
        // Top widget keeps top corners rounded
        assertArrayEquals(new float[]{12.0f, 12.0f, 0.0f, 0.0f}, top.resolveCornerRadii(12.0f), 1e-5f);
        // Bottom widget keeps bottom corners rounded
        assertArrayEquals(new float[]{0.0f, 0.0f, 12.0f, 12.0f}, bot.resolveCornerRadii(12.0f), 1e-5f);
    }

    @Test
    void eventBusPriorityAndMonitorSelectionWorkHeadless() {
        EventBus bus = new EventBus();
        List<String> order = new ArrayList<>();
        bus.subscribe(ChatReceiveEvent.class, 10, e -> {
            order.add("high");
            e.cancel();
        });
        var lowSub = bus.subscribe(ChatReceiveEvent.class, -5, e -> order.add("low"));

        ChatReceiveEvent evt = bus.post(new ChatReceiveEvent(null, "gg", false, 1234L));
        assertTrue(evt.isCancelled());
        assertEquals(List.of("high", "low"), order);

        lowSub.close();
        assertEquals(1, bus.listenerCount(ChatReceiveEvent.class));

        // Multi-monitor overlap selection
        MonitorRect left = new MonitorRect(1L, 0, 0, 1920, 1080, 144);
        MonitorRect right = new MonitorRect(2L, 1920, 0, 2560, 1440, 240);
        WindowRect mostlyRight = new WindowRect(1800, 100, 1280, 720);
        assertEquals(right, BorderlessWindowManager.findBestMonitor(mostlyRight, List.of(left, right)));
    }

    private static HudModule createTestHud(String id, float x, float y, float w, float h) {
        return new HudModule(id, id, "test", true, 0.0f, 0.0f, x, y, w, h) {
            @Override
            public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
            }
        };
    }
}
