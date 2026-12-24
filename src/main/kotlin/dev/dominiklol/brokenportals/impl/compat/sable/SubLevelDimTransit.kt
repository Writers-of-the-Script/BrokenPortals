/*
 * Plot block copy, free-plot search and stale-actor rebinding adapted from IPSable
 * (ipl.sable.transit.SableTransitOps), Copyright the IPSable authors, licensed under the Apache License 2.0.
 * Modified for The Broken Script.
 */
package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle
import dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.math.BoundingBox3i
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.mixinterface.entity.entities_stick_sublevels.packet_mixin.PacketActuallyInSubLevelExtension
import dev.ryanhcode.sable.platform.SableAssemblyPlatform
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.portal.DimensionTransition
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ServerEvents
import dev.dominiklol.brokenportals.impl.compat.sable_ragdoll.PlotEntityFixups
import dev.dominiklol.brokenportals.impl.compat.simulated.SimulatedRopeTransit
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender
import dev.dominiklol.brokenportals.impl.crossdim.SeamlessDimServer
import dev.dominiklol.brokenportals.impl.mixin.features.portal.EntityVehicleAccessor
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import org.joml.Quaterniond
import org.joml.Vector3d
import org.slf4j.LoggerFactory
import java.util.*
import kotlin.math.asin
import kotlin.math.atan2

@Suppress("UnstableApiUsage")
object SubLevelDimTransit {
    private val LOG = LoggerFactory.getLogger("Portal/SableDimTransit")

    private const val REBIND_TICKS = 100

    private const val VELOCITY_TICKS = 20

    class Member(val source: ServerSubLevel, val pose: Pose3d)

    fun transitGroup(from: ServerLevel, to: ServerLevel, members: List<Member>, map: SubLevelStraddle.Mapping): List<ServerSubLevel>? {
        if (members.isEmpty()) return emptyList()
        val sourceContainer = SubLevelContainer.getContainer(from) ?: return null
        val destContainer = SubLevelContainer.getContainer(to) ?: run {
            LOG.warn("{} has no ship container; {} ship(s) stay in {}", to.dimension().location(), members.size, from.dimension().location())
            return null
        }
        for (m in members) if (destContainer.getSubLevel(m.source.uniqueId) != null) {
            LOG.warn("{} already has a ship {}; not moving it", to.dimension().location(), m.source.uniqueId)
            return null
        }

        val velocities = members.map { m ->
            val handle = RigidBodyHandle.of(m.source)?.takeIf { it.isValid }
            val linear = handle?.getLinearVelocity(Vector3d()) ?: Vector3d(m.source.latestLinearVelocity)
            val angular = handle?.getAngularVelocity(Vector3d()) ?: Vector3d(m.source.latestAngularVelocity)
            map.q.transform(linear) to map.q.transform(angular)
        }

        val dests = ArrayList<ServerSubLevel>(members.size)
        for (m in members) {
            val plot = firstEmptyPlot(destContainer)
            val destPose = Pose3d(m.pose)
            val p = map.point(Vec3(m.pose.position().x(), m.pose.position().y(), m.pose.position().z()))
            destPose.position().set(p.x, p.y, p.z)
            destPose.orientation().premul(map.q)
            val dest = plot?.let { destContainer.allocateSubLevel(m.source.uniqueId, it.first, it.second, destPose) as? ServerSubLevel }
            if (dest == null) {
                LOG.warn("{} has no free ship plot; {} ship(s) stay in {}", to.dimension().location(), members.size, from.dimension().location())
                for (d in dests) destContainer.removeSubLevel(d, SubLevelRemovalReason.REMOVED)
                return null
            }
            m.source.name?.let { dest.name = it }
            m.source.userDataTag?.let { dest.userDataTag = it.copy() }
            dests += dest
        }

        val shifts = HashMap<UUID, BlockPos>()
        members.forEachIndexed { i, m -> shifts[m.source.uniqueId] = plotShift(m.source.plot, dests[i].plot) }

        val ropes = try {
            SimulatedRopeTransit.beforeCopy(from, members.map { it.source }, shifts.keys)
        } catch (t: Throwable) {
            LOG.warn("Sorting out the ropes on {} ship(s) failed", members.size, t); null
        }
        ropes?.takeIf { it.broken > 0 }?.let {
            LOG.info("Broke {} rope(s) to things staying in {}", it.broken, from.dimension().location())
        }

        val joints = SubLevelSchematicSerializationContext(SubLevelSchematicSerializationContext.Type.SAVE, BoundingBox3i(0, 0, 0, 0, 0, 0))
        for ((id, shift) in shifts) {
            joints.mappings[id] = SubLevelSchematicSerializationContext.SchematicMapping(
                Vector3d(), Quaterniond(), id,
            ) { pos -> (pos as BlockPos).offset(shift) }
        }

        var copied = 0
        members.forEachIndexed { i, m -> copied += copyPlot(m.source.plot, dests[i].plot, from, to,
            shifts, map, ropes, joints) }
        var moved = 0
        members.forEachIndexed { i, m -> moved += movePlotEntities(from, to, m.source, dests[i], map) }

        for (m in members) sourceContainer.removeSubLevel(m.source, SubLevelRemovalReason.REMOVED)

        dests.forEachIndexed { i, d ->
            Tasks.velocity(d, velocities[i].first, velocities[i].second)
            Tasks.rebind(d)
        }
        LOG.info(
            "Moved {} from {} to {} ({} blocks, {} plot entities)",
            if (members.size == 1) "ship ${members[0].source.uniqueId}" else "${members.size} joined ships",
            from.dimension().location(), to.dimension().location(), copied, moved
        )
        return dests
    }

