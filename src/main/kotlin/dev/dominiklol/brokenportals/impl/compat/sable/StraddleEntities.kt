package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.Sable
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.companion.math.Pose3dc
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension
import dev.ryanhcode.sable.sublevel.SubLevel
import dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision.CollisionInfo
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import org.joml.Quaterniond
import java.util.*
import kotlin.collections.iterator
import kotlin.math.asin
import kotlin.math.sqrt

object StraddleEntities {
    private const val SWITCH_SLACK = 0.5

    private const val IMAGE_REACH = 1.5

    class Track(@JvmField val subId: UUID, @JvmField var image: StraddleImages.Image?, @JvmField var lastLocal: Vec3)

    class Rider(@JvmField val subId: UUID, @JvmField val image: StraddleImages.Image, @JvmField var placed: Vec3)

    class Pass(
        @JvmField val image: Boolean,
        @JvmField val level: Level,
        @JvmField val straddling: Map<SubLevel, List<StraddleImages.Image>>,
        @JvmField val chosen: Map<SubLevel, StraddleImages.Image>,
    )

    private val PASS = ThreadLocal<Pass?>()

    private val imageTracked: MutableSet<Entity> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val AIR: BlockState by lazy { Blocks.AIR.defaultBlockState() }

    fun interface Collide {
        fun call(motion: Vec3, velocity: Vec3): CollisionInfo
    }

    @JvmStatic
    fun collide(entity: Entity, motion: Vec3, velocity: Vec3, original: Collide): CollisionInfo {
        if (entity is ServerPlayer) return original.call(motion, velocity)
        if (Sable.HELPER.getContaining(entity) != null) return original.call(motion, velocity)

        val level = entity.level()
        val straddling = StraddleImages.allImages(level)
        if (straddling.isEmpty()) {
            track(entity)?.let { t ->
                @Suppress("UnstableApiUsage")
                if (t.image != null) movement(entity).`sable$setTrackingSubLevel`(null)
                setTrack(entity, null)
            }
            return original.call(motion, velocity)
        }

        decide(entity, straddling)

        val onImage = track(entity)?.image != null

        val real = within(Pass(false, level, straddling, emptyMap())) {
            original.call(motion, if (onImage) Vec3.ZERO else velocity)
        }

        val t = track(entity)
        val reach = entity.boundingBox.expandTowards(real.motion).inflate(IMAGE_REACH)
        val here = entity.position()
        val chosen = HashMap<SubLevel, StraddleImages.Image>()
        for ((sub, images) in straddling) {
            var best: StraddleImages.Image? = null
            var bestDistance = Double.MAX_VALUE
            for (img in images) {
                if (!img.standable) continue
                if (t != null && t.subId == sub.uniqueId && t.image?.portal == img.portal) {
                    best = img
                    break
                }
                if (!img.mappedBounds(sub).intersects(reach)) continue
                val d = img.map.point(img.p).distanceToSqr(here)
                if (d < bestDistance) {
                    bestDistance = d
                    best = img
                }
            }
            if (best != null) chosen[sub] = best
        }
        if (chosen.isEmpty()) return real

        val image = within(Pass(true, level, straddling, chosen)) {
            original.call(real.motion, if (onImage) velocity else Vec3.ZERO)
        }
        return merge(entity, real, image, chosen)
    }

    private inline fun <T> within(pass: Pass, block: () -> T): T {
        val previous = PASS.get()
        PASS.set(pass)
        try {
            return block()
        } finally {
            PASS.set(previous)
        }
    }

