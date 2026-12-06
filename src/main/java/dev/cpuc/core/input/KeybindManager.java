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
    private final Map<String, MultiActionBinding> multiBindings = new LinkedHashMap<>();
    private final Map<String, Map<String, Boolean>> heldMultiStates = new LinkedHashMap<>();
    private Consumer<MultiActionBinding.ActionStep> externalActionHandler;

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
     * Registers an external action callback for non-module/non-global {@link MultiActionBinding.ActionStep}s
     * such as {@code SWITCH_THEME}, {@code SWITCH_PROFILE}, and {@code START_DRILL}.
     */
    public void setExternalActionHandler(Consumer<MultiActionBinding.ActionStep> handler) {
        this.externalActionHandler = handler;
    }

    public List<MultiActionBinding> getMultiBindings() {
        return List.copyOf(multiBindings.values());
    }

    public Optional<MultiActionBinding> getMultiBinding(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(multiBindings.get(id));
    }

    public MultiActionBinding addMultiBinding(MultiActionBinding binding) {
        Objects.requireNonNull(binding, "binding");
        multiBindings.put(binding.getId(), binding);
        return binding;
    }

    public boolean removeMultiBinding(String id) {
        if (id == null) {
            return false;
        }
        heldMultiStates.remove(id);
        return multiBindings.remove(id) != null;
    }

    public void clearMultiBindings() {
        multiBindings.clear();
        heldMultiStates.clear();
    }

    /**
     * Appends {@code step} to an existing {@link MultiActionBinding} bound to {@code keyCode},
     * or creates a new binding named {@code "Multi (<KEY>)"} if none exists for that key.
     * Duplicate (type, targetId) steps are ignored.
     */
    public MultiActionBinding addStepToKey(int keyCode, BindMode mode, MultiActionBinding.ActionStep step) {
        Objects.requireNonNull(step, "step");
        if (keyCode < 0) {
            throw new IllegalArgumentException("Cannot add multi-action step to UNBOUND key");
        }
        for (MultiActionBinding existing : multiBindings.values()) {
            if (existing.getKeyCode() == keyCode) {
                existing.addStep(step);
                return existing;
            }
        }
        String id = generateMultiBindingId(keyCode);
        String name = "Multi (" + getKeyDisplayName(keyCode) + ")";
        BindMode effectiveMode = mode == null ? BindMode.TOGGLE : mode;
        MultiActionBinding created = new MultiActionBinding(id, name, keyCode, effectiveMode, List.of(step));
        multiBindings.put(created.getId(), created);
        return created;
    }

    /**
     * Removes a step by index from the given {@link MultiActionBinding}, automatically removing
     * the binding itself if no steps remain.
     */
    public void removeStepFromBinding(String bindingId, int stepIndex) {
        if (bindingId == null) {
            return;
        }
        MultiActionBinding binding = multiBindings.get(bindingId);
        if (binding == null) {
            return;
        }
        binding.removeStep(stepIndex);
        if (binding.isEmpty()) {
            multiBindings.remove(bindingId);
            heldMultiStates.remove(bindingId);
        }
    }

    private String generateMultiBindingId(int keyCode) {
        String base = "multi_" + keyCode;
        if (!multiBindings.containsKey(base)) {
            return base;
        }
        int suffix = 2;
        while (multiBindings.containsKey(base + "_" + suffix)) {
            suffix++;
        }
        return base + "_" + suffix;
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

            for (MultiActionBinding binding : new ArrayList<>(multiBindings.values())) {
                if (binding.getKeyCode() != keyCode || binding.isEmpty()) {
                    continue;
                }
                handled = true;
                if (binding.getBindMode() == BindMode.HOLD && !heldMultiStates.containsKey(binding.getId())) {
                    Map<String, Boolean> snapshot = new LinkedHashMap<>();
                    for (MultiActionBinding.ActionStep step : binding.getSteps()) {
                        if (step.type().isModuleAction()) {
                            moduleManager.getById(step.targetId())
                                .ifPresent(m -> snapshot.putIfAbsent(m.getId(), m.isEnabled()));
                        }
                    }
                    heldMultiStates.put(binding.getId(), snapshot);
                }
                for (MultiActionBinding.ActionStep step : binding.getSteps()) {
                    executeMultiActionStep(step);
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
            for (MultiActionBinding binding : new ArrayList<>(multiBindings.values())) {
                if (binding.getKeyCode() == keyCode && binding.getBindMode() == BindMode.HOLD) {
                    Map<String, Boolean> previousStates = heldMultiStates.remove(binding.getId());
                    if (previousStates != null) {
                        restoreModuleStates(previousStates);
                        handled = true;
                    }
                }
            }
        }

        return handled;
    }

    private void executeMultiActionStep(MultiActionBinding.ActionStep step) {
        switch (step.type()) {
            case TOGGLE_MODULE -> moduleManager.getById(step.targetId()).ifPresent(Module::toggle);
            case ENABLE_MODULE -> moduleManager.getById(step.targetId()).ifPresent(m -> m.setEnabled(true));
            case DISABLE_MODULE -> moduleManager.getById(step.targetId()).ifPresent(m -> m.setEnabled(false));
            case TRIGGER_GLOBAL -> notifyGlobalTrigger(step.targetId());
            case SWITCH_THEME, SWITCH_PROFILE, START_DRILL -> {
                Consumer<MultiActionBinding.ActionStep> handler = this.externalActionHandler;
                if (handler != null) {
                    handler.accept(step);
                }
            }
        }
    }

    private void restoreModuleStates(Map<String, Boolean> previousStates) {
        for (Map.Entry<String, Boolean> entry : previousStates.entrySet()) {
            moduleManager.getById(entry.getKey()).ifPresent(m -> m.setEnabled(entry.getValue()));
        }
    }

    /**
     * Releases all currently held HOLD-mode global, module, and multi-action bindings (e.g. on focus loss or screen open).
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
        if (!heldMultiStates.isEmpty()) {
            List<Map<String, Boolean>> snapshots = new ArrayList<>(heldMultiStates.values());
            heldMultiStates.clear();
            for (Map<String, Boolean> snapshot : snapshots) {
                restoreModuleStates(snapshot);
            }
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
     * Computes a per-key summary aggregating single CPUC entries, multi-action bindings,
     * and vanilla Minecraft bindings for visual keyboard rendering.
     */
    public KeySummary getKeySummary(int keyCode, Collection<VanillaKeyInfo> vanillaKeys) {
        return buildKeySummary(keyCode, getAllEntries(), vanillaKeys);
    }

    /**
     * Builds an ordered keyCode -> {@link KeySummary} lookup map across the requested key codes.
     */
    public Map<Integer, KeySummary> buildKeyboardMap(Collection<Integer> keyCodes, Collection<VanillaKeyInfo> vanillaKeys) {
        if (keyCodes == null || keyCodes.isEmpty()) {
            return Map.of();
        }
        List<KeybindEntry> allEntries = getAllEntries();
        Map<Integer, KeySummary> map = new LinkedHashMap<>(keyCodes.size());
        for (Integer keyCode : keyCodes) {
            if (keyCode != null) {
                map.put(keyCode, buildKeySummary(keyCode, allEntries, vanillaKeys));
            }
        }
        return Collections.unmodifiableMap(map);
    }

    private KeySummary buildKeySummary(int keyCode, List<KeybindEntry> allEntries, Collection<VanillaKeyInfo> vanillaKeys) {
        if (keyCode < 0) {
            return new KeySummary(KeybindSetting.UNBOUND, getKeyDisplayName(KeybindSetting.UNBOUND), List.of(), List.of(), List.of());
        }
        boolean isMouse = keyCode <= KeybindSetting.MAX_MOUSE_BUTTON;

        List<KeybindEntry> matchedEntries = new ArrayList<>();
        for (KeybindEntry entry : allEntries) {
            if (entry.setting().getKeyCode() == keyCode) {
                matchedEntries.add(entry);
            }
        }

        List<MultiActionBinding> matchedMulti = new ArrayList<>();
        for (MultiActionBinding binding : multiBindings.values()) {
            if (binding.getKeyCode() == keyCode) {
                matchedMulti.add(binding);
            }
        }

        List<VanillaKeyInfo> matchedVanilla = new ArrayList<>();
        if (vanillaKeys != null && !vanillaKeys.isEmpty()) {
            for (VanillaKeyInfo vanilla : vanillaKeys) {
                if (vanilla != null && vanilla.glfwKey() == keyCode && vanilla.isMouse() == isMouse) {
                    matchedVanilla.add(vanilla);
                }
            }
        }

        return new KeySummary(keyCode, getKeyDisplayName(keyCode), matchedEntries, matchedMulti, matchedVanilla);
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
     * Rebinds a live Minecraft vanilla {@link KeyMapping} (by {@link KeyMapping#getName()})
     * to the given GLFW key/mouse code (or {@link KeybindSetting#UNBOUND} to unbind) and saves {@code options.txt}.
     *
     * @return {@code true} if the matching vanilla keybind was found and updated
     */
    public static boolean rebindVanillaKey(Options options, String mappingName, int keyCode) {
        if (options == null || options.keyMappings == null || mappingName == null || mappingName.isBlank()) {
            return false;
        }
        for (KeyMapping mapping : options.keyMappings) {
            if (mapping != null && mappingName.equals(mapping.getName())) {
                InputConstants.Key newKey;
                if (keyCode == KeybindSetting.UNBOUND) {
                    newKey = InputConstants.UNKNOWN;
                } else if (keyCode <= KeybindSetting.MAX_MOUSE_BUTTON) {
                    newKey = InputConstants.Type.MOUSE.getOrCreate(keyCode);
                } else {
                    newKey = InputConstants.Type.KEYSYM.getOrCreate(keyCode);
                }
                mapping.setKey(newKey);
                KeyMapping.resetMapping();
                options.save();
                return true;
            }
        }
        return false;
    }

    /**
     * Returns a clean human-readable label for a vanilla {@link KeyMapping} translation key
     * (e.g. {@code "key.hotbar.9"} -> {@code "Hotbar Slot 9"}, {@code "key.swapOffhand"} -> {@code "Swap Offhand"}).
     */
    public static String friendlyVanillaName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "";
        }
        if (rawName.startsWith("key.hotbar.")) {
            return "Hotbar Slot " + rawName.substring("key.hotbar.".length());
        }
        return switch (rawName) {
            case "key.swapOffhand" -> "Swap Offhand";
            case "key.attack" -> "Attack / Destroy";
            case "key.use" -> "Use Item / Place";
            case "key.sprint" -> "Sprint";
            case "key.sneak" -> "Sneak";
            case "key.jump" -> "Jump";
            case "key.forward" -> "Walk Forward";
            case "key.back" -> "Walk Backward";
            case "key.left" -> "Strafe Left";
            case "key.right" -> "Strafe Right";
            case "key.drop" -> "Drop Item";
            case "key.inventory" -> "Inventory";
            case "key.pickItem" -> "Pick Block";
            case "key.togglePerspective" -> "Toggle Perspective";
            case "key.playerlist" -> "Player List";
            case "key.chat" -> "Open Chat";
            case "key.command" -> "Open Command";
            case "key.screenshot" -> "Screenshot";
            case "key.fullscreen" -> "Fullscreen";
            case "key.advancements" -> "Advancements";
            default -> {
                String s = rawName.startsWith("key.") ? rawName.substring(4) : rawName;
                int dot = s.lastIndexOf('.');
                if (dot >= 0 && dot + 1 < s.length()) {
                    s = s.substring(dot + 1);
                }
                StringBuilder sb = new StringBuilder(s.length() + 4);
                for (int i = 0; i < s.length(); i++) {
                    char c = s.charAt(i);
                    if (i == 0) {
                        sb.append(Character.toUpperCase(c));
                    } else if (Character.isUpperCase(c)) {
                        sb.append(' ').append(c);
                    } else if (c == '_' || c == '.') {
                        sb.append(' ');
                    } else {
                        sb.append(c);
                    }
                }
                yield sb.toString().trim();
            }
        };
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

    public record KeySummary(
        int keyCode,
        String keyLabel,
        List<KeybindEntry> cpucEntries,
        List<MultiActionBinding> multiBindings,
        List<VanillaKeyInfo> vanillaBindings
    ) {
        public KeySummary {
            Objects.requireNonNull(keyLabel, "keyLabel");
            cpucEntries = cpucEntries == null ? List.of() : List.copyOf(cpucEntries);
            multiBindings = multiBindings == null ? List.of() : List.copyOf(multiBindings);
            vanillaBindings = vanillaBindings == null ? List.of() : List.copyOf(vanillaBindings);
        }

        public int totalCpucActionCount() {
            int count = cpucEntries.size();
            for (MultiActionBinding binding : multiBindings) {
                count += binding.getSteps().size();
            }
            return count;
        }

        public boolean isBound() {
            return totalCpucActionCount() > 0;
        }

        public boolean isMultiAction() {
            return totalCpucActionCount() >= 2;
        }

        public boolean hasVanillaOnly() {
            return totalCpucActionCount() == 0 && !vanillaBindings.isEmpty();
        }

        public boolean hasVanillaOverlap() {
            return totalCpucActionCount() > 0 && !vanillaBindings.isEmpty();
        }
    }
}
