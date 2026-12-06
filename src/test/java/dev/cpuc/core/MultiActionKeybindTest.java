package dev.cpuc.core;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.cpuc.core.config.ProfileManager;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.input.KeybindManager.KeySummary;
import dev.cpuc.core.input.KeybindManager.VanillaKeyInfo;
import dev.cpuc.core.input.MultiActionBinding;
import dev.cpuc.core.input.MultiActionBinding.ActionStep;
import dev.cpuc.core.input.MultiActionBinding.ActionType;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.core.theme.ThemeManager;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.glfw.GLFW;

class MultiActionKeybindTest {

    static final class TestModule extends Module {
        TestModule(String id, String name, boolean defaultEnabled, int defaultKey, BindMode mode) {
            super(id, name, "Test module", Category.COMBAT, defaultEnabled, false, "", defaultKey, mode);
        }

        TestModule(String id, String name, boolean defaultEnabled) {
            this(id, name, defaultEnabled, KeybindSetting.UNBOUND, BindMode.TOGGLE);
        }
    }

    @Test
    void toggleMultiActionExecutesToggleEnableDisableSimultaneously() {
        ModuleManager mm = new ModuleManager();
        TestModule modToggle = mm.register(new TestModule("mod_toggle", "Mod Toggle", false));
        TestModule modEnable = mm.register(new TestModule("mod_enable", "Mod Enable", false));
        TestModule modDisable = mm.register(new TestModule("mod_disable", "Mod Disable", true));

        KeybindManager km = new KeybindManager(mm);
        MultiActionBinding binding = new MultiActionBinding(
            "cpvp_burst",
            "CPvP Burst Layout",
            GLFW.GLFW_KEY_X,
            BindMode.TOGGLE,
            List.of(
                new ActionStep(ActionType.TOGGLE_MODULE, "mod_toggle", "Toggle Mod Toggle"),
                new ActionStep(ActionType.ENABLE_MODULE, "mod_enable", "Enable Mod Enable"),
                new ActionStep(ActionType.DISABLE_MODULE, "mod_disable", "Disable Mod Disable")
            )
        );
        km.addMultiBinding(binding);

        // Ignored while GUI screen is open
        assertFalse(km.onKeyAction(GLFW.GLFW_KEY_X, KeybindManager.ACTION_PRESS, true));
        assertFalse(modToggle.isEnabled());
        assertFalse(modEnable.isEnabled());
        assertTrue(modDisable.isEnabled());

        // Single press fires all 3 module actions simultaneously
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_X, KeybindManager.ACTION_PRESS, false));
        assertTrue(modToggle.isEnabled());
        assertTrue(modEnable.isEnabled());
        assertFalse(modDisable.isEnabled());

        // Repeat and release do not revert TOGGLE mode
        assertFalse(km.onKeyAction(GLFW.GLFW_KEY_X, KeybindManager.ACTION_REPEAT, false));
        assertFalse(km.onKeyAction(GLFW.GLFW_KEY_X, KeybindManager.ACTION_RELEASE, false));
        assertTrue(modToggle.isEnabled());
        assertTrue(modEnable.isEnabled());
        assertFalse(modDisable.isEnabled());

        // Second press flips toggle back, keeps enable=true and disable=false
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_X, KeybindManager.ACTION_PRESS, false));
        assertFalse(modToggle.isEnabled());
        assertTrue(modEnable.isEnabled());
        assertFalse(modDisable.isEnabled());
    }

    @Test
    void holdMultiActionRestoresExactPreviousModuleStatesOnReleaseAndReleaseAllHeld() {
        ModuleManager mm = new ModuleManager();
        TestModule initiallyOffToggled = mm.register(new TestModule("m1", "M1", false));
        TestModule initiallyOnToggled = mm.register(new TestModule("m2", "M2", true));
        TestModule initiallyOffEnabled = mm.register(new TestModule("m3", "M3", false));
        TestModule initiallyOnDisabled = mm.register(new TestModule("m4", "M4", true));

        KeybindManager km = new KeybindManager(mm);
        km.addMultiBinding(new MultiActionBinding(
            "hold_peek",
            "Hold Peek",
            GLFW.GLFW_KEY_Z,
            BindMode.HOLD,
            List.of(
                new ActionStep(ActionType.TOGGLE_MODULE, "m1", "M1"),
                new ActionStep(ActionType.TOGGLE_MODULE, "m2", "M2"),
                new ActionStep(ActionType.ENABLE_MODULE, "m3", "M3"),
                new ActionStep(ActionType.DISABLE_MODULE, "m4", "M4")
            )
        ));

        // Hold press applies all steps
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_Z, KeybindManager.ACTION_PRESS, false));
        assertTrue(initiallyOffToggled.isEnabled());
        assertFalse(initiallyOnToggled.isEnabled());
        assertTrue(initiallyOffEnabled.isEnabled());
        assertFalse(initiallyOnDisabled.isEnabled());

        // Release (even with screenOpen=true) restores exact pre-press states
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_Z, KeybindManager.ACTION_RELEASE, true));
        assertFalse(initiallyOffToggled.isEnabled());
        assertTrue(initiallyOnToggled.isEnabled());
        assertFalse(initiallyOffEnabled.isEnabled());
        assertTrue(initiallyOnDisabled.isEnabled());

        // Second hold press -> releaseAllHeld() restores exact pre-press states too
        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_Z, KeybindManager.ACTION_PRESS, false));
        assertTrue(initiallyOffToggled.isEnabled());
        assertFalse(initiallyOnToggled.isEnabled());
        assertTrue(initiallyOffEnabled.isEnabled());
        assertFalse(initiallyOnDisabled.isEnabled());

        km.releaseAllHeld();
        assertFalse(initiallyOffToggled.isEnabled());
        assertTrue(initiallyOnToggled.isEnabled());
        assertFalse(initiallyOffEnabled.isEnabled());
        assertTrue(initiallyOnDisabled.isEnabled());
    }

    @Test
    void dispatchesExternalActionsAndGlobalTriggers() {
        ModuleManager mm = new ModuleManager();
        KeybindManager km = new KeybindManager(mm);

        AtomicInteger scoreboardTriggers = new AtomicInteger();
        km.onGlobalTrigger(KeybindManager.BIND_SCOREBOARD_TOGGLE, scoreboardTriggers::incrementAndGet);

        List<ActionStep> externalReceived = new ArrayList<>();
        km.setExternalActionHandler(externalReceived::add);

        ActionStep themeStep = new ActionStep(ActionType.SWITCH_THEME, "cyber_rose", "Cyber Rose");
        ActionStep profileStep = new ActionStep(ActionType.SWITCH_PROFILE, "cpvp-tourney", "Tourney Profile");
        ActionStep drillStep = new ActionStep(ActionType.START_DRILL, "crystal_speed", "Crystal Speed Drill");
        ActionStep globalStep = new ActionStep(ActionType.TRIGGER_GLOBAL, KeybindManager.BIND_SCOREBOARD_TOGGLE, "Scoreboard Toggle");

        km.addMultiBinding(new MultiActionBinding(
            "macro_external",
            "Arena Setup",
            GLFW.GLFW_KEY_F6,
            BindMode.TOGGLE,
            List.of(themeStep, profileStep, drillStep, globalStep)
        ));

        assertTrue(km.onKeyAction(GLFW.GLFW_KEY_F6, KeybindManager.ACTION_PRESS, false));
        assertEquals(List.of(themeStep, profileStep, drillStep), externalReceived);
        assertEquals(1, scoreboardTriggers.get());

        // Null external handler must not throw
        km.setExternalActionHandler(null);
        assertDoesNotThrow(() -> km.onKeyAction(GLFW.GLFW_KEY_F6, KeybindManager.ACTION_PRESS, false));
        assertEquals(2, scoreboardTriggers.get());
    }

    @Test
    void addStepToKeyDeduplicatesAndRemoveStepAutoCleansEmptyBinding() {
        ModuleManager mm = new ModuleManager();
        KeybindManager km = new KeybindManager(mm);

        ActionStep step1 = new ActionStep(ActionType.TOGGLE_MODULE, "totem_hud", "Totem Counter");
        ActionStep step1Dup = new ActionStep(ActionType.TOGGLE_MODULE, "totem_hud", "Totem Counter Duplicate");
        ActionStep step2 = new ActionStep(ActionType.SWITCH_THEME, "obsidian_violet", "Obsidian Violet");

        MultiActionBinding created = km.addStepToKey(GLFW.GLFW_KEY_K, BindMode.TOGGLE, step1);
        assertEquals("Multi (K)", created.getName());
        assertEquals(GLFW.GLFW_KEY_K, created.getKeyCode());
        assertEquals(BindMode.TOGGLE, created.getBindMode());
        assertEquals(1, created.getSteps().size());

        // Adding duplicate (type, targetId) on same key reuses binding and ignores duplicate
        MultiActionBinding same1 = km.addStepToKey(GLFW.GLFW_KEY_K, BindMode.HOLD, step1Dup);
        assertSame(created, same1);
        assertEquals(1, created.getSteps().size());

        // Adding distinct step appends to same binding
        MultiActionBinding same2 = km.addStepToKey(GLFW.GLFW_KEY_K, BindMode.TOGGLE, step2);
        assertSame(created, same2);
        assertEquals(2, created.getSteps().size());
        assertEquals(1, km.getMultiBindings().size());

        // Removing step 0 leaves 1 step
        km.removeStepFromBinding(created.getId(), 0);
        assertEquals(1, created.getSteps().size());
        assertTrue(km.getMultiBinding(created.getId()).isPresent());

        // Removing last step automatically removes the binding from KeybindManager
        km.removeStepFromBinding(created.getId(), 0);
        assertTrue(created.isEmpty());
        assertTrue(km.getMultiBinding(created.getId()).isEmpty());
        assertTrue(km.getMultiBindings().isEmpty());

        // MultiActionBinding.removeMatchingStep and JSON resilience
        MultiActionBinding manual = new MultiActionBinding("m_id", "Manual", GLFW.GLFW_MOUSE_BUTTON_4, BindMode.HOLD, List.of(step1, step2));
        assertTrue(manual.isMouseButton());
        assertTrue(manual.removeMatchingStep(ActionType.TOGGLE_MODULE, "totem_hud"));
        assertFalse(manual.removeMatchingStep(ActionType.TOGGLE_MODULE, "totem_hud"));
        assertEquals(1, manual.getSteps().size());

        JsonObject serialized = manual.serialize();
        MultiActionBinding restored = MultiActionBinding.deserialize(serialized);
        assertEquals(manual, restored);
        assertNull(ActionStep.deserialize(new JsonPrimitive("bad")));
        assertNull(ActionStep.deserialize((JsonElement) null));
    }

    @Test
    void visualKeyboardSummaryAccuratelyReportsSingleMultiAndVanillaOverlap() {
        ModuleManager mm = new ModuleManager();
        mm.register(new TestModule("mod_g", "Mod G", false, GLFW.GLFW_KEY_G, BindMode.TOGGLE));
        KeybindManager km = new KeybindManager(mm);

        // Add 2 multi-action steps on key R
        km.addStepToKey(GLFW.GLFW_KEY_R, BindMode.TOGGLE, new ActionStep(ActionType.TOGGLE_MODULE, "mod_g", "Mod G"));
        km.addStepToKey(GLFW.GLFW_KEY_R, BindMode.TOGGLE, new ActionStep(ActionType.SWITCH_THEME, "frost_cyan", "Frost Cyan"));

        // Add 1 multi-action step on key G (which also has 1 single CPUC module entry -> total 2 actions!)
        km.addStepToKey(GLFW.GLFW_KEY_G, BindMode.TOGGLE, new ActionStep(ActionType.START_DRILL, "anchor_drill", "Anchor Drill"));

        List<VanillaKeyInfo> vanilla = List.of(
            VanillaKeyInfo.keyboard("key.sprint", "Sprint", GLFW.GLFW_KEY_R),
            VanillaKeyInfo.keyboard("key.swapOffhand", "Swap Offhand", GLFW.GLFW_KEY_F),
            VanillaKeyInfo.mouse("key.pickItem", "Pick Block", GLFW.GLFW_MOUSE_BUTTON_3)
        );

        // Key C: default global Zoom only (1 CPUC action, no vanilla)
        KeySummary cSummary = km.getKeySummary(GLFW.GLFW_KEY_C, vanilla);
        assertEquals("C", cSummary.keyLabel());
        assertEquals(1, cSummary.totalCpucActionCount());
        assertTrue(cSummary.isBound());
        assertFalse(cSummary.isMultiAction());
        assertFalse(cSummary.hasVanillaOnly());
        assertFalse(cSummary.hasVanillaOverlap());

        // Key R: 2 multi-action steps + 1 vanilla Sprint overlap
        KeySummary rSummary = km.getKeySummary(GLFW.GLFW_KEY_R, vanilla);
        assertEquals("R", rSummary.keyLabel());
        assertEquals(0, rSummary.cpucEntries().size());
        assertEquals(1, rSummary.multiBindings().size());
        assertEquals(1, rSummary.vanillaBindings().size());
        assertEquals(2, rSummary.totalCpucActionCount());
        assertTrue(rSummary.isBound());
        assertTrue(rSummary.isMultiAction());
        assertFalse(rSummary.hasVanillaOnly());
        assertTrue(rSummary.hasVanillaOverlap());

        // Key G: 1 single CPUC entry + 1 multi-action step -> 2 total CPUC actions -> isMultiAction=true
        KeySummary gSummary = km.getKeySummary(GLFW.GLFW_KEY_G, vanilla);
        assertEquals(1, gSummary.cpucEntries().size());
        assertEquals(1, gSummary.multiBindings().size());
        assertEquals(2, gSummary.totalCpucActionCount());
        assertTrue(gSummary.isMultiAction());
        assertFalse(gSummary.hasVanillaOverlap());

        // Key F: vanilla only
        KeySummary fSummary = km.getKeySummary(GLFW.GLFW_KEY_F, vanilla);
        assertEquals(0, fSummary.totalCpucActionCount());
        assertFalse(fSummary.isBound());
        assertFalse(fSummary.isMultiAction());
        assertTrue(fSummary.hasVanillaOnly());
        assertFalse(fSummary.hasVanillaOverlap());

        // Key U: completely unbound
        KeySummary uSummary = km.getKeySummary(GLFW.GLFW_KEY_U, vanilla);
        assertEquals(0, uSummary.totalCpucActionCount());
        assertFalse(uSummary.isBound());
        assertFalse(uSummary.hasVanillaOnly());
        assertFalse(uSummary.hasVanillaOverlap());

        // buildKeyboardMap preserves order and contains every requested key
        List<Integer> keys = List.of(GLFW.GLFW_KEY_C, GLFW.GLFW_KEY_R, GLFW.GLFW_KEY_G, GLFW.GLFW_KEY_F, GLFW.GLFW_MOUSE_BUTTON_3);
        Map<Integer, KeySummary> map = km.buildKeyboardMap(keys, vanilla);
        assertEquals(keys, new ArrayList<>(map.keySet()));
        assertTrue(map.get(GLFW.GLFW_MOUSE_BUTTON_3).hasVanillaOnly());
        assertEquals("MMB", map.get(GLFW.GLFW_MOUSE_BUTTON_3).keyLabel());
    }

    @Test
    void profileSaveLoadAndShareCodeRoundTripPreserveMultiActionBindings(@TempDir Path tempDir) throws IOException {
        ModuleManager srcMm = new ModuleManager();
        srcMm.register(new TestModule("crystal_hud", "Crystal HUD", true));
        srcMm.register(new TestModule("totem_hud", "Totem HUD", false));
        ThemeManager srcTm = new ThemeManager();
        KeybindManager srcKm = new KeybindManager(srcMm);
        ProfileManager srcPm = new ProfileManager(tempDir.resolve("src"), srcMm, srcTm, srcKm);

        MultiActionBinding binding1 = new MultiActionBinding(
            "burst_bind",
            "Burst Combo",
            GLFW.GLFW_KEY_X,
            BindMode.HOLD,
            List.of(
                new ActionStep(ActionType.TOGGLE_MODULE, "crystal_hud", "Crystal HUD"),
                new ActionStep(ActionType.ENABLE_MODULE, "totem_hud", "Totem HUD"),
                new ActionStep(ActionType.SWITCH_THEME, "cyber_rose", "Cyber Rose")
            )
        );
        MultiActionBinding binding2 = new MultiActionBinding(
            "drill_bind",
            "Warmup Drill",
            GLFW.GLFW_MOUSE_BUTTON_5,
            BindMode.TOGGLE,
            List.of(
                new ActionStep(ActionType.START_DRILL, "totem_reflex", "Totem Reflex"),
                new ActionStep(ActionType.TRIGGER_GLOBAL, KeybindManager.BIND_WAYPOINTS_TOGGLE, "Waypoints Toggle")
            )
        );
        srcKm.addMultiBinding(binding1);
        srcKm.addMultiBinding(binding2);

        // 1. Save to disk and reload into a fresh ProfileManager sharing the same directory
        srcPm.saveProfile("multi-test");

        ModuleManager reloadMm = new ModuleManager();
        reloadMm.register(new TestModule("crystal_hud", "Crystal HUD", true));
        reloadMm.register(new TestModule("totem_hud", "Totem HUD", false));
        KeybindManager reloadKm = new KeybindManager(reloadMm);
        ProfileManager reloadPm = new ProfileManager(tempDir.resolve("src"), reloadMm, new ThemeManager(), reloadKm);
        reloadPm.loadProfile("multi-test");

        assertEquals(List.of(binding1, binding2), reloadKm.getMultiBindings());

        // 2. Export CPUC1 share code and import into an isolated destination ProfileManager
        String shareCode = srcPm.exportShareCode("multi-test");
        assertTrue(shareCode.startsWith(ProfileManager.SHARE_CODE_PREFIX));

        ModuleManager dstMm = new ModuleManager();
        dstMm.register(new TestModule("crystal_hud", "Crystal HUD", true));
        dstMm.register(new TestModule("totem_hud", "Totem HUD", false));
        KeybindManager dstKm = new KeybindManager(dstMm);
        ProfileManager dstPm = new ProfileManager(tempDir.resolve("dst"), dstMm, new ThemeManager(), dstKm);
        dstPm.importShareCode(shareCode, "imported-multi");

        assertEquals(List.of(binding1, binding2), dstKm.getMultiBindings());

        // 3. Switching to a newly saved profile with 0 multi-keybinds clears previous multi-keybinds
        srcKm.clearMultiBindings();
        srcPm.saveProfile("empty-multi");
        String emptyShareCode = srcPm.exportShareCode("empty-multi");
        dstPm.importShareCode(emptyShareCode, "cleared");
        assertTrue(dstKm.getMultiBindings().isEmpty());

        // 4. Backward compatibility: legacy share code without "multiKeybinds" imports cleanly
        JsonObject legacy = new JsonObject();
        legacy.addProperty("schemaVersion", 1);
        legacy.addProperty("name", "legacy");
        legacy.add("theme", new JsonObject());
        String legacyCode = ProfileManager.encodeShareCode(legacy);
        assertDoesNotThrow(() -> dstPm.importShareCode(legacyCode, "legacy-imported"));
    }
}
