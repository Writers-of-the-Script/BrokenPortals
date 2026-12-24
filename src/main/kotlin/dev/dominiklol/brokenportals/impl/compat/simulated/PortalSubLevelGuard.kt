package dev.dominiklol.brokenportals.impl.compat.simulated

import dev.ryanhcode.sable.Sable
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.thebrokenscript.brokencore.api.platform.PlatformUtil

object PortalSubLevelGuard {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmStatic
    fun inSubLevel(level: Level, pos: BlockPos): Boolean = loaded && SableAccess.inSubLevel(level, pos)

    @JvmStatic
    fun placementState(ctx: BlockPlaceContext, state: BlockState?): BlockState? =
        if (state != null && inSubLevel(ctx.level, ctx.clickedPos)) null else state

    @JvmStatic
    fun onPlaced(block: Block, level: Level, pos: BlockPos) {
        if (level.isClientSide || !inSubLevel(level, pos)) return
        level.scheduleTick(pos, block, 1)
    }

    @JvmStatic
    fun checkPlaced(level: ServerLevel, pos: BlockPos) {
        if (inSubLevel(level, pos)) level.destroyBlock(pos, true)
    }

    private object SableAccess {
        fun inSubLevel(level: Level, pos: BlockPos): Boolean = Sable.HELPER.getContaining(level, pos) != null
    }
}
