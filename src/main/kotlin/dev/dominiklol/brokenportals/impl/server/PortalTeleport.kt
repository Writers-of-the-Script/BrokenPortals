package dev.dominiklol.brokenportals.impl.server

import dev.dominiklol.brokenportals.impl.block.EyeCrossing
import dev.dominiklol.brokenportals.impl.block.maskOpenAt
import dev.dominiklol.brokenportals.impl.phys.PortalBody
import dev.dominiklol.brokenportals.api.*
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.action.PortalMotions
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.camera.PortalCamera
import dev.dominiklol.brokenportals.impl.client.compat.simulated.StaffPortalHooks
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.crossdim.SeamlessDimSwitch
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.client.renderer.PortalExitSmoothing
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRoll
import dev.dominiklol.brokenportals.impl.client.handling.PortalMoveGuard
import dev.dominiklol.brokenportals.impl.compat.highspeed.HighSpeedCompat
import dev.dominiklol.brokenportals.impl.compat.sable.SableMomentum
import dev.dominiklol.brokenportals.impl.crossdim.SeamlessDimServer
import dev.dominiklol.brokenportals.impl.data.PortalReject
import dev.dominiklol.brokenportals.impl.far.FarChunkSender
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.CameraAccessor
import dev.dominiklol.brokenportals.impl.phys.PortalFling
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.GlobalPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.RelativeMovement
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.callCancelable
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.lang.ref.WeakReference
import java.util.*
import kotlin.math.abs
import kotlin.math.sign

@ForceRuntimeInit
object PortalTeleport {
    private const val MAX_REQUEST_DISTANCE = 5.5
    private const val MAX_FRAME_STEP_SQR = 40.0 * 40.0
    private const val CROSSING_EPS = 1e-6

    private var checkFrame = 0
    private var lastCheckFrame = Int.MIN_VALUE
    private const val MAX_PORTAL_STEP_SQR = 4.0 * 4.0

    private val lastPortalTeleport = HashMap<UUID, Long>()

    @JvmRecord
    private data class PendingSweep(val level: ServerLevel, val portal: PortalControllerBlockEntity, val tick: Long)

    private val pendingSweeps = WeakHashMap<ServerPlayer, PendingSweep>()

    init {
        PlatformUtil.onServerTickEnd { server ->
            val entries = pendingSweeps.entries.iterator()
            while (entries.hasNext()) {
                val [player, sweep] = entries.next()
                if (sweep.level.server !== server) continue
                if (player.isRemoved || player.serverLevel() !== sweep.level) {
                    entries.remove()
                    continue
                }
                if (sweep.level.gameTime <= sweep.tick) continue
                entries.remove()
                val pos = sweep.portal.blockPos
                if (sweep.level.isLoaded(pos) && sweep.level.getBlockEntity(pos) === sweep.portal) {
                    handleRequest(player, pos, waitForSweep = false)
                } else {
                    reject(player, pos, "moving portal unloaded")
                }
            }
        }
    }

    @JvmRecord
    data class Result(val pos: Vec3, val yaw: Float, val pitch: Float, val motion: Vec3)

    fun map(entity: Entity, transform: PortalTransform): Result {
        val eye = transform.point(entity.eyePosition)
        val [yaw, pitch] = transform.rotateLook(entity.yRot, entity.xRot)
        return Result(
            eye.subtract(PortalBody.eyeOffset(entity)),
            yaw, pitch,
            transform.velocity(entity.eyePosition, entity.deltaMovement)
        )
    }

    @JvmStatic
    fun recentlyTeleported(player: ServerPlayer, ticks: Int = 20): Boolean {
        val t = lastPortalTeleport[player.uuid] ?: return false
        return player.serverLevel().gameTime - t < ticks
    }

    fun pair(level: Level, a: PortalControllerBlockEntity): Pair<PortalControllerBlockEntity, PortalTransform>? {
        val b = a.partner()?.takeIf { it.level === level } ?: return null
        val t = a.transformTo(b) ?: return null
        return b to t
    }

    private fun serverPair(a: PortalControllerBlockEntity, player: ServerPlayer): Pair<PortalControllerBlockEntity, PortalTransform>? {
        val b = PortalRoutes.partner(player.serverLevel().server, a, player) ?: return null
        val t = a.transformTo(b) ?: return null
        if (b.transformTo(a) == null) return null
        return b to t
    }

    @JvmField
    var clientTeleported = false

    private var lastFrameEye: Vec3? = null
    private var lastFrameLevel: Level? = null
    private var lastFramePlayer = WeakReference<LocalPlayer>(null)

