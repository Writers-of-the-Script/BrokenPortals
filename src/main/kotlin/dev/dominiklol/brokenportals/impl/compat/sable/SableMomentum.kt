package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.LivingEntityMovementExtension
import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.sublevel.SubLevel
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

    fun clear(entity: Entity) {
        if (loaded) Impl.clear(entity)
    }

    fun describe(entity: Entity): String = if (loaded) Impl.describe(entity) else "-"

    private object Impl {
        fun clear(entity: Entity) {
            (entity as? LivingEntityMovementExtension)?.`sable$getInheritedVelocity`()?.zero()
        }

        fun describe(entity: Entity): String {
            val ship = SableCompanion.INSTANCE.getTrackingSubLevel(entity) as? SubLevel
            return "${(entity as? LivingEntityMovementExtension)?.`sable$getInheritedVelocity`()} standingOn=${ship?.uniqueId} " +
                "pose=${ship?.logicalPose()} lastPose=${ship?.lastPose()}"
        }

        fun map(entity: Entity, t: PortalTransform) {
            val v = (entity as? LivingEntityMovementExtension)?.`sable$getInheritedVelocity`() ?: return
            val m = t.vector(Vec3(v.x, v.y, v.z))
            v.set(m.x, m.y, m.z)
        }
    }
}