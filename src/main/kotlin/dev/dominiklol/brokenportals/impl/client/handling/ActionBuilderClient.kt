package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.blaze3d.vertex.PoseStack
import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderMode
import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderState
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.client.gui.ActionBuilderScreen
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.registry.BPItems
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.BlockPos
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.thebrokenscript.brokencore.api.client.event.RenderEvents
import net.thebrokenscript.brokencore.api.client.event.RenderStage
import net.thebrokenscript.brokencore.api.dsl.MC
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit

@ForceRuntimeInit
@SideOnly(Side.CLIENT)
object ActionBuilderClient {
    init {
        RenderEvents.LEVEL_STAGE.on {
            if (stage == RenderStage.AFTER_TRANSLUCENT_BLOCKS) renderPreview(poseStack, bufs.bufferSource())
        }
    }

    private fun heldWand(): ItemStack? {
        val player = MC.player ?: return null
        if (!player.isCreative || MC.options.hideGui || MC.screen != null) return null
        return player.mainHandItem.takeIf { it.`is`(BPItems.ACTION_BUILDER) }
    }

    fun openModeMenu(stack: ItemStack) {
        if (MC.screen == null) MC.setScreen(ActionBuilderScreen(ActionBuilderState.mode(stack)))
    }

    @JvmStatic
    fun clearSelection() {
        PacketSender.sendToServer(BPPackets.ACTION_BUILDER_MODE_PACKET.of(ActionBuilderState.CLEAR_SELECTION))
    }

    @JvmStatic
    fun renderGuide(graphics: GuiGraphics) {
        val stack = heldWand() ?: return
        val level = MC.level ?: return
        val mode = ActionBuilderState.mode(stack)
        val selected = ActionBuilderState.selection(stack)
        val here = selected?.takeIf { it.dimension == level.dimension().location().toString() }
        val step = when (mode) {
            ActionBuilderMode.PLACE -> "Choose where to place an action"

            ActionBuilderMode.TARGET -> if (selected == null) "Choose an action block" else "Choose the portal to animate"

            ActionBuilderMode.ADD_AREA -> when {
                here == null -> "Choose an action block in this dimension"
                here.corner == null -> "Choose the first corner"
                else -> "Choose the opposite corner"
            }

            ActionBuilderMode.REMOVE_AREA -> if (here == null) "Choose an action block in this dimension"
                else "Aim at a trigger area and right-click to remove it"

            ActionBuilderMode.TEST, ActionBuilderMode.RESET -> "Choose an action block"
        }
        val font = MC.font
        val width = (graphics.guiWidth() - 12).coerceAtLeast(0)
        val x = graphics.guiWidth() / 2
        val y = (graphics.guiHeight() - 106).coerceAtLeast(4)
        graphics.drawCenteredString(font, font.plainSubstrByWidth("${mode.label} · $step", width), x, y, 0xFFFFFF)
        graphics.drawCenteredString(font, font.plainSubstrByWidth(
            "Sneak + right-click for modes · Left-click to clear selection", width
        ), x, y + 11, 0xBBBBBB)
    }

    private fun renderPreview(pose: PoseStack, buffers: MultiBufferSource.BufferSource) {
        if (PortalRenderer.isRenderingPortal()) return
        val stack = heldWand() ?: return
        val player = MC.player ?: return
        val level = MC.level ?: return
        val selection = ActionBuilderState.selection(stack)
            ?.takeIf { it.dimension == level.dimension().location().toString() } ?: return
        val cam = MC.gameRenderer.mainCamera.position
        val lines = buffers.getBuffer(RenderType.lines())
        pose.pushPose()
        try {
            pose.translate(-cam.x, -cam.y, -cam.z)
            LevelRenderer.renderLineBox(pose, lines, AABB(selection.action).inflate(0.02), 0.3f, 0.85f, 1f, 1f)
            val mode = ActionBuilderState.mode(stack)

            if (mode == ActionBuilderMode.REMOVE_AREA) {
                val action = level.getBlockEntity(selection.action) as? PortalActionBlockEntity ?: return
                val aimed = ActionBuilderState.aimedArea(player, action)
                for ((i, area) in action.triggerAreas.withIndex()) {
                    val removing = i == aimed
                    LevelRenderer.renderLineBox(pose, lines, action.triggerBounds(area),
                        if (removing) 1f else 0.3f, if (removing) 0.25f else 0.85f, if (removing) 0.25f else 1f, 1f)
                }
                return
            }

            if (mode != ActionBuilderMode.ADD_AREA) return

            val hit = MC.hitResult as? BlockHitResult

            val target = if (hit != null && hit.type == HitResult.Type.BLOCK) hit.blockPos
                else BlockPos.containing(player.eyePosition.add(player.lookAngle.scale(4.0)))

            val corner = selection.corner
            val box = if (corner != null) ActionBuilderState.box(corner, target) else AABB(target)
            val valid = level.isLoaded(target) && ActionBuilderState.boxProblem(selection.action, box) == null
            LevelRenderer.renderLineBox(pose, lines, box, if (valid) 0.25f else 1f, if (valid) 1f else 0.35f, 0.5f, 1f)
        } finally {
            pose.popPose()
            buffers.endBatch(RenderType.lines())
        }
    }
}