    @JvmRecord
    private data class PendingMove(
        val player: LocalPlayer,
        val level: Level,
        val feet: Vec3,
        val eye: Vec3,
        val crossings: List<Crossing>,
        val send: (BlockPos) -> Unit,
    )

    private var pendingMove: PendingMove? = null

    @Suppress("FunctionName")
    interface ClientPositionSync {
        fun `bp$sendPortalStopPosition`()
    }

    @JvmStatic
    fun clientFrame(player: LocalPlayer, camera: Camera, partial: Float, send: (BlockPos) -> Unit) {
        val move = pendingMove

        if (move != null) {
            if (move.player !== player || move.level !== player.level()) {
                pendingMove = null
            } else {
                val hit = move.crossings.first()
                val portal = hit.portal
                val plane = portal.portalPlane
                val viewEye = PortalCamera.crossingEye(camera, player, partial)

                if (portal.isRemoved || hit.plane.signedDistance(hit.from) * plane.signedDistance(viewEye) <= 0.0) {
                    finishClientMove(player, partial)
                }

                return
            }
        }

        checkFrame++
        val level = player.level()
        if (checkFrame % 64 == 0) forcedStops.entries.removeIf { it.value.until <= player.tickCount }
        val eye = PortalCamera.crossingEye(camera, player, partial)
        val from = lastFrameEye
        lastFrameEye = eye

        if (from == null || lastFrameLevel !== level || lastFramePlayer.get() !== player) {
            lastFrameLevel = level
            lastFramePlayer = WeakReference(player)
            return
        }
        if (player.isPassenger || player.isSpectator) return
        if (from.distanceToSqr(eye) > MAX_FRAME_STEP_SQR) return

        val unbroken = lastCheckFrame == checkFrame - 1
        lastCheckFrame = checkFrame
        if (!unbroken) return

        var crossings: MutableList<Crossing>? = null
        PortalMotions.forEachMovingPortal(level, from) { portal, movement ->
            if (movement.lengthSqr() > MAX_PORTAL_STEP_SQR) return@forEachMovingPortal
            val hit = crossing(portal, from.add(movement), eye) ?: return@forEachMovingPortal
            val hits = crossings ?: ArrayList<Crossing>().also { crossings = it }
            hits.add(hit)
        }

        crossings?.let { clientCrossings(player, partial, eye, it, send) }
    }

    @JvmStatic
    fun clientMove(player: LocalPlayer, from: Vec3, send: (BlockPos) -> Unit) {
        val eye = player.eyePosition
        if (player.isPassenger || player.isSpectator || from == eye) return

        val level = player.level()
        val crossings = ClientPortalRegistry.snapshot(level).mapNotNull { portalControllerBlockEntity ->
            val hit = crossing(portalControllerBlockEntity, from, eye) ?: return@mapNotNull null
            hit.takeIf { PortalRouteClient.destination(it.portal) != null }
        }.sortedBy { it.fraction }

        if (crossings.isNotEmpty()) pendingMove = PendingMove(player, level, player.position(), eye, crossings, send)
    }

    @JvmStatic
    fun beforeClientMove(player: LocalPlayer) {
        finishClientMove(player, 1f)
    }

    private fun finishClientMove(player: LocalPlayer, partial: Float) {
        (val player1 = player, val level, val feet, val eye, val crossings, val send) = pendingMove ?: return
        pendingMove = null
        if (player1 !== player || level !== player.level() || player.isPassenger || player.isSpectator) return
        val displacement = feet.distanceToSqr(player.position())
        if (displacement > MAX_FRAME_STEP_SQR) return
        val changed = displacement > CROSSING_EPS * CROSSING_EPS
        val end = if (changed) player.eyePosition else eye
        val valid = crossings.mapNotNull { hit ->
            val portal = hit.portal
            if (portal.isRemoved) return@mapNotNull null
            if (!portal.mounted) {
                if (changed || (portal.apertureMask != null &&
                        !portal.maskOpenAt(hit.from.lerp(end, hit.fraction), hit.plane))) return@mapNotNull null
                return@mapNotNull hit
            }
            val start = PortalMotions.carryPoint(hit.from, hit.plane, portal.portalPlane)
            crossing(portal, start, end)
        }
        if (valid.isEmpty()) return
        lastFrameEye = null
        clientCrossings(player, partial, end, valid, send)
    }

    @JvmRecord
    private data class Crossing(
        val portal: PortalControllerBlockEntity, val from: Vec3, val fraction: Double, val plane: PortalPlane,
    )

