package dev.cpuc.modules.qol;

import dev.cpuc.core.event.ChatReceiveEvent;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.event.KeyInputEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.ModuleManager;

/**
 * Registers all 7 Milestone 2 Camera, Compact Chat, Audio, Waypoints &amp; Shulker/SlotLock modules
 * and wires their {@link EventBus} and {@link KeybindManager} hooks.
 */
public final class M2QolModules {
    private M2QolModules() {
    }

    public static void registerAll(ModuleManager manager, EventBus bus, KeybindManager keys) {
        // 1. Camera: SnapLook (V) & Subtle Motion Blur
        MotionBlurSnapLookModule motionBlurSnapLook = manager.register(new MotionBlurSnapLookModule());

        // 2. Chat & QoL: Compact Chat, AutoText/AutoGG, Name Protect, Crystal Sound Mixer
        manager.register(new CompactChatModule());
        AutoTextAutoGgModule autoTextAutoGg = manager.register(new AutoTextAutoGgModule());
        manager.register(new NameProtectModule());
        manager.register(new CrystalSoundMixerModule());

        // 3. HUD: 3D Waypoints & Auto Death Marker
        WaypointsModule waypoints = manager.register(new WaypointsModule());

        // 4. Inventory QoL: Shulker Preview & Hotbar Slot Locking
        ShulkerPreviewSlotLockModule shulkerSlotLock = manager.register(new ShulkerPreviewSlotLockModule());

        // EventBus subscriptions
        bus.subscribe(ClientTickEvent.class, motionBlurSnapLook::onClientTick);
        bus.subscribe(HudExtractEvent.class, motionBlurSnapLook::onHudExtract);

        bus.subscribe(KeyInputEvent.class, autoTextAutoGg::onKeyInput);
        bus.subscribe(ChatReceiveEvent.class, autoTextAutoGg::onChatReceive);
        bus.subscribe(ClientTickEvent.class, autoTextAutoGg::onClientTick);

        bus.subscribe(ClientTickEvent.class, waypoints::onClientTick);
        bus.subscribe(HudExtractEvent.class, waypoints::onHudExtract);

        bus.subscribe(HudExtractEvent.class, shulkerSlotLock::onHudExtract);

        // Global KeybindManager bindings
        keys.onGlobalStateChange(KeybindManager.BIND_SNAPLOOK, motionBlurSnapLook::setSnapLookInputActive);
        keys.onGlobalTrigger(KeybindManager.BIND_WAYPOINTS_TOGGLE, waypoints::toggle);
        keys.onGlobalTrigger(KeybindManager.BIND_SLOT_LOCK, shulkerSlotLock::toggleSelectedHotbarSlot);
    }
}
