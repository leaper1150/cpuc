package dev.cpuc.modules.system;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;

/**
 * Upgrades Minecraft 26.2's Multiplayer Screen with multi-threaded parallel ping refresh,
 * custom server folders &amp; favorites, instant search filtering, and a 1-click Direct-Connect
 * History panel persisted at {@code config/cpuc/server_enhancer.json}.
 */
public final class ServerListEnhancerModule extends Module {
    public static final String ID = "server_list_enhancer";
    public static final String FILTER_ALL = "__ALL__";
    public static final String FILTER_FAVORITES = "__FAVORITES__";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static volatile ServerListEnhancerModule instance;

    public record DirectConnectEntry(String ip, String name, long lastJoinedMs) {
    }

    public record FeaturedServer(String name, String ip, String tag, String description) {
    }

    public static final List<FeaturedServer> FEATURED_SERVERS = List.of(
        new FeaturedServer(
            "PvPHQ",
            "play.pvphq.com",
            "CRYSTAL // RANKED",
            "Competitive Crystal & ranked PvP network with PvPHQ Tiers."
        ),
        new FeaturedServer(
            "Hypixel",
            "mc.hypixel.net",
            "MINIGAMES // DUELS",
            "Largest Minecraft minigames, BedWars, SkyWars & Duels network."
        ),
        new FeaturedServer(
            "MCPvP Club",
            "mcpvp.club",
            "CRYSTAL // PRACTICE",
            "High-tick competitive Crystal, Sword & Pot PvP practice."
        ),
        new FeaturedServer(
            "PvP Legacy",
            "play.pvplegacy.net",
            "1.21+ // KIT PVP",
            "Modern Crystal & custom-kit competitive PvP duels."
        ),
        new FeaturedServer(
            "Minemen Club",
            "minemen.club",
            "COMPETITIVE // PRACTICE",
            "Low-latency competitive practice duels and tournaments."
        ),
        new FeaturedServer(
            "Hoplite",
            "hoplite.gg",
            "BATTLE ROYALE // PVP",
            "Competitive Minecraft Battle Royale & PvP events."
        )
    );

    public final BoolSetting customMultiplayerScreen = boolSetting(
        "custom_multiplayer_screen", "Custom Multiplayer Screen",
        "Use CPUC's full frosted-glass Multiplayer screen instead of vanilla.",
        true
    );
    public final BoolSetting seedFeaturedServers = boolSetting(
        "seed_featured_servers", "Pre-Populate PvP Servers",
        "Pre-populate PvPHQ, Hypixel & top PvP servers when your server list is empty.",
        true
    );
    public final BoolSetting showFilterBar = boolSetting(
        "show_filter_bar", "Frosted Filter Bar",
        "Legacy toggle kept for profile compatibility (superseded by Custom Multiplayer Screen).",
        true
    );
    public final BoolSetting fastParallelPing = boolSetting(
        "fast_parallel_ping", "Fast Parallel Ping",
        "Enable concurrent multi-threaded server pinging via the Fast Ping button.",
        true
    );
    public final BoolSetting directConnectHistory = boolSetting(
        "direct_connect_history", "Direct-Connect History",
        "Remember joined server IPs and offer a 1-click reconnect dropdown.",
        true
    );
    public final NumberSetting maxHistoryEntries = numberSetting(
        "max_history_entries", "Max History Entries",
        "Maximum number of recent servers retained in Direct-Connect History.",
        12, 4, 30, 1, ""
    );

    private final Set<String> favorites = Collections.synchronizedSet(new LinkedHashSet<>());
    private final List<String> folders = Collections.synchronizedList(new ArrayList<>(List.of("PvP", "SMP", "Practice")));
    private final Map<String, String> serverFolders = Collections.synchronizedMap(new LinkedHashMap<>());
    private final List<DirectConnectEntry> history = Collections.synchronizedList(new ArrayList<>());

    private Path dataFile;
    private volatile String activeFilter = FILTER_ALL;
    private volatile String activeSearch = "";

    public ServerListEnhancerModule() {
        super(
            ID,
            "Server List Enhancer",
            "Parallel multi-threaded ping refresh, custom folders, favorites, search filter, and Direct-Connect history.",
            Category.SYSTEM,
            true
        );
        instance = this;
    }

    public static ServerListEnhancerModule getInstance() {
        return instance;
    }

    public void initializeStorage(Path configDir) {
        if (configDir == null) {
            return;
        }
        this.dataFile = configDir.resolve("server_enhancer.json");
        load();
    }

