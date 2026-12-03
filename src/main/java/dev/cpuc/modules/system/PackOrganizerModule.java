package dev.cpuc.modules.system;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import net.minecraft.client.gui.screens.packs.PackSelectionModel;

/**
 * Upgrades Minecraft 26.2's {@code PackSelectionScreen} with live search controls,
 * automatic subfolder tag detection and badges for nested directories under {@code resourcepacks/},
 * and 1-click Move-to-Top / Move-to-Bottom pack ordering buttons.
 */
public final class PackOrganizerModule extends Module {
    public static final String ID = "pack_organizer";
    public static final String SUBFOLDER_ALL = "";

    private static volatile PackOrganizerModule instance;

    public final BoolSetting showOrganizerBar = boolSetting(
        "show_organizer_bar", "Organizer Bar",
        "Display the frosted-glass quick-order and subfolder filter bar on the Resource Packs screen.",
        true
    );
    public final BoolSetting showSubfolderBadges = boolSetting(
        "show_subfolder_badges", "Subfolder Tag Badges",
        "Render subfolder tag pills on resource packs located inside nested subdirectories.",
        true
    );
    public final BoolSetting showQuickOrderButtons = boolSetting(
        "show_quick_order_buttons", "Move Top / Bottom Buttons",
        "Show 1-click Move to Top and Move to Bottom buttons for selected resource packs.",
        true
    );

    private final Map<String, String> packToSubfolder = new ConcurrentHashMap<>();
    private volatile List<String> detectedSubfolders = List.of();
    private volatile String activeSubfolderFilter = SUBFOLDER_ALL;
    private volatile int nestedPackCount = 0;

    public PackOrganizerModule() {
        super(
            ID,
            "Resource Pack Organizer",
            "Instant pack search, nested subfolder tag badges, and 1-click Move-to-Top / Move-to-Bottom ordering.",
            Category.SYSTEM,
            true
        );
        instance = this;
    }

    public static PackOrganizerModule getInstance() {
        return instance;
    }

