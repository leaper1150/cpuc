package dev.cpuc.core.input;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.KeybindSetting;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * First-class multi-action keybind binding a single GLFW key or mouse button to an ordered
 * sequence of legit client-side CPUC actions (module toggles/enables/disables, theme/profile
 * switches, training drills, or global UI triggers).
 */
public final class MultiActionBinding {

    public enum ActionType {
        TOGGLE_MODULE("Toggle Module"),
        ENABLE_MODULE("Enable Module"),
        DISABLE_MODULE("Disable Module"),
        SWITCH_THEME("Switch Theme"),
        SWITCH_PROFILE("Switch Profile"),
        START_DRILL("Start Drill"),
        TRIGGER_GLOBAL("Global Action");

        private final String displayName;

        ActionType(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        public boolean isModuleAction() {
            return this == TOGGLE_MODULE || this == ENABLE_MODULE || this == DISABLE_MODULE;
        }
    }

    public record ActionStep(ActionType type, String targetId, String displayLabel) {
        public ActionStep {
            Objects.requireNonNull(type, "type");
            if (targetId == null || targetId.isBlank()) {
                throw new IllegalArgumentException("ActionStep targetId must not be blank");
            }
            targetId = targetId.trim();
            displayLabel = (displayLabel == null || displayLabel.isBlank()) ? targetId : displayLabel.trim();
        }

        public JsonObject serialize() {
            JsonObject obj = new JsonObject();
            obj.addProperty("type", type.name());
            obj.addProperty("targetId", targetId);
            obj.addProperty("displayLabel", displayLabel);
            return obj;
        }

        public static ActionStep deserialize(JsonElement element) {
            if (element == null || !element.isJsonObject()) {
                return null;
            }
            JsonObject obj = element.getAsJsonObject();
            String typeStr = readString(obj, "type");
            String targetId = readString(obj, "targetId");
            if (typeStr == null || targetId == null || targetId.isBlank()) {
                return null;
            }
            ActionType parsedType;
            try {
                parsedType = ActionType.valueOf(typeStr.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
            String label = readString(obj, "displayLabel");
            return new ActionStep(parsedType, targetId, label);
        }
    }

    private final String id;
    private String name;
    private int keyCode;
    private BindMode bindMode;
    private final List<ActionStep> steps = new ArrayList<>();

    public MultiActionBinding(String id, String name, int keyCode, BindMode bindMode, Collection<ActionStep> steps) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("MultiActionBinding id must not be blank");
        }
        this.id = id.trim();
        this.name = (name == null || name.isBlank()) ? this.id : name.trim();
        this.keyCode = sanitizeKey(keyCode);
        this.bindMode = bindMode == null ? BindMode.TOGGLE : bindMode;
        if (steps != null) {
            for (ActionStep step : steps) {
                if (step != null) {
                    addStep(step);
                }
            }
        }
    }

    public MultiActionBinding(String id, String name, int keyCode, BindMode bindMode) {
        this(id, name, keyCode, bindMode, List.of());
    }

    private static int sanitizeKey(int code) {
        return code < 0 ? KeybindSetting.UNBOUND : code;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        if (name == null || name.isBlank()) {
            return;
        }
        this.name = name.trim();
    }

    public int getKeyCode() {
        return keyCode;
    }

    public void setKeyCode(int keyCode) {
        this.keyCode = sanitizeKey(keyCode);
    }

    public boolean isBound() {
        return keyCode != KeybindSetting.UNBOUND;
    }

    public boolean isMouseButton() {
        return keyCode >= 0 && keyCode <= KeybindSetting.MAX_MOUSE_BUTTON;
    }

    public BindMode getBindMode() {
        return bindMode;
    }

    public void setBindMode(BindMode bindMode) {
        this.bindMode = Objects.requireNonNull(bindMode, "bindMode");
    }

    public List<ActionStep> getSteps() {
        return Collections.unmodifiableList(steps);
    }

    /**
     * Appends an action step if an equivalent (type, targetId) step is not already present.
     *
     * @return true if the step was added, false if it was already present
     */
    public boolean addStep(ActionStep step) {
        Objects.requireNonNull(step, "step");
        for (ActionStep existing : steps) {
            if (existing.type() == step.type() && existing.targetId().equals(step.targetId())) {
                return false;
            }
        }
        steps.add(step);
        return true;
    }

    public boolean removeStep(int index) {
        if (index < 0 || index >= steps.size()) {
            return false;
        }
        steps.remove(index);
        return true;
    }

    public boolean removeMatchingStep(ActionType type, String targetId) {
        if (type == null || targetId == null || targetId.isBlank()) {
            return false;
        }
        String trimmed = targetId.trim();
        return steps.removeIf(step -> step.type() == type && step.targetId().equals(trimmed));
    }

    public boolean isEmpty() {
        return steps.isEmpty();
    }

    public JsonObject serialize() {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", id);
        obj.addProperty("name", name);
        obj.addProperty("keyCode", keyCode);
        obj.addProperty("bindMode", bindMode.name());
        JsonArray stepsArr = new JsonArray();
        for (ActionStep step : steps) {
            stepsArr.add(step.serialize());
        }
        obj.add("steps", stepsArr);
        return obj;
    }

    public static MultiActionBinding deserialize(JsonObject obj) {
        if (obj == null) {
            return null;
        }
        String id = readString(obj, "id");
        if (id == null || id.isBlank()) {
            id = "multi_" + UUID.randomUUID().toString().substring(0, 8);
        }
        String name = readString(obj, "name");

        int keyCode = KeybindSetting.UNBOUND;
        if (hasNumber(obj, "keyCode")) {
            keyCode = obj.get("keyCode").getAsInt();
        } else if (hasNumber(obj, "key")) {
            keyCode = obj.get("key").getAsInt();
        }

        BindMode mode = BindMode.TOGGLE;
        String modeStr = readString(obj, "bindMode");
        if (modeStr == null) {
            modeStr = readString(obj, "mode");
        }
        if (modeStr != null && !modeStr.isBlank()) {
            try {
                mode = BindMode.valueOf(modeStr.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // Keep TOGGLE fallback for unknown modes
            }
        }

        List<ActionStep> parsedSteps = new ArrayList<>();
        if (obj.has("steps") && obj.get("steps").isJsonArray()) {
            for (JsonElement elem : obj.getAsJsonArray("steps")) {
                ActionStep step = ActionStep.deserialize(elem);
                if (step != null) {
                    parsedSteps.add(step);
                }
            }
        }

        return new MultiActionBinding(id, name, keyCode, mode, parsedSteps);
    }

    private static String readString(JsonObject obj, String key) {
        if (obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsJsonPrimitive().isString()) {
            return obj.get(key).getAsString();
        }
        return null;
    }

    private static boolean hasNumber(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsJsonPrimitive().isNumber();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MultiActionBinding that)) return false;
        return keyCode == that.keyCode
            && id.equals(that.id)
            && name.equals(that.name)
            && bindMode == that.bindMode
            && steps.equals(that.steps);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, keyCode, bindMode, steps);
    }

    @Override
    public String toString() {
        return "MultiActionBinding[id=" + id
            + ", name=" + name
            + ", keyCode=" + keyCode
            + ", bindMode=" + bindMode
            + ", steps=" + steps.size() + "]";
    }
}
