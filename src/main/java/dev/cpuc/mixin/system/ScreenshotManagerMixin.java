package dev.cpuc.mixin.system;

import com.mojang.blaze3d.platform.NativeImage;
import dev.cpuc.modules.system.ScreenshotReplayModule;
import java.io.File;
import java.util.function.Consumer;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks {@link Screenshot} completion right after {@link NativeImage#writeToFile(File)} finishes
 * writing the PNG file to disk so {@link ScreenshotReplayModule} can trigger its Prismatic Precision
 * frosted-glass floating toast and clipboard copy cleanly with zero I/O race.
 */
@Mixin(Screenshot.class)
public abstract class ScreenshotManagerMixin {
    @Inject(
        method = "lambda$grab$3(Lcom/mojang/blaze3d/platform/NativeImage;Ljava/io/File;Ljava/util/function/Consumer;)V",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/NativeImage;writeToFile(Ljava/io/File;)V",
            shift = At.Shift.AFTER
        )
    )
    private static void cpuc$onScreenshotWritten(
        NativeImage image, File target, Consumer<Component> messageConsumer, CallbackInfo ci
    ) {
        ScreenshotReplayModule module = ScreenshotReplayModule.getInstance();
        if (module != null && target != null) {
            module.onScreenshotSaved(target.toPath());
        }
    }
}
