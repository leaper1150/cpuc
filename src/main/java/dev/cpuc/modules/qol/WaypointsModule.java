package dev.cpuc.modules.qol;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fStack;

/**
 * 3D World Waypoints &amp; Automatic Crimson Death Marker.
 * <p>
 * Persists named waypoints to {@code config/cpuc/waypoints.json}, automatically records/updates
 * a crimson Death Marker upon player death, projects visible in-dimension waypoints through
 * {@link WaypointProjector}, and renders crisp frosted-glass 3D marker pills in {@link HudExtractEvent}.
 */
public final class WaypointsModule extends Module {
    public static final String ID = "waypoints";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "waypoints.json";

    private final BoolSetting showDistance;
    private final BoolSetting autoDeathMarker;
    private final NumberSetting maxRenderDistance;
    private final NumberSetting pillScale;
    private final BoolSetting clampToScreenEdge;

    private final Map<String, Waypoint> waypointsById = new LinkedHashMap<>();
    private final Path storagePath;
    private boolean wasDeadLastTick = false;

    public WaypointsModule() {
        this(resolveDefaultStoragePath());
    }

    public WaypointsModule(Path storagePath) {
        super(
            ID,
            "Waypoints",
            "Named 3D waypoints with frosted-glass projected pills and automatic crimson Death Marker persisted to config/cpuc/waypoints.json.",
            Category.HUD,
            true
        );

        this.storagePath = storagePath;

        this.showDistance = boolSetting(
            "show_distance",
            "Show Distance",
            "Display live meter distance next to each waypoint label.",
            true
        );
        this.autoDeathMarker = boolSetting(
            "auto_death_marker",
            "Auto Death Marker",
            "Automatically create or update a crimson Death Marker at your death coordinates.",
            true
        );
        this.maxRenderDistance = numberSetting(
            "max_render_distance",
            "Max Render Distance",
            "Hide non-death waypoints farther than this distance.",
            5000.0, 100.0, 20000.0, 100.0, "m"
        );
        this.pillScale = numberSetting(
            "pill_scale",
            "Marker Scale",
            "Visual scale multiplier for projected 3D waypoint pills.",
            1.0, 0.6, 1.6, 0.05, "x"
        );
        this.clampToScreenEdge = boolSetting(
            "clamp_to_edge",
            "Clamp Off-Screen Markers",
            "Pin off-screen waypoint indicators softly to the viewport border.",
            false
        );

        loadQuietly();
    }