    /**
     * Scans {@code packDir} recursively (up to depth 3) to discover packs organized inside
     * nested subdirectories and index their subfolder badge tags.
     */
    public void scanSubfolders(Path packDir) {
        packToSubfolder.clear();
        if (packDir == null || !Files.isDirectory(packDir)) {
            detectedSubfolders = List.of();
            nestedPackCount = 0;
            return;
        }
        Set<String> folders = new LinkedHashSet<>();
        int count = 0;

        try (Stream<Path> topDirs = Files.list(packDir)) {
            List<Path> children = topDirs.toList();
            for (Path child : children) {
                if (!Files.isDirectory(child)) {
                    continue;
                }
                // If this directory itself contains pack.mcmeta, it's a root-level folder pack, not a category folder
                if (Files.exists(child.resolve("pack.mcmeta"))) {
                    continue;
                }
                String folderName = child.getFileName().toString();
                if (folderName.startsWith(".")) {
                    continue;
                }
                boolean hasPackInside = false;
                try (Stream<Path> nested = Files.walk(child, 2)) {
                    for (Path candidate : nested.toList()) {
                        if (candidate.equals(child)) {
                            continue;
                        }
                        String fileName = candidate.getFileName().toString();
                        boolean isZipPack = Files.isRegularFile(candidate)
                            && fileName.toLowerCase(Locale.ROOT).endsWith(".zip");
                        boolean isDirPack = Files.isDirectory(candidate)
                            && Files.exists(candidate.resolve("pack.mcmeta"));
                        if (isZipPack || isDirPack) {
                            hasPackInside = true;
                            count++;
                            Path rel = packDir.relativize(candidate);
                            String relUnix = rel.toString().replace('\\', '/');
                            String subTag = extractSubfolderFromRelPath(relUnix);
                            if (!subTag.isEmpty()) {
                                folders.add(subTag);
                                indexKey(fileName, subTag);
                                indexKey("file/" + fileName, subTag);
                                indexKey("file/" + relUnix, subTag);
                                if (isZipPack && fileName.length() > 4) {
                                    indexKey(fileName.substring(0, fileName.length() - 4), subTag);
                                }
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // Skip unreadable subfolder
                }
                if (hasPackInside) {
                    folders.add(folderName);
                }
            }
        } catch (IOException e) {
            CpucClient.LOGGER.debug("[CPUC] Could not scan resourcepacks subdirectories", e);
        }

        List<String> sorted = new ArrayList<>(folders);
        Collections.sort(sorted, String.CASE_INSENSITIVE_ORDER);
        detectedSubfolders = List.copyOf(sorted);
        nestedPackCount = count;

        if (!activeSubfolderFilter.isEmpty() && !sorted.contains(activeSubfolderFilter)) {
            activeSubfolderFilter = SUBFOLDER_ALL;
        }
    }

    private void indexKey(String key, String tag) {
        if (key != null && !key.isBlank()) {
            packToSubfolder.put(key.toLowerCase(Locale.ROOT), tag);
        }
    }

    public static String extractSubfolderFromRelPath(String relativeUnixPath) {
        if (relativeUnixPath == null || relativeUnixPath.isBlank()) {
            return "";
        }
        String clean = relativeUnixPath.replace('\\', '/');
        if (clean.startsWith("file/")) {
            clean = clean.substring(5);
        }
        int lastSlash = clean.lastIndexOf('/');
        if (lastSlash <= 0) {
            return "";
        }
        return clean.substring(0, lastSlash);
    }

    /**
     * Resolves a subfolder badge tag for a pack from either its pack ID path segments
     * (e.g., {@code file/pvp/16x.zip} -> {@code pvp}) or the scanned directory index.
     */
    public String resolveSubfolderTag(String packId, String title) {
        if (packId != null) {
            String fromId = extractSubfolderFromRelPath(packId);
            if (!fromId.isEmpty()) {
                return fromId;
            }
            String hit = packToSubfolder.get(packId.toLowerCase(Locale.ROOT));
            if (hit != null) {
                return hit;
            }
        }
        if (title != null && !title.isBlank()) {
            String hit = packToSubfolder.get(title.trim().toLowerCase(Locale.ROOT));
            if (hit != null) {
                return hit;
            }
        }
        return "";
    }

    public List<String> getDetectedSubfolders() {
        return detectedSubfolders;
    }

    public int getNestedPackCount() {
        return nestedPackCount;
    }

    public String getActiveSubfolderFilter() {
        return activeSubfolderFilter;
    }

    public void setActiveSubfolderFilter(String subfolder) {
        this.activeSubfolderFilter = subfolder == null ? SUBFOLDER_ALL : subfolder;
    }

    public boolean matchesSubfolderFilter(PackSelectionModel.Entry entry) {
        String filter = activeSubfolderFilter;
        if (filter == null || filter.isEmpty()) {
            return true;
        }
        if (entry == null) {
            return false;
        }
        String tag = resolveSubfolderTag(entry.getId(), entry.getTitle() != null ? entry.getTitle().getString() : "");
        return filter.equalsIgnoreCase(tag) || tag.toLowerCase(Locale.ROOT).startsWith(filter.toLowerCase(Locale.ROOT) + "/");
    }

    /**
     * Moves a selected pack entry cleanly to the top of the non-fixed selected pack order.
     */
    public static boolean movePackToTop(PackSelectionModel.Entry entry) {
        if (entry == null || !entry.isSelected() || !entry.canMoveUp()) {
            return false;
        }
        int guard = 0;
        while (entry.canMoveUp() && guard++ < 256) {
            entry.moveUp();
        }
        return guard > 0;
    }

    /**
     * Moves a selected pack entry cleanly to the bottom of the non-fixed selected pack order.
     */
    public static boolean movePackToBottom(PackSelectionModel.Entry entry) {
        if (entry == null || !entry.isSelected() || !entry.canMoveDown()) {
            return false;
        }
        int guard = 0;
        while (entry.canMoveDown() && guard++ < 256) {
            entry.moveDown();
        }
        return guard > 0;
    }
}
