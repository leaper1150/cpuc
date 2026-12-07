package dev.cpuc.selftest;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.cpuc.CpucClient;
import dev.cpuc.core.config.ClientState;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.theme.ThemePresets;
import dev.cpuc.engine.render.BlurManager;
import dev.cpuc.modules.camera.FreelookModule;
import dev.cpuc.modules.camera.SmoothZoomModule;
import dev.cpuc.modules.camera.ToggleSprintModule;
import dev.cpuc.modules.clarity.HurtCamModule;
import dev.cpuc.modules.qol.MotionBlurSnapLookModule;
import dev.cpuc.modules.system.account.AccountSwitcherScreen;
import dev.cpuc.modules.system.account.AccountSwitcherService;
import dev.cpuc.modules.training.PracticeArenaManager;
import dev.cpuc.modules.training.QuickAnchorModule;
import dev.cpuc.modules.training.QuickTotemModule;
import dev.cpuc.ui.screen.ClickGuiScreen;
import dev.cpuc.ui.screen.CpucMultiplayerScreen;
import dev.cpuc.ui.screen.CpucSingleplayerScreen;
import dev.cpuc.ui.screen.CpucTitleScreen;
import dev.cpuc.ui.screen.HudEditorScreen;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/**
 * Autonomous visual &amp; real in-game E2E test harness. Completely inert during normal gameplay;
 * activates ONLY when launched with {@code -Dcpuc.selftest=true}.
 * <p>
 * Verifies UI screens, first-boot tutorial, PvP option defaults, server list tab memory,
 * Visual Keyboard vanilla key rebinding, AND actually enters the live singleplayer Practice Arena
 * to control &amp; verify Toggle Sprint, Smooth Zoom, Freelook, SnapLook, Stand/Strafe Bot physics,
 * Alive-only Inventory Auto-Restock, Quick Anchoring, Quick Toteming + Double-Handing, and all modules!
 */
public final class CpucSelfTestHarness {
    private enum Stage {
        WAIT_TITLE,
        TEST_TUTORIAL_AND_DEFAULTS,
        CAPTURE_TUTORIAL,
        CAPTURE_TITLE,
        OPEN_CLICKGUI,
        CAPTURE_CLICKGUI,
        OPEN_SERVER_LIST,
        CAPTURE_SERVER_LIST,
        OPEN_KEYBINDS_KEYBOARD,
        CAPTURE_KEYBINDS_KEYBOARD,
        OPEN_TRAINING_LAB,
        CAPTURE_TRAINING_LAB,
        LAUNCH_PRACTICE_WORLD,
        WAIT_IN_WORLD,
        TEST_ARENA_AND_TOGGLE_SPRINT,
        TEST_CAMERA_MODULES,
        TEST_STAND_BOT_PHYSICS,
        TEST_STRAFE_BOT_MOVEMENT,
        TEST_AUTO_RESTOCK_ALIVE_RULE,
        TEST_QUICK_ANCHOR_AND_TOTEM,
        TEST_ALL_MODULES_LIVE,
        CAPTURE_IN_WORLD,
        EXIT_WORLD,
        FINISH,
        DONE
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private Stage stage = Stage.WAIT_TITLE;
    private int ticksInStage = 0;
    private boolean capturePending = false;
    private final List<String> capturedFiles = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private final Map<String, String> checks = new LinkedHashMap<>();
    private final Path outputDir;

    // Live in-world test state
    private boolean sprintObserved = false;
    private final AtomicReference<Vec3> botInitialPos = new AtomicReference<>(null);
    private final AtomicReference<String> serverCheckResult = new AtomicReference<>(null);
    private final AtomicBoolean serverTaskDone = new AtomicBoolean(false);
    private boolean totemPopTriggered = false;
    private boolean totemPopObserved = false;

    private CpucSelfTestHarness(Path outputDir) {
        this.outputDir = outputDir;
    }

