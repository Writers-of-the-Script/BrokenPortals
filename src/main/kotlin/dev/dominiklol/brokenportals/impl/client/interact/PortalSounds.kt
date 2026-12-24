package dev.dominiklol.brokenportals.impl.client.interact

import net.minecraft.client.resources.sounds.AbstractSoundInstance
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.handling.PortalActionSounds
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.AbstractSoundInstanceAccessor

object PortalSounds {
    @JvmStatic
    fun relocate(sound: SoundInstance): Boolean {
        if (sound is PortalActionSounds.PlaneSound) return true
        val back: PortalTransform? = PortalInteraction.active?.let { it.b.transformTo(it.a) }
            ?: if (ClientDimensions.inOtherDimension) ClientDimensions.current?.back else null

        if (back == null) return !ClientDimensions.inOtherDimension
        if (sound.isRelative) return true
        if (sound is EntityBoundSoundInstance) return false
        val acc = sound as? AbstractSoundInstanceAccessor ?: return true
        if (sound !is AbstractSoundInstance) return true

        val p = back.point(Vec3(sound.x, sound.y, sound.z))
        acc.`bp$setX`(p.x)
        acc.`bp$setY`(p.y)
        acc.`bp$setZ`(p.z)
        return true
    }
}
