package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.Sable
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.companion.math.BoundingBox3d
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import dev.ryanhcode.sable.sublevel.SubLevel
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ServerEvents
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.compat.sable.natives.PortalRapierNatives
import dev.dominiklol.brokenportals.impl.compat.sable.network.BPSablePackets
import dev.dominiklol.brokenportals.impl.compat.sable.network.SubLevelStraddleSync
import dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim.DimStraddleSync
import dev.dominiklol.brokenportals.impl.compat.sable.physics.PortalFusedStep
import dev.dominiklol.brokenportals.impl.compat.simulated.RopeSeams
import dev.dominiklol.brokenportals.impl.compat.simulated.SubLevelStaffCarry
import org.joml.Matrix3d
import org.joml.Quaterniond
import org.joml.Vector3d
import org.slf4j.LoggerFactory
import java.util.*
import kotlin.math.max
import kotlin.math.sqrt

object SubLevelStraddle {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmStatic
    fun tick(level: ServerLevel, entrance: PortalControllerBlockEntity, exit: PortalControllerBlockEntity, transform: PortalTransform) {
        if (!loaded) return
        CrossDimShipMirror.hook()
        PortalRims.ensure(level, entrance)
        (exit.level as? ServerLevel)?.let { PortalRims.ensure(it, exit) }

        if (!entrance.hasOpenAperture) {
            Impl.portalRemoved(level, entrance.blockPos.asLong())
            return
        }

        val exitLevel = exit.level as? ServerLevel ?: return
        Impl.tick(level, entrance, exitLevel, transform)
    }

    @JvmStatic
    fun imagesOf(sub: SubLevel): List<StraddleImages.Image>? = if (!loaded) null else Impl.imagesOf(sub)

    @JvmStatic
    fun allImages(level: Level): Map<SubLevel, List<StraddleImages.Image>> = if (!loaded) emptyMap() else Impl.allImages(level)

    @JvmStatic
    fun imagesInto(level: ServerLevel): List<Pair<ServerSubLevel, Mapping>> =
        if (!loaded) emptyList() else Impl.imagesInto(level)

    @JvmStatic
    fun carriesThrough(player: ServerPlayer, portal: Long): Boolean = loaded && Impl.carriesThrough(player, portal)

    @JvmStatic
    fun portalRemoved(level: ServerLevel, entrance: PortalControllerBlockEntity) {
        if (!loaded) return
        PortalRims.portalRemoved(level, entrance)
        Impl.portalRemoved(level, entrance.blockPos.asLong())
    }

    internal object Impl {
        private val LOG = LoggerFactory.getLogger("Portal/SableStraddle")

        private const val MARGIN = 0.25

        private const val CLIP_MARGIN = 0.03

        private const val FIT_TOLERANCE = 0.05

        private const val HYSTERESIS = 0.05

        private const val SKIN = 1.0e-3

        private const val LOOKAHEAD = 1.5

        private const val SEARCH = 4.0

        private const val UNBOUNDED = 1.0e6

        private const val RESYNC_TICKS = 20L

        private const val EXIT_CLEARANCE = 0.3
        private const val EXIT_LATCH_TICKS = 10L

        private data class Key(val id: UUID, val portal: Long)

        private class Session(
            val key: Key,
            val level: ServerLevel,
            val exitLevel: ServerLevel,
            val sub: ServerSubLevel,
            val scene: Long,
            val imageScene: Long,
            val bodyId: Int,
            val d: Vec3,
            val map: Mapping,
            val image: Long,
            val region: DoubleArray,
            val sync: DoubleArray,
            var lastTick: Long,
        ) {
            val crossDim: Boolean get() = exitLevel !== level
        }

        private class Trail(val level: ServerLevel, var tick: Long, var prev: Pose3d, var cur: Pose3d)

        private val sessions = HashMap<Key, Session>()
        private val trails = HashMap<UUID, Trail>()

        private class ExitLatch(val level: ServerLevel, val portal: Long, val c: Vec3, val out: Vec3, val tick: Long)

        private val exitLatches = HashMap<UUID, ExitLatch>()

