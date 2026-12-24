package dev.dominiklol.brokenportals.impl.action.builder

import dev.dominiklol.brokenportals.impl.action.PortalActionServer
import dev.dominiklol.brokenportals.impl.block.PortalActionBlock
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.registry.BPBlocks
import dev.dominiklol.brokenportals.impl.registry.BPItems
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.HitResult

internal object ActionBuilderServer {
    fun chooseMode(player: ServerPlayer, name: String) {
        val stack = player.mainHandItem
        if (!player.isCreative || !stack.`is`(BPItems.ACTION_BUILDER)) return

        if (name == ActionBuilderState.CLEAR_SELECTION) {
            if (ActionBuilderState.selection(stack) != null) {
                ActionBuilderState.clearSelection(stack)
                message(player, "Selection cleared")
            }
            return
        }

        val mode = ActionBuilderMode.entries.firstOrNull { it.name == name } ?: return
        ActionBuilderState.setMode(stack, mode)
        message(player, mode.label)
    }

    fun use(player: ServerPlayer, stack: ItemStack, pos: BlockPos?, face: Direction?) {
        val level = player.serverLevel()
        if (player.isShiftKeyDown) {
            if (pos != null && level.isLoaded(pos) && level.getBlockEntity(pos) is PortalActionBlockEntity) {
                if (!player.mayInteract(level, pos)) return message(player, "You cannot edit this action")
                PortalActionServer.handleRequest(player, pos)
            }
            return
        }

        val mode = ActionBuilderState.mode(stack)

        if (pos == null && mode == ActionBuilderMode.REMOVE_AREA) {
            removeArea(player, stack, level, null)
            return
        }

        val clicked = pos ?: run {
            if (mode != ActionBuilderMode.ADD_AREA) {
                return message(player, "Aim at a block. Sneak-right-click to open the mode menu")
            }
            val eye = player.eyePosition
            val end = eye.add(player.lookAngle.scale(4.0))
            if (level.clip(ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                    .type != HitResult.Type.MISS) return
            BlockPos.containing(end)
        }
        if (!level.isInWorldBounds(clicked) || !level.isLoaded(clicked) || !player.mayInteract(level, clicked)) {
            return message(player, "Choose a loaded block you can edit")
        }
        val action = level.getBlockEntity(clicked) as? PortalActionBlockEntity
        when (mode) {
            ActionBuilderMode.PLACE -> {
                if (action != null) {
                    ActionBuilderState.select(stack, clicked, level)
                    message(player, "Action selected. Choose Set target in the mode menu")
                    return
                }
                val at = if (level.getBlockState(clicked).isAir) clicked else clicked.relative(face ?: return)
                if (!level.isInWorldBounds(at) || !level.isLoaded(at) ||
                    !player.mayInteract(level, at) || !level.getBlockState(at).isAir) {
                    return message(player, "Choose an empty block for the action")
                }
                val state = BPBlocks.PORTAL_ACTION.get().defaultBlockState().setValue(PortalActionBlock.FACING, player.direction.opposite)
                if (!level.setBlock(at, state, Block.UPDATE_ALL)) return message(player, "Could not place the action")
                ActionBuilderState.select(stack, at, level)
                message(player, "Action placed. Switch to Set target and click a portal controller")
            }

            ActionBuilderMode.TARGET -> {
                if (action != null) {
                    ActionBuilderState.select(stack, clicked, level)
                    return message(player, "Action selected. Click the portal controller to animate")
                }
                if (level.getBlockEntity(clicked) !is PortalControllerBlockEntity) return message(player, "Choose a portal controller")
                val selected = resolve(player, stack) ?: return message(player, "Select an action block first")
                val owner = selected.level as? ServerLevel ?: return
                val problem = selected.retarget(owner, clicked, level.dimension())
                message(player, problem ?: "Linked action to ${clicked.toShortString()}")
            }

            ActionBuilderMode.ADD_AREA -> {
                val selection = ActionBuilderState.selection(stack)

                if (action != null && (selection == null || selection.action != clicked ||
                        selection.dimension != level.dimension().location().toString())) {
                    ActionBuilderState.select(stack, clicked, level)
                    return message(player, "Action selected. Choose the first corner")
                }

                if (selection == null || selection.dimension != level.dimension().location().toString()) {
                    return message(player, "Select an action block in this dimension first")
                }

                val selected = resolve(player, stack) ?: return message(player, "The selected action is unavailable")
                val corner = selection.corner
                if (corner == null) {
                    ActionBuilderState.corner(stack, clicked)
                    return message(player, "First corner set. Choose the opposite corner")
                }

                val box = ActionBuilderState.box(corner, clicked)
                ActionBuilderState.boxProblem(selected.blockPos, box)?.let { return message(player, it) }

                if (selected.triggerAreas.size >= PortalActionBlockEntity.MAX_TRIGGER_AREAS) {
                    return message(player, "This action has the maximum number of trigger areas")
                }

                selected.triggerAreas += selected.localTriggerArea(box)
                selected.markChanged()
                ActionBuilderState.corner(stack, null)
                message(player, "Trigger area added (${selected.triggerAreas.size} total)")
            }

            ActionBuilderMode.REMOVE_AREA -> removeArea(player, stack, level, clicked)

            ActionBuilderMode.TEST, ActionBuilderMode.RESET -> {
                if (action == null) return message(player, "Choose an action block")
                val target = action.targetController(level)
                if (target != null) {
                    val destination = target.level as? ServerLevel ?: return
                    if (!player.mayInteract(destination, target.blockPos)) return message(player, "You cannot edit the target")

                    val partner = target.partner().takeIf {
                        mode == ActionBuilderMode.RESET || action.partnerToo
                    }

                    val partnerLevel = partner?.level as? ServerLevel
                    if (partner != null && partnerLevel != null && !player.mayInteract(partnerLevel, partner.blockPos)) {
                        return message(player, "You cannot edit the target's partner")
                    }
                }
                val test = mode == ActionBuilderMode.TEST

                if (test) action.completionAccessProblem(player, level)?.let { return message(player, it) }

                val problem = if (test) action.activateFor(level, player, playSounds = false) else action.reset(level, player)
                message(player, problem ?: if (test) "Test started" else "Action reset")
            }
        }
    }

    private fun removeArea(player: ServerPlayer, stack: ItemStack, level: ServerLevel, pos: BlockPos?) {
        val selection = ActionBuilderState.selection(stack)
            ?.takeIf { it.dimension == level.dimension().location().toString() }

        if (pos != null && pos != selection?.action && level.getBlockEntity(pos) is PortalActionBlockEntity) {
            ActionBuilderState.select(stack, pos, level)
            message(player, "Action selected. Aim at a trigger area and right-click to remove it")
            return
        }

        if (selection == null) return message(player, "Select an action block in this dimension first")

        val action = resolve(player, stack) ?: return message(player, "The selected action is unavailable")

        val index = ActionBuilderState.aimedArea(player, action)
            ?: return message(player, "Aim at a trigger area for this action")

        action.triggerAreas = action.triggerAreas.toMutableList().apply { removeAt(index) }
        action.markChanged()
        message(player, "Trigger area removed (${action.triggerAreas.size} left)")
    }

    private fun resolve(player: ServerPlayer, stack: ItemStack): PortalActionBlockEntity? {
        val selected = ActionBuilderState.selection(stack) ?: return null
        val dim = ResourceLocation.tryParse(selected.dimension) ?: return null
        val level = player.serverLevel().server.getLevel(ResourceKey.create(Registries.DIMENSION, dim)) ?: return null
        if (!level.isInWorldBounds(selected.action) || !player.mayInteract(level, selected.action)) return null
        level.getChunkAt(selected.action)
        return level.getBlockEntity(selected.action) as? PortalActionBlockEntity
    }

    private fun message(player: ServerPlayer, text: String) = player.displayClientMessage(Component.literal(text), true)
}
