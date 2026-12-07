package dev.cpuc.modules.training;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 1-Click Enclosed Walled CPvP Practice Arena Manager:
 * <ul>
 *   <li><b>Indestructible Enclosed Arena</b>: 33x33 blast-proof Obsidian &amp; Reinforced Deepslate
 *       walled duel box with Crying Obsidian trim &amp; recessed Sea Lantern strips (hides flat grass).</li>
 *   <li><b>Moving Target Bot</b>: {@link BotMode#STRAFE} (active PvP strafing, spacing, jumping &amp;
 *       auto-re-toteming), {@link BotMode#STAND} (stationary pad target), or {@link BotMode#OFF}.</li>
 *   <li><b>Hotbar-Respecting Auto-Restock</b>: Never rearranges your hotbar; refills your chosen slots
 *       in-place + supports saving your exact personal hotbar layout.</li>
 *   <li><b>Real Auto-Pop &amp; Double-Pop Pressure</b>: Synchronized with {@link QuickTotemModule}
 *       for Offhand Re-Totem, Double-Handing (with rapid 2nd pop follow-up), and Escalating Speed.</li>
 * </ul>
 * <b>STRICTLY SINGLEPLAYER / INTEGRATED SERVER ONLY.</b> 100% inert on multiplayer servers.
 */
public final class PracticeArenaManager {
    public static final String DEFAULT_PRACTICE_WORLD_ID = "cpuc_practice_arena";
    public static final String DEFAULT_PRACTICE_WORLD_NAME = "CPUC Practice Arena";
    public static final String FILE_NAME = "practice_worlds.json";
    public static final String ARENA_META_FILE = "cpuc_arena_meta.txt";
    public static final int ARENA_SCHEMA_VERSION = 2;
    public static final String DUMMY_TAG = "cpuc_practice_dummy";
    public static final String DUMMY_NAME = "CPUC Target Bot";

    public static final int ARENA_HALF_SIZE = 16; // -16..+16 => 33x33 walled arena, 31x31 interior
    public static final int ARENA_WALL_HEIGHT = 12;
    public static final double PLAYER_SPAWN_X = 0.5;
    public static final double PLAYER_SPAWN_Z = -6.5;
    public static final double DUMMY_SPAWN_X = 0.5;
    public static final double DUMMY_SPAWN_Z = 4.5;
    public static final long ARENA_AFTERNOON_TIME = 6000L;

    private static final int RESTOCK_INTERVAL_TICKS = 15;
    private static final long AUTO_POP_MIN_TICKS = 40L;        // 2.0s (Offhand Re-Totem)
    private static final long AUTO_POP_MAX_TICKS = 88L;        // 4.4s (Offhand Re-Totem)
    private static final long DOUBLE_HAND_POP_MIN_TICKS = 24L; // 1.2s (Rapid Double-Handing)
    private static final long DOUBLE_HAND_POP_MAX_TICKS = 48L; // 2.4s (Rapid Double-Handing)
    private static final long DOUBLE_POP_MIN_TICKS = 5L;       // 0.25s rapid 2nd pop follow-up
    private static final long DOUBLE_POP_MAX_TICKS = 9L;       // 0.45s rapid 2nd pop follow-up
    private static final long DUMMY_HEAL_DELAY_TICKS = 8L;
    private static final int MIN_SPARE_TOTEMS = 10;

    private static final Logger LOGGER = LoggerFactory.getLogger("CPUC-Practice");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum BotMode {
        STRAFE("Strafe"),
        STAND("Stand"),
        OFF("Off");

        private final String displayName;

        BotMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        public BotMode next() {
            BotMode[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public enum ArenaMode {
        QUICK_ANCHOR("Quick Anchor"),
        QUICK_TOTEM("Quick Totem"),
        FREE_PRACTICE("Free Practice");

        private final String displayName;

        ArenaMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    private static volatile PracticeArenaManager instance;

    private final Path configFile;
    private final Set<String> practiceWorldIds = new LinkedHashSet<>();

    // User-configurable persisted settings
    private volatile boolean autoRestock = true;
    private volatile BotMode botMode = BotMode.STRAFE;
    private volatile ArenaMode arenaMode = ArenaMode.FREE_PRACTICE;
    private volatile boolean autoPopPressure = false;
    private final List<String> savedHotbarItems = new ArrayList<>(); // 9 entries of item IDs (or "")

    // Runtime singleplayer client-tick tracking
    private boolean bound = false;
    private String activeSessionWorldId = null;
    private volatile boolean sessionBootstrapped = false;
    private volatile boolean sessionGreetingSent = false;
    private volatile int cachedFloorY = -61;
    private long sessionTickCounter = 0L;
    private long nextAutoPopTick = -1L;
    private long pendingDoublePopTick = -1L;
    private int lastKnownHotbarTotemSlot = 8;

    // Integrated-server thread state
    private final AtomicBoolean bootstrapInFlight = new AtomicBoolean(false);
    private final AtomicBoolean serverTickInFlight = new AtomicBoolean(false);
    private long dummyHealAtGameTime = -1L;
    private int botStrafeDir = 1;
    private long botNextStrafeFlipTick = 0L;
    private long botNextJumpTick = 0L;
    private long botNextRushTick = 0L;
    private long botRushUntilTick = 0L;
    private long botLastAttackTick = -100L;
    private int botRushHitsLeft = 0;
    private boolean playerWasDead = false;
    private boolean pendingRespawnKitRestore = false;

    private PracticeArenaManager(Path configDir) {
        this.configFile = configDir != null ? configDir.resolve(FILE_NAME) : null;
        this.practiceWorldIds.add(DEFAULT_PRACTICE_WORLD_ID);
    }

    public static synchronized PracticeArenaManager init(Path configDir, EventBus bus) {
        PracticeArenaManager mgr = new PracticeArenaManager(configDir);
        mgr.load();
        mgr.bind(bus);
        instance = mgr;
        return mgr;
    }

    public static PracticeArenaManager getInstance() {
        PracticeArenaManager current = instance;
        if (current != null) {
            return current;
        }
        synchronized (PracticeArenaManager.class) {
            if (instance == null) {
                instance = new PracticeArenaManager(null);
            }
            return instance;
        }
    }

    public static PracticeArenaManager createForTest(Path configDir) {
        PracticeArenaManager mgr = new PracticeArenaManager(configDir);
        mgr.load();
        return mgr;
    }

    public synchronized void bind(EventBus bus) {
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
    }

    // -------------------------------------------------------------------------
    // 1-Click Practice World Launch / Creation
    // -------------------------------------------------------------------------

    public void launchOrCreatePracticeWorld(Minecraft mc, Screen returnScreen) {
        if (mc == null) {
            return;
        }
        markPracticeWorld(DEFAULT_PRACTICE_WORLD_ID);

        boolean exists = false;
        try {
            LevelStorageSource.LevelCandidates candidates = mc.getLevelSource().findLevelCandidates();
            for (LevelStorageSource.LevelDirectory dir : candidates.levels()) {
                if (DEFAULT_PRACTICE_WORLD_ID.equals(dir.directoryName())) {
                    exists = true;
                    break;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[CPUC-Practice] Failed to scan existing saves before launching Practice Arena", e);
        }

        if (exists) {
            mc.createWorldOpenFlows().openWorld(DEFAULT_PRACTICE_WORLD_ID, () -> {
                if (mc.gui != null) {
                    mc.gui.setScreen(returnScreen);
                }
            });
            return;
        }

        LevelSettings levelSettings = new LevelSettings(
            DEFAULT_PRACTICE_WORLD_NAME,
            GameType.SURVIVAL,
            new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false),
            true,
            WorldDataConfiguration.DEFAULT
        );
        WorldOptions worldOptions = new WorldOptions(
            ThreadLocalRandom.current().nextLong(),
            false,
            false
        );
        Function<HolderLookup.Provider, WorldDimensions> flatDimensions = registries -> registries
            .lookupOrThrow(Registries.WORLD_PRESET)
            .getOrThrow(WorldPresets.FLAT)
            .value()
            .createWorldDimensions();

        mc.createWorldOpenFlows().createFreshLevel(
            DEFAULT_PRACTICE_WORLD_ID,
            levelSettings,
            worldOptions,
            flatDimensions,
            returnScreen
        );
    }

    // -------------------------------------------------------------------------
    // Client Tick Loop (Strictly Singleplayer + Marked Practice World Only)
    // -------------------------------------------------------------------------

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            resetSessionTracking();
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !mc.hasSingleplayerServer() || mc.getSingleplayerServer() == null || mc.player == null) {
            resetSessionTracking();
            return;
        }

        IntegratedServer server = mc.getSingleplayerServer();
        String worldId = resolveWorldId(server);
        if (worldId.isEmpty() || !isPracticeWorld(worldId)) {
            resetSessionTracking();
            return;
        }

        if (!worldId.equals(activeSessionWorldId)) {
            activeSessionWorldId = worldId;
            sessionBootstrapped = false;
            sessionGreetingSent = false;
            sessionTickCounter = 0L;
            nextAutoPopTick = -1L;
            pendingDoublePopTick = -1L;
            dummyHealAtGameTime = -1L;
        }

        sessionTickCounter++;
        UUID playerUuid = mc.player.getUUID();

        // Remember whichever hotbar slot the player currently keeps a Totem in!
        for (int s = 0; s < 9; s++) {
            if (mc.player.getInventory().getItem(s).is(Items.TOTEM_OF_UNDYING)) {
                lastKnownHotbarTotemSlot = s;
                break;
            }
        }

        if (!sessionBootstrapped) {
            // Wait >= 8 ticks so initial spawn chunk packets settle before building arena blocks (fixes Sodium section re-mesh!)
            if (sessionTickCounter >= 8L && sessionTickCounter % 5L == 3L && bootstrapInFlight.compareAndSet(false, true)) {
                server.execute(() -> {
                    try {
                        bootstrapOnServer(server, playerUuid, false);
                    } catch (Throwable t) {
                        LOGGER.warn("[CPUC-Practice] Arena bootstrap error", t);
                    } finally {
                        bootstrapInFlight.set(false);
                    }
                });
            }
            return;
        }

        // Schedule server work:
        // - Bot physics/strafing runs every tick when BotMode == STRAFE or STAND (so Stand keeps real physics!)
        // - Auto-Restock runs every 15 ticks (only adds to inventory 9..35 while alive; restores hotbar on respawn!)
        // - Real Auto-Pop & Double-Pop follow-up run precisely when armed & player has offhand Totem
        boolean runBot = botMode != BotMode.OFF;
        boolean runRestock = autoRestock && (sessionTickCounter % RESTOCK_INTERVAL_TICKS == 0L);

        boolean triggerFirstPop = false;
        boolean triggerFollowUpPop = false;

        if (autoPopPressure) {
            QuickTotemModule qt = QuickTotemModule.getActive();
            QuickTotemModule.PracticeMode mode = qt != null
                ? qt.getPracticeMode()
                : QuickTotemModule.PracticeMode.OFFHAND_RETOTEM;
            double speed = qt != null ? qt.getPopSpeedMultiplier() : 1.0;

            // Handle pending Double-Pop follow-up
            if (pendingDoublePopTick > 0L && sessionTickCounter >= pendingDoublePopTick) {
                triggerFollowUpPop = true;
                pendingDoublePopTick = -1L;
            }

            // Only arm/advance the primary pop timer while player actually has an offhand Totem
            // and isn't already waiting on a recovery or double-pop!
            boolean hasOffhandTotem = mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
            boolean awaitingRecovery = qt != null && qt.isAwaitingLiveRecovery();

            // In Double-Handing mode, keep offhand armed automatically between reps so you practice pure Double-Handing
            // (distinct from Offhand Re-Totem, where you manually re-equip your offhand!).
            boolean rearmDoubleHandOffhand = (mode == QuickTotemModule.PracticeMode.DOUBLE_HAND)
                && !hasOffhandTotem
                && !awaitingRecovery
                && pendingDoublePopTick < 0L
                && (sessionTickCounter % 12L == 0L);

            if (!hasOffhandTotem || awaitingRecovery || pendingDoublePopTick > 0L) {
                nextAutoPopTick = -1L;
            } else if (nextAutoPopTick < 0L) {
                nextAutoPopTick = sessionTickCounter + computePopDelayTicks(mode, qt != null ? qt.getCurrentStreak() : 0, speed);
            } else if (sessionTickCounter >= nextAutoPopTick) {
                triggerFirstPop = true;
                nextAutoPopTick = -1L;
                if (mode == QuickTotemModule.PracticeMode.DOUBLE_HAND && qt != null && qt.isDoublePopFollowUp()) {
                    long rawFollow = ThreadLocalRandom.current().nextLong(DOUBLE_POP_MIN_TICKS, DOUBLE_POP_MAX_TICKS + 1L);
                    long scaledFollow = Math.max(4L, Math.round(rawFollow / speed));
                    pendingDoublePopTick = sessionTickCounter + scaledFollow;
                }
            }

            if (rearmDoubleHandOffhand && serverTickInFlight.compareAndSet(false, true)) {
                server.execute(() -> {
                    try {
                        ServerPlayer sp = server.getPlayerList().getPlayer(playerUuid);
                        if (sp != null && sp.isAlive() && sp.getOffhandItem().isEmpty()) {
                            sp.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                            sp.inventoryMenu.broadcastChanges();
                        }
                    } finally {
                        serverTickInFlight.set(false);
                    }
                });
            }
        } else {
            nextAutoPopTick = -1L;
            pendingDoublePopTick = -1L;
        }

        if ((runBot || runRestock || triggerFirstPop || triggerFollowUpPop || playerWasDead || pendingRespawnKitRestore)
            && serverTickInFlight.compareAndSet(false, true)) {
            final boolean doBot = runBot;
            final boolean doRestock = runRestock;
            final boolean doPop = triggerFirstPop;
            final boolean doFollowUp = triggerFollowUpPop;
            server.execute(() -> {
                try {
                    runServerTick(server, playerUuid, doRestock, doBot, doPop, doFollowUp);
                } catch (Throwable t) {
                    LOGGER.warn("[CPUC-Practice] Arena tick error", t);
                } finally {
                    serverTickInFlight.set(false);
                }
            });
        }
    }

    private void resetSessionTracking() {
        activeSessionWorldId = null;
        sessionBootstrapped = false;
        sessionGreetingSent = false;
        sessionTickCounter = 0L;
        nextAutoPopTick = -1L;
        pendingDoublePopTick = -1L;
        dummyHealAtGameTime = -1L;
        playerWasDead = false;
        pendingRespawnKitRestore = false;
    }

    public static long computePopDelayTicks(QuickTotemModule.PracticeMode mode, int streak, double speedMultiplier) {
        double speed = Math.max(0.5, Math.min(2.0, speedMultiplier));
        long raw;
        if (mode == QuickTotemModule.PracticeMode.ESCALATING) {
            raw = QuickTotemModule.escalatingDelayTicks(streak);
        } else if (mode == QuickTotemModule.PracticeMode.DOUBLE_HAND) {
            raw = ThreadLocalRandom.current().nextLong(DOUBLE_HAND_POP_MIN_TICKS, DOUBLE_HAND_POP_MAX_TICKS + 1L);
        } else {
            raw = ThreadLocalRandom.current().nextLong(AUTO_POP_MIN_TICKS, AUTO_POP_MAX_TICKS + 1L);
        }
        return Math.max(10L, Math.round(raw / speed));
    }

    // -------------------------------------------------------------------------
    // Integrated-Server Bootstrap, Walled Arena, Strafing Bot, Restock & Auto-Pop
    // -------------------------------------------------------------------------

    private void bootstrapOnServer(MinecraftServer server, UUID playerUuid, boolean forceRebuild) {
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(playerUuid);
        if (player == null) {
            return;
        }

        enforceArenaRulesAndEnvironment(server, overworld);

        Path metaFile = server.getWorldPath(LevelResource.DATA).resolve(ARENA_META_FILE);
        Optional<ArenaMeta> savedMeta = readArenaMeta(metaFile);
        boolean needsBuild = forceRebuild || savedMeta.isEmpty() || savedMeta.get().version() < ARENA_SCHEMA_VERSION;

        int floorY;
        if (savedMeta.isPresent()) {
            floorY = savedMeta.get().floorY();
        } else {
            int surfaceY = overworld.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0) - 1;
            floorY = Math.max(overworld.getMinY() + 2, surfaceY);
        }
        this.cachedFloorY = floorY;

        if (needsBuild) {
            buildEnclosedArena(overworld, floorY);
            clearArenaClutter(overworld, floorY, true);
            writeArenaMeta(metaFile, ARENA_SCHEMA_VERSION, floorY);

            // Force Sodium / client renderer to re-mesh all newly built arena chunk sections immediately!
            Minecraft clientMc = Minecraft.getInstance();
            if (clientMc != null) {
                clientMc.execute(() -> {
                    try {
                        if (clientMc.levelRenderer != null && clientMc.level != null && clientMc.gameRenderer != null) {
                            clientMc.levelRenderer.invalidateCompiledGeometry(
                                clientMc.level,
                                clientMc.options,
                                clientMc.gameRenderer.mainCamera(),
                                clientMc.getBlockColors()
                            );
                        }
                    } catch (Throwable ignored) {
                    }
                });
            }

            player.teleportTo(
                overworld,
                PLAYER_SPAWN_X, floorY + 1.0, PLAYER_SPAWN_Z,
                Set.of(), 0.0f, 0.0f, true
            );
            overworld.setRespawnData(LevelData.RespawnData.of(
                overworld.dimension(),
                new BlockPos(0, floorY + 1, -6),
                0.0f, 0.0f
            ));

            // Only apply starter/saved kit if inventory is empty OR on explicit reset
            if (forceRebuild || isInventoryCompletelyEmpty(player.getInventory())) {
                equipSavedOrDefaultKit(server, player);
            } else if (autoRestock) {
                restockMainInventoryOnly(server, player, player.getOffhandItem().isEmpty());
            }

            player.setHealth(player.getMaxHealth());
            player.getFoodData().setFoodLevel(20);
            player.getFoodData().setSaturation(20.0f);
        } else if (autoRestock) {
            if (isInventoryCompletelyEmpty(player.getInventory())) {
                equipSavedOrDefaultKit(server, player);
            } else {
                restockMainInventoryOnly(server, player, player.getOffhandItem().isEmpty());
            }
        }

        if (botMode != BotMode.OFF) {
            if (forceRebuild) {
                removeTargetBots(overworld, floorY);
            }
            maintainAndDriveTargetBot(server, overworld, player, floorY);
        } else {
            removeTargetBots(overworld, floorY);
        }

        sessionBootstrapped = true;

        if (!sessionGreetingSent && !forceRebuild) {
            sessionGreetingSent = true;
            player.sendSystemMessage(
                Component.literal("CPUC Practice ")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                    .append(Component.literal("» ").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.literal(
                        "Walled CPvP Arena ready! Open ClickGUI (RSHIFT) → Training for Quick Anchor, "
                            + "Quick Totem, Double-Handing & Bot controls, or use /cpuc train."
                    ).withStyle(ChatFormatting.GRAY))
            );
        }
    }

    private void runServerTick(
        MinecraftServer server,
        UUID playerUuid,
        boolean doRestock,
        boolean doBot,
        boolean doPop,
        boolean doFollowUp
    ) {
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(playerUuid);
        if (player == null) {
            return;
        }

        // Track death -> respawn cleanly so hotbar kit is ONLY restored after you actually die!
        if (player.isDeadOrDying()) {
            playerWasDead = true;
            pendingRespawnKitRestore = true;
            return;
        }
        if (playerWasDead && pendingRespawnKitRestore && player.isAlive()) {
            playerWasDead = false;
            pendingRespawnKitRestore = false;
            if (autoRestock) {
                equipSavedOrDefaultKit(server, player);
            }
        }

        if (doRestock && autoRestock) {
            restockMainInventoryOnly(server, player, false);
        }

        if (doBot && botMode != BotMode.OFF) {
            maintainAndDriveTargetBot(server, overworld, player, cachedFloorY);
        }

        if (doPop && autoPopPressure) {
            triggerControlledPop(overworld, player);
        }

        if (doFollowUp && autoPopPressure) {
            triggerDoublePopFollowUp(overworld, player);
        }
    }

    private static void enforceArenaRulesAndEnvironment(MinecraftServer server, ServerLevel overworld) {
        GameRules rules = overworld.getGameRules();
        rules.set(GameRules.ADVANCE_TIME, false, server);
        rules.set(GameRules.ADVANCE_WEATHER, false, server);
        rules.set(GameRules.SPAWN_MOBS, false, server);
        rules.set(GameRules.SPAWN_MONSTERS, false, server);
        rules.set(GameRules.KEEP_INVENTORY, true, server);
        rules.set(GameRules.MOB_GRIEFING, false, server);

        overworld.dimensionType().defaultClock().ifPresent(clock ->
            server.clockManager().setTotalTicks(clock, ARENA_AFTERNOON_TIME)
        );
        server.setWeatherParameters(1_000_000, 0, false, false);
    }

    /**
     * Constructs a sleek 33x33 blast-proof enclosed CPvP arena ({@code Obsidian} fighting floor,
     * 12-block {@code Reinforced Deepslate} walls with {@code Crying Obsidian} neon bands &amp;
     * recessed {@code Sea Lantern} light pillars) — 100% immune to Respawn Anchor &amp; End Crystal blasts.
     */
    private static void buildEnclosedArena(ServerLevel level, int floorY) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int x = -ARENA_HALF_SIZE; x <= ARENA_HALF_SIZE; x++) {
            for (int z = -ARENA_HALF_SIZE; z <= ARENA_HALF_SIZE; z++) {
                boolean onWall = Math.abs(x) == ARENA_HALF_SIZE || Math.abs(z) == ARENA_HALF_SIZE;
                boolean onInnerBorder = !onWall && (Math.abs(x) == ARENA_HALF_SIZE - 1 || Math.abs(z) == ARENA_HALF_SIZE - 1);

                // Indestructible sub-floor
                pos.set(x, floorY - 1, z);
                level.setBlock(pos, Blocks.REINFORCED_DEEPSLATE.defaultBlockState(), Block.UPDATE_ALL);

                // Floor layer: pure Obsidian interior with clean Crying Obsidian center & perimeter cues
                Block floorBlock;
                if (onWall) {
                    floorBlock = Blocks.REINFORCED_DEEPSLATE;
                } else if (onInnerBorder && (x == 0 || z == 0)) {
                    floorBlock = Blocks.CRYING_OBSIDIAN;
                } else if (x == 0 && z == 0) {
                    floorBlock = Blocks.CRYING_OBSIDIAN;
                } else {
                    floorBlock = Blocks.OBSIDIAN;
                }
                pos.set(x, floorY, z);
                level.setBlock(pos, floorBlock.defaultBlockState(), Block.UPDATE_ALL);

                if (onWall) {
                    boolean isCorner = Math.abs(x) == ARENA_HALF_SIZE && Math.abs(z) == ARENA_HALF_SIZE;
                    boolean isPillar = isCorner || (Math.abs(x) == ARENA_HALF_SIZE && (z % 8 == 0))
                        || (Math.abs(z) == ARENA_HALF_SIZE && (x % 8 == 0));

                    for (int dy = 1; dy <= ARENA_WALL_HEIGHT; dy++) {
                        Block wallBlock;
                        if (dy == ARENA_WALL_HEIGHT) {
                            wallBlock = Blocks.OBSIDIAN;
                        } else if (isPillar && (dy == 3 || dy == 7)) {
                            wallBlock = Blocks.CRYING_OBSIDIAN;
                        } else if (dy == 2 || dy == 9) {
                            wallBlock = Blocks.CRYING_OBSIDIAN;
                        } else if (isPillar) {
                            wallBlock = Blocks.OBSIDIAN;
                        } else {
                            wallBlock = Blocks.REINFORCED_DEEPSLATE;
                        }
                        pos.set(x, floorY + dy, z);
                        level.setBlock(pos, wallBlock.defaultBlockState(), Block.UPDATE_ALL);
                    }
                    if (isPillar) {
                        pos.set(x, floorY + ARENA_WALL_HEIGHT + 1, z);
                        level.setBlock(pos, Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_ALL);
                    }
                } else {
                    for (int dy = 1; dy <= ARENA_WALL_HEIGHT + 2; dy++) {
                        pos.set(x, floorY + dy, z);
                        if (!level.getBlockState(pos).isAir()) {
                            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                        }
                    }
                }
            }
        }
    }

    private static void clearArenaClutter(ServerLevel level, int floorY, boolean clearBots) {
        AABB box = arenaSearchBox(floorY, ARENA_HALF_SIZE + 8.0);
        for (EndCrystal crystal : level.getEntitiesOfClass(EndCrystal.class, box)) {
            crystal.discard();
        }
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, box)) {
            item.discard();
        }
        if (clearBots) {
            removeTargetBots(level, floorY);
        }
    }

    private static void removeTargetBots(ServerLevel level, int floorY) {
        AABB box = arenaSearchBox(floorY, ARENA_HALF_SIZE + 16.0);
        for (Husk husk : level.getEntitiesOfClass(Husk.class, box, e -> e.entityTags().contains(DUMMY_TAG))) {
            husk.discard();
        }
    }

    // -------------------------------------------------------------------------
    // Hotbar-Respecting Auto-Restock & Personal Hotbar Layout Saver
    // -------------------------------------------------------------------------

    private static boolean isInventoryCompletelyEmpty(Inventory inv) {
        for (int i = 0; i < 36; i++) {
            if (!inv.getItem(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Equips the player's saved personal hotbar layout (if saved via Save Kit) or the clean starter CPvP kit.
     */
    private void equipSavedOrDefaultKit(MinecraftServer server, ServerPlayer player) {
        ensureArmorPiece(server, player, EquipmentSlot.HEAD, Items.NETHERITE_HELMET, false);
        ensureArmorPiece(server, player, EquipmentSlot.CHEST, Items.NETHERITE_CHESTPLATE, false);
        ensureArmorPiece(server, player, EquipmentSlot.LEGS, Items.NETHERITE_LEGGINGS, true);
        ensureArmorPiece(server, player, EquipmentSlot.FEET, Items.NETHERITE_BOOTS, false);

        Inventory inv = player.getInventory();
        List<String> layout;
        synchronized (this) {
            layout = savedHotbarItems.size() == 9 ? new ArrayList<>(savedHotbarItems) : List.of();
        }

        if (layout.size() == 9) {
            for (int slot = 0; slot < 9; slot++) {
                String id = layout.get(slot);
                ItemStack stack = createStackForSavedItem(server, id);
                inv.setItem(slot, stack);
            }
        } else {
            // Starter CPvP hotbar (only used when hotbar is empty or user clicks Reset without a saved kit)
            inv.setItem(0, createEnchantedTool(server, Items.NETHERITE_SWORD, true));
            inv.setItem(1, new ItemStack(Items.ENDER_PEARL, 16));
            inv.setItem(2, new ItemStack(Items.GOLDEN_APPLE, 32));
            inv.setItem(3, new ItemStack(Items.RESPAWN_ANCHOR, 64));
            inv.setItem(4, new ItemStack(Items.GLOWSTONE, 64));
            inv.setItem(5, new ItemStack(Items.OBSIDIAN, 64));
            inv.setItem(6, new ItemStack(Items.END_CRYSTAL, 64));
            inv.setItem(7, createEnchantedTool(server, Items.NETHERITE_PICKAXE, false));
            inv.setItem(8, new ItemStack(Items.TOTEM_OF_UNDYING));
        }

        // Fill spare Totems in inventory row 9..35
        int spareTotems = countItemInMainInventory(inv, Items.TOTEM_OF_UNDYING);
        for (int slot = 9; slot < 36 && spareTotems < MIN_SPARE_TOTEMS; slot++) {
            if (inv.getItem(slot).isEmpty()) {
                inv.setItem(slot, new ItemStack(Items.TOTEM_OF_UNDYING));
                spareTotems++;
            }
        }

        // Equip offhand Totem on initial setup / explicit reset
        if (!player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        }

        inv.setChanged();
        player.inventoryMenu.broadcastChanges();
    }

    /**
     * Live Auto-Restock while the player is alive:
     * <ul>
     *   <li><b>NEVER adds or places items into your hotbar (slots 0..8)</b> while you are alive!</li>
     *   <li>Only refills/stocks spare consumables &amp; Totems inside your main inventory (slots 9..35)
     *       and repairs worn armor/tools in-place.</li>
     *   <li>Full hotbar restoration only happens when you die &amp; respawn (or explicit Reset / Kit).</li>
     * </ul>
     */
    private void restockMainInventoryOnly(
        MinecraftServer server,
        ServerPlayer player,
        boolean ensureOffhandOnJoin
    ) {
        boolean changed = false;

        // 1. Equip missing Netherite armor & repair below 50%
        changed |= ensureArmorPiece(server, player, EquipmentSlot.HEAD, Items.NETHERITE_HELMET, false);
        changed |= ensureArmorPiece(server, player, EquipmentSlot.CHEST, Items.NETHERITE_CHESTPLATE, false);
        changed |= ensureArmorPiece(server, player, EquipmentSlot.LEGS, Items.NETHERITE_LEGGINGS, true);
        changed |= ensureArmorPiece(server, player, EquipmentSlot.FEET, Items.NETHERITE_BOOTS, false);

        Inventory inv = player.getInventory();

        // 2. Repair any damaged tools in-place (never add or move items in hotbar 0..8!)
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.isDamageableItem() && isBelowHalfDurability(st)) {
                st.setDamageValue(0);
                changed = true;
            }
        }

        // 3. Top up or stock consumables STRICTLY inside main inventory slots 9..35
        changed |= restockSupplyInMainInventoryOnly(inv, Items.RESPAWN_ANCHOR, 64, 24);
        changed |= restockSupplyInMainInventoryOnly(inv, Items.GLOWSTONE, 64, 24);
        changed |= restockSupplyInMainInventoryOnly(inv, Items.OBSIDIAN, 64, 24);
        changed |= restockSupplyInMainInventoryOnly(inv, Items.END_CRYSTAL, 64, 24);
        changed |= restockSupplyInMainInventoryOnly(inv, Items.GOLDEN_APPLE, 32, 12);
        changed |= restockSupplyInMainInventoryOnly(inv, Items.ENDER_PEARL, 16, 6);

        // 4. Keep >= 10 spare Totems strictly in main inventory slots 9..35 (never touches hotbar 0..8!)
        int spareTotems = countItemInRange(inv, Items.TOTEM_OF_UNDYING, 9, 36);
        if (spareTotems < MIN_SPARE_TOTEMS) {
            for (int slot = 9; slot < 36 && spareTotems < MIN_SPARE_TOTEMS; slot++) {
                if (inv.getItem(slot).isEmpty()) {
                    inv.setItem(slot, new ItemStack(Items.TOTEM_OF_UNDYING));
                    spareTotems++;
                    changed = true;
                }
            }
        }

        if (ensureOffhandOnJoin && player.getOffhandItem().isEmpty()) {
            player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            changed = true;
        }

        // Keep hunger full so sprinting & anchoring feel crisp
        if (player.getFoodData().getFoodLevel() < 20) {
            player.getFoodData().setFoodLevel(20);
            player.getFoodData().setSaturation(20.0f);
        }

        if (changed) {
            inv.setChanged();
            player.inventoryMenu.broadcastChanges();
        }
    }

    /**
     * Ensures the player has at least {@code lowThreshold} of {@code item} across their inventory,
     * topping up or adding ONLY inside main inventory slots {@code 9..35} (never hotbar {@code 0..8}).
     */
    private static boolean restockSupplyInMainInventoryOnly(Inventory inv, Item item, int targetCount, int lowThreshold) {
        int total = countItemInMainInventory(inv, item);
        if (total >= lowThreshold) {
            return false;
        }
        // First top up any existing stack inside main inventory (9..35)
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(item)) {
                st.setCount(Math.min(targetCount, st.getMaxStackSize()));
                return true;
            }
        }
        // Otherwise place a fresh stack in an empty main inventory slot (9..35)
        for (int i = 9; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                inv.setItem(i, new ItemStack(item, Math.min(targetCount, new ItemStack(item).getMaxStackSize())));
                return true;
            }
        }
        return false;
    }

    private static ItemStack createStackForSavedItem(MinecraftServer server, String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return ItemStack.EMPTY;
        }
        try {
            Identifier id = Identifier.tryParse(itemId);
            if (id == null) {
                return ItemStack.EMPTY;
            }
            Item item = BuiltInRegistries.ITEM.getValue(id);
            if (item == null || item == Items.AIR) {
                return ItemStack.EMPTY;
            }
            if (item == Items.NETHERITE_SWORD || item == Items.DIAMOND_SWORD) {
                return createEnchantedTool(server, item, true);
            }
            if (item == Items.NETHERITE_PICKAXE || item == Items.DIAMOND_PICKAXE) {
                return createEnchantedTool(server, item, false);
            }
            if (item == Items.ENDER_PEARL) {
                return new ItemStack(item, 16);
            }
            if (item == Items.GOLDEN_APPLE) {
                return new ItemStack(item, 32);
            }
            if (item == Items.RESPAWN_ANCHOR || item == Items.GLOWSTONE
                || item == Items.OBSIDIAN || item == Items.END_CRYSTAL) {
                return new ItemStack(item, 64);
            }
            return new ItemStack(item, 1);
        } catch (Throwable ignored) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * Captures the player's current 9-slot hotbar layout and persists it to {@code practice_worlds.json}.
     */
    public boolean saveCurrentHotbarLayout(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return false;
        }
        List<String> snapshot = new ArrayList<>(9);
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) {
                snapshot.add("");
            } else {
                Identifier key = BuiltInRegistries.ITEM.getKey(st.getItem());
                snapshot.add(key != null ? key.toString() : "");
            }
        }
        synchronized (this) {
            savedHotbarItems.clear();
            savedHotbarItems.addAll(snapshot);
            save();
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Moving / Strafing Auto-Re-Toteming Target Bot
    // -------------------------------------------------------------------------

    private void maintainAndDriveTargetBot(MinecraftServer server, ServerLevel level, ServerPlayer player, int floorY) {
        AABB searchBox = arenaSearchBox(floorY, ARENA_HALF_SIZE + 12.0);
        List<Husk> bots = level.getEntitiesOfClass(
            Husk.class,
            searchBox,
            e -> e.isAlive() && e.entityTags().contains(DUMMY_TAG)
        );

        if (bots.isEmpty()) {
            spawnTargetBot(server, level, floorY);
            dummyHealAtGameTime = -1L;
            return;
        }

        Husk bot = bots.get(0);
        for (int i = 1; i < bots.size(); i++) {
            bots.get(i).discard();
        }

        long gameTime = level.getGameTime();
        double limit = ARENA_HALF_SIZE - 1.6;

        // Keep bot strictly inside the enclosed arena
        if (Math.abs(bot.getX()) > limit || Math.abs(bot.getZ()) > limit || bot.getY() < floorY - 2.0) {
            bot.snapTo(DUMMY_SPAWN_X, floorY + 1.0, DUMMY_SPAWN_Z, 180.0f, 0.0f);
        }

        // Repair armor & auto-re-totem offhand
        repairBotArmor(server, bot);
        ItemStack offhand = bot.getItemBySlot(EquipmentSlot.OFFHAND);
        if (!offhand.is(Items.TOTEM_OF_UNDYING)) {
            bot.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            dummyHealAtGameTime = gameTime + DUMMY_HEAL_DELAY_TICKS;
        } else if (dummyHealAtGameTime > 0L && gameTime >= dummyHealAtGameTime) {
            bot.setHealth(bot.getMaxHealth());
            dummyHealAtGameTime = -1L;
        }

        // ALWAYS keep NoAI=false so BOTH Stand and Strafe modes have 100% real knockback, gravity & hit-crystal physics!
        if (bot.isNoAi()) {
            bot.setNoAi(false);
        }
        bot.setTarget(null);
        bot.setAggressive(false);
        bot.getNavigation().stop();
        bot.getLookControl().setLookAt(player, 35.0f, 35.0f);

        if (botMode == BotMode.STAND) {
            // Stand in place with FULL vanilla physics (gravity + knockback + hit-crystaling!)
            bot.setSprinting(false);
            bot.getMoveControl().strafe(0.0f, 0.0f);
            return;
        }

        // BotMode.STRAFE: Active realistic PvP strafing, jumping + periodic light sword rush-in taps!
        double dx = bot.getX() - player.getX();
        double dz = bot.getZ() - player.getZ();
        double dist = Math.hypot(dx, dz);
        if (dist < 0.05) {
            dx = 0.0;
            dz = 1.0;
            dist = 1.0;
        }
        double rx = dx / dist; // radial unit outward from player
        double rz = dz / dist;

        // Schedule periodic light rush-in windows (every 3.5-5.5s -> rush in for 1-2 light sword taps)
        if (botNextRushTick <= 0L) {
            botNextRushTick = gameTime + ThreadLocalRandom.current().nextLong(70L, 110L);
        }
        boolean rushing = gameTime <= botRushUntilTick && botRushHitsLeft > 0;
        if (!rushing && gameTime >= botNextRushTick) {
            rushing = true;
            botRushHitsLeft = ThreadLocalRandom.current().nextInt(1, 3); // 1 or 2 taps
            botRushUntilTick = gameTime + ThreadLocalRandom.current().nextLong(26L, 38L);
            botNextRushTick = botRushUntilTick + ThreadLocalRandom.current().nextLong(65L, 110L);
        }

        // Flip strafe direction randomly every 1.1s-2.4s
        if (gameTime >= botNextStrafeFlipTick) {
            botStrafeDir = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
            botNextStrafeFlipTick = gameTime + ThreadLocalRandom.current().nextLong(22L, 48L);
        }

        // Tangential unit vector for circling around the player
        double tx = -rz * botStrafeDir;
        double tz = rx * botStrafeDir;

        double goalX;
        double goalZ;
        double moveSpeed;

        if (rushing && player.isAlive() && !player.isCreative() && !player.isSpectator()) {
            // Rush smoothly toward player with slight strafe angle to land 1-2 realistic knockback taps
            goalX = player.getX() + tx * 0.65;
            goalZ = player.getZ() + tz * 0.65;
            moveSpeed = 1.56;

            // Land light PvP sword tap when within 2.9 blocks & attack cooldown ready
            if (dist <= 2.95 && (gameTime - botLastAttackTick) >= 13L) {
                botLastAttackTick = gameTime;
                botRushHitsLeft--;
                bot.swing(InteractionHand.MAIN_HAND);
                // Light 2.5f mobAttack damage (~0.3 hearts through Netherite Prot IV) -> realistic knockback without unfair deaths!
                if (player.getHealth() > 6.0f) {
                    player.hurtServer(level, level.damageSources().mobAttack(bot), 2.5f);
                }
                if (botRushHitsLeft <= 0) {
                    botRushUntilTick = 0L; // Immediately peel back out to strafing range!
                }
            }
        } else {
            // Ideal CPvP duel spacing: ~4.0 blocks (backs up if < 3.0, closes in if > 5.3)
            double radialPush = 0.0;
            if (dist < 3.0) {
                radialPush = 0.90;
            } else if (dist > 5.3) {
                radialPush = -0.95;
            }
            goalX = bot.getX() + (tx * 2.4) + (rx * radialPush * 2.0);
            goalZ = bot.getZ() + (tz * 2.4) + (rz * radialPush * 2.0);
            moveSpeed = 1.48;
        }

        // Bounce strafe direction away from arena walls cleanly
        double softWall = ARENA_HALF_SIZE - 2.6;
        if (Math.abs(goalX) > softWall || Math.abs(goalZ) > softWall) {
            botStrafeDir = -botStrafeDir;
            tx = -tx;
            tz = -tz;
            goalX = Math.max(-softWall, Math.min(softWall, bot.getX() + tx * 2.2 - Math.signum(bot.getX()) * 0.9));
            goalZ = Math.max(-softWall, Math.min(softWall, bot.getZ() + tz * 2.2 - Math.signum(bot.getZ()) * 0.9));
        }

        bot.setSprinting(true);
        bot.getMoveControl().setWantedPosition(goalX, floorY + 1.0, goalZ, moveSpeed);

        // Sprint-jump rhythm + hop cleanly over placed anchors/obsidian
        if (bot.onGround()) {
            if (bot.horizontalCollision || gameTime >= botNextJumpTick) {
                bot.jumpFromGround();
                botNextJumpTick = gameTime + ThreadLocalRandom.current().nextLong(18L, 34L);
            }
        }
    }

    private void spawnTargetBot(MinecraftServer server, ServerLevel level, int floorY) {
        Husk husk = EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND);
        if (husk == null) {
            return;
        }
        husk.snapTo(DUMMY_SPAWN_X, floorY + 1.0, DUMMY_SPAWN_Z, 180.0f, 0.0f);
        husk.setYHeadRot(180.0f);
        husk.setYBodyRot(180.0f);
        husk.setNoAi(false); // Always keep physics/knockback active in BOTH Stand & Strafe modes!
        husk.setSilent(true);
        husk.setPersistenceRequired();
        husk.setCustomName(Component.literal(DUMMY_NAME).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        husk.setCustomNameVisible(true);
        husk.addTag(DUMMY_TAG);

        husk.setItemSlot(EquipmentSlot.HEAD, createEnchantedArmor(server, Items.NETHERITE_HELMET, false));
        husk.setItemSlot(EquipmentSlot.CHEST, createEnchantedArmor(server, Items.NETHERITE_CHESTPLATE, false));
        husk.setItemSlot(EquipmentSlot.LEGS, createEnchantedArmor(server, Items.NETHERITE_LEGGINGS, true));
        husk.setItemSlot(EquipmentSlot.FEET, createEnchantedArmor(server, Items.NETHERITE_BOOTS, false));
        husk.setItemSlot(EquipmentSlot.MAINHAND, createEnchantedTool(server, Items.NETHERITE_SWORD, true));
        husk.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));

        for (EquipmentSlot slot : new EquipmentSlot[]{
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND
        }) {
            husk.setDropChance(slot, 0.0f);
        }

        level.addFreshEntity(husk);
    }

    private static void repairBotArmor(MinecraftServer server, Husk bot) {
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        Item[] items = {Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};
        for (int i = 0; i < slots.length; i++) {
            ItemStack st = bot.getItemBySlot(slots[i]);
            if (st.isEmpty()) {
                bot.setItemSlot(slots[i], createEnchantedArmor(server, items[i], slots[i] == EquipmentSlot.LEGS));
            } else if (isBelowHalfDurability(st)) {
                st.setDamageValue(0);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Real Auto-Pop & Double-Pop Follow-Up (Safe — Never Kills Player!)
    // -------------------------------------------------------------------------

    private static void triggerControlledPop(ServerLevel level, ServerPlayer player) {
        if (!player.isAlive() || player.isCreative() || player.isSpectator()) {
            return;
        }
        if (!player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            return;
        }
        player.hurtServer(level, level.damageSources().magic(), 120.0f);
    }

    private static void triggerDoublePopFollowUp(ServerLevel level, ServerPlayer player) {
        if (!player.isAlive() || player.isCreative() || player.isSpectator()) {
            return;
        }
        boolean holdingAnyTotem = player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)
            || player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        if (holdingAnyTotem) {
            // Player successfully double-handed or re-totemed in time -> fire the real 2nd pop!
            player.hurtServer(level, level.damageSources().magic(), 120.0f);
        } else {
            // Missed the double-hand window -> notify cleanly without killing the player!
            QuickTotemModule qt = QuickTotemModule.getActive();
            if (qt != null) {
                qt.onDoublePopMissed();
            }
        }
    }

    // -------------------------------------------------------------------------
    // Mode Presets & ClickGUI / Command Controls
    // -------------------------------------------------------------------------

    /**
     * Applies a 1-click Practice Arena Mode preset ({@code QUICK_ANCHOR}, {@code QUICK_TOTEM}, or {@code FREE_PRACTICE}).
     */
    public void applyArenaMode(ArenaMode mode, Minecraft mc) {
        if (mode == null) {
            return;
        }
        this.arenaMode = mode;
        QuickAnchorModule qa = QuickAnchorModule.getActive();
        QuickTotemModule qt = QuickTotemModule.getActive();

        switch (mode) {
            case QUICK_ANCHOR -> {
                setAutoPopPressure(false);
                if (qa != null) {
                    qa.setEnabled(true);
                }
                if (qt != null) {
                    qt.stopPractice();
                }
                if (botMode == BotMode.OFF) {
                    setBotMode(BotMode.STRAFE, mc);
                }
            }
            case QUICK_TOTEM -> {
                if (qt != null) {
                    qt.startPractice(qt.getPracticeMode());
                } else {
                    setAutoPopPressure(true);
                }
            }
            case FREE_PRACTICE -> {
                setAutoPopPressure(false);
                if (qa != null) {
                    qa.setEnabled(true);
                }
                if (qt != null) {
                    qt.setEnabled(true);
                    qt.stopPractice();
                }
                if (botMode == BotMode.OFF) {
                    setBotMode(BotMode.STRAFE, mc);
                }
            }
        }
        save();
    }

    public boolean isCurrentlyInPracticeWorld(Minecraft mc) {
        if (mc == null || !mc.hasSingleplayerServer() || mc.getSingleplayerServer() == null) {
            return false;
        }
        String worldId = resolveWorldId(mc.getSingleplayerServer());
        return !worldId.isEmpty() && isPracticeWorld(worldId);
    }

    public boolean toggleAutoRestock(Minecraft mc) {
        boolean next = !this.autoRestock;
        setAutoRestock(next);
        if (next && mc != null && mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null && mc.player != null) {
            IntegratedServer server = mc.getSingleplayerServer();
            UUID uuid = mc.player.getUUID();
            server.execute(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                if (player != null) {
                    restockMainInventoryOnly(server, player, player.getOffhandItem().isEmpty());
                }
            });
        }
        return next;
    }

    public BotMode cycleBotMode(Minecraft mc) {
        BotMode next = this.botMode.next();
        setBotMode(next, mc);
        return next;
    }

    public void setBotMode(BotMode mode, Minecraft mc) {
        if (mode == null) {
            return;
        }
        this.botMode = mode;
        save();
        if (mc != null && mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null && mc.player != null) {
            IntegratedServer server = mc.getSingleplayerServer();
            if (isPracticeWorld(resolveWorldId(server))) {
                UUID uuid = mc.player.getUUID();
                server.execute(() -> {
                    ServerLevel overworld = server.overworld();
                    ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                    if (overworld == null || player == null) {
                        return;
                    }
                    if (mode == BotMode.OFF) {
                        removeTargetBots(overworld, cachedFloorY);
                    } else {
                        maintainAndDriveTargetBot(server, overworld, player, cachedFloorY);
                    }
                });
            }
        }
    }

    public boolean toggleAutoPopPressure() {
        boolean next = !this.autoPopPressure;
        setAutoPopPressure(next);
        return next;
    }

    public boolean resetPracticeArena(Minecraft mc) {
        if (mc == null || !mc.hasSingleplayerServer() || mc.getSingleplayerServer() == null || mc.player == null) {
            return false;
        }
        IntegratedServer server = mc.getSingleplayerServer();
        String worldId = resolveWorldId(server);
        if (worldId.isEmpty() || !isPracticeWorld(worldId)) {
            return false;
        }
        UUID playerUuid = mc.player.getUUID();
        server.execute(() -> {
            try {
                bootstrapOnServer(server, playerUuid, true);
            } catch (Throwable t) {
                LOGGER.warn("[CPUC-Practice] Failed to reset Practice Arena", t);
            }
        });
        return true;
    }

    public boolean giveKitNow(Minecraft mc) {
        if (mc == null || !mc.hasSingleplayerServer() || mc.getSingleplayerServer() == null || mc.player == null) {
            return false;
        }
        IntegratedServer server = mc.getSingleplayerServer();
        UUID playerUuid = mc.player.getUUID();
        server.execute(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(playerUuid);
            if (player != null) {
                equipSavedOrDefaultKit(server, player);
            }
        });
        return true;
    }

    // -------------------------------------------------------------------------
    // World Registry, Settings & Atomic JSON Persistence
    // -------------------------------------------------------------------------

    public synchronized boolean isPracticeWorld(String worldId) {
        if (worldId == null || worldId.isBlank()) {
            return false;
        }
        return DEFAULT_PRACTICE_WORLD_ID.equals(worldId) || practiceWorldIds.contains(worldId);
    }

    public synchronized void markPracticeWorld(String worldId) {
        if (worldId == null || worldId.isBlank()) {
            return;
        }
        practiceWorldIds.add(DEFAULT_PRACTICE_WORLD_ID);
        practiceWorldIds.add(worldId);
        save();
    }

    public synchronized Set<String> getPracticeWorldIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(practiceWorldIds));
    }

    public boolean isAutoRestock() { return autoRestock; }

    public synchronized void setAutoRestock(boolean enabled) {
        this.autoRestock = enabled;
        save();
    }

    public BotMode getBotMode() { return botMode; }
    public ArenaMode getArenaMode() { return arenaMode; }

    public boolean isAutoPopPressure() { return autoPopPressure; }

    public synchronized void setAutoPopPressure(boolean enabled) {
        this.autoPopPressure = enabled;
        this.nextAutoPopTick = -1L;
        this.pendingDoublePopTick = -1L;
        save();
    }

    public synchronized boolean hasSavedHotbarLayout() {
        return savedHotbarItems.size() == 9;
    }

    public synchronized void load() {
        practiceWorldIds.clear();
        practiceWorldIds.add(DEFAULT_PRACTICE_WORLD_ID);
        if (configFile == null || !Files.exists(configFile)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(configFile, StandardCharsets.UTF_8)) {
            PersistedState state = GSON.fromJson(reader, PersistedState.class);
            if (state == null) {
                return;
            }
            if (state.practiceWorldIds != null) {
                for (String id : state.practiceWorldIds) {
                    if (id != null && !id.isBlank()) {
                        practiceWorldIds.add(id);
                    }
                }
            }
            this.autoRestock = state.autoRestock;
            this.autoPopPressure = state.autoPopPressure;
            if (state.botMode != null) {
                try {
                    this.botMode = BotMode.valueOf(state.botMode);
                } catch (IllegalArgumentException ignored) {
                    this.botMode = BotMode.STRAFE;
                }
            }
            if (state.arenaMode != null) {
                try {
                    this.arenaMode = ArenaMode.valueOf(state.arenaMode);
                } catch (IllegalArgumentException ignored) {
                    this.arenaMode = ArenaMode.FREE_PRACTICE;
                }
            }
            this.savedHotbarItems.clear();
            if (state.savedHotbarItems != null && state.savedHotbarItems.size() == 9) {
                this.savedHotbarItems.addAll(state.savedHotbarItems);
            }
        } catch (IOException | JsonParseException e) {
            LOGGER.warn("[CPUC-Practice] Failed to load {}; using defaults", configFile, e);
        }
    }

    public synchronized void save() {
        if (configFile == null) {
            return;
        }
        PersistedState state = new PersistedState();
        state.practiceWorldIds = new ArrayList<>(practiceWorldIds);
        state.autoRestock = this.autoRestock;
        state.autoPopPressure = this.autoPopPressure;
        state.botMode = this.botMode.name();
        state.arenaMode = this.arenaMode.name();
        state.savedHotbarItems = new ArrayList<>(this.savedHotbarItems);

        try {
            Path parent = configFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = configFile.resolveSibling(configFile.getFileName().toString() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(state, writer);
            }
            try {
                Files.move(tmp, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, configFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.warn("[CPUC-Practice] Failed to persist {}", configFile, e);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static boolean ensureArmorPiece(
        MinecraftServer server, ServerPlayer player, EquipmentSlot slot, Item armorItem, boolean blastProtection
    ) {
        ItemStack current = player.getItemBySlot(slot);
        if (current.isEmpty()) {
            player.setItemSlot(slot, createEnchantedArmor(server, armorItem, blastProtection));
            return true;
        }
        if (isBelowHalfDurability(current)) {
            current.setDamageValue(0);
            return true;
        }
        return false;
    }

    private static int countItemInMainInventory(Inventory inv, Item item) {
        return countItemInRange(inv, item, 0, 36);
    }

    private static int countItemInRange(Inventory inv, Item item, int start, int endExclusive) {
        int total = 0;
        for (int i = start; i < endExclusive; i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(item)) {
                total += st.getCount();
            }
        }
        return total;
    }

    private static boolean isBelowHalfDurability(ItemStack stack) {
        if (stack.isEmpty() || stack.getMaxDamage() <= 0) {
            return false;
        }
        return stack.getDamageValue() > (stack.getMaxDamage() / 2);
    }

    private static ItemStack createEnchantedArmor(MinecraftServer server, Item item, boolean blastProtection) {
        ItemStack stack = new ItemStack(item);
        applyEnchant(server, stack, blastProtection ? Enchantments.BLAST_PROTECTION : Enchantments.PROTECTION, 4);
        applyEnchant(server, stack, Enchantments.UNBREAKING, 3);
        return stack;
    }

    private static ItemStack createEnchantedTool(MinecraftServer server, Item item, boolean isSword) {
        ItemStack stack = new ItemStack(item);
        applyEnchant(server, stack, isSword ? Enchantments.SHARPNESS : Enchantments.EFFICIENCY, 5);
        applyEnchant(server, stack, Enchantments.UNBREAKING, 3);
        return stack;
    }

    private static void applyEnchant(
        MinecraftServer server, ItemStack stack, ResourceKey<Enchantment> key, int level
    ) {
        try {
            server.registryAccess()
                .lookup(Registries.ENCHANTMENT)
                .flatMap(lookup -> lookup.get(key))
                .ifPresent(holder -> stack.enchant(holder, level));
        } catch (Throwable ignored) {
        }
    }

    private static String resolveWorldId(MinecraftServer server) {
        try {
            Path root = server.getWorldPath(LevelResource.ROOT).normalize();
            Path name = root.getFileName();
            return name != null ? name.toString() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static AABB arenaSearchBox(int floorY, double radius) {
        return new AABB(-radius, floorY - 12.0, -radius, radius, floorY + 24.0, radius);
    }

    private record ArenaMeta(int version, int floorY) {
    }

    private static Optional<ArenaMeta> readArenaMeta(Path metaFile) {
        if (metaFile == null || !Files.isRegularFile(metaFile)) {
            return Optional.empty();
        }
        try {
            String raw = Files.readString(metaFile, StandardCharsets.UTF_8).trim();
            if (raw.startsWith("v")) {
                int semi = raw.indexOf(';');
                if (semi > 1) {
                    int ver = Integer.parseInt(raw.substring(1, semi).trim());
                    String rest = raw.substring(semi + 1).trim();
                    int fy = rest.startsWith("floorY=")
                        ? Integer.parseInt(rest.substring("floorY=".length()).trim())
                        : Integer.parseInt(rest);
                    return Optional.of(new ArenaMeta(ver, fy));
                }
            }
            // Legacy v1 format ("floorY=-61") -> triggers seamless auto-upgrade to v2 walled arena!
            int fy = raw.startsWith("floorY=")
                ? Integer.parseInt(raw.substring("floorY=".length()).trim())
                : Integer.parseInt(raw);
            return Optional.of(new ArenaMeta(1, fy));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static void writeArenaMeta(Path metaFile, int version, int floorY) {
        if (metaFile == null) {
            return;
        }
        try {
            Path parent = metaFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(metaFile, "v" + version + ";floorY=" + floorY + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[CPUC-Practice] Failed to write arena metadata {}", metaFile, e);
        }
    }

    private static final class PersistedState {
        List<String> practiceWorldIds = new ArrayList<>();
        boolean autoRestock = true;
        boolean autoPopPressure = false;
        String botMode = BotMode.STRAFE.name();
        String arenaMode = ArenaMode.FREE_PRACTICE.name();
        List<String> savedHotbarItems = new ArrayList<>();
    }
}
