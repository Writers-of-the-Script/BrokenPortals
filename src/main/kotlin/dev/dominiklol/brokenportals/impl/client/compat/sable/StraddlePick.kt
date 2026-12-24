package dev.dominiklol.brokenportals.impl.client.compat.sable

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension
import dev.ryanhcode.sable.sublevel.ClientSubLevel
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Position
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.*

object StraddlePick {
    private var hitSub: ClientSubLevel? = null
    private var hitView: SubLevelStraddleClient.View? = null
    private var hitPos: BlockPos? = null

    @JvmStatic
    fun outlineView(pos: BlockPos): Pair<ClientSubLevel, SubLevelStraddleClient.View>? {
        val sub = hitSub ?: return null
        val view = hitView ?: return null
        return if (pos == hitPos) sub to view else null
    }

    @JvmStatic
    fun update(partial: Float) {
        hitSub = null; hitView = null; hitPos = null
        if (SubLevelStraddleClient.isEmpty()) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val level = mc.level ?: return
        val cam = mc.getCameraEntity() ?: return
        val container = SubLevelContainer.getContainer(level) ?: return

        val eye = cam.getEyePosition(partial)
        val dir = cam.getViewVector(partial)
        val blockReach = player.blockInteractionRange()
        val entityReach = player.entityInteractionRange()

        val stock = dropClippedHit(level, cam, eye, dir, blockReach, mc.hitResult)
        var best: HitResult? = stock
        var bestDist = worldDistance(level, eye, stock) ?: Double.MAX_VALUE
        var bestSub: ClientSubLevel? = null
        var bestView: SubLevelStraddleClient.View? = null

        for (s in container.allSubLevels) {
            val sub = s ?: continue
            if (sub.isRemoved) continue
            val views = SubLevelStraddleClient.viewsOf(sub) ?: continue
            for (view in views) {
                val clip = view.image
                if (side(clip, eye) < 0.0) continue

                val imagePose = Pose3d(sub.renderPose())
                view.q.transform(imagePose.position()).add(view.t)
                imagePose.orientation().premul(view.q)

                fun segment(len: Double): Vec3 {
                    val end = eye.add(dir.scale(len))
                    val d0 = side(clip, eye)
                    val d1 = side(clip, end)
                    return if (d1 >= 0.0) end else eye.lerp(end, d0 / (d0 - d1))
                }

                val from = imagePose.transformPositionInverse(eye)

                val blockTo = imagePose.transformPositionInverse(segment(blockReach))
                val bh = level.clip(ClipContext(from, blockTo, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, cam))
                if (bh.type == HitResult.Type.BLOCK && owns(level, sub, bh.blockPos)) {
                    val d = bh.location.distanceTo(from)
                    if (d < bestDist) {
                        best = bh; bestDist = d; bestSub = sub; bestView = view
                    }
                }

                val entityTo = imagePose.transformPositionInverse(segment(entityReach))
                val eh = ProjectileUtil.getEntityHitResult(
                    cam, from, entityTo, AABB(from, entityTo).inflate(1.0),
                    { e -> !e.isSpectator && e.isPickable && owns(level, sub, e.blockPosition()) },
                    entityReach * entityReach,
                )
                if (eh != null) {
                    val d = eh.location.distanceTo(from)
                    if (d < bestDist) {
                        best = eh; bestDist = d; bestSub = sub; bestView = view
                    }
                }
            }
        }

        if (best !== mc.hitResult) {
            mc.hitResult = best ?: BlockHitResult.miss(eye.add(dir.scale(blockReach)), Direction.getNearest(dir.x, dir.y, dir.z), BlockPos.containing(eye.add(dir.scale(blockReach))))
            mc.crosshairPickEntity = (best as? EntityHitResult)?.entity
        }
        if (bestSub != null && best is BlockHitResult) {
            hitSub = bestSub; hitView = bestView; hitPos = best.blockPos
        }
    }

    private fun dropClippedHit(level: ClientLevel, cam: Entity, eye: Vec3, dir: Vec3, reach: Double, hit: HitResult?): HitResult? {
        if (hit !is BlockHitResult || hit.type != HitResult.Type.BLOCK) return hit
        val sub = SableCompanion.INSTANCE.getContaining(level, hit.blockPos) as? ClientSubLevel ?: return hit
        val views = SubLevelStraddleClient.viewsOf(sub) ?: return hit
        val world = sub.renderPose().transformPosition(hit.location)
        if (views.none { side(it.real, world) < 0.0 }) return hit

        val ctx = ClipContext(eye, eye.add(dir.scale(reach)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, cam)
        @Suppress("KotlinConstantConditions")
        (ctx as ClipContextExtension).`sable$setIgnoredSubLevel`(sub)
        return level.clip(ctx)
    }

    @JvmStatic
    fun worldDistance(level: ClientLevel, eye: Vec3, hit: HitResult?): Double? {
        if (hit == null || hit.type == HitResult.Type.MISS) return null
        val world = SableCompanion.INSTANCE.projectOutOfSubLevel(level, hit.location as Position)
        return world.distanceTo(eye)
    }

    private fun owns(level: ClientLevel, sub: ClientSubLevel, pos: BlockPos): Boolean =
        SableCompanion.INSTANCE.getContaining(level, pos) === sub

    private fun side(clip: SubLevelStraddleClient.Clip, p: Vec3): Double =
        (p.x - clip.p.x) * clip.n.x + (p.y - clip.p.y) * clip.n.y + (p.z - clip.p.z) * clip.n.z
}
