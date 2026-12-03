package dev.cpuc.engine.render;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import dev.cpuc.CpucClient;
import net.minecraft.client.Minecraft;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Optional;

/**
 * Shared Dual-Kawase backdrop blur pyramid ({@code main -> half -> quarter -> half})
 * built natively on Minecraft 26.2's {@link GpuDevice} / {@link CommandEncoder} / {@link TextureTarget}.
 * <p>
 * Captures the main framebuffer at most once per frame when requested, tracks blur frame time
 * in milliseconds, and safely no-ops during Iris shadow passes or when disabled.
 */
public final class BlurManager implements AutoCloseable {
    private static final BlurManager INSTANCE = new BlurManager();
    private static final int KAWASE_UBO_SIZE = 16;
    private static final long MIN_CAPTURE_INTERVAL_NS = 15_000_000L; // Cap blur re-capture at ~66 Hz so 240+ FPS gameplay stays ultra-fast!

    private TextureTarget halfTarget;
    private TextureTarget quarterTarget;
    private int cachedMainWidth = -1;
    private int cachedMainHeight = -1;

    private GpuBuffer uboDownHalf;
    private GpuBuffer uboDownQuarter;
    private GpuBuffer uboUpHalf;

    private GpuTexture fallbackTexture;
    private GpuTextureView fallbackView;

    private boolean enabled = true;
    private boolean capturedThisFrame = false;
    private boolean hasValidBlur = false;
    private long lastCaptureTimestampNs = 0L;
    private double lastBlurTimeMs = 0.0;
    private boolean loggedFailure = false;

    // Optional Iris shadow-pass safety probe (resolved once via reflection, zero hard dependency)
    private static boolean irisProbed = false;
    private static Object irisApiInstance = null;
    private static Method irisShadowPassMethod = null;

    private BlurManager() {
    }

    public static BlurManager getInstance() {
        return INSTANCE;
    }

    /**
     * Marks the start of a new frame so the next glass panel capture refreshes the backdrop pyramid once.
     */
    public void beginFrame() {
        this.capturedThisFrame = false;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            this.hasValidBlur = false;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isBlurReady() {
        return enabled && hasValidBlur && halfTarget != null && halfTarget.getColorTextureView() != null;
    }

    public double getLastBlurTimeMs() {
        return lastBlurTimeMs;
    }

    /**
     * Captures and runs the 1-pass Dual-Kawase pyramid (half -> quarter -> half) from the main
     * render target once per frame. Safe to call multiple times per frame; subsequent calls are no-ops.
     */
    public void captureBackdrop(float blurStrength) {
        if (!enabled || blurStrength <= 0.01f) {
            return;
        }
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        if (isInIrisShadowPass()) {
            return;
        }

        long nowNs = System.nanoTime();
        if (hasValidBlur && (nowNs - lastCaptureTimestampNs) < MIN_CAPTURE_INTERVAL_NS) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameRenderer == null) {
            return;
        }
        RenderTarget mainTarget = mc.gameRenderer.mainRenderTarget();
        if (mainTarget == null || mainTarget.width <= 0 || mainTarget.height <= 0) {
            return;
        }
        GpuTextureView mainColorView = mainTarget.getColorTextureView();
        if (mainColorView == null || mainColorView.isClosed()) {
            return;
        }

        try {
            long startNs = System.nanoTime();
            ensureResources(mainTarget.width, mainTarget.height);

            GpuDevice device = RenderSystem.getDevice();
            CommandEncoder encoder = device.createCommandEncoder();
            GpuSampler linearSampler = getLinearSampler();

            float strength = Math.max(0.25f, Math.min(blurStrength, 2.0f));
            float downOffset = 1.0f + strength * 0.75f;
            float upOffset = 1.15f + strength * 0.95f;

            // Fast 2-Pass Dual-Kawase (Main -> Quarter -> Half): ~65% less GPU bandwidth, creamier frost
            writeKawaseConfig(encoder, uboDownQuarter,
                    1.0f / mainTarget.width, 1.0f / mainTarget.height, downOffset);
            runKawasePass(encoder, "CPUC Kawase Down Quarter",
                    quarterTarget.getColorTextureView(),
                    SdfRenderPipelines.KAWASE_DOWN,
                    mainColorView, linearSampler, uboDownQuarter);

            writeKawaseConfig(encoder, uboUpHalf,
                    0.5f / quarterTarget.width, 0.5f / quarterTarget.height, upOffset);
            runKawasePass(encoder, "CPUC Kawase Up Half",
                    halfTarget.getColorTextureView(),
                    SdfRenderPipelines.KAWASE_UP,
                    quarterTarget.getColorTextureView(), linearSampler, uboUpHalf);

            this.capturedThisFrame = true;
            this.hasValidBlur = true;
            this.lastCaptureTimestampNs = System.nanoTime();
            this.lastBlurTimeMs = (this.lastCaptureTimestampNs - startNs) / 1_000_000.0;
        } catch (Throwable t) {
            this.hasValidBlur = false;
            if (!loggedFailure) {
                loggedFailure = true;
                CpucClient.LOGGER.warn("[CPUC] Kawase backdrop blur unavailable, falling back to tinted glass: {}", t.toString());
            }
        }
    }

    /**
     * Returns the blurred half-resolution {@link GpuTextureView}, or {@code null} if blur has not been captured.
     */
    public GpuTextureView getBlurredView() {
        if (isBlurReady() && !halfTarget.getColorTextureView().isClosed()) {
            return halfTarget.getColorTextureView();
        }
        return null;
    }

