package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.companion.math.Pose3dc
import dev.ryanhcode.sable.sublevel.SubLevel
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

object StraddleImages {

    class Image @JvmOverloads constructor(
        @JvmField val portal: Long,
        @JvmField val p: Vec3,
        @JvmField val d: Vec3,
        @JvmField val map: SubLevelStraddle.Mapping,
        @JvmField val crossDim: Boolean = false,
        @JvmField val foreign: Boolean = false,
    ) {
        val standable: Boolean get() = !crossDim || foreign

        @JvmField
        val inverse: SubLevelStraddle.Mapping = map.inverse()

        fun past(w: Vec3): Boolean = (w.x - p.x) * d.x + (w.y - p.y) * d.y + (w.z - p.z) * d.z > 0.0

        fun mapPose(pose: Pose3dc): Pose3d {
            val out = Pose3d(pose)
            map.q.transform(out.position()).add(map.t)
            out.orientation().premul(map.q)
            return out
        }

        fun mappedBounds(sub: SubLevel): AABB {
            val b = sub.boundingBox()
            var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var minZ = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE; var maxZ = -Double.MAX_VALUE
            for (i in 0 until 8) {
                val c = map.point(
                    Vec3(
                        if (i and 1 == 0) b.minX() else b.maxX(),
                        if (i and 2 == 0) b.minY() else b.maxY(),
                        if (i and 4 == 0) b.minZ() else b.maxZ(),
                    )
                )
                if (c.x < minX) minX = c.x; if (c.y < minY) minY = c.y; if (c.z < minZ) minZ = c.z
                if (c.x > maxX) maxX = c.x; if (c.y > maxY) maxY = c.y; if (c.z > maxZ) maxZ = c.z
            }
            return AABB(minX, minY, minZ, maxX, maxY, maxZ)
        }
    }

    interface Source {
        fun imagesOf(sub: SubLevel): List<Image>?
        fun allImages(level: Level): Map<SubLevel, List<Image>>
    }

    @JvmStatic
    @Volatile
    var client: Source? = null

    @JvmStatic
    fun imagesOf(sub: SubLevel): List<Image>? =
        if (sub.level.isClientSide) client?.imagesOf(sub) else SubLevelStraddle.imagesOf(sub)

    @JvmStatic
    fun allImages(level: Level): Map<SubLevel, List<Image>> =
        if (level.isClientSide) client?.allImages(level) ?: emptyMap() else SubLevelStraddle.allImages(level)
}
