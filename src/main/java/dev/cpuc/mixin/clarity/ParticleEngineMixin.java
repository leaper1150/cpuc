package dev.cpuc.mixin.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.clarity.ParticleCleanerModule;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin {

    @Unique
    private static final ThreadLocal<Boolean> CPUC_IN_CREATE_PARTICLE = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Inject(method = "createParticle", at = @At("HEAD"), cancellable = true)
    private void cpuc$filterCombatParticles(
        ParticleOptions options,
        double x,
        double y,
        double z,
        double xd,
        double yd,
        double zd,
        CallbackInfoReturnable<Particle> cir
    ) {
        CPUC_IN_CREATE_PARTICLE.set(Boolean.FALSE);
        if (CpucClient.getInstance() == null) {
            return;
        }
        ParticleCleanerModule module = ParticleCleanerModule.getActive();
        if (module == null) {
            return;
        }
        ParticleCleanerModule.ParticleGroup group = ParticleCleanerModule.classify(options);
        if (!module.shouldSpawn(group)) {
            cir.setReturnValue(null);
            return;
        }
        CPUC_IN_CREATE_PARTICLE.set(Boolean.TRUE);
    }

    @Inject(method = "createParticle", at = @At("RETURN"))
    private void cpuc$scaleCombatParticles(
        ParticleOptions options,
        double x,
        double y,
        double z,
        double xd,
        double yd,
        double zd,
        CallbackInfoReturnable<Particle> cir
    ) {
        CPUC_IN_CREATE_PARTICLE.set(Boolean.FALSE);
        Particle created = cir.getReturnValue();
        if (created == null || CpucClient.getInstance() == null) {
            return;
        }
        ParticleCleanerModule module = ParticleCleanerModule.getActive();
        if (module == null) {
            return;
        }
        ParticleCleanerModule.ParticleGroup group = ParticleCleanerModule.classify(options);
        float scale = module.getScale(group);
        if (Math.abs(scale - 1.0f) > 0.001f) {
            created.scale(scale);
        }
    }

    @Inject(method = "add", at = @At("HEAD"), cancellable = true)
    private void cpuc$filterDirectParticles(Particle particle, CallbackInfo ci) {
        if (particle == null || CpucClient.getInstance() == null) {
            return;
        }
        ParticleCleanerModule module = ParticleCleanerModule.getActive();
        if (module == null) {
            return;
        }
        ParticleCleanerModule.ParticleGroup group = ParticleCleanerModule.classify(particle);
        if (group == ParticleCleanerModule.ParticleGroup.OTHER) {
            return;
        }
        if (Boolean.TRUE.equals(CPUC_IN_CREATE_PARTICLE.get())) {
            // Already filtered and density-rolled in createParticle; still catch hard-removed particle classes
            if (module.isHardRemoved(group)) {
                ci.cancel();
            }
            return;
        }
        if (!module.shouldSpawn(group)) {
            ci.cancel();
            return;
        }
        float scale = module.getScale(group);
        if (Math.abs(scale - 1.0f) > 0.001f) {
            particle.scale(scale);
        }
    }
}
