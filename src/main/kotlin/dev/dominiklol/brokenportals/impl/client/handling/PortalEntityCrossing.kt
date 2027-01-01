package dev.dominiklol.brokenportals.impl.client.handling

import dev.dominiklol.brokenportals.impl.phys.PortalBody
import com.mojang.blaze3d.vertex.PoseStack
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRoll
import dev.dominiklol.brokenportals.impl.compat.sable.SableMomentum
import dev.dominiklol.brokenportals.impl.data.PortalSnap
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.AbstractArrowAccessor
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.CameraAccessor
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.LivingEntityLerpAccessor
import dev.dominiklol.brokenportals.impl.network.PortalPlayerSnap
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.player.RemotePlayer
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.AbstractArrow
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.*
import kotlin.math.abs
import kotlin.math.sign

object PortalEntityCrossing {
    private const val MAX_DESYNC = 3.0

    private const val HOLD_TICKS = 10

    private const val PREDICT_TICKS = 20L
    private const val MIN_BLEND_TICKS = 1.0
    private const val MAX_BLEND_TICKS = 3.0

    private class Held(
        val level: Level,
        val forward: PortalTransform,
        val back: PortalTransform,
        val exit: PortalPlane,
        val exitSide: Double,
        val until: Long,
        val ref: Entity,
        val local: LocalPlayer?,
    ) {
        var done = false

        fun beforeExit(partial: Float): Boolean =
            exit.signedDistance(ref.getEyePosition(partial)) * exitSide < 0.0
    }

    private val held = Int2ObjectOpenHashMap<Held>()

    private class Predicted(val at: Long, val pos: Vec3)

    private val predicted = Int2ObjectOpenHashMap<Predicted>()

    @JvmRecord
    private data class Arrival(val offset: Vec3, val start: Double, val duration: Double)

    private val arrivals = WeakHashMap<Entity, Arrival>()

    internal fun onPlayerSnap(data: PortalPlayerSnap) {
        val mc = Minecraft.getInstance()
        if (mc.player?.uuid?.toString() == data.uuid) return
        val level = mc.level?.takeIf { it.dimension().location().toString() == data.dimension }
            ?: ClientDimensions.all.firstOrNull { !it.closed && it.dim.location().toString() == data.dimension }?.level
            ?: return
        val player = level.getEntity(data.id) as? RemotePlayer ?: return
        if (player.isRemoved || player.uuid.toString() != data.uuid) return

        arrivals.remove(player)
        finish(held.remove(player.id))
        val feet = data.position

        val bodyOffset = Mth.wrapDegrees(player.yBodyRot - player.yHeadRot)

        PortalTeleport.snap(player, feet.x, feet.y, feet.z, data.yaw, data.pitch)

        player.xo = feet.x
        player.yo = feet.y
        player.zo = feet.z
        player.yRotO = player.yRot
        player.xRotO = player.xRot
        player.yBodyRot = data.yaw + bodyOffset
        player.yBodyRotO = player.yBodyRot
        player.xCloak = feet.x
        player.yCloak = feet.y
        player.zCloak = feet.z
        player.xCloakO = feet.x
        player.yCloakO = feet.y
        player.zCloakO = feet.z
        player.deltaMovement = data.motion

        player.lerpMotion(data.motion.x, data.motion.y, data.motion.z)
    }

    @JvmStatic
    fun onSnap(entity: Entity, data: PortalSnap) {
        val level = entity.level()
        val a = level.getBlockEntity(BlockPos.of(data.portal)) as? PortalControllerBlockEntity
        val pair = a?.let { PortalTeleport.pair(level, it) }
        val solo = !entity.isPassenger && !entity.isVehicle
        if (solo && entity !is Projectile) {
            smoothArrival(entity, data, pair?.first?.portalPlane, pair?.second)
            return
        }
        val [b, forward] = pair ?: return snap(entity, data)
        val back = b.transformTo(a) ?: return snap(entity, data)

        if (entity is Projectile && entity.vehicle == null) return snapProjectile(entity, data, forward)

        val serverFeet = Vec3(data.x, data.y, data.z)
        val eyeOffset = PortalBody.eyeOffset(entity)
        val mappedFeet = forward.point(entity.eyePosition).subtract(eyeOffset)
        if (!(mappedFeet.distanceTo(serverFeet) <= MAX_DESYNC)) return snap(entity, data)

        val group = entity.selfAndPassengers.toList()
        val local = Minecraft.getInstance().player?.takeIf { it in group }
        val ref = local ?: entity
        val exit = b.portalPlane
        val exitSide = sign(exit.signedDistance(serverFeet.add(eyeOffset)))

        for (e in group) {
            finish(held.remove(e.id))
            if (e === local) PortalTeleport.teleportClient(local, forward, roll = false) else carry(e, forward)
        }

        if (exitSide != 0.0) {
            // Entry permission can't tell us where an interpolated entity is on a two-sided portal.
            val h = Held(level, forward, back, exit, exitSide, level.gameTime + HOLD_TICKS, ref, local)
            if (h.beforeExit(0f)) {
                for (e in group) held.put(e.id, h)
                return
            }
        }
        if (local != null) cameraThrough(local, forward, back)
    }

