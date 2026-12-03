package dev.cpuc.modules.hud.ext;

import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Top-center Prismatic Precision Compass Strip + Coordinates, Nether Converter,
 * Chunk Coordinates, and Biome readout widget.
 */
public final class CoordsCompassHudModule extends HudModule {
    private static final float COMPASS_STRIP_H = 17.0f;
    private static final float READOUT_ROW_H = 14.0f;
    private static final float MIN_WIDTH = 176.0f;
    private static final float MAX_COMPASS_WIDTH = 228.0f;
    private static final float COMPASS_FOV_DEG = 165.0f;

    // Minecraft yaw bearings: 0=S, 45=SW, 90=W, 135=NW, 180=N, 225=NE, 270=E, 315=SE
    private static final CompassMark[] COMPASS_MARKS = buildCompassMarks();

    private final BoolSetting showCompassBar;
    private final BoolSetting showCoords;
    private final BoolSetting showNetherConverter;
    private final BoolSetting showChunkCoords;
    private final BoolSetting showBiome;

    public CoordsCompassHudModule() {
        super(
            "coords_compass",
            "Coords & Compass",
            "Prismatic Precision scrolling compass strip with XYZ, Nether /8 converter, chunk coords, and biome readout.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.0f,
            0.0f, 6.0f,
            0.82f,
            196.0f, 36.0f
        );

        this.showCompassBar = boolSetting("show_compass_bar", "Compass Bar", "Render smooth scrolling cardinal/intercardinal compass tape.", true);
        this.showCoords = boolSetting("show_coords", "Coordinates", "Display player X, Y, Z block coordinates.", true);
        this.showNetherConverter = boolSetting("show_nether_converter", "Nether Converter", "Show automatic /8 Nether or *8 Overworld equivalent coordinates.", true);
        this.showChunkCoords = boolSetting("show_chunk_coords", "Chunk Coords", "Display current chunk X, Z coordinates.", false);
        this.showBiome = boolSetting("show_biome", "Biome Name", "Display current biome name cleanly formatted.", true);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        Theme theme = ExtHudSupport.theme();
        Minecraft mc = Minecraft.getInstance();

        boolean compassOn = showCompassBar.isEnabled();
        boolean coordsOn = showCoords.isEnabled();
        boolean netherOn = showNetherConverter.isEnabled();
        boolean chunkOn = showChunkCoords.isEnabled();
        boolean biomeOn = showBiome.isEnabled();

        if (!compassOn && !coordsOn && !netherOn && !chunkOn && !biomeOn) {
            coordsOn = true;
        }

        int bx = 128;
        int by = 64;
        int bz = -256;
        float yawDeg = 225.0f; // NE in preview
        ResourceKey<Level> dimension = Level.OVERWORLD;
        String biomeName = "Plains";

        if (!previewMode && mc != null && mc.player != null && mc.level != null) {
            BlockPos pos = mc.player.blockPosition();
            bx = pos.getX();
            by = pos.getY();
            bz = pos.getZ();
            yawDeg = mc.player.getYRot(delta);
            dimension = mc.level.dimension();
            if (biomeOn) {
                biomeName = resolveBiomeName(mc.level.getBiome(pos));
            }
        }

        // Build lower telemetry readout tokens
        List<ReadoutItem> items = new ArrayList<>(4);
        if (coordsOn) {
            items.add(new ReadoutItem(
                String.format(Locale.ROOT, "%d, %d, %d", bx, by, bz),
                "XYZ",
                theme.textPrimary()
            ));
        }
        if (netherOn) {
            if (Level.OVERWORLD.equals(dimension)) {
                int nx = Math.floorDiv(bx, 8);
                int nz = Math.floorDiv(bz, 8);
                items.add(new ReadoutItem(nx + ", " + nz, "N", 0xFFFB923C));
            } else if (Level.NETHER.equals(dimension)) {
                int ox = bx * 8;
                int oz = bz * 8;
                items.add(new ReadoutItem(ox + ", " + oz, "OW", ExtHudSupport.COLOR_EMERALD));
            } else {
                items.add(new ReadoutItem("END", "", theme.accentSecondary()));
            }
        }
        if (chunkOn) {
            int cx = bx >> 4;
            int cz = bz >> 4;
            items.add(new ReadoutItem(cx + ", " + cz, "C", theme.textSecondary()));
        }
        if (biomeOn && !biomeName.isEmpty()) {
            items.add(new ReadoutItem(ExtHudSupport.truncate(biomeName, 16), "", ColorMath.lerpArgb(theme.textSecondary(), theme.accentPrimary(), 0.25f)));
        }

        float readoutScale = 0.72f;
        float tagScale = 0.58f;
        float sepGap = 5.5f;
        float readoutW = 0.0f;
        float[] itemWidths = new float[items.size()];
        for (int i = 0; i < items.size(); i++) {
            ReadoutItem it = items.get(i);
            float tw = it.tag().isEmpty() ? 0.0f : (CpucFonts.kickerWidth(it.tag(), tagScale) + 2.5f);
            float vw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, it.value(), readoutScale);
            itemWidths[i] = tw + vw;
            readoutW += itemWidths[i];
            if (i + 1 < items.size()) {
                readoutW += sepGap * 2.0f + 1.0f;
            }
        }

