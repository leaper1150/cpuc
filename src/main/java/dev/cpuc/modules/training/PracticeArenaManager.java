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
import java.util.Objects;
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
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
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
 * 1-Click CPvP Practice World Generator + Integrated-Server Arena Bootstrapper +
 * Auto-Restock Kit + Auto-Re-Toteming Practice Dummy + Optional Auto-Pop Pressure Mode.
 * <p>
 * <b>STRICTLY SINGLEPLAYER / INTEGRATED SERVER ONLY:</b> Every live loop check verifies
 * {@code mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null} and only operates
 * inside explicitly marked CPUC Practice Worlds persisted in {@code <configDir>/practice_worlds.json}.
 * 100% inert on multiplayer servers and regular survival worlds.
 */
public final class PracticeArenaManager {
    public static final String DEFAULT_PRACTICE_WORLD_ID = "cpuc_practice_arena";
    public static final String DEFAULT_PRACTICE_WORLD_NAME = "CPUC Practice Arena";
    public static final String FILE_NAME = "practice_worlds.json";
    public static final String ARENA_META_FILE = "cpuc_arena_meta.txt";
    public static final String DUMMY_TAG = "cpuc_practice_dummy";
    public static final String DUMMY_NAME = "CPUC Practice Dummy";

    public static final int ARENA_HALF_SIZE = 12; // -12..+12 => 25x25 arena
    public static final double PLAYER_SPAWN_X = 0.5;
    public static final double PLAYER_SPAWN_Z = -4.5;
    public static final double DUMMY_SPAWN_X = 0.5;
    public static final double DUMMY_SPAWN_Z = 2.5;
    public static final long ARENA_AFTERNOON_TIME = 6000L;

    private static final int RESTOCK_INTERVAL_TICKS = 20;
    private static final int DUMMY_INTERVAL_TICKS = 10;
    private static final long AUTO_POP_MIN_TICKS = 80L;  // 4.0s
    private static final long AUTO_POP_MAX_TICKS = 140L; // 7.0s
    private static final long DUMMY_HEAL_DELAY_TICKS = 10L; // 0.5s after pop before resetting HP
    private static final int MIN_SPARE_TOTEMS = 8;

    private static final Logger LOGGER = LoggerFactory.getLogger("CPUC-Practice");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile PracticeArenaManager instance;

    private final Path configFile;
    private final Set<String> practiceWorldIds = new LinkedHashSet<>();

    // User-toggleable Practice Arena features (persisted in practice_worlds.json)
    private volatile boolean autoRestock = true;
    private volatile boolean autoDummy = true;
    private volatile boolean autoPopPressure = false;

    // Runtime singleplayer session state (client-side tick tracking)
    private boolean bound = false;
    private String activeSessionWorldId = null;
    private volatile boolean sessionBootstrapped = false;
    private volatile boolean sessionGreetingSent = false;
    private volatile int cachedFloorY = -61;
    private long sessionTickCounter = 0L;
    private long nextAutoPopTick = -1L;

    // Integrated-server thread state
    private final AtomicBoolean bootstrapInFlight = new AtomicBoolean(false);
    private final AtomicBoolean maintenanceInFlight = new AtomicBoolean(false);
    private long dummyHealAtGameTime = -1L;

    private PracticeArenaManager(Path configDir) {
        this.configFile = configDir != null ? configDir.resolve(FILE_NAME) : null;
        this.practiceWorldIds.add(DEFAULT_PRACTICE_WORLD_ID);
    }

    /**
     * Initializes the global singleton backed by {@code <configDir>/practice_worlds.json}
     * and binds its singleplayer-only tick listener to {@code bus}.
     */
    public static synchronized PracticeArenaManager init(Path configDir, EventBus bus) {
        PracticeArenaManager mgr = new PracticeArenaManager(configDir);
        mgr.load();
        mgr.bind(bus);
        instance = mgr;
        return mgr;
    }

    /**
     * Returns the initialized singleton, or a safe in-memory fallback if accessed prior to {@link #init}.
     */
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

    /**
     * Creates an isolated instance for unit tests.
     */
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

