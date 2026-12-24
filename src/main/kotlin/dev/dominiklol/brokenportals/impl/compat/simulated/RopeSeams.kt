/*
 * Seam bookkeeping (prefix composition, re-unification, break monitor) adapted from IPSable
 * (ipl.sable.transit.IplRopePortalSeam), Copyright the IPSable authors, licensed under the Apache License 2.0.
 * Modified for The Broken Script.
 */
package dev.dominiklol.brokenportals.impl.compat.simulated

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity
import dev.ryanhcode.sable.api.physics.`object`.rope.RopePhysicsObject
import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import dev.simulated_team.simulated.content.blocks.rope.RopeStrandHolderBehavior
import dev.simulated_team.simulated.content.blocks.rope.strand.server.RopeAttachmentPoint
import dev.simulated_team.simulated.content.blocks.rope.strand.server.ServerLevelRopeManager
import dev.simulated_team.simulated.content.blocks.rope.strand.server.ServerRopeStrand
import net.minecraft.core.Position
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ServerEvents
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle
import dev.dominiklol.brokenportals.impl.compat.sable.natives.PortalRapierNatives
import dev.dominiklol.brokenportals.impl.compat.sable.physics.PortalFusedStep
import dev.dominiklol.brokenportals.impl.compat.simulated.network.BPSimPackets
import dev.dominiklol.brokenportals.impl.compat.simulated.network.RopeRemapSync
import dev.dominiklol.brokenportals.impl.mixin.compat.sable.rope.RapierRopeHandleAccessor
import dev.dominiklol.brokenportals.impl.mixin.compat.sable.rope.RopePhysicsObjectAccessor
import org.joml.Quaterniond
import org.joml.Vector3d
import org.slf4j.LoggerFactory
import java.util.*
import kotlin.math.abs

object RopeSeams {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmField
    var enabled = true

    @JvmStatic
    fun onBodyMoved(level: ServerLevel, sub: ServerSubLevel, map: SubLevelStraddle.Mapping, c: Vec3, d: Vec3) {
        if (!loaded || !enabled) return
        Impl.onBodyMoved(level, sub, map, c, d)
    }

    @JvmStatic
    fun reapply(scene: Long, ropeId: Long, end: Boolean) {
        if (!loaded) return
        Impl.reapply(scene, ropeId, end)
    }

    @JvmStatic
    fun isSeamed(level: ServerLevel, rope: RopePhysicsObject): Boolean {
        if (!loaded) return false
        return Impl.isSeamed(level, rope)
    }

    internal object Impl {
        private val LOG = LoggerFactory.getLogger("Portal/RopeSeams")

        private const val BREAK_STRETCH = 1.75
        private const val EXTREME_STRETCH = 4.0
        private const val MONITOR_TICKS = 20L
        private const val FAR = 1.0e6

        private data class End(val scene: Long, val rope: Long, val end: Boolean)

        private class Prefix(val level: ServerLevel, val q: Quaterniond, val t: Vector3d) {
            fun nearIdentity() = abs(q.w) > 1.0 - 1.0e-9 && t.lengthSquared() < 1.0e-12
            fun matches(o: Prefix) = abs(q.dot(o.q)) > 1.0 - 1.0e-6 && t.distanceSquared(o.t) < 1.0e-4
        }

        private val prefixes = HashMap<End, Prefix>()

        private val clipped = HashSet<Pair<Long, Long>>()

        private var hooked = false

        private fun hook() {
            if (hooked) return
            hooked = true
            ServerEvents.TICK_END.on { monitor() }
            ServerEvents.STOP.on { prefixes.clear(); clipped.clear() }
        }

        fun isSeamed(level: ServerLevel, obj: RopePhysicsObject): Boolean {
            if (prefixes.isEmpty()) return false
            val scene = PortalFusedStep.sceneHandle(level)
            if (scene == 0L) return false
            val id = Sim.idOf(obj) ?: return false
            return End(scene, id, false) in prefixes || End(scene, id, true) in prefixes
        }

