package dev.cpuc.core.event;

import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;

/**
 * Dispatched when any tracked player or living entity pops a Totem of Undying (entity status 35).
 */
public record TotemPopEvent(
    int entityId,
    UUID entityUuid,
    String entityName,
    boolean isLocalPlayer,
    LivingEntity entity,
    long timestampMs
) {
}