    private fun crossing(portal: PortalControllerBlockEntity, from: Vec3, to: Vec3): Crossing? {
        val start = portal.crossingStart(from, to, relative = false) ?: return null
        val plane = portal.portalPlane
        val fraction = plane.crossingFraction(start, to) ?: return null
        if (portal.apertureMask != null && !portal.maskOpenAt(start.lerp(to, fraction), plane)) return null
        return Crossing(portal, start, fraction, plane)
    }

    private fun clientCrossings(
        player: LocalPlayer, partial: Float, eye: Vec3, crossings: List<Crossing>, send: (BlockPos) -> Unit,
    ) {
        val level = player.level()
        for ((portal, from) in crossings.sortedBy { it.fraction }) {
            val route = PortalRouteClient.destination(portal) ?: continue
            val key = GlobalPos.of(level.dimension(), portal.blockPos)
            val entrySide = if (portal.portalPlane.signedDistance(from) >= 0.0) 1 else -1
            val forced = forcedStops[key]
            if (forced != null && player.tickCount >= forced.until) forcedStops.remove(key)
            val until = blocked[key]
            if (until != null && player.tickCount >= until) blocked.remove(key)
            if (forcedStops[key]?.side == entrySide || key in blocked) {
                stopAtPlane(player, portal.portalPlane, from)
                return
            }

            if (route.dimension() != level.dimension()) {
                val target = ClientDimensions.get(route.dimension())?.takeUnless { it.closed }
                val b = if (target != null) PortalRouteClient.partner(portal) else null
                val transform = b?.let { portal.transformTo(it) }
                if (b != null && applyClientRule(player, portal, b, from, eye, partial)) return
                if (SeamlessDimSwitch.isPending || target == null || b == null || transform == null ||
                    !SeamlessDimSwitch.begin(player, portal, b, target, transform, from, eye, partial)
                ) {
                    stopAtPlane(player, portal.portalPlane, from)
                    return
                }

                lastFrameEye = player.getEyePosition(partial)
                lastFrameLevel = player.level()
                clientTeleported = true
                PortalRouteClient.predictArrival(portal, b, player.tickCount)
                send(portal.blockPos)
                return
            }

            val pair = PortalRouteClient.partner(portal)?.let { b -> portal.transformTo(b)?.let { b to it } }

            if (pair == null) {
                stopAtPlane(player, portal.portalPlane, from)
                return
            }

            val [b, transform] = pair
            if (applyClientRule(player, portal, b, from, eye, partial)) return
            val exit = b.portalPlane

            val placement = findClientExit(player, level, portal, b, transform, from, eye)
            if (placement == null) {
                stopAtPlane(player, portal.portalPlane, from)
                return
            }

            val slideBefore = HighSpeedCompat.captureClient()

            teleportClient(player, transform, partial = partial)

            val slideAfter = HighSpeedCompat.captureClient()

            slidePrediction = if (slideBefore != null && slideAfter != null)
                SlidePrediction(WeakReference(player), key, slideBefore, slideAfter) else null

            shiftClient(player, placement.spot.subtract(player.position()))
            smoothClientExit(player, b, placement, transform, partial)
            if (placement.side != 0) player.deltaMovement = PortalFling.exitVelocity(player, player.deltaMovement, exit.normal.scale(placement.side.toDouble()))
            PortalFling.onExit(player)

            lastFrameEye = null
            clientTeleported = true
            PortalRouteClient.predictArrival(portal, b, player.tickCount)
            send(portal.blockPos)
            return
        }
    }

    private fun applyClientRule(player: LocalPlayer, a: PortalControllerBlockEntity, b: PortalControllerBlockEntity,
                                from: Vec3, eye: Vec3, partial: Float): Boolean {
        when (PortalApi.teleportDecision(player, a, b, a.portalPlane.entryFace(eye))) {

            TeleportDecision.ALLOW -> return false

            TeleportDecision.REJECT -> Unit

            TeleportDecision.STOP_AT_PLANE -> {
                stopAtPlane(player, a.portalPlane, from)
                return true
            }
        }

        lastFrameEye = player.getEyePosition(partial)
        return true
    }

    @JvmRecord
    internal data class ClientExit(val preferred: Vec3, val spot: Vec3, val side: Int, val limitVertical: Boolean = false)

    private fun hasVerticalRoll(t: PortalTransform): Boolean {
        val up = Vec3(0.0, 1.0, 0.0)
        return t.vector(up).distanceToSqr(t.lookVector(up)) > 1e-8
    }

    private fun turnsUp(t: PortalTransform): Boolean = t.vector(Vec3(0.0, 1.0, 0.0)).y < 0.99

