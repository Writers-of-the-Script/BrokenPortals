package dev.dominiklol.brokenportals.impl.client.block

import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderMode
import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderState
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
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
import kotlin.math.max
import kotlin.math.min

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

        private fun queueLabel(be: BlockPos, lines: List<Pair<String, Int>>) {
            queuedLabels += Vec3(be.x + 0.5, be.y + 1.4 + lines.size * 0.25, be.z + 0.5) to lines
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
        const val RIM_WIDTH = 0.07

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
        if (!targetingAction && !held.`is`(BPItems.LINKER) && !player.offhandItem.`is`(BPItems.LINKER)) return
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
        val planeBox = visible(plane.box, be.blockPos, be).move(origin.reverse())
        val quad = visible(plane.quadBox, be.blockPos, be).move(origin.reverse())
        LevelRenderer.renderLineBox(poseStack, lines(), planeBox, 1f, 0.3f, 1f, 1f)

        if (be.passThrough && be.thicknessBox != null) {
            LevelRenderer.renderLineBox(poseStack, lines(), be.collisionBox.move(origin.reverse()), 0.25f, 1f, 0.35f, 1f)
        }

        if (be.linkMode == PortalLinkMode.PAIR || route == null || !be.shouldRender) {
            DebugRenderer.renderFilledBox(poseStack, bufferSource, quad, 1f, 0.3f, 1f, if (be.shouldRender) 0.18f else 0.07f)
        }

        val planeCenter = quad.center
        val forward = dir(be.planeForward)
        arrow(lines(), pose, planeCenter, planeCenter.add(forward), MAGENTA, 0.2)

        if (be.side != PortalSide.BOTH) {
            val closed = if (be.side == PortalSide.FRONT) forward.reverse() else forward
            closedMark(lines(), pose, planeCenter.add(closed.scale(0.15)), closed)
        }

        val label = mutableListOf<Pair<String, Int>>()
        label += "Portal ${be.sizeDescription}" to WHITE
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
            val rel = Vec3.atLowerCornerOf(target.subtract(be.blockPos))
            val to = rel.add(0.5, 0.5, 0.5)

            when {
                other == null && !level.isLoaded(target) -> {
                    label += "$heading ${target.toShortString()}: waiting for chunk" to YELLOW_TEXT
                }

                other == null -> {
                    line(lines(), pose, center, to, RED)
                    arrowHead(lines(), pose, center, to, RED, 0.3)
                    LevelRenderer.renderLineBox(poseStack, lines(), AABB(target.subtract(be.blockPos)).inflate(0.1), 1f, 0.2f, 0.2f, 1f)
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

        queueLabel(be.blockPos, label)
    }

    private fun renderGunRim(be: PortalControllerBlockEntity, poseStack: PoseStack, buffers: MultiBufferSource) {
        val n = PortalGun.outward(be)
        val origin = Vec3.atLowerCornerOf(be.blockPos)
        val o = be.portalBox.move(origin.reverse())
        val c = if (be.gunColor == PortalGun.BLACK) GUN_BLACK else GUN_RED

        val [a1, a2] = Direction.Axis.entries.filter { it != n.axis }.let { it[0] to it[1] }
        val plane = o.center.get(n.axis)
        val step = n.axisDirection.step.toDouble()
        val depth = minOf(plane + step * 0.004, plane + step * 0.012) to maxOf(plane + step * 0.004, plane + step * 0.012)

        fun box(r1: Pair<Double, Double>, r2: Pair<Double, Double>): AABB {
            val r = mapOf(a1 to r1, a2 to r2, n.axis to depth)
            (val first, val second) = r.getValue(Direction.Axis.X)
            (val first1 = first, val second1 = second) = r.getValue(Direction.Axis.Y)
            (val first2 = first, val second2 = second) = r.getValue(Direction.Axis.Z)
            return AABB(first, first1, first2, second, second1, second2)
        }

        val t = RIM_WIDTH
        val min1 = o.min(a1); val max1 = o.max(a1)
        val min2 = o.min(a2); val max2 = o.max(a2)
        for (b in listOf(
            box(min1 - t to max1 + t, min2 - t to min2),
            box(min1 - t to max1 + t, max2 to max2 + t),
            box(min1 - t to min1, min2 to max2),
            box(max1 to max1 + t, min2 to max2),
        )) {
            DebugRenderer.renderFilledBox(poseStack, buffers, b, c.r, c.g, c.b, 1f)
        }

        if (be.linkedPos == null) {
            DebugRenderer.renderFilledBox(poseStack, buffers, box(min1 to max1, min2 to max2), c.r, c.g, c.b, 0.45f)
        }
    }

    private fun partnerOutline(
        poseStack: PoseStack, lines: VertexConsumer, other: PortalControllerBlockEntity, origin: Vec3,
        r: Float, g: Float, b: Float, be: PortalControllerBlockEntity
    ) {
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