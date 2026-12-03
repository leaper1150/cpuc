package dev.cpuc.core.input;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.ModuleManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import org.lwjgl.glfw.GLFW;

/**
 * Centralized manager for all global CPUC keybinds and per-module {@link KeybindSetting}s.
 * Supports HOLD/TOGGLE activation semantics, CPUC-vs-CPUC and CPUC-vs-Vanilla conflict detection,
 * and headless-safe GLFW key display badges.
 */
public final class KeybindManager {
    public static final String BIND_CLICKGUI = "clickgui";
    public static final String BIND_HUD_EDITOR = "hud_editor";
    public static final String BIND_ZOOM = "zoom";
    public static final String BIND_FREELOOK = "freelook";
    public static final String BIND_SNAPLOOK = "snaplook";
    public static final String BIND_SCOREBOARD_TOGGLE = "scoreboard_toggle";
    public static final String BIND_WAYPOINTS_TOGGLE = "waypoints_toggle";
    public static final String BIND_SLOT_LOCK = "slot_lock";

    public static final int ACTION_RELEASE = GLFW.GLFW_RELEASE; // 0
    public static final int ACTION_PRESS = GLFW.GLFW_PRESS;     // 1
    public static final int ACTION_REPEAT = GLFW.GLFW_REPEAT;   // 2

    private final ModuleManager moduleManager;
    private final Map<String, KeybindEntry> globalBinds = new LinkedHashMap<>();
    private final Map<String, Boolean> globalActiveState = new HashMap<>();
    private final Map<String, List<Runnable>> globalTriggerListeners = new HashMap<>();
    private final Map<String, List<Consumer<Boolean>>> globalStateListeners = new HashMap<>();
    private final Set<String> heldModuleIds = new HashSet<>();

    public KeybindManager(ModuleManager moduleManager) {
        this.moduleManager = Objects.requireNonNull(moduleManager, "moduleManager");
        registerDefaultGlobalBinds();
    }

    private void registerDefaultGlobalBinds() {
        registerGlobal(BIND_CLICKGUI, "ClickGUI", "Open the CPUC control center", GLFW.GLFW_KEY_RIGHT_SHIFT, BindMode.TOGGLE);
        registerGlobal(BIND_HUD_EDITOR, "HUD Editor", "Open the interactive HUD layout editor", GLFW.GLFW_KEY_RIGHT_CONTROL, BindMode.TOGGLE);
        registerGlobal(BIND_ZOOM, "Zoom", "Smooth cinematic optics zoom", GLFW.GLFW_KEY_C, BindMode.HOLD);
        registerGlobal(BIND_FREELOOK, "Freelook", "360-degree decoupled camera orbit", GLFW.GLFW_KEY_LEFT_ALT, BindMode.HOLD);
        registerGlobal(BIND_SNAPLOOK, "Snaplook", "Instant rear-view perspective check", GLFW.GLFW_KEY_V, BindMode.HOLD);
        registerGlobal(BIND_SCOREBOARD_TOGGLE, "Scoreboard Toggle", "Quickly toggle sidebar scoreboard visibility", KeybindSetting.UNBOUND, BindMode.TOGGLE);
        registerGlobal(BIND_WAYPOINTS_TOGGLE, "Waypoints Toggle", "Quickly toggle 3D waypoint beacons", KeybindSetting.UNBOUND, BindMode.TOGGLE);
        registerGlobal(BIND_SLOT_LOCK, "Slot Lock", "Lock/unlock currently selected hotbar slot", KeybindSetting.UNBOUND, BindMode.TOGGLE);
    }

