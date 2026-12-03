package dev.cpuc.mixin.visuals.ext;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Zero-reflection accessor for {@link ItemStackRenderState} layers used by {@link ThrownItemOpacityMixin}.
 */
@Mixin(ItemStackRenderState.class)
public interface ItemStackRenderStateAccessor {

    @Accessor("displayContext")
    ItemDisplayContext cpuc$getDisplayContext();

    @Accessor("activeLayerCount")
    int cpuc$getActiveLayerCount();

    @Accessor("layers")
    ItemStackRenderState.LayerRenderState[] cpuc$getLayers();
}
