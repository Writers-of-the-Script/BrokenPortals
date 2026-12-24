package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.blaze3d.vertex.PoseStack
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderMode
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderModeRequest
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderSelection
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderState
import dev.dominiklol.brokenportals.impl.client.gui.PortalBuilderScreen
import dev.dominiklol.brokenportals.impl.registry.BPItems
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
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

@ForceRuntimeInit
@SideOnly(Side.CLIENT)
object PortalBuilderClient {
    private data class PreviewKey(
        val level: ClientLevel,
        val mode: PortalBuilderMode,
        val selection: PortalBuilderState.Selection?,
        val target: BlockPos,
        val front: Direction,
        val top: Direction,
        val tick: Long,
    )

    private var key: PreviewKey? = null
    private var opening: PortalBuilderSelection.Opening? = null
    private var previewStatus: PreviewStatus? = null

    private data class PreviewStatus(val text: String, val invalid: Boolean)

    init {
        RenderEvents.LEVEL_STAGE.on {
            if (stage == RenderStage.AFTER_TRANSLUCENT_BLOCKS) renderPreview(poseStack, bufs.bufferSource())
        }
    }

    fun open(stack: ItemStack) {
        MC.setScreen(PortalBuilderScreen(
            PortalBuilderState.mode(stack), PortalBuilderState.selected(stack) != null, PortalBuilderState.pair(stack),
        ))
    }

    @JvmStatic
    fun clearSelection() {
        PacketSender.sendToServer(BPPackets.PORTAL_BUILDER_MODE_PACKET.of(
            PortalBuilderModeRequest(PortalBuilderModeRequest.CLEAR_SELECTION)
        ))
    }

    @JvmStatic
    fun renderGuide(graphics: GuiGraphics) {
        val player = MC.player ?: return
        val stack = player.mainHandItem
        if (MC.options.hideGui || MC.screen != null || !player.isCreative || !stack.`is`(BPItems.LINKER)) return

        val mode = PortalBuilderState.mode(stack)
        val dim = player.level().dimension().location().toString()
        val selected = PortalBuilderState.selected(stack)
        val pair = PortalBuilderState.pair(stack)
        val corner = selected?.dim == dim

        val next = when (mode) {
            PortalBuilderMode.CREATE -> if (corner) "Choose the opposite corner" else "Choose the first corner"

            PortalBuilderMode.CREATE_PAIR -> {
                val end = if (pair == null) "entrance" else "exit"
                if (corner) "Choose the opposite corner of the $end" else "Choose the first corner of the $end"
            }

            PortalBuilderMode.LINK -> if (selected == null) "Choose the first controller" else "Choose the other controller"

            PortalBuilderMode.MOVE_CONTROLLER, PortalBuilderMode.COPY ->
                if (selected == null) "Choose a controller" else "Choose the destination block"

            PortalBuilderMode.ADD_ENTRANCE, PortalBuilderMode.SET_DEFAULT ->
                if (selected == null) "Choose the N:1 master" else "Choose an entrance controller"

            PortalBuilderMode.REMOVE -> if (corner) "Click the same controller again to remove it" else "Choose a controller"

            else -> mode.hint
        }

        val pairSize = pair?.let { expectedSize(player.clientLevel, it) }?.let { " · ${it.label()}" }.orEmpty()
        val title = if (mode == PortalBuilderMode.CREATE_PAIR && pair != null) "Create pair · 1 of 2 placed$pairSize" else mode.label
        val main = "$title · $next"
        val font = MC.font
        val maxWidth = (graphics.guiWidth() - 12).coerceAtLeast(0)
        val x = graphics.guiWidth() / 2
        val y = (graphics.guiHeight() - 90).coerceAtLeast(4)

        graphics.drawCenteredString(font, font.plainSubstrByWidth(main, maxWidth), x, y, 0xFFFFFF)
        previewStatus?.let {
            graphics.drawCenteredString(font, font.plainSubstrByWidth(it.text, maxWidth), x, y + 11,
                if (it.invalid) 0xFFB36B else 0xB5F5BE)
        }
    }

    private fun expectedSize(level: ClientLevel, pair: PortalBuilderState.Selection): PortalBuilderState.OpeningSize? {
        if (pair.dim == level.dimension().location().toString() && level.isLoaded(pair.pos)) {
            val controller = level.getBlockEntity(pair.pos) as? PortalControllerBlockEntity
            val shape = controller?.let { PortalApi.fixedShape(it) }
            if (shape != null && !shape.infinite) return PortalBuilderState.OpeningSize(shape.width, shape.height)
        }
        return pair.size
    }

