package dev.cpuc.modules.system;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerData;

/**
 * Frosted-glass top filter bar &amp; Direct-Connect History dropdown controller for
 * Minecraft 26.2's {@code JoinMultiplayerScreen}. Kept outside {@code @Mixin} classes
 * so SpongePowered Mixin bytecode transformation stays minimal and conflict-free.
 */
public final class ServerListEnhancerOverlay {
    public record TabHit(String filterId, String label, float x, float y, float w, float h) {
    }

    public record HistoryHit(
        ServerListEnhancerModule.DirectConnectEntry entry,
        float rowX, float rowY, float rowW, float rowH,
        float delX, float delY, float delW, float delH
    ) {
    }

    private final Supplier<Integer> screenWidth;
    private final Supplier<ServerData> selectedServerSupplier;
    private final Runnable applyFilterAction;
    private final Runnable parallelPingAction;
    private final Consumer<ServerData> joinAction;
    private final BooleanSupplier isPingingSupplier;

    private EditBox searchBox;
    private boolean historyOpen;

    private float barX, barY, barW, barH;
    private float searchWellX, searchWellY, searchWellW, searchWellH;
    private float favX, favY, favW, favH;
    private float folderBtnX, folderBtnY, folderBtnW, folderBtnH;
    private float pingX, pingY, pingW, pingH;
    private float histBtnX, histBtnY, histBtnW, histBtnH;
    private float dropX, dropY, dropW, dropH;

    private final List<TabHit> tabHits = new ArrayList<>();
    private final List<HistoryHit> historyHits = new ArrayList<>();

    public ServerListEnhancerOverlay(
        Supplier<Integer> screenWidth,
        Supplier<ServerData> selectedServerSupplier,
        Runnable applyFilterAction,
        Runnable parallelPingAction,
        Consumer<ServerData> joinAction,
        BooleanSupplier isPingingSupplier
    ) {
        this.screenWidth = screenWidth;
        this.selectedServerSupplier = selectedServerSupplier;
        this.applyFilterAction = applyFilterAction;
        this.parallelPingAction = parallelPingAction;
        this.joinAction = joinAction;
        this.isPingingSupplier = isPingingSupplier;
    }

    public void attachSearchBox(EditBox box) {
        this.searchBox = box;
        reposition();
    }

    public void closeDropdown() {
        this.historyOpen = false;
    }

    public void reposition() {
        int width = Math.max(320, screenWidth.get());
        barW = Math.min(548.0f, Math.max(304.0f, width - 20.0f));
        barH = 24.0f;
        barX = (width - barW) * 0.5f;
        barY = 26.0f;

        if (searchBox == null) {
            return;
        }
        float itemY = barY + 3.0f;
        float itemH = 18.0f;
        float searchW = Math.min(112.0f, Math.max(58.0f, barW * 0.21f));
        float rightCursor = barX + barW - 4.0f;

        histBtnW = 48.0f;
        histBtnH = itemH;
        histBtnX = rightCursor - histBtnW;
        histBtnY = itemY;
        rightCursor = histBtnX - 4.0f;

        pingW = 50.0f;
        pingH = itemH;
        pingX = rightCursor - pingW;
        pingY = itemY;
        rightCursor = pingX - 4.0f;

        folderBtnW = 48.0f;
        folderBtnH = itemH;
        folderBtnX = rightCursor - folderBtnW;
        folderBtnY = itemY;
        rightCursor = folderBtnX - 4.0f;

        favW = 20.0f;
        favH = itemH;
        favX = rightCursor - favW;
        favY = itemY;
        rightCursor = favX - 6.0f;

        searchWellX = Math.max(barX + 120.0f, rightCursor - searchW);
        searchWellY = itemY;
        searchWellW = Math.max(48.0f, rightCursor - searchWellX);
        searchWellH = itemH;

        searchBox.setPosition(Math.round(searchWellX + 5.0f), Math.round(barY + 7.5f));
        searchBox.setWidth(Math.round(searchWellW - 10.0f));
    }

    public Renderable createRenderable() {
        return (gui, mouseX, mouseY, partialTick) -> {
            renderBar(gui, mouseX, mouseY, partialTick);
            renderDropdown(gui, mouseX, mouseY, partialTick);
        };
    }

    public Renderable createBarRenderable() {
        return this::renderBar;
    }

