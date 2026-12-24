package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.dominiklol.brokenportals.impl.client.renderer.SelfParticles;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SingleQuadParticle.class, priority = 500)
public abstract class SingleQuadParticleSelfMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void bp$skipSelf(VertexConsumer buffer, Camera renderInfo, float partialTicks, CallbackInfo ci) {
        if (SelfParticles.skip((Particle) (Object) this)) ci.cancel();
    }
}