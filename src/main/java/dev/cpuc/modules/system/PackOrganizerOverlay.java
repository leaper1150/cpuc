package dev.cpuc.modules.system;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.packs.PackSelectionModel;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * Prismatic Precision frosted-glass organizer strip rendered on {@code PackSelectionScreen}.
 * Provides quick clear-search, subfolder filter pills, and 1-click Move-to-Top / Move-to-Bottom
 * buttons for the currently selected resource pack.
 */
public final class PackOrganizerOverlay {
    public record FolderPill(String folderId, String label, float x, float y, float w, float h) {
    }

    private final Supplier<Integer> screenWidth;
    private final Supplier<EditBox> searchBoxSupplier;
    private final Supplier<PackSelectionModel.Entry> selectedPackSupplier;
    private final Runnable refreshFilterAction;

    private float barX, barY, barW, barH;
    private float clearX, clearY, clearW, clearH;
    private float topBtnX, topBtnY, topBtnW, topBtnH;
    private float botBtnX, botBtnY, botBtnW, botBtnH;
    private final List<FolderPill> folderPills = new ArrayList<>();

    public PackOrganizerOverlay(
        Supplier<Integer> screenWidth,
        Supplier<EditBox> searchBoxSupplier,
        Supplier<PackSelectionModel.Entry> selectedPackSupplier,
        Runnable refreshFilterAction
    ) {
        this.screenWidth = screenWidth;
        this.searchBoxSupplier = searchBoxSupplier;
        this.selectedPackSupplier = selectedPackSupplier;
        this.refreshFilterAction = refreshFilterAction;
    }

    public Renderable createRenderable() {
        return this::render;
    }

    public InputWidget createInputWidget() {
        return new InputWidget();
    }

    private PackOrganizerModule getEnabledModule() {
        PackOrganizerModule module = PackOrganizerModule.getInstance();
        if (module == null) {
            return null;
        }
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        return module.isEffectivelyEnabled(safe) ? module : null;
    }

    private void computeLayout() {
        int width = Math.max(320, screenWidth.get());
        barW = Math.min(430.0f, Math.max(280.0f, width - 24.0f));
        barH = 20.0f;
        barX = (width - barW) * 0.5f;
        barY = 48.0f;

        float right = barX + barW - 4.0f;

        botBtnW = 58.0f;
        botBtnH = 15.0f;
        botBtnX = right - botBtnW;
        botBtnY = barY + 2.5f;
        right = botBtnX - 4.0f;

        topBtnW = 54.0f;
        topBtnH = 15.0f;
        topBtnX = right - topBtnW;
        topBtnY = barY + 2.5f;
        right = topBtnX - 5.0f;

        clearW = 42.0f;
        clearH = 15.0f;
        clearX = right - clearW;
        clearY = barY + 2.5f;
    }

    private void render(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        PackOrganizerModule module = getEnabledModule();
        if (module == null || !module.showOrganizerBar.isEnabled()) {
            return;
        }
        computeLayout();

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

        CornerRadii r = CornerRadii.uniform(6.0f);
        GlassRenderer.drawGlassPanel(gui, barX, barY, barW, barH, r, style, 0.70f, 0.14f);
        GlassRenderer.drawRoundedRect(
            gui, barX, barY, barW, barH, r,
            ColorMath.withAlphaF(glassBase, 0.66f),
            ColorMath.withAlphaF(0xFFFFFFFF, 0.17f),
            0.9f
        );

        // Subfolder filter pills on the left
        folderPills.clear();
        float cursorX = barX + 5.0f;
        float pillY = barY + 2.5f;
        float pillH = 15.0f;
        float maxPillRight = clearX - 6.0f;

        List<String> subfolders = module.getDetectedSubfolders();
        if (subfolders.isEmpty()) {
            String caption = "ORGANIZER // READY";
            CpucFonts.drawKicker(gui, caption, cursorX + 2.0f, barY + 6.5f, accent, 0.62f);
        } else {
            List<String[]> items = new ArrayList<>();
            items.add(new String[]{PackOrganizerModule.SUBFOLDER_ALL, "All"});
            for (String sub : subfolders) {
                items.add(new String[]{sub, "/" + sub});
            }
            for (String[] item : items) {
                float pw = CpucFonts.width(CpucFonts.Face.MONO, item[1]) + 10.0f;
                if (cursorX + pw > maxPillRight) {
                    break;
                }
                boolean selected = item[0].equals(module.getActiveSubfolderFilter());
                boolean hovered = UiDraw.isInside(mouseX, mouseY, cursorX, pillY, pw, pillH);
                GlassRenderer.drawRoundedRect(
                    gui, cursorX, pillY, pw, pillH, CornerRadii.pill(pillH),
                    selected ? ColorMath.withAlphaF(accent, 0.30f) : (hovered ? ColorMath.withAlphaF(0xFFFFFFFF, 0.10f) : 0),
                    selected ? ColorMath.withAlphaF(accent, 0.85f) : ColorMath.withAlphaF(0xFFFFFFFF, hovered ? 0.28f : 0.12f),
                    0.8f
                );
                CpucFonts.drawMono(
                    gui, item[1],
                    Math.round(cursorX + 5.0f),
                    Math.round(pillY + (pillH - CpucFonts.lineHeight()) * 0.5f + 0.5f),
                    selected ? textPrimary : textMuted
                );
                folderPills.add(new FolderPill(item[0], item[1], cursorX, pillY, pw, pillH));
                cursorX += pw + 3.0f;
            }
        }

        // Clear search button
        EditBox searchBox = searchBoxSupplier.get();
        boolean hasFilter = (searchBox != null && !searchBox.getValue().isEmpty())
            || !module.getActiveSubfolderFilter().isEmpty();
        boolean hoverClear = UiDraw.isInside(mouseX, mouseY, clearX, clearY, clearW, clearH);
        GlassRenderer.drawRoundedRect(
            gui, clearX, clearY, clearW, clearH, CornerRadii.uniform(4.5f),
            hasFilter ? ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, hoverClear ? 0.34f : 0.18f) : ColorMath.withAlphaF(glassBase, 0.50f),
            hasFilter ? ColorMath.withAlphaF(UiDraw.COLOR_CRIMSON, 0.65f) : ColorMath.withAlphaF(0xFFFFFFFF, 0.14f),
            0.8f
        );
        float cw = CpucFonts.width(CpucFonts.Face.UI_BOLD, "Clear");
        CpucFonts.drawUiBold(gui, "Clear", Math.round(clearX + (clearW - cw) * 0.5f), Math.round(clearY + 3.0f),
            hasFilter ? textPrimary : textMuted);

