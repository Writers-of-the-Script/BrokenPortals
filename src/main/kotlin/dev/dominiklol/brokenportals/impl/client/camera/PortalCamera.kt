package dev.dominiklol.brokenportals.impl.client.camera

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.block.maskOpenAt
import dev.dominiklol.brokenportals.impl.client.handling.PortalEntityCrossing
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.client.renderer.PortalExitSmoothing
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.CameraAccessor
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.thebrokenscript.brokencore.impl.compat.immersivePtl.ImmPtlCompat
import kotlin.math.abs
import kotlin.math.sqrt

object PortalCamera {
    private const val NEAR_RADIUS = 2.0

    private val seenKeys = LongOpenHashSet()

    @JvmField
    var cameraBobWindow = false

    @JvmField
    var minPlaneDistance = 0.01
    private const val HOLD_DISTANCE = 0.6

    private val lastSide = Long2IntOpenHashMap()
    private var lastLevel: Level? = null

    @JvmRecord
    private data class ExitFrame(
        val player: LocalPlayer,
        val portal: PortalControllerBlockEntity,
        val side: Int,
    )

    private var exitFrame: ExitFrame? = null

    internal fun onExit(player: LocalPlayer, portal: PortalControllerBlockEntity, side: Int) {
        exitFrame = if (side == 0) null else ExitFrame(player, portal, side)
    }

    internal fun clearExit() {
        exitFrame?.let { lastSide.remove(it.portal.blockPos.asLong()) }
        exitFrame = null
    }

    @JvmField
    var trace = false

    @JvmField
    var reduceBobNearPortals = true

    @JvmStatic
    var bobFactor = 1.0
        private set

    private const val BOB_OFF_DISTANCE = 1.0
    private const val BOB_FULL_DISTANCE = 2.0

    private val LOGGER = LogUtils.getLogger()
    private val history = ArrayDeque<String>()
    private var traceAfter = 0
    private var lastNanos = 0L

    @JvmStatic
    fun adjust(camera: Camera) {
        if (ImmPtlCompat.isRenderingPortal()) return
        PortalEntityCrossing.adjustCamera(camera)
        keepOffPlanes(camera)
    }

    private fun keepOffPlanes(camera: Camera) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return clearExit()
        val teleported = PortalTeleport.clientTeleported

        if (level !== lastLevel || teleported) {
            lastSide.clear()
            lastLevel = level
        }

        val original = camera.position
        val exit = consumeExitFrame(mc, camera, level)
        val exitPlane = exit?.portal?.portalPlane

        val reference = if (exit != null && exitPlane != null) {
            val outward = exitPlane.normal.scale(exit.side.toDouble())
            val clearance = (exitPlane.signedDistance(original) * exit.side - minPlaneDistance).coerceAtLeast(0.0)
            PortalExitSmoothing.limitInwardOffset(outward, clearance)
            keepOnSide(original, exitPlane, exit.side)
        } else original

        val smoothing = PortalExitSmoothing.current(reference)
        val nearby = ClientPortalRegistry.near(level, reference, NEAR_RADIUS + smoothing.length() + 0.2)
        updateBobFactor(nearby, reference)
        val bob = bobOffset(camera)
        var pos = reference.add(smoothing).add(bob)
        if (exit != null && exitPlane != null) pos = keepOnSide(pos, exitPlane, exit.side)

        var nearest: PortalControllerBlockEntity? = null
        seenKeys.clear()

        for (a in nearby) {
            if (a === exit?.portal) continue
            if (a.noRender || !a.hasOpenAperture) continue
            val key = a.blockPos.asLong()
            val plane = a.portalPlane
            if (!plane.containsLaterally(pos)) continue
            if (!a.maskOpenAt(pos, plane) && !a.maskOpenAt(reference, plane)) continue
            seenKeys.add(key)

            val dEye = plane.signedDistance(reference)
            val eyeSide = if (dEye >= 0.0) 1 else -1
            val previous = if (lastSide.containsKey(key)) lastSide.get(key) else eyeSide

            val side = if (previous != eyeSide && abs(dEye) < HOLD_DISTANCE && shouldTeleportFrom(a, plane, reference, dEye, previous)) {
                previous
            } else {
                eyeSide
            }
            lastSide.put(key, side)

            pos = keepOnSide(pos, plane, side)
            if (trace && (nearest == null || abs(dEye) < abs(nearest.portalPlane.signedDistance(reference)))) nearest = a
        }

        if (exit != null && exitPlane != null) {
            val key = exit.portal.blockPos.asLong()
            seenKeys.add(key)
            lastSide.put(key, exit.side)
            pos = keepOnSide(pos, exitPlane, exit.side)
        }

        if (lastSide.size > seenKeys.size) lastSide.keys.removeIf { it !in seenKeys }

        val unbobbed = pos.subtract(bob)

        var adjusted = if (exit != null && exitPlane != null) keepOnSide(unbobbed, exitPlane, exit.side) else unbobbed
        val player = mc.player
        if (smoothing.lengthSqr() > 1e-12 && player != null && camera.entity === player &&
            !(camera as CameraAccessor).`bp$isDetached`() && !player.isSpectator) {
            adjusted = keepOutOfWalls(level, player, reference, adjusted)
        }
        if (adjusted.distanceToSqr(original) > 1e-12) (camera as CameraAccessor).`bp$SetPosition`(adjusted)