    internal fun findExitPlacement(
        level: Level, entity: Entity, mapped: Vec3, exit: PortalPlane, side: Int,
        requireLoaded: Boolean = false,
        allowOutsideAperture: Boolean = false,
        rolled: Boolean = false,
    ): Vec3? {
        val eye = mapped.add(PortalBody.eyeOffset(entity))
        val clearance = if (side == 0) Vec3.ZERO else {
            val push = (EXIT_CLEARANCE - exit.signedDistance(eye) * side).coerceAtLeast(0.0)
            exit.normal.scale(side * push)
        }
        val preferred = mapped.add(clearance)
        val fitted = preferred.add(fitIntoOpening(PortalBody.bounds(entity, preferred), exit))
        return PortalExitSpot.findNearMapped(level, entity, preferred, fitted, exit, side, requireLoaded, allowOutsideAperture, rolled)
    }

    private fun mappedFeet(
        level: Level, entity: Entity, a: PortalControllerBlockEntity, b: PortalControllerBlockEntity,
        transform: PortalTransform, from: Vec3, crossingEnd: Vec3,
    ): Vec3 {
        val mappedEye = transform.point(entity.eyePosition)
        val fraction = a.portalPlane.crossingFraction(from, crossingEnd)
        val exitEye = fraction?.let { transform.point(from.lerp(crossingEnd, it)) }

        val eye = if (exitEye != null && crossesNextPortal(level, entity, b, exitEye, mappedEye)) {
            exitEye
        } else mappedEye

        return eye.subtract(PortalBody.eyeOffset(entity))
    }

    private fun crossesNextPortal(level: Level, entity: Entity, exit: PortalControllerBlockEntity, from: Vec3, to: Vec3): Boolean {
        val portals: Iterable<PortalControllerBlockEntity> = when {
            level is ServerLevel -> ServerPortalRegistry.of(level)
            level.isClientSide -> ClientPortalRegistry.snapshot(level)
            else -> return false
        }

        return portals.any {
            it !== exit && crossing(it, from, to) != null && when {
                it.linkMode == PortalLinkMode.PAIR -> it.linkedPos != null
                level is ServerLevel -> PortalRoutes.partner(level.server, it, entity as? ServerPlayer) != null
                else -> PortalRouteClient.partner(it, entity is LocalPlayer) != null
            }
        }
    }

    internal fun findClientExit(
        player: LocalPlayer, level: Level, a: PortalControllerBlockEntity, b: PortalControllerBlockEntity,
        transform: PortalTransform, from: Vec3, eye: Vec3,
    ): ClientExit? {
        val exit = b.portalPlane
        val mappedEye = transform.point(eye)

        val entrySide = if (a.portalPlane.signedDistance(from) >= 0.0) 1.0 else -1.0
        val travel = transform.vector(a.portalPlane.normal.scale(-entrySide))
        val side = PortalExitSpot.sideFor(a, b, transform, PortalExitSpot.sideOf(exit, mappedEye, travel))
        val preferred = mappedFeet(level, player, a, b, transform, from, eye)
        val spot = findExitPlacement(level, player, preferred, exit, side, requireLoaded = level !== player.level(),
            allowOutsideAperture = a.hasIndependentSize(b), rolled = turnsUp(transform))
            ?: return null

        return ClientExit(preferred, spot, side, limitVertical = hasVerticalRoll(transform))
    }

    internal fun smoothClientExit(
        player: LocalPlayer, exit: PortalControllerBlockEntity, placement: ClientExit, transform: PortalTransform, partial: Float,
    ) {
        PortalCamera.onExit(player, exit, placement.side)
        var carry = PortalExitSmoothing.carried(transform)
        val camera = Minecraft.getInstance().gameRenderer.mainCamera

        if (camera.entity === player && !(camera as CameraAccessor).`bp$isDetached`()) {
            val acc = camera as CameraAccessor
            val height = Mth.lerp(partial, acc.`bp$getEyeHeightOld`(), acc.`bp$getEyeHeight`())
            val eyeOffset = PortalBody.up(player).scale((height - player.eyeHeight).toDouble())
            carry = carry.add(transform.vector(eyeOffset).subtract(eyeOffset))
        }

        PortalExitSmoothing.onShift(player.position().subtract(placement.preferred), carry, placement.limitVertical)
    }