    public Renderable createDropdownRenderable() {
        return this::renderDropdown;
    }

    public InputWidget createInputWidget() {
        return new InputWidget();
    }

    private ServerListEnhancerModule getEnabledModule() {
        ServerListEnhancerModule module = ServerListEnhancerModule.getInstance();
        if (module == null) {
            return null;
        }
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        return module.isEffectivelyEnabled(safe) ? module : null;
    }

    private void renderBar(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        ServerListEnhancerModule module = getEnabledModule();
        if (module == null || !module.showFilterBar.isEnabled()) {
            return;
        }
        reposition();

        CpucClient cpuc = CpucClient.getInstance();
        Theme theme = cpuc != null && cpuc.themeManager() != null
            ? cpuc.themeManager().getRenderedTheme()
            : null;
        GlassStyle style = cpuc != null && cpuc.themeManager() != null
            ? cpuc.currentGlassStyle()
            : GlassStyle.PRISM_DEFAULT;
        int accent = theme != null ? theme.accentPrimary() : 0xFF38BDF8;
        int glassBase = theme != null ? theme.glassBaseColor() : 0xFF0A0F1E;
        int textPrimary = theme != null ? theme.textPrimary() : 0xFFF1F5F9;
        int textMuted = theme != null ? theme.textMuted() : 0xFF94A3B8;

        CornerRadii barR = CornerRadii.uniform(7.0f);
        GlassRenderer.drawGlassPanel(gui, barX, barY, barW, barH, barR, style, 0.72f, 0.16f);
        GlassRenderer.drawRoundedRect(
            gui, barX, barY, barW, barH, barR,
            ColorMath.withAlphaF(glassBase, 0.66f),
            ColorMath.withAlphaF(0xFFFFFFFF, 0.18f),
            0.95f
        );

        // Filter tabs: All, Favs, custom folders
        tabHits.clear();
        float tabX = barX + 5.0f;
        float tabY = barY + 3.0f;
        float tabH = 18.0f;
        float maxTabRight = searchBox != null ? searchWellX - 6.0f : favX - 6.0f;

        List<String[]> tabs = new ArrayList<>();
        tabs.add(new String[]{ServerListEnhancerModule.FILTER_ALL, "All"});
        tabs.add(new String[]{ServerListEnhancerModule.FILTER_FAVORITES, "★ Favs"});
        for (String folder : module.getFolders()) {
            tabs.add(new String[]{folder, folder});
        }

        for (String[] tab : tabs) {
            float tw = CpucFonts.width(CpucFonts.Face.UI_BOLD, tab[1]) + 12.0f;
            if (tabX + tw > maxTabRight) {
                break;
            }
            boolean selected = tab[0].equals(module.getActiveFilter());
            boolean hovered = UiDraw.isInside(mouseX, mouseY, tabX, tabY, tw, tabH);
            int fill = selected
                ? ColorMath.withAlphaF(accent, 0.30f)
                : (hovered ? ColorMath.withAlphaF(0xFFFFFFFF, 0.10f) : 0x00000000);
            int border = selected
                ? ColorMath.withAlphaF(accent, 0.85f)
                : ColorMath.withAlphaF(0xFFFFFFFF, hovered ? 0.25f : 0.10f);
            GlassRenderer.drawRoundedRect(gui, tabX, tabY, tw, tabH, CornerRadii.pill(tabH), fill, border, 0.85f);
            CpucFonts.drawUiBold(
                gui, tab[1],
                Math.round(tabX + 6.0f),
                Math.round(tabY + (tabH - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                selected ? textPrimary : textMuted
            );
            tabHits.add(new TabHit(tab[0], tab[1], tabX, tabY, tw, tabH));
            tabX += tw + 3.0f;
        }

        if (searchBox != null) {
            boolean focused = searchBox.isFocused();
            boolean hoverSearch = UiDraw.isInside(mouseX, mouseY, searchWellX, searchWellY, searchWellW, searchWellH);
            GlassRenderer.drawRoundedRect(
                gui, searchWellX, searchWellY, searchWellW, searchWellH, CornerRadii.uniform(5.0f),
                ColorMath.withAlphaF(0xFF0B1220, focused ? 0.58f : 0.44f),
                ColorMath.withAlphaF(focused ? accent : 0xFFFFFFFF, focused ? 0.85f : (hoverSearch ? 0.32f : 0.20f)),
                0.9f
            );
        }

        ServerData selectedServer = selectedServerSupplier.get();
        boolean isFav = selectedServer != null && module.isFavorite(selectedServer.ip);
        String currentFolder = selectedServer != null ? module.getFolder(selectedServer.ip) : "";

        boolean hoverFav = UiDraw.isInside(mouseX, mouseY, favX, favY, favW, favH);
        GlassRenderer.drawRoundedRect(
            gui, favX, favY, favW, favH, CornerRadii.uniform(5.0f),
            isFav ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.28f) : ColorMath.withAlphaF(glassBase, hoverFav ? 0.82f : 0.58f),
            isFav ? ColorMath.withAlphaF(UiDraw.COLOR_AMBER, 0.88f) : ColorMath.withAlphaF(0xFFFFFFFF, hoverFav ? 0.45f : 0.16f),
            0.85f
        );
        CpucFonts.drawUiBold(gui, "★", Math.round(favX + 6.0f),
            Math.round(favY + (favH - CpucFonts.lineHeight()) * 0.5f + 0.5f),
            isFav ? UiDraw.COLOR_AMBER : (selectedServer != null ? textPrimary : textMuted));

        boolean hoverFolder = UiDraw.isInside(mouseX, mouseY, folderBtnX, folderBtnY, folderBtnW, folderBtnH);
        String folderLabel = currentFolder.isEmpty()
            ? "Folder"
            : UiDraw.truncate(CpucFonts.Face.UI_BOLD, currentFolder, folderBtnW - 8.0f);
        GlassRenderer.drawRoundedRect(
            gui, folderBtnX, folderBtnY, folderBtnW, folderBtnH, CornerRadii.uniform(5.0f),
            !currentFolder.isEmpty() ? ColorMath.withAlphaF(accent, 0.24f) : ColorMath.withAlphaF(glassBase, hoverFolder ? 0.82f : 0.58f),
            ColorMath.withAlphaF(!currentFolder.isEmpty() || hoverFolder ? accent : 0xFFFFFFFF, !currentFolder.isEmpty() || hoverFolder ? 0.72f : 0.16f),
            0.85f
        );
        float flW = CpucFonts.width(CpucFonts.Face.UI_BOLD, folderLabel);
        CpucFonts.drawUiBold(gui, folderLabel, Math.round(folderBtnX + (folderBtnW - flW) * 0.5f),
            Math.round(folderBtnY + (folderBtnH - CpucFonts.lineHeight()) * 0.5f + 0.5f),
            selectedServer != null ? textPrimary : textMuted);

        boolean hoverPing = UiDraw.isInside(mouseX, mouseY, pingX, pingY, pingW, pingH);
        boolean pinging = isPingingSupplier.getAsBoolean();
        String pingLabel = pinging ? "Pinging" : "⚡ Ping";
        GlassRenderer.drawRoundedRect(
            gui, pingX, pingY, pingW, pingH, CornerRadii.uniform(5.0f),
            pinging ? ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.22f) : ColorMath.withAlphaF(accent, hoverPing ? 0.28f : 0.14f),
            ColorMath.withAlphaF(pinging ? UiDraw.COLOR_EMERALD : accent, hoverPing || pinging ? 0.85f : 0.50f),
            0.85f
        );
        float plW = CpucFonts.width(CpucFonts.Face.UI_BOLD, pingLabel);
        CpucFonts.drawUiBold(gui, pingLabel, Math.round(pingX + (pingW - plW) * 0.5f),
            Math.round(pingY + (pingH - CpucFonts.lineHeight()) * 0.5f + 0.5f), textPrimary);

        boolean hoverHist = UiDraw.isInside(mouseX, mouseY, histBtnX, histBtnY, histBtnW, histBtnH);
        GlassRenderer.drawRoundedRect(
            gui, histBtnX, histBtnY, histBtnW, histBtnH, CornerRadii.uniform(5.0f),
            historyOpen ? ColorMath.withAlphaF(accent, 0.28f) : ColorMath.withAlphaF(glassBase, hoverHist ? 0.82f : 0.58f),
            ColorMath.withAlphaF(historyOpen || hoverHist ? accent : 0xFFFFFFFF, historyOpen || hoverHist ? 0.80f : 0.16f),
            0.85f
        );
        float hlW = CpucFonts.width(CpucFonts.Face.UI_BOLD, "History");
        CpucFonts.drawUiBold(gui, "History", Math.round(histBtnX + (histBtnW - hlW) * 0.5f),
            Math.round(histBtnY + (histBtnH - CpucFonts.lineHeight()) * 0.5f + 0.5f), textPrimary);
    }