        private fun latchedAt(level: ServerLevel, sub: ServerSubLevel, portal: Long, blocks: IntArray, cur: SubLevelVolume.Frame, now: Long): Boolean {
            val latch = exitLatches[sub.uniqueId] ?: return false
            if (latch.level !== level || now - latch.tick > EXIT_LATCH_TICKS) {
                exitLatches.remove(sub.uniqueId)
                return false
            }
            if (latch.portal != portal) return false
            val r = SubLevelVolume.range(blocks, cur, latch.c, latch.out)
            if (r[0] >= EXIT_CLEARANCE) {
                exitLatches.remove(sub.uniqueId)
                return false
            }
            return true
        }

        private var images: Map<UUID, List<StraddleImages.Image>> = emptyMap()
        private var imagesDirty = true

        fun carriesThrough(player: ServerPlayer, portal: Long): Boolean {
            if (sessions.isEmpty() && pendingTransits.isEmpty()) return false
            val vehicle = player.vehicle ?: return false
            val sub = Sable.HELPER.getContaining(vehicle) as? ServerSubLevel ?: return false
            if (sessions[Key(sub.uniqueId, portal)]?.crossDim == true) return true
            return pendingTransits.values.any { p ->
                p.session.key.portal == portal && (p.session.sub === sub || p.group.any { it === sub })
            }
        }

        fun imagesOf(sub: SubLevel): List<StraddleImages.Image>? {
            if (sessions.isEmpty()) return null
            return currentImages()[sub.uniqueId]
        }

        fun allImages(level: Level): Map<SubLevel, List<StraddleImages.Image>> {
            if (sessions.isEmpty()) return emptyMap()

            val byId = currentImages()
            val out = HashMap<SubLevel, List<StraddleImages.Image>>()
            for (s in sessions.values) {
                if (s.level !== level || s.sub.isRemoved) continue
                byId[s.sub.uniqueId]?.let { out[s.sub] = it }
            }

            for (s in sessions.values) {
                if (!s.crossDim || s.exitLevel !== level || s.sub.isRemoved) continue
                val d = s.sync
                val image = StraddleImages.Image(
                    s.key.portal, Vec3(d[0], d[1], d[2]), Vec3(d[3], d[4], d[5]), s.map, crossDim = true, foreign = true,
                )
                out[s.sub] = (out[s.sub] ?: emptyList()) + image
            }
            return out
        }

        private fun currentImages(): Map<UUID, List<StraddleImages.Image>> {
            if (imagesDirty) {
                imagesDirty = false
                images = sessions.values.groupBy({ it.sub.uniqueId }) { s ->
                    val d = s.sync
                    StraddleImages.Image(s.key.portal, Vec3(d[0], d[1], d[2]), Vec3(d[3], d[4], d[5]), s.map, s.crossDim)
                }
            }
            return images
        }

        private var hooked = false
        private var warnedNoNatives = false

        private fun hook() {
            if (hooked) return
            hooked = true
            ServerEvents.TICK_END.on {
                runTransits()
                reap()
            }
            ServerEvents.STOP.on { clear() }
        }

        fun tick(level: ServerLevel, a: PortalControllerBlockEntity, exitLevel: ServerLevel, t: PortalTransform) {
            if (!PortalRapierNatives.isAvailable) {
                if (!warnedNoNatives) {
                    warnedNoNatives = true
                    LOG.warn("Physics objects can't pass through portals: TBS's Rapier natives are not loaded")
                }
                return
            }
            hook()
            val now = level.gameTime
            val ap = Aperture.of(a.portalPlane)
            val map = Mapping.of(t)
            val portal = a.blockPos.asLong()
            val onPortal = SableCompanion.INSTANCE.getContaining(level, a.blockPos)

            val done = HashSet<UUID>()
            for (access in SableCompanion.INSTANCE.getAllIntersecting(level, BoundingBox3d(a.worldAabb.inflate(SEARCH)))) {
                val sub = access as? ServerSubLevel ?: continue
                if (sub === onPortal || sub.isRemoved || !done.add(sub.uniqueId)) continue
                process(level, exitLevel, sub, a, ap, map, portal, now)
            }
            for (s in sessions.values.toList()) {
                if (s.key.portal == portal && s.level === level && s.sub.uniqueId !in done) process(level, exitLevel, s.sub, a, ap, map, portal, now)
            }
            SubLevelVolume.prune(now)
        }

