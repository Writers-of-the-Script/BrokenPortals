package dev.dominiklol.brokenportals.impl.client.block

import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import net.minecraft.world.level.ChunkPos
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderMode
import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderState
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalMaskAxes
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderMode
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderState
import dev.dominiklol.brokenportals.impl.client.handling.PortalBuildClient
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.gun.PortalGun
import dev.dominiklol.brokenportals.impl.registry.BPBlocks
import dev.dominiklol.brokenportals.impl.registry.BPItems
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer
import net.minecraft.client.renderer.debug.DebugRenderer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.client.event.RenderEvents
import net.thebrokenscript.brokencore.api.client.event.RenderStage
import net.thebrokenscript.brokencore.api.dsl.MC
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@ForceRuntimeInit
@SideOnly(Side.CLIENT)
class PortalControllerBER : BlockEntityRenderer<PortalControllerBlockEntity> {
    override fun shouldRenderOffScreen(blockEntity: PortalControllerBlockEntity) = true

    companion object {
        private val labelBufferBuilder = ByteBufferBuilder(16 * 1024)

        init {
            RenderEvents.LEVEL_STAGE.on {
                if (stage == RenderStage.AFTER_TRANSLUCENT_BLOCKS) flushLabels()
            }
        }

        private val queuedLabels = ArrayList<Pair<Vec3, List<Pair<String, Int>>>>()

        private fun queueLabel(be: Vec3, lines: List<Pair<String, Int>>) {
            queuedLabels += be.add(0.0, 0.9 + lines.size * 0.25, 0.0) to lines
        }

        private fun flushLabels() {
            if (queuedLabels.isEmpty()) return
            val font = MC.font
            val dispatcher = MC.entityRenderDispatcher
            val cam = dispatcher.camera.position
            val buffers = MultiBufferSource.immediate(labelBufferBuilder)
            val background = (0.6f * 255).toInt() shl 24

            queuedLabels.sortByDescending { it.first.distanceToSqr(cam) }

            for ([anchor, lines] in queuedLabels) {
                val poseStack = PoseStack()
                poseStack.translate(anchor.x - cam.x, anchor.y - cam.y, anchor.z - cam.z)
                poseStack.mulPose(dispatcher.cameraOrientation())
                poseStack.scale(0.025f, -0.025f, 0.025f)
                val matrix = poseStack.last().pose()

                lines.forEachIndexed { i, line ->
                    val text = line.first
                    font.drawInBatch(
                        text, -font.width(text) / 2f, i * 10f, 0x20FFFFFF, false, matrix, buffers,
                        Font.DisplayMode.SEE_THROUGH, background, LightTexture.FULL_BRIGHT
                    )
                }
                buffers.endBatch()

                lines.forEachIndexed { i, [text, color] ->
                    font.drawInBatch(
                        text, -font.width(text) / 2f, i * 10f, color, false, matrix, buffers,
                        Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT
                    )
                }
                buffers.endBatch()
            }
            queuedLabels.clear()
        }

        class Color(val r: Float, val g: Float, val b: Float, val a: Float = 1f)

        private fun dir(d: Direction) = Vec3(d.stepX.toDouble(), d.stepY.toDouble(), d.stepZ.toDouble())

        private fun line(vc: VertexConsumer, pose: PoseStack.Pose, a: Vec3, b: Vec3, c: Color) {
            val n = b.subtract(a).normalize()
            vc.addVertex(pose, a.x.toFloat(), a.y.toFloat(), a.z.toFloat())
                .setColor(c.r, c.g, c.b, c.a)
                .setNormal(pose, n.x.toFloat(), n.y.toFloat(), n.z.toFloat())
            vc.addVertex(pose, b.x.toFloat(), b.y.toFloat(), b.z.toFloat())
                .setColor(c.r, c.g, c.b, c.a)
                .setNormal(pose, n.x.toFloat(), n.y.toFloat(), n.z.toFloat())
        }

        private fun closedMark(vc: VertexConsumer, pose: PoseStack.Pose, center: Vec3, normal: Vec3) {
            val helper = if (abs(normal.y) < 0.9) Vec3(0.0, 1.0, 0.0) else Vec3(1.0, 0.0, 0.0)
            val u = normal.cross(helper).normalize().scale(0.35)
            val v = normal.cross(u).normalize().scale(0.35)
            line(vc, pose, center.add(u).add(v), center.subtract(u).subtract(v), RED)
            line(vc, pose, center.add(u).subtract(v), center.subtract(u).add(v), RED)
        }

        private fun arrow(vc: VertexConsumer, pose: PoseStack.Pose, from: Vec3, to: Vec3, c: Color, head: Double) {
            line(vc, pose, from, to, c)
            arrowHead(vc, pose, from, to, c, head)
        }

        private fun arrowHead(vc: VertexConsumer, pose: PoseStack.Pose, from: Vec3, to: Vec3, c: Color, head: Double) {
            val d = to.subtract(from)
            if (d.lengthSqr() < 1e-6) return
            val dir = d.normalize()
            val size = min(head, d.length() * 0.4)
            val helper = if (abs(dir.y) < 0.9) Vec3(0.0, 1.0, 0.0) else Vec3(1.0, 0.0, 0.0)
            val p1 = dir.cross(helper).normalize()
            val p2 = dir.cross(p1).normalize()
            val base = to.subtract(dir.scale(size))
            for (p in listOf(p1, p1.reverse(), p2, p2.reverse())) {
                line(vc, pose, to, base.add(p.scale(size * 0.5)), c)
            }
        }

        const val GIZMO = 0.9
        const val MAX_EXTENDER_SCAN = 4096
        const val INFINITE_WINDOW = 8.0

        val RED = Color(1f, 0.25f, 0.25f)
        val GREEN = Color(0.3f, 1f, 0.35f)
        val BLUE = Color(0.3f, 0.55f, 1f)
        val YELLOW = Color(1f, 0.85f, 0.2f)
        val ORANGE = Color(1f, 0.55f, 0.1f)
        val MAGENTA = Color(1f, 0.3f, 1f)
        val GUN_RED = hex(0xA8121C)
        val GUN_BLACK = hex(0x1E1E24)
        val GUN_RED_EDGE = hex(0xFF5A4A)
        val GUN_BLACK_EDGE = hex(0x6A6A7C)
        const val RIM_WIDTH = 0.07
        private const val RIM_GAP = 0.01
        private const val RIM_STEPS = 72

        internal val SIMPLE_BOX = AABB(0.35, 0.35, 0.35, 0.65, 0.65, 0.65)

        private fun hex(rgb: Int) = Color(
            ((rgb shr 16) and 0xFF) / 255f,
            ((rgb shr 8) and 0xFF) / 255f,
            (rgb and 0xFF) / 255f,
        )

        const val WHITE = 0xFFFFFF
        const val GREY = 0xAAAAAA
        const val RED_TEXT = 0xFF5555
        const val GREEN_TEXT = 0x55FF55
        const val YELLOW_TEXT = 0xFFCC33
        const val CYAN_TEXT = 0x55FFFF
    }

