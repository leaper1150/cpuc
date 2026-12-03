package dev.cpuc.core;

import static org.junit.jupiter.api.Assertions.*;

import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.input.KeybindManager.ConflictType;
import dev.cpuc.core.input.KeybindManager.KeyConflict;
import dev.cpuc.core.input.KeybindManager.VanillaKeyInfo;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.ModuleManager;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

class KeybindConflictTest {

    static final class DummyModule extends Module {
        DummyModule(String id, String name, int defaultKey, BindMode mode) {
            super(id, name, "Test module", Category.COMBAT, false, false, "", defaultKey, mode);
        }
    }

    @Test
    void defaultGlobalBindsAndDisplayNamesMatchSpec() {
        ModuleManager mm = new ModuleManager();
        KeybindManager km = new KeybindManager(mm);

        assertEquals(GLFW.GLFW_KEY_RIGHT_SHIFT, km.requireGlobalSetting(KeybindManager.BIND_CLICKGUI).getKeyCode());
        assertEquals(GLFW.GLFW_KEY_RIGHT_CONTROL, km.requireGlobalSetting(KeybindManager.BIND_HUD_EDITOR).getKeyCode());
        assertEquals(GLFW.GLFW_KEY_C, km.requireGlobalSetting(KeybindManager.BIND_ZOOM).getKeyCode());
        assertEquals(GLFW.GLFW_KEY_LEFT_ALT, km.requireGlobalSetting(KeybindManager.BIND_FREELOOK).getKeyCode());
        assertEquals(GLFW.GLFW_KEY_V, km.requireGlobalSetting(KeybindManager.BIND_SNAPLOOK).getKeyCode());
        assertEquals(KeybindSetting.UNBOUND, km.requireGlobalSetting(KeybindManager.BIND_SCOREBOARD_TOGGLE).getKeyCode());
        assertEquals(KeybindSetting.UNBOUND, km.requireGlobalSetting(KeybindManager.BIND_WAYPOINTS_TOGGLE).getKeyCode());
        assertEquals(KeybindSetting.UNBOUND, km.requireGlobalSetting(KeybindManager.BIND_SLOT_LOCK).getKeyCode());

        assertEquals("RSHIFT", KeybindManager.getKeyDisplayName(GLFW.GLFW_KEY_RIGHT_SHIFT));
        assertEquals("RCTRL", KeybindManager.getKeyDisplayName(GLFW.GLFW_KEY_RIGHT_CONTROL));
        assertEquals("LALT", KeybindManager.getKeyDisplayName(GLFW.GLFW_KEY_LEFT_ALT));
        assertEquals("MB4", KeybindManager.getKeyDisplayName(GLFW.GLFW_MOUSE_BUTTON_4));
        assertEquals("C", KeybindManager.getKeyDisplayName(GLFW.GLFW_KEY_C));
        assertEquals("1", KeybindManager.getKeyDisplayName(GLFW.GLFW_KEY_1));
        assertEquals("9", KeybindManager.getKeyDisplayName(GLFW.GLFW_KEY_9));
        assertEquals("F12", KeybindManager.getKeyDisplayName(GLFW.GLFW_KEY_F12));
        assertEquals("NONE", KeybindManager.getKeyDisplayName(KeybindSetting.UNBOUND));
    }