    private fun fitIntoOpening(body: AABB, exit: PortalPlane): Vec3 {
        var correction = Vec3.ZERO

        for (axis in Direction.Axis.entries) {
            if (axis == exit.axis) continue

            val oMin = exit.box.min(axis)
            val oMax = exit.box.max(axis)
            val basis = exit.basis(axis)
            val center = exit.toLocal(body.center).get(axis)
            val radius = (abs(basis.x) * body.xsize + abs(basis.y) * body.ysize + abs(basis.z) * body.zsize) * 0.5
            val bMin = center - radius
            val bMax = center + radius

            val shift = when {
                bMax - bMin > oMax - oMin -> (oMin + oMax) / 2 - (bMin + bMax) / 2
                bMin < oMin -> oMin - bMin + FIT_EPSILON
                bMax > oMax -> oMax - bMax - FIT_EPSILON
                else -> 0.0
            }

            correction = correction.add(basis.scale(shift))
        }

        return correction
    }

    private const val FIT_EPSILON = 1e-3

    fun shiftClient(player: LocalPlayer, s: Vec3) {
        if (s == Vec3.ZERO) return
        player.setPos(player.x + s.x, player.y + s.y, player.z + s.z)
        player.xo += s.x; player.yo += s.y; player.zo += s.z
        player.xOld += s.x; player.yOld += s.y; player.zOld += s.z
    }

    @JvmStatic
    fun teleportClient(player: LocalPlayer, t: PortalTransform, roll: Boolean = true, partial: Float = 1f) {
        PortalMoveGuard.onPortal(player)
        val exitEye = t.point(player.eyePosition)
        if (!PortalMoveGuard.canTeleport(player, exitEye, t)) return
        if (roll) PortalRoll.onTeleport(t, player.getViewYRot(partial), player.getViewXRot(partial))

        val offset = PortalBody.eyeOffset(player)
        fun feet(x: Double, y: Double, z: Double) = t.point(Vec3(x, y, z).add(offset)).subtract(offset)
        fun remapCloak(x: Double, y: Double, z: Double): Vec3 = t.point(Vec3(x, y, z))

        val cloakNow = remapCloak(player.xCloak, player.yCloak, player.zCloak)
        val cloakOld = remapCloak(player.xCloakO, player.yCloakO, player.zCloakO)

        val now = feet(player.x, player.y, player.z)
        val old = feet(player.xo, player.yo, player.zo)
        val older = feet(player.xOld, player.yOld, player.zOld)

        val [newYaw, newPitch] = t.rotateLook(player.yRot, player.xRot)
        val dYaw = Mth.wrapDegrees(newYaw - player.yRot)
        val dPitch = newPitch - player.xRot

        val mappedMotion = PortalMoveGuard.safeMotion(player, t.velocity(player.eyePosition, player.deltaMovement))
        player.setPos(now.x, now.y, now.z)
        player.xo = old.x; player.yo = old.y; player.zo = old.z
        player.xOld = older.x; player.yOld = older.y; player.zOld = older.z

        player.yRot += dYaw; player.yRotO += dYaw
        player.xRot = (player.xRot + dPitch).coerceIn(-90f, 90f)
        player.xRotO = (player.xRotO + dPitch).coerceIn(-90f, 90f)

        player.yHeadRot += dYaw; player.yHeadRotO += dYaw
        player.yBodyRot += dYaw; player.yBodyRotO += dYaw

        player.yBob += dYaw; player.yBobO += dYaw
        player.xBob += dPitch; player.xBobO += dPitch

        player.xCloak = cloakNow.x; player.yCloak = cloakNow.y; player.zCloak = cloakNow.z
        player.xCloakO = cloakOld.x; player.yCloakO = cloakOld.y; player.zCloakO = cloakOld.z

        player.fallDistance = 0f

        player.deltaMovement = mappedMotion
        HighSpeedCompat.mapClient(t)
        SableMomentum.mapInherited(player, t)
        StaffPortalHooks.onLocalTeleport(player, t)
    }

    private const val EXIT_CLEARANCE = 0.05

    private fun crossingTravel(plane: PortalPlane, eye: Vec3, lastEye: Vec3, history: Collection<Vec3>): EyeCrossing? {
        var after = eye
        var latest: Vec3? = null
        for (before in history.toList().asReversed()) {
            val travel = after.subtract(before)
            if (travel.lengthSqr() > MAX_FRAME_STEP_SQR) break
            val normal = travel.dot(plane.normal)

            if (abs(normal) > CROSSING_EPS) {
                val previous = latest
                if (previous != null && previous.dot(plane.normal) * normal < 0.0) break
                if (latest == null) latest = travel
                EyeCrossing.find(plane, before, after)?.let { return it }
                if ((plane.signedDistance(before) >= 0.0) != (plane.signedDistance(after) >= 0.0)) break
            }

            after = before
        }

        val travel = latest ?: eye.subtract(lastEye)
        if (travel.lengthSqr() > MAX_FRAME_STEP_SQR) return null
        val normal = travel.dot(plane.normal)
        if (abs(normal) <= CROSSING_EPS) return null
        if (latest == null) EyeCrossing.find(plane, lastEye, eye)?.let { return it }

        val t = -plane.signedDistance(eye) / normal
        if (t < 0.0) return null
        val remaining = travel.scale(t)
        if (remaining.lengthSqr() > MAX_REQUEST_DISTANCE * MAX_REQUEST_DISTANCE) return null
        val point = eye.add(remaining)
        return if (plane.containsLaterally(point)) EyeCrossing(plane, point, travel) else null
    }