        fun onBodyMoved(level: ServerLevel, sub: ServerSubLevel, map: SubLevelStraddle.Mapping, c: Vec3, d: Vec3) {
            if (!PortalRapierNatives.isAvailable) return
            val scene = PortalFusedStep.sceneHandle(level)
            if (scene == 0L) return
            val ends = try {
                PortalRapierNatives.ropesAttachedToSableBody(scene, sub.runtimeId)
            } catch (t: Throwable) {
                LOG.error("Looking up ropes on a ship failed", t); return
            }
            if (ends.isEmpty()) return
            hook()

            val inv = map.inverse()
            for (packed in ends) {
                val rope = packed ushr 1
                val end = (packed and 1L) != 0L
                val key = End(scene, rope, end)
                val old = prefixes[key]
                val next = if (old == null) Prefix(level, Quaterniond(inv.q), Vector3d(inv.t))
                else Prefix(level, Quaterniond(old.q).mul(inv.q), old.q.transform(Vector3d(inv.t)).add(old.t))

                if (next.nearIdentity()) {
                    prefixes.remove(key)
                    setNative(scene, rope, end, null)
                    if (prefixes[key.other()] == null) setClip(scene, rope, null, null)
                    continue
                }
                prefixes[key] = next
                setNative(scene, rope, end, next)
                if (Pair(scene, rope) !in clipped) setClip(scene, rope, c, d)
                Sim.dropDirectLink(level, rope)

                val other = prefixes[key.other()] ?: continue
                if (!next.matches(other)) continue

                val chainQ = Quaterniond(next.q).conjugate()
                val chainT = chainQ.transform(Vector3d(next.t)).negate()
                try {
                    PortalRapierNatives.remapRope(scene, rope, chainT.x, chainT.y, chainT.z, chainQ.x, chainQ.y, chainQ.z, chainQ.w, 0L)
                } catch (t: Throwable) {
                    LOG.error("Moving a rope through a portal failed", t); continue
                }
                prefixes.remove(key); prefixes.remove(key.other())
                setNative(scene, rope, false, null)
                setNative(scene, rope, true, null)
                setClip(scene, rope, null, null)
                Sim.uuidOf(level, rope)?.let { syncRemap(level, it, chainQ, chainT) }
            }
        }

        private fun End.other() = End(scene, rope, !end)

        fun reapply(scene: Long, rope: Long, end: Boolean) {
            val p = prefixes[End(scene, rope, end)] ?: return
            setNative(scene, rope, end, p)
        }

        private fun setNative(scene: Long, rope: Long, end: Boolean, p: Prefix?) {
            try {
                if (p == null) PortalRapierNatives.setRopePortalPrefix(scene, rope, end, false, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0)
                else PortalRapierNatives.setRopePortalPrefix(scene, rope, end, true, p.t.x, p.t.y, p.t.z, p.q.x, p.q.y, p.q.z, p.q.w)
            } catch (t: Throwable) {
                LOG.error("Setting a rope's portal seam failed", t)
            }
        }

        private fun setClip(scene: Long, rope: Long, c: Vec3?, d: Vec3?) {
            val regions = if (c == null || d == null) DoubleArray(0) else {
                val (w, h) = basis(d)
                doubleArrayOf(c.x, c.y, c.z, d.x, d.y, d.z, w.x, w.y, w.z, FAR, h.x, h.y, h.z, FAR, 1.0e-3, FAR)
            }
            try {
                PortalRapierNatives.setRopeClipRegions(scene, rope, regions)
                if (regions.isEmpty()) clipped.remove(Pair(scene, rope)) else clipped.add(Pair(scene, rope))
            } catch (t: Throwable) {
                LOG.error("Setting a rope's seam clip failed", t)
            }
        }

        private fun basis(n: Vec3): Pair<Vec3, Vec3> {
            val a = if (abs(n.y) < 0.9) Vec3(0.0, 1.0, 0.0) else Vec3(1.0, 0.0, 0.0)
            val w = a.cross(n).normalize()
            return w to n.cross(w).normalize()
        }

