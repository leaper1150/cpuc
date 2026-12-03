package dev.cpuc.core.event;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Dispatched during HUD extraction so all enabled CPUC HUD widgets render cleanly into MC 26.2's GUI pass.
 */
public record HudExtractEvent(
    GuiGraphicsExtractor graphics,
    float partialTick,
    int screenWidth,
    int screenHeight
) {
}