    private fun smoothArrival(entity: Entity, data: PortalSnap, exit: PortalPlane?, transform: PortalTransform?) {
        val partial = Minecraft.getInstance().timer.getGameTimeDeltaPartialTick(
            !entity.level().tickRateManager().isEntityFrozen(entity)
        )
        val serverFeet = Vec3(data.x, data.y, data.z)
        val current = entity.position()
        val visible = renderPosition(entity, partial).add(arrivalOffset(entity, partial))
        val eyeOffset = PortalBody.eyeOffset(entity)
        fun mapped(feet: Vec3): Vec3 =
            transform?.point(feet.add(eyeOffset))?.subtract(eyeOffset) ?: feet

        val alreadyAtExit = exit != null &&
            current.distanceToSqr(serverFeet) < mapped(current).distanceToSqr(serverFeet)
        val candidate = if (alreadyAtExit) visible else mapped(visible)
        val start = if (exit == null) data.exitStart else {
            val exitSide = sign(exit.signedDistance(serverFeet.add(eyeOffset)))
            val candidateEye = candidate.add(eyeOffset)
            val onExitSide = exit.signedDistance(candidateEye) * exitSide >= 0.0
            val straddling = straddles(entity.boundingBox.move(candidate.subtract(current)), exit)
            val followsOpening = (straddling || (onExitSide && exit.containsLaterally(candidateEye))) &&
                candidate.distanceToSqr(data.exitStart) <= MAX_DESYNC * MAX_DESYNC
            val followsTracking = alreadyAtExit && onExitSide &&
                candidate.distanceToSqr(serverFeet) <= MAX_DESYNC * MAX_DESYNC
            if (followsOpening || followsTracking) candidate else data.exitStart
        }

        if (!alreadyAtExit && transform != null) {
            entity.deltaMovement = transform.vector(entity.deltaMovement)
            SableMomentum.mapInherited(entity, transform)
        }

        snap(entity, data)

        val offset = start.subtract(serverFeet)
        if (offset.lengthSqr() < 1e-8) return
        val duration = (offset.length() / data.crossingSpeed.coerceAtLeast(0.01))
            .coerceIn(MIN_BLEND_TICKS, MAX_BLEND_TICKS)
        arrivals[entity] = Arrival(offset, entity.tickCount.toDouble() + partial, duration)
    }

    internal fun arrivalOffset(entity: Entity, partial: Float): Vec3 {
        (val offset, val start, val duration) = arrivals[entity] ?: return Vec3.ZERO
        val remaining = 1.0 - (entity.tickCount.toDouble() + partial - start) / duration
        if (remaining <= 0.0) {
            arrivals.remove(entity)
            return Vec3.ZERO
        }
        return offset.scale(remaining.coerceAtMost(1.0))
    }

    private fun snap(entity: Entity, data: PortalSnap) {
        arrivals.remove(entity)
        for (e in entity.selfAndPassengers.toList()) finish(held.remove(e.id))
        PortalTeleport.snap(entity, data.x, data.y, data.z, data.yaw, data.pitch)
    }

    private fun snapProjectile(e: Projectile, data: PortalSnap, forward: PortalTransform) {
        val server = Vec3(data.x, data.y, data.z)
        val p = predicted.remove(e.id)
        if (p != null && e.level().gameTime - p.at <= PREDICT_TICKS) {
            val fix = server.subtract(p.pos)
            if (fix.lengthSqr() <= MAX_DESYNC * MAX_DESYNC) {
                shift(e, fix)
                return
            }
        }
        e.deltaMovement = forward.vector(e.deltaMovement)
        if (e is AbstractArrow) (e as Any as AbstractArrowAccessor).`bp$setInGround`(false)
        snap(e, data)
    }

    private fun shift(e: Entity, d: Vec3) {
        if (d.lengthSqr() < 1.0e-6) return
        e.setPos(e.x + d.x, e.y + d.y, e.z + d.z)
        e.xo += d.x; e.yo += d.y; e.zo += d.z
        e.xOld += d.x; e.yOld += d.y; e.zOld += d.z
    }

