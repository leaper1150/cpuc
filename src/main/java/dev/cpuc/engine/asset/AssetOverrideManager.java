package dev.cpuc.engine.asset;

import com.mojang.blaze3d.platform.NativeImage;
import dev.cpuc.CpucClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Hot-swap user asset override manager loading custom PNGs from
 * {@code <gameDir>/config/cpuc/assets/} into Minecraft 26.2 {@link DynamicTexture}s on demand.
 * <p>
 * Supported paths:
 * <ul>
 *   <li>{@code config/cpuc/assets/logo.png}</li>
 *   <li>{@code config/cpuc/assets/title_bg.png}</li>
 *   <li>{@code config/cpuc/assets/icons/<name>.png}</li>
 * </ul>
 * Cleanly returns {@link Optional#empty()} when an override does not exist so CPUC falls back
 * seamlessly to procedural SDF / shader rendering.
 */
public final class AssetOverrideManager {
    private static final AssetOverrideManager INSTANCE = new AssetOverrideManager();

    private final Map<String, LoadedAsset> loadedAssets = new HashMap<>();
    private final Map<String, Long> checkedMissingTimestamps = new HashMap<>();
    private static final long MISSING_RECHECK_MS = 2_000L;

    private Path assetsDir;

    public record LoadedAsset(Identifier textureId, int width, int height, long lastModifiedMs) {
    }

    private AssetOverrideManager() {
    }

    public static AssetOverrideManager getInstance() {
        return INSTANCE;
    }

    public Path getAssetsDirectory() {
        if (assetsDir == null) {
            assetsDir = FabricLoader.getInstance().getConfigDir()
                    .resolve(CpucClient.MOD_ID)
                    .resolve("assets");
        }
        return assetsDir;
    }

    public Optional<LoadedAsset> getLogo() {
        return getOrLoad("logo", getAssetsDirectory().resolve("logo.png"));
    }

    public Optional<LoadedAsset> getTitleBackground() {
        return getOrLoad("title_bg", getAssetsDirectory().resolve("title_bg.png"));
    }

    public Optional<LoadedAsset> getIcon(String iconName) {
        if (iconName == null || iconName.isBlank()) {
            return Optional.empty();
        }
        String sanitized = iconName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "");
        if (sanitized.isEmpty()) {
            return Optional.empty();
        }
        return getOrLoad("icons/" + sanitized, getAssetsDirectory().resolve("icons").resolve(sanitized + ".png"));
    }

    /**
     * Releases all cached override {@link DynamicTexture}s and forces immediate re-scan on next access.
     */
    public void reloadAssets() {
        Minecraft mc = Minecraft.getInstance();
        TextureManager textureManager = mc != null ? mc.getTextureManager() : null;
        if (textureManager != null) {
            for (LoadedAsset asset : loadedAssets.values()) {
                try {
                    textureManager.release(asset.textureId());
                } catch (Throwable ignored) {
                }
            }
        }
        loadedAssets.clear();
        checkedMissingTimestamps.clear();
        CpucClient.LOGGER.info("[CPUC] Reloaded hot-swap asset overrides from {}", getAssetsDirectory());
    }

    private Optional<LoadedAsset> getOrLoad(String key, Path filePath) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) {
            return Optional.empty();
        }

        LoadedAsset existing = loadedAssets.get(key);
        if (existing != null) {
            // Hot-swap check if user edited or deleted the file on disk
            if (!Files.isRegularFile(filePath)) {
                mc.getTextureManager().release(existing.textureId());
                loadedAssets.remove(key);
                checkedMissingTimestamps.put(key, System.currentTimeMillis());
                return Optional.empty();
            }
            try {
                long mtime = Files.getLastModifiedTime(filePath).toMillis();
                if (mtime == existing.lastModifiedMs()) {
                    return Optional.of(existing);
                }
                // File changed on disk — hot-swap texture!
                mc.getTextureManager().release(existing.textureId());
                loadedAssets.remove(key);
            } catch (IOException ignored) {
                return Optional.of(existing);
            }
        } else {
            Long lastMissingCheck = checkedMissingTimestamps.get(key);
            long now = System.currentTimeMillis();
            if (lastMissingCheck != null && (now - lastMissingCheck) < MISSING_RECHECK_MS) {
                return Optional.empty();
            }
            if (!Files.isRegularFile(filePath)) {
                checkedMissingTimestamps.put(key, now);
                return Optional.empty();
            }
        }

        try (InputStream in = Files.newInputStream(filePath)) {
            NativeImage image = NativeImage.read(in);
            int width = image.getWidth();
            int height = image.getHeight();
            long mtime = Files.getLastModifiedTime(filePath).toMillis();

            String safePath = "override/" + key.replace('/', '_');
            Identifier texId = Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, safePath);
            DynamicTexture dynamicTexture = new DynamicTexture(() -> "cpuc_override_" + key, image);
            mc.getTextureManager().register(texId, dynamicTexture);

            LoadedAsset asset = new LoadedAsset(texId, width, height, mtime);
            loadedAssets.put(key, asset);
            checkedMissingTimestamps.remove(key);
            CpucClient.LOGGER.info("[CPUC] Loaded override asset '{}' ({}x{})", key, width, height);
            return Optional.of(asset);
        } catch (Throwable t) {
            checkedMissingTimestamps.put(key, System.currentTimeMillis());
            CpucClient.LOGGER.warn("[CPUC] Failed to load override asset '{}': {}", filePath, t.getMessage());
            return Optional.empty();
        }
    }
}
