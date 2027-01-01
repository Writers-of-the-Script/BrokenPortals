package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.vertex.PoseStack
import dev.dominiklol.brokenportals.api.PortalRotation
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.builder.PortalBuildMath
import dev.dominiklol.brokenportals.impl.builder.PortalBuildMath.Edit
import dev.dominiklol.brokenportals.impl.builder.PortalBuildMath.Handle
import dev.dominiklol.brokenportals.impl.builder.PortalBuildMath.Kind
import dev.dominiklol.brokenportals.impl.builder.PortalBuildMath.Pose
import dev.dominiklol.brokenportals.impl.builder.PortalBuildMath.Rect
import dev.dominiklol.brokenportals.impl.builder.PortalBuildRequest
import dev.dominiklol.brokenportals.impl.builder.PortalBuildRequest.Action
import dev.dominiklol.brokenportals.impl.builder.PortalBuildServer
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderGrab
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderMode
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderSpace
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderState
import dev.dominiklol.brokenportals.impl.client.block.PortalControllerBER
import dev.dominiklol.brokenportals.impl.client.gui.PortalBuildScreen
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.registry.BPItems
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.dsl.MC
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import org.lwjgl.glfw.GLFW
import org.lwjgl.opengl.GL11
import java.util.Locale
import java.util.Optional
import kotlin.math.floor

@SideOnly(Side.CLIENT)
internal object PortalBuildClient {
    private const val REACH = 32.0
    private const val AIR_DISTANCE = 4.0
    private const val HOLE_REACH = 12.0
    private const val SHOW_RANGE = 64.0

    private class Draft(
        val level: ClientLevel, val host: BlockPos, val point: Vec3, val face: Direction,
        val onSurface: Boolean, val horizontal: Direction,
    )

    private class Drag(val handle: Handle, val from: Vec3, val eye: Vec3, val look: Vec3, var moved: Boolean = false)

    private sealed interface Target {
        class Hole(val space: PortalBuilderSpace, val rect: Rect, val mounted: Boolean, val problem: String?) : Target
        class Ghost(val space: PortalBuilderSpace, val rect: Rect, val mounted: Boolean, val problem: String?) : Target
        class Corner(
            val space: PortalBuilderSpace, val host: BlockPos, val point: Vec3, val face: Direction, val onSurface: Boolean,
        ) : Target
        class Stretch(
            val space: PortalBuilderSpace, val stretch: PortalBuildMath.Stretch, val mounted: Boolean, val problem: String?,
        ) : Target
        class Existing(val portal: PortalControllerBlockEntity) : Target
        class Grip(val portal: PortalControllerBlockEntity, val handle: Handle) : Target
    }

    private class Color(val r: Float, val g: Float, val b: Float, val a: Float = 1f)

    private val ENTRANCE = Color(0.3f, 0.6f, 1f)
    private val EXIT = Color(1f, 0.6f, 0.15f)
    private val BAD = Color(1f, 0.25f, 0.25f)
    private val PLAIN = Color(0.8f, 0.8f, 0.8f)
    private val MIRROR = Color(0.4f, 1f, 1f)
    private val LINK = Color(0.4f, 1f, 0.5f)
    private val HOT = Color(1f, 1f, 0.4f)

    var grid = PortalBuilderGrab.Snap.HALF
    var fillHoles = false

    private var draft: Draft? = null
    private var turn = 0
    private var picked: PortalControllerBlockEntity? = null
    private var drag: Drag? = null
    private var target: Target? = null
    private var waiting: PortalBuilderState.Selection? = null
    private var resizeAsked: BlockPos? = null
    private var gridScroll = 0.0
    private var undoHeld = false

    private val holes = HashMap<Triple<BlockPos, Direction, Boolean>, Optional<PortalBuildMath.Opening>>()
    private var holesTick = 0L

    fun active(): Boolean {
        val player = MC.player ?: return false
        val stack = player.mainHandItem
        return player.isCreative && stack.`is`(BPItems.LINKER) && PortalBuilderState.mode(stack) == PortalBuilderMode.BUILD
    }

    fun picked(): PortalControllerBlockEntity? {
        val portal = picked ?: return null
        val level = MC.level

        val now = level?.takeIf { it === portal.level }?.getBlockEntity(portal.blockPos) as? PortalControllerBlockEntity
        picked = now
        return now
    }

    private fun pending() = waiting