    private void renderDropdown(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        if (!historyOpen) {
            return;
        }
        ServerListEnhancerModule module = getEnabledModule();
        if (module == null || !module.showFilterBar.isEnabled() || !module.directConnectHistory.isEnabled()) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        Theme theme = cpuc != null && cpuc.themeManager() != null
            ? cpuc.themeManager().getRenderedTheme()
            : null;
        GlassStyle style = cpuc != null && cpuc.themeManager() != null
            ? cpuc.currentGlassStyle()
            : GlassStyle.PRISM_DEFAULT;
        int accent = theme != null ? theme.accentPrimary() : 0xFF38BDF8;
        int glassBase = theme != null ? theme.glassBaseColor() : 0xFF0A0F1E;
        int textPrimary = theme != null ? theme.textPrimary() : 0xFFF1F5F9;
        int textMuted = theme != null ? theme.textMuted() : 0xFF94A3B8;

        renderHistoryDropdown(gui, mouseX, mouseY, module, glassBase, accent, textPrimary, textMuted, style);
    }

    private void renderHistoryDropdown(
        GuiGraphicsExtractor gui, int mouseX, int mouseY,
        ServerListEnhancerModule module, int glassBase, int accent,
        int textPrimary, int textMuted, GlassStyle style
    ) {
        int width = Math.max(320, screenWidth.get());
        List<ServerListEnhancerModule.DirectConnectEntry> entries = module.getDirectConnectHistory();
        int shown = Math.min(8, entries.size());
        float rowH = 22.0f;
        dropW = 224.0f;
        dropH = Math.max(46.0f, 22.0f + shown * rowH + 6.0f);
        dropX = Math.max(8.0f, Math.min(width - dropW - 8.0f, histBtnX + histBtnW - dropW));
        dropY = barY + barH + 4.0f;

        CornerRadii r = CornerRadii.uniform(8.0f);
        GlassRenderer.drawGlassPanel(gui, dropX, dropY, dropW, dropH, r, style, 0.88f, 0.24f);
        GlassRenderer.drawRoundedRect(
            gui, dropX, dropY, dropW, dropH, r,
            ColorMath.withAlphaF(glassBase, 0.86f),
            ColorMath.withAlphaF(accent, 0.55f),
            1.0f
        );
        CpucFonts.drawKicker(gui, "DIRECT-CONNECT HISTORY // 1-CLICK JOIN",
            dropX + 8.0f, dropY + 6.0f, accent, 0.60f);

        historyHits.clear();
        if (entries.isEmpty()) {
            CpucFonts.drawUi(gui, "No recent servers joined yet.",
                Math.round(dropX + 8.0f), Math.round(dropY + 23.0f), textMuted);
            return;
        }

        float curY = dropY + 20.0f;
        for (int i = 0; i < shown; i++) {
            ServerListEnhancerModule.DirectConnectEntry entry = entries.get(i);
            float rx = dropX + 5.0f;
            float rw = dropW - 10.0f;
            float delW = 16.0f;
            float delX = rx + rw - delW - 2.0f;
            float delY = curY + 2.0f;
            float delH = rowH - 4.0f;

            boolean rowHover = UiDraw.isInside(mouseX, mouseY, rx, curY, rw, rowH);
            boolean delHover = UiDraw.isInside(mouseX, mouseY, delX, delY, delW, delH);
            if (rowHover) {
                GlassRenderer.drawRoundedRect(
                    gui, rx, curY, rw, rowH - 2.0f, CornerRadii.uniform(5.0f),
                    ColorMath.withAlphaF(accent, 0.20f),
                    ColorMath.withAlphaF(accent, 0.55f),
                    0.8f
                );
            }
            String ipLabel = UiDraw.truncate(CpucFonts.Face.MONO, entry.ip(), rw - delW - 14.0f);
            CpucFonts.drawMono(gui, ipLabel, Math.round(rx + 6.0f), Math.round(curY + 6.0f), textPrimary);
            GlassRenderer.drawProceduralIcon(gui, IconId.CLOSE, delX + 4.0f, delY + 4.0f, 8.0f,
                delHover ? UiDraw.COLOR_CRIMSON : textMuted);

            historyHits.add(new HistoryHit(entry, rx, curY, rw, rowH, delX, delY, delW, delH));
            curY += rowH;
        }
    }