    private fun plotShift(src: ServerLevelPlot, dst: ServerLevelPlot): BlockPos {
        val a = src.toGlobal(ChunkPos(0, 0))
        val b = dst.toGlobal(ChunkPos(0, 0))
        return BlockPos((b.x - a.x) shl 4, 0, (b.z - a.z) shl 4)
    }

    private fun firstEmptyPlot(container: SubLevelContainer): Pair<Int, Int>? {
        val side = 1 shl container.logSideLength
        val occupancy = container.occupancy
        for (x in 0 until side) for (z in 0 until side) {
            if (!occupancy.get(container.getIndex(x, z))) return x to z
        }
        return null
    }

    private class Placed(val pos: BlockPos, val chunk: LevelChunk, val state: BlockState)

    private fun copyPlot(
        src: ServerLevelPlot, dst: ServerLevelPlot, srcLevel: ServerLevel, dstLevel: ServerLevel,
        shifts: Map<UUID, BlockPos>, map: SubLevelStraddle.Mapping, ropes: SimulatedRopeTransit.Plan?,
        joints: SubLevelSchematicSerializationContext,
    ): Int {
        val minY = dstLevel.minBuildHeight
        val maxY = dstLevel.maxBuildHeight
        val placed = ArrayList<Placed>()
        var skipped = 0

        SableAssemblyPlatform.INSTANCE.setIgnoreOnPlace(dstLevel, true)
        try {
            for (holder in src.loadedChunks) {
                val srcChunk = holder.chunk ?: continue
                val srcPos = srcChunk.pos
                val local = src.toLocal(srcPos)
                val dstPos = dst.toGlobal(local)
                if (dst.getChunkHolder(local) == null) dst.newEmptyChunk(dstPos)
                val dstChunk = dst.getChunk(local)
                if (dstChunk == null) {
                    LOG.warn("Couldn't create the copy's chunk at plot {}", local)
                    continue
                }

                val sections = srcChunk.sections
                for (index in 0 until srcChunk.sectionsCount) {
                    val section = sections[index] ?: continue
                    if (section.hasOnlyAir()) continue
                    val baseY = srcChunk.getSectionYFromSectionIndex(index) shl 4
                    for (ly in 0 until 16) {
                        val y = baseY + ly
                        val inRange = y in minY until maxY
                        for (lx in 0 until 16) for (lz in 0 until 16) {
                            val state = section.getBlockState(lx, ly, lz)
                            if (state.isAir) continue
                            if (!inRange) {
                                skipped++
                                continue
                            }
                            val srcBlock = BlockPos(srcPos.minBlockX + lx, y, srcPos.minBlockZ + lz)
                            val dstBlock = BlockPos(dstPos.minBlockX + lx, y, dstPos.minBlockZ + lz)

                            val tag: CompoundTag? = srcChunk.getBlockEntity(srcBlock)?.let { be ->
                                saveForMove(be, srcLevel, joints).also {
                                    it.putInt("x", dstBlock.x); it.putInt("y", dstBlock.y); it.putInt("z", dstBlock.z)
                                    SimulatedRopeTransit.rewrite(ropes, it, shifts, map)
                                }
                            }
                            dstChunk.setBlockState(dstBlock, state, true)
                            placed += Placed(dstBlock, dstChunk, state)
                            if (tag != null) dstChunk.getBlockEntity(dstBlock)?.loadWithComponents(tag, dstLevel.registryAccess())
                        }
                    }
                }
            }
        } finally {
            SableAssemblyPlatform.INSTANCE.setIgnoreOnPlace(dstLevel, false)
        }

        val air = Blocks.AIR.defaultBlockState()
        for (p in placed) {
            try {
                SubLevelAssemblyHelper.markAndNotifyBlock(dstLevel, p.pos, p.chunk, air, p.state, 3, 512)
            } catch (t: Throwable) {
                LOG.warn("Notifying neighbours of the copied block at {} failed", p.pos, t)
            }
        }

        val chunks = Collections.newSetFromMap(IdentityHashMap<LevelChunk, Boolean>())
        for (p in placed) chunks += p.chunk
        for (chunk in chunks) {
            try {
                chunk.registerAllBlockEntitiesAfterLevelLoad()
                dstLevel.startTickingChunk(chunk)
            } catch (t: Throwable) {
                LOG.warn("Starting the copied chunk {} failed; machinery on it may not tick", chunk.pos, t)
            }
        }

        if (skipped > 0) {
            LOG.warn("{} blocks were outside {}'s build height and were left behind", skipped, dstLevel.dimension().location())
        }
        return placed.size
    }