    @JvmStatic
    fun handleRequest(player: ServerPlayer, request: BlockPos) {
        pendingSweeps.remove(player)
        handleRequest(player, request, waitForSweep = true)
    }

    private fun handleRequest(player: ServerPlayer, request: BlockPos, waitForSweep: Boolean) {
        val level = player.serverLevel()
        if (!level.isLoaded(request)) return reject(player, request, "not loaded")
        val a = level.getBlockEntity(request) as? PortalControllerBlockEntity ?: return reject(player, request, "no controller")
        if (a.exitOnly) return reject(player, request, "exit only")
        if (!a.hasOpenAperture) return reject(player, request, "opening is closed")
        val [b, transform] = serverPair(a, player) ?: return reject(player, request, "no pair")

        val plane = a.portalPlane
        val eye = player.eyePosition
        if (player.isPassenger || player.isSpectator) return reject(player, request, "cannot cross")
        val recorded = PortalPassHistory.lastMove(player)
        // The player and ship may each cover only part of the gap in one tick.
        val relative = if (a.mounted && !recentlyTeleported(player, 0)) {
            val prior = recorded?.from ?: PortalPassHistory.recentEyes(player).lastOrNull()
            prior?.takeIf { it.distanceToSqr(eye) <= MAX_FRAME_STEP_SQR }?.let { a.crossingStart(it, eye) }?.takeIf { plane.crosses(it, eye) }
        } else null
        val move = if (relative != null) PortalPassHistory.Move(level, level.gameTime, relative, eye)
        else recorded?.takeIf { plane.crosses(it.from, it.to) }
        val lastEye = Vec3(player.xo, player.yo, player.zo).add(PortalBody.eyeOffset(player))

        if (move == null || relative != null && recorded == null) {
            if (abs(plane.signedDistance(eye)) > MAX_REQUEST_DISTANCE) return reject(player, request, "too far from the plane")
            if (!plane.containsLaterally(eye, 1.0)) return reject(player, request, "outside the opening")
        }

        val hit = move?.let { EyeCrossing.find(plane, it.from, it.to) }
            ?: PortalMotions.recentSweepTravel(a, level, eye, lastPortalTeleport[player.uuid])
            ?: crossingTravel(plane, eye, lastEye, PortalPassHistory.recentEyes(player))
        if (hit == null) {
            if (waitForSweep && a.dynamicGeometry) {
                pendingSweeps[player] = PendingSweep(level, a, level.gameTime)
                return
            }
            return reject(player, request, "no crossing direction")
        }
        if (!a.maskOpenAt(hit.point, hit.plane)) return reject(player, request, "masked crossing")
        val travel = hit.travel
        val entrySide = -sign(travel.dot(plane.normal))

        if (!a.acceptsFrom(plane.center.add(plane.normal.scale(entrySide)))) {
            return reject(player, request, "came from the closed side")
        }

        val n = plane.normal.scale(entrySide)
        val face = Direction.getNearest(n.x.toFloat(), n.y.toFloat(), n.z.toFloat())

        if (BPEvents.PORTAL_TELEPORT.callCancelable(BPEvents.PortalTeleport(player, face, a, b))) {
            return reject(player, request, "cancelled by event")
        }

        when (PortalApi.teleportDecision(player, a, b, face)) {
            TeleportDecision.ALLOW -> Unit
            TeleportDecision.REJECT -> return reject(player, request, "filtered by PortalApi")
            TeleportDecision.STOP_AT_PLANE -> return rejectAtPlane(player, a, entrySide.toInt())
        }

        val dest = b.level as? ServerLevel ?: return reject(player, request, "no destination level")

        player.fallDistance = 0f
        val r = map(player, transform)
        val exit = b.portalPlane
        val through = transform.vector(plane.normal.scale(-entrySide))
        val side = PortalExitSpot.sideFor(a, b, transform, PortalExitSpot.sideOf(exit, transform.point(eye), through))
        val preferred = mappedFeet(dest, player, a, b, transform, move?.from ?: eye.subtract(travel), eye)
        val pos = findExitPlacement(dest, player, preferred, exit, side, allowOutsideAperture = a.hasIndependentSize(b),
            rolled = turnsUp(transform))
            ?: return rejectAtPlane(player, a, entrySide.toInt(), retryable = true)

        val motion = if (side != 0) PortalFling.exitVelocity(player, r.motion, exit.normal.scale(side.toDouble())) else r.motion

        PortalPassHistory.clear(player)
        PortalRoutes.entered(player, a, b)
        lastPortalTeleport[player.uuid] = player.serverLevel().gameTime

        if (dest !== level) {
            SeamlessDimServer.switch(player, level, dest, r.copy(pos = pos, motion = motion))
            lastPortalTeleport[player.uuid] = dest.gameTime
            HighSpeedCompat.mapServer(player, transform)
            PortalApi.fireTeleported(player, a, b)
            return
        }

        player.absMoveTo(pos.x, pos.y, pos.z, r.yaw, r.pitch)
        player.yHeadRot = r.yaw
        player.deltaMovement = motion
        HighSpeedCompat.mapServer(player, transform)
        player.connection.resetPosition()
        level.chunkSource.move(player)
        FarChunkSender.refreshNow(player)
        PortalApi.fireTeleported(player, a, b)
    }

