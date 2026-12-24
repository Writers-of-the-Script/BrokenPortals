package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.math.BoundingBox3i
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotDualPacket
import dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotInfoDualPacket
import dev.ryanhcode.sable.network.packets.tcp.ClientboundChangeBoundsSubLevelPacket
import dev.ryanhcode.sable.network.packets.tcp.ClientboundFinalizeSubLevelPacket
import dev.ryanhcode.sable.network.packets.tcp.ClientboundStartTrackingSubLevelPacket
import dev.ryanhcode.sable.network.packets.tcp.ClientboundStopTrackingSubLevelPacket
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import dev.ryanhcode.sable.sublevel.plot.SubLevelPlayerChunkSender
import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ServerEvents
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimSablePayloads
import org.joml.Vector3f
import org.slf4j.LoggerFactory
import java.util.*

object CrossDimShipMirror {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    const val GRACE_TICKS = 20

    @JvmStatic
    fun hook() {
        if (loaded) Impl.hook()
    }

    @JvmStatic
    fun onSwitched(player: ServerPlayer, from: ServerLevel, dest: ServerLevel) {
        if (!loaded) return
        SableDimRoutes.markSwitched(player)
        Impl.onSwitched(player, from, dest)
    }

    @Suppress("UnstableApiUsage")
    private object Impl {
        private val LOG = LoggerFactory.getLogger("Portal/CrossDimShips")

        private class Sent(val plot: Long, val bounds: BoundingBox3i) {
            var unseen = 0
        }

        private val sent = HashMap<UUID, HashMap<ResourceKey<Level>, HashMap<UUID, Sent>>>()

        private val lastDim = HashMap<UUID, ResourceKey<Level>>()

        private var hooked = false
        private var lastMs = 0L

        fun hook() {
            if (hooked) return
            hooked = true
            ServerEvents.TICK_END.on { tick(server) }
            ServerEvents.STOP.on {
                sent.clear()
                lastDim.clear()
                lastMs = 0L
            }
        }

        private fun tick(server: MinecraftServer) {
            val now = System.currentTimeMillis()
            val ms = if (lastMs == 0L) 50 else (now - lastMs).coerceIn(0, 1000).toInt()
            lastMs = now

            val online = HashSet<UUID>()
            for (player in server.playerList.players) {
                online += player.uuid
                try {
                    update(player, ms)
                } catch (t: Throwable) {
                    LOG.error("Sending other-dimension ships to {} failed", player.gameProfile.name, t)
                }
            }
            sent.keys.retainAll(online)
            lastDim.keys.retainAll(online)
        }

        fun onSwitched(player: ServerPlayer, from: ServerLevel, dest: ServerLevel) {
            val mine = sent.getOrPut(player.uuid) { HashMap() }
            lastDim[player.uuid] = dest.dimension()

            SubLevelContainer.getContainer(dest)?.let { container ->
                val mirrored = mine.remove(dest.dimension()).orEmpty()
                for ((id, s) in mirrored) {
                    val sub = container.getSubLevel(id) as? ServerSubLevel ?: continue
                    if (sub.isRemoved || plotLong(sub, container) != s.plot) continue
                    sub.trackingPlayers.add(player.uuid)
                }
            }

            val container = SubLevelContainer.getContainer(from) ?: return
            val ships = HashMap<UUID, Sent>()
            for (sub in container.allSubLevels) {
                if (sub.isRemoved || !sub.trackingPlayers.remove(player.uuid)) continue
                ships[sub.uniqueId] = Sent(plotLong(sub, container), BoundingBox3i(sub.lastNetworkedBoundingBox()))
            }
            mine[from.dimension()] = ships
        }

