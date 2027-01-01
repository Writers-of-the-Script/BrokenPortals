package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderGrab
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderMode
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderModeRequest
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderSelection
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderSpace
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderState
import dev.dominiklol.brokenportals.impl.client.gui.PortalBuilderScreen
import dev.dominiklol.brokenportals.impl.registry.BPItems
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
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
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.joml.Vector3f
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import java.util.Locale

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
    private var grabClickHeld = false
    private var grabEdit: GrabEdit? = null
    private var grabSnap = PortalBuilderGrab.Snap.OFF

    private data class GrabEdit(
        val level: ClientLevel,
        val slot: Int,
        val selection: PortalBuilderState.Selection,
        var distance: Double,
        var snapScroll: Double = 0.0,
    )

    private data class PreviewStatus(val text: String, val invalid: Boolean)

    init {
        PlatformUtil.onClientTickEnd {
            PortalBuildClient.tick()
            if (!MC.options.keyUse.isDown || MC.player == null || MC.screen != null) grabClickHeld = false
            if (grabEdit != null && currentGrab() == null) grabEdit = null
        }
        RenderEvents.LEVEL_STAGE.on {
            if (stage == RenderStage.AFTER_TRANSLUCENT_BLOCKS) renderPreview(poseStack, bufs.bufferSource())
        }
    }

    fun open(stack: ItemStack) {
        if (PortalBuilderState.mode(stack) == PortalBuilderMode.BUILD) return PortalBuildClient.openMenu()
        MC.setScreen(
            PortalBuilderScreen(
                PortalBuilderState.mode(stack),
                PortalBuilderState.selected(stack) != null,
                PortalBuilderState.pair(stack),
            )
        )
    }

    @JvmStatic
    fun tryGrabPlane(): Boolean {
        val player = MC.player ?: return false
        val stack = player.mainHandItem
        if (!player.isCreative || !stack.`is`(BPItems.LINKER)) return false

        if (PortalBuilderState.mode(stack) == PortalBuilderMode.BUILD) {
            if (!grabClickHeld) {
                grabClickHeld = MC.options.keyUse.isDown
                if (player.isShiftKeyDown) PortalBuildClient.openMenu() else PortalBuildClient.click()
            }
            return true
        }

        if (PortalBuilderState.mode(stack) != PortalBuilderMode.GRAB_PLANE) return false
        if (grabClickHeld) return true
        grabClickHeld = MC.options.keyUse.isDown
        if (player.isShiftKeyDown) {
            open(stack)
        } else {
            val edit = currentGrab()
            PacketSender.sendToServer(
                BPPackets.PORTAL_BUILDER_MODE_PACKET.of(
                    PortalBuilderModeRequest(
                        PortalBuilderModeRequest.GRAB_PLANE_CLICK,
                        edit?.distance ?: -1.0,
                        grabSnap.ordinal
                    )
                )
            )
        }
        return true
    }

    private fun currentGrab(): GrabEdit? {
        val player = MC.player ?: return null
        val level = MC.level ?: return null
        val stack = player.mainHandItem
        if (!player.isCreative || !stack.`is`(BPItems.LINKER) ||
            PortalBuilderState.mode(stack) != PortalBuilderMode.GRAB_PLANE
        ) return null
        val selection = PortalBuilderState.selected(stack)?.takeIf {
            it.dim == level.dimension().location().toString()
        } ?: return null
        return editFor(level, player.inventory.selected, selection)
    }

    private fun editFor(level: ClientLevel, slot: Int, selection: PortalBuilderState.Selection): GrabEdit? {
        val grip = selection.grab ?: return null
        grabEdit?.let { if (it.level === level && it.slot == slot && it.selection == selection) return it }
        return GrabEdit(level, slot, selection, grip.distance).also { grabEdit = it }
    }

    @JvmStatic
    fun scrollGrabbedPlane(vertical: Double): Boolean {
        if (MC.screen != null || !vertical.isFinite() || vertical == 0.0) return false
        if (PortalBuildClient.active()) return PortalBuildClient.scroll(vertical)

        val edit = currentGrab() ?: return false

        if (Screen.hasControlDown()) {
            edit.snapScroll += vertical
            val steps = edit.snapScroll.toInt()

            if (steps != 0) {
                grabSnap = grabSnap.cycle(steps)
                edit.snapScroll -= steps
            }
        } else {
            edit.snapScroll = 0.0
            edit.distance = PortalBuilderGrab.scrollDistance(edit.distance, vertical, MC.options.keyShift.isDown)
        }

        return true
    }

    @JvmStatic
    fun clearSelection() {
        if (PortalBuildClient.active()) return PortalBuildClient.cancel()
        grabEdit = null
        PacketSender.sendToServer(
            BPPackets.PORTAL_BUILDER_MODE_PACKET.of(
                PortalBuilderModeRequest(PortalBuilderModeRequest.CLEAR_SELECTION)
            )
        )
    }

    @JvmStatic
    fun renderGuide(graphics: GuiGraphics) {
        val player = MC.player ?: return
        val stack = player.mainHandItem
        if (MC.options.hideGui || MC.screen != null || !player.isCreative || !stack.`is`(BPItems.LINKER)) return

        val mode = PortalBuilderState.mode(stack)
        if (mode == PortalBuilderMode.BUILD) return PortalBuildClient.renderGuide(graphics)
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

            PortalBuilderMode.GRAB_PLANE -> if (!corner) "Right-click a portal plane or controller"
            else "Right-click to place · Left-click to cancel"

            PortalBuilderMode.LINK -> if (selected == null) "Choose the first controller" else "Choose the other controller"

            PortalBuilderMode.MOVE_CONTROLLER, PortalBuilderMode.COPY ->
                if (selected == null) "Choose a controller" else "Choose the destination block"

            PortalBuilderMode.ADD_ENTRANCE, PortalBuilderMode.SET_DEFAULT ->
                if (selected == null) "Choose the N:1 master" else "Choose an entrance controller"

            PortalBuilderMode.REMOVE -> if (corner) "Click the same controller again to remove it" else "Choose a controller"

            else -> mode.hint
        }

        val pairSize = pair?.let { expectedSize(player.clientLevel, it) }?.let { " · ${it.label()}" }.orEmpty()
        val title =
            if (mode == PortalBuilderMode.CREATE_PAIR && pair != null) "Create pair · 1 of 2 placed$pairSize" else mode.label
        val main = "$title · $next"
        val font = MC.font
        val maxWidth = (graphics.guiWidth() - 12).coerceAtLeast(0)
        val x = graphics.guiWidth() / 2
        val offset = if (mode == PortalBuilderMode.GRAB_PLANE && corner) 112 else 90
        val y = (graphics.guiHeight() - offset).coerceAtLeast(4)

        graphics.drawCenteredString(font, font.plainSubstrByWidth(main, maxWidth), x, y, 0xFFFFFF)

        if (mode == PortalBuilderMode.GRAB_PLANE && corner) {
            val controls = "Scroll: distance · Shift + scroll: fine · Ctrl + scroll: snap"
            graphics.drawCenteredString(font, font.plainSubstrByWidth(controls, maxWidth), x, y + 22, 0xD0D0D0)
        }

        previewStatus?.let { (val text, val invalid) ->
            graphics.drawCenteredString(
                font, font.plainSubstrByWidth(text, maxWidth), x, y + 11,
                if (invalid) 0xFFB36B else 0xB5F5BE
            )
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
        if (mode == PortalBuilderMode.BUILD) return PortalBuildClient.render(poseStack, buffers)
        val dim = level.dimension().location().toString()
        val selected = PortalBuilderState.selected(stack)?.takeIf { it.dim == dim }
        val pair = PortalBuilderState.pair(stack)
        if (mode == PortalBuilderMode.GRAB_PLANE) {
            val selection = selected ?: return
            val edit = editFor(level, player.inventory.selected, selection) ?: return
            val grip = selection.grab?.copy(distance = edit.distance) ?: return
            if (!level.isLoaded(selection.pos)) return
            val portal = level.getBlockEntity(selection.pos) as? PortalControllerBlockEntity ?: return
            val partialTick = MC.gameRenderer.mainCamera.partialTickTime
            val placement = PortalBuilderGrab.placement(
                portal, grip, player.getEyePosition(partialTick),
                player.getViewVector(partialTick), grabSnap
            )
            val valid = PortalBuilderGrab.canMove(portal) && placement.withinLimits(level)
            val settings = "Distance ${"%.2f".format(Locale.ROOT, edit.distance)} · Snap ${grabSnap.label}"
            previewStatus = PreviewStatus(if (valid) settings else "$settings · Invalid position", !valid)
            val cam = MC.gameRenderer.mainCamera.position
            val lines = buffers.getBuffer(RenderType.lines())
            poseStack.pushPose()
            poseStack.translate(-cam.x, -cam.y, -cam.z)
            drawPlane(poseStack, lines, placement.plane, if (valid) 0.25f else 1f, if (valid) 1f else 0.25f)
            poseStack.popPose()
            buffers.endBatch(RenderType.lines())
            return
        }
        val creating = mode == PortalBuilderMode.CREATE || mode == PortalBuilderMode.CREATE_PAIR
        val placing = creating || mode == PortalBuilderMode.MOVE_CONTROLLER || mode == PortalBuilderMode.COPY
        val selectedSpace = selected?.let { PortalBuilderSpace.at(level, it.pos) }
        if (selected != null && selectedSpace == null) {
            previewStatus = PreviewStatus("The contraption of the selection is not available", true)
            return
        }
        val hit = (MC.hitResult as? BlockHitResult)?.takeIf {
            it.type == HitResult.Type.BLOCK &&
                (!creating || selected == null || PortalBuilderSpace.same(level, it.blockPos, selected.pos))
        }

        val target = if (hit != null) {
            PortalBuilderSelection.cell(level, hit.blockPos, hit.direction) to hit.direction
        } else {
            PortalBuilderSelection.airTarget(
                player, selectedSpace?.takeIf { placing } ?: PortalBuilderSpace.world(player), if (creating) selected else null
            )
        }

        val cam = MC.gameRenderer.mainCamera.position
        val lines = buffers.getBuffer(RenderType.lines())

        fun drawBox(space: PortalBuilderSpace, box: AABB, red: Float, green: Float, blue: Float) {
            poseStack.pushPose()
            space.applyTo(poseStack, cam)
            LevelRenderer.renderLineBox(poseStack, lines, space.relative(box), red, green, blue, 1f)
            poseStack.popPose()
        }

        if (selected != null && selectedSpace != null) {
            drawBox(selectedSpace, AABB(selected.pos).inflate(0.01), 0.2f, 0.9f, 1f)
        }

        val space = target?.let { PortalBuilderSpace.at(level, it.first) }
        if (target != null && space != null) {
            val [pos, face] = target
            if (creating || mode == PortalBuilderMode.OPENING) {
                val front =
                    if (mode == PortalBuilderMode.OPENING) Direction.getNearest(space.vector(player.lookAngle)).opposite else face
                val orientation = if (creating && selected != null) selected.orientation
                else PortalBuilderSelection.orientation(front, space.horizontal(player))
                val nextKey =
                    PreviewKey(level, mode, selected, pos, orientation.front, orientation.top, level.gameTime / 5)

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
                    val valid = emptyAnchor && matches && candidate.attached

                    previewStatus = PreviewStatus(
                        when {
                            !emptyAnchor -> "Controller needs air at ${candidate.pos.toShortString()}"
                            !candidate.attached -> "The controller has to touch a block of the contraption"
                            expected != null && !matches -> "Exit must match the ${expected.label()} entrance"
                            else -> "${candidate.size.label()} · ${if (candidate.backed) "Wall-backed" else "Freestanding"}"
                        }, !valid
                    )

                    val plane = PortalPlane(candidate.box(), candidate.orientation.front.axis)

                    drawBox(space, plane.quadBox, if (valid) 0.25f else 1f, if (valid) 1f else 0.25f, 0.35f)
                    drawBox(space, AABB(candidate.pos).inflate(0.025), 1f, if (emptyAnchor) 0.55f else 0.2f, 0.15f)
                } else {
                    if (mode == PortalBuilderMode.OPENING || selected != null) {
                        previewStatus = PreviewStatus("Needs a clear rectangle without blocks in it, at most 32 × 32", true)
                    }
                    drawBox(space, AABB(pos).inflate(0.01), 1f, 0.75f, 0.2f)
                }
            } else if (selected != null && (mode == PortalBuilderMode.MOVE_CONTROLLER || mode == PortalBuilderMode.COPY)) {
                val valid = level.isLoaded(pos) && level.getBlockState(pos).isAir &&
                    PortalBuilderSpace.attached(level, pos, selected.pos.takeIf { mode == PortalBuilderMode.MOVE_CONTROLLER }) &&
                    (mode == PortalBuilderMode.COPY || PortalBuilderSpace.same(level, pos, selected.pos))

                drawBox(space, AABB(pos).inflate(0.025), if (valid) 0.2f else 1f, if (valid) 1f else 0.2f, 0.2f)
            }
        } else if (creating && selected != null) {
            previewStatus = PreviewStatus("Aim at the plane of the first corner", true)
        }

        buffers.endBatch(RenderType.lines())
    }

    private fun drawPlane(pose: PoseStack, lines: VertexConsumer, plane: PortalPlane, red: Float, green: Float) {
        val corners = plane.corners
        val matrix = pose.last()

        for (i in corners.indices) {
            val from = corners[i]
            val to = corners[(i + 1) % corners.size]
            val delta = to.subtract(from)

            if (delta.lengthSqr() < 1e-12) continue

            val normal = Vector3f(delta.x.toFloat(), delta.y.toFloat(), delta.z.toFloat()).normalize()

            for (p in listOf(from, to)) {
                lines.addVertex(matrix, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                    .setColor(red, green, 0.35f, 1f).setNormal(matrix, normal.x, normal.y, normal.z)
            }
        }

        if (!plane.hasArea) LevelRenderer.renderLineBox(
            pose,
            lines,
            plane.quadBox.inflate(0.025),
            red,
            green,
            0.35f,
            1f
        )
    }

}