    private fun readPending() {
        val pair = if (active()) MC.player?.let { PortalBuilderState.pair(it.mainHandItem) } else null
        val level = MC.level
        val loaded = if (pair == null || level == null || pair.dim != level.dimension().location().toString()) null
        else level.getBlockEntity(pair.pos) as? PortalControllerBlockEntity
        waiting = pair?.copy(size = loaded?.shape?.let { (val width, val height) ->
            PortalBuilderState.OpeningSize(
                width,
                height
            ) } ?: pair.size)
    }

    fun tick() {
        val level = MC.level
        readPending()
        if (!active() || MC.screen != null) {
            drag = null
            target = null
            if (level == null || MC.screen == null) draft = null
        }
        if (draft?.level !== level) draft = null
        if (level == null) picked = null
        if (drag != null && !MC.options.keyUse.isDown) release()
        undoKeys()
    }

    private fun undoKeys() {
        val player = MC.player
        if (player == null || MC.screen != null || !player.isCreative || !player.mainHandItem.`is`(BPItems.LINKER) || !Screen.hasControlDown()) {
            undoHeld = false
            return
        }
        val undo = letterDown("z")
        val redo = letterDown("y")
        if ((undo || redo) && !undoHeld) if (undo) undo() else redo()
        undoHeld = undo || redo
    }

    private fun letterDown(letter: String): Boolean = (GLFW.GLFW_KEY_A..GLFW.GLFW_KEY_Z).any {
        InputConstants.isKeyDown(MC.window.window, it) && GLFW.glfwGetKeyName(it, 0)?.lowercase(Locale.ROOT) == letter
    }

    fun undo() {
        reset()
        send(PortalBuildRequest(Action.UNDO.ordinal))
    }

    fun redo() {
        reset()
        send(PortalBuildRequest(Action.REDO.ordinal))
    }

    private fun reset() {
        draft = null
        drag = null
        turn = 0
        resizeAsked = null
    }

    fun cancel() {
        resizeAsked = null
        when {
            drag != null -> drag = null
            draft != null -> {
                draft = null
                turn = 0
            }
            pending() != null -> send(PortalBuildRequest(Action.FINISH.ordinal))
            else -> picked = null
        }
    }

    fun openMenu() {
        drag = null
        draft = null
        MC.setScreen(PortalBuildScreen(picked()))
    }

    fun scroll(vertical: Double): Boolean {
        if (Screen.hasControlDown()) {
            gridScroll += vertical
            val steps = gridScroll.toInt()
            if (steps != 0) {
                grid = grid.cycle(steps)
                gridScroll -= steps
            }
            return true
        }
        gridScroll = 0.0
        if (draft == null && pending() == null) return false
        turn = Math.floorMod(turn + if (vertical > 0) 1 else -1, 3)
        return true
    }

    fun request(action: Action, portal: PortalControllerBlockEntity) =
        send(PortalBuildRequest(action.ordinal, portal.blockPos.asLong()))

    fun click() {
        val player = MC.player ?: return
        if (drag != null) return

        val now = target ?: return
        if (now !is Target.Existing) resizeAsked = null

        if (pending() == null && picked() != null && (now is Target.Corner || now is Target.Hole)) {
            picked = null
            return
        }

        when (now) {
            is Target.Hole -> if (now.problem == null) create(now.rect, now.mounted)
            is Target.Ghost -> if (now.problem == null) create(now.rect, now.mounted)

            is Target.Corner -> {
                turn = 0
                draft = Draft(MC.level ?: return, now.host, now.point, now.face, now.onSurface, now.space.horizontal(player))
            }

            is Target.Stretch -> now.stretch.rect?.let { if (now.problem == null) create(it, now.mounted) }

            is Target.Existing -> {
                val first = pending()
                if (first == null) {
                    picked = now.portal
                    return
                }
                val size = PortalApi.fixedShape(now.portal)
                val other = first.size
                val differs = other != null && size != null && !other.matches(size)
                if (differs && resizeAsked != now.portal.blockPos) {
                    resizeAsked = now.portal.blockPos
                    return
                }
                send(PortalBuildRequest(Action.LINK.ordinal, first.pos.asLong(), now.portal.blockPos.asLong(), flag = differs))
                resizeAsked = null
            }

            is Target.Grip -> {
                val eye = player.eyePosition
                val look = player.lookAngle
                val from = PortalBuildMath.grip(now.handle, pose(now.portal), eye, look) ?: return
                drag = Drag(now.handle, from, eye, look)
            }
        }
    }