    private fun saveForMove(be: BlockEntity, level: ServerLevel, joints: SubLevelSchematicSerializationContext): CompoundTag {
        val before = SubLevelSchematicSerializationContext.getCurrentContext()
        SubLevelSchematicSerializationContext.setCurrentContext(joints)
        try {
            return be.saveWithFullMetadata(level.registryAccess())
        } finally {
            SubLevelSchematicSerializationContext.setCurrentContext(before)
        }
    }

    private fun movePlotEntities(from: ServerLevel, to: ServerLevel, source: ServerSubLevel, dest: ServerSubLevel, map: SubLevelStraddle.Mapping): Int {
        val b = source.plot.boundingBox
        val box = AABB(
            b.minX().toDouble(), b.minY().toDouble(), b.minZ().toDouble(),
            b.maxX() + 1.0, b.maxY() + 1.0, b.maxZ() + 1.0,
        ).inflate(1.0)
        val srcOrigin = source.plot.toGlobal(ChunkPos(0, 0))
        val dstOrigin = dest.plot.toGlobal(ChunkPos(0, 0))
        val offset = Vec3(((dstOrigin.x - srcOrigin.x) shl 4).toDouble(), 0.0, ((dstOrigin.z - srcOrigin.z) shl 4).toDouble())

        val container = SubLevelContainer.getContainer(from)
        var moved = 0
        for (entity in from.getEntitiesOfClass(Entity::class.java, box) { it.vehicle == null && !it.isRemoved }) {
            if (entity is ServerPlayer) continue
            val owner = container?.getPlot(entity.chunkPosition())?.subLevel
            if (owner != null && owner !== source) continue
            val riders = takeOffPlayers(entity)
            var moved1: Entity? = null
            val oldPos = entity.position()
            try {
                val target = entity.position().add(offset)
                moved1 = entity.changeDimension(
                    DimensionTransition(to, target, entity.deltaMovement, entity.yRot, entity.xRot, DimensionTransition.DO_NOTHING)
                )
                if (moved1 != null) {
                    moved++
                    PlotEntityFixups.afterMove(moved1, oldPos)
                }
            } catch (t: Throwable) {
                LOG.warn("Moving {} with ship {} failed", entity, source.uniqueId, t)
            }
            if (riders.isNotEmpty()) carryRiders(riders, from, to, source, dest, map, moved1 != null)
        }
        return moved
    }

