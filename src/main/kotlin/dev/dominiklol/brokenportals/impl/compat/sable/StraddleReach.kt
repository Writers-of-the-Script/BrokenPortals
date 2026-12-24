package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.sublevel.SubLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

object StraddleReach {
    @JvmStatic
    fun canInteractWithBlock(player: Player, pos: BlockPos, slop: Double): Boolean {
        val sub = ship(player, pos) ?: return false
        val range = player.blockInteractionRange() + slop
        return anyImageWithin(player, sub, AABB(pos), range)
    }

    @JvmStatic
    fun canInteractWithEntity(player: Player, box: AABB, slop: Double): Boolean {
        val sub = ship(player, BlockPos.containing(box.center)) ?: return false
        val range = player.entityInteractionRange() + slop
        return anyImageWithin(player, sub, box, range)
    }

    private fun ship(player: Player, pos: BlockPos): SubLevel? {
        val sub = SableCompanion.INSTANCE.getContaining(player.level(), pos) as? SubLevel ?: return null
        return if (StraddleImages.imagesOf(sub).isNullOrEmpty()) null else sub
    }

    private fun anyImageWithin(player: Player, sub: SubLevel, box: AABB, range: Double): Boolean {
        val images = StraddleImages.imagesOf(sub) ?: return false
        val eye: Vec3 = player.eyePosition
        val pose = sub.logicalPose()
        for (image in images) {
            val local = image.mapPose(pose).transformPositionInverse(eye)
            if (box.distanceToSqr(local) < range * range) return true
        }
        return false
    }
}