    @Suppress("UnstableApiUsage")
    private fun decide(entity: Entity, straddling: Map<SubLevel, List<StraddleImages.Image>>) {
        val sub = movement(entity).`sable$getTrackingSubLevel`()
        var t = track(entity)
        if (sub == null || sub.isRemoved) {
            if (t != null) setTrack(entity, null)
            return
        }
        val images = straddling[sub]
        if (images == null) {
            if (t != null) {
                if (t.image != null && t.subId == sub.uniqueId) movement(entity).`sable$setTrackingSubLevel`(null)
                setTrack(entity, null)
            }
            return
        }

        val pose = sub.logicalPose()
        val feet = entity.position()
        fun local(img: StraddleImages.Image?): Vec3 = pose.transformPositionInverse(img?.inverse?.point(feet) ?: feet)

        if (t == null || t.subId != sub.uniqueId) {
            t = Track(sub.uniqueId, null, local(null))
            setTrack(entity, t)
        }

        val current = t.image?.let { old -> images.firstOrNull { it.portal == old.portal } }
        if (t.image != null && current == null) {
            movement(entity).`sable$setTrackingSubLevel`(null)
            setTrack(entity, null)
            return
        }
        t.image = current

        var best = current
        var bestLocal = local(current)
        var bestDistance = sqrt(bestLocal.distanceToSqr(t.lastLocal))
        for (candidate in listOf<StraddleImages.Image?>(null) + images.filter { it.standable }) {
            if (candidate === current) continue
            val l = local(candidate)
            val d = sqrt(l.distanceToSqr(t.lastLocal))
            if (d + SWITCH_SLACK < bestDistance) {
                best = candidate
                bestLocal = l
                bestDistance = d
            }
        }
        if (best !== t.image) setImage(entity, t, best)
        t.lastLocal = bestLocal
    }

    private fun merge(entity: Entity, real: CollisionInfo, image: CollisionInfo, chosen: Map<SubLevel, StraddleImages.Image>): CollisionInfo {
        val out = CollisionInfo()
        out.motion = image.motion
        out.horizontalCollision = real.horizontalCollision || image.horizontalCollision
        out.verticalCollision = real.verticalCollision || image.verticalCollision
        out.verticalCollisionBelow = real.verticalCollisionBelow || image.verticalCollisionBelow
        out.minorHorizontalCollision = real.minorHorizontalCollision || image.minorHorizontalCollision
        out.subLevelHorizontalCollision = real.subLevelHorizontalCollision || image.subLevelHorizontalCollision
        out.inheritedMotion = when {
            real.inheritedMotion == null -> image.inheritedMotion
            image.inheritedMotion == null -> real.inheritedMotion
            else -> real.inheritedMotion.add(image.inheritedMotion)
        }

        out.firstCollisions = real.firstCollisions

        val viaImage = image.trackingSubLevel
        val t0 = track(entity)
        val alreadyOnIt = viaImage != null && t0?.image != null && t0.subId == viaImage.uniqueId

        if (viaImage == null || !(image.verticalCollisionBelow || alreadyOnIt)) {
            out.trackingSubLevel = real.trackingSubLevel
            return out
        }
        out.trackingSubLevel = viaImage
        if (image.verticalCollisionBelow) {
            val img = chosen[viaImage] ?: return out
            val local = viaImage.logicalPose().transformPositionInverse(img.inverse.point(entity.position()))
            val t = track(entity)
            if (t == null || t.subId != viaImage.uniqueId) {
                setTrack(entity, Track(viaImage.uniqueId, img, local))
            } else {
                setImage(entity, t, img)
                t.lastLocal = local
            }
        }
        return out
    }

    @JvmStatic
    fun trackingOverride(entity: Entity, value: SubLevel?): SubLevel? {
        val pass = PASS.get()
        val ext = entity as StraddleEntityExt
        val t = ext.`bp$getStraddleTrack`() as Track?
        val r = ext.`bp$getStraddleRider`() as Rider?
        if (t == null && r == null) return if (pass != null && pass.image) null else value
        if (value == null) return null

        val imaged = (t?.image != null && t.subId == value.uniqueId) ||
            (r != null && r.subId == value.uniqueId)
        if (pass != null && pass.image) return if (imaged) value else null
        return if (imaged) null else value
    }

    @JvmStatic
    fun foreignBlock(pos: BlockPos): BlockState? {
        val pass = PASS.get() ?: return null
        if (!pass.image) return null
        for ((sub, img) in pass.chosen) {
            if (!img.foreign || sub.level === pass.level) continue
            if (!sub.plot.contains(pos.x + 0.5, pos.z + 0.5)) continue
            val state = sub.level.getBlockState(pos)
            if (state.isAir) return state
            return if (img.past(centre(sub, pos))) state else AIR
        }
        return null
    }