        private fun process(
            level: ServerLevel, exitLevel: ServerLevel, sub: ServerSubLevel, a: PortalControllerBlockEntity, ap: Aperture,
            map: Mapping, portal: Long, now: Long,
        ) {
            if (sub.isRemoved || sub.uniqueId in transiting) return
            val blocks = SubLevelVolume.blocks(sub, now)
            if (blocks.isEmpty()) return
            val trail = trail(level, sub, now)
            val cur = SubLevelVolume.Frame(trail.cur)
            val motion = Vec3(
                trail.cur.position().x() - trail.prev.position().x(),
                trail.cur.position().y() - trail.prev.position().y(),
                trail.cur.position().z() - trail.prev.position().z(),
            )

            val key = Key(sub.uniqueId, portal)
            val existing = sessions[key]
            if (existing != null) {
                if (existing.level !== level || existing.exitLevel !== exitLevel) {
                    end(existing, flipped = false)
                } else {
                    existing.lastTick = now
                    if (existing.crossDim) {
                        CrossDimTerrain.keep(existing.exitLevel, sub, existing.map)
                        CrossDimTerrain.keepSource(level, sub)
                    }
                    val r = SubLevelVolume.range(blocks, cur, ap.c, existing.d)
                    val ahead = max(0.0, motion.dot(existing.d)) * LOOKAHEAD


                    val leftOpening = !SubLevelVolume.touchesAperture(
                        blocks, cur, ap.c, existing.d, ap.w, ap.hw, ap.h, ap.hh, MARGIN, max(0.0, -r[1]) + ahead + 0.1
                    )
                    when {
                        r[0] >= HYSTERESIS || (leftOpening && centrePast(trail.cur, ap.c, existing.d)) -> {
                            val group = connected(level, sub)
                            if (existing.crossDim) {
                                if (group.all { it === sub || groupMemberThrough(level, it, ap, existing.d, now) }) {
                                    queueTransit(existing, a.linkedPos?.asLong(), ap, group)
                                } else if (now % RESYNC_TICKS == 0L) {
                                    announce(existing, SubLevelStraddleSync.START)
                                }
                            } else if (group.all { it === sub || groupMemberThrough(level, it, ap, existing.d, now) }) {
                                flipGroup(level, group, now, existing.map, existing.sync, portal, a.linkedPos?.asLong(), existing.d, ap)
                            } else {
                                if (now % RESYNC_TICKS == 0L) announce(existing, SubLevelStraddleSync.START)
                            }
                        }
                        r[1] + ahead < -HYSTERESIS -> {
                            end(existing, flipped = false)
                        }
                        leftOpening -> {
                            end(existing, flipped = false)
                        }
                        now % RESYNC_TICKS == 0L -> announce(existing, SubLevelStraddleSync.START)
                    }
                    return
                }
            }

            if (latchedAt(level, sub, portal, blocks, cur, now)) {
                return
            }

            val prev = SubLevelVolume.Frame(trail.prev)
            val rc = SubLevelVolume.range(blocks, cur, ap.c, ap.n)
            val rp = SubLevelVolume.range(blocks, prev, ap.c, ap.n)
            val dn = motion.dot(ap.n)

            val d: Vec3 = when {
                rp[1] <= 0.0 && rc[1] > 0.0 -> ap.n
                rp[0] >= 0.0 && rc[0] < 0.0 -> ap.n.scale(-1.0)
                rc[1] <= 0.0 && dn > 0.0 && rc[1] + dn * LOOKAHEAD > 0.0 -> ap.n
                rc[0] >= 0.0 && dn < 0.0 && rc[0] + dn * LOOKAHEAD < 0.0 -> ap.n.scale(-1.0)
                rc[0] < -HYSTERESIS && rc[1] > HYSTERESIS -> if (centrePast(trail.cur, ap.c, ap.n)) ap.n.scale(-1.0) else ap.n
                else -> return
            }
            if (!a.acceptsFrom(ap.c.subtract(d))) return

            val along = if (d === ap.n) rc else doubleArrayOf(-rc[1], -rc[0])
            if (along[0] >= HYSTERESIS) {
                if (SubLevelVolume.sweepFitsAperture(blocks, prev, cur, ap.c, ap.n, ap.w, ap.hw, ap.h, ap.hh, FIT_TOLERANCE)) {
                    val group = connected(level, sub)
                    if (exitLevel !== level) {
                        start(level, exitLevel, sub, key, ap, d, map, now)
                    } else if (group.all { it === sub || groupMemberThrough(level, it, ap, d, now) }) {
                        flipGroup(level, group, now, map, syncData(ap, d, map), portal, a.linkedPos?.asLong(), d, ap)
                    } else {
                        start(level, exitLevel, sub, key, ap, d, map, now)
                    }
                }
                return
            }
            val band = if (along[1] > 0.0) 0.0 else -along[1] + 0.1
            if (!SubLevelVolume.fitsAperture(blocks, cur, ap.c, ap.n, ap.w, ap.hw, ap.h, ap.hh, FIT_TOLERANCE, band)) return
            start(level, exitLevel, sub, key, ap, d, map, now)
        }