        boolean hasReadout = !items.isEmpty();
        float targetW = compassOn
            ? Math.max(MIN_WIDTH, Math.min(MAX_COMPASS_WIDTH, Math.max(188.0f, readoutW + 18.0f)))
            : Math.max(96.0f, readoutW + 18.0f);
        if (readoutW + 16.0f > targetW) {
            targetW = readoutW + 16.0f;
        }

        float padTop = 3.0f;
        float padBottom = 3.5f;
        float h = padTop
            + (compassOn ? COMPASS_STRIP_H : 0.0f)
            + (compassOn && hasReadout ? 2.5f : 0.0f)
            + (hasReadout ? READOUT_ROW_H : 0.0f)
            + padBottom;

        ExtHudSupport.updateSize(this, targetW, h);

        ExtHudSupport.beginTransform(graphics, this);
        ExtHudSupport.drawBackdrop(graphics, this, targetW, h, 0.45f, 0.10f);

        float yCursor = padTop;

        if (compassOn) {
            drawCompassStrip(graphics, targetW, yCursor, yawDeg, theme);
            yCursor += COMPASS_STRIP_H;
            if (hasReadout) {
                ExtHudSupport.drawHorizontalHairline(graphics, 10.0f, yCursor + 0.5f, targetW - 20.0f);
                yCursor += 2.5f;
            }
        }

        if (hasReadout) {
            float startX = (targetW - readoutW) * 0.5f;
            float valY = yCursor + (READOUT_ROW_H - CpucFonts.lineHeight() * readoutScale) * 0.5f + 0.5f;
            float tagY = yCursor + (READOUT_ROW_H - CpucFonts.lineHeight() * tagScale) * 0.5f + 0.8f;

            float cx = startX;
            for (int i = 0; i < items.size(); i++) {
                ReadoutItem it = items.get(i);
                if (!it.tag().isEmpty()) {
                    CpucFonts.drawKicker(
                        graphics,
                        it.tag(),
                        cx,
                        tagY,
                        ColorMath.withAlphaF(theme.accentPrimary(), 0.82f),
                        tagScale
                    );
                    cx += CpucFonts.kickerWidth(it.tag(), tagScale) + 2.5f;
                }
                CpucFonts.drawScaled(
                    graphics,
                    CpucFonts.Face.MONO,
                    it.value(),
                    cx,
                    valY,
                    readoutScale,
                    it.color(),
                    false
                );
                cx += CpucFonts.scaledWidth(CpucFonts.Face.MONO, it.value(), readoutScale);
                if (i + 1 < items.size()) {
                    cx += sepGap;
                    ExtHudSupport.drawHairlineDivider(graphics, cx, yCursor + 3.0f, READOUT_ROW_H - 6.0f);
                    cx += 1.0f + sepGap;
                }
            }
        }