    private static Path resolveDefaultStoragePath() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(CpucClient.MOD_ID).resolve(FILE_NAME);
        } catch (Throwable ignored) {
            // Headless unit test fallback when FabricLoader isn't booted
            return Path.of("config", CpucClient.MOD_ID, FILE_NAME);
        }
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    // -------------------------------------------------------------------------
    // Waypoint Management API
    // -------------------------------------------------------------------------

    public synchronized Waypoint addWaypoint(Waypoint waypoint) {
        if (waypoint == null) {
            return null;
        }
        waypointsById.put(waypoint.id(), waypoint);
        saveQuietly();
        return waypoint;
    }

    public synchronized Waypoint createWaypoint(String name, String dimension, double x, double y, double z, int color) {
        String id = "wp_" + UUID.randomUUID().toString().substring(0, 8);
        return addWaypoint(new Waypoint(id, name, dimension, x, y, z, color, false, true));
    }

    public synchronized Optional<Waypoint> addWaypointAtPlayer(String name, int color) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return Optional.empty();
        }
        String dim = mc.level.dimension().identifier().toString();
        Waypoint wp = createWaypoint(
            name,
            dim,
            mc.player.getX(),
            mc.player.getY() + 1.0,
            mc.player.getZ(),
            color
        );
        return Optional.ofNullable(wp);
    }

    public synchronized boolean removeWaypoint(String id) {
        if (id == null) {
            return false;
        }
        boolean removed = waypointsById.remove(id) != null;
        if (removed) {
            saveQuietly();
        }
        return removed;
    }

    public synchronized boolean clearDeathMarker() {
        return removeWaypoint(Waypoint.DEATH_MARKER_ID);
    }

    public synchronized Waypoint updateDeathMarker(String dimension, double x, double y, double z) {
        Waypoint marker = Waypoint.deathMarker(dimension, x, y, z);
        waypointsById.put(marker.id(), marker);
        saveQuietly();
        return marker;
    }

    public synchronized List<Waypoint> getAllWaypoints() {
        return Collections.unmodifiableList(new ArrayList<>(waypointsById.values()));
    }

    public synchronized List<Waypoint> getWaypointsForDimension(String dimension) {
        if (dimension == null || dimension.isBlank()) {
            return List.of();
        }
        List<Waypoint> result = new ArrayList<>();
        for (Waypoint wp : waypointsById.values()) {
            if (wp.enabled() && dimension.equals(wp.dimension())) {
                result.add(wp);
            }
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // Persistence (config/cpuc/waypoints.json)
    // -------------------------------------------------------------------------

    public synchronized void saveTo(Path path) throws IOException {
        if (path == null) {
            return;
        }
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonArray arr = new JsonArray();
        for (Waypoint wp : waypointsById.values()) {
            JsonObject obj = new JsonObject();
            obj.addProperty("id", wp.id());
            obj.addProperty("name", wp.name());
            obj.addProperty("dimension", wp.dimension());
            obj.addProperty("x", wp.x());
            obj.addProperty("y", wp.y());
            obj.addProperty("z", wp.z());
            obj.addProperty("color", wp.color());
            obj.addProperty("isDeathMarker", wp.isDeathMarker());
            obj.addProperty("enabled", wp.enabled());
            arr.add(obj);
        }
        root.add("waypoints", arr);
        Files.writeString(path, GSON.toJson(root), StandardCharsets.UTF_8);
    }

    public synchronized void loadFrom(Path path) throws IOException {
        if (path == null || !Files.exists(path)) {
            return;
        }
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        JsonElement parsed = JsonParser.parseString(raw);
        if (!parsed.isJsonObject()) {
            return;
        }
        JsonObject root = parsed.getAsJsonObject();
        JsonArray arr = root.getAsJsonArray("waypoints");
        if (arr == null) {
            return;
        }
        waypointsById.clear();
        for (JsonElement elem : arr) {
            if (!elem.isJsonObject()) {
                continue;
            }
            JsonObject obj = elem.getAsJsonObject();
            String id = getString(obj, "id", "");
            if (id.isBlank()) {
                continue;
            }
            String name = getString(obj, "name", "Waypoint");
            String dimension = getString(obj, "dimension", "minecraft:overworld");
            double x = getDouble(obj, "x", 0.0);
            double y = getDouble(obj, "y", 64.0);
            double z = getDouble(obj, "z", 0.0);
            int color = getInt(obj, "color", Waypoint.DEFAULT_COLOR);
            boolean isDeath = getBool(obj, "isDeathMarker", false);
            boolean enabled = getBool(obj, "enabled", true);
            waypointsById.put(id, new Waypoint(id, name, dimension, x, y, z, color, isDeath, enabled));
        }
    }

    public void saveQuietly() {
        if (storagePath == null) {
            return;
        }
        try {
            saveTo(storagePath);
        } catch (Exception e) {
            if (CpucClient.LOGGER != null) {
                CpucClient.LOGGER.warn("[CPUC] Failed to save waypoints to {}", storagePath, e);
            }
        }
    }

    public void loadQuietly() {
        if (storagePath == null) {
            return;
        }
        try {
            loadFrom(storagePath);
        } catch (Exception e) {
            if (CpucClient.LOGGER != null) {
                CpucClient.LOGGER.warn("[CPUC] Failed to load waypoints from {}", storagePath, e);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Auto Death Marker Tick Hook
    // -------------------------------------------------------------------------

    public void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            wasDeadLastTick = false;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            wasDeadLastTick = false;
            return;
        }

        boolean deadNow = mc.player.isDeadOrDying();
        if (deadNow && !wasDeadLastTick && autoDeathMarker.get()) {
            String dim = mc.level.dimension().identifier().toString();
            updateDeathMarker(dim, mc.player.getX(), mc.player.getY() + 1.0, mc.player.getZ());
        }
        wasDeadLastTick = deadNow;
    }

    // -------------------------------------------------------------------------
    // 3D Projected Frosted-Glass Pill Rendering
    // -------------------------------------------------------------------------

    public void onHudExtract(HudExtractEvent event) {
        if (!isModuleActive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || mc.gameRenderer == null) {
            return;
        }
        if (mc.gui != null && mc.gui.hud != null && mc.gui.hud.isHidden()) {
            return;
        }

        String currentDim = mc.level.dimension().identifier().toString();
        List<Waypoint> activeWaypoints = getWaypointsForDimension(currentDim);
        if (activeWaypoints.isEmpty()) {
            return;
        }

        Camera camera = mc.gameRenderer.mainCamera();
        if (camera == null || !camera.isInitialized()) {
            return;
        }

        Vec3 camPos = camera.position();
        float camYaw = camera.yRot();
        float camPitch = camera.xRot();
        float fov = camera.getFov();
        if (!Float.isFinite(fov) || fov <= 1.0f) {
            fov = 70.0f;
        }

        int screenW = event.screenWidth();
        int screenH = event.screenHeight();
        double maxDist = maxRenderDistance.getDouble();
        boolean clampEdge = clampToScreenEdge.get();
        boolean includeDist = showDistance.get();
        float scale = pillScale.getFloat();

        record DrawItem(Waypoint waypoint, WaypointProjector.Projection projection) {}
        List<DrawItem> toDraw = new ArrayList<>(activeWaypoints.size());

        for (Waypoint wp : activeWaypoints) {
            double dist = wp.distanceTo(camPos.x, camPos.y, camPos.z);
            if (!wp.isDeathMarker() && dist > maxDist) {
                continue;
            }
            WaypointProjector.Projection proj = WaypointProjector.project(
                camPos.x, camPos.y, camPos.z,
                camYaw, camPitch,
                fov,
                screenW, screenH,
                wp.x(), wp.y(), wp.z(),
                clampEdge, 22.0f
            );
            if (proj.isVisible() || (clampEdge && proj.clamped())) {
                toDraw.add(new DrawItem(wp, proj));
            }
        }

        if (toDraw.isEmpty()) {
            return;
        }

        // Draw farthest waypoints first so closer pills layer cleanly on top
        toDraw.sort(Comparator.comparingDouble((DrawItem d) -> d.projection().distance()).reversed());

        CpucClient cpuc = CpucClient.getInstance();
        Theme theme = cpuc != null && cpuc.themeManager() != null
            ? cpuc.themeManager().getRenderedTheme()
            : null;
        GlassStyle baseStyle = cpuc != null && cpuc.themeManager() != null
            ? cpuc.currentGlassStyle()
            : GlassStyle.PRISM_DEFAULT;
        GuiGraphicsExtractor gui = event.graphics();

        for (DrawItem item : toDraw) {
            drawWaypointPill(gui, item.waypoint(), item.projection(), includeDist, scale, baseStyle, theme);
        }
    }

    private static void drawWaypointPill(
        GuiGraphicsExtractor gui,
        Waypoint wp,
        WaypointProjector.Projection proj,
        boolean showDist,
        float scale,
        GlassStyle baseStyle,
        Theme theme
    ) {
        String nameText = (wp.isDeathMarker() ? "☠ " : "") + wp.name();
        String distText = showDist ? (" • " + Math.round(proj.distance()) + "m") : "";

        float textScale = 0.78f;
        float nameW = CpucFonts.scaledWidth(CpucFonts.Face.UI_BOLD, nameText, textScale);
        float distW = distText.isEmpty() ? 0.0f : CpucFonts.scaledWidth(CpucFonts.Face.MONO, distText, textScale);
        float lineH = CpucFonts.lineHeight() * textScale;

        float padX = 7.0f;
        float padY = 4.0f;
        float beaconGap = 11.0f;
        float pillW = padX * 2.0f + beaconGap + nameW + distW;
        float pillH = Math.max(15.0f, lineH + padY * 2.0f);

        // Soft distance fade for very distant markers while keeping death markers crisp
        float alpha = proj.clamped() ? 0.78f : 0.96f;
        if (!wp.isDeathMarker() && proj.distance() > 1200.0) {
            alpha *= ColorMath.clamp((float) (1.0 - (proj.distance() - 1200.0) / 4800.0), 0.55f, 1.0f);
        }

        int markerColor = wp.isDeathMarker() ? Waypoint.DEATH_MARKER_COLOR : wp.color();
        int textPrimary = theme != null ? theme.textPrimary() : 0xFFF8FAFC;
        int textSecondary = theme != null ? theme.textSecondary() : 0xFF94A3B8;

        GlassStyle pillStyle = new GlassStyle(
            markerColor,
            baseStyle.accentSecondary(),
            baseStyle.accentTertiary(),
            baseStyle.glassBaseColor(),
            baseStyle.glassOpacity() * alpha,
            baseStyle.blurStrength() * alpha,
            baseStyle.grainIntensity(),
            pillH * 0.5f,
            baseStyle.borderOpacity() * alpha,
            baseStyle.shadowOpacity() * alpha,
            baseStyle.cardShaderIntensity()
        );

        Matrix3x2fStack pose = gui.pose();
        pose.pushMatrix();
        pose.translate(proj.screenX(), proj.screenY());
        if (Math.abs(scale - 1.0f) > 0.001f) {
            pose.scale(scale, scale);
        }

        float x = -pillW * 0.5f;
        float y = -pillH * 0.5f;
        CornerRadii pillRadii = CornerRadii.pill(pillH);

        // 1. Frosted optical-glass pill backdrop
        GlassRenderer.drawGlassPanel(gui, x, y, pillW, pillH, pillRadii, pillStyle, 0.45f, wp.isDeathMarker() ? 0.34f : 0.16f);

        // 2. Crisp marker accent rim
        GlassRenderer.drawRoundedRect(
            gui, x, y, pillW, pillH, pillRadii,
            GlassRenderer.withAlpha(markerColor, wp.isDeathMarker() ? 0.12f * alpha : 0.05f * alpha),
            GlassRenderer.withAlpha(markerColor, (wp.isDeathMarker() ? 0.85f : 0.52f) * alpha),
            wp.isDeathMarker() ? 1.15f : 0.85f
        );

        // 3. Crystalline diamond beacon icon
        float beaconX = x + padX + 3.5f;
        float beaconY = 0.0f;
        GlassRenderer.drawDiamondAccent(gui, beaconX, beaconY, 7.0f, GlassRenderer.withAlpha(markerColor, 0.28f * alpha));
        GlassRenderer.drawDiamondAccent(gui, beaconX, beaconY, 4.6f, GlassRenderer.withAlpha(markerColor, alpha));
        GlassRenderer.drawDiamondAccent(gui, beaconX, beaconY, 2.0f, GlassRenderer.withAlpha(0xFFF8FAFC, alpha));

        // 4. Label & monospace distance
        float textX = x + padX + beaconGap;
        float textY = -lineH * 0.5f + 0.5f;
        int labelCol = wp.isDeathMarker()
            ? GlassRenderer.withAlpha(ColorMath.lerpArgb(0xFFF8FAFC, Waypoint.DEATH_MARKER_COLOR, 0.25f), alpha)
            : GlassRenderer.withAlpha(textPrimary, alpha);
        CpucFonts.drawScaled(gui, CpucFonts.Face.UI_BOLD, nameText, textX, textY, textScale, labelCol, true);

        if (!distText.isEmpty()) {
            CpucFonts.drawScaled(
                gui,
                CpucFonts.Face.MONO,
                distText,
                textX + nameW,
                textY,
                textScale,
                GlassRenderer.withAlpha(textSecondary, alpha * 0.92f),
                true
            );
        }

        // 5. Subtle downward pointer diamond beneath pill for exact 3D anchor
        if (!proj.clamped()) {
            GlassRenderer.drawDiamondAccent(gui, 0.0f, pillH * 0.5f + 1.5f, 3.6f, GlassRenderer.withAlpha(markerColor, 0.85f * alpha));
        }

        pose.popMatrix();
    }

    private static String getString(JsonObject obj, String key, String fallback) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : fallback;
    }

    private static double getDouble(JsonObject obj, String key, double fallback) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsDouble() : fallback;
    }

    private static int getInt(JsonObject obj, String key, int fallback) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsInt() : fallback;
    }

    private static boolean getBool(JsonObject obj, String key, boolean fallback) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsBoolean() : fallback;
    }

    public BoolSetting showDistance() { return showDistance; }
    public BoolSetting autoDeathMarker() { return autoDeathMarker; }
    public NumberSetting maxRenderDistance() { return maxRenderDistance; }
    public NumberSetting pillScale() { return pillScale; }
    public BoolSetting clampToScreenEdge() { return clampToScreenEdge; }
}
