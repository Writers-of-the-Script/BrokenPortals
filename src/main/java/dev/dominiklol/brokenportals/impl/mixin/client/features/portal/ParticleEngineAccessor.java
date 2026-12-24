package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TrackingEmitter;
import net.minecraft.core.particles.ParticleGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;
import java.util.Queue;

@Mixin(ParticleEngine.class)
public interface ParticleEngineAccessor {
    @Accessor("level") ClientLevel bp$getLevel();
    @Accessor("level") void bp$setLevel(ClientLevel level);

    @Accessor("particles") Map<ParticleRenderType, Queue<Particle>> bp$getParticles();
    @Mutable @Accessor("particles") void bp$setParticles(Map<ParticleRenderType, Queue<Particle>> particles);

    @Accessor("trackingEmitters") Queue<TrackingEmitter> bp$getTrackingEmitters();
    @Mutable @Accessor("trackingEmitters") void bp$setTrackingEmitters(Queue<TrackingEmitter> emitters);

    @Accessor("particlesToAdd") Queue<Particle> bp$getParticlesToAdd();
    @Mutable @Accessor("particlesToAdd") void bp$setParticlesToAdd(Queue<Particle> particles);

    @Accessor("trackedParticleCounts") Object2IntOpenHashMap<ParticleGroup> bp$getTrackedParticleCounts();
    @Mutable @Accessor("trackedParticleCounts") void bp$setTrackedParticleCounts(Object2IntOpenHashMap<ParticleGroup> counts);
}