    public synchronized void load() {
        if (dataFile == null || !Files.exists(dataFile)) {
            return;
        }
        try {
            String raw = Files.readString(dataFile, StandardCharsets.UTF_8);
            JsonElement elem = JsonParser.parseString(raw);
            if (!elem.isJsonObject()) {
                return;
            }
            JsonObject root = elem.getAsJsonObject();

            favorites.clear();
            JsonArray favArr = root.getAsJsonArray("favorites");
            if (favArr != null) {
                for (JsonElement e : favArr) {
                    String ip = normalizeIp(e.getAsString());
                    if (!ip.isEmpty()) {
                        favorites.add(ip);
                    }
                }
            }

            JsonArray folderArr = root.getAsJsonArray("folders");
            if (folderArr != null && !folderArr.isEmpty()) {
                folders.clear();
                for (JsonElement e : folderArr) {
                    String f = e.getAsString().trim();
                    if (!f.isEmpty() && !folders.contains(f)) {
                        folders.add(f);
                    }
                }
            }

            serverFolders.clear();
            JsonObject mapObj = root.getAsJsonObject("serverFolders");
            if (mapObj != null) {
                for (Map.Entry<String, JsonElement> entry : mapObj.entrySet()) {
                    String ip = normalizeIp(entry.getKey());
                    String folder = entry.getValue().getAsString().trim();
                    if (!ip.isEmpty() && !folder.isEmpty()) {
                        serverFolders.put(ip, folder);
                    }
                }
            }

            history.clear();
            JsonArray histArr = root.getAsJsonArray("directConnectHistory");
            if (histArr != null) {
                for (JsonElement e : histArr) {
                    if (!e.isJsonObject()) {
                        continue;
                    }
                    JsonObject obj = e.getAsJsonObject();
                    String ip = obj.has("ip") ? obj.get("ip").getAsString().trim() : "";
                    String name = obj.has("name") ? obj.get("name").getAsString() : ip;
                    long ts = obj.has("lastJoinedMs") ? obj.get("lastJoinedMs").getAsLong() : 0L;
                    if (!ip.isEmpty()) {
                        history.add(new DirectConnectEntry(ip, name, ts));
                    }
                }
            }
        } catch (Exception e) {
            CpucClient.LOGGER.warn("[CPUC] Failed to load server_enhancer.json; using defaults", e);
        }
    }

