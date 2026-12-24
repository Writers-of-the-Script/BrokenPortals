package dev.dominiklol.brokenportals.impl.compat.simulated

import dev.ryanhcode.sable.sublevel.ServerSubLevel
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.network.PacketSender
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import dev.dominiklol.brokenportals.impl.compat.sable.StaffBeam
import dev.dominiklol.brokenportals.impl.compat.sable.StaffDims
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle
import dev.dominiklol.brokenportals.impl.compat.simulated.network.BPSimPackets
import dev.dominiklol.brokenportals.impl.compat.simulated.network.StaffCarrySync
import org.joml.Quaterniond
import org.joml.Quaterniondc
import org.joml.Vector3d
import org.joml.Vector3dc
import java.util.*
import kotlin.math.abs

object SubLevelStaffCarry {
    private const val FORGET_TICKS = 40

    private const val PREFER_BEAM = 0.25

    private data class Pair(val player: UUID, val body: UUID)

    private class Chain(var map: SubLevelStraddle.Mapping?, var seenAt: Long)

    private val chains = HashMap<Pair, Chain>()
    private var hooked = false

    @JvmStatic
    fun mappingFor(player: UUID, body: ServerSubLevel, relativeGoal: Vector3dc, plotAnchor: Vector3dc): SubLevelStraddle.Mapping? {
        hook()
        val level = body.level
        server = level.server
        val now = level.gameTime
        val key = Pair(player, body.uniqueId)
        var chain = chains[key]
        if (chain == null || now - chain.seenAt > 2) {
            chain = Chain(null, now)
            chains[key] = chain
            set(level, key, chain, grabMapping(level, player, body, relativeGoal, plotAnchor), force = true)
        }
        chain.seenAt = now
        if (chains.size > 32) chains.values.removeIf { now - it.seenAt > FORGET_TICKS }
        return chain.map
    }

    private fun grabMapping(level: ServerLevel, player: UUID, body: ServerSubLevel, rel: Vector3dc, plotAnchor: Vector3dc): SubLevelStraddle.Mapping? {
        val p = StaffDims.player(level, player) ?: return null
        if (p.serverLevel() !== level) return crossMapping(p, level, body, rel, plotAnchor)
        val eye = p.eyePosition
        val goal = eye.add(rel.x(), rel.y(), rel.z())
        val anchor = body.logicalPose().transformPosition(Vec3(plotAnchor.x(), plotAnchor.y(), plotAnchor.z()))
        val portals = ServerPortalRegistry.of(level)

        val length = rel.length()
        val beam = if (length < 1.0e-6) null
        else StaffBeam.mapping(StaffBeam.trace(level, portals, eye, Vec3(rel.x(), rel.y(), rel.z()), length))

        fun miss(m: SubLevelStraddle.Mapping?): Double = (m?.point(goal) ?: goal).distanceTo(anchor)

        var best = beam
        var bestMiss = miss(beam) - PREFER_BEAM
        fun consider(m: SubLevelStraddle.Mapping?) {
            val d = miss(m)
            if (d < bestMiss) { best = m; bestMiss = d }
        }
        consider(null)
        for (a in portals) {
            if (a.isRemoved || a.exitOnly || a.isCrossDimension) continue
            val (_, t) = PortalTeleport.pair(level, a) ?: continue
            val m = SubLevelStraddle.Mapping.of(t)
            consider(m)
            consider(m.inverse())
        }
        return simplify(best)
    }

