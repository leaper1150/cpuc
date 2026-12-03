package dev.cpuc.mixin.system;

import net.minecraft.client.gui.screens.packs.PackSelectionModel;
import net.minecraft.client.gui.screens.packs.TransferableSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the backing {@link PackSelectionModel.Entry} on {@link TransferableSelectionList.PackEntry}
 * for quick Move-to-Top / Move-to-Bottom ordering.
 */
@Mixin(TransferableSelectionList.PackEntry.class)
public interface PackEntryAccessor {
    @Accessor("pack")
    PackSelectionModel.Entry cpuc$getPack();
}