        private fun connected(level: ServerLevel, sub: ServerSubLevel): List<ServerSubLevel> {
            val scene = PortalFusedStep.sceneHandle(level)
            if (scene == 0L) return listOf(sub)
            val ids = PortalRapierNatives.connectedSableBodyIds(scene, sub.runtimeId, true)
            if (ids.size <= 1) return listOf(sub)
            val container = SubLevelContainer.getContainer(level) ?: return listOf(sub)
            val out = ArrayList<ServerSubLevel>(ids.size)
            for (s in container.allSubLevels) {
                val m = s ?: continue
                if (!m.isRemoved && (m === sub || m.runtimeId in ids)) out += m
            }
            if (sub !in out) out += sub
            return out
        }

        private fun groupMemberThrough(level: ServerLevel, m: ServerSubLevel, ap: Aperture, d: Vec3, now: Long): Boolean {
            val blocks = SubLevelVolume.blocks(m, now)
            if (blocks.isEmpty()) return true
            val t = trail(level, m, now)
            val f = SubLevelVolume.Frame(t.cur)
            val r = SubLevelVolume.range(blocks, f, ap.c, d)
            if (r[0] >= HYSTERESIS) return true
            if (!centrePast(t.cur, ap.c, d)) return false
            return !SubLevelVolume.touchesAperture(blocks, f, ap.c, d, ap.w, ap.hw, ap.h, ap.hh, MARGIN, max(0.0, -r[1]) + 0.1)
        }

        private fun centrePast(pose: Pose3d, c: Vec3, d: Vec3): Boolean {
            val p = pose.position()
            return (p.x() - c.x) * d.x + (p.y() - c.y) * d.y + (p.z() - c.z) * d.z > 0.0
        }

        private fun flipGroup(
            level: ServerLevel, group: List<ServerSubLevel>, now: Long, map: Mapping, sync: DoubleArray, portal: Long,
            exitPortal: Long?, d: Vec3, ap: Aperture,
        ) {
            for (m in group) sessions[Key(m.uniqueId, portal)]?.let { end(it, flipped = true) }
            for (m in group) flip(level, m, trail(level, m, now), map, sync, portal, exitPortal, d, ap)
        }

        private fun start(
            level: ServerLevel, exitLevel: ServerLevel, sub: ServerSubLevel, key: Key, ap: Aperture, d: Vec3, map: Mapping, now: Long,
        ) {
            val scene = PortalFusedStep.sceneHandle(level)
            if (scene == 0L) return
            val imageScene = if (exitLevel === level) scene else PortalFusedStep.sceneHandle(exitLevel)
            if (imageScene == 0L) return
            if (exitLevel !== level) {
                CrossDimTerrain.keep(exitLevel, sub, map)
                CrossDimTerrain.keepSource(level, sub)
            }
            val id = sub.runtimeId

            val image = PortalRapierNatives.createImageCollider(imageScene, id, map.t.x, map.t.y, map.t.z, map.q.x, map.q.y, map.q.z, map.q.w)
            if (image < 0) {
                LOG.debug("No image collider for {} (body not in the physics world yet)", sub.uniqueId)
                return
            }

            val depth = depthLimit(sub)
            val region = region(ap.c, d, ap.w, ap.hw + CLIP_MARGIN, ap.h, ap.hh + CLIP_MARGIN, depth)
            val imageRegion = region(
                map.point(ap.c), map.vector(d).scale(-1.0),
                map.vector(ap.w), UNBOUNDED, map.vector(ap.h), UNBOUNDED, depth
            )
            PortalRapierNatives.setImageClipRegions(imageScene, id, image, imageRegion)

            val session = Session(key, level, exitLevel, sub, scene, imageScene, id, d, map, image, region, syncData(ap, d, map), now)
            sessions[key] = session
            imagesDirty = true
            applyRealClip(sub, scene, id)
            announce(session, SubLevelStraddleSync.START)
        }