    private fun renderPreview(poseStack: PoseStack, buffers: MultiBufferSource.BufferSource) {
        previewStatus = null
        val player = MC.player ?: return
        val level = MC.level ?: return

        val stack = player.mainHandItem
        if (!player.isCreative || !stack.`is`(BPItems.LINKER) || MC.screen != null) return

        val mode = PortalBuilderState.mode(stack)
        val dim = level.dimension().location().toString()
        val selected = PortalBuilderState.selected(stack)?.takeIf { it.dim == dim }
        val pair = PortalBuilderState.pair(stack)
        val creating = mode == PortalBuilderMode.CREATE || mode == PortalBuilderMode.CREATE_PAIR
        val hit = MC.hitResult as? BlockHitResult

        val target = if (hit != null && hit.type == HitResult.Type.BLOCK) {
            PortalBuilderSelection.cell(level, hit.blockPos, hit.direction) to hit.direction
        } else {
            PortalBuilderSelection.airTarget(player.eyePosition, player.lookAngle, if (creating) selected else null)
        }

        val cam = MC.gameRenderer.mainCamera.position
        val lines = buffers.getBuffer(RenderType.lines())
        poseStack.pushPose()
        poseStack.translate(-cam.x, -cam.y, -cam.z)
        selected?.let { LevelRenderer.renderLineBox(poseStack, lines, AABB(it.pos).inflate(0.01), 0.2f, 0.9f, 1f, 1f) }

        if (target != null) {
            val (pos, face) = target
            if (creating || mode == PortalBuilderMode.OPENING) {
                val front = if (mode == PortalBuilderMode.OPENING) Direction.getNearest(player.lookAngle).opposite else face
                val orientation = if (creating && selected != null) selected.orientation
                    else PortalBuilderSelection.orientation(front, player.direction)
                val nextKey = PreviewKey(level, mode, selected, pos, orientation.front, orientation.top, level.gameTime / 5)

                if (key != nextKey) {
                    key = nextKey
                    opening = when {
                        mode == PortalBuilderMode.OPENING -> PortalBuilderSelection.detect(level, pos, orientation)
                        selected != null -> PortalBuilderSelection.rectangle(level, selected.pos, pos, orientation)
                        else -> null
                    }
                }

                val candidate = opening

                if (candidate != null) {
                    val expected = pair?.let { expectedSize(level, it) }
                    val emptyAnchor = candidate.hasEmptyAnchor(level)
                    val matches = expected == null || expected.matches(candidate.shape)
                    val valid = emptyAnchor && matches

                    previewStatus = PreviewStatus(when {
                        !emptyAnchor -> "Controller needs air at ${candidate.pos.toShortString()}"
                        expected != null && !matches -> "Exit must match the ${expected.label()} entrance"
                        else -> "${candidate.size.label()} · ${if (candidate.backed) "Wall-backed" else "Freestanding"}"
                    }, !valid)

                    val plane = PortalPlane(candidate.box(), candidate.orientation.front.axis)

                    LevelRenderer.renderLineBox(poseStack, lines, plane.quadBox,
                        if (valid) 0.25f else 1f, if (valid) 1f else 0.25f, 0.35f, 1f)
                    LevelRenderer.renderLineBox(poseStack, lines, AABB(candidate.pos).inflate(0.025),
                        1f, if (emptyAnchor) 0.55f else 0.2f, 0.15f, 1f)
                } else {
                    if (mode == PortalBuilderMode.OPENING || selected != null) {
                        previewStatus = PreviewStatus("Aim at a clear rectangular opening (up to 32 × 32)", true)
                    }
                    LevelRenderer.renderLineBox(poseStack, lines, AABB(pos).inflate(0.01), 1f, 0.75f, 0.2f, 1f)
                }
            } else if (selected != null && (mode == PortalBuilderMode.MOVE_CONTROLLER || mode == PortalBuilderMode.COPY)) {
                val valid = level.isLoaded(pos) && level.getBlockState(pos).isAir
                LevelRenderer.renderLineBox(poseStack, lines, AABB(pos).inflate(0.025), if (valid) 0.2f else 1f, if (valid) 1f else 0.2f, 0.2f, 1f)
            }
        } else if (creating && selected != null) {
            previewStatus = PreviewStatus("Aim at the plane of the first corner", true)
        }

        poseStack.popPose()
        buffers.endBatch(RenderType.lines())
    }
}
