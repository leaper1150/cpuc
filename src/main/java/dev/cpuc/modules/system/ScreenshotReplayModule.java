package dev.cpuc.modules.system;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.Util;

/**
 * Prismatic Precision Screenshot &amp; Replay Manager.
 *
 * <p>Hooks {@link net.minecraft.client.Screenshot} saves to display a frosted-glass top-right
 * floating toast with 1-click {@code [Copy]} (Linux Wayland {@code wl-copy}, X11 {@code xclip},
 * or AWT fallback), {@code [Open]}, and {@code [Folder]} actions, auto-dismissing smoothly after 6s.
 * Also auto-detects installed ReplayMod / Flashback mods and renders a subtle replay status pill.
 */
public final class ScreenshotReplayModule extends Module {
    public static final String ID = "screenshot_replay_manager";
    private static final float TOAST_DURATION_SECONDS = 6.0f;

    private static volatile ScreenshotReplayModule instance;

    public final BoolSetting showGlassToast = boolSetting(
        "show_glass_toast", "Frosted Screenshot Toast",
        "Show a Prismatic Precision floating toast with Copy, Open, and Folder buttons on screenshot capture.",
        true
    );
    public final BoolSetting autoCopyToClipboard = boolSetting(
        "auto_copy_clipboard", "Auto-Copy Image",
        "Automatically copy newly captured screenshots to the system clipboard.",
        false
    );
    public final BoolSetting chatQuickLinks = boolSetting(
        "chat_quick_links", "Chat Action Links",
        "Append clickable [Open] and [Folder] links in chat after capturing a screenshot.",
        true
    );
    public final BoolSetting showReplayStatusPill = boolSetting(
        "show_replay_status_pill", "Replay Mod Status Pill",
        "Display a compact indicator pill when ReplayMod or Flashback is detected.",
        true
    );

    private final boolean replayModLoaded;
    private final boolean flashbackLoaded;

    private final SpringFloat slideSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    private volatile Path lastScreenshotPath;
    private volatile String toastTitle = "Screenshot saved!";
    private volatile String toastSubtitle = "";
    private volatile float toastRemainingSeconds = 0.0f;
    private volatile boolean toastCopiedFeedback = false;

    // Cached clickable hitboxes for when mouse cursor is free
    private float toastX, toastY, toastW, toastH;
    private float copyX, copyY, copyW, copyH;
    private float openX, openY, openW, openH;
    private float folderX, folderY, folderW, folderH;
    private volatile boolean toastVisibleForClicks = false;

    public ScreenshotReplayModule() {
        super(
            ID,
            "Screenshot & Replay Manager",
            "Frosted-glass screenshot toast with Wayland/X11 clipboard copy, quick Open/Folder actions, and ReplayMod/Flashback detection.",
            Category.SYSTEM,
            true
        );
        this.replayModLoaded = detectModSafely("replaymod");
        this.flashbackLoaded = detectModSafely("flashback");
        instance = this;
    }

    public static ScreenshotReplayModule getInstance() {
        return instance;
    }

