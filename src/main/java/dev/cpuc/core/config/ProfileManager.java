package dev.cpuc.core.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.input.MultiActionBinding;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.core.module.Setting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemeManager;
import dev.cpuc.core.theme.ThemePresets;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Manages named CPUC configuration profiles ({@code <configDir>/profiles/<name>.json}),
 * top-level client preferences ({@code <configDir>/state.json}), and compact share codes
 * ({@code CPUC1:<Base64Url(GZIP(compactJson))>}) with zip-bomb protection.
 */
public final class ProfileManager {
    public static final String SHARE_CODE_PREFIX = "CPUC1:";
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_DECOMPRESSED_BYTES = 256 * 1024; // 256 KiB cap against zip bombs
    private static final int MAX_ENCODED_CHARS = 512 * 1024;
    private static final Pattern VALID_PROFILE_NAME = Pattern.compile("^[A-Za-z0-9 _-]{1,48}$");

    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Gson COMPACT_GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final Path configDir;
    private final Path profilesDir;
    private final Path stateFile;
    private final ModuleManager moduleManager;
    private final ThemeManager themeManager;
    private final KeybindManager keybindManager;
    private final ClientState state = new ClientState();

    public ProfileManager(
        Path configDir,
        ModuleManager moduleManager,
        ThemeManager themeManager,
        KeybindManager keybindManager
    ) {
        this.configDir = Objects.requireNonNull(configDir, "configDir");
        this.profilesDir = configDir.resolve("profiles");
        this.stateFile = configDir.resolve("state.json");
        this.moduleManager = Objects.requireNonNull(moduleManager, "moduleManager");
        this.themeManager = Objects.requireNonNull(themeManager, "themeManager");
        this.keybindManager = Objects.requireNonNull(keybindManager, "keybindManager");
    }

    public Path getConfigDir() {
        return configDir;
    }

    public Path getProfilesDir() {
        return profilesDir;
    }

    public Path getStateFile() {
        return stateFile;
    }

    public ClientState getState() {
        return state;
    }

    public String getActiveProfileName() {
        return state.getActiveProfile();
    }

    public boolean isCompetitiveSafeMode() {
        return state.isCompetitiveSafeMode();
    }

    public void setCompetitiveSafeMode(boolean enabled) {
        state.setCompetitiveSafeMode(enabled);
        moduleManager.setCompetitiveSafeMode(enabled);
    }

    public boolean isCustomTitleScreen() {
        return state.isCustomTitleScreen();
    }

    public void setCustomTitleScreen(boolean enabled) {
        state.setCustomTitleScreen(enabled);
    }

    public boolean isTactileUiSounds() {
        return state.isTactileUiSounds();
    }

    public void setTactileUiSounds(boolean enabled) {
        state.setTactileUiSounds(enabled);
    }

    public boolean isBorderlessFullscreen() {
        return state.isBorderlessFullscreen();
    }

    public void setBorderlessFullscreen(boolean enabled) {
        state.setBorderlessFullscreen(enabled);
    }

    /**
     * Loads {@code state.json} and the active profile if present; otherwise creates defaults cleanly.
     */
    public void loadAll() throws IOException {
        loadState();
        if (profileExists(state.getActiveProfile())) {
            loadProfile(state.getActiveProfile());
        } else {
            saveProfile(state.getActiveProfile());
            saveState();
        }
    }