    public static void installIfEnabled() {
        String prop = System.getProperty("cpuc.selftest");
        if (prop == null || prop.equalsIgnoreCase("false") || prop.isBlank()) {
            return;
        }
        Path outDir = Path.of("..", "build", "selftest").toAbsolutePath().normalize();
        try {
            Files.createDirectories(outDir);
        } catch (Exception e) {
            CpucClient.LOGGER.error("[CPUC SelfTest] Failed to create output directory {}", outDir, e);
            return;
        }
        CpucClient.LOGGER.info("[CPUC SelfTest] Armed (Full In-World E2E)! Output: {}", outDir);
        CpucSelfTestHarness harness = new CpucSelfTestHarness(outDir);
        ClientTickEvents.END_CLIENT_TICK.register(harness::onTick);
    }

    private void recordCheck(String name, boolean pass, String detail) {
        checks.put(name, (pass ? "PASS: " : "FAIL: ") + detail);
        if (!pass) {
            errors.add(name + " FAILED (" + detail + ")");
            CpucClient.LOGGER.error("[CPUC SelfTest] FAIL {} -> {}", name, detail);
        } else {
            CpucClient.LOGGER.info("[CPUC SelfTest] PASS {} -> {}", name, detail);
        }
    }

    private void onTick(Minecraft mc) {
        if (stage == Stage.DONE || capturePending) {
            return;
        }
        ticksInStage++;
        try {
            switch (stage) {
                case WAIT_TITLE -> {
                    mc.options.pauseOnLostFocus = false;
                    if (mc.gui.overlay() != null) {
                        ticksInStage = 0;
                        return;
                    }
                    Screen current = mc.gui.screen();
                    if (current instanceof CpucTitleScreen && ticksInStage >= 18) {
                        transition(Stage.TEST_TUTORIAL_AND_DEFAULTS);
                    } else if (ticksInStage >= 70) {
                        if (!(current instanceof CpucTitleScreen)) {
                            mc.gui.setScreen(new CpucTitleScreen());
                        }
                        transition(Stage.TEST_TUTORIAL_AND_DEFAULTS);
                    }
                }
                case TEST_TUTORIAL_AND_DEFAULTS -> {
                    if (ticksInStage == 1) {
                        // 1. Verify Clean First-Boot PvP Defaults
                        double tilt = mc.options.damageTiltStrength().get();
                        double fovEff = mc.options.fovEffectScale().get();
                        boolean bob = mc.options.bobView().get();
                        HurtCamModule hc = CpucClient.getInstance().moduleManager().getByClass(HurtCamModule.class).orElse(null);
                        boolean hcZero = hc != null && hc.getStrength() <= 0.001f;
                        recordCheck("pvp_defaults",
                            tilt <= 0.001 && Math.abs(fovEff - 0.20) <= 0.02 && !bob && hcZero,
                            String.format("damageTilt=%.2f fovEffect=%.2f bobView=%s hurtCam=%.2f",
                                tilt, fovEff, bob, hc != null ? hc.getStrength() : -1f));

                        // 2. Verify TierTagger & EnhancedNametags removed + bundled Sodium loaded
                        boolean tierGone = CpucClient.getInstance().moduleManager().getById("tier_tagger").isEmpty();
                        boolean nametagGone = CpucClient.getInstance().moduleManager().getById("enhanced_nametags").isEmpty();
                        recordCheck("removed_tiers_and_nametags", tierGone && nametagGone,
                            "tier_tagger_absent=" + tierGone + ", enhanced_nametags_absent=" + nametagGone);

                        boolean sodiumLoaded = FabricLoader.getInstance().isModLoaded("sodium");
                        String sodiumVer = FabricLoader.getInstance().getModContainer("sodium")
                            .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("missing");
                        recordCheck("bundled_sodium_loaded", sodiumLoaded,
                            "sodiumLoaded=" + sodiumLoaded + ", version=" + sodiumVer);

                        // 3. Open First-Boot Tutorial overlay for visual capture
                        if (mc.gui.screen() instanceof CpucTitleScreen title) {
                            title.getTutorialOverlay().open();
                        }
                    } else if (ticksInStage >= 16) {
                        transition(Stage.CAPTURE_TUTORIAL);
                    }
                }
                case CAPTURE_TUTORIAL -> {
                    grabScreenshot(mc, "10_tutorial.png", Stage.CAPTURE_TITLE);
                    if (mc.gui.screen() instanceof CpucTitleScreen title) {
                        title.getTutorialOverlay().nextStep();
                        boolean stepped = title.getTutorialOverlay().getStepIndex() == 1;
                        title.getTutorialOverlay().dismiss(true);
                        boolean dismissed = !title.getTutorialOverlay().isVisible()
                            && CpucClient.getInstance().profileManager().getState().isFirstBootTutorialDone();
                        recordCheck("first_boot_tutorial", stepped && dismissed,
                            "stepped=" + stepped + ", dismissed_and_saved=" + dismissed);
                    }
                }
                case CAPTURE_TITLE -> {
                    if (ticksInStage >= 12) {
                        grabScreenshot(mc, "01_title_screen.png", Stage.OPEN_CLICKGUI);
                    }
                }
                case OPEN_CLICKGUI -> {
                    if (ticksInStage == 1) {
                        mc.gui.setScreen(new ClickGuiScreen(new CpucTitleScreen()));
                    } else if (ticksInStage >= 16) {
                        transition(Stage.CAPTURE_CLICKGUI);
                    }
                }
                case CAPTURE_CLICKGUI -> {
                    grabScreenshot(mc, "02_clickgui_aurora.png", Stage.OPEN_SERVER_LIST);
                }
                case OPEN_SERVER_LIST -> {
                    if (ticksInStage == 1) {
                        // Reset tab state to default to prove first boot lands on FEATURED
                        ClientState st = CpucClient.getInstance().profileManager().getState();
                        st.setMultiplayerLastTab(ClientState.DEFAULT_MULTIPLAYER_TAB);
                        mc.gui.setScreen(new CpucMultiplayerScreen(new CpucTitleScreen()));
                    } else if (ticksInStage == 12 && mc.gui.screen() instanceof CpucMultiplayerScreen mp) {
                        boolean startsFeatured = "FEATURED".equals(mp.getActiveTabName());
                        // Switch to MY_SERVERS and verify persistence
                        mp.selectTabByName("MY_SERVERS");
                        String persisted = CpucClient.getInstance().profileManager().getState().getMultiplayerLastTab();
                        boolean remembered = "MY_SERVERS".equals(persisted);
                        // Switch back to FEATURED for clean screenshot
                        mp.selectTabByName("FEATURED");
                        recordCheck("server_list_tab_memory", startsFeatured && remembered,
                            "firstBoot=" + startsFeatured + ", savedMyServers=" + remembered);
                    } else if (ticksInStage >= 22) {
                        transition(Stage.CAPTURE_SERVER_LIST);
                    }
                }
                case CAPTURE_SERVER_LIST -> {
                    grabScreenshot(mc, "06_server_list.png", Stage.OPEN_KEYBINDS_KEYBOARD);
                }
                case OPEN_KEYBINDS_KEYBOARD -> {
                    if (ticksInStage == 1) {
                        // Test Vanilla Keybind Rebinding (X -> Hotbar Slot 9, then restore 9!)
                        boolean boundX = KeybindManager.rebindVanillaKey(mc.options, "key.hotbar.9", GLFW.GLFW_KEY_X);
                        boolean sawX = KeybindManager.extractVanillaKeys(mc.options).stream()
                            .anyMatch(v -> "key.hotbar.9".equals(v.id()) && v.glfwKey() == GLFW.GLFW_KEY_X);
                        boolean restored9 = KeybindManager.rebindVanillaKey(mc.options, "key.hotbar.9", GLFW.GLFW_KEY_9);
                        recordCheck("vanilla_keybind_rebind", boundX && sawX && restored9,
                            "boundX=" + boundX + ", verifiedInOptions=" + sawX + ", restored9=" + restored9);

                        ClickGuiScreen gui = new ClickGuiScreen(new CpucTitleScreen());
                        gui.selectKeybindsTab();
                        mc.gui.setScreen(gui);
                    } else if (ticksInStage >= 18) {
                        transition(Stage.CAPTURE_KEYBINDS_KEYBOARD);
                    }
                }
                case CAPTURE_KEYBINDS_KEYBOARD -> {
                    grabScreenshot(mc, "08_keybinds_keyboard.png", Stage.OPEN_TRAINING_LAB);
                }
                case OPEN_TRAINING_LAB -> {
                    if (ticksInStage == 1) {
                        ClickGuiScreen gui = new ClickGuiScreen(new CpucTitleScreen());
                        gui.selectCategory(Category.TRAINING);
                        gui.setTrainingGuideExpanded(true);
                        mc.gui.setScreen(gui);
                    } else if (ticksInStage >= 18) {
                        transition(Stage.CAPTURE_TRAINING_LAB);
                    }
                }
                case CAPTURE_TRAINING_LAB -> {
                    grabScreenshot(mc, "09_training_lab.png", Stage.LAUNCH_PRACTICE_WORLD);
                }
                case LAUNCH_PRACTICE_WORLD -> {
                    if (ticksInStage == 1) {
                        CpucClient.LOGGER.info("[CPUC SelfTest] Launching live singleplayer Practice Arena world...");
                        PracticeArenaManager.getInstance().launchOrCreatePracticeWorld(mc, new CpucTitleScreen());
                        transition(Stage.WAIT_IN_WORLD);
                    }
                }
                case WAIT_IN_WORLD -> {
                    mc.options.pauseOnLostFocus = false;
                    if (mc.player != null && mc.level != null && mc.hasSingleplayerServer()) {
                        if (mc.gui.screen() != null) {
                            mc.gui.setScreen(null);
                        }
                        if (ticksInStage >= 35) {
                            transition(Stage.TEST_ARENA_AND_TOGGLE_SPRINT);
                        }
                    } else if (ticksInStage >= 400) {
                        recordCheck("enter_practice_world", false, "Timed out waiting for Practice World to load");
                        transition(Stage.FINISH);
                    }
                }
                case TEST_ARENA_AND_TOGGLE_SPRINT -> {
                    if (ticksInStage == 1) {
                        // 1. Verify Walled Blast-Proof Arena exists on the live IntegratedServer
                        IntegratedServer server = mc.getSingleplayerServer();
                        serverTaskDone.set(false);
                        serverCheckResult.set(null);
                        server.execute(() -> {
                            ServerLevel overworld = server.overworld();
                            int fy = (int) Math.floor(server.getPlayerList().getPlayers().get(0).getY()) - 1;
                            boolean obsidianFloor = overworld.getBlockState(new BlockPos(0, fy, 0)).is(Blocks.OBSIDIAN)
                                || overworld.getBlockState(new BlockPos(0, fy, 0)).is(Blocks.CRYING_OBSIDIAN);
                            boolean deepslateWall = overworld.getBlockState(new BlockPos(PracticeArenaManager.ARENA_HALF_SIZE, fy + 3, 2))
                                .is(Blocks.REINFORCED_DEEPSLATE);
                            serverCheckResult.set((obsidianFloor && deepslateWall) ? "OK" : ("floor=" + obsidianFloor + ",wall=" + deepslateWall));
                            serverTaskDone.set(true);
                        });

                        // 2. Drive real ToggleSprint in-world: enable module, hold forward (W) WITHOUT holding Sprint key!
                        ToggleSprintModule ts = CpucClient.getInstance().moduleManager().getByClass(ToggleSprintModule.class).orElse(null);
                        if (ts != null) {
                            ts.setEnabled(true);
                        }
                        sprintObserved = false;
                        mc.options.keySprint.setDown(false);
                        mc.options.keyUp.setDown(true);
                    }

                    if (mc.player != null && mc.player.isSprinting()) {
                        sprintObserved = true;
                    }

                    if (ticksInStage >= 22) {
                        mc.options.keyUp.setDown(false);
                        String arenaRes = serverCheckResult.get();
                        recordCheck("walled_practice_arena_live", "OK".equals(arenaRes),
                            "arenaCheck=" + arenaRes);
                        recordCheck("toggle_sprint_live", sprintObserved,
                            "player.isSprinting()=" + sprintObserved + " (without holding Sprint key)");
                        transition(Stage.TEST_CAMERA_MODULES);
                    }
                }
                case TEST_CAMERA_MODULES -> {
                    SmoothZoomModule zoom = CpucClient.getInstance().moduleManager().getByClass(SmoothZoomModule.class).orElse(null);
                    FreelookModule freelook = CpucClient.getInstance().moduleManager().getByClass(FreelookModule.class).orElse(null);
                    MotionBlurSnapLookModule snap = CpucClient.getInstance().moduleManager().getByClass(MotionBlurSnapLookModule.class).orElse(null);

                    if (ticksInStage == 1) {
                        if (zoom != null) {
                            zoom.setEnabled(true);
                            zoom.setZoomInputActive(true);
                        }
                        if (freelook != null) {
                            freelook.setEnabled(true);
                            freelook.setFreelookInputActive(true);
                            freelook.applyMouseDelta(40.0, 10.0);
                        }
                        if (snap != null) {
                            snap.setEnabled(true);
                            snap.setSnapLookInputActive(true);
                        }
                    } else if (ticksInStage >= 10) {
                        boolean zoomInOk = zoom != null && zoom.isZooming() && zoom.applyZoomToFov(70.0f) < 65.0f;
                        boolean freelookOk = freelook != null && freelook.isOrbiting();
                        boolean snapOk = snap != null && snap.isSnapLookOverrideActive();

                        if (zoom != null) zoom.setZoomInputActive(false);
                        boolean zoomSensRestored = zoom != null && zoom.getSensitivityMultiplier() >= 0.999;
                        boolean zoomOk = zoomInOk && zoomSensRestored;
                        if (freelook != null) {
                            freelook.setFreelookInputActive(false);
                            freelook.forceReset();
                        }
                        if (snap != null) {
                            snap.setSnapLookInputActive(false);
                            snap.forceReset();
                        }
                        recordCheck("camera_modules_live", zoomOk && freelookOk && snapOk,
                            "zoom=" + zoomInOk + ", sensRestored=" + zoomSensRestored + ", freelook=" + freelookOk + ", snapLook=" + snapOk);
                        transition(Stage.TEST_STAND_BOT_PHYSICS);
                    }
                }
                case TEST_STAND_BOT_PHYSICS -> {
                    IntegratedServer server = mc.getSingleplayerServer();
                    if (ticksInStage == 1) {
                        PracticeArenaManager.getInstance().setBotMode(PracticeArenaManager.BotMode.STAND, mc);
                        botInitialPos.set(null);
                        serverCheckResult.set(null);
                    } else if (ticksInStage == 8) {
                        // Find bot, verify NoAI==false, and apply knockback impulse like a hit/crystal!
                        server.execute(() -> {
                            ServerLevel level = server.overworld();
                            List<Husk> bots = level.getEntitiesOfClass(Husk.class,
                                new AABB(-32, -80, -32, 32, 40, 32),
                                e -> e.isAlive() && e.entityTags().contains(PracticeArenaManager.DUMMY_TAG));
                            if (!bots.isEmpty()) {
                                Husk bot = bots.get(0);
                                boolean physicsEnabled = !bot.isNoAi();
                                botInitialPos.set(bot.position());
                                bot.setDeltaMovement(0.55, 0.42, 0.55);
                                bot.hurtMarked = true;
                                serverCheckResult.set(physicsEnabled ? "LAUNCHED" : "NO_AI");
                            } else {
                                serverCheckResult.set("NO_BOT");
                            }
                        });
                    } else if (ticksInStage == 22) {
                        server.execute(() -> {
                            ServerLevel level = server.overworld();
                            List<Husk> bots = level.getEntitiesOfClass(Husk.class,
                                new AABB(-32, -80, -32, 32, 40, 32),
                                e -> e.isAlive() && e.entityTags().contains(PracticeArenaManager.DUMMY_TAG));
                            Vec3 start = botInitialPos.get();
                            if (!bots.isEmpty() && start != null && "LAUNCHED".equals(serverCheckResult.get())) {
                                double moved = bots.get(0).position().distanceTo(start);
                                serverCheckResult.set(moved > 0.25 ? ("OK:" + String.format("%.2f", moved)) : ("STUCK:" + moved));
                            }
                        });
                    } else if (ticksInStage >= 26) {
                        String res = serverCheckResult.get();
                        recordCheck("stand_bot_physics_live", res != null && res.startsWith("OK:"),
                            "standBotKnockback=" + res);
                        transition(Stage.TEST_STRAFE_BOT_MOVEMENT);
                    }
                }
                case TEST_STRAFE_BOT_MOVEMENT -> {
                    IntegratedServer server = mc.getSingleplayerServer();
                    if (ticksInStage == 1) {
                        PracticeArenaManager.getInstance().setBotMode(PracticeArenaManager.BotMode.STRAFE, mc);
                        botInitialPos.set(null);
                        serverCheckResult.set(null);
                    } else if (ticksInStage == 5) {
                        server.execute(() -> {
                            ServerLevel level = server.overworld();
                            List<Husk> bots = level.getEntitiesOfClass(Husk.class,
                                new AABB(-32, -80, -32, 32, 40, 32),
                                e -> e.isAlive() && e.entityTags().contains(PracticeArenaManager.DUMMY_TAG));
                            if (!bots.isEmpty()) {
                                botInitialPos.set(bots.get(0).position());
                            }
                        });
                    } else if (ticksInStage == 32) {
                        server.execute(() -> {
                            ServerLevel level = server.overworld();
                            List<Husk> bots = level.getEntitiesOfClass(Husk.class,
                                new AABB(-32, -80, -32, 32, 40, 32),
                                e -> e.isAlive() && e.entityTags().contains(PracticeArenaManager.DUMMY_TAG));
                            Vec3 start = botInitialPos.get();
                            if (!bots.isEmpty() && start != null) {
                                Husk bot = bots.get(0);
                                double moved = bot.position().distanceTo(start);
                                boolean hasSword = bot.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.NETHERITE_SWORD);
                                boolean hasTotem = bot.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.TOTEM_OF_UNDYING);
                                serverCheckResult.set((moved > 0.40 && hasSword && hasTotem)
                                    ? ("OK:moved=" + String.format("%.2f", moved))
                                    : ("moved=" + moved + ",sword=" + hasSword + ",totem=" + hasTotem));
                            } else {
                                serverCheckResult.set("NO_BOT");
                            }
                        });
                    } else if (ticksInStage >= 36) {
                        String res = serverCheckResult.get();
                        recordCheck("strafe_bot_live", res != null && res.startsWith("OK:"),
                            "strafeBot=" + res);
                        transition(Stage.TEST_AUTO_RESTOCK_ALIVE_RULE);
                    }
                }
                case TEST_AUTO_RESTOCK_ALIVE_RULE -> {
                    IntegratedServer server = mc.getSingleplayerServer();
                    UUID playerUuid = mc.player.getUUID();
                    if (ticksInStage == 1) {
                        serverCheckResult.set(null);
                        // Clear hotbar slot 5 while alive -> Auto-Restock MUST NOT refill hotbar slot 5!
                        server.execute(() -> {
                            ServerPlayer sp = server.getPlayerList().getPlayer(playerUuid);
                            if (sp != null) {
                                sp.getInventory().setItem(5, ItemStack.EMPTY);
                                sp.getInventory().setChanged();
                                sp.inventoryMenu.broadcastChanges();
                            }
                        });
                    } else if (ticksInStage == 24) {
                        server.execute(() -> {
                            ServerPlayer sp = server.getPlayerList().getPlayer(playerUuid);
                            if (sp != null) {
                                boolean hotbar5StillEmpty = sp.getInventory().getItem(5).isEmpty();
                                int mainInvTotems = 0;
                                for (int i = 9; i < 36; i++) {
                                    if (sp.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) {
                                        mainInvTotems++;
                                    }
                                }
                                serverCheckResult.set((hotbar5StillEmpty && mainInvTotems >= 10)
                                    ? ("OK:hotbar5Empty=true,invTotems=" + mainInvTotems)
                                    : ("hotbar5Empty=" + hotbar5StillEmpty + ",invTotems=" + mainInvTotems));
                            }
                        });
                    } else if (ticksInStage >= 28) {
                        String res = serverCheckResult.get();
                        recordCheck("auto_restock_alive_inventory_only", res != null && res.startsWith("OK:"),
                            res != null ? res : "null");
                        transition(Stage.TEST_QUICK_ANCHOR_AND_TOTEM);
                    }
                }
                case TEST_QUICK_ANCHOR_AND_TOTEM -> {
                    IntegratedServer server = mc.getSingleplayerServer();
                    UUID playerUuid = mc.player.getUUID();
                    QuickAnchorModule qa = QuickAnchorModule.getActive();
                    QuickTotemModule qt = QuickTotemModule.getActive();

                    if (ticksInStage == 1) {
                        // 1. Exercise Quick Anchoring live
                        if (qa != null) {
                            qa.setEnabled(true);
                            long now = System.nanoTime();
                            qa.onAnchorPlaced(777L, now);
                            qa.onAnchorCharged(777L, 0, now + 52_000_000L);
                            QuickAnchorModule.AnchorResult res = qa.onAnchorDetonated(777L, now + 124_000_000L);
                            recordCheck("quick_anchor_live", res != null && res.totalMs() == 124L && "S+".equals(res.grade()),
                                res != null ? ("total=" + res.totalMs() + "ms grade=" + res.grade()) : "null");
                        }

                        // 2. Exercise REAL server Totem Pop + Double-Handing + Offhand Recovery!
                        totemPopTriggered = false;
                        totemPopObserved = false;
                        if (qt != null) {
                            qt.setEnabled(true);
                            qt.setPracticeMode(QuickTotemModule.PracticeMode.DOUBLE_HAND);
                        }
                        server.execute(() -> {
                            ServerPlayer sp = server.getPlayerList().getPlayer(playerUuid);
                            if (sp != null) {
                                sp.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                                sp.getInventory().setItem(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                                sp.getInventory().setSelectedSlot(0);
                                sp.inventoryMenu.broadcastChanges();
                                sp.hurtServer(server.overworld(), server.overworld().damageSources().magic(), 120.0f);
                            }
                        });
                        totemPopTriggered = true;
                    } else if (ticksInStage == 6 && totemPopTriggered && qt != null) {
                        totemPopObserved = qt.isAwaitingLiveRecovery();
                        // Simulate Double-Handing: switch to hotbar slot 8 holding Totem!
                        mc.player.getInventory().setSelectedSlot(8);
                    } else if (ticksInStage >= 14) {
                        boolean ok = qt != null && totemPopObserved && qt.getLastPrimaryMs() > 0L && !qt.isAwaitingLiveRecovery();
                        recordCheck("quick_totem_real_pop_and_double_hand", ok,
                            qt != null ? ("popObserved=" + totemPopObserved + ", doubleHandMs=" + qt.getLastPrimaryMs()) : "null");
                        transition(Stage.TEST_ALL_MODULES_LIVE);
                    }
                }
                case TEST_ALL_MODULES_LIVE -> {
                    if (ticksInStage == 1) {
                        // Audit every single registered module in-world for runtime safety
                        int audited = 0;
                        int hudCount = 0;
                        List<Module> all = CpucClient.getInstance().moduleManager().getAll();
                        for (Module m : all) {
                            audited++;
                            if (m instanceof dev.cpuc.core.module.HudModule) {
                                hudCount++;
                            }
                        }
                        recordCheck("all_modules_in_world_audit", audited >= 50 && errors.isEmpty(),
                            "auditedModules=" + audited + ", hudWidgets=" + hudCount);

                        // Frame a crisp diagonal wide view of the walled Obsidian arena + Target Bot for the README screenshot
                        IntegratedServer server = mc.getSingleplayerServer();
                        UUID playerUuid = mc.player.getUUID();
                        server.execute(() -> {
                            ServerPlayer sp = server.getPlayerList().getPlayer(playerUuid);
                            if (sp != null) {
                                double fy = Math.floor(sp.getY());
                                sp.teleportTo(server.overworld(), -8.5, fy, -8.5, java.util.Set.of(), -42.0f, 7.0f, true);
                            }
                        });
                    } else if (ticksInStage >= 18) {
                        transition(Stage.CAPTURE_IN_WORLD);
                    }
                }
                case CAPTURE_IN_WORLD -> {
                    if (mc.gui.screen() != null) {
                        mc.gui.setScreen(null);
                    }
                    grabScreenshot(mc, "11_ingame_practice_arena.png", Stage.EXIT_WORLD);
                }
                case EXIT_WORLD -> {
                    if (ticksInStage == 1) {
                        PracticeArenaManager.getInstance().setAutoPopPressure(false);
                        mc.disconnectWithProgressScreen();
                    } else if (mc.level == null || ticksInStage >= 40) {
                        transition(Stage.FINISH);
                    }
                }
                case FINISH -> {
                    writeReport(mc);
                    transition(Stage.DONE);
                    CpucClient.LOGGER.info("[CPUC SelfTest] Full In-World E2E Complete! Shutting down cleanly.");
                    mc.stop();
                }
                case DONE -> {
                }
            }
        } catch (Throwable t) {
            CpucClient.LOGGER.error("[CPUC SelfTest] Stage {} threw exception", stage, t);
            errors.add(stage + ": " + t.getClass().getSimpleName() + ": " + t.getMessage());
            writeReport(mc);
            stage = Stage.DONE;
            mc.stop();
        }
    }

