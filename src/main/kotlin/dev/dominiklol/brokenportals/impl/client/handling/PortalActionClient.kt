package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.blaze3d.vertex.PoseStack
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.action.ActionRequest
import dev.dominiklol.brokenportals.impl.action.ActionState
import dev.dominiklol.brokenportals.impl.client.gui.PortalActionScreen
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.thebrokenscript.brokencore.api.client.event.RenderEvents
import net.thebrokenscript.brokencore.api.client.event.RenderStage
import net.thebrokenscript.brokencore.api.dsl.MC
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly

@ForceRuntimeInit
@SideOnly(Side.CLIENT)
object PortalActionClient {
    private var picking: PortalActionScreen? = null
    private var parked: PortalActionScreen? = null
    private enum class Pick { MOTION_TARGET, POST_TARGET, POST_ACTION, COPY_BOX }
    private var pickMode = Pick.MOTION_TARGET

    init {
        RenderEvents.LEVEL_STAGE.on {
            if (stage == RenderStage.AFTER_TRANSLUCENT_BLOCKS) renderPreview(poseStack, bufs.bufferSource())
        }
    }

    fun onActionUsed(pos: BlockPos) {
        val dim = MC.level?.dimension()?.location()?.toString() ?: return

        picking?.let { screen ->
            if (pos == screen.pos && dim == screen.dimension) {
                picking = null
                MC.setScreen(screen)
                return
            }
            if (pickMode == Pick.POST_ACTION) {
                screen.setPostTarget(pos, dim)
                finishPick(screen, pos, dim)
                return
            }
            if (pickMode == Pick.COPY_BOX) {
                picking = null
                if (dim == screen.dimension) {
                    screen.copyBoxFrom(pos)
                } else {
                    message("That action block is in another dimension; the boxes can't share an area")
                }
                MC.setScreen(screen)
                return
            }
        }
        parked?.let { screen ->
            if (pos == screen.pos && dim == screen.dimension) {
                parked = null
                MC.setScreen(screen)
                return
            }
        }
        PacketSender.sendToServer(BPPackets.ACTION_REQUEST_PACKET.of(ActionRequest(pos.asLong())))
    }

    fun startBoxPick(screen: PortalActionScreen) {
        picking = screen
        pickMode = Pick.COPY_BOX
        MC.setScreen(null)
        message("Right-click the action block to copy its box from. Right-click this action block to cancel")
    }

    fun onControllerUsed(pos: BlockPos): Boolean {
        val screen = picking ?: return false
        if (pickMode == Pick.COPY_BOX) {
            message("That's a portal controller. Right-click an action block to copy its box, or this action block to cancel")
            return true
        }
        if (pickMode == Pick.POST_ACTION) {
            message("Right-click the Action Block, or this action block to cancel")
            return true
        }
        val dim = MC.level?.dimension()?.location()?.toString() ?: return false
        if (pickMode == Pick.POST_TARGET) screen.setPostTarget(pos, dim) else screen.setTarget(pos, dim)
        finishPick(screen, pos, dim)
        return true
    }

    private fun finishPick(screen: PortalActionScreen, pos: BlockPos, dim: String) {
        picking = null
        if (dim == screen.dimension) {
            MC.setScreen(screen)
        } else {
            parked = screen
            message("Picked ${pos.toShortString()} in $dim. Go back to the action block at ${screen.pos.toShortString()} and right-click it to finish")
        }
    }

    fun startPick(screen: PortalActionScreen) {
        picking = screen
        pickMode = Pick.MOTION_TARGET
        MC.setScreen(null)
        message("Right-click the portal controller to animate (empty hand). Right-click the action block to cancel")
    }

    fun startPostPick(screen: PortalActionScreen, activatesAction: Boolean) {
        picking = screen
        pickMode = if (activatesAction) Pick.POST_ACTION else Pick.POST_TARGET
        MC.setScreen(null)
        val item = if (activatesAction) "Action Block" else "controller for the completion effect"
        message("Right-click the $item (empty hand). Right-click this action block to cancel")
    }

    fun receive(state: ActionState) {
        val open = MC.screen as? PortalActionScreen
        if (open != null && open.pos.asLong() == state.pos && open.dimension == state.dim) {
            open.receive(state)
            return
        }
        if (state.open && picking == null) MC.setScreen(PortalActionScreen(state))
    }

    private fun message(text: String) {
        MC.player?.displayClientMessage(Component.literal(text), true)
    }

    private fun renderPreview(poseStack: PoseStack, buffers: MultiBufferSource.BufferSource) {
        val screen = MC.screen as? PortalActionScreen ?: return
        val boxes = screen.previewAreas()
        val target = screen.targetBox()
        if (boxes.isEmpty() && target == null) return

        val cam = MC.gameRenderer.mainCamera.position
        val lines = buffers.getBuffer(RenderType.lines())
        poseStack.pushPose()
        poseStack.translate(-cam.x, -cam.y, -cam.z)
        for ((box, active) in boxes) {
            LevelRenderer.renderLineBox(poseStack, lines, box, 0.2f, 1f, 0.5f, if (active) 1f else 0.4f)
        }
        target?.let { LevelRenderer.renderLineBox(poseStack, lines, it, 0.25f, 0.9f, 1f, 1f) }
        poseStack.popPose()
        buffers.endBatch(RenderType.lines())
    }
}