    private fun create(rect: Rect, mounted: Boolean) {
        val c = rect.center
        send(PortalBuildRequest(
            Action.CREATE.ordinal, other = if (mounted) 1L else 0L,
            front = rect.front.get3DDataValue(), top = rect.top.get3DDataValue(), flag = pending() != null,
            values = listOf(c.x, c.y, c.z, rect.width, rect.height),
        ))
        draft = null
        turn = 0
        target = null
    }

    private fun release() {
        val player = MC.player
        val portal = picked()
        val edit = if (player == null || portal == null) null else edit(portal, player.eyePosition, player.lookAngle)
        val handle = drag?.handle
        drag = null
        if (edit == null || portal == null || handle == null) return
        if (!edit.moves && !edit.turns && edit.width == size(portal).width && edit.height == size(portal).height) return
        send(PortalBuildRequest(
            Action.EDIT.ordinal, portal.blockPos.asLong(), flag = handle.kind == Kind.RESIZE,
            values = listOf(edit.right, edit.up, edit.front, edit.width, edit.height, edit.yaw, edit.pitch, edit.roll),
        ))
    }

    private fun send(request: PortalBuildRequest) = PacketSender.sendToServer(BPPackets.PORTAL_BUILD_PACKET.of(request))

    private fun find(level: ClientLevel, player: LocalPlayer, eye: Vec3, look: Vec3): Target? {
        val hit = level.clip(ClipContext(
            eye, eye.add(look.scale(REACH)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player,
        ))
        val space = if (hit.type == HitResult.Type.BLOCK) PortalBuilderSpace.at(level, hit.blockPos) else null

        val hitWorld = space?.worldPoint(hit.location)
        val distance = hitWorld?.distanceTo(eye) ?: REACH

        draft?.let { return stretch(level, it, eye, look, hitWorld) }

        val pending = pending()
        val portal = picked()
        if (pending == null && portal != null && editable(portal)) {
            PortalBuildMath.pick(pose(portal), eye, look)?.let { return Target.Grip(portal, it) }
        }
        existing(level, eye, look, distance)?.let { if (pending == null || pending.pos != it.blockPos) return Target.Existing(it) }

        val size = pending?.size
        if (fillHoles && !Screen.hasControlDown()) hole(level, player, eye, look, distance, size)?.let { return it }

        if (hitWorld == null) {
            val world = PortalBuilderSpace.world(player)
            val point = PortalBuildMath.airPoint(eye.add(look.scale(AIR_DISTANCE)), grid.step)
            val face = world.horizontal(player).opposite
            if (pending != null) return ghost(level, player, world, eye, point, face, false, pending)
            return Target.Corner(world, BlockPos.containing(point), point, face, false)
        }
        val point = PortalBuildMath.surfacePoint(hit.location, hit.direction, grid.step)
        if (pending != null) return ghost(level, player, space, eye, point, hit.direction, true, pending)
        return Target.Corner(space, hit.blockPos, point, hit.direction, true)
    }

    private fun stretch(level: ClientLevel, draft: Draft, eye: Vec3, look: Vec3, hitWorld: Vec3?): Target? {
        val space = PortalBuilderSpace.at(level, draft.host) ?: return null
        val from = space.point(eye)

        val front = PortalBuildMath.front(draft.face, draft.horizontal, turn, from, draft.point)
        val aim = PortalBuildMath.aim(from, space.vector(look), draft.point, front, hitWorld?.let(space::point)) ?: return null
        val stretch = PortalBuildMath.stretch(draft.point, aim, front, PortalBuildMath.top(front, draft.horizontal), grid.step)

        val rect = stretch.rect

        val problem = when {
            rect != null -> blocked(level, rect)
            maxOf(stretch.width, stretch.height) > PortalBuildMath.MAX_SIZE -> "Too big, at most 64 × 64"
            stretch.height < PortalBuildMath.MIN_SIZE && stretch.width >= PortalBuildMath.MIN_SIZE -> "Aim higher or lower to give it a height"
            stretch.width < PortalBuildMath.MIN_SIZE && stretch.height >= PortalBuildMath.MIN_SIZE -> "Aim further left or right to give it a width"
            else -> "Aim at the opposite corner"
        }
        return Target.Stretch(space, stretch, draft.onSurface && front == draft.face, problem)
    }

    private fun ghost(
        level: ClientLevel, player: LocalPlayer, space: PortalBuilderSpace, eye: Vec3, point: Vec3, face: Direction,
        onSurface: Boolean, pending: PortalBuilderState.Selection,
    ): Target? {
        (val width, val height) = pending.size ?: return null
        val horizontal = space.horizontal(player)
        val front = PortalBuildMath.front(face, horizontal, turn, space.point(eye), point)
        val rect = PortalBuildMath.ghost(
            point, face, onSurface, front, PortalBuildMath.top(front, horizontal), width, height, grid.step,
        ) { solid(level, it) }
        return Target.Ghost(space, rect, onSurface && front == face, blocked(level, rect))
    }

    private fun solid(level: ClientLevel, point: Vec3): Boolean {
        val pos = BlockPos.containing(point)
        val shape = level.getBlockState(pos).getCollisionShape(level, pos)
        return !shape.isEmpty && shape.bounds().move(pos).contains(point)
    }

    private fun blocked(level: ClientLevel, rect: Rect): String? =
        if (PortalBuildMath.anchor(rect) { PortalBuildServer.canAnchor(level, it) } == null) "No free block here to hold the portal" else null

    private fun existing(level: ClientLevel, eye: Vec3, look: Vec3, reach: Double): PortalControllerBlockEntity? {
        var best: PortalControllerBlockEntity? = null
        var bestDistance = reach + 0.025
        for (portal in ClientPortalRegistry.snapshot(level)) {
            if (portal.isRemoved || portal.isGunPortal) continue

            val whole = portal.isInfinite || !portal.hasOpenAperture
            val plane = if (whole) null else PortalBuilderGrab.intersection(portal.portalPlane, eye, look, bestDistance)

            val controller = PortalBuilderSpace.at(level, portal.blockPos)?.let { space ->
                val from = space.point(eye)
                val box = if (whole) AABB(portal.blockPos) else PortalControllerBER.SIMPLE_BOX.move(portal.blockPos)
                box.clip(from, from.add(space.vector(look).scale(REACH))).map { it.distanceTo(from) }.orElse(null)
            }

            val distance = listOfNotNull(plane, controller).minOrNull() ?: continue

            if (distance <= bestDistance) {
                best = portal
                bestDistance = distance
            }
        }
        return best
    }

    private fun hole(level: ClientLevel, player: LocalPlayer, eye: Vec3, look: Vec3, reach: Double,
                     size: PortalBuilderState.OpeningSize?,
    ): Target.Hole? {
        if (level.gameTime - holesTick !in 0L..4L) {
            holes.clear()
            holesTick = level.gameTime
        }

        val space = PortalBuilderSpace.world(player)
        val horizontal = space.horizontal(player)

        val fronts = Direction.entries.filter { look.dot(PortalBuildMath.vec(it)) < -0.2 }
            .sortedBy { look.dot(PortalBuildMath.vec(it)) }
        val cells = LinkedHashSet<BlockPos>()
        val end = minOf(reach, HOLE_REACH)
        for (i in 4..(end * 4).toInt()) {
            cells += BlockPos.containing(eye.add(look.scale(i * 0.25)))
        }

        fun search(cells: Iterable<BlockPos>, anywhere: Boolean): Target.Hole? {
            for (cell in cells) for (front in fronts) {
                (val rect1 = rect, val mounted) = holes.getOrPut(Triple(cell, front, anywhere)) {
                    Optional.ofNullable(PortalBuildMath.hole(cell, front, PortalBuildMath.top(front, horizontal), anywhere) {
                        level.isInWorldBounds(it) && level.isLoaded(it) && level.getBlockState(it).canBeReplaced()
                    })
                }.orElse(null) ?: continue
                val rect = fitting(rect1, size) ?: continue
                return Target.Hole(space, rect, mounted, blocked(level, rect))
            }
            return null
        }

        return search(cells, false) ?: search(cells.toList().asReversed(), true)
    }

    private fun fitting(rect: Rect, size: PortalBuilderState.OpeningSize?): Rect? = when {
        size == null || (rect.width == size.width && rect.height == size.height) -> rect
        rect.front.axis == Direction.Axis.Y && rect.width == size.height && rect.height == size.width ->
            rect.copy(top = rect.top.clockWise, width = size.width, height = size.height)
        else -> null
    }

    private fun editable(portal: PortalControllerBlockEntity) =
        PortalBuilderGrab.canMove(portal) && portal.linkMode == PortalLinkMode.PAIR && portal.hasFixedShape

    private fun size(portal: PortalControllerBlockEntity) =
        portal.shape?.let { (val width, val height) -> PortalBuilderState.OpeningSize(width, height) } ?: PortalBuilderState.OpeningSize(1.0, 1.0)

    private fun pose(portal: PortalControllerBlockEntity, edit: Edit? = null): Pose {
        val o = portal.orientation
        val plane = portal.portalPlane
        val old = portal.obbRotation
        val turned = edit?.turns == true
        val rotation = if (!turned) old else PortalRotation(
            old.pitch + edit.pitch.toFloat(), old.yaw + edit.yaw.toFloat(), old.roll + edit.roll.toFloat()
        )
        val frame = rotation.frame(o)
        val upright = plane.frame == null && rotation.pitch == 0f && rotation.yaw == 0f &&
            (portal.interpolateGeometry || PortalRouteClient.partner(portal)?.interpolateGeometry == true)

        fun axis(v: Vec3) = if (turned && !upright) portal.worldVector(frame.vector(v)) else plane.frame?.vector(v) ?: v

        (val width, val height) = size(portal)
        val right = PortalBuildMath.vec(o.right)
        val pose = Pose(
            plane.center, axis(right), axis(PortalBuildMath.vec(o.top)), axis(PortalBuildMath.vec(o.front)),
            portal.worldVector(PortalBuildMath.vec(o.top)),
            portal.worldVector(PortalRotation(yaw = rotation.yaw).frame(o).vector(right)),
            width, height,
        )
        if (edit == null) return pose
        return pose.copy(center = pose.at(edit.right, edit.up, edit.front), width = edit.width, height = edit.height)
    }

    private fun edit(portal: PortalControllerBlockEntity, eye: Vec3, look: Vec3): Edit? {
        val drag = drag ?: return null

        if (!drag.moved && look.dot(drag.look) > 0.9999 && eye.distanceTo(drag.eye) < 0.05) return null
        drag.moved = true
        val pose = pose(portal)
        val to = PortalBuildMath.grip(drag.handle, pose, eye, look) ?: return null
        val rotation = portal.obbRotation
        val turned = portal.rotateAperture && rotation != PortalRotation()
        val origin = if (turned) Vec3.ZERO else {
            val center = PortalBuilderSpace.at(portal.level ?: return null, portal.blockPos)?.point(pose.center) ?: return null
            portal.orientation.matrix.transpose().transform(center)
        }
        val free = MC.options.keyShift.isDown
        val angle = when (drag.handle.kind) {
            Kind.YAW -> rotation.yaw
            Kind.PITCH -> rotation.pitch
            else -> rotation.roll
        }
        return PortalBuildMath.drag(
            drag.handle, pose, drag.from, to, origin, if (free) 0.0 else grid.step, angle.toDouble(), if (free) 1.0 else 15.0,
        )
    }

    private class Canvas(val cam: Vec3) {
        val lines = ArrayList<Triple<Vec3, Vec3, Color>>()
        val quads = ArrayList<Pair<List<Vec3>, Color>>()
        private val rims = ArrayList<Pair<List<Vec3>, Color>>()
        private val marks = ArrayList<Pair<List<Vec3>, Color>>()

        private fun near(p: Vec3) = p.subtract(cam).scale(0.995)

        fun line(a: Vec3, b: Vec3, color: Color) {
            if (a.distanceTo(b) > 1.0e-4) lines += Triple(near(a), near(b), color)
        }

        fun loop(points: List<Vec3>, color: Color) {
            for (i in points.indices) line(points[i], points[(i + 1) % points.size], color)
        }

        fun fill(points: List<Vec3>, color: Color, alpha: Float) {
            quads += points.map(::near) to Color(color.r, color.g, color.b, alpha)
        }

        fun mark(p: Vec3, left: Vec3, up: Vec3, size: Double, diamond: Boolean, color: Color) {
            fun shape(s: Double): List<Vec3> {
                val l = left.scale(s)
                val u = up.scale(s)
                val points = if (diamond) listOf(p.add(u), p.add(l), p.subtract(u), p.subtract(l))
                else listOf(p.add(l).add(u), p.add(l).subtract(u), p.subtract(l).subtract(u), p.subtract(l).add(u))
                return points.map(::near)
            }
            rims += shape(size * 1.4) to Color(0f, 0f, 0f, 0.85f)
            marks += shape(size) to color
        }

        fun arrow(a: Vec3, b: Vec3, color: Color) {
            line(a, b, color)
            val back = a.subtract(b).normalize()
            val side = back.cross(if (kotlin.math.abs(back.y) < 0.9) Vec3(0.0, 1.0, 0.0) else Vec3(1.0, 0.0, 0.0)).normalize()
            for (s in listOf(side, side.scale(-1.0))) line(b, b.add(back.scale(0.25)).add(s.scale(0.12)), color)
        }

        fun flush(poseStack: PoseStack, buffers: MultiBufferSource.BufferSource) {
            val pose = poseStack.last()
            fun f(d: Double) = d.toFloat()
            fun draw(list: List<Pair<List<Vec3>, Color>>) {
                if (list.isEmpty()) return
                val out = buffers.getBuffer(RenderType.debugQuads())
                for ([points, c] in list) for (p in points) out.addVertex(pose, f(p.x), f(p.y), f(p.z)).setColor(c.r, c.g, c.b, c.a)
                buffers.endBatch(RenderType.debugQuads())
            }

            draw(quads)

            if (lines.isNotEmpty()) {
                val out = buffers.getBuffer(RenderType.lines())

                for ((val a = first, val b = second, val c = third) in lines) {
                    val n = b.subtract(a).normalize()
                    for (p in listOf(a, b)) out.addVertex(pose, f(p.x), f(p.y), f(p.z)).setColor(c.r, c.g, c.b, c.a)
                        .setNormal(pose, f(n.x), f(n.y), f(n.z))
                }

                buffers.endBatch(RenderType.lines())
            }

            if (marks.isEmpty()) return

            GL11.glDepthRange(0.0, 0.0)

            try {
                draw(rims)
                draw(marks)
            } finally {
                GL11.glDepthRange(0.0, 1.0)
            }
        }
    }

    fun render(poseStack: PoseStack, buffers: MultiBufferSource.BufferSource) {
        if (PortalRenderer.isRenderingPortal()) return
        val level = MC.level ?: return
        val player = MC.player ?: return
        val camera = MC.gameRenderer.mainCamera
        val partialTick = camera.partialTickTime
        val eye = player.getEyePosition(partialTick)
        val look = player.getViewVector(partialTick)
        readPending()
        val now = if (drag == null) find(level, player, eye, look) else null
        target = now

        val canvas = Canvas(camera.position)
        val color = if (pending() == null) ENTRANCE else EXIT
        outlines(level, canvas, now)
        picked()?.let { selected(canvas, it, eye, look, (now as? Target.Grip)?.handle) }

        fun rect(space: PortalBuilderSpace, rect: Rect, problem: String?) {
            val points = rect.corners().map(space::worldPoint)
            val c = if (problem == null) color else BAD

            canvas.fill(points, c, 0.25f)
            canvas.loop(points, c)

            val middle = space.worldPoint(rect.center)

            canvas.arrow(middle, space.worldPoint(rect.center.add(rect.normal.scale(0.6))), c)
        }

        when (now) {
            is Target.Hole -> rect(now.space, now.rect, now.problem)
            is Target.Ghost -> rect(now.space, now.rect, now.problem)
            is Target.Corner -> corner(canvas, now, color)

            is Target.Stretch -> {
                now.stretch.rect?.let { rect(now.space, it, now.problem) }
                val start = draft?.point
                for (p in listOfNotNull(start, now.stretch.end)) cross(canvas, now.space, p, HOT)
                if (now.stretch.rect == null && start != null)
                    canvas.line(now.space.worldPoint(start), now.space.worldPoint(now.stretch.end), color)
            }

            else -> Unit
        }
        canvas.flush(poseStack, buffers)
    }

    private fun cross(canvas: Canvas, space: PortalBuilderSpace, p: Vec3, color: Color) {
        val size = 0.012 * canvas.cam.distanceTo(space.worldPoint(p)) + 0.03

        for (d in listOf(Vec3(size, 0.0, 0.0), Vec3(0.0, size, 0.0), Vec3(0.0, 0.0, size)))
            canvas.line(space.worldPoint(p.subtract(d)), space.worldPoint(p.add(d)), color)
    }

    private fun corner(canvas: Canvas, corner: Target.Corner, color: Color) {
        val space = corner.space
        val p = corner.point

        cross(canvas, space, p, HOT)
        val step = grid.step

        if (!corner.onSurface || step <= 0.0) return

        val axes = Direction.Axis.entries.filter { it != corner.face.axis }
        val size = maxOf(step * 2, 0.5)

        val count = (size / step).toInt()
        val faint = Color(color.r, color.g, color.b, 0.45f)

        fun d(axis: Direction.Axis, v: Double) = PortalBuildMath.vec(Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE)).scale(v)

        for ([a, b] in listOf(axes[0] to axes[1], axes[1] to axes[0])) for (i in -count..count) {
            val middle = p.add(d(a, i * step))
            canvas.line(space.worldPoint(middle.add(d(b, -size))), space.worldPoint(middle.add(d(b, size))), faint)
        }

        val level = MC.level ?: return
        val base = Vec3.atLowerCornerOf(corner.host)
        val outline = Color(0f, 0f, 0f, 0.8f)

        fun top(x: Double, y: Double, z: Double) =
            space.worldPoint(base.add(Vec3(x, y, z))).lerp(canvas.cam, 0.002)

        level.getBlockState(corner.host).getShape(level, corner.host).forAllEdges { x1, y1, z1, x2, y2, z2 ->
            canvas.line(top(x1, y1, z1), top(x2, y2, z2), outline)
        }
    }