    @JvmStatic
    fun filterBlock(pos: BlockPos, state: BlockState): BlockState {
        val pass = PASS.get() ?: return state
        if (state.isAir) return state
        val sub = Sable.HELPER.getContaining(pass.level, pos) ?: return state
        if (pass.image) {
            val img = pass.chosen[sub] ?: return state
            return if (img.past(centre(sub, pos))) state else AIR
        }
        val images = pass.straddling[sub] ?: return state
        val c = centre(sub, pos)
        for (img in images) if (img.past(c)) return AIR
        return state
    }

    private fun centre(sub: SubLevel, pos: BlockPos): Vec3 =
        sub.logicalPose().transformPosition(Vec3(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5))

    @JvmStatic
    fun passPose(sub: SubLevel, pose: Pose3d): Pose3d {
        val pass = PASS.get() ?: return pose
        if (!pass.image) return pose
        return pass.chosen[sub]?.mapPose(pose) ?: pose
    }

    @JvmStatic
    fun passPose(sub: SubLevel, pose: Pose3dc): Pose3dc {
        val pass = PASS.get() ?: return pose
        if (!pass.image) return pose
        return pass.chosen[sub]?.mapPose(pose) ?: pose
    }

    @JvmStatic
    fun intersecting(original: Iterable<SubLevel>): Iterable<SubLevel> {
        val pass = PASS.get() ?: return original
        return if (pass.image) pass.chosen.keys else original
    }

    @JvmStatic
    fun onFlip(level: Level, subId: UUID, portal: Long) {
        val snapshot = synchronized(imageTracked) { imageTracked.toList() }
        for (e in snapshot) {
            if (e.level() !== level) continue
            val t = track(e) ?: continue
            if (t.subId == subId && t.image?.portal == portal) setImage(e, t, null)
        }
    }

    private fun track(entity: Entity): Track? = (entity as StraddleEntityExt).`bp$getStraddleTrack`() as Track?

    private fun setTrack(entity: Entity, t: Track?) {
        (entity as StraddleEntityExt).`bp$setStraddleTrack`(t)
        if (t?.image != null) imageTracked += entity else imageTracked -= entity
    }

    private fun setImage(entity: Entity, t: Track, image: StraddleImages.Image?) {
        t.image = image
        if (image != null) imageTracked += entity else imageTracked -= entity
    }

    @Suppress("UnstableApiUsage")
    private fun movement(entity: Entity): EntityMovementExtension = entity as EntityMovementExtension

    @JvmStatic
    fun kickRider(entity: Entity, position: Vec3, sub: SubLevel): Vec3? {
        val ext = entity as StraddleEntityExt
        val prev = ext.`bp$getStraddleRider`() as Rider?
        val images = StraddleImages.imagesOf(sub)
        if (images == null && prev == null) return null

        val eyeOffset = Vec3(0.0, entity.eyeHeight.toDouble(), 0.0)
        val eyeReal = sub.logicalPose().transformPosition(position.add(eyeOffset))
        val img = images?.firstOrNull { !it.crossDim && it.past(eyeReal) }
        if (img == null) {
            if (prev != null) {
                ext.`bp$setStraddleRider`(null)
                carryOld(entity, prev.image.inverse, eyeReal.subtract(eyeOffset))
            }
            return null
        }

        val placed = img.map.point(eyeReal).subtract(eyeOffset)
        if (prev == null || prev.subId != sub.uniqueId || prev.image.portal != img.portal) {
            ext.`bp$setStraddleRider`(Rider(sub.uniqueId, img, placed))
            carryOld(entity, img.map, placed)
        } else if (prev.image !== img) {
            ext.`bp$setStraddleRider`(Rider(sub.uniqueId, img, placed))
        } else {
            prev.placed = placed
        }
        return placed
    }

