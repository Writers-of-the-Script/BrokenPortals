package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.LivingEntityMovementExtension
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.api.PortalTransform
import net.thebrokenscript.brokencore.api.platform.PlatformUtil

object SableMomentum {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmStatic
    fun mapInherited(entity: Entity, t: PortalTransform) {
        if (loaded) Impl.map(entity, t)
    }

    private object Impl {
        fun map(entity: Entity, t: PortalTransform) {
            val v = (entity as? LivingEntityMovementExtension)?.`sable$getInheritedVelocity`() ?: return
            val m = t.vector(Vec3(v.x, v.y, v.z))
            v.set(m.x, m.y, m.z)
        }
    }
}