    private fun corners(pose: Pose): List<Vec3> {
        val r = pose.width / 2
        val u = pose.height / 2
        return listOf(pose.at(-r, -u), pose.at(r, -u), pose.at(r, u), pose.at(-r, u))
    }

    private fun colorOf(portal: PortalControllerBlockEntity): Color {
        if (portal.mirror) return MIRROR
        val other = portal.linkedPos ?: return if (pending()?.pos == portal.blockPos) ENTRANCE else PLAIN

        return if (portal.blockPos.asLong() <= other.asLong()) ENTRANCE else EXIT
    }

    fun markerColor(portal: PortalControllerBlockEntity): FloatArray {
        val hovered = (target as? Target.Existing)?.portal === portal
        val color = if (hovered || portal === picked) HOT else colorOf(portal)
        return floatArrayOf(color.r, color.g, color.b)
    }

    private fun outlines(level: ClientLevel, canvas: Canvas, now: Target?) {
        val hovered = (now as? Target.Existing)?.portal
        for (portal in ClientPortalRegistry.snapshot(level)) {
            if (portal.isRemoved || portal.isGunPortal) continue
            if (portal.isInfinite || !portal.hasOpenAperture) {
                val space = PortalBuilderSpace.at(level, portal.blockPos) ?: continue
                val p = Vec3.atCenterOf(portal.blockPos)
                if (space.worldPoint(p).distanceTo(canvas.cam) < SHOW_RANGE) cross(canvas, space, p, if (portal === hovered) HOT else colorOf(portal))
                continue
            }
            val plane = portal.portalPlane
            if (plane.closestOnPlane(canvas.cam).distanceTo(canvas.cam) > SHOW_RANGE) continue
            if (portal === picked) continue
            canvas.loop(plane.corners, if (portal === hovered) HOT else colorOf(portal))
            if (portal === hovered) link(level, canvas, portal)
        }
    }

