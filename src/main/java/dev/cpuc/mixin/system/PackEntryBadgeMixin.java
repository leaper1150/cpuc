package dev.cpuc.mixin.system;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.modules.system.PackOrganizerModule;
import dev.cpuc.ui.component.UiDraw;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.packs.PackSelectionModel;
import net.minecraft.client.gui.screens.packs.TransferableSelectionList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Renders sleek frosted-glass subfolder tag badges onto resource pack entries
 * that originate from nested subdirectories of {@code resourcepacks/}.
 */
@Mixin(TransferableSelectionList.PackEntry.class)
public abstract class PackEntryBadgeMixin {
    @Shadow
    @Final
    private PackSelectionModel.Entry pack;

    @Inject(method = "extractContent(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIZF)V", at = @At("TAIL"))
    private void cpuc$renderSubfolderBadge(
        GuiGraphicsExtractor gui, int mouseX, int mouseY, boolean hovered, float partialTick, CallbackInfo ci
    ) {
        PackOrganizerModule module = PackOrganizerModule.getInstance();
        if (module == null || !module.showSubfolderBadges.isEnabled()) {
            return;
        }
        CpucClient client = CpucClient.getInstance();
        boolean safe = client != null && client.moduleManager().isCompetitiveSafeMode();
        if (!module.isEffectivelyEnabled(safe) || this.pack == null) {
            return;
        }

        String titleStr = this.pack.getTitle() != null ? this.pack.getTitle().getString() : "";
        String tag = module.resolveSubfolderTag(this.pack.getId(), titleStr);
        if (tag.isEmpty()) {
            return;
        }

        TransferableSelectionList.Entry self = (TransferableSelectionList.Entry) (Object) this;
        Theme theme = client != null && client.themeManager() != null
            ? client.themeManager().getRenderedTheme()
            : null;
        int accent = theme != null ? theme.accentPrimary() : 0xFF38BDF8;
        String label = UiDraw.truncate(CpucFonts.Face.MONO, "/" + tag, 64.0f);
        float pillW = CpucFonts.width(CpucFonts.Face.MONO, label) + 14.0f;
        float px = self.getContentRight() - pillW - 2.0f;
        float py = self.getContentY() + 1.0f;

        UiDraw.drawPillBadge(
            gui, px, py, label, CpucFonts.Face.MONO,
            ColorMath.withAlphaF(accent, 0.22f),
            ColorMath.withAlphaF(accent, 0.72f),
            accent,
            12.0f
        );
    }
}
