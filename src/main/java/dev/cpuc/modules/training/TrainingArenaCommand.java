package dev.cpuc.modules.training;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

/**
 * Singleplayer-only Crystal PvP Practice Arena command helper:
 * {@code /cpuc train [anchor|totem|doublehand|escalating|free|bot [strafe|stand|off]|autopop|restock|savekit|kit|reset]}.
 * <p>
 * Strictly blocked on multiplayer servers ({@code !mc.hasSingleplayerServer()}).
 */
public final class TrainingArenaCommand {
    public static final String MULTIPLAYER_BLOCKED_MSG = "Training Arena is singleplayer-only!";

    private static boolean registered = false;

    private TrainingArenaCommand() {
    }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        try {
            ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                registerCommands(dispatcher)
            );
        } catch (Throwable ignored) {
            // Safe inside headless JUnit tests without Fabric runtime
        }
    }

    private static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(
            ClientCommands.literal("cpuc")
                .then(ClientCommands.literal("train")
                    .executes(ctx -> {
                        sendInfo(ctx.getSource(),
                            "Usage: /cpuc train <anchor|totem|doublehand|escalating|free|bot [strafe|stand|off]|autopop|restock|savekit|kit|reset>");
                        return 1;
                    })
                    .then(ClientCommands.literal("anchor")
                        .executes(ctx -> executeQuickAnchor(ctx.getSource())))
                    .then(ClientCommands.literal("totem")
                        .executes(ctx -> executeQuickTotem(ctx.getSource(), QuickTotemModule.PracticeMode.OFFHAND_RETOTEM)))
                    .then(ClientCommands.literal("doublehand")
                        .executes(ctx -> executeQuickTotem(ctx.getSource(), QuickTotemModule.PracticeMode.DOUBLE_HAND)))
                    .then(ClientCommands.literal("escalating")
                        .executes(ctx -> executeQuickTotem(ctx.getSource(), QuickTotemModule.PracticeMode.ESCALATING)))
                    .then(ClientCommands.literal("free")
                        .executes(ctx -> executeFreePractice(ctx.getSource())))
                    .then(ClientCommands.literal("bot")
                        .executes(ctx -> executeBotCycle(ctx.getSource()))
                        .then(ClientCommands.literal("strafe")
                            .executes(ctx -> executeBotSet(ctx.getSource(), PracticeArenaManager.BotMode.STRAFE)))
                        .then(ClientCommands.literal("stand")
                            .executes(ctx -> executeBotSet(ctx.getSource(), PracticeArenaManager.BotMode.STAND)))
                        .then(ClientCommands.literal("off")
                            .executes(ctx -> executeBotSet(ctx.getSource(), PracticeArenaManager.BotMode.OFF))))
                    .then(ClientCommands.literal("autopop")
                        .executes(ctx -> executeAutoPop(ctx.getSource())))
                    .then(ClientCommands.literal("restock")
                        .executes(ctx -> executeRestock(ctx.getSource())))
                    .then(ClientCommands.literal("savekit")
                        .executes(ctx -> executeSaveKit(ctx.getSource())))
                    .then(ClientCommands.literal("kit")
                        .executes(ctx -> executeKit(ctx.getSource())))
                    .then(ClientCommands.literal("reset")
                        .executes(ctx -> executeReset(ctx.getSource())))
                )
        );
    }

    private static boolean requireSingleplayer(FabricClientCommandSource source) {
        Minecraft mc = source.getClient();
        if (mc == null || !mc.hasSingleplayerServer()) {
            source.sendError(Component.literal(MULTIPLAYER_BLOCKED_MSG).withStyle(ChatFormatting.RED));
            return false;
        }
        LocalPlayer player = source.getPlayer();
        if (player == null) {
            source.sendError(Component.literal("No active local player.").withStyle(ChatFormatting.RED));
            return false;
        }
        return true;
    }

    private static int executeQuickAnchor(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        PracticeArenaManager.getInstance().applyArenaMode(PracticeArenaManager.ArenaMode.QUICK_ANCHOR, source.getClient());
        sendInfo(source, "Mode: Quick Anchoring (free-flow Anchor speed tracker + strafing target bot).");
        return 1;
    }

    private static int executeQuickTotem(FabricClientCommandSource source, QuickTotemModule.PracticeMode mode) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        QuickTotemModule qt = QuickTotemModule.getActive();
        if (qt != null) {
            qt.setPracticeMode(mode);
        }
        PracticeArenaManager.getInstance().applyArenaMode(PracticeArenaManager.ArenaMode.QUICK_TOTEM, source.getClient());
        sendInfo(source, "Mode: Quick Toteming (" + mode.displayName() + " + Real Auto-Pop ON).");
        return 1;
    }

    private static int executeFreePractice(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        PracticeArenaManager.getInstance().applyArenaMode(PracticeArenaManager.ArenaMode.FREE_PRACTICE, source.getClient());
        sendInfo(source, "Mode: Free Practice (Auto-Pop OFF, both trackers passive).");
        return 1;
    }

    private static int executeBotCycle(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        PracticeArenaManager.BotMode next = PracticeArenaManager.getInstance().cycleBotMode(source.getClient());
        sendInfo(source, "Target Bot: " + next.displayName() + ".");
        return 1;
    }

    private static int executeBotSet(FabricClientCommandSource source, PracticeArenaManager.BotMode mode) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        PracticeArenaManager.getInstance().setBotMode(mode, source.getClient());
        sendInfo(source, "Target Bot: " + mode.displayName() + ".");
        return 1;
    }

    private static int executeAutoPop(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        boolean enabled = PracticeArenaManager.getInstance().toggleAutoPopPressure();
        sendInfo(source, enabled
            ? "Real Auto-Pop: ON (hold offhand Totem in Survival to trigger live pops)."
            : "Real Auto-Pop: OFF.");
        return 1;
    }

    private static int executeRestock(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        boolean enabled = PracticeArenaManager.getInstance().toggleAutoRestock(source.getClient());
        sendInfo(source, enabled
            ? "Auto-Restock: ON (keeps your inventory stocked while alive, refills your hotbar when you die)."
            : "Auto-Restock: OFF.");
        return 1;
    }

    private static int executeSaveKit(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        if (PracticeArenaManager.getInstance().saveCurrentHotbarLayout(source.getClient())) {
            sendInfo(source, "Saved your current 9-slot hotbar layout! Future arena resets will use your layout.");
            return 1;
        }
        return 0;
    }

    private static int executeKit(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        if (PracticeArenaManager.getInstance().giveKitNow(source.getClient())) {
            sendInfo(source, "Restored your CPvP practice kit.");
            return 1;
        }
        return 0;
    }

    private static int executeReset(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        if (PracticeArenaManager.getInstance().resetPracticeArena(source.getClient())) {
            sendInfo(source, "Reset walled 33x33 Obsidian Practice Arena, cleared clutter, restored kit & respawned Target Bot.");
            return 1;
        }
        source.sendError(Component.literal(
            "Arena reset only works inside your CPUC Practice World (launch ⚡ CPvP Practice from Singleplayer)."
        ).withStyle(ChatFormatting.YELLOW));
        return 0;
    }

    private static void sendInfo(FabricClientCommandSource source, String text) {
        source.sendFeedback(
            Component.literal("CPUC Train ")
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                .append(Component.literal("» ").withStyle(ChatFormatting.DARK_GRAY))
                .append(Component.literal(text).withStyle(ChatFormatting.GRAY))
        );
    }
}