    private fun link(level: ClientLevel, canvas: Canvas, portal: PortalControllerBlockEntity) {
        if (portal.isCrossDimension) return

        val other = portal.linkedPos?.let { level.getBlockEntity(it) } as? PortalControllerBlockEntity ?: return
        val a = portal.portalPlane.center
        val b = other.portalPlane.center

        if (!other.exitOnly && portal.exitOnly) canvas.arrow(b, a, LINK)

        else if (other.exitOnly) canvas.arrow(a, b, LINK)
        else canvas.line(a, b, LINK)
    }

    private fun selected(canvas: Canvas, portal: PortalControllerBlockEntity, eye: Vec3, look: Vec3, hot: Handle?) {
        val level = MC.level ?: return

        link(level, canvas, portal)

        if (!editable(portal)) {
            if (!portal.isInfinite) canvas.loop(portal.portalPlane.corners, HOT)
            return
        }

        val active = drag?.handle ?: hot
        val pose = pose(portal, edit(portal, eye, look))
        canvas.loop(corners(pose), HOT)

        if (drag != null) canvas.fill(corners(pose), HOT, 0.15f)
        if (pending() != null) return

        val shown = PortalBuildMath.handles(pose, eye)
        val arrow = Handle(Kind.PUSH)

        if (arrow in shown) canvas.line(pose.center, arrow.point(pose), PLAIN)
        val rings = listOf(LINK, ENTRANCE, BAD)

        for ([i, handle] in PortalBuildMath.RINGS.withIndex()) {
            val c = rings[i]
            canvas.loop(PortalBuildMath.ring(pose.center, handle.axis(pose), pose.ringRadius),
                if (handle == active) HOT else Color(c.r, c.g, c.b, 0.5f))
        }

        val camera = MC.gameRenderer.mainCamera
        val left = camera.leftVector.let { Vec3(it.x().toDouble(), it.y().toDouble(), it.z().toDouble()) }
        val up = camera.upVector.let { Vec3(it.x().toDouble(), it.y().toDouble(), it.z().toDouble()) }

        for (handle in shown) {
            val p = handle.point(pose)
            val middle = handle.kind == Kind.MOVE
            val size = (0.011 * p.distanceTo(canvas.cam) + 0.015) * if (middle) 2.0 else 1.0
            canvas.mark(p, left, up, size, middle, if (handle == active) HOT else if (middle) EXIT else Color(1f, 1f, 1f))
        }
    }

