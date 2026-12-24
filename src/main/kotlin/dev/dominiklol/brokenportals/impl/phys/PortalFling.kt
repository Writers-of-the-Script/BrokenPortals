package dev.dominiklol.brokenportals.impl.phys

import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.api.PortalPlane

object PortalFling {
    @JvmField
    var floorExitSpeed = 0.25

    @JvmField
    var flingThreshold = 0.6

    @JvmField
    var flingDrag = 0.99

    @JvmField
    var maxFlingTicks = 60

    private var flingTicks = 0

    @JvmStatic
    fun exitVelocity(mapped: Vec3, outward: Vec3): Vec3 {
        if (outward.y <= 0.7) return mapped
        val along = mapped.dot(outward)
        return if (along >= floorExitSpeed) mapped else mapped.add(outward.scale(floorExitSpeed - along))
    }

    @JvmStatic
    fun exitVelocity(mapped: Vec3, exit: PortalPlane, side: Int): Vec3 =
        if (side == 0) mapped else exitVelocity(mapped, exit.normal.scale(side.toDouble()))

    @JvmStatic
    fun onExit(player: LocalPlayer) {
        val v = player.deltaMovement
        flingTicks = if (v.horizontalDistance() >= flingThreshold || v.length() >= flingThreshold) maxFlingTicks else 0
    }

    @JvmStatic
    fun tick(player: LocalPlayer) {
        if (flingTicks <= 0) return
        if (player.onGround() || player.isInWater || player.isFallFlying || player.abilities.flying || player.horizontalCollision || --flingTicks <= 0) {
            flingTicks = 0
            return
        }
        val v = player.deltaMovement
        val k = flingDrag / 0.91
        player.deltaMovement = Vec3(v.x * k, v.y, v.z * k)
    }
}