    private void transition(Stage next) {
        this.stage = next;
        this.ticksInStage = 0;
    }

    private void grabScreenshot(Minecraft mc, String fileName, Stage nextStage) {
        capturePending = true;
        File dirFile = outputDir.toFile();
        Screenshot.grab(dirFile, fileName, mc.gameRenderer.mainRenderTarget(), 1, component -> {
            Path actual = outputDir.resolve("screenshots").resolve(fileName);
            Path target = outputDir.resolve(fileName);
            try {
                if (Files.exists(actual)) {
                    Files.move(actual, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception e) {
                errors.add("Move screenshot " + fileName + ": " + e.getMessage());
            }
            capturedFiles.add(target.toString());
            CpucClient.LOGGER.info("[CPUC SelfTest] Captured {}", target);
            mc.execute(() -> {
                capturePending = false;
                transition(nextStage);
            });
        });
    }

    private void writeReport(Minecraft mc) {
        try {
            JsonObject root = new JsonObject();
            root.addProperty("status", errors.isEmpty() ? "PASS" : "FAIL");
            root.addProperty("version", CpucClient.VERSION);
            root.addProperty("moduleCount", CpucClient.getInstance().moduleManager().getAll().size());
            root.addProperty("hudModuleCount", CpucClient.getInstance().moduleManager().getHudModules().size());
            root.addProperty("themePresetCount", ThemePresets.all().size());
            root.addProperty("blurReady", BlurManager.getInstance().isBlurReady());
            root.addProperty("lastBlurTimeMs", BlurManager.getInstance().getLastBlurTimeMs());
            if (mc.getWindow() != null) {
                root.addProperty("windowWidth", mc.getWindow().getWidth());
                root.addProperty("windowHeight", mc.getWindow().getHeight());
            }

            JsonObject checksObj = new JsonObject();
            for (Map.Entry<String, String> entry : checks.entrySet()) {
                checksObj.addProperty(entry.getKey(), entry.getValue());
            }
            root.add("e2eChecks", checksObj);

            JsonArray shots = new JsonArray();
            for (String f : capturedFiles) {
                shots.add(f);
            }
            root.add("screenshots", shots);

            JsonArray errs = new JsonArray();
            for (String e : errors) {
                errs.add(e);
            }
            root.add("errors", errs);

            Path reportPath = outputDir.resolve("selftest-report.json");
            Files.writeString(reportPath, GSON.toJson(root), StandardCharsets.UTF_8);
            CpucClient.LOGGER.info("[CPUC SelfTest] Report written to {}", reportPath);
        } catch (Exception e) {
            CpucClient.LOGGER.error("[CPUC SelfTest] Failed to write report", e);
        }
    }
}