    private fun carryOld(entity: Entity, m: SubLevelStraddle.Mapping, now: Vec3) {
        val eyeOffset = Vec3(0.0, entity.eyeHeight.toDouble(), 0.0)
        val old = Vec3(entity.xo, entity.yo, entity.zo)
        val moved = m.point(old.add(eyeOffset)).subtract(eyeOffset)
        if (moved.distanceToSqr(now) >= old.distanceToSqr(now)) return
        entity.xo = moved.x; entity.yo = moved.y; entity.zo = moved.z
        val older = m.point(Vec3(entity.xOld, entity.yOld, entity.zOld).add(eyeOffset)).subtract(eyeOffset)
        entity.xOld = older.x; entity.yOld = older.y; entity.zOld = older.z
    }

    @JvmStatic
    fun riderOrientation(entity: Entity?, result: Quaterniond?): Quaterniond? {
        if (result == null || entity == null) return result
        val r = (entity as StraddleEntityExt).`bp$getStraddleRider`() as? Rider? ?: return result
        val vehicle = entity.vehicle ?: return result
        val sub = Sable.HELPER.getContaining(vehicle) ?: return result
        if (sub.uniqueId != r.subId) return result
        return result.premul(r.image.map.q)
    }

    fun interface Eye {
        fun call(): Vec3
    }

    @JvmStatic
    fun eyeInterpolated(entity: Entity, original: Eye): Vec3 {
        val r = (entity as StraddleEntityExt).`bp$getStraddleRider`() as? Rider? ?: return original.call()
        val back = r.image.inverse
        val eyeOffset = Vec3(0.0, entity.eyeHeight.toDouble(), 0.0)
        val x = entity.x; val y = entity.y; val z = entity.z
        val xo = entity.xo; val yo = entity.yo; val zo = entity.zo
        val now = back.point(Vec3(x, y, z).add(eyeOffset)).subtract(eyeOffset)
        val old = back.point(Vec3(xo, yo, zo).add(eyeOffset)).subtract(eyeOffset)
        entity.setPosRaw(now.x, now.y, now.z)
        entity.xo = old.x; entity.yo = old.y; entity.zo = old.z
        try {
            return r.image.map.point(original.call())
        } finally {
            entity.setPosRaw(x, y, z)
            entity.xo = xo; entity.yo = yo; entity.zo = zo
        }
    }

    @JvmStatic
    fun afterDismount(entity: Entity) {
        val ext = entity as StraddleEntityExt
        val r = ext.`bp$getStraddleRider`() as? Rider? ?: return
        if (entity.vehicle != null) return
        ext.`bp$setStraddleRider`(null)

        val m = r.image.map
        val eyeOffset = Vec3(0.0, entity.eyeHeight.toDouble(), 0.0)
        val here = entity.position()
        val mapped = m.point(here.add(eyeOffset)).subtract(eyeOffset)

        if (here.distanceToSqr(r.placed) <= mapped.distanceToSqr(r.placed)) return

        entity.setPos(mapped)
        val older = m.point(Vec3(entity.xOld, entity.yOld, entity.zOld).add(eyeOffset)).subtract(eyeOffset)
        val old = m.point(Vec3(entity.xo, entity.yo, entity.zo).add(eyeOffset)).subtract(eyeOffset)
        entity.xo = old.x; entity.yo = old.y; entity.zo = old.z
        entity.xOld = older.x; entity.yOld = older.y; entity.zOld = older.z

        val look = m.vector(Vec3.directionFromRotation(entity.xRot, entity.yRot))
        val yaw = Math.toDegrees(Mth.atan2(-look.x, look.z)).toFloat()
        val pitch = Math.toDegrees(asin(Mth.clamp(-look.y, -1.0, 1.0))).toFloat()
        val dYaw = Mth.wrapDegrees(yaw - entity.yRot)
        val dPitch = pitch - entity.xRot
        entity.yRot += dYaw
        entity.yRotO += dYaw
        entity.xRot = (entity.xRot + dPitch).coerceIn(-90f, 90f)
        entity.xRotO = (entity.xRotO + dPitch).coerceIn(-90f, 90f)
        if (entity is LivingEntity) {
            entity.yHeadRot += dYaw
            entity.yHeadRotO += dYaw
            entity.yBodyRot += dYaw
            entity.yBodyRotO += dYaw
        }
        entity.deltaMovement = m.vector(entity.deltaMovement)
    }
}
