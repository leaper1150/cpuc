package dev.cpuc.core.event;

import net.minecraft.world.entity.Entity;

/**
 * Dispatched when the local player attacks a target entity (used by Combo, Reach, CPS, HitColor, and Particles).
 */
public record EntityAttackEvent(
    int targetEntityId,
    Entity target,
    double reachDistance,
    boolean critical,
    long timestampMs
) {
}
