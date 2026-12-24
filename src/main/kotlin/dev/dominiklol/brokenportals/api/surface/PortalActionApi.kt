package dev.dominiklol.brokenportals.api.surface

import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderState
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.AABB

/**
 * Server-thread access to action blocks. Commands return null on success or
 * the action's diagnostic on failure. Lookups leave unloaded chunks alone.
 */
@Suppress("unused")
object PortalActionApi {
    @JvmStatic
    fun find(level: ServerLevel, pos: BlockPos): PortalActionBlockEntity? {
        check(level.server.isSameThread) { "PortalActionApi requires the server thread" }
        if (!level.isLoaded(pos)) return null
        return (level.getBlockEntity(pos) as? PortalActionBlockEntity)?.takeUnless { it.isRemoved }
    }

    private fun levelOf(action: PortalActionBlockEntity): ServerLevel? {
        val level = action.level as? ServerLevel ?: return null
        return level.takeIf { find(it, action.blockPos) === action }
    }

    @JvmStatic
    fun name(action: PortalActionBlockEntity): String = action.actionName

    @JvmStatic
    fun setName(action: PortalActionBlockEntity, name: String): String? {
        if (levelOf(action) == null) return UNAVAILABLE
        val before = action.actionName
        action.actionName = name
        if (before != action.actionName) action.markChanged()
        return null
    }

    @JvmStatic
    fun target(action: PortalActionBlockEntity): PortalControllerBlockEntity? =
        levelOf(action)?.let { action.targetController(it) }

    @JvmStatic
    fun setTarget(action: PortalActionBlockEntity, target: PortalControllerBlockEntity): String? {
        val level = levelOf(action) ?: return UNAVAILABLE
        val other = target.level as? ServerLevel ?: return "Target is unavailable"
        if (other.server !== level.server || target.isRemoved ||
            PortalApi.find(level.server, other.dimension(), target.blockPos) !== target) {
            return "Target is unavailable"
        }
        return action.retarget(level, target.blockPos, other.dimension())
    }

    /** Returns a snapshot of the trigger boxes in world coordinates. */
    @JvmStatic
    fun triggerAreas(action: PortalActionBlockEntity): List<AABB> =
        action.triggerAreas.map { action.triggerBounds(it) }

    /** Replaces all boxes together, converting world coordinates to the action's local frame. */
    @JvmStatic
    fun setTriggerAreas(action: PortalActionBlockEntity, areas: List<AABB>): String? {
        val level = levelOf(action) ?: return UNAVAILABLE
        if (areas.size > PortalActionBlockEntity.MAX_TRIGGER_AREAS) return "Too many trigger areas"
        val local = areas.map { box ->
            if (!box.xsize.isFinite() || !box.ysize.isFinite() || !box.zsize.isFinite() ||
                minOf(box.xsize, box.ysize, box.zsize) < 0.1 - 1e-8) {
                return "Trigger areas require finite dimensions of at least 0.1 blocks"
            }
            ActionBuilderState.boxProblem(action.blockPos, box)?.let { return it }
            action.localTriggerArea(box)
        }
        action.triggerAreas = local
        action.syncTriggerOccupancy(level)
        action.markChanged()
        return null
    }

    /** Manual activation follows the action block's test path and bypasses the Single trigger latch. */
    @JvmStatic
    @JvmOverloads
    fun activate(action: PortalActionBlockEntity, playSounds: Boolean = true): String? {
        val level = levelOf(action) ?: return UNAVAILABLE
        return action.fire(level, playSounds)
    }

    /** Supplies a triggering player for personal routes, crossing waits and named events. */
    @JvmStatic
    @JvmOverloads
    fun activate(action: PortalActionBlockEntity, player: ServerPlayer, playSounds: Boolean = true): String? {
        val level = levelOf(action) ?: return UNAVAILABLE
        if (player.serverLevel().server !== level.server) return "Player belongs to a different server"
        return action.activateFor(level, player, playSounds)
    }

    @JvmStatic
    fun reset(action: PortalActionBlockEntity): String? {
        val level = levelOf(action) ?: return UNAVAILABLE
        return action.reset(level)
    }

    private const val UNAVAILABLE = "Action block is unavailable"
}
