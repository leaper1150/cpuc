package dev.cpuc.core.event;

/**
 * Dispatched once per Minecraft client tick (20 Hz).
 */
public record ClientTickEvent(long tickCount, boolean inWorld) {
}