        private fun update(player: ServerPlayer, ms: Int) {
            val here = player.level().dimension()
            val mine = sent.getOrPut(player.uuid) { HashMap() }

            if (lastDim.put(player.uuid, here) != here) mine.remove(here)

            val views = CrossDimSender.openViews(player)

            mine.keys.retainAll(views.keys.map { it.dimension() }.toSet())

            for ((level, chunks) in views) {
                if (level === player.level()) continue
                val dim = level.dimension()
                val container = SubLevelContainer.getContainer(level) ?: continue

                val tick = container.trackingSystem().interpolationTick - 1
                val ships = mine.getOrPut(dim) { HashMap() }

                val visible = HashMap<UUID, ServerSubLevel>()
                for (sub in container.allSubLevels) {
                    if (sub.isRemoved || !inView(sub, chunks)) continue
                    visible[sub.uniqueId] = sub
                }

                val entries = ArrayList<ClientboundSableSnapshotDualPacket.Entry>(visible.size)

                val it = ships.entries.iterator()
                while (it.hasNext()) {
                    val (id, s) = it.next()
                    if (id in visible) continue
                    val sub = container.getSubLevel(id) as? ServerSubLevel
                    if (sub == null || sub.isRemoved || plotLong(sub, container) != s.plot || ++s.unseen > GRACE_TICKS) {
                        CrossDimSablePayloads.send(player, dim, ClientboundStopTrackingSubLevelPacket(s.plot))
                        it.remove()
                        continue
                    }
                    // briefly out of view: keep it moving on the client
                    entries += entry(sub, s.plot)
                }

                for ((id, sub) in visible) {
                    val plot = plotLong(sub, container)
                    val old = ships[id]
                    if (old == null || old.plot != plot) {
                        if (old != null) CrossDimSablePayloads.send(player, dim, ClientboundStopTrackingSubLevelPacket(old.plot))
                        fullSync(player, level, sub, plot, tick)
                        ships[id] = Sent(plot, BoundingBox3i(sub.plot.boundingBox))
                    } else {
                        old.unseen = 0
                        if (old.bounds != sub.plot.boundingBox) {
                            old.bounds.set(sub.plot.boundingBox)
                            CrossDimSablePayloads.send(player, dim, ClientboundChangeBoundsSubLevelPacket(plot, sub.plot.boundingBox))
                        }
                    }
                    entries += entry(sub, plot)
                }

                if (entries.isNotEmpty()) {
                    CrossDimSablePayloads.send(player, dim, ClientboundSableSnapshotInfoDualPacket(ms, tick, false))
                    CrossDimSablePayloads.send(player, dim, ClientboundSableSnapshotDualPacket(tick, entries))
                }
            }
        }

        private fun entry(sub: ServerSubLevel, plot: Long): ClientboundSableSnapshotDualPacket.Entry {
            val v = sub.latestLinearVelocity
            val w = sub.latestAngularVelocity
            return ClientboundSableSnapshotDualPacket.Entry(
                plot, Pose3d(sub.logicalPose()),
                Vector3f(v.x.toFloat(), v.y.toFloat(), v.z.toFloat()),
                Vector3f(w.x.toFloat(), w.y.toFloat(), w.z.toFloat()),
            )
        }

        private fun inView(sub: ServerSubLevel, chunks: LongSet): Boolean {
            val b = sub.boundingBox()
            val x0 = Mth.floor(b.minX()) shr 4
            val x1 = Mth.floor(b.maxX()) shr 4
            val z0 = Mth.floor(b.minZ()) shr 4
            val z1 = Mth.floor(b.maxZ()) shr 4
            if ((x1 - x0 + 1).toLong() * (z1 - z0 + 1) > 256) {
                val p = sub.logicalPose().position()
                return chunks.contains(ChunkPos.asLong(Mth.floor(p.x()) shr 4, Mth.floor(p.z()) shr 4))
            }
            for (x in x0..x1) for (z in z0..z1) if (chunks.contains(ChunkPos.asLong(x, z))) return true
            return false
        }

        private fun plotLong(sub: ServerSubLevel, container: SubLevelContainer): Long {
            val origin = container.origin
            val pos = sub.plot.plotPos
            return ChunkPos.asLong(pos.x - origin.x, pos.z - origin.y)
        }

        private fun fullSync(player: ServerPlayer, level: ServerLevel, sub: ServerSubLevel, plot: Long, tick: Int) {
            val dim = level.dimension()
            CrossDimSablePayloads.send(
                player, dim,
                ClientboundStartTrackingSubLevelPacket(
                    plot, sub.uniqueId, sub.lastPose(), Pose3d(sub.logicalPose()), sub.plot.boundingBox, sub.name ?: "", tick,
                )
            )
            val light = sub.plot.lightEngine
            for (holder in sub.plot.loadedChunks) {
                val chunk = holder.chunk ?: continue
                SubLevelPlayerChunkSender.sendChunk({ packet -> CrossDimPackets.sendWrapped(player, dim, packet) }, light, chunk)
            }
            CrossDimSablePayloads.send(player, dim, ClientboundFinalizeSubLevelPacket(plot))
        }
    }
}
