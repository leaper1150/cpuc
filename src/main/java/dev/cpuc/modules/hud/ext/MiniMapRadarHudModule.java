package dev.cpuc.modules.hud.ext;

import com.mojang.blaze3d.platform.NativeImage;
import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/**
 * Optional circular/square frosted-glass SMP Mini-Map &amp; Entity Radar.
 * Marked {@code serverSensitive = true} and defaults to OFF — automatically disabled
 * whenever Competitive Safe Mode is active.
 */
public final class MiniMapRadarHudModule extends HudModule {
    public enum MapShape {
        SQUARE("Square"),
        CIRCULAR("Circular");

        private final String label;

        MapShape(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final String SAFE_MODE_WARNING =
        "Mini-map / player radar is restricted on most competitive PvP servers; auto-disabled in Competitive Safe Mode.";
    private static final Identifier MINIMAP_TEX_ID =
        Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, "dynamic/minimap_radar");

    private static final int TEX_SIZE = 64;
    private static final float MAP_DRAW_SIZE = 86.0f;
    private static final float FRAME_PAD = 5.0f;
    private static final float FOOTER_H = 12.0f;

    private final ModeSetting<MapShape> shape;
    private final BoolSetting rotateWithPlayer;
    private final NumberSetting zoom;
    private final BoolSetting showPlayers;
    private final BoolSetting showHostiles;
    private final BoolSetting showCrystals;
    private final BoolSetting showCoordsFooter;

    private DynamicTexture terrainTexture;
    private boolean textureRegistered = false;
    private long lastTerrainTick = -100L;
    private int lastCenterX = Integer.MIN_VALUE;
    private int lastCenterZ = Integer.MIN_VALUE;
    private MapShape lastShape = null;
    private double lastZoom = -1.0;

    public MiniMapRadarHudModule() {
        super(
            "minimap_radar",
            "Mini-Map Radar",
            "Optional circular or square frosted-glass SMP terrain minimap with nearby entity radar.",
            Category.HUD,
            false,
            true,
            SAFE_MODE_WARNING,
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            1.0f, 0.0f,
            -8.0f, 82.0f,
            0.75f,
            MAP_DRAW_SIZE + FRAME_PAD * 2.0f,
            MAP_DRAW_SIZE + FRAME_PAD * 2.0f
        );

        this.shape = modeSetting("shape", "Shape", "Choose square or circular radar bezel.", MapShape.SQUARE);
        this.rotateWithPlayer = boolSetting("rotate_with_player", "Heading Up", "Rotate radar orientation with player look direction.", true);
        this.zoom = numberSetting("zoom", "Zoom", "Terrain blocks per pixel scale factor.", 1.5, 0.5, 3.0, 0.25, "x");
        this.showPlayers = boolSetting("show_players", "Show Players", "Display nearby players as radar dots.", true);
        this.showHostiles = boolSetting("show_hostiles", "Show Hostiles", "Display nearby hostile mobs as crimson dots.", true);
        this.showCrystals = boolSetting("show_crystals", "Show Crystals", "Display nearby End Crystals as diamond blips.", true);
        this.showCoordsFooter = boolSetting("show_coords_footer", "Coords Footer", "Show compact X, Z coordinates below the map.", false);
    }

    public void bind(EventBus bus) {
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            return;
        }
        if (!isEffectivelyEnabled(ExtHudSupport.isCompetitiveSafeMode())) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            return;
        }

        int px = mc.player.blockPosition().getX();
        int pz = mc.player.blockPosition().getZ();
        MapShape currentShape = shape.get();
        double currentZoom = zoom.getDouble();

        boolean moved = Math.abs(px - lastCenterX) >= 2 || Math.abs(pz - lastCenterZ) >= 2;
        boolean configChanged = currentShape != lastShape || Math.abs(currentZoom - lastZoom) > 0.01;
        boolean intervalDue = (event.tickCount() - lastTerrainTick) >= 5L;

