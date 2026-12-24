package dev.dominiklol.brokenportals.impl.client.renderer

import net.minecraft.client.particle.Particle
import java.util.*

object SelfParticles {
    @JvmField
    var spawning = false

    @JvmField
    var hiding = false

    private val tagged: MutableSet<Particle> = Collections.newSetFromMap(WeakHashMap())

    @JvmStatic
    fun added(particle: Particle) {
        if (spawning) tagged.add(particle)
    }

    @JvmStatic
    fun skip(particle: Particle): Boolean = hiding && particle in tagged
}