        if (trace) trace(teleported, exit?.portal ?: nearest, original, adjusted, smoothing)
    }

    private fun keepOutOfWalls(level: Level, player: LocalPlayer, from: Vec3, to: Vec3): Vec3 {
        val movement = to.subtract(from)
        val length = movement.length()

        if (length <= 1e-6) return to

        val context = CollisionContext.of(player)

        val hit = BlockGetter.traverseBlocks(from, to, Unit, { _, pos ->
            level.getBlockState(pos).getCollisionShape(level, pos, context).clip(from, to, pos)?.location
        }, { null }) ?: return to

        return from.add(movement.scale(((from.distanceTo(hit) - 0.001) / length).coerceIn(0.0, 1.0)))
    }

    internal fun crossingEye(camera: Camera, player: LocalPlayer, partial: Float): Vec3 {
        if (camera.entity !== player || !Minecraft.getInstance().options.cameraType.isFirstPerson) {
            return player.getEyePosition(partial)
        }

        val acc = camera as CameraAccessor
        val height = Mth.lerp(partial, acc.`bp$getEyeHeightOld`(), acc.`bp$getEyeHeight`()).toDouble()
        val t = partial.toDouble()

        return Vec3(
            Mth.lerp(t, player.xOld, player.x),
            Mth.lerp(t, player.yOld, player.y) + height,
            Mth.lerp(t, player.zOld, player.z),
        )
    }

    private fun consumeExitFrame(mc: Minecraft, camera: Camera, level: Level): ExitFrame? {
        val exit = exitFrame ?: return null
        if (camera.entity !== mc.player) return null
        exitFrame = null
        if (camera.entity !== exit.player || exit.portal.level !== level || exit.portal.isRemoved ||
            (camera as CameraAccessor).`bp$isDetached`() || exit.portal.noRender) return null
        return exit
    }

    private fun keepOnSide(pos: Vec3, plane: PortalPlane, side: Int): Vec3 {
        val distance = plane.signedDistance(pos)
        return if (side * distance < minPlaneDistance) {
            pos.add(plane.normal.scale(side * minPlaneDistance - distance))
        } else pos
    }

    private fun trace(teleported: Boolean, portal: PortalControllerBlockEntity?, eye: Vec3, cam: Vec3, smoothing: Vec3) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0.0 else (now - lastNanos) / 1e6
        lastNanos = now
        val line = if (portal == null) {
            "dt=%.1fms no portal  smooth=%.3f".format(dt, smoothing.length())
        } else {
            val plane = portal.portalPlane
            "dt=%.1fms %s eyeD=%+.3f camD=%+.3f held=%s smooth=%.3f".format(
                dt, portal.blockPos.toShortString(), plane.signedDistance(eye), plane.signedDistance(cam),
                lastSide.get(portal.blockPos.asLong()), smoothing.length()
            )
        }
        if (teleported) {
            history.forEach { LOGGER.info("[portal-cam] before {}", it) }
            history.clear()
            LOGGER.info("[portal-cam] TELEPORT {}", line)
            traceAfter = 30
            return
        }
        if (traceAfter > 0) {
            traceAfter--
            LOGGER.info("[portal-cam] after  {}", line)
            return
        }
        history.addLast(line)
        if (history.size > 15) history.removeFirst()
    }

    private fun updateBobFactor(nearby: List<PortalControllerBlockEntity>, eye: Vec3) {
        var target = 1.0
        if (reduceBobNearPortals) {
            var nearestSqr = BOB_FULL_DISTANCE * BOB_FULL_DISTANCE
            for (a in nearby) {
                if (a.noRender || !a.hasOpenAperture) continue
                val d = a.portalPlane.box.distanceToSqr(eye)
                if (d < nearestSqr) nearestSqr = d
            }
            target = ((sqrt(nearestSqr) - BOB_OFF_DISTANCE) / (BOB_FULL_DISTANCE - BOB_OFF_DISTANCE)).coerceIn(0.0, 1.0)
        }
        bobFactor = if (target < bobFactor) target else Mth.lerp(0.1, bobFactor, target)
    }

    private fun bobOffset(camera: Camera): Vec3 {
        val mc = Minecraft.getInstance()
        if (!mc.options.bobView().get()) return Vec3.ZERO
        val player = mc.cameraEntity as? Player ?: return Vec3.ZERO
        val partial = camera.partialTickTime

        val f = player.walkDist - player.walkDistO
        val f1 = -(player.walkDist + f * partial)
        val f2 = Mth.lerp(partial, player.oBob, player.bob) * bobFactor.toFloat()
        val tx = Mth.sin(f1 * Mth.PI) * f2 * 0.5f
        val ty = -abs(Mth.cos(f1 * Mth.PI) * f2)
        if (tx == 0f && ty == 0f) return Vec3.ZERO

        val left = camera.leftVector
        val up = camera.upVector
        return Vec3(
            (tx * left.x() - ty * up.x()).toDouble(),
            (tx * left.y() - ty * up.y()).toDouble(),
            (tx * left.z() - ty * up.z()).toDouble(),
        )
    }

    private fun shouldTeleportFrom(a: PortalControllerBlockEntity, plane: PortalPlane, pos: Vec3, d: Double, side: Int): Boolean {
        if (a.exitOnly || !a.maskOpenAt(pos, plane) || PortalRouteClient.destination(a) == null) return false
        val onOldSide = pos.add(plane.normal.scale(side * 0.1 - d))
        return a.acceptsFrom(onOldSide)
    }
}
