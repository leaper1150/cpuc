package dev.cpuc.modules.hud.ext;

import com.mojang.blaze3d.platform.NativeImage;
import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.resources.IoSupplier;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Frosted-glass Resource Pack Display pill showing the active top non-vanilla resource pack
 * along with its cached {@code pack.png} icon (or sleek procedural crystal emblem fallback).
 */
public final class PackDisplayHudModule extends HudModule {
    private static final Identifier PACK_ICON_ID = Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, "dynamic/pack_display_icon");
    private static final Pattern FORMATTING_CODE_PATTERN = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final float PILL_HEIGHT = 24.0f;
    private static final int ICON_DRAW_SIZE = 16;

    private final BoolSetting showIcon;
    private final BoolSetting showPackCount;
    private final BoolSetting stripFormatting;

    private String cachedPackId = null;
    private String cachedPackTitle = "Vanilla Default";
    private int cachedCustomPackCount = 0;
    private boolean hasLoadedIcon = false;
    private int loadedIconW = 16;
    private int loadedIconH = 16;
    private long lastPollMs = 0L;

    public PackDisplayHudModule() {
        super(
            "pack_display",
            "Pack Display",
            "Compact frosted-glass pill displaying your highest-priority active resource pack and icon.",
            Category.HUD,
            false,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.0f, 0.0f,
            112.0f, 34.0f,
            0.78f,
            136.0f, PILL_HEIGHT
        );

        this.showIcon = boolSetting("show_icon", "Show Pack Icon", "Render pack.png thumbnail or sleek crystal emblem.", true);
        this.showPackCount = boolSetting("show_pack_count", "Show Extra Count", "Append a +N badge when multiple custom packs are stacked.", false);
        this.stripFormatting = boolSetting("strip_formatting", "Clean Name", "Strip legacy § color codes and file extensions from pack name.", true);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        Minecraft mc = Minecraft.getInstance();
        refreshPackCacheIfDue(mc);

        Theme theme = ExtHudSupport.theme();
        boolean iconOn = showIcon.isEnabled();

        String displayTitle;
        int extraPacks;
        boolean renderPackTexture;
        if (previewMode && cachedCustomPackCount == 0) {
            displayTitle = "Prismatic 16x";
            extraPacks = 1;
            renderPackTexture = false;
        } else {
            displayTitle = cachedPackTitle;
            extraPacks = Math.max(0, cachedCustomPackCount - 1);
            renderPackTexture = hasLoadedIcon;
        }

        if (stripFormatting.isEnabled()) {
            displayTitle = cleanPackTitle(displayTitle);
        }
        displayTitle = ExtHudSupport.truncate(displayTitle, 24);

        float nameScale = 0.80f;
        float kickerScale = 0.56f;
        String kicker = "PACK";
        String countBadge = (showPackCount.isEnabled() && extraPacks > 0) ? ("+" + extraPacks) : "";

        float padX = 6.0f;
        float iconSlotW = iconOn ? (ICON_DRAW_SIZE + 6.0f) : 0.0f;
        float nameW = CpucFonts.scaledWidth(CpucFonts.Face.UI_BOLD, displayTitle, nameScale);
        float kickerW = CpucFonts.kickerWidth(kicker, kickerScale);
        float textColW = Math.max(nameW, kickerW + 10.0f);
        float badgeW = countBadge.isEmpty() ? 0.0f : (CpucFonts.scaledWidth(CpucFonts.Face.MONO, countBadge, 0.68f) + 12.0f);

        float w = Math.max(92.0f, padX + iconSlotW + textColW + badgeW + padX + 2.0f);
        float h = PILL_HEIGHT;
        ExtHudSupport.updateSize(this, w, h);

        ExtHudSupport.beginTransform(graphics, this);
        ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.42f, 0.08f);

        float cursorX = padX;
        if (iconOn) {
            float iy = (h - ICON_DRAW_SIZE) * 0.5f;
            if (renderPackTexture) {
                // Crisp subtle frame behind pack icon
                GlassRenderer.drawRoundedRect(
                    graphics,
                    cursorX - 0.5f,
                    iy - 0.5f,
                    ICON_DRAW_SIZE + 1.0f,
                    ICON_DRAW_SIZE + 1.0f,
                    CornerRadii.uniform(3.0f),
                    ColorMath.withAlphaF(0xFF0A101C, 0.85f),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.45f),
                    0.75f
                );
                graphics.blit(
                    RenderPipelines.GUI_TEXTURED,
                    PACK_ICON_ID,
                    Math.round(cursorX),
                    Math.round(iy),
                    0.0f,
                    0.0f,
                    ICON_DRAW_SIZE,
                    ICON_DRAW_SIZE,
                    loadedIconW,
                    loadedIconH,
                    loadedIconW,
                    loadedIconH,
                    0xFFFFFFFF
                );
            } else {
                // Boutique tinted obsidian frame + procedural CPUC crystal emblem
                GlassRenderer.drawRoundedRect(
                    graphics,
                    cursorX,
                    iy,
                    ICON_DRAW_SIZE,
                    ICON_DRAW_SIZE,
                    CornerRadii.uniform(4.0f),
                    ColorMath.blendOver(0xD80A101C, ColorMath.withAlphaF(theme.accentPrimary(), 0.16f)),
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.65f),
                    0.85f
                );
                GlassRenderer.drawProceduralIcon(
                    graphics,
                    IconId.CRYSTAL,
                    cursorX + 2.0f,
                    iy + 2.0f,
                    ICON_DRAW_SIZE - 4.0f,
                    theme.accentPrimary()
                );
            }
            cursorX += iconSlotW;
        }

        // Stacked kicker + pack name
        CpucFonts.drawKicker(
            graphics,
            kicker,
            cursorX,
            4.0f,
            ColorMath.withAlphaF(theme.textSecondary(), 0.76f),
            kickerScale
        );
        CpucFonts.drawScaled(
            graphics,
            CpucFonts.Face.UI_BOLD,
            displayTitle,
            cursorX,
            11.0f,
            nameScale,
            theme.textPrimary(),
            false
        );

        if (!countBadge.isEmpty()) {
            float bw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, countBadge, 0.68f) + 7.0f;
            float bh = 12.0f;
            float bx = w - padX - bw;
            float by = (h - bh) * 0.5f;
            GlassRenderer.drawRoundedRect(
                graphics,
                bx,
                by,
                bw,
                bh,
                CornerRadii.pill(bh),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.18f),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.55f),
                0.75f
            );
            CpucFonts.drawCentered(
                graphics,
                CpucFonts.Face.MONO,
                countBadge,
                bx + bw * 0.5f,
                by + (bh - CpucFonts.lineHeight() * 0.68f) * 0.5f + 0.5f,
                0.68f,
                theme.accentPrimary(),
                false
            );
        }

        ExtHudSupport.endTransform(graphics);
    }

    private void refreshPackCacheIfDue(Minecraft mc) {
        if (mc == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if ((now - lastPollMs) < 1000L && cachedPackId != null) {
            return;
        }
        lastPollMs = now;

        PackRepository repo = mc.getResourcePackRepository();
        if (repo == null) {
            return;
        }

        Collection<Pack> selected = repo.getSelectedPacks();
        List<Pack> ordered = new ArrayList<>(selected);
        Pack topCustom = null;
        int customCount = 0;

        // Selected packs are ordered lowest-to-highest priority; iterate backwards to pick active top pack
        for (int i = ordered.size() - 1; i >= 0; i--) {
            Pack pack = ordered.get(i);
            if (pack == null || isBuiltInPack(pack)) {
                continue;
            }
            customCount++;
            if (topCustom == null) {
                topCustom = pack;
            }
        }

        cachedCustomPackCount = customCount;
        String nextId = topCustom != null ? topCustom.getId() : "vanilla";
        if (nextId.equals(cachedPackId)) {
            return;
        }

        cachedPackId = nextId;
        if (topCustom == null) {
            cachedPackTitle = "Vanilla Default";
            hasLoadedIcon = false;
            return;
        }

        String rawTitle = topCustom.getTitle() != null ? topCustom.getTitle().getString() : topCustom.getId();
        cachedPackTitle = (rawTitle == null || rawTitle.isBlank()) ? topCustom.getId() : rawTitle;
        hasLoadedIcon = loadPackIconTexture(mc, topCustom);
    }

    private boolean loadPackIconTexture(Minecraft mc, Pack pack) {
        if (mc.getTextureManager() == null) {
            return false;
        }
        try (PackResources resources = pack.open()) {
            IoSupplier<InputStream> iconSupplier = resources.getRootResource("pack.png");
            if (iconSupplier == null) {
                return false;
            }
            try (InputStream stream = iconSupplier.get()) {
                NativeImage image = NativeImage.read(stream);
                loadedIconW = Math.max(1, image.getWidth());
                loadedIconH = Math.max(1, image.getHeight());
                DynamicTexture texture = new DynamicTexture(() -> "cpuc_pack_icon", image);
                mc.getTextureManager().register(PACK_ICON_ID, texture);
                return true;
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isBuiltInPack(Pack pack) {
        String id = pack.getId();
        if (id == null) {
            return true;
        }
        String lower = id.toLowerCase(Locale.ROOT);
        return lower.equals("vanilla")
            || lower.equals("fabric")
            || lower.equals("programmer_art")
            || lower.equals("high_contrast")
            || lower.startsWith("fabric-")
            || lower.startsWith("mod/");
    }

    private static String cleanPackTitle(String title) {
        if (title == null) {
            return "";
        }
        String s = FORMATTING_CODE_PATTERN.matcher(title).replaceAll("").trim();
        if (s.startsWith("file/")) {
            s = s.substring(5);
        }
        if (s.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            s = s.substring(0, s.length() - 4);
        }
        return s.isEmpty() ? "Resource Pack" : s;
    }
}