    public final class InputWidget implements GuiEventListener, NarratableEntry {
        @Override
        public boolean isMouseOver(double mouseX, double mouseY) {
            ServerListEnhancerModule module = getEnabledModule();
            if (module == null || !module.showFilterBar.isEnabled()) {
                return false;
            }
            if (historyOpen && UiDraw.isInside(mouseX, mouseY, dropX, dropY, dropW, dropH)) {
                return true;
            }
            if (searchBox != null && searchBox.isMouseOver(mouseX, mouseY)) {
                return false;
            }
            return UiDraw.isInside(mouseX, mouseY, barX, barY, barW, barH);
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            if (event.button() != 0) {
                return false;
            }
            ServerListEnhancerModule module = getEnabledModule();
            if (module == null || !module.showFilterBar.isEnabled()) {
                return false;
            }
            double mx = event.x();
            double my = event.y();
            CpucClient cpuc = CpucClient.getInstance();

            if (historyOpen && UiDraw.isInside(mx, my, dropX, dropY, dropW, dropH)) {
                for (HistoryHit hit : historyHits) {
                    if (UiDraw.isInside(mx, my, hit.delX(), hit.delY(), hit.delW(), hit.delH())) {
                        if (cpuc != null) cpuc.playTactileClick(0.95f);
                        module.removeHistoryEntry(hit.entry().ip());
                        return true;
                    }
                    if (UiDraw.isInside(mx, my, hit.rowX(), hit.rowY(), hit.rowW(), hit.rowH())) {
                        if (cpuc != null) cpuc.playTactileClick(1.25f);
                        historyOpen = false;
                        joinAction.accept(new ServerData(hit.entry().name(), hit.entry().ip(), ServerData.Type.OTHER));
                        return true;
                    }
                }
                return true;
            }

            if (!UiDraw.isInside(mx, my, barX, barY, barW, barH)) {
                return false;
            }

            if (searchBox != null && searchBox.isMouseOver(mx, my)) {
                return false;
            }
            if (searchBox != null && UiDraw.isInside(mx, my, searchWellX, searchWellY, searchWellW, searchWellH)) {
                searchBox.setFocused(true);
                return false;
            }

            for (TabHit tab : tabHits) {
                if (UiDraw.isInside(mx, my, tab.x(), tab.y(), tab.w(), tab.h())) {
                    if (cpuc != null) cpuc.playTactileClick(1.20f);
                    module.setActiveFilter(tab.filterId());
                    applyFilterAction.run();
                    return true;
                }
            }

            if (UiDraw.isInside(mx, my, favX, favY, favW, favH)) {
                ServerData sel = selectedServerSupplier.get();
                if (sel != null) {
                    if (cpuc != null) cpuc.playTactileClick(1.28f);
                    module.toggleFavorite(sel.ip);
                    applyFilterAction.run();
                }
                return true;
            }

            if (UiDraw.isInside(mx, my, folderBtnX, folderBtnY, folderBtnW, folderBtnH)) {
                ServerData sel = selectedServerSupplier.get();
                if (sel != null) {
                    if (cpuc != null) cpuc.playTactileClick(1.22f);
                    module.cycleFolderForServer(sel.ip);
                    applyFilterAction.run();
                }
                return true;
            }

            if (UiDraw.isInside(mx, my, pingX, pingY, pingW, pingH)) {
                if (module.fastParallelPing.isEnabled()) {
                    if (cpuc != null) cpuc.playTactileClick(1.30f);
                    parallelPingAction.run();
                }
                return true;
            }

            if (UiDraw.isInside(mx, my, histBtnX, histBtnY, histBtnW, histBtnH)) {
                if (module.directConnectHistory.isEnabled()) {
                    if (cpuc != null) cpuc.playTactileClick(1.18f);
                    historyOpen = !historyOpen;
                }
                return true;
            }

            return false;
        }

        @Override
        public void setFocused(boolean focused) {
        }

        @Override
        public boolean isFocused() {
            return false;
        }

        @Override
        public NarrationPriority narrationPriority() {
            return NarrationPriority.NONE;
        }

        @Override
        public void updateNarration(NarrationElementOutput output) {
        }
    }
}
