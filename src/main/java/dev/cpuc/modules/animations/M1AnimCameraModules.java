package dev.cpuc.modules.animations;

import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EntityAttackEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.modules.camera.FreelookModule;
import dev.cpuc.modules.camera.SmoothZoomModule;
import dev.cpuc.modules.camera.ToggleSprintModule;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;

/**
 * Registers all 7 Milestone 1 Movement, Camera, Animation & Input modules,
 * wires their EventBus & KeybindManager listeners, and installs Fabric HUD
 * replacement hooks for the vanilla hotbar and crosshair.
 */
public final class M1AnimCameraModules {
    private static boolean hudReplacementsRegistered = false;

    private M1AnimCameraModules() {
    }

    public static void registerAll(ModuleManager manager, EventBus bus, KeybindManager keys) {
        // Animation & HUD replacement modules
        GlassHotbarModule glassHotbar = manager.register(new GlassHotbarModule());
        CustomCrosshairModule customCrosshair = manager.register(new CustomCrosshairModule());
        manager.register(new ViewmodelModule());
        manager.register(new SmoothChatTooltipModule());

        // Movement & Camera modules
        ToggleSprintModule toggleSprint = manager.register(new ToggleSprintModule());
        SmoothZoomModule smoothZoom = manager.register(new SmoothZoomModule());
        FreelookModule freelook = manager.register(new FreelookModule());

        // EventBus hooks
        bus.subscribe(EntityAttackEvent.class, customCrosshair::onEntityAttack);
        bus.subscribe(ClientTickEvent.class, toggleSprint::onClientTick);
        bus.subscribe(ClientTickEvent.class, freelook::onClientTick);

        // Global KeybindManager bindings (Zoom = C, Freelook = LALT)
        keys.onGlobalStateChange(KeybindManager.BIND_ZOOM, smoothZoom::setZoomInputActive);
        keys.onGlobalStateChange(KeybindManager.BIND_FREELOOK, freelook::setFreelookInputActive);

        // Fabric HUD replacements with automatic vanilla fallback when disabled
        if (!hudReplacementsRegistered) {
            hudReplacementsRegistered = true;

            HudElementRegistry.replaceElement(VanillaHudElements.HOTBAR, original -> (graphics, deltaTracker) -> {
                if (glassHotbar.shouldReplaceVanilla()) {
                    glassHotbar.renderHotbar(graphics, deltaTracker);
                } else {
                    original.extractRenderState(graphics, deltaTracker);
                }
            });

            HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, original -> (graphics, deltaTracker) -> {
                if (customCrosshair.shouldReplaceVanilla()) {
                    customCrosshair.renderCrosshair(graphics, deltaTracker);
                } else {
                    original.extractRenderState(graphics, deltaTracker);
                }
            });
        }
    }
}