    public synchronized void save() {
        if (dataFile == null) {
            return;
        }
        try {
            Path parent = dataFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            JsonObject root = new JsonObject();
            root.addProperty("schemaVersion", 1);

            JsonArray favArr = new JsonArray();
            synchronized (favorites) {
                for (String ip : favorites) {
                    favArr.add(ip);
                }
            }
            root.add("favorites", favArr);

            JsonArray folderArr = new JsonArray();
            synchronized (folders) {
                for (String f : folders) {
                    folderArr.add(f);
                }
            }
            root.add("folders", folderArr);

            JsonObject mapObj = new JsonObject();
            synchronized (serverFolders) {
                for (Map.Entry<String, String> e : serverFolders.entrySet()) {
                    mapObj.addProperty(e.getKey(), e.getValue());
                }
            }
            root.add("serverFolders", mapObj);

            JsonArray histArr = new JsonArray();
            synchronized (history) {
                for (DirectConnectEntry entry : history) {
                    JsonObject obj = new JsonObject();
                    obj.addProperty("ip", entry.ip());
                    obj.addProperty("name", entry.name());
                    obj.addProperty("lastJoinedMs", entry.lastJoinedMs());
                    histArr.add(obj);
                }
            }
            root.add("directConnectHistory", histArr);

            Files.writeString(dataFile, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            CpucClient.LOGGER.warn("[CPUC] Failed to persist server_enhancer.json", e);
        }
    }

    public static List<FeaturedServer> getFeaturedServers() {
        return FEATURED_SERVERS;
    }

    public static FeaturedServer findFeaturedByIp(String ip) {
        String norm = normalizeIp(ip);
        if (norm.isEmpty()) {
            return null;
        }
        for (FeaturedServer server : FEATURED_SERVERS) {
            if (normalizeIp(server.ip()).equals(norm)) {
                return server;
            }
        }
        return null;
    }

    /**
     * Pre-populates CPUC's curated competitive PvP servers only when {@link #seedFeaturedServers}
     * is enabled and the player's server list is completely empty. Never overwrites existing servers.
     */
    public boolean seedDefaultServersIfEmpty(ServerList list) {
        if (list == null || !seedFeaturedServers.isEnabled() || list.size() > 0) {
            return false;
        }
        for (FeaturedServer featured : FEATURED_SERVERS) {
            list.add(new ServerData(featured.name(), featured.ip(), ServerData.Type.OTHER), false);
        }
        list.save();
        return true;
    }

    public static String normalizeIp(String ip) {
        return ip == null ? "" : ip.trim().toLowerCase(Locale.ROOT);
    }

    public boolean isFavorite(String ip) {
        return favorites.contains(normalizeIp(ip));
    }

    public boolean toggleFavorite(String ip) {
        String key = normalizeIp(ip);
        if (key.isEmpty()) {
            return false;
        }
        boolean nowFav;
        synchronized (favorites) {
            if (favorites.contains(key)) {
                favorites.remove(key);
                nowFav = false;
            } else {
                favorites.add(key);
                nowFav = true;
            }
        }
        save();
        return nowFav;
    }

    public List<String> getFolders() {
        synchronized (folders) {
            return List.copyOf(folders);
        }
    }

    public void addFolder(String name) {
        if (name == null) {
            return;
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.length() > 16) {
            return;
        }
        synchronized (folders) {
            if (!folders.contains(trimmed)) {
                folders.add(trimmed);
            }
        }
        save();
    }

    public String getFolder(String ip) {
        return serverFolders.getOrDefault(normalizeIp(ip), "");
    }

    public String cycleFolderForServer(String ip) {
        String key = normalizeIp(ip);
        if (key.isEmpty()) {
            return "";
        }
        List<String> list = getFolders();
        if (list.isEmpty()) {
            return "";
        }
        String current = serverFolders.getOrDefault(key, "");
        String next;
        if (current.isEmpty()) {
            next = list.get(0);
        } else {
            int idx = list.indexOf(current);
            if (idx < 0 || idx + 1 >= list.size()) {
                next = "";
            } else {
                next = list.get(idx + 1);
            }
        }
        if (next.isEmpty()) {
            serverFolders.remove(key);
        } else {
            serverFolders.put(key, next);
        }
        save();
        return next;
    }

    public void recordJoin(String ip, String name) {
        if (!directConnectHistory.isEnabled() || ip == null || ip.isBlank()) {
            return;
        }
        String trimmedIp = ip.trim();
        String norm = normalizeIp(trimmedIp);
        String label = (name == null || name.isBlank()) ? trimmedIp : name.trim();
        int maxEntries = Math.max(4, maxHistoryEntries.getInt());

        synchronized (history) {
            history.removeIf(e -> normalizeIp(e.ip()).equals(norm));
            history.add(0, new DirectConnectEntry(trimmedIp, label, System.currentTimeMillis()));
            while (history.size() > maxEntries) {
                history.remove(history.size() - 1);
            }
        }
        save();
    }

    public List<DirectConnectEntry> getDirectConnectHistory() {
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    public void removeHistoryEntry(String ip) {
        String norm = normalizeIp(ip);
        synchronized (history) {
            history.removeIf(e -> normalizeIp(e.ip()).equals(norm));
        }
        save();
    }

    public String getActiveFilter() {
        return activeFilter;
    }

    public void setActiveFilter(String filter) {
        this.activeFilter = (filter == null || filter.isBlank()) ? FILTER_ALL : filter;
    }

    public String getActiveSearch() {
        return activeSearch;
    }

    public void setActiveSearch(String query) {
        this.activeSearch = query == null ? "" : query;
    }

    public boolean matchesFilter(ServerData data) {
        if (data == null) {
            return false;
        }
        return matchesFilter(data.name, data.ip, activeFilter, activeSearch);
    }

    public boolean matchesFilter(String serverName, String serverIp, String filter, String search) {
        String ip = serverIp == null ? "" : serverIp;
        String name = serverName == null ? "" : serverName;

        if (FILTER_FAVORITES.equals(filter)) {
            if (!isFavorite(ip)) {
                return false;
            }
        } else if (!FILTER_ALL.equals(filter) && filter != null && !filter.isBlank()) {
            if (!filter.equalsIgnoreCase(getFolder(ip))) {
                return false;
            }
        }

        if (search != null && !search.isBlank()) {
            String q = search.trim().toLowerCase(Locale.ROOT);
            String folder = getFolder(ip).toLowerCase(Locale.ROOT);
            return name.toLowerCase(Locale.ROOT).contains(q)
                || ip.toLowerCase(Locale.ROOT).contains(q)
                || folder.contains(q);
        }
        return true;
    }
}