    private const val REJECT_COOLDOWN_TICKS = 10

    @JvmRecord
    private data class SlidePrediction(val player: WeakReference<LocalPlayer>, val portal: GlobalPos, val before: Vec3, val after: Vec3)

    private var slidePrediction: SlidePrediction? = null

    private fun restoreSlidePrediction(player: LocalPlayer, portal: BlockPos) {
        (val player1 = player, val portal1 = portal, val before, val after) = slidePrediction ?: return

        if (player1.get() !== player || portal1 != GlobalPos.of(player.level().dimension(), portal)) return

        slidePrediction = null

        HighSpeedCompat.restoreClient(before, after)
    }

    private val blocked = HashMap<GlobalPos, Int>()

    private const val STOP_MARGIN = 0.02

    @JvmRecord
    private data class ForcedStop(val side: Int, val until: Int)

    private val forcedStops = HashMap<GlobalPos, ForcedStop>()

    internal fun clampToPlane(entity: Entity, plane: PortalPlane, side: Int, offset: Vec3) {
        if (side == 0) return
        val n = plane.normal
        val past = STOP_MARGIN - plane.signedDistance(entity.position().add(offset)) * side
        if (past > 0.0) {
            val p = entity.position().add(n.scale(side * past))
            entity.setPos(p.x, p.y, p.z)
        }
        val v = entity.deltaMovement
        val into = v.dot(n) * side
        if (into < 0.0) entity.deltaMovement = v.subtract(n.scale(side * into))
        entity.resetFallDistance()
    }

    private fun rejectAtPlane(
        player: ServerPlayer, a: PortalControllerBlockEntity, side: Int, retryable: Boolean = false,
    ) {
        clampToPlane(player, a.portalPlane, side, PortalBody.eyeOffset(player))
        PortalPassHistory.clear(player)

        if (logRejects) {
            val reason = if (retryable) "no room at the exit" else "filtered by PortalApi"
            PortalsMod.LOGGER.info("[portal] stopped {} at {}: {}", player.gameProfile.name, a.blockPos.toShortString(), reason)
        }

        PacketSender.sendToPlayer(player, BPPackets.PORTAL_REJECT_PACKET.of(
            PortalReject(a.blockPos.asLong(), player.x, player.y, player.z, side, retryable)))

        player.connection.teleport(player.x, player.y, player.z, player.yRot, player.xRot,
            EnumSet.noneOf(RelativeMovement::class.java))
    }

    internal fun stopAtPlane(player: LocalPlayer, plane: PortalPlane, from: Vec3) {
        val side = if (plane.signedDistance(from) >= 0.0) 1.0 else -1.0
        val n = plane.normal
        val offset = PortalBody.eyeOffset(player)
        fun clamp(feet: Vec3): Vec3 {
            val past = STOP_MARGIN - plane.signedDistance(feet.add(offset)) * side
            return if (past > 0.0) feet.add(n.scale(side * past)) else feet
        }

        val now = clamp(player.position())
        val old = clamp(Vec3(player.xo, player.yo, player.zo))
        val older = clamp(Vec3(player.xOld, player.yOld, player.zOld))
        if (now != player.position()) {
            player.setPos(now.x, now.y, now.z)
            (player as ClientPositionSync).`bp$sendPortalStopPosition`()
        }
        player.xo = old.x; player.yo = old.y; player.zo = old.z
        player.xOld = older.x; player.yOld = older.y; player.zOld = older.z
        val v = player.deltaMovement
        val into = v.dot(n) * side
        if (into < 0.0) player.deltaMovement = v.subtract(n.scale(side * into))
        player.resetFallDistance()
        lastFrameEye = player.eyePosition
    }

