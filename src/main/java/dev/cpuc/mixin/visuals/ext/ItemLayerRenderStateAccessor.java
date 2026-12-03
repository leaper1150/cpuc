package dev.cpuc.mixin.visuals.ext;

import it.unimi.dsi.fastutil.ints.IntList;
import java.util.List;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Zero-reflection accessor for {@link ItemStackRenderState.LayerRenderState} used by {@link ThrownItemOpacityMixin}.
 */
@Mixin(ItemStackRenderState.LayerRenderState.class)
public interface ItemLayerRenderStateAccessor {

    @Accessor("quads")
    List<BakedQuad> cpuc$getQuads();

    @Accessor("tintLayers")
    IntList cpuc$getTintLayers();

    @Accessor("itemTransform")
    ItemTransform cpuc$getItemTransform();

    @Accessor("localTransform")
    Matrix4f cpuc$getLocalTransform();

    @Accessor("specialRenderer")
    SpecialModelRenderer<Object> cpuc$getSpecialRenderer();
}
