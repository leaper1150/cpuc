package dev.cpuc.modules.training;

import com.mojang.brigadier.CommandDispatcher;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * Singleplayer-only Crystal PvP Training Arena command helper:
 * {@code /cpuc train [restock|dummy|autopop|reset|obsidian|flat|kit|clear]}.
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
            // Safe when instantiated inside headless JUnit tests without Fabric runtime
        }
    }

    private static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(
            ClientCommands.literal("cpuc")
                .then(ClientCommands.literal("train")
                    .executes(ctx -> {
                        sendInfo(ctx.getSource(),
                            "Usage: /cpuc train <restock|dummy|autopop|reset|obsidian|flat|kit|clear> (Singleplayer only)");
                        return 1;
                    })
                    .then(ClientCommands.literal("restock")
                        .executes(ctx -> executeRestock(ctx.getSource())))
                    .then(ClientCommands.literal("autopop")
                        .executes(ctx -> executeAutoPop(ctx.getSource())))
                    .then(ClientCommands.literal("reset")
                        .executes(ctx -> executeReset(ctx.getSource())))
                    .then(ClientCommands.literal("obsidian")
                        .executes(ctx -> executePlatform(ctx.getSource(), "minecraft:obsidian", "15x15 Obsidian")))
                    .then(ClientCommands.literal("flat")
                        .executes(ctx -> executePlatform(ctx.getSource(), "minecraft:smooth_stone", "15x15 Flat Stone")))
                    .then(ClientCommands.literal("kit")
                        .executes(ctx -> executeKit(ctx.getSource())))
                    .then(ClientCommands.literal("dummy")
                        .executes(ctx -> executeDummy(ctx.getSource()))
                        .then(ClientCommands.literal("spawn")
                            .executes(ctx -> executeSpawnDummyAhead(ctx.getSource()))))
                    .then(ClientCommands.literal("clear")
                        .executes(ctx -> executeClear(ctx.getSource())))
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
        if (player == null || player.connection == null) {
            source.sendError(Component.literal("No active local player.").withStyle(ChatFormatting.RED));
            return false;
        }
        return true;
    }

    private static int executePlatform(FabricClientCommandSource source, String blockId, String label) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        LocalPlayer player = source.getPlayer();
        BlockPos feet = player.blockPosition();
        int minX = feet.getX() - 7;
        int maxX = feet.getX() + 7;
        int minZ = feet.getZ() - 7;
        int maxZ = feet.getZ() + 7;
        int floorY = feet.getY() - 1;
        int clearTopY = feet.getY() + 6;

        dispatchCommand(player, String.format(Locale.ROOT,
            "fill %d %d %d %d %d %d %s", minX, floorY, minZ, maxX, floorY, maxZ, blockId));
        dispatchCommand(player, String.format(Locale.ROOT,
            "fill %d %d %d %d %d %d minecraft:air", minX, feet.getY(), minZ, maxX, clearTopY, maxZ));

        sendInfo(source, "Built " + label + " practice platform beneath you.");
        return 1;
    }

    private static int executeKit(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        LocalPlayer player = source.getPlayer();

        // Full Netherite armor
        dispatchCommand(player, "item replace entity @s armor.head with minecraft:netherite_helmet");
        dispatchCommand(player, "item replace entity @s armor.chest with minecraft:netherite_chestplate");
        dispatchCommand(player, "item replace entity @s armor.legs with minecraft:netherite_leggings");
        dispatchCommand(player, "item replace entity @s armor.feet with minecraft:netherite_boots");

        // Crystal + Anchor CPvP hotbar layout
        dispatchCommand(player, "item replace entity @s hotbar.0 with minecraft:netherite_sword");
        dispatchCommand(player, "item replace entity @s hotbar.1 with minecraft:ender_pearl 16");
        dispatchCommand(player, "item replace entity @s hotbar.2 with minecraft:golden_apple 64");
        dispatchCommand(player, "item replace entity @s hotbar.3 with minecraft:respawn_anchor 64");
        dispatchCommand(player, "item replace entity @s hotbar.4 with minecraft:glowstone 64");
        dispatchCommand(player, "item replace entity @s hotbar.5 with minecraft:obsidian 64");
        dispatchCommand(player, "item replace entity @s hotbar.6 with minecraft:end_crystal 64");
        dispatchCommand(player, "item replace entity @s hotbar.7 with minecraft:netherite_pickaxe");
        dispatchCommand(player, "item replace entity @s hotbar.8 with minecraft:totem_of_undying 1");
        dispatchCommand(player, "item replace entity @s weapon.offhand with minecraft:totem_of_undying 1");

        // Extra reserve totems in top inventory row
        dispatchCommand(player, "item replace entity @s inventory.0 with minecraft:totem_of_undying 1");
        dispatchCommand(player, "item replace entity @s inventory.1 with minecraft:totem_of_undying 1");
        dispatchCommand(player, "item replace entity @s inventory.2 with minecraft:totem_of_undying 1");

        sendInfo(source, "Equipped Netherite Crystal & Anchor training kit.");
        return 1;
    }

    private static int executeRestock(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        Minecraft mc = source.getClient();
        PracticeArenaManager mgr = PracticeArenaManager.getInstance();
        boolean enabled = mgr.toggleAutoRestock(mc);
        if (enabled) {
            sendInfo(source, "Auto-Restock Kit: ON (Netherite armor, crystals, obsidian, anchors, gapples, pearls & spare totems).");
        } else {
            sendInfo(source, "Auto-Restock Kit: OFF.");
        }
        return 1;
    }

    private static int executeAutoPop(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        Minecraft mc = source.getClient();
        PracticeArenaManager mgr = PracticeArenaManager.getInstance();
        boolean enabled = mgr.toggleAutoPopPressure();
        if (enabled) {
            String note = mgr.isCurrentlyInPracticeWorld(mc)
                ? "Auto-Pop Reflex Pressure: ON (random 4–7s pops in Survival while holding an offhand Totem)."
                : "Auto-Pop Reflex Pressure: ON (active inside your CPUC Practice Arena world).";
            sendInfo(source, note);
        } else {
            sendInfo(source, "Auto-Pop Reflex Pressure: OFF.");
        }
        return 1;
    }

    private static int executeReset(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        Minecraft mc = source.getClient();
        PracticeArenaManager mgr = PracticeArenaManager.getInstance();
        if (mgr.resetPracticeArena(mc)) {
            sendInfo(source, "Reset 25x25 Obsidian Practice Arena, cleared clutter, restocked kit & respawned Auto-Totem Dummy.");
            return 1;
        }
        source.sendError(Component.literal(
            "Full arena reset is restricted to CPUC Practice Worlds (launch ⚡ CPvP Practice from Singleplayer)."
        ).withStyle(ChatFormatting.YELLOW));
        return 0;
    }

    private static int executeDummy(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        Minecraft mc = source.getClient();
        PracticeArenaManager mgr = PracticeArenaManager.getInstance();
        if (mgr.isCurrentlyInPracticeWorld(mc)) {
            boolean enabled = mgr.toggleAutoDummy(mc);
            if (enabled) {
                sendInfo(source, "Auto-Re-Toteming Practice Dummy: ON (respawns & refills offhand Totem automatically).");
            } else {
                sendInfo(source, "Auto-Re-Toteming Practice Dummy: OFF (cleared arena dummy).");
            }
            return 1;
        }
        return executeSpawnDummyAhead(source);
    }

    private static int executeSpawnDummyAhead(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        LocalPlayer player = source.getPlayer();
        Vec3 look = player.getLookAngle();
        double hx = look.x;
        double hz = look.z;
        double len = Math.hypot(hx, hz);
        if (len < 0.001) {
            hx = 0.0;
            hz = 1.0;
        } else {
            hx /= len;
            hz /= len;
        }

        double spawnX = player.getX() + hx * 3.5;
        double spawnY = player.getY();
        double spawnZ = player.getZ() + hz * 3.5;

        dispatchCommand(player, String.format(Locale.ROOT,
            "summon minecraft:husk %.2f %.2f %.2f {NoAI:1b,PersistenceRequired:1b,Silent:1b,Tags:[\"cpuc_dummy\"]}",
            spawnX, spawnY, spawnZ));
        dispatchCommand(player, "item replace entity @e[tag=cpuc_dummy,sort=nearest,limit=1] armor.head with minecraft:netherite_helmet");
        dispatchCommand(player, "item replace entity @e[tag=cpuc_dummy,sort=nearest,limit=1] armor.chest with minecraft:netherite_chestplate");
        dispatchCommand(player, "item replace entity @e[tag=cpuc_dummy,sort=nearest,limit=1] armor.legs with minecraft:netherite_leggings");
        dispatchCommand(player, "item replace entity @e[tag=cpuc_dummy,sort=nearest,limit=1] armor.feet with minecraft:netherite_boots");
        dispatchCommand(player, "item replace entity @e[tag=cpuc_dummy,sort=nearest,limit=1] weapon.offhand with minecraft:totem_of_undying 1");

        sendInfo(source, "Spawned Netherite Practice Dummy 3.5 blocks ahead.");
        return 1;
    }

    private static int executeClear(FabricClientCommandSource source) {
        if (!requireSingleplayer(source)) {
            return 0;
        }
        LocalPlayer player = source.getPlayer();
        dispatchCommand(player, "kill @e[tag=cpuc_dummy]");
        dispatchCommand(player, "kill @e[type=minecraft:end_crystal,distance=..24]");
        dispatchCommand(player, "kill @e[type=minecraft:item,distance=..24]");

        sendInfo(source, "Cleared nearby practice dummies, crystals, and dropped items.");
        return 1;
    }

    private static void dispatchCommand(LocalPlayer player, String commandWithoutSlash) {
        if (player != null && player.connection != null && commandWithoutSlash != null && !commandWithoutSlash.isBlank()) {
            player.connection.sendCommand(commandWithoutSlash);
        }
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
