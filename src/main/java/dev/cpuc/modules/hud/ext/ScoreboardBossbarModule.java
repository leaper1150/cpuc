package dev.cpuc.modules.hud.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.mixin.hud.ext.BossHealthOverlayAccessor;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.BossEvent;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Replaces vanilla's {@link VanillaHudElements#SCOREBOARD} and {@link VanillaHudElements#BOSS_BAR}
 * via {@link HudElementRegistry#replaceElement} with Prismatic Precision frosted-glass surfaces,
 * while falling back cleanly to vanilla rendering whenever disabled.
 */
public final class ScoreboardBossbarModule extends HudModule {
    private static final Comparator<PlayerScoreEntry> SCORE_DISPLAY_ORDER =
        Comparator.comparing(PlayerScoreEntry::value)
            .reversed()
            .thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER);

    private static final int MAX_SCOREBOARD_LINES = 15;
    private static final float BOSS_PILL_WIDTH = 188.0f;
    private static final float BOSS_PILL_HEIGHT = 24.0f;
    private static final float BOSS_PILL_GAP = 5.0f;

    private static final AtomicBoolean HUD_REPLACEMENTS_INSTALLED = new AtomicBoolean(false);
    private static volatile ScoreboardBossbarModule activeInstance;

    private final BoolSetting scoreboardVisible;
    private final BoolSetting hideRedNumbers;
    private final BoolSetting restyleScoreboard;
    private final BoolSetting restyleBossBar;
    private final BoolSetting bossThemeGradient;
    private final NumberSetting maxBossBars;

    public ScoreboardBossbarModule() {
        super(
            "scoreboard_bossbar",
            "Scoreboard & Bossbar",
            "Draggable frosted-glass sidebar scoreboard with optional red-number hiding and sleek frosted-glass bossbar pills.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            1.0f, 0.5f,
            -8.0f, 12.0f,
            0.80f,
            128.0f, 102.0f
        );

        this.scoreboardVisible = boolSetting("scoreboard_visible", "Show Scoreboard", "Toggle sidebar scoreboard visibility (also wired to Scoreboard Toggle keybind).", true);
        this.hideRedNumbers = boolSetting("hide_red_numbers", "Hide Red Numbers", "Strip vanilla red score integers from the right side of the sidebar.", true);
        this.restyleScoreboard = boolSetting("restyle_scoreboard", "Restyle Scoreboard", "Render scoreboard inside a draggable frosted-glass panel (vanilla fallback when off).", true);
        this.restyleBossBar = boolSetting("restyle_bossbar", "Restyle Bossbar", "Render active boss events in sleek frosted-glass pills with gradient progress bars.", true);
        this.bossThemeGradient = boolSetting("boss_theme_gradient", "Theme Gradient Bar", "Use active CPUC theme gradient for bossbar fill instead of vanilla boss colors.", true);
        this.maxBossBars = numberSetting("max_bossbars", "Max Bossbars", "Maximum number of stacked bossbar pills rendered simultaneously.", 3.0, 1.0, 5.0, 1.0, "");
    }

    public void installHooks(KeybindManager keys) {
        activeInstance = this;

        if (keys != null) {
            keys.onGlobalTrigger(KeybindManager.BIND_SCOREBOARD_TOGGLE, () -> {
                scoreboardVisible.toggle();
                CpucClient client = CpucClient.getInstance();
                if (client != null) {
                    client.playTactileClick(scoreboardVisible.isEnabled() ? 1.24f : 0.96f);
                }
            });
        }

        if (HUD_REPLACEMENTS_INSTALLED.compareAndSet(false, true)) {
            HudElementRegistry.replaceElement(VanillaHudElements.SCOREBOARD, vanilla -> (graphics, deltaTracker) -> {
                ScoreboardBossbarModule mod = activeInstance;
                if (mod == null || !mod.isEffectivelyEnabled(ExtHudSupport.isCompetitiveSafeMode())) {
                    vanilla.extractRenderState(graphics, deltaTracker);
                    return;
                }
                if (!mod.scoreboardVisible.isEnabled()) {
                    return; // Scoreboard explicitly hidden via toggle/keybind
                }
                if (!mod.restyleScoreboard.isEnabled()) {
                    vanilla.extractRenderState(graphics, deltaTracker);
                }
                // Otherwise suppressed here; rendered in CPUC's glass HUD pass with Kawase blur & corner merging
            });

            HudElementRegistry.replaceElement(VanillaHudElements.BOSS_BAR, vanilla -> (graphics, deltaTracker) -> {
                ScoreboardBossbarModule mod = activeInstance;
                if (mod == null
                    || !mod.isEffectivelyEnabled(ExtHudSupport.isCompetitiveSafeMode())
                    || !mod.restyleBossBar.isEnabled()) {
                    vanilla.extractRenderState(graphics, deltaTracker);
                }
                // Otherwise suppressed here; rendered in CPUC's glass HUD pass with fresh Kawase blur
            });
        }
    }

    public boolean isScoreboardVisible() {
        return scoreboardVisible.isEnabled();
    }

    public void setScoreboardVisible(boolean visible) {
        scoreboardVisible.set(visible);
    }

    public boolean isHideRedNumbers() {
        return hideRedNumbers.isEnabled();
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        if (previewMode) {
            renderPreviewScoreboard(graphics);
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }

        if (scoreboardVisible.isEnabled() && restyleScoreboard.isEnabled()) {
            renderLiveScoreboard(graphics, mc);
        }

        if (restyleBossBar.isEnabled()) {
            renderLiveBossBars(graphics, mc);
        }
    }

    // -------------------------------------------------------------------------
    // Scoreboard Rendering
    // -------------------------------------------------------------------------

    private void renderLiveScoreboard(GuiGraphicsExtractor graphics, Minecraft mc) {
        Scoreboard scoreboard = mc.level.getScoreboard();
        if (scoreboard == null) {
            return;
        }
        Objective objective = resolveSidebarObjective(scoreboard, mc.player.getScoreboardName());
        if (objective == null) {
            return;
        }

        Font font = mc.font;
        if (font == null) {
            return;
        }

        NumberFormat defaultFmt = objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
        boolean hideNumbers = hideRedNumbers.isEnabled();

        List<ScoreLine> lines = scoreboard.listPlayerScores(objective).stream()
            .filter(entry -> !entry.isHidden())
            .sorted(SCORE_DISPLAY_ORDER)
            .limit(MAX_SCOREBOARD_LINES)
            .map(entry -> {
                PlayerTeam team = scoreboard.getPlayersTeam(entry.owner());
                Component formattedName = PlayerTeam.formatNameForTeam(team, entry.ownerName());
                Component scoreComp = hideNumbers ? Component.empty() : entry.formatValue(defaultFmt);
                int nameW = font.width(formattedName);
                int scoreW = hideNumbers ? 0 : font.width(scoreComp);
                return new ScoreLine(formattedName, scoreComp, nameW, scoreW);
            })
            .toList();

        Component title = objective.getDisplayName();
        int titleW = font.width(title);
        int maxLineW = titleW;
        for (ScoreLine line : lines) {
            int rowW = line.nameWidth() + (line.scoreWidth() > 0 ? 10 + line.scoreWidth() : 0);
            if (rowW > maxLineW) {
                maxLineW = rowW;
            }
        }

        float padX = 8.0f;
        float padTop = 6.0f;
        float padBottom = 6.0f;
        float headerH = 13.0f;
        float dividerGap = lines.isEmpty() ? 0.0f : 4.0f;
        float rowH = 10.5f;

        float w = Math.max(96.0f, maxLineW + padX * 2.0f);
        float h = padTop + headerH + dividerGap + lines.size() * rowH + padBottom;
        ExtHudSupport.updateSize(this, w, h);

        Theme theme = ExtHudSupport.theme();
        ExtHudSupport.beginTransform(graphics, this);
        ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.45f, 0.10f);

        // Subtle top accent bar along header
        GlassRenderer.drawRoundedGradient(
            graphics,
            padX,
            3.0f,
            w - padX * 2.0f,
            1.5f,
            CornerRadii.pill(1.5f),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.72f),
            ColorMath.withAlphaF(theme.accentSecondary(), 0.72f)
        );

        // Centered objective title (preserves server colors/gradients)
        int titleX = Math.round((w - titleW) * 0.5f);
        graphics.text(font, title, titleX, Math.round(padTop + 1.5f), theme.textPrimary(), false);

        if (!lines.isEmpty()) {
            float divY = padTop + headerH + 1.0f;
            ExtHudSupport.drawHorizontalHairline(graphics, padX, divY, w - padX * 2.0f);

            float y = padTop + headerH + dividerGap;
            for (ScoreLine line : lines) {
                int iy = Math.round(y);
                graphics.text(font, line.name(), Math.round(padX), iy, theme.textPrimary(), false);
                if (!hideNumbers && line.scoreWidth() > 0) {
                    int sx = Math.round(w - padX - line.scoreWidth());
                    graphics.text(font, line.score(), sx, iy, 0xFFFF5555, false);
                }
                y += rowH;
            }
        }

        ExtHudSupport.endTransform(graphics);
    }

    private void renderPreviewScoreboard(GuiGraphicsExtractor graphics) {
        Theme theme = ExtHudSupport.theme();
        boolean hideNumbers = hideRedNumbers.isEnabled();

        String title = "CPUC ARENA";
        String[][] sampleRows = new String[][] {
            { "Rank", "#12" },
            { "Kills", "24" },
            { "Streak", "6x" },
            { "Ping", "18ms" },
            { "Mode", "Crystal" },
            { "cpuc.gg", "" }
        };

        float padX = 8.0f;
        float padTop = 6.0f;
        float padBottom = 6.0f;
        float headerH = 13.0f;
        float dividerGap = 4.0f;
        float rowH = 10.5f;

        float w = 128.0f;
        float h = padTop + headerH + dividerGap + sampleRows.length * rowH + padBottom;
        ExtHudSupport.updateSize(this, w, h);

        ExtHudSupport.beginTransform(graphics, this);
        ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.45f, 0.12f);

        GlassRenderer.drawRoundedGradient(
            graphics,
            padX,
            3.0f,
            w - padX * 2.0f,
            1.5f,
            CornerRadii.pill(1.5f),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.78f),
            ColorMath.withAlphaF(theme.accentSecondary(), 0.78f)
        );

        CpucFonts.drawCentered(graphics, CpucFonts.Face.UI_BOLD, title, w * 0.5f, padTop + 1.5f, 0.84f, theme.accentPrimary(), false);
        ExtHudSupport.drawHorizontalHairline(graphics, padX, padTop + headerH + 1.0f, w - padX * 2.0f);

        float y = padTop + headerH + dividerGap;
        for (int i = 0; i < sampleRows.length; i++) {
            String key = sampleRows[i][0];
            String val = sampleRows[i][1];
            boolean isFooter = val.isEmpty();

            if (isFooter) {
                CpucFonts.drawCentered(
                    graphics,
                    CpucFonts.Face.MONO,
                    key,
                    w * 0.5f,
                    y + 1.0f,
                    0.76f,
                    ColorMath.withAlphaF(theme.accentSecondary(), 0.92f),
                    false
                );
            } else {
                CpucFonts.drawScaled(graphics, CpucFonts.Face.UI, key + ": ", padX, y + 0.5f, 0.78f, theme.textSecondary(), false);
                float kw = CpucFonts.scaledWidth(CpucFonts.Face.UI, key + ": ", 0.78f);
                CpucFonts.drawScaled(graphics, CpucFonts.Face.MONO, val, padX + kw, y + 0.5f, 0.78f, theme.textPrimary(), false);
                if (!hideNumbers) {
                    String num = Integer.toString(sampleRows.length - i);
                    float nw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, num, 0.76f);
                    CpucFonts.drawScaled(graphics, CpucFonts.Face.MONO, num, w - padX - nw, y + 0.5f, 0.76f, 0xFFFF5555, false);
                }
            }
            y += rowH;
        }

        ExtHudSupport.endTransform(graphics);
    }

    private static Objective resolveSidebarObjective(Scoreboard scoreboard, String playerName) {
        PlayerTeam team = scoreboard.getPlayersTeam(playerName);
        Objective objective = null;
        if (team != null) {
            Optional<TeamColor> color = team.getColor();
            if (color.isPresent()) {
                objective = scoreboard.getDisplayObjective(color.get().displaySlot());
            }
        }
        return objective != null ? objective : scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
    }

    // -------------------------------------------------------------------------
    // Bossbar Rendering
    // -------------------------------------------------------------------------

    private void renderLiveBossBars(GuiGraphicsExtractor graphics, Minecraft mc) {
        if (mc.gui == null || mc.gui.hud == null) {
            return;
        }
        BossHealthOverlay overlay = mc.gui.hud.getBossOverlay();
        if (!(overlay instanceof BossHealthOverlayAccessor accessor)) {
            return;
        }
        Map<UUID, LerpingBossEvent> events = accessor.cpuc$getEvents();
        if (events == null || events.isEmpty()) {
            return;
        }

        List<LerpingBossEvent> snapshot = new ArrayList<>(events.values());
        if (snapshot.isEmpty()) {
            return;
        }

        Theme theme = ExtHudSupport.theme();
        GlassStyle style = ExtHudSupport.glassStyle();
        Font font = mc.font;
        int screenW = graphics.guiWidth();
        int screenH = graphics.guiHeight();
        int limit = Math.max(1, maxBossBars.getInt());

        // Start cleanly below top-center Coords & Compass widget when enabled so they never collide
        float startY = resolveBossBarTopY(screenW, screenH);
        float pillW = Math.min(BOSS_PILL_WIDTH, Math.max(120.0f, screenW - 24.0f));
        float pillX = (screenW - pillW) * 0.5f;
        CornerRadii pillRadii = CornerRadii.uniform(Math.min(style.cornerRadius(), 7.0f));

        int rendered = 0;
        float y = startY;
        for (LerpingBossEvent event : snapshot) {
            if (rendered >= limit || y + BOSS_PILL_HEIGHT > screenH * 0.36f) {
                break;
            }
            if (event == null) {
                continue;
            }

            GlassRenderer.drawGlassPanel(graphics, pillX, y, pillW, BOSS_PILL_HEIGHT, pillRadii, style, 0.42f, 0.14f);

            // Title text centered cleanly above progress bar
            Component name = event.getName();
            if (font != null && name != null) {
                int tw = font.width(name);
                float maxTitleW = pillW - 16.0f;
                if (tw <= maxTitleW) {
                    graphics.text(font, name, Math.round(pillX + (pillW - tw) * 0.5f), Math.round(y + 4.0f), theme.textPrimary(), false);
                } else {
                    float s = Math.max(0.65f, maxTitleW / tw);
                    graphics.pose().pushMatrix();
                    graphics.pose().translate(pillX + (pillW - tw * s) * 0.5f, y + 4.5f);
                    graphics.pose().scale(s, s);
                    graphics.text(font, name, 0, 0, theme.textPrimary(), false);
                    graphics.pose().popMatrix();
                }
            }

            // Sleek theme or boss-color gradient progress bar
            float barX = pillX + 8.0f;
            float barY = y + BOSS_PILL_HEIGHT - 7.5f;
            float barW = pillW - 16.0f;
            float barH = 4.0f;
            float progress = ColorMath.clamp(event.getProgress(), 0.0f, 1.0f);

            int gradStart;
            int gradEnd;
            if (bossThemeGradient.isEnabled()) {
                gradStart = theme.accentPrimary();
                gradEnd = theme.accentSecondary();
            } else {
                int bossCol = bossBarColorArgb(event.getColor());
                gradStart = bossCol;
                gradEnd = ColorMath.lerpArgb(bossCol, 0xFFFFFFFF, 0.25f);
            }

            GlassRenderer.drawProgressBar(
                graphics,
                barX,
                barY,
                barW,
                barH,
                progress,
                gradStart,
                gradEnd,
                ExtHudSupport.COLOR_TRACK_BG
            );

            // Subtle segment notch ticks when boss event uses notched overlay
            int notches = notchCount(event.getOverlay());
            if (notches > 0) {
                int notchCol = ColorMath.withAlphaF(0xFF070A12, 0.65f);
                for (int n = 1; n < notches; n++) {
                    float nx = barX + (barW * n) / notches;
                    GlassRenderer.drawRoundedRect(graphics, nx - 0.4f, barY, 0.8f, barH, 0.2f, notchCol);
                }
            }

            y += BOSS_PILL_HEIGHT + BOSS_PILL_GAP;
            rendered++;
        }
    }

    private static float resolveBossBarTopY(int screenW, int screenH) {
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.moduleManager() != null) {
            boolean safeMode = client.moduleManager().isCompetitiveSafeMode();
            var opt = client.moduleManager().getById("coords_compass");
            if (opt.isPresent() && opt.get() instanceof HudModule compass && compass.isEffectivelyEnabled(safeMode)) {
                float cx = compass.resolveScreenX(screenW);
                float cw = compass.getScaledWidth();
                float cy = compass.resolveScreenY(screenH);
                float ch = compass.getScaledHeight();
                // Only offset if the compass sits near top-center
                boolean nearTopCenter = cy < 64.0f && (cx + cw) > (screenW * 0.5f - 96.0f) && cx < (screenW * 0.5f + 96.0f);
                if (nearTopCenter) {
                    return cy + ch + 6.0f;
                }
            }
        }
        return 10.0f;
    }

    private static int bossBarColorArgb(BossEvent.BossBarColor color) {
        if (color == null) {
            return 0xFF38BDF8;
        }
        return switch (color) {
            case PINK -> 0xFFF472B6;
            case BLUE -> 0xFF38BDF8;
            case RED -> 0xFFF43F5E;
            case GREEN -> 0xFF34D399;
            case YELLOW -> 0xFFFBBF24;
            case PURPLE -> 0xFFA855F7;
            case WHITE -> 0xFFE2E8F0;
        };
    }

    private static int notchCount(BossEvent.BossBarOverlay overlay) {
        if (overlay == null) {
            return 0;
        }
        return switch (overlay) {
            case NOTCHED_6 -> 6;
            case NOTCHED_10 -> 10;
            case NOTCHED_12 -> 12;
            case NOTCHED_20 -> 20;
            default -> 0;
        };
    }

    private record ScoreLine(Component name, Component score, int nameWidth, int scoreWidth) {
    }
}
