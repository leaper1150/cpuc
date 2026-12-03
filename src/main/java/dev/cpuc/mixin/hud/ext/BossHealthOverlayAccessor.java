package dev.cpuc.mixin.hud.ext;

import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;
import java.util.UUID;

/**
 * Minimal accessor exposing active {@link LerpingBossEvent} instances from vanilla's
 * {@link BossHealthOverlay} so {@code ScoreboardBossbarModule} can restyle them in frosted glass.
 */
@Mixin(BossHealthOverlay.class)
public interface BossHealthOverlayAccessor {
    @Accessor("events")
    Map<UUID, LerpingBossEvent> cpuc$getEvents();
}
