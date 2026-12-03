package dev.cpuc.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes {@link GuiRenderState} and {@link GuiGraphicsExtractor.ScissorStack}
 * for submitting custom {@code GuiElementRenderState} primitives in Minecraft 26.2.
 */
@Mixin(GuiGraphicsExtractor.class)
public interface GuiGraphicsExtractorAccessor {
    @Accessor("guiRenderState")
    GuiRenderState getGuiRenderState();

    @Accessor("scissorStack")
    GuiGraphicsExtractor.ScissorStack getScissorStack();
}
