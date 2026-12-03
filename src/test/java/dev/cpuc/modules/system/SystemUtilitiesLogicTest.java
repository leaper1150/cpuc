package dev.cpuc.modules.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pure-Java unit tests for {@link ServerListEnhancerModule} persistence/filtering
 * and {@link PackOrganizerModule} nested subfolder scanning.
 */
final class SystemUtilitiesLogicTest {
    @TempDir
    Path tempDir;

    @Test
    void serverListEnhancerPersistsFavoritesFoldersAndDirectConnectHistory() {
        ServerListEnhancerModule module = new ServerListEnhancerModule();
        module.initializeStorage(tempDir);

        assertTrue(module.toggleFavorite("play.cpvp.gg"));
        assertTrue(module.isFavorite("PLAY.CPVP.GG"));

        String firstFolder = module.cycleFolderForServer("play.cpvp.gg");
        assertEquals("PvP", firstFolder);
        assertTrue(module.matchesFilter("Crystal Arena", "play.cpvp.gg", "PvP", "crystal"));
        assertFalse(module.matchesFilter("Crystal Arena", "play.cpvp.gg", "SMP", ""));
        assertTrue(module.matchesFilter("Crystal Arena", "play.cpvp.gg", ServerListEnhancerModule.FILTER_FAVORITES, ""));

        module.recordJoin("mc.example.net", "Example");
        module.recordJoin("play.cpvp.gg", "CPvP");
        assertEquals(2, module.getDirectConnectHistory().size());
        assertEquals("play.cpvp.gg", module.getDirectConnectHistory().get(0).ip());

        // Reload in a brand new module instance to verify JSON round-trip
        ServerListEnhancerModule reloaded = new ServerListEnhancerModule();
        reloaded.initializeStorage(tempDir);
        assertTrue(reloaded.isFavorite("play.cpvp.gg"));
        assertEquals("PvP", reloaded.getFolder("play.cpvp.gg"));
        assertEquals(2, reloaded.getDirectConnectHistory().size());
        assertEquals("play.cpvp.gg", reloaded.getDirectConnectHistory().get(0).ip());

        reloaded.removeHistoryEntry("play.cpvp.gg");
        assertEquals(1, reloaded.getDirectConnectHistory().size());
    }

    @Test
    void packOrganizerDetectsNestedSubfolderPacksAndExtractsTags() throws Exception {
        Path packRoot = tempDir.resolve("resourcepacks");
        Path pvpDir = packRoot.resolve("pvp");
        Path dirPack = packRoot.resolve("crystal/16xPack");
        Files.createDirectories(pvpDir);
        Files.createDirectories(dirPack);
        Files.write(pvpDir.resolve("LowFire.zip"), new byte[]{0x50, 0x4B, 0x05, 0x06});
        Files.writeString(dirPack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":46,\"description\":\"test\"}}", StandardCharsets.UTF_8);

        PackOrganizerModule organizer = new PackOrganizerModule();
        organizer.scanSubfolders(packRoot);

        assertEquals(2, organizer.getNestedPackCount());
        assertTrue(organizer.getDetectedSubfolders().contains("pvp"));
        assertTrue(organizer.getDetectedSubfolders().contains("crystal"));
        assertEquals("pvp", organizer.resolveSubfolderTag("file/LowFire.zip", "LowFire"));
        assertEquals("pvp", organizer.resolveSubfolderTag("file/pvp/Custom.zip", "Custom"));
        assertEquals("crystal", organizer.resolveSubfolderTag("file/16xPack", "16xPack"));
        assertEquals("", PackOrganizerModule.extractSubfolderFromRelPath("file/TopLevel.zip"));
    }
}