    /**
     * Launches the CPUC Practice Arena world in 1 click:
     * <ul>
     *   <li>If {@code cpuc_practice_arena} already exists on disk, opens it immediately.</li>
     *   <li>Otherwise marks it in {@code practice_worlds.json} and creates a brand-new Superflat
     *       ({@link WorldPresets#FLAT}), Survival (cheats ON, Normal difficulty, no structures) world
     *       via {@code WorldOpenFlows.createFreshLevel(...)}.</li>
     * </ul>
     */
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

        // Brand-new Superflat CPvP Practice World (cheats ON, Normal difficulty so Husk dummy lives, no villages)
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
            dummyHealAtGameTime = -1L;
        }

        sessionTickCounter++;
        UUID playerUuid = mc.player.getUUID();

        // 1. Bootstrap arena & gamerules once the ServerPlayer is online in the integrated server
        if (!sessionBootstrapped) {
            if (sessionTickCounter % 5L == 1L && bootstrapInFlight.compareAndSet(false, true)) {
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

        // 2. Periodic Auto-Restock (20t) + Auto-Totem Dummy (10t) + Auto-Pop Reflex Pressure (4-7s)
        boolean runDummy = autoDummy && (sessionTickCounter % DUMMY_INTERVAL_TICKS == 0L);
        boolean runRestock = autoRestock && (sessionTickCounter % RESTOCK_INTERVAL_TICKS == 0L);
        boolean triggerAutoPop = false;

        if (autoPopPressure) {
            if (nextAutoPopTick < 0L) {
                nextAutoPopTick = sessionTickCounter + randomAutoPopDelayTicks();
            } else if (sessionTickCounter >= nextAutoPopTick) {
                triggerAutoPop = true;
                nextAutoPopTick = sessionTickCounter + randomAutoPopDelayTicks();
            }
        } else {
            nextAutoPopTick = -1L;
        }

        if ((runDummy || runRestock || triggerAutoPop) && maintenanceInFlight.compareAndSet(false, true)) {
            final boolean doDummy = runDummy;
            final boolean doRestock = runRestock;
            final boolean doPop = triggerAutoPop;
            server.execute(() -> {
                try {
                    runMaintenanceOnServer(server, playerUuid, doRestock, doDummy, doPop);
                } catch (Throwable t) {
                    LOGGER.warn("[CPUC-Practice] Arena maintenance tick error", t);
                } finally {
                    maintenanceInFlight.set(false);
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
        dummyHealAtGameTime = -1L;
    }

    // -------------------------------------------------------------------------
    // Integrated-Server Arena Bootstrap, Kit Restock, Dummy & Auto-Pop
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

        // Ensure gamerules, crisp afternoon daylight, and clear skies
        enforceArenaRulesAndEnvironment(server, overworld);

        // Check whether one-time Obsidian CPvP Arena has already been constructed in this world
        Path metaFile = server.getWorldPath(LevelResource.DATA).resolve(ARENA_META_FILE);
        Optional<Integer> savedFloorY = readSavedFloorY(metaFile);
        boolean needsBuild = forceRebuild || savedFloorY.isEmpty();

        int floorY;
        if (savedFloorY.isPresent()) {
            floorY = savedFloorY.get();
        } else {
            int surfaceY = overworld.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0) - 1;
            floorY = Math.max(overworld.getMinY() + 2, surfaceY);
        }
        this.cachedFloorY = floorY;

        if (needsBuild) {
            buildObsidianArena(overworld, floorY);
            clearArenaClutter(overworld, floorY, forceRebuild);
            writeSavedFloorY(metaFile, floorY);

            // Teleport player cleanly to dueling spot facing the dummy at (0.5, floorY + 1, 2.5)
            player.teleportTo(
                overworld,
                PLAYER_SPAWN_X,
                floorY + 1.0,
                PLAYER_SPAWN_Z,
                Set.of(),
                0.0f,
                0.0f,
                true
            );
            overworld.setRespawnData(LevelData.RespawnData.of(
                overworld.dimension(),
                new BlockPos(0, floorY + 1, -4),
                0.0f,
                0.0f
            ));

            // Full initial kit (including offhand totem) + restore health & hunger
            if (autoRestock || forceRebuild) {
                restockPlayerKit(server, player, true);
            }
            player.setHealth(player.getMaxHealth());
            player.getFoodData().setFoodLevel(20);
            player.getFoodData().setSaturation(20.0f);
        } else if (autoRestock) {
            // Rejoining an existing practice world: ensure armor/hotbar stocked (and offhand if empty on join)
            restockPlayerKit(server, player, player.getOffhandItem().isEmpty());
        }

        // Ensure Practice Dummy is ready if enabled
        if (autoDummy) {
            if (forceRebuild) {
                removePracticeDummies(overworld, floorY);
            }
            maintainPracticeDummy(server, overworld, floorY);
        }

        sessionBootstrapped = true;

        if (!sessionGreetingSent && !forceRebuild) {
            sessionGreetingSent = true;
            player.sendSystemMessage(
                Component.literal("CPUC Practice ")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                    .append(Component.literal("» ").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.literal(
                        "CPUC Practice Arena ready! Auto-Kit & Auto-Totem Dummy active. "
                            + "Commands: /cpuc train [restock|dummy|autopop|reset]"
                    ).withStyle(ChatFormatting.GRAY))
            );
        }
    }

    private void runMaintenanceOnServer(
        MinecraftServer server,
        UUID playerUuid,
        boolean doRestock,
        boolean doDummy,
        boolean doPop
    ) {
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(playerUuid);
        if (player == null) {
            return;
        }

        if (doRestock && autoRestock) {
            restockPlayerKit(server, player, false);
        }

        if (doDummy && autoDummy) {
            maintainPracticeDummy(server, overworld, cachedFloorY);
        }

        if (doPop && autoPopPressure) {
            triggerAutoPopPressure(overworld, player);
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
     * Constructs a sleek 25x25 Obsidian &amp; Polished Blackstone CPvP practice arena centered at
     * {@code (0, floorY, 0)} with glowing Sea Lantern + Amethyst corner pillars and a clean airspace.
     */
    private static void buildObsidianArena(ServerLevel level, int floorY) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        // 1. Sub-floor (floorY - 1), 25x25 floor (floorY), and clean fighting airspace (floorY+1..floorY+10)
        for (int x = -ARENA_HALF_SIZE; x <= ARENA_HALF_SIZE; x++) {
            for (int z = -ARENA_HALF_SIZE; z <= ARENA_HALF_SIZE; z++) {
                // Solid Polished Blackstone sub-floor underneath the arena
                pos.set(x, floorY - 1, z);
                level.setBlock(pos, Blocks.POLISHED_BLACKSTONE.defaultBlockState(), Block.UPDATE_CLIENTS);

                // Floor surface: Polished Blackstone perimeter with Sea Lantern midpoint beacons,
                // and a pure Obsidian 23x23 interior for unrestricted End Crystal placement
                boolean onBorder = Math.abs(x) == ARENA_HALF_SIZE || Math.abs(z) == ARENA_HALF_SIZE;
                boolean isMidBeacon = onBorder && (x == 0 || z == 0);
                Block floorBlock;
                if (isMidBeacon) {
                    floorBlock = Blocks.SEA_LANTERN;
                } else if (onBorder) {
                    floorBlock = Blocks.POLISHED_BLACKSTONE;
                } else {
                    floorBlock = Blocks.OBSIDIAN;
                }
                pos.set(x, floorY, z);
                level.setBlock(pos, floorBlock.defaultBlockState(), Block.UPDATE_CLIENTS);

                // Clear airspace above arena
                for (int y = floorY + 1; y <= floorY + 10; y++) {
                    pos.set(x, y, z);
                    if (!level.getBlockState(pos).isAir()) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
        }

        // 2. Four glowing Sea Lantern & Amethyst corner pillars at (±12, ±12)
        int[] corners = {-ARENA_HALF_SIZE, ARENA_HALF_SIZE};
        for (int cx : corners) {
            for (int cz : corners) {
                level.setBlock(new BlockPos(cx, floorY, cz), Blocks.POLISHED_BLACKSTONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(new BlockPos(cx, floorY + 1, cz), Blocks.POLISHED_BLACKSTONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(new BlockPos(cx, floorY + 2, cz), Blocks.AMETHYST_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(new BlockPos(cx, floorY + 3, cz), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(new BlockPos(cx, floorY + 4, cz), Blocks.AMETHYST_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(new BlockPos(cx, floorY + 5, cz), Blocks.POLISHED_BLACKSTONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    private static void clearArenaClutter(ServerLevel level, int floorY, boolean clearDummies) {
        AABB box = arenaSearchBox(floorY, 32.0);
        for (EndCrystal crystal : level.getEntitiesOfClass(EndCrystal.class, box)) {
            crystal.discard();
        }
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, box)) {
            item.discard();
        }
        if (clearDummies) {
            removePracticeDummies(level, floorY);
        }
    }

    private static void removePracticeDummies(ServerLevel level, int floorY) {
        AABB box = arenaSearchBox(floorY, 48.0);
        for (Husk husk : level.getEntitiesOfClass(Husk.class, box, e -> e.entityTags().contains(DUMMY_TAG))) {
            husk.discard();
        }
    }

    /**
     * Equips &amp; repairs full Netherite armor and keeps the CPvP hotbar + reserve totems stocked.
     * <p>
     * Note: Offhand Totem is only placed when {@code ensureOffhandTotem} is {@code true} (initial setup
     * or {@code /cpuc train reset}) so live manual Re-Totem practice is never auto-filled behind your back.
     */
    private static void restockPlayerKit(MinecraftServer server, ServerPlayer player, boolean ensureOffhandTotem) {
        boolean changed = false;

        // 1. Full Netherite armor: equip if missing, auto-repair if durability < 50%
        changed |= ensureArmorPiece(server, player, EquipmentSlot.HEAD, Items.NETHERITE_HELMET, false);
        changed |= ensureArmorPiece(server, player, EquipmentSlot.CHEST, Items.NETHERITE_CHESTPLATE, false);
        changed |= ensureArmorPiece(server, player, EquipmentSlot.LEGS, Items.NETHERITE_LEGGINGS, true);
        changed |= ensureArmorPiece(server, player, EquipmentSlot.FEET, Items.NETHERITE_BOOTS, false);

        Inventory inv = player.getInventory();

        // 2. Tools in Slot 0 (Netherite Sword) & Slot 1 (Netherite Pickaxe)
        changed |= ensureToolInSlot(server, inv, 0, Items.NETHERITE_SWORD, true, ensureOffhandTotem);
        changed |= ensureToolInSlot(server, inv, 1, Items.NETHERITE_PICKAXE, false, ensureOffhandTotem);

        // 3. Consumables in Slots 2..7:
        //    Slot 2: End Crystals (refill to 64 when < 32)
        //    Slot 3: Obsidian (refill to 64 when < 32)
        //    Slot 4: Respawn Anchors (refill to 32 when < 16)
        //    Slot 5: Glowstone (refill to 64 when < 32)
        //    Slot 6: Golden Apples (refill to 32 when < 16)
        //    Slot 7: Ender Pearls (refill to 16 when < 8)
        changed |= ensureSupply(inv, 2, Items.END_CRYSTAL, 64, 32, ensureOffhandTotem);
        changed |= ensureSupply(inv, 3, Items.OBSIDIAN, 64, 32, ensureOffhandTotem);
        changed |= ensureSupply(inv, 4, Items.RESPAWN_ANCHOR, 32, 16, ensureOffhandTotem);
        changed |= ensureSupply(inv, 5, Items.GLOWSTONE, 64, 32, ensureOffhandTotem);
        changed |= ensureSupply(inv, 6, Items.GOLDEN_APPLE, 32, 16, ensureOffhandTotem);
        changed |= ensureSupply(inv, 7, Items.ENDER_PEARL, 16, 8, ensureOffhandTotem);

        // 4. Slot 8 Totem of Undying + keep >= 8 spare Totems in inventory (slots 0..35)
        ItemStack slot8 = inv.getItem(8);
        if (ensureOffhandTotem || slot8.isEmpty()) {
            if (!slot8.is(Items.TOTEM_OF_UNDYING)) {
                inv.setItem(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                changed = true;
            }
        }

        int spareTotems = countItemInMainInventory(inv, Items.TOTEM_OF_UNDYING);
        if (spareTotems < MIN_SPARE_TOTEMS) {
            for (int slot = 9; slot < 36 && spareTotems < MIN_SPARE_TOTEMS; slot++) {
                if (inv.getItem(slot).isEmpty()) {
                    inv.setItem(slot, new ItemStack(Items.TOTEM_OF_UNDYING));
                    spareTotems++;
                    changed = true;
                }
            }
        }

        // 5. Initial setup / reset: ensure offhand holds a Totem of Undying
        if (ensureOffhandTotem && !player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            changed = true;
        }

        if (changed) {
            inv.setChanged();
            player.inventoryMenu.broadcastChanges();
        }
    }

    private static boolean ensureArmorPiece(
        MinecraftServer server,
        ServerPlayer player,
        EquipmentSlot slot,
        Item armorItem,
        boolean blastProtection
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

    private static boolean ensureToolInSlot(
        MinecraftServer server,
        Inventory inv,
        int preferredSlot,
        Item toolItem,
        boolean isSword,
        boolean forceLayout
    ) {
        // Check if player already carries this tool anywhere in 0..35; repair if < 50% durability
        int existingSlot = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(toolItem)) {
                existingSlot = i;
                if (isBelowHalfDurability(st)) {
                    st.setDamageValue(0);
                    return true;
                }
                break;
            }
        }

        if (!forceLayout && existingSlot >= 0) {
            return false;
        }

        ItemStack atPreferred = inv.getItem(preferredSlot);
        if (atPreferred.is(toolItem)) {
            if (isBelowHalfDurability(atPreferred)) {
                atPreferred.setDamageValue(0);
                return true;
            }
            return false;
        }

        if (forceLayout || atPreferred.isEmpty()) {
            inv.setItem(preferredSlot, createEnchantedTool(server, toolItem, isSword));
            return true;
        }

        // Preferred slot occupied by something else and tool is missing entirely -> place in first free slot
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                inv.setItem(i, createEnchantedTool(server, toolItem, isSword));
                return true;
            }
        }
        return false;
    }

    private static boolean ensureSupply(
        Inventory inv,
        int preferredSlot,
        Item item,
        int targetCount,
        int lowThreshold,
        boolean forceLayout
    ) {
        if (forceLayout) {
            inv.setItem(preferredSlot, new ItemStack(item, targetCount));
            return true;
        }

        int total = countItemInMainInventory(inv, item);
        if (total >= lowThreshold) {
            return false;
        }

        // First try topping up the preferred slot if it holds this item or is empty
        ItemStack preferred = inv.getItem(preferredSlot);
        if (preferred.isEmpty() || preferred.is(item)) {
            inv.setItem(preferredSlot, new ItemStack(item, targetCount));
            return true;
        }

        // Otherwise top up the first existing stack of this item (respects custom hotbar layouts!)
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(item)) {
                st.setCount(targetCount);
                return true;
            }
        }

        // Fallback: place in first free slot
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                inv.setItem(i, new ItemStack(item, targetCount));
                return true;
            }
        }
        return false;
    }

    private static int countItemInMainInventory(Inventory inv, Item item) {
        int total = 0;
        for (int i = 0; i < 36; i++) {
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
        if (isSword) {
            applyEnchant(server, stack, Enchantments.SHARPNESS, 5);
        } else {
            applyEnchant(server, stack, Enchantments.EFFICIENCY, 5);
        }
        applyEnchant(server, stack, Enchantments.UNBREAKING, 3);
        return stack;
    }

    private static void applyEnchant(
        MinecraftServer server,
        ItemStack stack,
        ResourceKey<Enchantment> key,
        int level
    ) {
        try {
            server.registryAccess()
                .lookup(Registries.ENCHANTMENT)
                .flatMap(lookup -> lookup.get(key))
                .ifPresent(holder -> stack.enchant(holder, level));
        } catch (Throwable ignored) {
            // Clean fallback to unenchanted item
        }
    }

    // -------------------------------------------------------------------------
    // Auto-Re-Toteming Practice Dummy
    // -------------------------------------------------------------------------

    private void maintainPracticeDummy(MinecraftServer server, ServerLevel level, int floorY) {
        AABB searchBox = arenaSearchBox(floorY, 40.0);
        List<Husk> dummies = level.getEntitiesOfClass(
            Husk.class,
            searchBox,
            e -> e.isAlive() && e.entityTags().contains(DUMMY_TAG)
        );

        if (dummies.isEmpty()) {
            spawnPracticeDummy(server, level, floorY);
            dummyHealAtGameTime = -1L;
            return;
        }

        // Keep only the first dummy; discard accidental duplicates
        Husk dummy = dummies.get(0);
        for (int i = 1; i < dummies.size(); i++) {
            dummies.get(i).discard();
        }

        // Snap back to center dueling pad if knocked off arena or into void
        double dx = dummy.getX() - DUMMY_SPAWN_X;
        double dz = dummy.getZ() - DUMMY_SPAWN_Z;
        if (dx * dx + dz * dz > 225.0 || dummy.getY() < floorY - 4.0) {
            dummy.snapTo(DUMMY_SPAWN_X, floorY + 1.0, DUMMY_SPAWN_Z, 180.0f, 0.0f);
            dummy.setYHeadRot(180.0f);
            dummy.setYBodyRot(180.0f);
        }

        // Repair dummy armor if worn down so defense stays consistent
        repairDummyArmor(server, dummy);

        // Auto-re-totem: if offhand totem was popped, place a fresh totem and schedule HP reset
        ItemStack offhand = dummy.getItemBySlot(EquipmentSlot.OFFHAND);
        if (!offhand.is(Items.TOTEM_OF_UNDYING)) {
            dummy.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            dummyHealAtGameTime = level.getGameTime() + DUMMY_HEAL_DELAY_TICKS;
        } else if (dummyHealAtGameTime > 0L && level.getGameTime() >= dummyHealAtGameTime) {
            dummy.setHealth(dummy.getMaxHealth());
            dummyHealAtGameTime = -1L;
        }
    }

    private static void spawnPracticeDummy(MinecraftServer server, ServerLevel level, int floorY) {
        Husk husk = EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND);
        if (husk == null) {
            return;
        }
        husk.snapTo(DUMMY_SPAWN_X, floorY + 1.0, DUMMY_SPAWN_Z, 180.0f, 0.0f);
        husk.setYHeadRot(180.0f);
        husk.setYBodyRot(180.0f);
        husk.setNoAi(true);
        husk.setSilent(true);
        husk.setPersistenceRequired();
        husk.setCustomName(Component.literal(DUMMY_NAME).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        husk.setCustomNameVisible(true);
        husk.addTag(DUMMY_TAG);

        husk.setItemSlot(EquipmentSlot.HEAD, createEnchantedArmor(server, Items.NETHERITE_HELMET, false));
        husk.setItemSlot(EquipmentSlot.CHEST, createEnchantedArmor(server, Items.NETHERITE_CHESTPLATE, false));
        husk.setItemSlot(EquipmentSlot.LEGS, createEnchantedArmor(server, Items.NETHERITE_LEGGINGS, true));
        husk.setItemSlot(EquipmentSlot.FEET, createEnchantedArmor(server, Items.NETHERITE_BOOTS, false));
        husk.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));

        for (EquipmentSlot slot : new EquipmentSlot[]{
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND
        }) {
            husk.setDropChance(slot, 0.0f);
        }

        level.addFreshEntity(husk);
    }

    private static void repairDummyArmor(MinecraftServer server, Husk dummy) {
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        Item[] items = {Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};
        for (int i = 0; i < slots.length; i++) {
            ItemStack st = dummy.getItemBySlot(slots[i]);
            if (st.isEmpty()) {
                dummy.setItemSlot(slots[i], createEnchantedArmor(server, items[i], slots[i] == EquipmentSlot.LEGS));
            } else if (isBelowHalfDurability(st)) {
                st.setDamageValue(0);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Optional Auto-Pop Reflex Pressure Mode
    // -------------------------------------------------------------------------

    private static void triggerAutoPopPressure(ServerLevel level, ServerPlayer player) {
        if (!player.isAlive() || player.isCreative() || player.isSpectator()) {
            return;
        }
        // Only deal controlled pop damage when player is actually holding a Totem in offhand!
        if (!player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            return;
        }
        // Magic damage bypasses armor but does NOT bypass invulnerability, so checkTotemDeathProtection
        // cleanly pops the offhand totem without killing the player, firing live Re-Totem Stopwatch!
        player.hurtServer(level, level.damageSources().magic(), 120.0f);
    }

    private static long randomAutoPopDelayTicks() {
        return ThreadLocalRandom.current().nextLong(AUTO_POP_MIN_TICKS, AUTO_POP_MAX_TICKS + 1L);
    }

    // -------------------------------------------------------------------------
    // Command Controls (/cpuc train restock | dummy | autopop | reset)
    // -------------------------------------------------------------------------

    /**
     * Returns whether the local client is currently inside a singleplayer marked CPUC Practice World.
     */
    public boolean isCurrentlyInPracticeWorld(Minecraft mc) {
        if (mc == null || !mc.hasSingleplayerServer() || mc.getSingleplayerServer() == null) {
            return false;
        }
        String worldId = resolveWorldId(mc.getSingleplayerServer());
        return !worldId.isEmpty() && isPracticeWorld(worldId);
    }

    /**
     * Toggles Auto-Restock and immediately applies a kit restock if enabled in singleplayer.
     */
    public boolean toggleAutoRestock(Minecraft mc) {
        boolean next = !this.autoRestock;
        setAutoRestock(next);
        if (next && mc != null && mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null && mc.player != null) {
            IntegratedServer server = mc.getSingleplayerServer();
            UUID uuid = mc.player.getUUID();
            server.execute(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                if (player != null) {
                    restockPlayerKit(server, player, player.getOffhandItem().isEmpty());
                }
            });
        }
        return next;
    }

    /**
     * Toggles Auto-Re-Toteming Practice Dummy in the Practice World (spawns when enabled, removes when disabled).
     */
    public boolean toggleAutoDummy(Minecraft mc) {
        boolean next = !this.autoDummy;
        setAutoDummy(next);
        if (mc != null && mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null) {
            IntegratedServer server = mc.getSingleplayerServer();
            if (isPracticeWorld(resolveWorldId(server))) {
                server.execute(() -> {
                    ServerLevel overworld = server.overworld();
                    if (overworld == null) {
                        return;
                    }
                    if (next) {
                        maintainPracticeDummy(server, overworld, cachedFloorY);
                    } else {
                        removePracticeDummies(overworld, cachedFloorY);
                    }
                });
            }
        }
        return next;
    }

    /**
     * Toggles optional Auto-Pop Reflex Pressure Mode (4-7s random pops in Survival while holding offhand Totem).
     */
    public boolean toggleAutoPopPressure() {
        boolean next = !this.autoPopPressure;
        setAutoPopPressure(next);
        this.nextAutoPopTick = next ? (sessionTickCounter + randomAutoPopDelayTicks()) : -1L;
        return next;
    }

    /**
     * Rebuilds the Obsidian CPvP Arena, clears clutter, restocks kit + offhand Totem, respawns the
     * Practice Dummy, and teleports the player cleanly back to the dueling start position.
     *
     * @return {@code true} if scheduled inside a marked singleplayer Practice World
     */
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

    public boolean isAutoRestock() {
        return autoRestock;
    }

    public synchronized void setAutoRestock(boolean enabled) {
        this.autoRestock = enabled;
        save();
    }

    public boolean isAutoDummy() {
        return autoDummy;
    }

    public synchronized void setAutoDummy(boolean enabled) {
        this.autoDummy = enabled;
        save();
    }

    public boolean isAutoPopPressure() {
        return autoPopPressure;
    }

    public synchronized void setAutoPopPressure(boolean enabled) {
        this.autoPopPressure = enabled;
        save();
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
            this.autoDummy = state.autoDummy;
            this.autoPopPressure = state.autoPopPressure;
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
        state.autoDummy = this.autoDummy;
        state.autoPopPressure = this.autoPopPressure;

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
        return new AABB(
            -radius, floorY - 12.0, -radius,
            radius, floorY + 24.0, radius
        );
    }

    private static Optional<Integer> readSavedFloorY(Path metaFile) {
        if (metaFile == null || !Files.isRegularFile(metaFile)) {
            return Optional.empty();
        }
        try {
            String raw = Files.readString(metaFile, StandardCharsets.UTF_8).trim();
            if (raw.startsWith("floorY=")) {
                return Optional.of(Integer.parseInt(raw.substring("floorY=".length()).trim()));
            }
            return Optional.of(Integer.parseInt(raw));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static void writeSavedFloorY(Path metaFile, int floorY) {
        if (metaFile == null) {
            return;
        }
        try {
            Path parent = metaFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(metaFile, "floorY=" + floorY + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[CPUC-Practice] Failed to write arena metadata {}", metaFile, e);
        }
    }

    private static final class PersistedState {
        List<String> practiceWorldIds = new ArrayList<>();
        boolean autoRestock = true;
        boolean autoDummy = true;
        boolean autoPopPressure = false;
    }
}