    public void loadState() throws IOException {
        if (!Files.exists(stateFile)) {
            moduleManager.setCompetitiveSafeMode(state.isCompetitiveSafeMode());
            return;
        }
        String raw = Files.readString(stateFile, StandardCharsets.UTF_8);
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                return;
            }
            JsonObject obj = parsed.getAsJsonObject();
            if (hasString(obj, "activeProfile")) {
                String name = obj.get("activeProfile").getAsString().trim();
                if (isValidProfileName(name)) {
                    state.setActiveProfile(name);
                }
            }
            if (hasBoolean(obj, "competitiveSafeMode")) {
                state.setCompetitiveSafeMode(obj.get("competitiveSafeMode").getAsBoolean());
            }
            if (hasBoolean(obj, "customTitleScreen")) {
                state.setCustomTitleScreen(obj.get("customTitleScreen").getAsBoolean());
            }
            if (hasBoolean(obj, "tactileUiSounds")) {
                state.setTactileUiSounds(obj.get("tactileUiSounds").getAsBoolean());
            }
            if (hasBoolean(obj, "borderlessFullscreen")) {
                state.setBorderlessFullscreen(obj.get("borderlessFullscreen").getAsBoolean());
            }
            if (hasBoolean(obj, "pvpOptionsApplied")) {
                state.setPvpOptionsApplied(obj.get("pvpOptionsApplied").getAsBoolean());
            }
            if (hasBoolean(obj, "firstBootTutorialDone")) {
                state.setFirstBootTutorialDone(obj.get("firstBootTutorialDone").getAsBoolean());
            }
            if (hasString(obj, "multiplayerLastTab")) {
                state.setMultiplayerLastTab(obj.get("multiplayerLastTab").getAsString());
            }
            moduleManager.setCompetitiveSafeMode(state.isCompetitiveSafeMode());
        } catch (JsonParseException ignored) {
            // Keep default state if state.json is corrupted
        }
    }

    public void saveState() throws IOException {
        Files.createDirectories(configDir);
        JsonObject obj = new JsonObject();
        obj.addProperty("schemaVersion", SCHEMA_VERSION);
        obj.addProperty("activeProfile", state.getActiveProfile());
        obj.addProperty("competitiveSafeMode", state.isCompetitiveSafeMode());
        obj.addProperty("customTitleScreen", state.isCustomTitleScreen());
        obj.addProperty("tactileUiSounds", state.isTactileUiSounds());
        obj.addProperty("borderlessFullscreen", state.isBorderlessFullscreen());
        obj.addProperty("pvpOptionsApplied", state.isPvpOptionsApplied());
        obj.addProperty("firstBootTutorialDone", state.isFirstBootTutorialDone());
        obj.addProperty("multiplayerLastTab", state.getMultiplayerLastTab());
        writeAtomically(stateFile, PRETTY_GSON.toJson(obj));
    }

    public Path resolveProfilePath(String profileName) {
        String valid = validateProfileName(profileName);
        return profilesDir.resolve(valid + ".json");
    }

    public boolean profileExists(String profileName) {
        if (!isValidProfileName(profileName)) {
            return false;
        }
        return Files.exists(resolveProfilePath(profileName));
    }

    public List<String> listProfiles() throws IOException {
        if (!Files.isDirectory(profilesDir)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        try (Stream<Path> stream = Files.list(profilesDir)) {
            stream.filter(Files::isRegularFile).forEach(path -> {
                String fileName = path.getFileName().toString();
                if (fileName.endsWith(".json")) {
                    String base = fileName.substring(0, fileName.length() - 5);
                    if (isValidProfileName(base)) {
                        names.add(base);
                    }
                }
            });
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return Collections.unmodifiableList(names);
    }

    public void saveProfile(String profileName) throws IOException {
        String valid = validateProfileName(profileName);
        Files.createDirectories(profilesDir);
        JsonObject snapshot = captureLiveProfile(valid);
        writeAtomically(resolveProfilePath(valid), PRETTY_GSON.toJson(snapshot));
    }

    public void saveActiveProfile() throws IOException {
        saveProfile(state.getActiveProfile());
        saveState();
    }

    public void loadProfile(String profileName) throws IOException {
        String valid = validateProfileName(profileName);
        Path path = resolveProfilePath(valid);
        if (!Files.exists(path)) {
            throw new IllegalArgumentException("Profile does not exist: " + valid);
        }
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        JsonObject root = parseAndValidateProfileJson(raw);
        applyProfileJson(root);
        state.setActiveProfile(valid);
        saveState();
    }

    public boolean deleteProfile(String profileName) throws IOException {
        String valid = validateProfileName(profileName);
        Path path = resolveProfilePath(valid);
        boolean deleted = Files.deleteIfExists(path);
        if (deleted && valid.equals(state.getActiveProfile())) {
            List<String> remaining = listProfiles();
            if (!remaining.isEmpty()) {
                loadProfile(remaining.get(0));
            } else {
                state.setActiveProfile(ClientState.DEFAULT_PROFILE);
                saveState();
            }
        }
        return deleted;
    }

    public void duplicateProfile(String sourceName, String targetName) throws IOException {
        String src = validateProfileName(sourceName);
        String dst = validateProfileName(targetName);
        Path srcPath = resolveProfilePath(src);
        if (!Files.exists(srcPath)) {
            throw new IllegalArgumentException("Source profile does not exist: " + src);
        }
        String raw = Files.readString(srcPath, StandardCharsets.UTF_8);
        JsonObject root = parseAndValidateProfileJson(raw);
        root.addProperty("name", dst);
        Files.createDirectories(profilesDir);
        writeAtomically(resolveProfilePath(dst), PRETTY_GSON.toJson(root));
    }

    /**
     * Exports a named profile as a compact {@code CPUC1:<Base64Url(GZIP(compactJson))>} share code.
     * Reads the saved profile from disk when present; if {@code profileName} matches the active profile
     * and has not yet been written to disk, captures the live state.
     */
    public String exportShareCode(String profileName) throws IOException {
        String valid = validateProfileName(profileName);
        Path path = resolveProfilePath(valid);
        JsonObject root;
        if (Files.exists(path)) {
            root = parseAndValidateProfileJson(Files.readString(path, StandardCharsets.UTF_8));
            root.addProperty("name", valid);
        } else if (valid.equals(state.getActiveProfile())) {
            root = captureLiveProfile(valid);
        } else {
            throw new IllegalArgumentException("Profile not found: " + valid);
        }
        return encodeShareCode(root);
    }

    /**
     * Exports the current live in-memory configuration directly to a {@code CPUC1:} share code.
     */
    public String exportLiveShareCode(String labelName) {
        String valid = validateProfileName(labelName);
        return encodeShareCode(captureLiveProfile(valid));
    }

    /**
     * Validates, safely decompresses (bounded to {@link #MAX_DECOMPRESSED_BYTES}), parses, applies,
     * and saves a {@code CPUC1:} share code as {@code targetProfileName}.
     */
    public void importShareCode(String code, String targetProfileName) throws IOException {
        String validTarget = validateProfileName(targetProfileName);
        JsonObject root = decodeShareCode(code);
        root.addProperty("name", validTarget);

        applyProfileJson(root);
        Files.createDirectories(profilesDir);
        writeAtomically(resolveProfilePath(validTarget), PRETTY_GSON.toJson(root));
        state.setActiveProfile(validTarget);
        saveState();
    }

    public static String encodeShareCode(JsonObject profileJson) {
        Objects.requireNonNull(profileJson, "profileJson");
        String compactJson = COMPACT_GSON.toJson(profileJson);
        byte[] utf8 = compactJson.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_DECOMPRESSED_BYTES) {
            throw new IllegalArgumentException("Profile exceeds maximum share code payload size (256 KB)");
        }
        byte[] compressed = gzip(utf8);
        return SHARE_CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(compressed);
    }

    public static JsonObject decodeShareCode(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Share code must not be empty");
        }
        String trimmed = code.trim();
        if (!trimmed.startsWith(SHARE_CODE_PREFIX)) {
            throw new IllegalArgumentException("Invalid share code prefix (expected '" + SHARE_CODE_PREFIX + "')");
        }
        String payload = trimmed.substring(SHARE_CODE_PREFIX.length());
        if (payload.isEmpty()) {
            throw new IllegalArgumentException("Share code payload is empty");
        }
        if (payload.length() > MAX_ENCODED_CHARS) {
            throw new IllegalArgumentException("Share code is too large");
        }

        byte[] compressed;
        try {
            compressed = Base64.getUrlDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Share code contains invalid Base64Url data", e);
        }
        if (compressed.length < 2) {
            throw new IllegalArgumentException("Share code payload is truncated");
        }

        byte[] decompressed = gunzipBounded(compressed, MAX_DECOMPRESSED_BYTES);
        String json = new String(decompressed, StandardCharsets.UTF_8);
        return parseAndValidateProfileJson(json);
    }

    private JsonObject captureLiveProfile(String profileName) {
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", SCHEMA_VERSION);
        root.addProperty("name", profileName);

        // Theme
        root.add("theme", serializeTheme(themeManager.getTargetTheme()));

        // Global keybinds
        JsonObject globals = new JsonObject();
        for (KeybindManager.KeybindEntry entry : keybindManager.getGlobalEntries()) {
            globals.add(entry.id(), entry.setting().serialize());
        }
        root.add("globalKeybinds", globals);

        // Multi-action keybinds
        JsonArray multiKeybinds = new JsonArray();
        for (MultiActionBinding binding : keybindManager.getMultiBindings()) {
            if (!binding.isEmpty()) {
                multiKeybinds.add(binding.serialize());
            }
        }
        root.add("multiKeybinds", multiKeybinds);

        // Modules
        JsonObject modulesObj = new JsonObject();
        for (Module module : moduleManager.getAll()) {
            JsonObject mObj = new JsonObject();
            mObj.addProperty("enabled", module.isEnabled());
            mObj.add("keybind", module.getKeybind().serialize());

            if (module instanceof HudModule hud) {
                JsonObject hudObj = new JsonObject();
                hudObj.addProperty("anchorX", hud.getAnchorX());
                hudObj.addProperty("anchorY", hud.getAnchorY());
                hudObj.addProperty("offsetX", hud.getOffsetX());
                hudObj.addProperty("offsetY", hud.getOffsetY());
                hudObj.addProperty("scale", hud.getScale());
                mObj.add("hud", hudObj);
            }

            if (!module.getSettings().isEmpty()) {
                JsonObject settingsObj = new JsonObject();
                for (Setting<?> setting : module.getSettings()) {
                    settingsObj.add(setting.getId(), setting.serialize());
                }
                mObj.add("settings", settingsObj);
            }
            modulesObj.add(module.getId(), mObj);
        }
        root.add("modules", modulesObj);
        return root;
    }

    private void applyProfileJson(JsonObject root) {
        // 1. Theme
        if (root.has("theme") && root.get("theme").isJsonObject()) {
            Theme parsedTheme = deserializeTheme(root.getAsJsonObject("theme"));
            themeManager.setTargetTheme(parsedTheme);
        }

        // 2. Global keybinds
        if (root.has("globalKeybinds") && root.get("globalKeybinds").isJsonObject()) {
            JsonObject globals = root.getAsJsonObject("globalKeybinds");
            for (KeybindManager.KeybindEntry entry : keybindManager.getGlobalEntries()) {
                if (globals.has(entry.id())) {
                    entry.setting().deserialize(globals.get(entry.id()));
                }
            }
        }

        // 2b. Multi-action keybinds (backward-compatible if absent)
        if (root.has("multiKeybinds") && root.get("multiKeybinds").isJsonArray()) {
            keybindManager.clearMultiBindings();
            for (JsonElement elem : root.getAsJsonArray("multiKeybinds")) {
                if (elem != null && elem.isJsonObject()) {
                    MultiActionBinding binding = MultiActionBinding.deserialize(elem.getAsJsonObject());
                    if (binding != null && !binding.isEmpty()) {
                        keybindManager.addMultiBinding(binding);
                    }
                }
            }
        }

        // 3. Modules
        if (root.has("modules") && root.get("modules").isJsonObject()) {
            JsonObject modulesObj = root.getAsJsonObject("modules");
            for (Module module : moduleManager.getAll()) {
                if (!modulesObj.has(module.getId()) || !modulesObj.get(module.getId()).isJsonObject()) {
                    continue;
                }
                JsonObject mObj = modulesObj.getAsJsonObject(module.getId());
                if (hasBoolean(mObj, "enabled")) {
                    module.setEnabled(mObj.get("enabled").getAsBoolean());
                }
                if (mObj.has("keybind")) {
                    module.getKeybind().deserialize(mObj.get("keybind"));
                }
                if (module instanceof HudModule hud && mObj.has("hud") && mObj.get("hud").isJsonObject()) {
                    JsonObject hudObj = mObj.getAsJsonObject("hud");
                    if (hasNumber(hudObj, "anchorX")) hud.setAnchorX(hudObj.get("anchorX").getAsFloat());
                    if (hasNumber(hudObj, "anchorY")) hud.setAnchorY(hudObj.get("anchorY").getAsFloat());
                    if (hasNumber(hudObj, "offsetX")) hud.setOffsetX(hudObj.get("offsetX").getAsFloat());
                    if (hasNumber(hudObj, "offsetY")) hud.setOffsetY(hudObj.get("offsetY").getAsFloat());
                    if (hasNumber(hudObj, "scale")) hud.setScale(hudObj.get("scale").getAsFloat());
                }
                if (mObj.has("settings") && mObj.get("settings").isJsonObject()) {
                    JsonObject settingsObj = mObj.getAsJsonObject("settings");
                    for (Setting<?> setting : module.getSettings()) {
                        if (settingsObj.has(setting.getId())) {
                            setting.deserialize(settingsObj.get(setting.getId()));
                        }
                    }
                }
            }
        }
    }

    private static JsonObject serializeTheme(Theme theme) {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", theme.id());
        obj.addProperty("name", theme.name());
        obj.addProperty("accentPrimary", ColorMath.toHexArgb(theme.accentPrimary()));
        obj.addProperty("accentSecondary", ColorMath.toHexArgb(theme.accentSecondary()));
        obj.addProperty("accentTertiary", ColorMath.toHexArgb(theme.accentTertiary()));
        obj.addProperty("glassBaseColor", ColorMath.toHexArgb(theme.glassBaseColor()));
        obj.addProperty("glassOpacity", theme.glassOpacity());
        obj.addProperty("blurStrength", theme.blurStrength());
        obj.addProperty("grainIntensity", theme.grainIntensity());
        obj.addProperty("cornerRadius", theme.cornerRadius());
        obj.addProperty("borderOpacity", theme.borderOpacity());
        obj.addProperty("shadowOpacity", theme.shadowOpacity());
        obj.addProperty("cardShaderIntensity", theme.cardShaderIntensity());
        return obj;
    }

    private static Theme deserializeTheme(JsonObject obj) {
        String id = hasString(obj, "id") ? obj.get("id").getAsString() : "custom";
        Theme base = ThemePresets.byId(id).orElse(ThemePresets.defaultPreset());
        Theme.Builder builder = base.toBuilder().id(id);
        if (hasString(obj, "name")) {
            builder.name(obj.get("name").getAsString());
        }
        if (obj.has("accentPrimary")) builder.accentPrimary(readColor(obj.get("accentPrimary"), base.accentPrimary()));
        if (obj.has("accentSecondary")) builder.accentSecondary(readColor(obj.get("accentSecondary"), base.accentSecondary()));
        if (obj.has("accentTertiary")) builder.accentTertiary(readColor(obj.get("accentTertiary"), base.accentTertiary()));
        if (obj.has("glassBaseColor")) builder.glassBaseColor(readColor(obj.get("glassBaseColor"), base.glassBaseColor()));
        if (hasNumber(obj, "glassOpacity")) builder.glassOpacity(obj.get("glassOpacity").getAsFloat());
        if (hasNumber(obj, "blurStrength")) builder.blurStrength(obj.get("blurStrength").getAsFloat());
        if (hasNumber(obj, "grainIntensity")) builder.grainIntensity(obj.get("grainIntensity").getAsFloat());
        if (hasNumber(obj, "cornerRadius")) builder.cornerRadius(obj.get("cornerRadius").getAsFloat());
        if (hasNumber(obj, "borderOpacity")) builder.borderOpacity(obj.get("borderOpacity").getAsFloat());
        if (hasNumber(obj, "shadowOpacity")) builder.shadowOpacity(obj.get("shadowOpacity").getAsFloat());
        if (hasNumber(obj, "cardShaderIntensity")) builder.cardShaderIntensity(obj.get("cardShaderIntensity").getAsFloat());
        return builder.build();
    }

    private static int readColor(JsonElement elem, int fallback) {
        if (elem == null || !elem.isJsonPrimitive()) {
            return fallback;
        }
        var prim = elem.getAsJsonPrimitive();
        if (prim.isString()) {
            return ColorMath.parseHex(prim.getAsString(), fallback);
        }
        if (prim.isNumber()) {
            return prim.getAsInt();
        }
        return fallback;
    }

    private static JsonObject parseAndValidateProfileJson(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Profile JSON is empty");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Malformed profile JSON", e);
        }
        if (!parsed.isJsonObject()) {
            throw new IllegalArgumentException("Profile JSON root must be an object");
        }
        JsonObject root = parsed.getAsJsonObject();
        if (!hasNumber(root, "schemaVersion")) {
            throw new IllegalArgumentException("Profile JSON is missing required 'schemaVersion'");
        }
        int version = root.get("schemaVersion").getAsInt();
        if (version < 1 || version > SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported profile schemaVersion: " + version);
        }
        if (!root.has("theme") && !root.has("modules") && !root.has("globalKeybinds") && !root.has("multiKeybinds")) {
            throw new IllegalArgumentException("Profile JSON contains no recognizable CPUC sections");
        }
        if (root.has("theme") && !root.get("theme").isJsonObject()) {
            throw new IllegalArgumentException("Profile 'theme' section must be a JSON object");
        }
        if (root.has("modules") && !root.get("modules").isJsonObject()) {
            throw new IllegalArgumentException("Profile 'modules' section must be a JSON object");
        }
        if (root.has("globalKeybinds") && !root.get("globalKeybinds").isJsonObject()) {
            throw new IllegalArgumentException("Profile 'globalKeybinds' section must be a JSON object");
        }
        if (root.has("multiKeybinds") && !root.get("multiKeybinds").isJsonArray()) {
            throw new IllegalArgumentException("Profile 'multiKeybinds' section must be a JSON array");
        }
        return root;
    }

    private static byte[] gzip(byte[] raw) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
            gz.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to GZIP profile payload", e);
        }
    }

    private static byte[] gunzipBounded(byte[] compressed, int maxBytes) {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(compressed));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = gz.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IllegalArgumentException(
                        "Share code exceeds maximum decompressed size (" + (maxBytes / 1024) + " KB)"
                    );
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw new IllegalArgumentException("Corrupt or truncated GZIP share code payload", e);
        }
    }

    public static boolean isValidProfileName(String name) {
        if (name == null) {
            return false;
        }
        String trimmed = name.trim();
        return VALID_PROFILE_NAME.matcher(trimmed).matches();
    }

    public static String validateProfileName(String name) {
        if (!isValidProfileName(name)) {
            throw new IllegalArgumentException(
                "Invalid profile name '" + name + "': use 1-48 letters, numbers, spaces, '-' or '_'"
            );
        }
        return name.trim();
    }

    private static void writeAtomically(Path target, String content) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean hasString(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsJsonPrimitive().isString();
    }

    private static boolean hasBoolean(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsJsonPrimitive().isBoolean();
    }

    private static boolean hasNumber(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsJsonPrimitive().isNumber();
    }
}