    @JvmStatic
    fun afterClientTick(entity: Entity) {
        if (entity !is Projectile || entity.isRemoved || entity.isPassenger) return
        val level = entity.level()
        if (!level.isClientSide) return

        val now = level.gameTime
        if (predicted.size > 32) {
            val it = predicted.int2ObjectEntrySet().iterator()
            while (it.hasNext()) if (now - it.next().value.at > PREDICT_TICKS) it.remove()
        }

        val from = Vec3(entity.xo, entity.yo, entity.zo)
        val to = entity.position()
        if (from.distanceToSqr(to) < 1.0e-8) return

        for (p in ClientPortalRegistry.snapshot(level)) {
            if (p.exitOnly || p.isRemoved || p.isCrossDimension || p.linkedPos == null) continue
            if (!p.acceptsFrom(from) || !p.portalPlane.crosses(from, to)) continue
            val [_, t] = PortalTeleport.pair(level, p) ?: continue
            carry(entity, t)
            predicted.put(entity.id, Predicted(now, entity.position()))
            return
        }
    }

    private fun carry(e: Entity, t: PortalTransform) {
        val offset = PortalBody.crossOffset(e)
        fun feet(x: Double, y: Double, z: Double) = t.point(Vec3(x, y, z).add(offset)).subtract(offset)

        val target = Vec3(e.lerpTargetX(), e.lerpTargetY(), e.lerpTargetZ())
        val lerping = target.distanceToSqr(e.position()) > 1e-10
        val [targetYaw, targetPitch] = t.rotateLook(e.lerpTargetYRot(), e.lerpTargetXRot())
        val steps = (e as? LivingEntityLerpAccessor)?.`bp$getLerpSteps`() ?: 3

        val now = feet(e.x, e.y, e.z)
        val old = feet(e.xo, e.yo, e.zo)
        val older = feet(e.xOld, e.yOld, e.zOld)

        val [newYaw, newPitch] = t.rotateLook(e.yRot, e.xRot)
        val dYaw = Mth.wrapDegrees(newYaw - e.yRot)
        val dPitch = newPitch - e.xRot

        e.setPos(now.x, now.y, now.z)
        e.xo = old.x; e.yo = old.y; e.zo = old.z
        e.xOld = older.x; e.yOld = older.y; e.zOld = older.z

        e.yRot += dYaw; e.yRotO += dYaw
        e.xRot = (e.xRot + dPitch).coerceIn(-90f, 90f)
        e.xRotO = (e.xRotO + dPitch).coerceIn(-90f, 90f)

        if (e is LivingEntity) {
            e.yHeadRot += dYaw; e.yHeadRotO += dYaw
            e.yBodyRot += dYaw; e.yBodyRotO += dYaw
            val acc = e as LivingEntityLerpAccessor
            if (acc.`bp$getLerpHeadSteps`() > 0) acc.`bp$setLerpYHeadRot`(acc.`bp$getLerpYHeadRot`() + dYaw)
        }

        e.deltaMovement = t.vector(e.deltaMovement)

        // SAFETY: Sable may or may not be installed, and SableMomentum accounts for that
        SableMomentum.mapInherited(e, t)

        if (lerping && steps > 0) {
            val to = feet(target.x, target.y, target.z)
            e.lerpTo(to.x, to.y, to.z, targetYaw, targetPitch, steps)
        }
    }

    private fun cameraThrough(local: LocalPlayer, forward: PortalTransform, back: PortalTransform) {
        val [oldYaw, oldPitch] = back.rotateLook(local.yRot, local.xRot)
        PortalRoll.onTeleport(forward, oldYaw, oldPitch)
        PortalTeleport.clientTeleported = true
    }

    private fun finish(h: Held?) {
        if (h == null || h.done) return
        h.done = true
        h.local?.let { cameraThrough(it, h.forward, h.back) }
    }

    private fun heldFor(entity: Entity, partial: Float): Held? {
        if (held.isEmpty()) return null
        val h = held.get(entity.id) ?: return null
        if (!h.done) {
            val over = entity.isRemoved || h.ref.isRemoved || entity.level() !== h.level || h.level.gameTime > h.until ||
                !h.beforeExit(partial)
            if (over) finish(h)
        }
        if (h.done) {
            held.remove(entity.id)
            return null
        }
        return h
    }

    @JvmStatic
    fun adjustCamera(camera: Camera) {
        val player = Minecraft.getInstance().player ?: return
        val h = heldFor(player, camera.partialTickTime) ?: return
        val acc = camera as CameraAccessor
        val [yaw, pitch] = h.back.rotateLook(camera.yRot, camera.xRot)
        acc.`bp$SetPosition`(h.back.point(camera.position))
        acc.`bp$SetRotation`(yaw, pitch)
    }

    @JvmStatic
    fun copyVisible(entity: Entity, frustum: Frustum): Boolean {
        if (!held.isEmpty()) {
            val h = held.get(entity.id)
            if (h != null && !h.done) return true
        }
        val bounds = entity.boundingBoxForCulling

        val offset = arrivalOffset(entity, 0f)
        val box = if (offset == Vec3.ZERO) bounds else bounds.minmax(bounds.move(offset))
        if (box !== bounds && frustum.isVisible(box)) return true

        val level = entity.level()
        for (p in portals(level)) {
            if (!straddles(box, p.portalPlane)) continue
            val [_, t] = PortalTeleport.pair(level, p) ?: continue
            if (frustum.isVisible(mapBox(box, t))) return true
        }
        return false
    }

