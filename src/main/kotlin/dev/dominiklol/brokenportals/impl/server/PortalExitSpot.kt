package dev.dominiklol.brokenportals.impl.server

import dev.dominiklol.brokenportals.impl.phys.PortalBody
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.phys.PortalCollision
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.*

@Suppress("DEPRECATION")
object PortalExitSpot {
    private const val STEP = 0.25
    private const val RANGE = 0.5

    private const val LATERAL_MARGIN = 0.75
    private const val RANGE_SQR = RANGE * RANGE

    private const val ALIGN_EPS = 1.0e-4

    private val OFFSETS: List<Vec3> = buildList {
        val n = (RANGE / STEP).toInt()
        for (x in -n..n) for (y in -n..n) for (z in -n..n) {
            if (x == 0 && y == 0 && z == 0) continue
            add(Vec3(x * STEP, y * STEP, z * STEP))
        }
    }.sortedWith(compareBy<Vec3> { it.lengthSqr() }.thenBy { -it.y })

    private val FLAT_OFFSETS = listOf(Vec3.ZERO) + OFFSETS.filter { it.y == 0.0 }

    internal fun findNearMapped(
        level: Level, entity: Entity, preferred: Vec3, fitted: Vec3,
        exit: PortalPlane, side: Int, requireLoaded: Boolean, allowOutsideAperture: Boolean = false, rolled: Boolean = false,
    ): Vec3? = search(level, entity, preferred, fitted, exit, side, requireLoaded, allowOutsideAperture)
        ?: fitted.takeIf { it.distanceToSqr(preferred) > 0.0 }
            ?.let { search(level, entity, it, null, exit, side, requireLoaded, allowOutsideAperture) }
        ?: if (rolled) raised(level, entity, fitted, exit, side, requireLoaded, allowOutsideAperture) else null

    private fun raised(
        level: Level, entity: Entity, fitted: Vec3, exit: PortalPlane, side: Int, requireLoaded: Boolean, allowOutsideAperture: Boolean,
    ): Vec3? {
        val bounds = PortalBody.bounds(entity, fitted)
        val toCenter = exit.center.subtract(bounds.center)
        val way = toCenter.subtract(exit.normal.scale(toCenter.dot(exit.normal)))
        if (way.dot(PortalBody.up(entity)) <= 0.0) return null

        val steps = ceil(sqrt(way.lengthSqr()) / STEP).toInt()
        for (i in 1..steps) {
            val move = way.scale(i.toDouble() / steps)
            val feet = fitted.add(move)
            val eye = feet.add(PortalBody.eyeOffset(entity))
            if (fits(level, entity, feet, eye, bounds.move(move), exit, side, requireLoaded, allowOutsideAperture)) return feet
        }
        return null
    }

    @JvmStatic
    @JvmOverloads
    fun find(level: Level, entity: Entity, feet: Vec3, exit: PortalPlane, side: Int, requireLoaded: Boolean = false): Vec3? =
        search(level, entity, feet, null, exit, side, requireLoaded)

    private fun search(
        level: Level, entity: Entity, preferred: Vec3, fitted: Vec3?,
        exit: PortalPlane, side: Int, requireLoaded: Boolean, allowOutsideAperture: Boolean = false,
    ): Vec3? {
        val offsetToEye = PortalBody.eyeOffset(entity)
        val bounds = PortalBody.bounds(entity, preferred)
        fun valid(p: Vec3) = fits(level, entity, p, p.add(offsetToEye), bounds.move(p.subtract(preferred)), exit, side, requireLoaded, allowOutsideAperture)

        if (valid(preferred)) return preferred

        val up = PortalBody.up(entity)
        val ys = buildList {
            val floorY = floor(bounds.minY)
            for (k in -1..1) add(floorY + k + ALIGN_EPS - bounds.minY)
            val ceilY = ceil(bounds.maxY)
            for (k in -1..1) add(ceilY + k - bounds.maxY - ALIGN_EPS)
        }.filter { abs(it) <= RANGE }.distinct()

        val candidates = buildList {
            addAll(OFFSETS)
            if (fitted != null) {
                val d = fitted.subtract(preferred)
                if (d.lengthSqr() > 0.0) add(d)
            }
            for (o in FLAT_OFFSETS) for (dy in ys) add(Vec3(o.x, dy, o.z))
        }.asSequence().filter { it.lengthSqr() <= RANGE_SQR }.distinct()
            .sortedWith(compareBy<Vec3> { it.lengthSqr() }.thenBy { -it.dot(up) })

        var nearest = RANGE_SQR
        var result: Vec3? = null
        for (offset in candidates) {
            val candidate = preferred.add(offset)
            if (!valid(candidate)) continue

            var lo = 0.0
            var hi = 1.0
            var best = candidate

            repeat(10) {
                val t = (lo + hi) * 0.5
                val p = preferred.add(offset.scale(t))

                if (valid(p)) {
                    hi = t
                    best = p
                } else lo = t
            }

            val distance = best.distanceToSqr(preferred)
            if (result == null || distance < nearest) {
                nearest = distance
                result = best
            }
        }
        return result
    }

    @JvmStatic
    fun sideOf(exit: PortalPlane, mappedEye: Vec3, mappedTravel: Vec3): Int {
        val m = mappedTravel.dot(exit.normal)
        if (abs(m) > 1e-3) return sign(m).toInt()
        val d = exit.signedDistance(mappedEye)
        if (abs(d) > 0.05) return sign(d).toInt()
        return 0
    }

    @JvmStatic
    fun sideFor(
        entrance: PortalControllerBlockEntity, exit: PortalControllerBlockEntity, t: PortalTransform, motionSide: Int,
    ): Int {
        val forward = entrance.planeForward.axisDirection.step
        val open = when (entrance.side) {
            PortalSide.BOTH -> return motionSide
            PortalSide.FRONT -> forward
            PortalSide.BACK -> -forward
        }
        val through = t.vector(entrance.portalPlane.normal.scale(-open.toDouble()))
        val d = through.dot(exit.portalPlane.normal)
        return if (abs(d) < 1.0e-6) motionSide else sign(d).toInt()
    }

    private fun fits(level: Level, entity: Entity, feet: Vec3, eye: Vec3, box: AABB, exit: PortalPlane, side: Int, requireLoaded: Boolean, allowOutsideAperture: Boolean): Boolean {
        if (side != 0 && exit.signedDistance(eye) * side < 0.0) return false
        if (!allowOutsideAperture && !exit.containsLaterally(eye, LATERAL_MARGIN)) return false
        if (requireLoaded) {
            val minX = SectionPos.blockToSectionCoord(box.minX)
            val maxX = SectionPos.blockToSectionCoord(box.maxX.nextDown())
            val minZ = SectionPos.blockToSectionCoord(box.minZ)
            val maxZ = SectionPos.blockToSectionCoord(box.maxZ.nextDown())
            for (x in minX..maxX) for (z in minZ..maxZ) {
                if (!level.hasChunkAt(BlockPos(x shl 4, floor(feet.y).toInt(), z shl 4))) return false
            }
        }
        return PortalCollision.probing(level, exit, side) {
            PortalCollision.withMountedContacts(entity, level, box) { level.noCollision(entity, box) }
        }
    }
}
