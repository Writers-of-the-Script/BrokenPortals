package dev.dominiklol.brokenportals.impl.builder

import dev.dominiklol.brokenportals.api.PortalOrientation
import dev.dominiklol.brokenportals.api.PortalShape
import dev.dominiklol.brokenportals.api.surface.PortalApi
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal object PortalBuilderSelection {
    const val MAX_SIZE = 32

    data class Opening(val pos: BlockPos, val orientation: PortalOrientation, val shape: PortalShape, val backed: Boolean,
        val attached: Boolean = true) {
        val size get() = PortalBuilderState.OpeningSize(shape.width, shape.height)

        fun box(): AABB = shape.localBox(orientation).move(pos)

        fun hasEmptyAnchor(level: Level): Boolean = level.getBlockState(pos).isAir

        fun reversed(): Opening = copy(
            orientation = orientation.copy(front = orientation.front.opposite),
            shape = shape.copy(offsetRight = -shape.offsetRight, offsetFront = -shape.offsetFront),
        )
    }

    fun cell(level: Level, pos: BlockPos, face: Direction): BlockPos =
        if (level.getBlockState(pos).canBeReplaced()) pos else pos.relative(face)

    fun orientation(front: Direction, horizontal: Direction): PortalOrientation =
        PortalOrientation(front, if (front.axis == Direction.Axis.Y) horizontal else Direction.UP, false)

    fun airTarget(
        player: Player, space: PortalBuilderSpace, selected: PortalBuilderState.Selection?,
    ): Pair<BlockPos, Direction>? = airTarget(space.point(player.eyePosition), space.vector(player.lookAngle), selected)

    fun airTarget(
        eye: Vec3, look: Vec3, selected: PortalBuilderState.Selection?,
    ): Pair<BlockPos, Direction>? {
        if (selected == null) {
            val front = Direction.getNearest(look).opposite
            return BlockPos.containing(eye.add(look.scale(4.0))) to front
        }

        val front = selected.orientation.front
        val axis = front.axis
        val speed = look.get(axis)

        if (abs(speed) < 1.0e-6) return null

        val t = (Vec3.atCenterOf(selected.pos).get(axis) - eye.get(axis)) / speed

        if (t <= 0.0 || t > 32.0) return null
        return BlockPos.containing(eye.add(look.scale(t))) to front
    }

    fun rectangle(level: Level, first: BlockPos, second: BlockPos, orientation: PortalOrientation): Opening? {
        val inverse = orientation.matrix.transpose()
        val end = inverse.transform(Vec3.atLowerCornerOf(second.subtract(first)))
        if (end.z != 0.0) return null

        val minR = min(0, end.x.toInt())
        val maxR = max(0, end.x.toInt())
        val minU = min(0, end.y.toInt())
        val maxU = max(0, end.y.toInt())
        val width = maxR - minR + 1
        val height = maxU - minU + 1

        if (width > MAX_SIZE || height > MAX_SIZE) return null

        for (u in minU..maxU) for (r in minR..maxR) {
            val p = first.offset(orientation.matrix.transform(r, u, 0))
            if (!level.isInWorldBounds(p) || !level.isLoaded(p) || !level.isLoaded(p.relative(orientation.front.opposite))) return null
            if (!level.getBlockState(p).canBeReplaced()) return null
        }

        fun cell(r: Int, u: Int) = first.offset(orientation.matrix.transform(r, u, 0))
        var anchorR = minR + (width - 1) / 2
        var anchorU = minU
        var attached = PortalBuilderSpace.attached(level, cell(anchorR, anchorU))
        if (!attached) search@ for (u in minU..maxU) for (r in minR..maxR) {
            if (!level.getBlockState(cell(r, u)).isAir || !PortalBuilderSpace.attached(level, cell(r, u))) continue
            anchorR = r
            anchorU = u
            attached = true
            break@search
        }
        val pos = cell(anchorR, anchorU)

        val shape = PortalShape(
            width.toDouble(), height.toDouble(),
            offsetRight = (minR + maxR) / 2.0 - anchorR,
            offsetUp = (minU + maxU) / 2.0 - anchorU,
        )

        val depth = PortalApi.backingDepth(level, pos, orientation, shape)
        val backed = depth > 0
        val adjusted = if (backed) shape.copy(offsetFront = -0.5, thickness = depth.toDouble()) else shape
        return Opening(pos, orientation, adjusted, backed, attached)
    }

    fun detect(level: Level, seed: BlockPos, orientation: PortalOrientation): Opening? {
        val right = orientation.right
        val top = orientation.top.normal
        val steps = listOf(right, right.multiply(-1), top, top.multiply(-1))
        val seen = HashSet<BlockPos>()
        val queue = ArrayDeque<BlockPos>()

        queue.add(seed)
        seen.add(seed)

        val inverse = orientation.matrix.transpose()
        var minR = 0
        var maxR = 0
        var minU = 0
        var maxU = 0

        while (queue.isNotEmpty()) {
            val p = queue.removeFirst()
            if (!level.isInWorldBounds(p) || !level.isLoaded(p)) return null
            if (!level.getBlockState(p).canBeReplaced()) return null
            val d = inverse.transform(Vec3.atLowerCornerOf(p.subtract(seed)))
            minR = min(minR, d.x.toInt())
            maxR = max(maxR, d.x.toInt())
            minU = min(minU, d.y.toInt())
            maxU = max(maxU, d.y.toInt())
            if (maxR - minR >= MAX_SIZE || maxU - minU >= MAX_SIZE) return null
            for (step in steps) {
                val next = p.offset(step)
                if (!level.isInWorldBounds(next) || !level.isLoaded(next)) return null
                if (level.getBlockState(next).canBeReplaced() && seen.add(next)) queue.add(next)
            }
        }

        if (seen.size != (maxR - minR + 1) * (maxU - minU + 1)) return null
        val first = seed.offset(orientation.matrix.transform(minR, minU, 0))
        val last = seed.offset(orientation.matrix.transform(maxR, maxU, 0))

        return rectangle(level, first, last, orientation)
    }
}