    override fun render(
        be: PortalControllerBlockEntity,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int,
        packedOverlay: Int
    ) {
        if (be.isGunPortal) renderGunRim(be, poseStack, bufferSource)

        if (PortalRenderer.isRenderingPortal()) return

        val player = MC.player ?: return
        val held = player.mainHandItem
        val targetingAction = held.`is`(BPItems.ACTION_BUILDER) && ActionBuilderState.mode(held) == ActionBuilderMode.TARGET
        if (!targetingAction && !held.`is`(BPItems.MASK_TOOL) && !held.`is`(BPItems.LINKER) && !player.offhandItem.`is`(BPItems.LINKER)) return

        if (held.`is`(BPItems.LINKER) && PortalBuilderState.mode(held) == PortalBuilderMode.BUILD) {
            renderSimple(be, poseStack, bufferSource)
            return
        }
        val level = be.level ?: return

        val origin = Vec3.atLowerCornerOf(be.blockPos)
        fun lines(): VertexConsumer = bufferSource.getBuffer(RenderType.lines())
        val pose = poseStack.last()

        val controllerBox = AABB(BlockPos.ZERO).inflate(-0.2)
        DebugRenderer.renderFilledBox(poseStack, bufferSource, controllerBox, 1f, 0.15f, 0.15f, 0.35f)
        LevelRenderer.renderLineBox(poseStack, lines(), controllerBox, 1f, 0.3f, 0.3f, 1f)

        val o = be.orientation
        val center = Vec3(0.5, 0.5, 0.5)
        val right = Vec3(o.right.x.toDouble(), o.right.y.toDouble(), o.right.z.toDouble())
        arrow(lines(), pose, center, center.add(right.scale(GIZMO)), RED, 0.15)
        arrow(lines(), pose, center, center.add(dir(o.top).scale(GIZMO)), GREEN, 0.15)
        arrow(lines(), pose, center, center.add(dir(o.front).scale(GIZMO)), BLUE, 0.15)

        val size = be.boxSize
        if (!be.hasFixedShape && (abs(size.x) + 1) * (abs(size.y) + 1) * (abs(size.z) + 1) <= MAX_EXTENDER_SCAN) {
            val world = BlockPos.MutableBlockPos()
            for (rel in BlockPos.betweenClosed(be.bb.b, be.bb.a)) {
                world.setWithOffset(be.blockPos, rel)
                if (rel == BlockPos.ZERO) continue
                @Suppress("DEPRECATION")
                if (level.getBlockState(world).`is`(BPBlocks.PORTAL_EXTENDER)) {
                    LevelRenderer.renderLineBox(poseStack, lines(), AABB(rel).inflate(-0.06), 1f, 0.85f, 0.2f, 0.8f)
                }
            }
        }

        val route = PortalRouteClient.destination(be)
        val plane = be.portalPlane
        // The block entity pose stack already includes the ship transform.
        fun relative(world: Vec3) = be.localVector(world.subtract(be.controllerCenter)).add(center)
        fun orientedBox(box: AABB, color: Color) {
            val vertices = Array(8) { i ->
                val x = if ((i and 1) == 0) box.minX else box.maxX
                val y = if ((i and 2) == 0) box.minY else box.maxY
                val z = if ((i and 4) == 0) box.minZ else box.maxZ
                relative(plane.toWorld(Vec3(x, y, z)))
            }
            for (i in vertices.indices) {
                for (bit in intArrayOf(1, 2, 4)) {
                    if ((i and bit) == 0) line(lines(), pose, vertices[i], vertices[i or bit], color)
                }
            }
        }

        if (plane.oriented) {
            if (plane.box.min(plane.axis) < plane.box.max(plane.axis)) orientedBox(plane.box, MAGENTA)
        } else {
            val planeBox = visible(plane.worldBox, be.blockPos, be).move(origin.reverse())
            LevelRenderer.renderLineBox(poseStack, lines(), planeBox, 1f, 0.3f, 1f, 1f)
        }

        if (be.passThrough && be.thicknessBox != null) {
            if (plane.oriented) orientedBox(be.collisionBox, GREEN)
            else LevelRenderer.renderLineBox(poseStack, lines(), be.collisionBox.move(origin.reverse()), 0.25f, 1f, 0.35f, 1f)
        }

        if (plane.oriented) {
            val corners = plane.corners.map { relative(it) }
            for (i in corners.indices) line(lines(), pose, corners[i], corners[(i + 1) % corners.size], MAGENTA)
        } else if (be.linkMode == PortalLinkMode.PAIR || route == null || !be.shouldRender) {
            val quad = visible(plane.quadBox, be.blockPos, be).move(origin.reverse())
            DebugRenderer.renderFilledBox(poseStack, bufferSource, quad, 1f, 0.3f, 1f, if (be.shouldRender) 0.18f else 0.07f)
        }

        val planeCenter = relative(plane.center)
        val forward = be.localVector(plane.normal).scale(be.planeForward.axisDirection.step.toDouble())
        arrow(lines(), pose, planeCenter, planeCenter.add(forward), MAGENTA, 0.2)

        if (be.side != PortalSide.BOTH) {
            val closed = if (be.side == PortalSide.FRONT) forward.reverse() else forward
            closedMark(lines(), pose, planeCenter.add(closed.scale(0.15)), closed)
        }

        val label = mutableListOf<Pair<String, Int>>()
        label += "Portal ${be.sizeDescription}" to WHITE
        if (be.mounted) label += "Mounted · Sable" to CYAN_TEXT
        if (be.portalName.isNotEmpty()) label += be.portalName to WHITE
        if (be.linkMode != PortalLinkMode.PAIR) label += be.linkMode.label to CYAN_TEXT
        if (be.exitOnly) label += "exit only" to GREY
        if (be.noRender) label += "hidden" to GREY
        when (be.side) {
            PortalSide.FRONT -> label += "enter from front (arrow) only" to GREY
            PortalSide.BACK -> label += "enter from back only" to GREY
            else -> {}
        }

        val heading = when (be.linkMode) {
            PortalLinkMode.PAIR -> "→"
            PortalLinkMode.MASTER -> "Return →"
            PortalLinkMode.ENTRANCE -> "Master →"
        }
        if (be.mirror) {
            label += "Mirror" to CYAN_TEXT
        } else if (route == null) {
            label += (if (be.linkMode == PortalLinkMode.MASTER) "Use an entrance or set a default"
            else "not linked") to YELLOW_TEXT
        } else if (route.dimension() != level.dimension()) {
            label += "$heading ${route.pos().toShortString()} in ${route.dimension().location()}" to CYAN_TEXT
            if (PortalRouteClient.partner(be) == null) label += "Destination unavailable" to GREY
        } else {
            val target = route.pos()
            val other = level.getBlockEntity(target) as? PortalControllerBlockEntity
            val targetCenter = other?.controllerCenter ?: target.center
            val to = relative(targetCenter)

            when {
                other == null && !level.isLoaded(target) -> {
                    label += "$heading ${target.toShortString()}: waiting for chunk" to YELLOW_TEXT
                }

                other == null && SablePortalMount.isPlot(level, ChunkPos(target)) -> {
                    label += "$heading waiting for contraption" to YELLOW_TEXT
                }

                other == null -> {
                    line(lines(), pose, center, to, RED)
                    arrowHead(lines(), pose, center, to, RED, 0.3)
                    LevelRenderer.renderLineBox(poseStack, lines(), AABB.ofSize(to, 1.2, 1.2, 1.2), 1f, 0.2f, 0.2f, 1f)
                    label += "→ ${target.toShortString()}: no controller there" to RED_TEXT
                }

                !PortalRoutes.matches(be, other) -> {
                    line(lines(), pose, center, to, YELLOW)
                    arrowHead(lines(), pose, center, to, YELLOW, 0.3)
                    partnerOutline(poseStack, lines(), other, origin, 1f, 0.8f, 0.2f, be)
                    label += ("$heading ${target.toShortString()}: " +
                        if (be.linkMode == PortalLinkMode.PAIR) "doesn't link back" else "invalid N:1 target") to YELLOW_TEXT
                }

                else -> {
                    val works = be.transformTo(other) != null && other.transformTo(be) != null
                    val c = if (works) GREEN else ORANGE
                    line(lines(), pose, center, to, c)
                    if (be.linkMode != PortalLinkMode.PAIR || !other.exitOnly) arrowHead(lines(), pose, center, to, c, 0.3)
                    if (be.linkMode == PortalLinkMode.PAIR && !be.exitOnly) arrowHead(lines(), pose, to, center, c, 0.3)
                    partnerOutline(poseStack, lines(), other, origin, 0.3f, 0.9f, 1f, be)
                    label += "${if (be.linkMode == PortalLinkMode.PAIR) "⇄" else heading} ${target.toShortString()}" to CYAN_TEXT
                    label += (if (!works) "size / facing mismatch" else if (be.linkMode == PortalLinkMode.PAIR) "pair OK"
                    else "route OK") to (if (works) GREEN_TEXT else RED_TEXT)
                    if (be.exitOnly && other.exitOnly) label += "both ends exit-only" to YELLOW_TEXT
                }
            }
        }

        queueLabel(be.controllerCenter, label)
    }

