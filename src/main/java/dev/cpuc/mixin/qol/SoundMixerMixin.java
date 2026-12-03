package dev.cpuc.mixin.qol;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.qol.CrystalSoundMixerModule;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Independent combat audio volume scaling hook for Minecraft 26.2 ({@link SoundEngine#play(SoundInstance)}).
 * Applies {@link CrystalSoundMixerModule} multipliers for End Crystal explosions, Totem pops,
 * player attack/crit hits, and Respawn Anchor blasts without breaking sound attenuation or subtitles.
 */
@Mixin(SoundEngine.class)
public abstract class SoundMixerMixin {
    @WrapOperation(
        method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F"
        )
    )
    private float cpuc$applyCrystalSoundMixer(
        SoundEngine instance,
        float volume,
        SoundSource source,
        Operation<Float> original,
        @Local(argsOnly = true) SoundInstance sound
    ) {
        float baseVolume = original.call(instance, volume, source);
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null || sound == null) {
            return baseVolume;
        }
        CrystalSoundMixerModule mixer = cpuc.moduleManager().getByClass(CrystalSoundMixerModule.class).orElse(null);
        if (mixer == null || !mixer.isModuleActive()) {
            return baseVolume;
        }
        float multiplier = mixer.resolveVolumeMultiplier(sound);
        if (Math.abs(multiplier - 1.0f) <= 0.0005f) {
            return baseVolume;
        }
        return baseVolume * multiplier;
    }
}