    private class Rider(val player: ServerPlayer, val seat: UUID, val pos: Vec3)

    private fun takeOffPlayers(root: Entity): List<Rider> {
        val players = root.indirectPassengers.filterIsInstance<ServerPlayer>()
        if (players.isEmpty()) return emptyList()
        return players.mapNotNull { player ->
            val seat = player.vehicle ?: return@mapNotNull null
            val world = worldPosition(player)
            unseat(player, seat)
            if (player.vehicle != null) return@mapNotNull null
            Rider(player, seat.uuid, world)
        }
    }

    private fun unseat(player: ServerPlayer, seat: Entity) {
        val acc = player as EntityVehicleAccessor
        acc.`bp$setVehicle`(null)
        (seat as EntityVehicleAccessor).`bp$removePassenger`(player)
    }

    private fun worldPosition(entity: Entity): Vec3 {
        val pos = entity.position()
        val container = SubLevelContainer.getContainer(entity.level()) ?: return pos
        if (!container.inBounds(entity.chunkPosition())) return pos
        val sub = container.getPlot(entity.chunkPosition())?.subLevel ?: return pos
        return sub.logicalPose().transformPosition(pos)
    }

    private fun carryRiders(
        riders: List<Rider>, from: ServerLevel, to: ServerLevel, source: ServerSubLevel, dest: ServerSubLevel, map: SubLevelStraddle.Mapping,
        seatMoved: Boolean,
    ) {
        for (r in riders) {
            val player = r.player
            if (player.isRemoved || player.level() !== from) continue
            try {
                val (yaw, pitch) = mapLook(map, player.yRot, player.xRot)
                val v = source.latestLinearVelocity
                val motion = map.vector(Vec3(v.x, v.y, v.z).scale(1.0 / 20.0))
                val pos = map.point(r.pos)

                if (CrossDimSender.openViews(player).keys.any { it === to }) {
                    SeamlessDimServer.switch(player, from, to, PortalTeleport.Result(pos, yaw, pitch, motion))
                    player.connection.teleport(pos.x, pos.y, pos.z, yaw, pitch)
                } else {
                    player.teleportTo(to, pos.x, pos.y, pos.z, yaw, pitch)
                }

                val seat = if (seatMoved) to.getEntity(r.seat) else null
                if (seat != null && !seatOnShip(seat, to, dest)) {
                    val here = SubLevelContainer.getContainer(to)?.getPlot(seat.chunkPosition())?.subLevel
                    LOG.warn(
                        "Seat {} of {} isn't on {} after the move (at {}, plot there: {}; ship's plot centre {}, bounds {}); leaving them standing",
                        r.seat, player.gameProfile.name, dest.uniqueId, seat.position(), here?.uniqueId,
                        dest.plot.centerBlock, dest.plot.boundingBox,
                    )
                    continue
                }
                if (seat != null && !seat.isRemoved && player.startRiding(seat, true)) {
                    PlotEntityFixups.afterRemount(seat, player)
                    RiderResync.add(player, seat, dest)
                    continue
                }
                if (seatMoved) Remounts.add(player, r.seat, to, dest)
                else LOG.warn("Seat {} of {} didn't make it to {}; leaving them standing", r.seat, player.gameProfile.name, to.dimension().location())
            } catch (t: Throwable) {
                LOG.warn("Carrying {} with ship {} failed", player.gameProfile.name, source.uniqueId, t)
            }
        }
    }