    private fun crossMapping(p: ServerPlayer, shipLevel: ServerLevel, body: ServerSubLevel, rel: Vector3dc, plotAnchor: Vector3dc): SubLevelStraddle.Mapping? {
        val goal = p.eyePosition.add(rel.x(), rel.y(), rel.z())
        val anchor = body.logicalPose().transformPosition(Vec3(plotAnchor.x(), plotAnchor.y(), plotAnchor.z()))
        var best: SubLevelStraddle.Mapping? = null
        var bestMiss = Double.MAX_VALUE
        for (a in ServerPortalRegistry.of(p.serverLevel())) {
            if (a.isRemoved || a.exitOnly || !a.isCrossDimension || a.linkedDim != shipLevel.dimension()) continue
            val b = a.partner(p.server) ?: continue
            val t = a.transformTo(b) ?: continue
            val m = SubLevelStraddle.Mapping.of(t)
            val miss = m.point(goal).distanceTo(anchor)
            if (miss < bestMiss) { best = m; bestMiss = miss }
        }
        return best
    }

    internal fun onBodyMoved(body: UUID, m: SubLevelStraddle.Mapping) {
        for ((pair, chain) in chains) if (pair.body == body) set(null, pair, chain, simplify(compose(chain.map, m)))
    }

    private fun onPlayerMoved(level: ServerLevel?, player: UUID, m: SubLevelStraddle.Mapping?) {
        for ((pair, chain) in chains) {
            if (pair.player != player) continue

            set(level, pair, chain, if (m == null) null else simplify(compose(inverse(m), chain.map)))
        }
    }

    private fun set(level: ServerLevel?, pair: Pair, chain: Chain, m: SubLevelStraddle.Mapping?, force: Boolean = false) {
        val changed = force || chain.map !== m
        chain.map = m
        if (changed) sync(level, pair, m)
    }

    private fun sync(level: ServerLevel?, pair: Pair, m: SubLevelStraddle.Mapping?) {
        val lvl = findPlayer(pair.player)?.serverLevel() ?: level ?: return
        val data = if (m == null) emptyList() else listOf(m.q.x, m.q.y, m.q.z, m.q.w, m.t.x, m.t.y, m.t.z)
        val packet = BPSimPackets.STAFF_CARRY_SYNC_PACKET.of(
            StaffCarrySync(
                pair.player.mostSignificantBits, pair.player.leastSignificantBits,
                pair.body.mostSignificantBits, pair.body.leastSignificantBits,
                data,
            )
        )

        lvl.server.execute { PacketSender.sendToPlayersInLevel(lvl, packet) }
    }

    private var server: MinecraftServer? = null

    private fun findPlayer(id: UUID): ServerPlayer? = server?.playerList?.getPlayer(id)

    private fun hook() {
        if (hooked) return
        hooked = true
        PortalApi.addTeleportListener { entity, from, to ->
            if (entity !is ServerPlayer || chains.isEmpty()) return@addTeleportListener
            server = entity.server
            val t = from.transformTo(to)
            onPlayerMoved(entity.serverLevel(), entity.uuid, t?.let { SubLevelStraddle.Mapping.of(it) })
        }
    }

    @JvmStatic
    fun mapPoint(m: SubLevelStraddle.Mapping, p: Vector3d): Vector3d = m.q.transform(p).add(m.t)

    @JvmStatic
    fun mapOrientation(m: SubLevelStraddle.Mapping, q: Quaterniondc): Quaterniond = Quaterniond(m.q).mul(q)

    private fun compose(first: SubLevelStraddle.Mapping?, second: SubLevelStraddle.Mapping?): SubLevelStraddle.Mapping? {
        if (first == null) return second
        if (second == null) return first
        val q = Quaterniond(second.q).mul(first.q)
        val t = second.q.transform(Vector3d(first.t)).add(second.t)
        return SubLevelStraddle.Mapping(q, t)
    }

    private fun inverse(m: SubLevelStraddle.Mapping): SubLevelStraddle.Mapping {
        val q = Quaterniond(m.q).conjugate()
        return SubLevelStraddle.Mapping(q, q.transform(Vector3d(m.t)).negate())
    }

    private fun simplify(m: SubLevelStraddle.Mapping?): SubLevelStraddle.Mapping? {
        if (m == null) return null
        val still = m.t.lengthSquared() < 1.0e-10 && abs(abs(m.q.w) - 1.0) < 1.0e-10
        return if (still) null else m
    }
}