    private fun renderSimple(be: PortalControllerBlockEntity, poseStack: PoseStack, buffers: MultiBufferSource) {
        if (be.isGunPortal) return
        val [r, g, b] = PortalBuildClient.markerColor(be)
        DebugRenderer.renderFilledBox(poseStack, buffers, SIMPLE_BOX, r, g, b, 0.45f)
        LevelRenderer.renderLineBox(poseStack, buffers.getBuffer(RenderType.lines()), SIMPLE_BOX, r, g, b, 1f)
        if (be.isInfinite) return

        // Portals can be moved away from their controller, so show which one it belongs to.
        val nearest = be.portalPlane.closestOnPlane(be.controllerCenter).subtract(be.controllerCenter)
        if (nearest.length() < 1.0) return
        val center = Vec3(0.5, 0.5, 0.5)
        line(buffers.getBuffer(RenderType.lines()), poseStack.last(), center, center.add(be.localVector(nearest)), Color(r, g, b, 0.6f))
    }

    private fun renderGunRim(be: PortalControllerBlockEntity, poseStack: PoseStack, buffers: MultiBufferSource) {
        val plane = be.portalPlane
        if (!plane.hasArea) return
        val axes = PortalMaskAxes(be, plane)
        val across = be.localVector(axes.across)
        val down = be.localVector(axes.down)
        val center = be.localVector(plane.center.subtract(be.controllerCenter)).add(0.5, 0.5, 0.5)
            .add(dir(PortalGun.outward(be)).scale(RIM_GAP))
        val width = across.length() / 2
        val height = down.length() / 2
        val right = across.normalize()
        val up = down.normalize().reverse()

        val c = if (be.gunColor == PortalGun.BLACK) GUN_BLACK else GUN_RED
        val light = if (be.gunColor == PortalGun.BLACK) GUN_BLACK_EDGE else GUN_RED_EDGE
        val out = buffers.getBuffer(RenderType.debugQuads())
        val pose = poseStack.last()

        fun vertex(p: Vec3, color: Color, alpha: Float) {
            out.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat()).setColor(color.r, color.g, color.b, alpha)
        }