        private fun end(s: Session, flipped: Boolean) {
            sessions.remove(s.key)
            imagesDirty = true
            if (s.level.server.isRunning && s.scene == PortalFusedStep.sceneHandle(s.level) &&
                s.imageScene == PortalFusedStep.sceneHandle(s.exitLevel)
            ) {
                PortalRapierNatives.removeImageCollider(s.imageScene, s.bodyId, s.image)
                if (!s.sub.isRemoved) applyRealClip(s.sub, s.scene, s.bodyId)
            }
            if (!flipped) announce(s, SubLevelStraddleSync.END)
        }

        private fun applyRealClip(sub: ServerSubLevel, scene: Long, id: Int) {
            val mine = sessions.values.filter { it.sub === sub }
            val flat = DoubleArray(mine.size * PortalRapierNatives.CLIP_STRIDE)
            mine.forEachIndexed { i, s -> s.region.copyInto(flat, i * PortalRapierNatives.CLIP_STRIDE) }
            PortalRapierNatives.setClipRegions(scene, id, flat)
        }

        private fun flip(
            level: ServerLevel, sub: ServerSubLevel, trail: Trail, map: Mapping, sync: DoubleArray, portal: Long,
            exitPortal: Long?, d: Vec3, ap: Aperture,
        ) {
            val handle = RigidBodyHandle.of(sub) ?: return
            if (!handle.isValid) return

            val pose = trail.cur
            val newPos = map.point(Vec3(pose.position().x(), pose.position().y(), pose.position().z()))
            val newOrientation = Quaterniond(map.q).mul(pose.orientation())

            val linearBefore = handle.getLinearVelocity(Vector3d())
            val angularBefore = handle.getAngularVelocity(Vector3d())

            val linear = map.q.transform(Vector3d(linearBefore))
            val angular = map.q.transform(Vector3d(angularBefore))
            handle.teleport(Vector3d(newPos.x, newPos.y, newPos.z), newOrientation)
            val curLinear = handle.getLinearVelocity(Vector3d())
            val curAngular = handle.getAngularVelocity(Vector3d())
            handle.addLinearAndAngularVelocity(linear.sub(curLinear), angular.sub(curAngular))

            trail.cur = mapPose(map, trail.cur)
            trail.prev = mapPose(map, trail.prev)

            (sub.lastPose() as? Pose3d)?.let { it.set(mapPose(map, Pose3d(it))) }
            SubLevelStaffCarry.onBodyMoved(sub.uniqueId, map)
            RopeSeams.onBodyMoved(level, sub, map, ap.c, d)
            if (exitPortal != null) {
                exitLatches[sub.uniqueId] = ExitLatch(level, exitPortal, map.point(ap.c), map.vector(d), level.gameTime)
            }
            StraddleEntities.onFlip(level, sub.uniqueId, portal)

            val firstAfter = SubLevelContainer.getContainer(level)?.trackingSystem()?.interpolationTick ?: return
            val id = sub.uniqueId
            PacketSender.sendToPlayersInLevel(
                level,
                BPSablePackets.SUBLEVEL_STRADDLE_SYNC_PACKET.of(
                    SubLevelStraddleSync(
                        id.mostSignificantBits, id.leastSignificantBits, portal, SubLevelStraddleSync.FLIP,
                        sync.toList() + firstAfter.toDouble()
                    )
                )
            )
        }