        if (!textureRegistered || configChanged || (intervalDue && (moved || (event.tickCount() - lastTerrainTick) >= 20L))) {
            refreshTerrainTexture(mc, mc.level, mc.player, currentShape, currentZoom);
            lastTerrainTick = event.tickCount();
            lastCenterX = px;
            lastCenterZ = pz;
            lastShape = currentShape;
            lastZoom = currentZoom;
        }
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        if (!previewMode && !isEffectivelyEnabled(ExtHudSupport.isCompetitiveSafeMode())) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        boolean usePreview = previewMode || mc == null || mc.level == null || mc.player == null;
        Theme theme = ExtHudSupport.theme();
        MapShape currentShape = shape.get();
        boolean circular = currentShape == MapShape.CIRCULAR;
        boolean footerOn = showCoordsFooter.isEnabled() && !circular;

        float w = MAP_DRAW_SIZE + FRAME_PAD * 2.0f;
        float h = MAP_DRAW_SIZE + FRAME_PAD * 2.0f + (footerOn ? FOOTER_H : 0.0f);
        ExtHudSupport.updateSize(this, w, h);

        ExtHudSupport.beginTransform(graphics, this);

        // Outer glass frame (supports Magnetic Snap Corner Merging in square mode; true circular bezel in circular mode)
        if (circular) {
            CornerRadii circleRadii = CornerRadii.uniform(w * 0.5f);
            GlassRenderer.drawGlassPanel(
                graphics,
                0.0f,
                0.0f,
                w,
                h,
                circleRadii,
                ExtHudSupport.glassStyle(),
                0.48f,
                0.12f
            );
        } else {
            ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.48f, 0.10f);
        }

        float mapX = FRAME_PAD;
        float mapY = FRAME_PAD;
        float centerX = mapX + MAP_DRAW_SIZE * 0.5f;
        float centerY = mapY + MAP_DRAW_SIZE * 0.5f;
        float mapRadius = MAP_DRAW_SIZE * 0.5f;

        // Inner map backing well
        if (circular) {
            GlassRenderer.drawCircle(
                graphics,
                centerX,
                centerY,
                mapRadius,
                0xCC0A101C,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.35f),
                0.9f
            );
        } else {
            GlassRenderer.drawRoundedRect(
                graphics,
                mapX,
                mapY,
                MAP_DRAW_SIZE,
                MAP_DRAW_SIZE,
                CornerRadii.uniform(4.0f),
                0xCC0A101C,
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f),
                0.75f
            );
        }

        if (usePreview) {
            renderPreviewTerrainAndBlips(graphics, mapX, mapY, centerX, centerY, mapRadius, circular, theme);
        } else {
            // Ensure texture exists on first live frame
            if (!textureRegistered) {
                refreshTerrainTexture(mc, mc.level, mc.player, currentShape, zoom.getDouble());
                lastCenterX = mc.player.blockPosition().getX();
                lastCenterZ = mc.player.blockPosition().getZ();
                lastShape = currentShape;
                lastZoom = zoom.getDouble();
            }

            float yawDeg = mc.player.getYRot(delta);
            // Map rotation angle (radians): in Minecraft, North (-Z) is yaw=180°
            float mapRotRad = rotateWithPlayer.isEnabled()
                ? (float) Math.toRadians(180.0f - yawDeg)
                : 0.0f;

            if (textureRegistered) {
                if (circular && rotateWithPlayer.isEnabled()) {
                    graphics.pose().pushMatrix();
                    graphics.pose().translate(centerX, centerY);
                    graphics.pose().rotate(mapRotRad);
                    graphics.pose().translate(-centerX, -centerY);
                    graphics.blit(
                        RenderPipelines.GUI_TEXTURED,
                        MINIMAP_TEX_ID,
                        Math.round(mapX),
                        Math.round(mapY),
                        0.0f,
                        0.0f,
                        Math.round(MAP_DRAW_SIZE),
                        Math.round(MAP_DRAW_SIZE),
                        TEX_SIZE,
                        TEX_SIZE,
                        TEX_SIZE,
                        TEX_SIZE,
                        0xE8FFFFFF
                    );
                    graphics.pose().popMatrix();
                } else {
                    graphics.blit(
                        RenderPipelines.GUI_TEXTURED,
                        MINIMAP_TEX_ID,
                        Math.round(mapX),
                        Math.round(mapY),
                        0.0f,
                        0.0f,
                        Math.round(MAP_DRAW_SIZE),
                        Math.round(MAP_DRAW_SIZE),
                        TEX_SIZE,
                        TEX_SIZE,
                        TEX_SIZE,
                        TEX_SIZE,
                        0xE8FFFFFF
                    );
                }
            }

            // Subtle tactical radar range rings
            drawRadarRings(graphics, centerX, centerY, mapRadius, theme);

            // Render nearby entity blips (clipped safely to radar bounds)
            float effectiveRot = (circular && rotateWithPlayer.isEnabled()) ? mapRotRad : 0.0f;
            renderEntityBlips(graphics, mc.level, mc.player, centerX, centerY, mapRadius, circular, effectiveRot, theme);

            // Cardinal North marker
            drawNorthMarker(graphics, centerX, centerY, mapRadius, circular, effectiveRot, theme);

            // Center player directional chevron
            float chevronAngleRad = (circular && rotateWithPlayer.isEnabled())
                ? 0.0f
                : (float) Math.toRadians(yawDeg - 180.0f);
            drawPlayerChevron(graphics, centerX, centerY, chevronAngleRad, theme);
        }

        if (footerOn) {
            int fx = usePreview ? 128 : mc.player.blockPosition().getX();
            int fz = usePreview ? -256 : mc.player.blockPosition().getZ();
            String coordTxt = fx + ", " + fz;
            CpucFonts.drawCentered(
                graphics,
                CpucFonts.Face.MONO,
                coordTxt,
                w * 0.5f,
                mapY + MAP_DRAW_SIZE + 3.0f,
                0.68f,
                theme.textSecondary(),
                false
            );
        }

        ExtHudSupport.endTransform(graphics);
    }

    private void renderPreviewTerrainAndBlips(
        GuiGraphicsExtractor graphics,
        float mapX,
        float mapY,
        float centerX,
        float centerY,
        float mapRadius,
        boolean circular,
        Theme theme
    ) {
        // Stylized subtle terrain contours for HUD Editor preview
        int gridCol = ColorMath.withAlphaF(theme.accentPrimary(), 0.12f);
        GlassRenderer.drawRoundedRect(graphics, centerX - 0.5f, mapY + 4.0f, 1.0f, MAP_DRAW_SIZE - 8.0f, 0.5f, gridCol);
        GlassRenderer.drawRoundedRect(graphics, mapX + 4.0f, centerY - 0.5f, MAP_DRAW_SIZE - 8.0f, 1.0f, 0.5f, gridCol);

        drawRadarRings(graphics, centerX, centerY, mapRadius, theme);

        // Sample entity blips
        if (showPlayers.isEnabled()) {
            GlassRenderer.drawCircle(graphics, centerX + 18.0f, centerY - 14.0f, 2.5f, ExtHudSupport.COLOR_EMERALD, 0xFFF8FAFC, 0.75f);
            GlassRenderer.drawCircle(graphics, centerX - 22.0f, centerY + 12.0f, 2.5f, theme.accentPrimary(), 0xFFF8FAFC, 0.75f);
        }
        if (showCrystals.isEnabled()) {
            GlassRenderer.drawDiamondAccent(graphics, centerX + 11.0f, centerY + 16.0f, 5.2f, theme.accentSecondary());
        }
        if (showHostiles.isEnabled()) {
            GlassRenderer.drawCircle(graphics, centerX - 12.0f, centerY - 20.0f, 2.1f, ExtHudSupport.COLOR_CRIMSON, 0, 0.0f);
        }

        drawNorthMarker(graphics, centerX, centerY, mapRadius, circular, 0.0f, theme);
        drawPlayerChevron(graphics, centerX, centerY, 0.0f, theme);
    }

    private void renderEntityBlips(
        GuiGraphicsExtractor graphics,
        ClientLevel level,
        LocalPlayer player,
        float centerX,
        float centerY,
        float mapRadius,
        boolean circular,
        float rotRad,
        Theme theme
    ) {
        double px = player.getX();
        double pz = player.getZ();
        double blocksPerPixel = Math.max(0.4, 2.2 / zoom.getDouble());
        double pixelsPerBlock = (MAP_DRAW_SIZE / TEX_SIZE) / blocksPerPixel;
        float cos = (float) Math.cos(rotRad);
        float sin = (float) Math.sin(rotRad);
        float maxRangePx = mapRadius - 4.0f;

        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || entity == player || !entity.isAlive()) {
                continue;
            }
            boolean isPlayer = entity instanceof Player;
            boolean isCrystal = entity instanceof EndCrystal;
            boolean isHostile = !isPlayer && entity instanceof Enemy;

            if (isPlayer && !showPlayers.isEnabled()) {
                continue;
            }
            if (isCrystal && !showCrystals.isEnabled()) {
                continue;
            }
            if (isHostile && !showHostiles.isEnabled()) {
                continue;
            }
            if (!isPlayer && !isCrystal && !isHostile) {
                continue;
            }

            float rawDx = (float) ((entity.getX() - px) * pixelsPerBlock);
            float rawDz = (float) ((entity.getZ() - pz) * pixelsPerBlock);
            float rx = rawDx * cos - rawDz * sin;
            float ry = rawDx * sin + rawDz * cos;

            if (circular) {
                if ((rx * rx + ry * ry) > (maxRangePx * maxRangePx)) {
                    continue;
                }
            } else {
                if (Math.abs(rx) > maxRangePx || Math.abs(ry) > maxRangePx) {
                    continue;
                }
            }

            float bx = centerX + rx;
            float by = centerY + ry;
            if (isPlayer) {
                GlassRenderer.drawCircle(graphics, bx, by, 2.35f, ExtHudSupport.COLOR_EMERALD, 0xFFF8FAFC, 0.70f);
            } else if (isCrystal) {
                GlassRenderer.drawDiamondAccent(graphics, bx, by, 4.8f, theme.accentSecondary());
            } else {
                GlassRenderer.drawCircle(graphics, bx, by, 1.9f, ExtHudSupport.COLOR_CRIMSON, 0xFF0A101C, 0.5f);
            }
        }
    }

    private static void drawRadarRings(GuiGraphicsExtractor graphics, float cx, float cy, float radius, Theme theme) {
        int ringCol = ColorMath.withAlphaF(0xFFFFFFFF, 0.08f);
        GlassRenderer.drawCircle(graphics, cx, cy, radius * 0.48f, 0, ringCol, 0.65f);
        GlassRenderer.drawCircle(graphics, cx, cy, radius * 0.84f, 0, ColorMath.withAlphaF(theme.accentPrimary(), 0.14f), 0.65f);
    }

    private static void drawNorthMarker(
        GuiGraphicsExtractor graphics,
        float cx,
        float cy,
        float radius,
        boolean circular,
        float rotRad,
        Theme theme
    ) {
        float r = radius - 5.5f;
        // North is (0, -r) rotated by rotRad
        float nx = cx + (float) Math.sin(rotRad) * r;
        float ny = cy - (float) Math.cos(rotRad) * r;
        if (!circular) {
            nx = cx;
            ny = cy - radius + 5.5f;
        }
        GlassRenderer.drawCircle(graphics, nx, ny, 4.6f, 0xD80A101C, ColorMath.withAlphaF(theme.accentPrimary(), 0.75f), 0.75f);
        CpucFonts.drawCentered(graphics, CpucFonts.Face.MONO, "N", nx, ny - 2.9f, 0.62f, theme.accentPrimary(), false);
    }

    private static void drawPlayerChevron(
        GuiGraphicsExtractor graphics,
        float cx,
        float cy,
        float angleRad,
        Theme theme
    ) {
        // Directional nose indicator + bright player core diamond
        float tipDist = 4.8f;
        float tipX = cx + (float) Math.sin(angleRad) * tipDist;
        float tipY = cy - (float) Math.cos(angleRad) * tipDist;

        GlassRenderer.drawCircle(graphics, tipX, tipY, 1.55f, theme.accentPrimary(), 0, 0.0f);
        GlassRenderer.drawDiamondAccent(graphics, cx, cy, 5.6f, 0xFFF8FAFC);
        GlassRenderer.drawDiamondAccent(graphics, cx, cy, 3.0f, theme.accentPrimary());
    }

    private void refreshTerrainTexture(
        Minecraft mc,
        ClientLevel level,
        LocalPlayer player,
        MapShape currentShape,
        double currentZoom
    ) {
        if (mc.getTextureManager() == null) {
            return;
        }
        if (terrainTexture == null) {
            terrainTexture = new DynamicTexture(() -> "cpuc_minimap_radar", TEX_SIZE, TEX_SIZE, false);
            mc.getTextureManager().register(MINIMAP_TEX_ID, terrainTexture);
            textureRegistered = true;
        }

        NativeImage pixels = terrainTexture.getPixels();
        if (pixels == null) {
            return;
        }

        int centerX = player.blockPosition().getX();
        int centerY = player.blockPosition().getY();
        int centerZ = player.blockPosition().getZ();
        boolean hasCeiling = level.dimensionType().hasCeiling();
        int minY = level.getMinY();
        int maxY = level.getMaxY() - 1;

        double step = Math.max(0.4, 2.2 / currentZoom);
        boolean circular = currentShape == MapShape.CIRCULAR;
        float half = TEX_SIZE * 0.5f;
        float maxR = half - 0.5f;

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] prevRowHeight = new int[TEX_SIZE];

        for (int py = 0; py < TEX_SIZE; py++) {
            int wz = centerZ + (int) Math.round((py - half) * step);
            for (int px = 0; px < TEX_SIZE; px++) {
                if (circular) {
                    float dx = (px + 0.5f) - half;
                    float dy = (py + 0.5f) - half;
                    float dist = (float) Math.hypot(dx, dy);
                    if (dist > maxR) {
                        pixels.setPixel(px, py, 0x00000000);
                        continue;
                    }
                }

                int wx = centerX + (int) Math.round((px - half) * step);
                int surfaceY = sampleSurfaceY(level, pos, wx, wz, centerY, minY, maxY, hasCeiling);
                pos.set(wx, surfaceY, wz);
                BlockState state = level.getBlockState(pos);
                MapColor mapColor = state.getMapColor(level, pos);

                int argb;
                if (mapColor == null || mapColor == MapColor.NONE) {
                    argb = 0xD00B1220;
                } else {
                    MapColor.Brightness brightness = MapColor.Brightness.NORMAL;
                    if (py > 0) {
                        int deltaH = surfaceY - prevRowHeight[px];
                        if (deltaH > 0) {
                            brightness = MapColor.Brightness.HIGH;
                        } else if (deltaH < 0) {
                            brightness = MapColor.Brightness.LOW;
                        }
                    }
                    int rgb = mapColor.calculateARGBColor(brightness) & 0x00FFFFFF;
                    // Blend slightly toward deep obsidian for cohesive frosted-glass legibility
                    argb = ColorMath.lerpArgb(0xFF0A101C, 0xFF000000 | rgb, 0.78f);
                }

                prevRowHeight[px] = surfaceY;

                // Soft anti-aliased edge alpha in circular mode
                if (circular) {
                    float dx = (px + 0.5f) - half;
                    float dy = (py + 0.5f) - half;
                    float dist = (float) Math.hypot(dx, dy);
                    float edgeAlpha = ColorMath.clamp(maxR - dist, 0.0f, 1.0f);
                    argb = ColorMath.withAlphaF(argb, edgeAlpha);
                }

                pixels.setPixel(px, py, argb);
            }
        }

        terrainTexture.upload();
    }

    private static int sampleSurfaceY(
        ClientLevel level,
        BlockPos.MutableBlockPos pos,
        int wx,
        int wz,
        int playerY,
        int minY,
        int maxY,
        boolean hasCeiling
    ) {
        if (!hasCeiling) {
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) - 1;
            return Math.max(minY, Math.min(maxY, top));
        }

        // In Nether / ceiling dimensions, scan near the player's vertical slice so we don't map flat bedrock roof
        int scanTop = Math.min(maxY - 2, playerY + 12);
        int scanBottom = Math.max(minY, playerY - 16);
        boolean foundAir = false;
        for (int y = scanTop; y >= scanBottom; y--) {
            pos.set(wx, y, wz);
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) {
                foundAir = true;
            } else if (foundAir && state.getMapColor(level, pos) != MapColor.NONE) {
                return y;
            }
        }
        return Math.max(minY, Math.min(maxY, playerY - 1));
    }
}
