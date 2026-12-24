package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import dev.dominiklol.brokenportals.impl.ClientMixin;
import dev.dominiklol.brokenportals.impl.client.renderer.SelfParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@ClientMixin
@Mixin(Entity.class)
public abstract class EntitySprintParticleMixin {
    @Inject(method = "spawnSprintParticle", at = @At("HEAD"))
    private void bp$tagStart(CallbackInfo ci) {
        if ((Object) this == Minecraft.getInstance().player) SelfParticles.spawning = true;
    }

    @Inject(method = "spawnSprintParticle", at = @At("RETURN"))
    private void bp$tagEnd(CallbackInfo ci) {
        SelfParticles.spawning = false;
    }
}