    public KeybindEntry registerGlobal(String id, String displayName, String description, int defaultKey, BindMode defaultMode) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Global keybind id must not be blank");
        }
        String key = id.trim();
        if (globalBinds.containsKey(key)) {
            throw new IllegalArgumentException("Duplicate global keybind id: " + key);
        }
        KeybindSetting setting = new KeybindSetting(key, displayName, description, defaultKey, defaultMode);
        KeybindEntry entry = new KeybindEntry(key, displayName, "Global", setting, true, null);
        globalBinds.put(key, entry);
        globalActiveState.put(key, false);
        return entry;
    }

    public Optional<KeybindEntry> getGlobal(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(globalBinds.get(id));
    }

    public KeybindSetting requireGlobalSetting(String id) {
        return getGlobal(id)
            .map(KeybindEntry::setting)
            .orElseThrow(() -> new IllegalArgumentException("Unknown global keybind: " + id));
    }

    public List<KeybindEntry> getGlobalEntries() {
        return List.copyOf(globalBinds.values());
    }

    /**
     * Returns every managed keybind in deterministic order: all global binds followed by all module binds.
     */
    public List<KeybindEntry> getAllEntries() {
        List<KeybindEntry> all = new ArrayList<>(globalBinds.size() + moduleManager.getAll().size());
        all.addAll(globalBinds.values());
        for (Module module : moduleManager.getAll()) {
            all.add(new KeybindEntry(
                "module:" + module.getId(),
                module.getName(),
                module.getCategory().displayName(),
                module.getKeybind(),
                false,
                module
            ));
        }
        return Collections.unmodifiableList(all);
    }

    public boolean isGlobalActive(String id) {
        return Boolean.TRUE.equals(globalActiveState.get(id));
    }

    public void setGlobalActive(String id, boolean active) {
        if (!globalBinds.containsKey(id)) {
            return;
        }
        boolean prev = Boolean.TRUE.equals(globalActiveState.put(id, active));
        if (prev != active) {
            notifyGlobalState(id, active);
        }
    }

    public void onGlobalTrigger(String id, Runnable action) {
        Objects.requireNonNull(action, "action");
        globalTriggerListeners.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>()).add(action);
    }

    public void onGlobalStateChange(String id, Consumer<Boolean> listener) {
        Objects.requireNonNull(listener, "listener");
        globalStateListeners.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    /**
     * Dispatches a GLFW key or mouse button event through all global and module bindings.
     *
     * @param keyCode    GLFW key code (32..348) or GLFW mouse button (0..7)
     * @param action     {@link #ACTION_PRESS}, {@link #ACTION_RELEASE}, or {@link #ACTION_REPEAT}
     * @param screenOpen true when a GUI screen is currently open (blocks new triggers, still releases held keys)
     * @return true if at least one CPUC binding consumed/reacted to this event
     */
    public boolean onKeyAction(int keyCode, int action, boolean screenOpen) {
        if (keyCode == KeybindSetting.UNBOUND || action == ACTION_REPEAT) {
            return false;
        }
        boolean handled = false;

        if (action == ACTION_PRESS) {
            if (screenOpen) {
                return false;
            }
            for (KeybindEntry entry : globalBinds.values()) {
                KeybindSetting setting = entry.setting();
                if (setting.getKeyCode() != keyCode) {
                    continue;
                }
                handled = true;
                if (setting.getBindMode() == BindMode.HOLD) {
                    setGlobalActive(entry.id(), true);
                } else {
                    boolean next = !isGlobalActive(entry.id());
                    setGlobalActive(entry.id(), next);
                }
                notifyGlobalTrigger(entry.id());
            }

            for (Module module : moduleManager.getAll()) {
                KeybindSetting setting = module.getKeybind();
                if (setting.getKeyCode() != keyCode) {
                    continue;
                }
                handled = true;
                if (setting.getBindMode() == BindMode.HOLD) {
                    heldModuleIds.add(module.getId());
                    module.setEnabled(true);
                } else {
                    module.toggle();
                }
            }
        } else if (action == ACTION_RELEASE) {
            for (KeybindEntry entry : globalBinds.values()) {
                KeybindSetting setting = entry.setting();
                if (setting.getKeyCode() == keyCode && setting.getBindMode() == BindMode.HOLD && isGlobalActive(entry.id())) {
                    setGlobalActive(entry.id(), false);
                    handled = true;
                }
            }
            for (Module module : moduleManager.getAll()) {
                KeybindSetting setting = module.getKeybind();
                if (setting.getKeyCode() == keyCode && setting.getBindMode() == BindMode.HOLD && heldModuleIds.remove(module.getId())) {
                    module.setEnabled(false);
                    handled = true;
                }
            }
        }

        return handled;
    }

    /**
     * Releases all currently held HOLD-mode global and module bindings (e.g. on focus loss or screen open).
     */
    public void releaseAllHeld() {
        for (KeybindEntry entry : globalBinds.values()) {
            if (entry.setting().getBindMode() == BindMode.HOLD && isGlobalActive(entry.id())) {
                setGlobalActive(entry.id(), false);
            }
        }
        for (String moduleId : new ArrayList<>(heldModuleIds)) {
            heldModuleIds.remove(moduleId);
            moduleManager.getById(moduleId).ifPresent(m -> m.setEnabled(false));
        }
    }

    public void resetGlobalsToDefaults() {
        for (KeybindEntry entry : globalBinds.values()) {
            entry.setting().reset();
            setGlobalActive(entry.id(), false);
        }
    }

    /**
     * Detects both CPUC-vs-CPUC and CPUC-vs-Vanilla keybind conflicts across all bound keys.
     */
    public List<KeyConflict> detectConflicts(Collection<VanillaKeyInfo> vanillaKeys) {
        List<KeybindEntry> entries = getAllEntries();
        List<KeyConflict> conflicts = new ArrayList<>();

        // 1. CPUC vs CPUC (deduplicated unordered pairs)
        for (int i = 0; i < entries.size(); i++) {
            KeybindEntry a = entries.get(i);
            int keyA = a.setting().getKeyCode();
            if (keyA == KeybindSetting.UNBOUND) {
                continue;
            }
            for (int j = i + 1; j < entries.size(); j++) {
                KeybindEntry b = entries.get(j);
                if (b.setting().getKeyCode() == keyA) {
                    conflicts.add(new KeyConflict(
                        keyA,
                        getKeyDisplayName(keyA),
                        ConflictType.CPUC_VS_CPUC,
                        a.id(),
                        a.displayName(),
                        b.id(),
                        b.displayName()
                    ));
                }
            }
        }

        // 2. CPUC vs Vanilla Minecraft bindings
        if (vanillaKeys != null && !vanillaKeys.isEmpty()) {
            for (KeybindEntry entry : entries) {
                int key = entry.setting().getKeyCode();
                if (key == KeybindSetting.UNBOUND) {
                    continue;
                }
                boolean entryIsMouse = entry.setting().isMouseButton();
                for (VanillaKeyInfo vanilla : vanillaKeys) {
                    if (vanilla == null || vanilla.glfwKey() == KeybindSetting.UNBOUND) {
                        continue;
                    }
                    if (vanilla.glfwKey() == key && vanilla.isMouse() == entryIsMouse) {
                        conflicts.add(new KeyConflict(
                            key,
                            getKeyDisplayName(key),
                            ConflictType.CPUC_VS_VANILLA,
                            entry.id(),
                            entry.displayName(),
                            vanilla.id(),
                            vanilla.displayName()
                        ));
                    }
                }
            }
        }

        return Collections.unmodifiableList(conflicts);
    }

    /**
     * Returns all conflicts involving a specific CPUC entry id (for rendering per-row warning badges).
     */
    public List<KeyConflict> getConflictsFor(String entryId, Collection<VanillaKeyInfo> vanillaKeys) {
        if (entryId == null) {
            return List.of();
        }
        List<KeyConflict> result = new ArrayList<>();
        for (KeyConflict conflict : detectConflicts(vanillaKeys)) {
            if (entryId.equals(conflict.sourceId())
                || (conflict.type() == ConflictType.CPUC_VS_CPUC && entryId.equals(conflict.otherId()))) {
                result.add(conflict);
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Extracts {@link VanillaKeyInfo} entries from Minecraft's live {@link Options#keyMappings}.
     */
    public static List<VanillaKeyInfo> extractVanillaKeys(Options options) {
        if (options == null || options.keyMappings == null) {
            return List.of();
        }
        List<VanillaKeyInfo> list = new ArrayList<>(options.keyMappings.length);
        for (KeyMapping mapping : options.keyMappings) {
            if (mapping == null || mapping.isUnbound()) {
                continue;
            }
            InputConstants.Key boundKey = InputConstants.getKey(mapping.saveString());
            if (boundKey == null || boundKey.equals(InputConstants.UNKNOWN)) {
                continue;
            }
            boolean isMouse = boundKey.getType() == InputConstants.Type.MOUSE;
            if (boundKey.getType() == InputConstants.Type.SCANCODE) {
                continue;
            }
            list.add(new VanillaKeyInfo(mapping.getName(), mapping.getName(), boundKey.getValue(), isMouse));
        }
        return Collections.unmodifiableList(list);
    }

    /**
     * Returns a compact, human-readable uppercase badge label for any GLFW key or mouse button code.
     * Pure Java lookup with zero native GLFW calls so it works identically in headless unit tests.
     */
    public static String getKeyDisplayName(int glfwKey) {
        if (glfwKey == KeybindSetting.UNBOUND) {
            return "NONE";
        }
        return switch (glfwKey) {
            // Mouse buttons (0..7)
            case GLFW.GLFW_MOUSE_BUTTON_1 -> "LMB";
            case GLFW.GLFW_MOUSE_BUTTON_2 -> "RMB";
            case GLFW.GLFW_MOUSE_BUTTON_3 -> "MMB";
            case GLFW.GLFW_MOUSE_BUTTON_4 -> "MB4";
            case GLFW.GLFW_MOUSE_BUTTON_5 -> "MB5";
            case GLFW.GLFW_MOUSE_BUTTON_6 -> "MB6";
            case GLFW.GLFW_MOUSE_BUTTON_7 -> "MB7";
            case GLFW.GLFW_MOUSE_BUTTON_8 -> "MB8";

            // Modifiers
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "LSHIFT";
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "RSHIFT";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "LCTRL";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "RCTRL";
            case GLFW.GLFW_KEY_LEFT_ALT -> "LALT";
            case GLFW.GLFW_KEY_RIGHT_ALT -> "RALT";
            case GLFW.GLFW_KEY_LEFT_SUPER -> "LSUPER";
            case GLFW.GLFW_KEY_RIGHT_SUPER -> "RSUPER";

            // Special / navigation keys
            case GLFW.GLFW_KEY_SPACE -> "SPACE";
            case GLFW.GLFW_KEY_TAB -> "TAB";
            case GLFW.GLFW_KEY_ENTER -> "ENTER";
            case GLFW.GLFW_KEY_ESCAPE -> "ESC";
            case GLFW.GLFW_KEY_BACKSPACE -> "BKSP";
            case GLFW.GLFW_KEY_DELETE -> "DEL";
            case GLFW.GLFW_KEY_INSERT -> "INS";
            case GLFW.GLFW_KEY_HOME -> "HOME";
            case GLFW.GLFW_KEY_END -> "END";
            case GLFW.GLFW_KEY_PAGE_UP -> "PGUP";
            case GLFW.GLFW_KEY_PAGE_DOWN -> "PGDN";
            case GLFW.GLFW_KEY_CAPS_LOCK -> "CAPS";
            case GLFW.GLFW_KEY_SCROLL_LOCK -> "SCRLK";
            case GLFW.GLFW_KEY_NUM_LOCK -> "NUMLK";
            case GLFW.GLFW_KEY_PRINT_SCREEN -> "PRTSC";
            case GLFW.GLFW_KEY_PAUSE -> "PAUSE";
            case GLFW.GLFW_KEY_UP -> "UP";
            case GLFW.GLFW_KEY_DOWN -> "DOWN";
            case GLFW.GLFW_KEY_LEFT -> "LEFT";
            case GLFW.GLFW_KEY_RIGHT -> "RIGHT";

            // Punctuation
            case GLFW.GLFW_KEY_GRAVE_ACCENT -> "`";
            case GLFW.GLFW_KEY_MINUS -> "-";
            case GLFW.GLFW_KEY_EQUAL -> "=";
            case GLFW.GLFW_KEY_LEFT_BRACKET -> "[";
            case GLFW.GLFW_KEY_RIGHT_BRACKET -> "]";
            case GLFW.GLFW_KEY_BACKSLASH -> "\\";
            case GLFW.GLFW_KEY_SEMICOLON -> ";";
            case GLFW.GLFW_KEY_APOSTROPHE -> "'";
            case GLFW.GLFW_KEY_COMMA -> ",";
            case GLFW.GLFW_KEY_PERIOD -> ".";
            case GLFW.GLFW_KEY_SLASH -> "/";

            // Numpad
            case GLFW.GLFW_KEY_KP_DECIMAL -> "NUM.";
            case GLFW.GLFW_KEY_KP_DIVIDE -> "NUM/";
            case GLFW.GLFW_KEY_KP_MULTIPLY -> "NUM*";
            case GLFW.GLFW_KEY_KP_SUBTRACT -> "NUM-";
            case GLFW.GLFW_KEY_KP_ADD -> "NUM+";
            case GLFW.GLFW_KEY_KP_ENTER -> "NUMENT";
            case GLFW.GLFW_KEY_KP_EQUAL -> "NUM=";

            default -> {
                if (glfwKey >= GLFW.GLFW_KEY_0 && glfwKey <= GLFW.GLFW_KEY_9) {
                    yield String.valueOf((char) ('0' + (glfwKey - GLFW.GLFW_KEY_0)));
                }
                if (glfwKey >= GLFW.GLFW_KEY_A && glfwKey <= GLFW.GLFW_KEY_Z) {
                    yield String.valueOf((char) ('A' + (glfwKey - GLFW.GLFW_KEY_A)));
                }
                if (glfwKey >= GLFW.GLFW_KEY_F1 && glfwKey <= GLFW.GLFW_KEY_F25) {
                    yield "F" + (1 + (glfwKey - GLFW.GLFW_KEY_F1));
                }
                if (glfwKey >= GLFW.GLFW_KEY_KP_0 && glfwKey <= GLFW.GLFW_KEY_KP_9) {
                    yield "NUM" + (glfwKey - GLFW.GLFW_KEY_KP_0);
                }
                yield "KEY " + glfwKey;
            }
        };
    }

    private void notifyGlobalTrigger(String id) {
        List<Runnable> listeners = globalTriggerListeners.get(id);
        if (listeners != null) {
            for (Runnable r : listeners) {
                r.run();
            }
        }
    }

    private void notifyGlobalState(String id, boolean active) {
        List<Consumer<Boolean>> listeners = globalStateListeners.get(id);
        if (listeners != null) {
            for (Consumer<Boolean> l : listeners) {
                l.accept(active);
            }
        }
    }

    public record KeybindEntry(
        String id,
        String displayName,
        String category,
        KeybindSetting setting,
        boolean global,
        Module module
    ) {
        public KeybindEntry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(displayName, "displayName");
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(setting, "setting");
        }
    }

    public record VanillaKeyInfo(String id, String displayName, int glfwKey, boolean isMouse) {
        public VanillaKeyInfo {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(displayName, "displayName");
        }

        public static VanillaKeyInfo keyboard(String id, String displayName, int glfwKey) {
            return new VanillaKeyInfo(id, displayName, glfwKey, false);
        }

        public static VanillaKeyInfo mouse(String id, String displayName, int glfwButton) {
            return new VanillaKeyInfo(id, displayName, glfwButton, true);
        }
    }

    public enum ConflictType {
        CPUC_VS_CPUC,
        CPUC_VS_VANILLA
    }

    public record KeyConflict(
        int glfwKey,
        String keyDisplayName,
        ConflictType type,
        String sourceId,
        String sourceName,
        String otherId,
        String otherName
    ) {
    }
}