    @JvmStatic
    fun clientRejected(player: LocalPlayer, r: PortalReject) {
        val portal = BlockPos.of(r.portal)
        pendingMove = null
        PortalRouteClient.rejectArrival(portal)
        PortalCamera.clearExit()
        PortalExitSmoothing.reset()
        PortalRoll.reset()

        if (r.stopSide != 0) {
            val switched = SeamlessDimSwitch.rejected(portal, forceStop = true)
            val restored = switched || revertCrossing(player, portal)
            if (!restored) restoreSlidePrediction(player, portal)

            val motion = if (restored) player.deltaMovement else Vec3.ZERO

            snapTo(player, r)

            val a = player.level().getBlockEntity(portal) as? PortalControllerBlockEntity
            if (a != null) {
                player.deltaMovement = motion
                clampToPlane(player, a.portalPlane, r.stopSide, PortalBody.eyeOffset(player))
            }

            val key = GlobalPos.of(player.level().dimension(), portal)
            blocked.remove(key)
            if (r.retryable) forcedStops.remove(key)
            else forcedStops[key] = ForcedStop(r.stopSide, player.tickCount + REJECT_COOLDOWN_TICKS)
            lastFrameEye = player.eyePosition
            lastFrameLevel = player.level()
            return
        }

        if (SeamlessDimSwitch.rejected(portal)) {
            lastFrameEye = player.eyePosition
            lastFrameLevel = player.level()
            return
        }
        blocked[GlobalPos.of(player.level().dimension(), portal)] = player.tickCount + REJECT_COOLDOWN_TICKS

        if (!revertCrossing(player, portal)) {
            restoreSlidePrediction(player, portal)
            snapTo(player, r)
        }

        lastFrameEye = player.eyePosition
    }

    private fun revertCrossing(player: LocalPlayer, portal: BlockPos): Boolean {
        val level = player.level()
        val a = level.getBlockEntity(portal) as? PortalControllerBlockEntity ?: return false
        val b = PortalRouteClient.partner(a)?.takeIf { it.level === level } ?: return false
        val back = b.transformTo(a) ?: return false

        val exit = b.portalPlane
        if (!exit.containsLaterally(player.eyePosition, 1.0) ||
            abs(exit.signedDistance(player.eyePosition)) > MAX_REQUEST_DISTANCE
        ) return false

        teleportClient(player, back, roll = false)
        val p = slidePrediction
        if (p != null && p.player.get() === player && p.portal == GlobalPos.of(level.dimension(), portal)) slidePrediction = null

        val n = a.portalPlane.normal
        val into = player.deltaMovement.dot(n)
        val side = sign(a.portalPlane.signedDistance(player.eyePosition))
        if (into * side < 0.0) player.deltaMovement = player.deltaMovement.subtract(n.scale(into))
        return true
    }

    private fun snapTo(player: LocalPlayer, r: PortalReject) {
        player.setPos(r.x, r.y, r.z)
        player.xo = r.x; player.yo = r.y; player.zo = r.z
        player.xOld = r.x; player.yOld = r.y; player.zOld = r.z
        player.deltaMovement = Vec3.ZERO
    }

    @JvmField
    var logRejects = true

    private fun reject(player: ServerPlayer, portal: BlockPos, reason: String) {
        if (logRejects) PortalsMod.LOGGER.info("[portal] rejected {} at {}: {}", player.gameProfile.name, portal.toShortString(), reason)

        PacketSender.sendToPlayer(
            player,
            BPPackets.PORTAL_REJECT_PACKET.of(PortalReject(portal.asLong(), player.x, player.y, player.z))
        )

        player.connection.teleport(
            player.x, player.y, player.z, player.yRot, player.xRot,
            EnumSet.allOf(RelativeMovement::class.java)
        )
    }

    @JvmStatic
    fun snap(entity: Entity, x: Double, y: Double, z: Double, yaw: Float, pitch: Float) {
        entity.lerpTo(x, y, z, yaw, pitch, 0)
        entity.moveTo(x, y, z, yaw, pitch)
        entity.xOld = x
        entity.yOld = y
        entity.zOld = z
        entity.lerpHeadTo(yaw, 0)
        entity.yHeadRot = yaw

        if (entity is LivingEntity) {
            entity.yHeadRotO = yaw
            entity.yBodyRotO = yaw
            entity.yBodyRot = yaw
        }
    }
}

