package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import dev.dominiklol.brokenportals.impl.client.renderer.SelfParticles;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
public abstract class ParticleEngineSelfMixin {
    @Inject(method = "add", at = @At("HEAD"))
    private void bp$tagSelf(Particle effect, CallbackInfo ci) {
        SelfParticles.added(effect);
    }
}