        private fun mapPose(map: Mapping, pose: Pose3d): Pose3d {
            val out = Pose3d(pose)
            val p = map.point(Vec3(pose.position().x(), pose.position().y(), pose.position().z()))
            out.position().set(p.x, p.y, p.z)
            out.orientation().premul(map.q)
            return out
        }

        private fun announce(s: Session, kind: Int) {
            val id = s.sub.uniqueId
            PacketSender.sendToPlayersInLevel(
                s.level,
                BPSablePackets.SUBLEVEL_STRADDLE_SYNC_PACKET.of(
                    SubLevelStraddleSync(id.mostSignificantBits, id.leastSignificantBits, s.key.portal, kind, s.sync.toList())
                )
            )
            if (s.crossDim) {
                PacketSender.sendToPlayersInLevel(
                    s.exitLevel,
                    BPSablePackets.DIM_STRADDLE_SYNC_PACKET.of(
                        DimStraddleSync(
                            s.level.dimension(), id.mostSignificantBits, id.leastSignificantBits, s.key.portal, kind, s.sync.toList(),
                        )
                    )
                )
            }
        }

        private fun trail(level: ServerLevel, sub: ServerSubLevel, now: Long): Trail {
            val t = trails[sub.uniqueId]
            if (t != null && t.level === level && t.tick == now) return t
            val prev = if (t != null && t.level === level && t.tick == now - 1) t.cur else Pose3d(sub.lastPose())
            val fresh = Trail(level, now, prev, Pose3d(sub.logicalPose()))
            trails[sub.uniqueId] = fresh
            return fresh
        }

        private class PendingTransit(val session: Session, val exitPortal: Long?, val ap: Aperture, val group: List<ServerSubLevel>)

        private val pendingTransits = LinkedHashMap<UUID, PendingTransit>()
        private val transiting = HashSet<UUID>()

        private val retryAt = HashMap<UUID, Long>()
        private const val RETRY_TICKS = 100L

        private fun queueTransit(s: Session, exitPortal: Long?, ap: Aperture, group: List<ServerSubLevel>) {
            if (s.sub.uniqueId in pendingTransits || group.any { it.uniqueId in transiting }) return
            retryAt[s.sub.uniqueId]?.let { if (s.level.gameTime < it) return else retryAt.remove(s.sub.uniqueId) }
            pendingTransits[s.sub.uniqueId] = PendingTransit(s, exitPortal, ap, group)
            for (m in group) transiting += m.uniqueId
            transiting += s.sub.uniqueId
        }

        private fun runTransits() {
            if (pendingTransits.isEmpty()) return
            val batch = pendingTransits.values.toList()
            pendingTransits.clear()
            for (p in batch) {
                val s = p.session
                val group = p.group.ifEmpty { listOf(s.sub) }.let { g -> if (s.sub in g) g else g + s.sub }
                try {
                    if (group.any { it.isRemoved } || !s.level.server.isRunning) continue
                    val now = s.level.gameTime
                    val members = group.map { SubLevelDimTransit.Member(it, trail(s.level, it, now).cur) }
                    for (m in group) sessions[Key(m.uniqueId, s.key.portal)]?.let { end(it, flipped = false) }
                    val moved = SubLevelDimTransit.transitGroup(s.level, s.exitLevel, members, s.map)
                    if (moved == null) {
                        retryAt[s.sub.uniqueId] = now + RETRY_TICKS
                        start(s.level, s.exitLevel, s.sub, s.key, p.ap, s.d, s.map, now)
                        continue
                    }
                    for (m in moved) {
                        trails.remove(m.uniqueId)
                        if (p.exitPortal != null) {
                            exitLatches[m.uniqueId] = ExitLatch(
                                s.exitLevel, p.exitPortal, s.map.point(p.ap.c), s.map.vector(s.d), s.exitLevel.gameTime
                            )
                        }
                    }
                } catch (t: Throwable) {
                    LOG.error("Moving {} through a cross-dimension portal failed", s.sub.uniqueId, t)
                } finally {
                    for (m in group) transiting -= m.uniqueId
                }
            }
        }

