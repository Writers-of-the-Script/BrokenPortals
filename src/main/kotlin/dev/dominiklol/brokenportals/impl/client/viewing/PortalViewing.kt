package dev.dominiklol.brokenportals.impl.client.viewing

import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.core.BlockPos
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.network.PacketSender
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.data.PortalViewingList
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.viewing.PortalViewingRules
import org.joml.Matrix4f

object PortalViewing {
    private const val INTERVAL_TICKS = 5L

    private var checkedOnce = false
    private var lastCheck = 0L
    private var sentOnce = false
    private var lastSentAt = 0L
    private var lastSent = LongOpenHashSet()

    private var lastLevel: ClientLevel? = null

    @JvmStatic
    fun frame(camera: Camera, view: Matrix4f, projection: Matrix4f) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        if (ClientDimensions.isSwapped) return
        if (level !== lastLevel) {
            reset()
            lastLevel = level
        }
        val now = level.gameTime
        if (checkedOnce && now >= lastCheck && now - lastCheck < INTERVAL_TICKS) return
        checkedOnce = true
        lastCheck = now

        val eye = camera.position
        val look = Vec3(camera.lookVector)
        val frustum = Frustum(view, projection).also { it.prepare(eye.x, eye.y, eye.z) }
        val maxDist = mc.options.renderDistance().get() * 16.0

        val seen = LongOpenHashSet()
        for (be in ClientPortalRegistry.snapshot(level)) {
            if (be.isRemoved || !be.shouldRender || PortalRouteClient.destination(be) == null) continue
            if (viewing(level, be, eye, look, frustum, maxDist)) seen.add(be.blockPos.asLong())
        }

        if (!sentOnce || seen != lastSent || now < lastSentAt || now - lastSentAt >= PortalViewingRules.KEEPALIVE_TICKS) {
            PacketSender.sendToServer(BPPackets.PORTAL_VIEWING_PACKET.of(PortalViewingList(seen.toLongArray().toList())))
            lastSent = seen
            lastSentAt = now
            sentOnce = true
        }
    }

    @JvmStatic
    fun reset() {
        lastSent = LongOpenHashSet()
        sentOnce = false
        checkedOnce = false
    }

    private fun viewing(
        level: ClientLevel, be: PortalControllerBlockEntity, eye: Vec3, look: Vec3, frustum: Frustum, maxDist: Double
    ): Boolean {
        if (!be.acceptsFrom(eye)) return false
        val box = be.worldAabb
        val d2 = box.distanceToSqr(eye)
        if (d2 < PortalViewingRules.NEAR * PortalViewingRules.NEAR) return true
        if (d2 > maxDist * maxDist) return false

        val plane = be.portalPlane
        if (!frustum.isVisible(plane.quadBox.inflate(0.05))) return false

        if (Minecraft.getInstance().player?.isSpectator == true) return true

        return anyRayReaches(level, eye, look, plane, box)
    }

    private fun anyRayReaches(level: ClientLevel, eye: Vec3, look: Vec3, plane: PortalPlane, ignore: AABB): Boolean =
        PortalViewingRules.rayTargets(eye, look, plane).any { !blocked(level, eye, it, ignore) }

    private fun blocked(level: ClientLevel, from: Vec3, to: Vec3, ignore: AABB): Boolean {
        val start = BlockPos.containing(from)
        return BlockGetter.traverseBlocks<Boolean?, Unit>(from, to, Unit, { _, pos ->
            if (pos == start || ignore.contains(pos.center)) null
            else if (level.getBlockState(pos).isSolidRender(level, pos)) true
            else null
        }, { false }) ?: false
    }
}