        // Quick Move-to-Top & Move-to-Bottom buttons
        if (module.showQuickOrderButtons.isEnabled()) {
            PackSelectionModel.Entry selected = selectedPackSupplier.get();
            boolean canTop = selected != null && selected.isSelected() && selected.canMoveUp();
            boolean canBot = selected != null && selected.isSelected() && selected.canMoveDown();

            boolean hoverTop = canTop && UiDraw.isInside(mouseX, mouseY, topBtnX, topBtnY, topBtnW, topBtnH);
            GlassRenderer.drawRoundedRect(
                gui, topBtnX, topBtnY, topBtnW, topBtnH, CornerRadii.uniform(4.5f),
                canTop ? ColorMath.withAlphaF(accent, hoverTop ? 0.34f : 0.16f) : ColorMath.withAlphaF(glassBase, 0.45f),
                ColorMath.withAlphaF(canTop ? accent : 0xFFFFFFFF, canTop ? (hoverTop ? 0.90f : 0.55f) : 0.12f),
                0.85f
            );
            String topLbl = "↑↑ Top";
            float tw = CpucFonts.width(CpucFonts.Face.UI_BOLD, topLbl);
            CpucFonts.drawUiBold(gui, topLbl, Math.round(topBtnX + (topBtnW - tw) * 0.5f), Math.round(topBtnY + 3.0f),
                canTop ? textPrimary : textMuted);

            boolean hoverBot = canBot && UiDraw.isInside(mouseX, mouseY, botBtnX, botBtnY, botBtnW, botBtnH);
            GlassRenderer.drawRoundedRect(
                gui, botBtnX, botBtnY, botBtnW, botBtnH, CornerRadii.uniform(4.5f),
                canBot ? ColorMath.withAlphaF(accent, hoverBot ? 0.34f : 0.16f) : ColorMath.withAlphaF(glassBase, 0.45f),
                ColorMath.withAlphaF(canBot ? accent : 0xFFFFFFFF, canBot ? (hoverBot ? 0.90f : 0.55f) : 0.12f),
                0.85f
            );
            String botLbl = "↓↓ Bot";
            float bw = CpucFonts.width(CpucFonts.Face.UI_BOLD, botLbl);
            CpucFonts.drawUiBold(gui, botLbl, Math.round(botBtnX + (botBtnW - bw) * 0.5f), Math.round(botBtnY + 3.0f),
                canBot ? textPrimary : textMuted);
        }
    }

    public final class InputWidget implements GuiEventListener, NarratableEntry {
        @Override
        public boolean isMouseOver(double mouseX, double mouseY) {
            PackOrganizerModule module = getEnabledModule();
            if (module == null || !module.showOrganizerBar.isEnabled()) {
                return false;
            }
            return UiDraw.isInside(mouseX, mouseY, barX, barY, barW, barH);
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            if (event.button() != 0) {
                return false;
            }
            PackOrganizerModule module = getEnabledModule();
            if (module == null || !module.showOrganizerBar.isEnabled()) {
                return false;
            }
            double mx = event.x();
            double my = event.y();
            if (!UiDraw.isInside(mx, my, barX, barY, barW, barH)) {
                return false;
            }
            CpucClient cpuc = CpucClient.getInstance();

            for (FolderPill pill : folderPills) {
                if (UiDraw.isInside(mx, my, pill.x(), pill.y(), pill.w(), pill.h())) {
                    if (cpuc != null) cpuc.playTactileClick(1.20f);
                    module.setActiveSubfolderFilter(pill.folderId());
                    refreshFilterAction.run();
                    return true;
                }
            }

            if (UiDraw.isInside(mx, my, clearX, clearY, clearW, clearH)) {
                if (cpuc != null) cpuc.playTactileClick(1.05f);
                module.setActiveSubfolderFilter(PackOrganizerModule.SUBFOLDER_ALL);
                EditBox box = searchBoxSupplier.get();
                if (box != null) {
                    box.setValue("");
                }
                refreshFilterAction.run();
                return true;
            }

            if (module.showQuickOrderButtons.isEnabled()) {
                if (UiDraw.isInside(mx, my, topBtnX, topBtnY, topBtnW, topBtnH)) {
                    if (PackOrganizerModule.movePackToTop(selectedPackSupplier.get())) {
                        if (cpuc != null) cpuc.playTactileClick(1.30f);
                    }
                    return true;
                }
                if (UiDraw.isInside(mx, my, botBtnX, botBtnY, botBtnW, botBtnH)) {
                    if (PackOrganizerModule.movePackToBottom(selectedPackSupplier.get())) {
                        if (cpuc != null) cpuc.playTactileClick(1.12f);
                    }
                    return true;
                }
            }
            return true;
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