    private object RiderResync {
        private const val MAX_TICKS = 40
        private const val TRACKED_TICKS = 2

        @JvmField
        var debug = false

        private class Entry(val player: ServerPlayer, val seat: Entity, val ship: ServerSubLevel, var left: Int) {
            var trackedFor = 0
        }

        private val pending = ArrayList<Entry>()
        private var hooked = false

        fun add(player: ServerPlayer, seat: Entity, ship: ServerSubLevel) {
            if (!hooked) {
                hooked = true
                ServerEvents.TICK_END.on { tick() }
                ServerEvents.STOP.on { pending.clear() }
            }
            pending.removeIf { it.player === player }
            pending += Entry(player, seat, ship, MAX_TICKS)
            if (debug) log("mounted", Entry(player, seat, ship, 0))
        }

        private fun tick() {
            if (pending.isEmpty()) return
            pending.removeIf { e ->
                val p = e.player
                if (p.isRemoved || e.ship.isRemoved || e.seat.isRemoved) {
                    if (debug) log("dropped (removed)", e)
                    return@removeIf true
                }
                if (p.vehicle !== e.seat) {
                    if (debug) log("dropped (no longer on the seat)", e)
                    return@removeIf true
                }
                if (e.ship.trackingPlayers.contains(p.uuid)) e.trackedFor++
                if (e.trackedFor < TRACKED_TICKS) {
                    if (--e.left > 0) return@removeIf false
                    if (debug) log("gave up: never tracked the ship", e)
                    return@removeIf true
                }
                sendSeatInPlot(e.seat, p)
                p.connection.send(ClientboundSetPassengersPacket(e.seat))
                val local = e.ship.logicalPose().transformPositionInverse(p.position())
                p.connection.send(
                    ClientboundPlayerPositionPacket(
                        local.x, local.y, local.z, p.yRot, p.xRot, emptySet(), -1,
                    )
                )
                if (debug) log("re-sent mount", e)
                true
            }
        }

        private fun sendSeatInPlot(seat: Entity, rider: ServerPlayer) {
            val packet = ClientboundTeleportEntityPacket(seat)
            (packet as PacketActuallyInSubLevelExtension)
                .`sable$setActuallyInSubLevel`(true)
            (seat.level() as? ServerLevel)?.chunkSource?.broadcast(seat, packet)
            rider.connection.send(packet)
        }

        private fun log(what: String, e: Entry) {
            val p = e.player
            LOG.info(
                "[rider] {} {}: player {} in {}, vehicle {}, seat {} at {} (on ship: {}), ship {} tracked: {}",
                what, p.gameProfile.name, p.position(), p.level().dimension().location(), p.vehicle?.uuid,
                e.seat.uuid, e.seat.position(), seatOnShip(e.seat, e.seat.level() as ServerLevel, e.ship), e.ship.uniqueId,
                e.ship.trackingPlayers.contains(p.uuid),
            )
        }
    }

    private object Remounts {
        private const val MAX_TICKS = 40

        private class Remount(val player: ServerPlayer, val seat: UUID, val level: ServerLevel, val ship: ServerSubLevel, var left: Int)

        private val pending = ArrayList<Remount>()
        private var hooked = false

        fun add(player: ServerPlayer, seat: UUID, level: ServerLevel, ship: ServerSubLevel) {
            if (!hooked) {
                hooked = true
                ServerEvents.TICK_END.on { tick() }
                ServerEvents.STOP.on { pending.clear() }
            }
            pending.removeIf { it.player === player }
            pending += Remount(player, seat, level, ship, MAX_TICKS)
        }

