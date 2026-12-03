package dev.cpuc.modules.hud.ext;

import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.modules.hud.CombatStateTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Modular frosted-glass Telemetry Pills bar with individually toggleable
 * FPS, Ping, CPS, Server IP, and 12h/24h Clock readouts separated by crisp hairlines.
 */
public final class TelemetryPillsHudModule extends HudModule {
    public enum ClockMode {
        HOUR_12("12-Hour"),
        HOUR_24("24-Hour");

        private final String label;

        ClockMode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final float BAR_HEIGHT = 20.0f;
    private static final DateTimeFormatter FORMAT_12H = DateTimeFormatter.ofPattern("hh:mm a", Locale.ROOT);
    private static final DateTimeFormatter FORMAT_24H = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

    private final BoolSetting showFps;
    private final BoolSetting showPing;
    private final BoolSetting showCps;
    private final BoolSetting showServerIp;
    private final BoolSetting showClock;
    private final ModeSetting<ClockMode> clockMode;

    public TelemetryPillsHudModule() {
        super(
            "telemetry_pills",
            "Telemetry Pills",
            "Modular frosted-glass telemetry bar for FPS, Ping, CPS, Server IP, and real-time clock.",
            Category.HUD,
            false,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.0f, 0.0f,
            8.0f, 8.0f,
            0.82f,
            196.0f, BAR_HEIGHT
        );

        this.showFps = boolSetting("show_fps", "Show FPS", "Display live framerate readout.", true);
        this.showPing = boolSetting("show_ping", "Show Ping", "Display server network latency in milliseconds.", true);
        this.showCps = boolSetting("show_cps", "Show CPS", "Display rolling 1-second LMB | RMB clicks per second.", true);
        this.showServerIp = boolSetting("show_server_ip", "Show Server IP", "Display active multiplayer server address.", false);
        this.showClock = boolSetting("show_clock", "Show Clock", "Display local wall-clock time.", true);
        this.clockMode = modeSetting("clock_mode", "Clock Format", "Choose 12-hour or 24-hour clock formatting.", ClockMode.HOUR_12);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        Theme theme = ExtHudSupport.theme();
        Minecraft mc = Minecraft.getInstance();

        List<Segment> segments = new ArrayList<>(5);

        if (showFps.isEnabled()) {
            int fps = previewMode ? 360 : (mc != null ? mc.getFps() : 0);
            int fpsCol = fps >= 120
                ? theme.textPrimary()
                : (fps >= 60 ? ExtHudSupport.COLOR_AMBER : ExtHudSupport.COLOR_CRIMSON);
            segments.add(new Segment(Integer.toString(fps), "FPS", fpsCol));
        }

        if (showPing.isEnabled()) {
            int ping = previewMode ? 18 : resolvePing(mc);
            String pingVal = ping >= 0 ? Integer.toString(ping) : "--";
            int pingCol;
            if (ping < 0) {
                pingCol = theme.textSecondary();
            } else if (ping <= 55) {
                pingCol = ExtHudSupport.COLOR_EMERALD;
            } else if (ping <= 120) {
                pingCol = ExtHudSupport.COLOR_AMBER;
            } else {
                pingCol = ExtHudSupport.COLOR_CRIMSON;
            }
            segments.add(new Segment(pingVal, "MS", pingCol));
        }

        if (showCps.isEnabled()) {
            CombatStateTracker tracker = CombatStateTracker.getInstance();
            int lmb = previewMode ? 12 : tracker.getLeftCps();
            int rmb = previewMode ? 8 : tracker.getRightCps();
            int cpsCol = (lmb >= 10 || rmb >= 10) ? theme.accentPrimary() : theme.textPrimary();
            segments.add(new Segment(lmb + "|" + rmb, "CPS", cpsCol));
        }

        if (showServerIp.isEnabled()) {
            String ip = previewMode ? "play.cpuc.gg" : resolveServerIp(mc);
            segments.add(new Segment(ExtHudSupport.truncate(ip, 22), "", theme.textPrimary()));
        }

        if (showClock.isEnabled()) {
            DateTimeFormatter fmt = clockMode.get() == ClockMode.HOUR_24 ? FORMAT_24H : FORMAT_12H;
            String timeStr = previewMode
                ? (clockMode.get() == ClockMode.HOUR_24 ? "21:42" : "09:42 PM")
                : LocalTime.now().format(fmt);
            segments.add(new Segment(timeStr, "", theme.textPrimary()));
        }

        if (segments.isEmpty()) {
            segments.add(new Segment("CPUC", "HUD", theme.accentPrimary()));
        }

        float valScale = 0.80f;
        float lblScale = 0.62f;
        float padLeft = 12.0f;
        float padRight = 8.0f;
        float sepGap = 6.5f;

        float[] segWidths = new float[segments.size()];
        float contentW = 0.0f;
        for (int i = 0; i < segments.size(); i++) {
            Segment seg = segments.get(i);
            float vw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, seg.value(), valScale);
            float lw = seg.label().isEmpty() ? 0.0f : (3.0f + CpucFonts.kickerWidth(seg.label(), lblScale));
            segWidths[i] = vw + lw;
            contentW += segWidths[i];
            if (i + 1 < segments.size()) {
                contentW += sepGap * 2.0f + 1.0f;
            }
        }

        float w = Math.max(54.0f, padLeft + contentW + padRight);
        float h = BAR_HEIGHT;
        ExtHudSupport.updateSize(this, w, h);

        ExtHudSupport.beginTransform(graphics, this);
        ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.42f, 0.08f);

        // Signature micro-diamond status anchor on the left edge
        GlassRenderer.drawDiamondAccent(graphics, 6.0f, h * 0.5f, 3.8f, theme.accentPrimary());

        float cursorX = padLeft;
        float valY = (h - CpucFonts.lineHeight() * valScale) * 0.5f + 0.5f;
        float lblY = (h - CpucFonts.lineHeight() * lblScale) * 0.5f + 0.8f;

        for (int i = 0; i < segments.size(); i++) {
            Segment seg = segments.get(i);
            CpucFonts.drawScaled(
                graphics,
                CpucFonts.Face.MONO,
                seg.value(),
                cursorX,
                valY,
                valScale,
                seg.valueColor(),
                false
            );
            float vw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, seg.value(), valScale);
            if (!seg.label().isEmpty()) {
                CpucFonts.drawKicker(
                    graphics,
                    seg.label(),
                    cursorX + vw + 3.0f,
                    lblY,
                    ColorMath.withAlphaF(theme.textSecondary(), 0.80f),
                    lblScale
                );
            }
            cursorX += segWidths[i];
            if (i + 1 < segments.size()) {
                cursorX += sepGap;
                ExtHudSupport.drawHairlineDivider(graphics, cursorX, 4.5f, h - 9.0f);
                cursorX += 1.0f + sepGap;
            }
        }

        ExtHudSupport.endTransform(graphics);
    }

    private static int resolvePing(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return -1;
        }
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) {
            return -1;
        }
        PlayerInfo info = connection.getPlayerInfo(mc.player.getUUID());
        return info != null ? Math.max(0, info.getLatency()) : -1;
    }

    private static String resolveServerIp(Minecraft mc) {
        if (mc == null) {
            return "Singleplayer";
        }
        ServerData data = mc.getCurrentServer();
        if (data != null && data.ip != null && !data.ip.isBlank()) {
            return data.ip;
        }
        return "Singleplayer";
    }

    private record Segment(String value, String label, int valueColor) {
    }
}