    private static boolean detectModSafely(String modId) {
        try {
            return FabricLoader.getInstance().isModLoaded(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public boolean isReplayModLoaded() {
        return replayModLoaded;
    }

    public boolean isFlashbackLoaded() {
        return flashbackLoaded;
    }

    public boolean hasAnyReplayMod() {
        return replayModLoaded || flashbackLoaded;
    }

    public String getReplayStatusLabel() {
        if (replayModLoaded && flashbackLoaded) {
            return "REPLAY + FLASHBACK";
        }
        if (replayModLoaded) {
            return "REPLAYMOD READY";
        }
        if (flashbackLoaded) {
            return "FLASHBACK READY";
        }
        return "NO REPLAY MOD";
    }

    /**
     * Called from {@code ScreenshotManagerMixin} immediately after a screenshot PNG is written to disk.
     */
    public void onScreenshotSaved(Path savedFile) {
        if (savedFile == null) {
            return;
        }
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        if (!isEffectivelyEnabled(safe)) {
            return;
        }

        Path absPath = savedFile.toAbsolutePath();
        this.lastScreenshotPath = absPath;
        this.toastTitle = "Screenshot saved!";
        this.toastSubtitle = absPath.getFileName() != null ? absPath.getFileName().toString() : absPath.toString();
        this.toastCopiedFeedback = false;
        this.toastRemainingSeconds = TOAST_DURATION_SECONDS;
        this.slideSpring.setTarget(1.0f);

        if (autoCopyToClipboard.isEnabled()) {
            copyImageToClipboardAsync(absPath);
        }

        if (chatQuickLinks.isEnabled()) {
            postChatQuickLinks(absPath);
        }
    }

    private void postChatQuickLinks(Path file) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        mc.execute(() -> {
            if (mc.gui == null || mc.gui.hud == null || mc.gui.hud.getChat() == null) {
                return;
            }
            Path folder = file.getParent() != null ? file.getParent() : file;
            MutableComponent openLink = Component.literal("[Open]")
                .withStyle(Style.EMPTY
                    .withColor(ChatFormatting.AQUA)
                    .withBold(true)
                    .withClickEvent(new ClickEvent.OpenFile(file))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Open " + file.getFileName()))));
            MutableComponent folderLink = Component.literal("[Folder]")
                .withStyle(Style.EMPTY
                    .withColor(ChatFormatting.GREEN)
                    .withBold(true)
                    .withClickEvent(new ClickEvent.OpenFile(folder))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Open screenshots directory"))));

            MutableComponent line = Component.literal("CPUC // ")
                .withStyle(ChatFormatting.DARK_AQUA)
                .append(openLink)
                .append(Component.literal(" "))
                .append(folderLink);
            mc.gui.hud.getChat().addClientSystemMessage(line);
        });
    }

    public void onHudExtract(HudExtractEvent event) {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return;
        }
        boolean safe = client.moduleManager().isCompetitiveSafeMode();
        if (!isEffectivelyEnabled(safe)) {
            toastVisibleForClicks = false;
            return;
        }

        Theme theme = client.themeManager().getRenderedTheme();
        GlassStyle style = client.currentGlassStyle();
        float dt = client.frameDeltaSeconds();
        GuiGraphicsExtractor gui = event.graphics();
        int screenW = event.screenWidth();

        float topOffset = 10.0f;

        // Compact ReplayMod / Flashback status pill when detected
        if (showReplayStatusPill.isEnabled() && hasAnyReplayMod()) {
            String label = getReplayStatusLabel();
            float pillH = 16.0f;
            float pillW = CpucFonts.width(CpucFonts.Face.MONO, label) + 22.0f;
            float px = screenW - pillW - 10.0f;
            float py = topOffset;
            CornerRadii pillR = CornerRadii.pill(pillH);

            GlassRenderer.drawGlassPanel(gui, px, py, pillW, pillH, pillR, style, 0.55f, 0.14f);
            GlassRenderer.drawRoundedRect(
                gui, px, py, pillW, pillH, pillR,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.62f),
                ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.68f),
                0.85f
            );
            GlassRenderer.drawCircle(gui, px + 8.0f, py + pillH * 0.5f, 2.5f, UiDraw.COLOR_EMERALD, 0, 0.0f);
            CpucFonts.drawMono(
                gui, label,
                Math.round(px + 14.0f),
                Math.round(py + (pillH - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                theme.textPrimary()
            );
            topOffset += pillH + 6.0f;
        }

        // Screenshot toast animation & rendering
        if (!showGlassToast.isEnabled()) {
            toastVisibleForClicks = false;
            return;
        }

        if (toastRemainingSeconds > 0.0f) {
            toastRemainingSeconds = Math.max(0.0f, toastRemainingSeconds - dt);
            slideSpring.setTarget(toastRemainingSeconds > 0.0f ? 1.0f : 0.0f);
        } else {
            slideSpring.setTarget(0.0f);
        }

        float vis = ColorMath.clamp(slideSpring.update(dt), 0.0f, 1.0f);
        if (vis <= 0.02f) {
            toastVisibleForClicks = false;
            return;
        }
        toastVisibleForClicks = true;

        Minecraft mc = Minecraft.getInstance();
        double mouseX = -1.0;
        double mouseY = -1.0;
        if (mc != null && mc.mouseHandler != null && !mc.mouseHandler.isMouseGrabbed() && mc.getWindow() != null) {
            mouseX = mc.mouseHandler.getScaledXPos(mc.getWindow());
            mouseY = mc.mouseHandler.getScaledYPos(mc.getWindow());
        }

        toastW = 216.0f;
        toastH = 62.0f;
        toastX = screenW - toastW - 10.0f + (1.0f - vis) * (toastW + 24.0f);
        toastY = topOffset;

        CornerRadii r = CornerRadii.uniform(9.0f);
        int accent = toastCopiedFeedback ? UiDraw.COLOR_EMERALD : theme.accentPrimary();
        GlassRenderer.drawGlassPanel(gui, toastX, toastY, toastW, toastH, r, style, 0.85f, 0.22f * vis);
        GlassRenderer.drawRoundedRect(
            gui, toastX, toastY, toastW, toastH, r,
            ColorMath.withAlphaF(theme.glassBaseColor(), 0.72f * vis),
            ColorMath.withAlphaF(accent, 0.72f * vis),
            1.05f
        );

        // Progress bar along top edge
        float progress = ColorMath.clamp(toastRemainingSeconds / TOAST_DURATION_SECONDS, 0.0f, 1.0f);
        GlassRenderer.drawRoundedGradient(
            gui, toastX + 8.0f, toastY + 1.5f, Math.max(2.0f, (toastW - 16.0f) * progress), 1.6f,
            CornerRadii.pill(1.6f),
            ColorMath.withAlphaF(accent, 0.90f * vis),
            ColorMath.withAlphaF(theme.accentSecondary(), 0.75f * vis),
            false
        );

        GlassRenderer.drawProceduralIcon(gui, IconId.CAMERA, toastX + 10.0f, toastY + 11.0f, 12.0f,
            ColorMath.withAlphaF(accent, vis));
        CpucFonts.drawUiBold(gui, toastTitle, Math.round(toastX + 26.0f), Math.round(toastY + 9.0f),
            ColorMath.withAlphaF(theme.textPrimary(), vis));
        String fileText = UiDraw.truncate(CpucFonts.Face.MONO, toastSubtitle, toastW - 34.0f);
        CpucFonts.drawMono(gui, fileText, Math.round(toastX + 26.0f), Math.round(toastY + 21.5f),
            ColorMath.withAlphaF(theme.textSecondary(), vis));

        // Action pills: [Copy] [Open] [Folder]
        float pad = 10.0f;
        float gap = 5.0f;
        float btnH = 18.0f;
        float btnY = toastY + toastH - btnH - 7.0f;
        float btnW = (toastW - pad * 2.0f - gap * 2.0f) / 3.0f;

        copyX = toastX + pad;
        copyY = btnY;
        copyW = btnW;
        copyH = btnH;

        openX = copyX + btnW + gap;
        openY = btnY;
        openW = btnW;
        openH = btnH;

        folderX = openX + btnW + gap;
        folderY = btnY;
        folderW = btnW;
        folderH = btnH;

        drawActionChip(gui, copyX, copyY, copyW, copyH, toastCopiedFeedback ? "Copied!" : "Copy",
            UiDraw.isInside(mouseX, mouseY, copyX, copyY, copyW, copyH), true, vis, theme, accent);
        drawActionChip(gui, openX, openY, openW, openH, "Open",
            UiDraw.isInside(mouseX, mouseY, openX, openY, openW, openH), false, vis, theme, accent);
        drawActionChip(gui, folderX, folderY, folderW, folderH, "Folder",
            UiDraw.isInside(mouseX, mouseY, folderX, folderY, folderW, folderH), false, vis, theme, accent);
    }

    private static void drawActionChip(
        GuiGraphicsExtractor gui, float x, float y, float w, float h,
        String label, boolean hovered, boolean primary, float vis, Theme theme, int accent
    ) {
        int fill = primary
            ? ColorMath.withAlphaF(accent, (hovered ? 0.34f : 0.20f) * vis)
            : ColorMath.withAlphaF(theme.glassBaseColor(), (hovered ? 0.85f : 0.60f) * vis);
        int border = (primary || hovered)
            ? ColorMath.withAlphaF(accent, (hovered ? 0.90f : 0.62f) * vis)
            : ColorMath.withAlphaF(0xFFFFFFFF, 0.18f * vis);
        GlassRenderer.drawRoundedRect(gui, x, y, w, h, CornerRadii.uniform(5.0f), fill, border, 0.85f);
        float tw = CpucFonts.width(CpucFonts.Face.UI_BOLD, label);
        CpucFonts.drawUiBold(
            gui, label,
            Math.round(x + (w - tw) * 0.5f),
            Math.round(y + (h - CpucFonts.lineHeight()) * 0.5f + 0.5f),
            ColorMath.withAlphaF(theme.textPrimary(), vis)
        );
    }

    /**
     * Handles left clicks on the floating screenshot toast when the mouse cursor is free.
     *
     * @return {@code true} if the click was consumed by one of the toast action buttons
     */
    public boolean handleToastClick(double mouseX, double mouseY) {
        if (!toastVisibleForClicks || lastScreenshotPath == null) {
            return false;
        }
        if (!UiDraw.isInside(mouseX, mouseY, toastX, toastY, toastW, toastH)) {
            return false;
        }
        CpucClient client = CpucClient.getInstance();
        Path file = lastScreenshotPath;

        if (UiDraw.isInside(mouseX, mouseY, copyX, copyY, copyW, copyH)) {
            if (client != null) client.playTactileClick(1.28f);
            copyImageToClipboardAsync(file);
            toastRemainingSeconds = Math.max(toastRemainingSeconds, 3.0f);
            return true;
        }
        if (UiDraw.isInside(mouseX, mouseY, openX, openY, openW, openH)) {
            if (client != null) client.playTactileClick(1.20f);
            openPathSafely(file);
            return true;
        }
        if (UiDraw.isInside(mouseX, mouseY, folderX, folderY, folderW, folderH)) {
            if (client != null) client.playTactileClick(1.18f);
            openPathSafely(file.getParent() != null ? file.getParent() : file);
            return true;
        }
        return false;
    }

    public void copyImageToClipboardAsync(Path pngPath) {
        if (pngPath == null || !Files.isRegularFile(pngPath)) {
            return;
        }
        Thread worker = new Thread(() -> {
            boolean ok = copyImageToClipboard(pngPath);
            if (ok) {
                toastCopiedFeedback = true;
                toastTitle = "Copied to clipboard!";
            } else {
                toastTitle = "Copy failed (no tool)";
            }
        }, "CPUC-Screenshot-Clipboard");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Copies a PNG image to the system clipboard cleanly across Linux Wayland ({@code wl-copy}),
     * Linux X11 ({@code xclip}), macOS ({@code osascript}), and AWT {@link Toolkit} fallback.
     */
    public static boolean copyImageToClipboard(Path pngPath) {
        if (pngPath == null || !Files.isRegularFile(pngPath)) {
            return false;
        }
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (os.contains("linux")) {
            boolean isWayland = System.getenv("WAYLAND_DISPLAY") != null
                || "wayland".equalsIgnoreCase(System.getenv("XDG_SESSION_TYPE"));
            if (isWayland && tryWaylandCopy(pngPath)) {
                return true;
            }
            if (tryXclipCopy(pngPath)) {
                return true;
            }
            if (!isWayland && tryWaylandCopy(pngPath)) {
                return true;
            }
        } else if (os.contains("mac")) {
            if (tryMacOsCopy(pngPath)) {
                return true;
            }
        }
        return tryAwtClipboardCopy(pngPath);
    }

    private static boolean tryWaylandCopy(Path pngPath) {
        try {
            byte[] bytes = Files.readAllBytes(pngPath);
            Process process = new ProcessBuilder("wl-copy", "--type", "image/png").start();
            try (OutputStream out = process.getOutputStream()) {
                out.write(bytes);
            }
            return process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryXclipCopy(Path pngPath) {
        try {
            Process process = new ProcessBuilder(
                "xclip", "-selection", "clipboard", "-t", "image/png", "-i", pngPath.toAbsolutePath().toString()
            ).start();
            return process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryMacOsCopy(Path pngPath) {
        try {
            String escaped = pngPath.toAbsolutePath().toString().replace("\\", "\\\\").replace("\"", "\\\"");
            String script = "set the clipboard to (read (POSIX file \"" + escaped + "\") as «class PNGf»)";
            Process process = new ProcessBuilder("osascript", "-e", script).start();
            return process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryAwtClipboardCopy(Path pngPath) {
        if (GraphicsEnvironment.isHeadless()) {
            return false;
        }
        try {
            BufferedImage img = ImageIO.read(pngPath.toFile());
            if (img == null) {
                return false;
            }
            Transferable transferable = new Transferable() {
                @Override
                public DataFlavor[] getTransferDataFlavors() {
                    return new DataFlavor[]{DataFlavor.imageFlavor};
                }

                @Override
                public boolean isDataFlavorSupported(DataFlavor flavor) {
                    return DataFlavor.imageFlavor.equals(flavor);
                }

                @Override
                public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                    if (!DataFlavor.imageFlavor.equals(flavor)) {
                        throw new UnsupportedFlavorException(flavor);
                    }
                    return (Image) img;
                }
            };
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(transferable, null);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void openPathSafely(Path path) {
        if (path == null) {
            return;
        }
        try {
            Util.getPlatform().openPath(path);
        } catch (Throwable t) {
            CpucClient.LOGGER.warn("[CPUC] Failed to open path {}", path, t);
        }
    }
}