        fun oval(grow: Double) = Array(RIM_STEPS) {
            val angle = 2 * Math.PI * it / RIM_STEPS
            center.add(right.scale((width + grow) * cos(angle))).add(up.scale((height + grow) * sin(angle)))
        }

        fun band(from: Array<Vec3>, a: Color, alphaA: Float, to: Array<Vec3>, b: Color, alphaB: Float) {
            for (i in 0 until RIM_STEPS) {
                val next = (i + 1) % RIM_STEPS
                vertex(from[i], a, alphaA)
                vertex(from[next], a, alphaA)
                vertex(to[next], b, alphaB)
                vertex(to[i], b, alphaB)
            }
        }

        val inner = oval(-RIM_WIDTH * 0.25)
        val middle = oval(RIM_WIDTH * 0.25)
        val outer = oval(RIM_WIDTH)
        band(inner, light, 1f, middle, c, 1f)
        band(middle, c, 1f, outer, c, 1f)
        band(outer, c, 0.6f, oval(RIM_WIDTH * 2), c, 0f)

        if (be.linkedPos == null) for (i in 0 until RIM_STEPS) {
            val next = inner[(i + 1) % RIM_STEPS]
            vertex(center, c, 0.45f)
            vertex(inner[i], c, 0.45f)
            vertex(next, c, 0.45f)
            vertex(next, c, 0.45f)
        }
    }

    private fun partnerOutline(
        poseStack: PoseStack, lines: VertexConsumer, other: PortalControllerBlockEntity, origin: Vec3,
        r: Float, g: Float, b: Float, be: PortalControllerBlockEntity
    ) {
        if (be.mounted || other.mounted) {
            val center = be.localVector(other.controllerCenter.subtract(be.controllerCenter)).add(0.5, 0.5, 0.5)
            LevelRenderer.renderLineBox(poseStack, lines, AABB.ofSize(center, 0.6, 0.6, 0.6), r, g, b, 1f)
            return
        }
        val rel = other.blockPos.subtract(BlockPos.containing(origin))
        LevelRenderer.renderLineBox(poseStack, lines, AABB(rel).inflate(-0.2), r, g, b, 1f)
        val box = visible(other.portalBox, other.blockPos, be).move(origin.reverse())
        LevelRenderer.renderLineBox(poseStack, lines, box, r, g, b, 0.8f)
    }

    private fun visible(box: AABB, around: BlockPos, be: PortalControllerBlockEntity): AABB {
        if (!be.isInfinite) return box
        val c = Vec3.atCenterOf(around)
        val w = INFINITE_WINDOW
        return AABB(
            max(box.minX, c.x - w), max(box.minY, c.y - w), max(box.minZ, c.z - w),
            min(box.maxX, c.x + w), min(box.maxY, c.y + w), min(box.maxZ, c.z + w)
        )
    }
}