        private fun syncRemap(level: ServerLevel, uuid: UUID, q: Quaterniond, t: Vector3d) {
            PacketSender.sendToPlayersInLevel(
                level,
                BPSimPackets.ROPE_REMAP_SYNC_PACKET.of(
                    RopeRemapSync(uuid.mostSignificantBits, uuid.leastSignificantBits, listOf(q.x, q.y, q.z, q.w, t.x, t.y, t.z))
                )
            )
        }

        private fun monitor() {
            if (prefixes.isEmpty()) return
            val levels = prefixes.values.map { it.level }.toSet()
            for (level in levels) {
                if (level.gameTime % MONITOR_TICKS != 0L) continue
                val scene = PortalFusedStep.sceneHandle(level)
                if (scene == 0L) continue
                val seamed = prefixes.keys.filter { it.scene == scene }.map { it.rope }.toSet()
                val split = runCatching { PortalRapierNatives.overstretchedRopes(scene, BREAK_STRETCH) }.getOrNull() ?: continue
                val extreme = runCatching { PortalRapierNatives.overstretchedRopes(scene, EXTREME_STRETCH) }.getOrNull() ?: LongArray(0)
                val toBreak = split.filter { it in seamed } + extreme.toList()
                for (rope in toBreak.toSet()) {
                    if (Sim.breakRope(level, rope)) LOG.info("Rope {} stretched too far through a portal: broke it", rope)
                    forget(scene, rope)
                }
                val live = Sim.liveIds(level) ?: continue
                for (rope in seamed) if (rope !in live) forget(scene, rope, native = false)
            }
        }

        private fun forget(scene: Long, rope: Long, native: Boolean = true) {
            prefixes.remove(End(scene, rope, false))
            prefixes.remove(End(scene, rope, true))
            if (native) setClip(scene, rope, null, null) else clipped.remove(Pair(scene, rope))
        }
    }

    private object Sim {
        private val present: Boolean by lazy { PlatformUtil.isModLoaded("simulated") }

        fun idOf(obj: RopePhysicsObject): Long? {
            val handle = (obj as Any as RopePhysicsObjectAccessor).`bp$getHandle`() ?: return null
            return (handle as Any as? RapierRopeHandleAccessor)?.`bp$id`()
        }

        fun liveIds(level: ServerLevel): Set<Long>? = if (!present) null else Impl.strands(level).mapNotNull { idOf(it) }.toSet()

        fun uuidOf(level: ServerLevel, rope: Long): UUID? = if (!present) null else Impl.uuidOf(level, rope)

        fun breakRope(level: ServerLevel, rope: Long): Boolean = present && Impl.breakRope(level, rope)

        fun dropDirectLink(level: ServerLevel, rope: Long) {
            if (present) Impl.dropDirectLink(level, rope)
        }

        private object Impl {
            fun strands(level: ServerLevel): Collection<ServerRopeStrand> =
                ServerLevelRopeManager.getOrCreate(level)!!.allStrands

            fun uuidOf(level: ServerLevel, rope: Long): UUID? = strands(level).firstOrNull { idOf(it) == rope }?.uuid

            fun dropDirectLink(level: ServerLevel, rope: Long) {
                strands(level).firstOrNull { idOf(it) == rope }?.removeConstraints()
            }

            fun breakRope(level: ServerLevel, rope: Long): Boolean {
                val strand = strands(level).firstOrNull { idOf(it) == rope } ?: return false
                for (point in RopeAttachmentPoint.entries) {
                    val att = strand.getAttachment(point) ?: continue
                    val pos = att.blockAttachment()
                    val be = level.getBlockEntity(pos) as? SmartBlockEntity ?: continue
                    val holder = be.getBehaviour(RopeStrandHolderBehavior.TYPE) ?: continue
                    if (!holder.ownsRope()) continue
                    val at = SableCompanion.INSTANCE.projectOutOfSubLevel(level, Vec3.atCenterOf(pos) as Position)
                    holder.destroyRope(null, at, true)
                    return true
                }
                return false
            }
        }
    }
}
