package dev.dominiklol.brokenportals.impl.compat.simulated

import com.mojang.serialization.Codec
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import dev.simulated_team.simulated.content.blocks.rope.RopeStrandHolderBehavior
import dev.simulated_team.simulated.content.blocks.rope.strand.server.RopeAttachment
import dev.simulated_team.simulated.content.blocks.rope.strand.server.RopeAttachmentPoint
import dev.simulated_team.simulated.content.blocks.rope.strand.server.ServerRopeStrand
import foundry.veil.api.util.CodecUtil
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.Tag
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.GameRules
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle
import org.joml.Vector3d
import org.slf4j.LoggerFactory
import java.util.*

object SimulatedRopeTransit {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("simulated") }

    class Plan internal constructor(internal val travelling: Set<UUID>, val broken: Int)

    @JvmStatic
    fun beforeCopy(level: ServerLevel, ships: List<ServerSubLevel>, moving: Set<UUID>): Plan? =
        if (loaded) Impl.beforeCopy(level, ships, moving) else null

    @JvmStatic
    fun rewrite(plan: Plan?, tag: CompoundTag, shifts: Map<UUID, BlockPos>, map: SubLevelStraddle.Mapping) {
        if (plan == null || plan.travelling.isEmpty()) return
        Impl.rewrite(tag, shifts, map)
    }

    @Suppress("UnstableApiUsage")
    private object Impl {
        private val LOG = LoggerFactory.getLogger("Portal/SableDimTransit")

        private val POINTS: Codec<List<Vector3d>> by lazy { CodecUtil.VECTOR3D_CODEC.listOf() }
        private val ATTACHMENTS: Codec<List<RopeAttachment>> by lazy { RopeAttachment.CODEC.listOf() }

        fun beforeCopy(level: ServerLevel, ships: List<ServerSubLevel>, moving: Set<UUID>): Plan {
            val travelling = HashSet<UUID>()
            var broken = 0
            for (ship in ships) broken += sort(level, ship, moving, travelling)
            return Plan(travelling, broken)
        }

        private fun sort(level: ServerLevel, ship: ServerSubLevel, moving: Set<UUID>, travelling: HashSet<UUID>): Int {
            var broken = 0
            val drops = level.gameRules.getBoolean(GameRules.RULE_DOBLOCKDROPS)
            for (holder in ship.plot.loadedChunks) {
                val chunk = holder.chunk ?: continue
                for (be in chunk.blockEntities.values.toList()) {
                    val sbe = be as? SmartBlockEntity ?: continue
                    val rope = sbe.getBehaviour(RopeStrandHolderBehavior.TYPE) ?: continue
                    if (!rope.isAttached) continue
                    val strand = rope.attachedStrand ?: continue
                    val id = strand.uuid
                    if (id in travelling) continue
                    if (strand.attachments.all { it.subLevelID() != null && it.subLevelID() in moving }) {
                        travelling += id
                        continue
                    }
                    try {
                        if (breakRope(level, sbe, rope, strand, drops)) broken++
                        else LOG.warn("Couldn't break rope {} on ship {}: its owning holder wasn't found", id, ship.uniqueId)
                    } catch (t: Throwable) {
                        LOG.warn("Breaking rope {} on ship {} failed", id, ship.uniqueId, t)
                    }
                }
            }
            return broken
        }

        private fun breakRope(
            level: ServerLevel, holder: SmartBlockEntity, here: RopeStrandHolderBehavior, strand: ServerRopeStrand, drops: Boolean,
        ): Boolean {
            val owner = if (here.ownsRope()) here else {
                strand.getAttachment(RopeAttachmentPoint.START)?.let { start ->
                    (level.getBlockEntity(start.blockAttachment()) as? SmartBlockEntity)
                        ?.getBehaviour(RopeStrandHolderBehavior.TYPE)
                        ?.takeIf { it.ownsRope() }
                }
            }

            if (owner != null) {
                owner.destroyRope(null, owner.attachmentPoint, drops)
                if (!here.isAttached) return true
            }

            if (here.isAttached) {
                here.detachRope()
                holder.notifyUpdate()
            }
            return owner != null
        }

        fun rewrite(tag: CompoundTag, shifts: Map<UUID, BlockPos>, map: SubLevelStraddle.Mapping) {
            val strand = tag.get("Strand") as? CompoundTag ?: return
            if (!strand.contains("points") || !strand.contains("attachments")) return
            try {
                val points = POINTS.parse(NbtOps.INSTANCE, strand.get("points")).getOrThrow()
                val mapped = points.map { p ->
                    val q = map.point(Vec3(p.x, p.y, p.z))
                    Vector3d(q.x, q.y, q.z)
                }
                val attachments = ATTACHMENTS.parse(NbtOps.INSTANCE, strand.get("attachments")).getOrThrow()
                val moved = attachments.map { a ->
                    val shift = a.subLevelID()?.let { shifts[it] }
                    if (shift != null) RopeAttachment(a.point(), a.subLevelID(), a.blockAttachment().offset(shift)) else a
                }
                strand.put("points", POINTS.encodeStart(NbtOps.INSTANCE, mapped).getOrThrow() as Tag)
                strand.put("attachments", ATTACHMENTS.encodeStart(NbtOps.INSTANCE, moved).getOrThrow() as Tag)
            } catch (t: Throwable) {
                LOG.warn("Moving a saved rope failed; it may not come along", t)
            }
        }
    }
}
