package dev.cpuc.modules.system;

import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.modules.system.account.AccountSwitcherScreen;
import dev.cpuc.modules.system.account.AccountSwitcherService;
import dev.cpuc.ui.screen.CpucTitleScreen;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;

/**
 * Registers all Milestone 3 System Utilities, initializes the encrypted {@link AccountSwitcherService},
 * and binds the bottom-left {@code ACCOUNT} pill on {@link CpucTitleScreen} to open
 * {@link AccountSwitcherScreen}.
 */
public final class M3SystemModules {
    private M3SystemModules() {
    }

    public static void registerAll(ModuleManager manager, EventBus bus, Path configDir) {
        // 1. In-Game Account Switcher (AES-256-GCM vault + MinecraftAuth 5.0.2 Device-Code login)
        AccountSwitcherService accountService = AccountSwitcherService.initialize(configDir);
        CpucTitleScreen.setAccountSwitcherAction(() -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gui != null) {
                mc.gui.setScreen(new AccountSwitcherScreen(mc.gui.screen(), accountService));
            }
        });

        // 2. Server List Enhancer
        ServerListEnhancerModule serverEnhancer = manager.register(new ServerListEnhancerModule());
        serverEnhancer.initializeStorage(configDir);

        // 3. Resource Pack Organizer
        manager.register(new PackOrganizerModule());

        // 4. Screenshot & Replay Manager
        ScreenshotReplayModule screenshotReplay = manager.register(new ScreenshotReplayModule());
        bus.subscribe(HudExtractEvent.class, screenshotReplay::onHudExtract);

        // 5. Performance & Culling Suite
        manager.register(new PerformanceCullingModule());
    }
}
