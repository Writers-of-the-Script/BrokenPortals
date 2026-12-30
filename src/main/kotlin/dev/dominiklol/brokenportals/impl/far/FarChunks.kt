package dev.dominiklol.brokenportals.impl.far

import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.platform.PlatformUtil


object FarChunks {
    @JvmField var enabled = true

    @JvmField var nearRadius = 4

    @JvmField var maxRadius = 12
    @JvmField var fullPortals = 4

    @JvmField var chunksPerTick = 4

    @JvmField var sendMillisPerTick = 3.0

    @JvmField var maxLoading = 32

    @JvmField var chunksPerPass = 24

    @JvmField var simulationRadius = 2

    private const val BUSY_TICK_NANOS = 45_000_000L

    private val immersivePortals: Boolean by lazy { PlatformUtil.isModLoadedEarly("immersive_portals_core") }

    @JvmStatic
    val active: Boolean get() = enabled && !immersivePortals

    fun fullRadius(player: ServerPlayer): Int =
        minOf(maxRadius, player.server.playerList.viewDistance, player.requestedViewDistance()).coerceAtLeast(nearRadius)

    fun busy(player: ServerPlayer): Boolean = player.server.averageTickTimeNanos > BUSY_TICK_NANOS
}

class ChunkBudget(private var left: Int, private val deadline: Long = Long.MAX_VALUE) {
    val spent: Boolean get() = left <= 0 || System.nanoTime() >= deadline

    fun use() {
        left--
    }
}