    /**
     * Returns the blurred half-resolution view if ready, otherwise a safe 1x1 obsidian fallback view
     * so GUI pipelines binding {@code Sampler0} never encounter a null texture.
     */
    public GpuTextureView getBlurredOrFallbackView() {
        GpuTextureView blurred = getBlurredView();
        if (blurred != null) {
            return blurred;
        }
        ensureFallbackTexture();
        return fallbackView;
    }

    public GpuSampler getLinearSampler() {
        return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
    }

    private void ensureResources(int mainWidth, int mainHeight) {
        int halfW = Math.max(1, mainWidth / 2);
        int halfH = Math.max(1, mainHeight / 2);
        int quarterW = Math.max(1, halfW / 2);
        int quarterH = Math.max(1, halfH / 2);

        if (halfTarget == null || quarterTarget == null
                || cachedMainWidth != mainWidth || cachedMainHeight != mainHeight) {
            if (halfTarget != null) {
                halfTarget.destroyBuffers();
            }
            if (quarterTarget != null) {
                quarterTarget.destroyBuffers();
            }
            halfTarget = new TextureTarget("CPUC Kawase Half", halfW, halfH, false, GpuFormat.RGBA8_UNORM);
            quarterTarget = new TextureTarget("CPUC Kawase Quarter", quarterW, quarterH, false, GpuFormat.RGBA8_UNORM);
            cachedMainWidth = mainWidth;
            cachedMainHeight = mainHeight;
            hasValidBlur = false;
        }

        GpuDevice device = RenderSystem.getDevice();
        int uboUsage = GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST;
        if (uboDownHalf == null || uboDownHalf.isClosed()) {
            uboDownHalf = device.createBuffer(() -> "CPUC Kawase UBO DownHalf", uboUsage, KAWASE_UBO_SIZE);
        }
        if (uboDownQuarter == null || uboDownQuarter.isClosed()) {
            uboDownQuarter = device.createBuffer(() -> "CPUC Kawase UBO DownQuarter", uboUsage, KAWASE_UBO_SIZE);
        }
        if (uboUpHalf == null || uboUpHalf.isClosed()) {
            uboUpHalf = device.createBuffer(() -> "CPUC Kawase UBO UpHalf", uboUsage, KAWASE_UBO_SIZE);
        }
    }

    private void ensureFallbackTexture() {
        if (fallbackView != null && !fallbackView.isClosed()) {
            return;
        }
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        GpuDevice device = RenderSystem.getDevice();
        int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST;
        fallbackTexture = device.createTexture(() -> "CPUC Glass Fallback 1x1", usage, GpuFormat.RGBA8_UNORM, 1, 1, 1, 1);
        fallbackView = device.createTextureView(fallbackTexture);
        device.createCommandEncoder().clearColorTexture(fallbackTexture, new Vector4f(0.05f, 0.07f, 0.11f, 1.0f));
    }

    private static void writeKawaseConfig(CommandEncoder encoder, GpuBuffer ubo, float halfPxX, float halfPxY, float offset) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, KAWASE_UBO_SIZE)
                    .putVec2(halfPxX, halfPxY)
                    .putFloat(offset)
                    .putFloat(0.0f)
                    .get();
            encoder.writeToBuffer(ubo.slice(), data);
        }
    }

    private static void runKawasePass(
            CommandEncoder encoder,
            String debugName,
            GpuTextureView destView,
            com.mojang.blaze3d.pipeline.RenderPipeline pipeline,
            GpuTextureView srcView,
            GpuSampler sampler,
            GpuBuffer ubo
    ) {
        try (RenderPass pass = encoder.createRenderPass(() -> debugName, destView, Optional.empty())) {
            pass.setPipeline(pipeline);
            pass.bindTexture("InSampler", srcView, sampler);
            pass.setUniform("KawaseConfig", ubo);
            pass.draw(3, 1, 0, 0);
        }
    }

    private static boolean isInIrisShadowPass() {
        if (!irisProbed) {
            irisProbed = true;
            try {
                Class<?> irisApiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                Method getInstance = irisApiClass.getMethod("getInstance");
                irisApiInstance = getInstance.invoke(null);
                irisShadowPassMethod = irisApiClass.getMethod("isRenderingShadowPass");
            } catch (Throwable ignored) {
                irisApiInstance = null;
                irisShadowPassMethod = null;
            }
        }
        if (irisApiInstance != null && irisShadowPassMethod != null) {
            try {
                return Boolean.TRUE.equals(irisShadowPassMethod.invoke(irisApiInstance));
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    @Override
    public void close() {
        if (halfTarget != null) {
            halfTarget.destroyBuffers();
            halfTarget = null;
        }
        if (quarterTarget != null) {
            quarterTarget.destroyBuffers();
            quarterTarget = null;
        }
        if (uboDownHalf != null && !uboDownHalf.isClosed()) {
            uboDownHalf.close();
            uboDownHalf = null;
        }
        if (uboDownQuarter != null && !uboDownQuarter.isClosed()) {
            uboDownQuarter.close();
            uboDownQuarter = null;
        }
        if (uboUpHalf != null && !uboUpHalf.isClosed()) {
            uboUpHalf.close();
            uboUpHalf = null;
        }
        if (fallbackView != null && !fallbackView.isClosed()) {
            fallbackView.close();
            fallbackView = null;
        }
        if (fallbackTexture != null && !fallbackTexture.isClosed()) {
            fallbackTexture.close();
            fallbackTexture = null;
        }
        cachedMainWidth = -1;
        cachedMainHeight = -1;
        hasValidBlur = false;
        capturedThisFrame = false;
    }
}
