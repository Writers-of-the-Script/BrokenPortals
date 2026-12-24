package dev.dominiklol.brokenportals.impl.client.crossdim

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.particle.Particle
import net.minecraft.client.particle.ParticleEngine
import net.minecraft.client.particle.ParticleRenderType
import net.minecraft.client.particle.TrackingEmitter
import net.minecraft.core.particles.ParticleGroup
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.ParticleEngineAccessor
import java.util.*

class ParticleState private constructor(
    private val particles: MutableMap<ParticleRenderType, Queue<Particle>>,
    private val emitters: Queue<TrackingEmitter>,
    private val toAdd: Queue<Particle>,
    private val counts: Object2IntOpenHashMap<ParticleGroup>
) {
    fun applyTo(engine: ParticleEngine, level: ClientLevel?) {
        val acc = engine as ParticleEngineAccessor
        acc.`bp$setParticles`(particles)
        acc.`bp$setTrackingEmitters`(emitters)
        acc.`bp$setParticlesToAdd`(toAdd)
        acc.`bp$setTrackedParticleCounts`(counts)
        acc.`bp$setLevel`(level)
    }

    companion object {
        fun capture(engine: ParticleEngine): ParticleState {
            val acc = engine as ParticleEngineAccessor
            return ParticleState(
                acc.`bp$getParticles`(), acc.`bp$getTrackingEmitters`(),
                acc.`bp$getParticlesToAdd`(), acc.`bp$getTrackedParticleCounts`()
            )
        }

        fun levelOf(engine: ParticleEngine): ClientLevel? = (engine as ParticleEngineAccessor).`bp$getLevel`()

        fun fresh(engine: ParticleEngine): ParticleState {
            val live = (engine as ParticleEngineAccessor).`bp$getParticles`()
            val map: MutableMap<ParticleRenderType, Queue<Particle>> = when (live) {
                is SortedMap<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    TreeMap(live.comparator() as Comparator<in ParticleRenderType>?)
                }
                is IdentityHashMap<*, *> -> IdentityHashMap()
                else -> HashMap()
            }
            return ParticleState(map, ArrayDeque(), ArrayDeque(), Object2IntOpenHashMap())
        }
    }
}