        private fun reap() {
            if (sessions.isNotEmpty()) {
                for (s in sessions.values.toList()) {
                    if (s.sub.isRemoved || s.lastTick < s.level.gameTime) end(s, flipped = false)
                }
            }
            if (trails.size > 64) trails.values.removeIf { it.tick < it.level.gameTime - 2 }
        }

        fun imagesInto(level: ServerLevel): List<Pair<ServerSubLevel, Mapping>> {
            if (sessions.isEmpty()) return emptyList()
            var out: MutableList<Pair<ServerSubLevel, Mapping>>? = null
            for (s in sessions.values) {
                if (!s.crossDim || s.exitLevel !== level || s.sub.isRemoved) continue
                (out ?: ArrayList<Pair<ServerSubLevel, Mapping>>(2).also { out = it }) += s.sub to s.map
            }
            return out ?: emptyList()
        }

        fun portalRemoved(level: ServerLevel, portal: Long) {
            for (s in sessions.values.toList()) if (s.level === level && s.key.portal == portal) end(s, flipped = false)
        }

        private fun clear() {
            retryAt.clear()
            pendingTransits.clear()
            transiting.clear()
            exitLatches.clear()
            sessions.clear()
            imagesDirty = true
            trails.clear()
            SubLevelVolume.clear()
        }

        private fun depthLimit(sub: ServerSubLevel): Double {
            val b = sub.plot.boundingBox
            val dx = b.maxX() - b.minX() + 1.0
            val dy = b.maxY() - b.minY() + 1.0
            val dz = b.maxZ() - b.minZ() + 1.0
            return sqrt(dx * dx + dy * dy + dz * dz) + MARGIN
        }

        private fun region(p: Vec3, n: Vec3, w: Vec3, hw: Double, h: Vec3, hh: Double, depth: Double) = doubleArrayOf(
            p.x, p.y, p.z, n.x, n.y, n.z, w.x, w.y, w.z, hw, h.x, h.y, h.z, hh, SKIN, depth
        )

        private fun syncData(ap: Aperture, d: Vec3, map: Mapping) = doubleArrayOf(
            ap.c.x, ap.c.y, ap.c.z, d.x, d.y, d.z, map.q.x, map.q.y, map.q.z, map.q.w, map.t.x, map.t.y, map.t.z
        )
    }

    internal class Aperture(val c: Vec3, val n: Vec3, val w: Vec3, val hw: Double, val h: Vec3, val hh: Double) {
        companion object {
            fun of(plane: PortalPlane): Aperture {
                val (a1, a2) = Direction.Axis.entries.filter { it != plane.axis }
                val box = plane.box
                return Aperture(
                    plane.center, plane.normal,
                    unit(a1), (box.max(a1) - box.min(a1)) * 0.5,
                    unit(a2), (box.max(a2) - box.min(a2)) * 0.5,
                )
            }

            private fun unit(a: Direction.Axis): Vec3 =
                Direction.fromAxisAndDirection(a, Direction.AxisDirection.POSITIVE).let { Vec3(it.stepX.toDouble(), it.stepY.toDouble(), it.stepZ.toDouble()) }
        }
    }

    class Mapping(val q: Quaterniond, val t: Vector3d) {
        fun point(p: Vec3): Vec3 {
            val v = q.transform(Vector3d(p.x, p.y, p.z)).add(t)
            return Vec3(v.x, v.y, v.z)
        }

        fun vector(v: Vec3): Vec3 {
            val r = q.transform(Vector3d(v.x, v.y, v.z))
            return Vec3(r.x, r.y, r.z)
        }

        fun inverse(): Mapping {
            val qi = Quaterniond(q).conjugate()
            return Mapping(qi, qi.transform(Vector3d(t)).negate())
        }

        companion object {
            fun of(t: PortalTransform): Mapping {
                val x = t.vector(Vec3(1.0, 0.0, 0.0))
                val y = t.vector(Vec3(0.0, 1.0, 0.0))
                val z = t.vector(Vec3(0.0, 0.0, 1.0))
                val m = Matrix3d(x.x, x.y, x.z, y.x, y.y, y.z, z.x, z.y, z.z)
                val q = Quaterniond().setFromNormalized(m).normalize()
                val o = t.point(Vec3.ZERO)
                return Mapping(q, Vector3d(o.x, o.y, o.z))
            }
        }
    }
}