        ExtHudSupport.endTransform(graphics);
    }

    private static void drawCompassStrip(
        GuiGraphicsExtractor graphics,
        float panelW,
        float topY,
        float rawYawDeg,
        Theme theme
    ) {
        float centerX = panelW * 0.5f;
        float usableHalfW = Math.max(40.0f, panelW * 0.5f - 10.0f);
        float pxPerDeg = (usableHalfW * 2.0f) / COMPASS_FOV_DEG;
        float normalizedYaw = normalizeDegrees(rawYawDeg);

        // Top center micro-diamond caret
        GlassRenderer.drawDiamondAccent(graphics, centerX, topY + 2.2f, 4.0f, theme.accentPrimary());

        float labelBaselineY = topY + 6.0f;

        for (CompassMark mark : COMPASS_MARKS) {
            float diff = wrapDegrees180(mark.bearingDeg() - normalizedYaw);
            float dx = diff * pxPerDeg;
            float absRatio = Math.abs(dx) / usableHalfW;
            if (absRatio > 0.96f) {
                continue;
            }

            // Smooth cosine-like fade toward panel left & right margins
            float edgeFade = absRatio < 0.62f
                ? 1.0f
                : ColorMath.clamp(1.0f - (absRatio - 0.62f) / 0.34f, 0.0f, 1.0f);
            if (edgeFade <= 0.04f) {
                continue;
            }

            float mx = centerX + dx;
            if (mark.dot()) {
                float r = 1.15f;
                int dotCol = ColorMath.withAlphaF(theme.textSecondary(), 0.52f * edgeFade);
                GlassRenderer.drawCircle(graphics, mx, labelBaselineY + 3.6f, r, dotCol, 0, 0.0f);
            } else {
                boolean isNorth = "N".equals(mark.label());
                float scale = mark.cardinal() ? 0.78f : 0.66f;
                CpucFonts.Face face = mark.cardinal() ? CpucFonts.Face.UI_BOLD : CpucFonts.Face.MONO;
                int baseCol;
                if (isNorth) {
                    baseCol = theme.accentPrimary();
                } else if (mark.cardinal()) {
                    baseCol = theme.textPrimary();
                } else {
                    baseCol = ColorMath.lerpArgb(theme.textSecondary(), theme.textPrimary(), 0.35f);
                }

                float centerProximity = Math.max(0.0f, 1.0f - Math.abs(diff) / 14.0f);
                int col = ColorMath.lerpArgb(baseCol, 0xFFFFFFFF, centerProximity * 0.25f);
                CpucFonts.drawCentered(
                    graphics,
                    face,
                    mark.label(),
                    mx,
                    labelBaselineY + (mark.cardinal() ? 0.0f : 0.7f),
                    scale,
                    ColorMath.withAlphaF(col, (mark.cardinal() ? 0.96f : 0.78f) * edgeFade),
                    false
                );
            }
        }
    }

    private static CompassMark[] buildCompassMarks() {
        return new CompassMark[] {
            new CompassMark(0.0f, "S", true, false),
            new CompassMark(22.5f, "•", false, true),
            new CompassMark(45.0f, "SW", false, false),
            new CompassMark(67.5f, "•", false, true),
            new CompassMark(90.0f, "W", true, false),
            new CompassMark(112.5f, "•", false, true),
            new CompassMark(135.0f, "NW", false, false),
            new CompassMark(157.5f, "•", false, true),
            new CompassMark(180.0f, "N", true, false),
            new CompassMark(202.5f, "•", false, true),
            new CompassMark(225.0f, "NE", false, false),
            new CompassMark(247.5f, "•", false, true),
            new CompassMark(270.0f, "E", true, false),
            new CompassMark(292.5f, "•", false, true),
            new CompassMark(315.0f, "SE", false, false),
            new CompassMark(337.5f, "•", false, true)
        };
    }

    private static float normalizeDegrees(float deg) {
        float r = deg % 360.0f;
        return r < 0.0f ? r + 360.0f : r;
    }

    private static float wrapDegrees180(float deg) {
        float r = (deg + 180.0f) % 360.0f;
        if (r < 0.0f) {
            r += 360.0f;
        }
        return r - 180.0f;
    }

    private static String resolveBiomeName(Holder<Biome> holder) {
        if (holder == null) {
            return "";
        }
        Optional<ResourceKey<Biome>> key = holder.unwrapKey();
        if (key.isEmpty()) {
            return "";
        }
        String path = key.get().identifier().getPath();
        if (path == null || path.isEmpty()) {
            return "";
        }
        String[] parts = path.split("_");
        StringBuilder sb = new StringBuilder(path.length());
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) {
                sb.append(part.substring(1));
            }
        }
        return sb.toString();
    }

    private record CompassMark(float bearingDeg, String label, boolean cardinal, boolean dot) {
    }

    private record ReadoutItem(String value, String tag, int color) {
    }
}