    private fun number(v: Double): String {
        val r = floor(v * 1000 + 0.5) / 1000
        return if (r == floor(r)) r.toLong().toString() else r.toString()
    }

    fun renderGuide(graphics: GuiGraphics) {
        val player = MC.player ?: return
        val pending = pending()
        val now = target
        val gridText = "Ctrl + scroll: grid ${grid.label}"
        var bad = false

        fun placing(size: String, problem: String?, good: String): String {
            bad = problem != null
            return problem ?: "$size · $good"
        }

        val main: String
        val controls: String
        val portal = picked()
        val held = drag

        if (held != null && portal != null) {
            val edit = edit(portal, player.eyePosition, player.lookAngle)

            main = when (held.handle.kind) {
                Kind.RESIZE -> edit?.let { (val width, val height) -> "Size ${number(width)} × ${number(height)}" } ?: "Drag to resize"

                Kind.MOVE, Kind.PUSH -> "Drag to move"

                else -> edit?.let { (val yaw, val pitch, val roll) -> "Turned by ${number(yaw + pitch + roll)}°" } ?: "Drag to turn"
            }

            controls = "Release: apply · Shift: without grid · Left-click: cancel"
        } else if (draft != null) {
            val s = now as? Target.Stretch
            main = if (s == null) "Aim at the opposite corner"

            else placing("${number(s.stretch.width)} × ${number(s.stretch.height)}", s.problem, if (s.mounted) "On the surface" else "Free-standing")
            controls = "Scroll: turn · $gridText · Left-click: cancel"
        } else if (pending != null) {
            main = when (now) {

                is Target.Existing -> {
                    val size = pending.size
                    if (resizeAsked == now.portal.blockPos && size != null) "Sizes differ. Click again to make this one ${size.label()}"
                    else "Click to link to this portal"
                }

                is Target.Hole -> placing("Exit", now.problem, "Click to fill this opening")

                is Target.Ghost -> placing("Exit", now.problem, "Click to place it, or click another portal to link it")

                else -> "Choose where the portal leads"
            }

            controls = if (now is Target.Hole) "Hold Ctrl: ignore the opening · Left-click: keep it single"
            else "Scroll: turn · $gridText · Left-click: keep it single"

        } else if (portal != null) {
            main = when ((now as? Target.Grip)?.handle?.kind) {
                Kind.RESIZE -> "Hold and drag to resize"

                Kind.MOVE -> "Hold and drag to move"

                Kind.PUSH -> "Hold and drag to push or pull"

                Kind.YAW, Kind.PITCH, Kind.ROLL -> "Hold and drag to turn"

                null -> if (editable(portal)) "Portal selected · Drag a handle" else "Portal selected · Its shape is set in the advanced editor"
            }

            controls = "Shift + right-click: link, side, remove… · Left-click: deselect"
        } else {

            main = when (now) {
                is Target.Hole -> placing("${number(now.rect.width)} × ${number(now.rect.height)}", now.problem, "Click to fill this opening")
                is Target.Existing -> "Click to select this portal"
                else -> "Click the first corner of a new portal"
            }

            controls = if (now is Target.Hole) "Hold Ctrl: place a corner instead · Shift + right-click: menu"

            else "$gridText · Shift + right-click: menu · Ctrl + Z: undo"
        }

        val font = MC.font
        val width = (graphics.guiWidth() - 12).coerceAtLeast(0)

        val x = graphics.guiWidth() / 2
        val y = (graphics.guiHeight() - 94).coerceAtLeast(4)

        graphics.drawCenteredString(font, font.plainSubstrByWidth(main, width), x, y, if (bad) 0xFFB36B else 0xFFFFFF)
        graphics.drawCenteredString(font, font.plainSubstrByWidth(controls, width), x, y + 11, 0xB0B0B0)
    }
}
