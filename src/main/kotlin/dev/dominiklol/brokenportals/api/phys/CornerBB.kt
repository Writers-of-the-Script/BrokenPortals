package dev.dominiklol.brokenportals.api.phys

import net.minecraft.core.BlockPos
import net.minecraft.core.Vec3i
import net.minecraft.world.level.levelgen.structure.BoundingBox
import net.minecraft.world.phys.AABB
import net.thebrokenscript.brokencore.api.dsl.max
import net.thebrokenscript.brokencore.api.dsl.min
import kotlin.math.max
import kotlin.math.min

/**
 * A bounding box based on two corners.
 */
class CornerBB(a: Vec3i, b: Vec3i) {
    var a = BlockPos(a.max(b))
    var b = BlockPos(a.min(b))

    val aabb: AABB get() = AABB.of(BoundingBox.fromCorners(a, b))

    fun expand(to: Vec3i) {
        a = BlockPos(max(a.x, to.x), max(a.y, to.y), max(a.z, to.z))
        b = BlockPos(min(b.x, to.x), min(b.y, to.y), min(b.z, to.z))
    }

    fun set(a: Vec3i, b: Vec3i) {
        this.a = BlockPos(a)
        this.b = BlockPos(b)
    }
}
