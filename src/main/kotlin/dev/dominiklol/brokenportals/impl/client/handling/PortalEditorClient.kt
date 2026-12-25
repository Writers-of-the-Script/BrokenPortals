package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.client.event.RenderEvents
import net.thebrokenscript.brokencore.api.client.event.RenderStage
import net.thebrokenscript.brokencore.api.dsl.MC
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.client.gui.PortalEditorScreen
import dev.dominiklol.brokenportals.impl.editor.PortalEditorRequest
import dev.dominiklol.brokenportals.impl.editor.PortalEditorState
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import org.joml.Vector3f
import kotlin.math.min

@ForceRuntimeInit
@SideOnly(Side.CLIENT)
object PortalEditorClient {
    private var picking: PortalEditorScreen? = null

    private var parked: PortalEditorScreen? = null

    init {
        RenderEvents.LEVEL_STAGE.on {
            if (stage == RenderStage.AFTER_TRANSLUCENT_BLOCKS) renderPreview(poseStack, bufs.bufferSource())
        }
    }

    fun onControllerUsed(pos: BlockPos) {
        if (PortalActionClient.onControllerUsed(pos)) return
        val dim = MC.level?.dimension()?.location()?.toString() ?: return

        picking?.let { screen ->
            picking = null
            val cancelled = pos == screen.pos && dim == screen.dimension
            if (!cancelled) screen.setLinkTarget(pos, dim)

            if (dim == screen.dimension) {
                MC.setScreen(screen)
            } else {
                parked = screen
                message("Picked ${pos.toShortString()} in $dim. Go back to ${screen.pos.toShortString()} and right-click it to finish")
            }
            return
        }

        parked?.let { screen ->
            if (pos == screen.pos && dim == screen.dimension) {
                parked = null
                MC.setScreen(screen)
                return
            }
        }

        PacketSender.sendToServer(BPPackets.PORTAL_EDITOR_REQUEST_PACKET.of(PortalEditorRequest(pos.asLong())))
    }

    fun startPick(screen: PortalEditorScreen) {
        picking = screen
        MC.setScreen(null)
        message("Right-click the other portal controller (empty hand). Right-click this one again to cancel")
    }

    fun receive(state: PortalEditorState) {
        val open = MC.screen as? PortalEditorScreen
        if (open != null && open.pos.asLong() == state.pos && open.dimension == state.dim) {
            open.receive(state)
            return
        }
        if (state.open && picking == null) MC.setScreen(PortalEditorScreen(state))
    }

    private fun message(text: String) {
        MC.player?.displayClientMessage(Component.literal(text), true)
    }

    private fun renderPreview(poseStack: PoseStack, buffers: MultiBufferSource.BufferSource) {
        val screen = MC.screen as? PortalEditorScreen ?: return
        val box = screen.previewBox()
        val partner = screen.partnerBox()
        if (box == null && partner == null) return

        val cam = MC.gameRenderer.mainCamera.position
        val lines = buffers.getBuffer(RenderType.lines())

        poseStack.pushPose()
        poseStack.translate(-cam.x, -cam.y, -cam.z)
        box?.let { LevelRenderer.renderLineBox(poseStack, lines, it, 1f, 0.85f, 0.2f, 1f) }
        screen.previewThicknessBox()?.let { LevelRenderer.renderLineBox(poseStack, lines, it, 0.25f, 1f, 0.35f, 1f) }
        partner?.let { LevelRenderer.renderLineBox(poseStack, lines, it, 0.25f, 0.9f, 1f, 1f) }
        if (box != null) screen.previewOrientation()?.let { renderRoll(poseStack, lines, box, it.front, it.top, screen.previewRoll()) }
        poseStack.popPose()

        buffers.endBatch(RenderType.lines())
    }

    private fun renderRoll(poseStack: PoseStack, lines: VertexConsumer, box: AABB, front: Direction, top: Direction, roll: Float) {
        val c = box.center
        val half = min(sizeAlong(box, top), sizeAlong(box, rightOf(front, top))) / 2.0
        val len = (half * 0.9).coerceIn(0.25, 4.0).toFloat()

        val f = Vector3f(front.stepX.toFloat(), front.stepY.toFloat(), front.stepZ.toFloat())
        val up0 = Vector3f(top.stepX.toFloat(), top.stepY.toFloat(), top.stepZ.toFloat())
        val up = Vector3f(up0).rotateAxis(Math.toRadians(roll.toDouble()).toFloat(), f.x, f.y, f.z)

        if (roll != 0f) line(poseStack, lines, c, Vector3f(up0).mul(len * 0.6f), 0.6f, 0.6f, 0.6f)
        line(poseStack, lines, c, Vector3f(up).mul(len), 1f, 0.3f, 1f)

        val tip = Vec3(c.x + up.x * len, c.y + up.y * len, c.z + up.z * len)
        val side = Vector3f(up).cross(f).normalize()
        val head = len * 0.2f
        for (s in floatArrayOf(1f, -1f)) {
            val back = Vector3f(up).mul(-head).add(Vector3f(side).mul(s * head * 0.6f))
            line(poseStack, lines, tip, back, 1f, 0.3f, 1f)
        }
    }

    private fun line(poseStack: PoseStack, lines: VertexConsumer, from: Vec3, d: Vector3f, r: Float, g: Float, b: Float) {
        val pose = poseStack.last()
        val n = Vector3f(d).normalize()
        lines.addVertex(pose, from.x.toFloat(), from.y.toFloat(), from.z.toFloat()).setColor(r, g, b, 1f).setNormal(pose, n.x, n.y, n.z)
        lines.addVertex(pose, (from.x + d.x).toFloat(), (from.y + d.y).toFloat(), (from.z + d.z).toFloat())
            .setColor(r, g, b, 1f).setNormal(pose, n.x, n.y, n.z)
    }

    private fun rightOf(front: Direction, top: Direction): Direction =
        Direction.entries.first { it.axis != front.axis && it.axis != top.axis }

    private fun sizeAlong(box: AABB, d: Direction): Double = when (d.axis) {
        Direction.Axis.X -> box.xsize
        Direction.Axis.Y -> box.ysize
        Direction.Axis.Z -> box.zsize
    }
}