    @Test
    void holdAndToggleModesTransitionAccurately() {
        ModuleManager mm = new ModuleManager();
        DummyModule toggleMod = mm.register(new DummyModule("toggle_mod", "Toggle Mod", GLFW.GLFW_KEY_G, BindMode.TOGGLE));
        DummyModule holdMod = mm.register(new DummyModule("hold_mod", "Hold Mod", GLFW.GLFW_KEY_H, BindMode.HOLD));
        KeybindManager km = new KeybindManager(mm);

        AtomicInteger clickGuiTriggers = new AtomicInteger();
        km.onGlobalTrigger(KeybindManager.BIND_CLICKGUI, clickGuiTriggers::incrementAndGet);

        // Global TOGGLE (ClickGUI)
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_RIGHT_SHIFT, KeybindManager.ACTION_PRESS, false));
        assertTrue(km.isGlobalActive(KeybindManager.BIND_CLICKGUI));
        assertEquals(1, clickGuiTriggers.get());
        // Release does not untoggle TOGGLE bind
        km.onKeyAction(GLFW.GLFW_KEY_RIGHT_SHIFT, KeybindManager.ACTION_RELEASE, false);
        assertTrue(km.isGlobalActive(KeybindManager.BIND_CLICKGUI));
        // Second press toggles off
        km.onKeyAction(GLFW.GLFW_KEY_RIGHT_SHIFT, KeybindManager.ACTION_PRESS, false);
        assertFalse(km.isGlobalActive(KeybindManager.BIND_CLICKGUI));

        // Global HOLD (Zoom = C)
        assertFalse(km.isGlobalActive(KeybindManager.BIND_ZOOM));
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_C, KeybindManager.ACTION_PRESS, false));
        assertTrue(km.isGlobalActive(KeybindManager.BIND_ZOOM));
        // Repeat ignored
        assertFalse(km.onKeyAction(GLFW.GLFW_KEY_C, KeybindManager.ACTION_REPEAT, false));
        assertTrue(km.isGlobalActive(KeybindManager.BIND_ZOOM));
        // Release works even if screen opened while held
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_C, KeybindManager.ACTION_RELEASE, true));
        assertFalse(km.isGlobalActive(KeybindManager.BIND_ZOOM));

        // Module TOGGLE
        assertFalse(toggleMod.isEnabled());
        km.onKeyAction(GLFW.GLFW_KEY_G, KeybindManager.ACTION_PRESS, false);
        assertTrue(toggleMod.isEnabled());
        km.onKeyAction(GLFW.GLFW_KEY_G, KeybindManager.ACTION_RELEASE, false);
        assertTrue(toggleMod.isEnabled());
        // Ignored while a screen is open
        assertFalse(km.onKeyAction(GLFW.GLFW_KEY_G, KeybindManager.ACTION_PRESS, true));
        assertTrue(toggleMod.isEnabled());
        km.onKeyAction(GLFW.GLFW_KEY_G, KeybindManager.ACTION_PRESS, false);
        assertFalse(toggleMod.isEnabled());

        // Module HOLD
        assertFalse(holdMod.isEnabled());
        km.onKeyAction(GLFW.GLFW_KEY_H, KeybindManager.ACTION_PRESS, false);
        assertTrue(holdMod.isEnabled());
        km.onKeyAction(GLFW.GLFW_KEY_H, KeybindManager.ACTION_RELEASE, false);
        assertFalse(holdMod.isEnabled());

        // releaseAllHeld cleans up active hold binds
        km.onKeyAction(GLFW.GLFW_KEY_C, KeybindManager.ACTION_PRESS, false);
        km.onKeyAction(GLFW.GLFW_KEY_H, KeybindManager.ACTION_PRESS, false);
        assertTrue(km.isGlobalActive(KeybindManager.BIND_ZOOM));
        assertTrue(holdMod.isEnabled());
        km.releaseAllHeld();
        assertFalse(km.isGlobalActive(KeybindManager.BIND_ZOOM));
        assertFalse(holdMod.isEnabled());
    }

    @Test
    void detectsCpucVsCpucAndCpucVsVanillaConflicts() {
        ModuleManager mm = new ModuleManager();
        // Conflicts with global Zoom (C)
        mm.register(new DummyModule("mod_a", "Module A", GLFW.GLFW_KEY_C, BindMode.TOGGLE));
        // Conflicts with Module C on Mouse Button 4
        mm.register(new DummyModule("mod_b", "Module B", GLFW.GLFW_MOUSE_BUTTON_4, BindMode.HOLD));
        mm.register(new DummyModule("mod_c", "Module C", GLFW.GLFW_MOUSE_BUTTON_4, BindMode.TOGGLE));
        // Unbound should never conflict
        mm.register(new DummyModule("mod_unbound", "Unbound", KeybindSetting.UNBOUND, BindMode.TOGGLE));

        KeybindManager km = new KeybindManager(mm);

        List<VanillaKeyInfo> vanilla = List.of(
            VanillaKeyInfo.keyboard("key.saveToolbarActivator", "Save Hotbar", GLFW.GLFW_KEY_C),
            VanillaKeyInfo.keyboard("key.swapOffhand", "Swap Offhand", GLFW.GLFW_KEY_F),
            VanillaKeyInfo.mouse("key.pickItem", "Pick Block", GLFW.GLFW_MOUSE_BUTTON_4)
        );

        List<KeyConflict> conflicts = km.detectConflicts(vanilla);

        long cpucConflicts = conflicts.stream().filter(c -> c.type() == ConflictType.CPUC_VS_CPUC).count();
        long vanillaConflicts = conflicts.stream().filter(c -> c.type() == ConflictType.CPUC_VS_VANILLA).count();

        // CPUC vs CPUC: (zoom <-> mod_a on C) and (mod_b <-> mod_c on MB4)
        assertEquals(2, cpucConflicts);
        // CPUC vs Vanilla: (zoom vs Save Hotbar on C), (mod_a vs Save Hotbar on C), (mod_b vs Pick Block on MB4), (mod_c vs Pick Block on MB4)
        assertEquals(4, vanillaConflicts);

        // Per-entry conflict badge lookup
        List<KeyConflict> zoomConflicts = km.getConflictsFor(KeybindManager.BIND_ZOOM, vanilla);
        assertEquals(2, zoomConflicts.size());
        assertTrue(zoomConflicts.stream().anyMatch(c -> c.type() == ConflictType.CPUC_VS_CPUC && c.otherId().equals("module:mod_a")));
        assertTrue(zoomConflicts.stream().anyMatch(c -> c.type() == ConflictType.CPUC_VS_VANILLA && c.otherId().equals("key.saveToolbarActivator")));

        List<KeyConflict> unboundConflicts = km.getConflictsFor("module:mod_unbound", vanilla);
        assertTrue(unboundConflicts.isEmpty());
    }
}