    @JvmStatic
    fun mapBox(box: AABB, t: PortalTransform): AABB {
        val a = t.point(Vec3(box.minX, box.minY, box.minZ))
        val b = t.point(Vec3(box.maxX, box.maxY, box.maxZ))
        return AABB(a, b)
    }

    private var portalsLevel: Level? = null
    private var portalsAt = 0L
    private var portals: List<PortalControllerBlockEntity> = emptyList()

    private fun portals(level: Level): List<PortalControllerBlockEntity> {
        val now = System.nanoTime()
        if (level !== portalsLevel || now - portalsAt > 4_000_000L) {
            portals = ClientPortalRegistry.snapshot(level).filter { it.shouldRender && !it.isCrossDimension }
            portalsLevel = level
            portalsAt = now
        }
        return portals
    }

    @JvmStatic
    fun render(entity: Entity, camX: Double, camY: Double, camZ: Double, partial: Float, pose: PoseStack, draw: Runnable) {
        val mc = Minecraft.getInstance()
        if (entity === mc.cameraEntity && entity.isSpectator && mc.options.cameraType.isFirstPerson) return
        val cam = Vec3(camX, camY, camZ)
        val offset = arrivalOffset(entity, partial)
        val at = renderPosition(entity, partial).add(offset)
        val box = entity.boundingBox.move(at.subtract(entity.position()))

        val eye = selfEye(entity, partial)

        val hideSelf = PortalRenderer.isRenderingPortal() && nearCamera(eye, cam)

        val h = heldFor(entity, partial)
        if (h != null) {
            drawThrough(h.back, cam, pose, draw, eye)
            if (straddles(box, h.exit) && !hideSelf) draw.run()
            return
        }

        if (!hideSelf) drawAtOffset(pose, offset, draw)

        val level = entity.level()
        for (p in portals(level)) {
            if (!straddles(box, p.portalPlane)) continue
            if (p.noSelfRender && entity === mc.cameraEntity) continue
            val [_, t] = PortalTeleport.pair(level, p) ?: continue
            drawThrough(t, cam, pose, draw, eye, offset)
        }
    }

    private fun renderPosition(entity: Entity, partial: Float): Vec3 = Vec3(
        Mth.lerp(partial.toDouble(), entity.xOld, entity.x),
        Mth.lerp(partial.toDouble(), entity.yOld, entity.y),
        Mth.lerp(partial.toDouble(), entity.zOld, entity.z),
    )

    private fun drawAtOffset(pose: PoseStack, offset: Vec3, draw: Runnable) {
        if (offset == Vec3.ZERO) return draw.run()
        pose.pushPose()
        pose.translate(offset.x, offset.y, offset.z)
        try {
            draw.run()
        } finally {
            pose.popPose()
        }
    }

    private fun selfEye(entity: Entity, partial: Float): Vec3? {
        val mc = Minecraft.getInstance()
        if (entity !== mc.cameraEntity || !mc.options.cameraType.isFirstPerson) return null
        return entity.getEyePosition(partial)
    }

    private fun nearCamera(eye: Vec3?, cam: Vec3): Boolean =
        eye != null && eye.distanceToSqr(cam) < PortalRenderer.SELF_HIDE_RADIUS * PortalRenderer.SELF_HIDE_RADIUS

    private fun drawThrough(
        t: PortalTransform, cam: Vec3, pose: PoseStack, draw: Runnable, eye: Vec3? = null, offset: Vec3 = Vec3.ZERO,
    ) {
        if (eye != null && nearCamera(t.point(eye), cam)) return
        val shift = t.point(cam).subtract(cam)
        pose.pushPose()
        pose.translate(shift.x, shift.y, shift.z)
        if (!t.isTranslation) pose.mulPose(t.rotationQuaternion())
        pose.translate(offset.x, offset.y, offset.z)
        try {
            draw.run()
        } finally {
            pose.popPose()
        }
    }

    @JvmStatic
    fun straddles(box: AABB, plane: PortalPlane): Boolean {
        if (!plane.hasArea || !box.intersects(plane.quadBox.inflate(0.05))) return false

        val radius = (abs(plane.normal.x) * box.xsize + abs(plane.normal.y) * box.ysize +
            abs(plane.normal.z) * box.zsize) * 0.5

        return abs(plane.signedDistance(box.center)) < radius
    }

    @JvmStatic
    fun clear() {
        arrivals.clear()
        held.clear()
        predicted.clear()
    }
}
