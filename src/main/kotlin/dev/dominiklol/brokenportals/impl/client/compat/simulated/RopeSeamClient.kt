package dev.dominiklol.brokenportals.impl.client.compat.simulated

import dev.simulated_team.simulated.content.blocks.rope.strand.client.ClientLevelRopeManager
import net.minecraft.client.Minecraft
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.compat.simulated.network.RopeRemapSync
import org.joml.Quaterniond
import org.joml.Vector3d
import java.util.*

object RopeSeamClient {
    private val present: Boolean by lazy { PlatformUtil.isModLoaded("simulated") }

    @JvmStatic
    fun onRemap(m: RopeRemapSync) {
        if (!present || m.data.size < 7) return
        Impl.remap(m)
    }

    private object Impl {
        fun remap(m: RopeRemapSync) {
            val level = Minecraft.getInstance().level ?: return
            val strand = ClientLevelRopeManager.getOrCreate(level).getStrand(UUID(m.idMost, m.idLeast)) ?: return
            val q = Quaterniond(m.data[0], m.data[1], m.data[2], m.data[3])
            val t = Vector3d(m.data[4], m.data[5], m.data[6])
            fun map(v: Vector3d) {
                q.transform(v).add(t)
            }
            for (p in strand.points) {
                map(p.position())
                map(p.previousPosition())
                for (s in p.snapshots()) map(s.position())
            }
        }
    }
}