        private fun tick() {
            if (pending.isEmpty()) return
            pending.removeIf { r ->
                val p = r.player
                if (p.isRemoved || p.level() !== r.level || p.vehicle != null || r.ship.isRemoved) return@removeIf true
                val tracked = r.ship.trackingPlayers.contains(p.uuid)
                if (!tracked && --r.left > 0) return@removeIf false
                val seat = r.level.getEntity(r.seat)
                if (seat == null || seat.isRemoved) {
                    if (--r.left > 0) return@removeIf false
                    LOG.warn("Seat {} of {} not found after the move; leaving them standing", r.seat, p.gameProfile.name)
                    return@removeIf true
                }
                if (!seatOnShip(seat, r.level, r.ship)) {
                    LOG.warn("Seat {} of {} isn't on its ship after the move (at {}); leaving them standing", r.seat, p.gameProfile.name, seat.position())
                    return@removeIf true
                }
                if (p.startRiding(seat, true)) {
                    PlotEntityFixups.afterRemount(seat, p)
                    RiderResync.add(p, seat, r.ship)
                }
                true
            }
        }
    }

    private fun seatOnShip(seat: Entity, level: ServerLevel, ship: ServerSubLevel): Boolean {
        val container = SubLevelContainer.getContainer(level) ?: return false
        if (!container.inBounds(seat.chunkPosition())) return true
        return container.getPlot(seat.chunkPosition())?.subLevel === ship
    }

    private fun mapLook(map: SubLevelStraddle.Mapping, yaw: Float, pitch: Float): Pair<Float, Float> {
        val d = map.vector(Vec3.directionFromRotation(pitch, yaw))
        val newYaw = Math.toDegrees(atan2(-d.x, d.z)).toFloat()
        val newPitch = Math.toDegrees(asin((-d.y).coerceIn(-1.0, 1.0))).toFloat()
        return newYaw to newPitch
    }

    private object Tasks {
        private class Velocity(val sub: ServerSubLevel, val linear: Vector3d, val angular: Vector3d, var left: Int)
        private class Rebind(val sub: ServerSubLevel, var left: Int)

        private val velocities = ArrayList<Velocity>()
        private val rebinds = ArrayList<Rebind>()
        private var hooked = false

        fun velocity(sub: ServerSubLevel, linear: Vector3d, angular: Vector3d) {
            if (linear.lengthSquared() < 1.0e-8 && angular.lengthSquared() < 1.0e-8) return
            hook()
            val v = Velocity(sub, linear, angular, VELOCITY_TICKS)
            if (!apply(v)) velocities += v
        }

        fun rebind(sub: ServerSubLevel) {
            hook()
            rebinds += Rebind(sub, REBIND_TICKS)
        }

        private fun hook() {
            if (hooked) return
            hooked = true
            ServerEvents.TICK_END.on { tick() }
            ServerEvents.STOP.on { velocities.clear(); rebinds.clear() }
        }

        private fun tick() {
            if (velocities.isNotEmpty()) velocities.removeIf { v -> v.sub.isRemoved || apply(v) || --v.left <= 0 }
            if (rebinds.isNotEmpty()) rebinds.removeIf { r ->
                if (r.sub.isRemoved) return@removeIf true
                rebindStale(r.sub)
                --r.left <= 0
            }
        }

        private fun apply(v: Velocity): Boolean {
            val handle = RigidBodyHandle.of(v.sub) ?: return false
            if (!handle.isValid) return false
            val curLinear = handle.getLinearVelocity(Vector3d())
            val curAngular = handle.getAngularVelocity(Vector3d())
            handle.addLinearAndAngularVelocity(Vector3d(v.linear).sub(curLinear), Vector3d(v.angular).sub(curAngular))
            return true
        }

        private fun rebindStale(sub: ServerSubLevel) {
            val plot = sub.plot
            val level = sub.level
            var stale: MutableList<BlockPos>? = null
            for (actor in plot.blockEntityActors) {
                val be = actor as? BlockEntity ?: continue
                val live = level.getBlockEntity(be.blockPos)
                if (live != null && live !== be) (stale ?: ArrayList<BlockPos>().also { stale = it }) += be.blockPos
            }
            stale?.forEach { pos ->
                try {
                    plot.onBlockChange(pos, level.getBlockState(pos))
                } catch (t: Throwable) {
                    LOG.warn("Rebinding the block entity at {} on {} failed", pos, sub.uniqueId, t)
                }
            }
        }
    }
}
