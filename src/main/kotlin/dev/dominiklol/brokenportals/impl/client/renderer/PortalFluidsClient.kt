package dev.dominiklol.brokenportals.impl.client.renderer

import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.server.PortalFluids
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.Mth
import net.minecraft.world.level.Level
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*

object PortalFluidsClient {
    @Volatile
    private var openings: Map<Level, List<PortalFluids.Opening>> = emptyMap()

    private var ticks = 0

    fun init() {
        PlatformUtil.onClientTickEnd {
            if (++ticks >= 10) {
                ticks = 0
                refresh()
            }
        }
    }

    @JvmStatic
    fun hidesFace(level: Level?, pos: BlockPos, dir: Direction): Boolean {
        if (level == null || !PortalFluids.enabled) return false
        val list = openings[level] ?: return false
        return PortalFluids.leadsIn(list, pos, dir)
    }

    private fun refresh() {
        val mc = Minecraft.getInstance()
        val levels = LinkedHashSet<ClientLevel>()
        mc.level?.let { levels += it }
        levels += ClientDimensions.allLevels()

        val next = IdentityHashMap<Level, List<PortalFluids.Opening>>()
        for (level in levels) {
            val list = ClientPortalRegistry.snapshot(level)
                .filter { !it.isRemoved && it.linkedPos != null }
                .map { PortalFluids.Opening.of(it) }
            if (list.isNotEmpty()) next[level] = list
        }

        val previous = openings
        openings = next

        for (level in levels) {
            val before = previous[level].orEmpty()
            val after = next[level].orEmpty()
            if (before == after) continue
            val renderer = rendererFor(mc, level) ?: continue
            for (o in (before - after.toSet()) + (after - before.toSet())) markDirty(renderer, o)
        }
    }

    private fun rendererFor(mc: Minecraft, level: ClientLevel): LevelRenderer? {
        if (level === mc.level) return mc.levelRenderer
        return ClientDimensions.all.firstOrNull { it.level === level }?.renderer
    }

    private fun markDirty(renderer: LevelRenderer, o: PortalFluids.Opening) {
        val b = o.box
        renderer.setBlocksDirty(
            Mth.floor(b.minX) - 1, Mth.floor(b.minY) - 1, Mth.floor(b.minZ) - 1,
            Mth.floor(b.maxX) + 1, Mth.floor(b.maxY) + 1, Mth.floor(b.maxZ) + 1,
        )
    }
}
