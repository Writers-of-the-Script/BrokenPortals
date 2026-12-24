package dev.dominiklol.brokenportals.api.client.surface

import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.client.interact.PortalPick
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.GlobalPos
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import org.joml.Matrix3fc
import java.util.function.Predicate

@Suppress("unused")
object PortalClientApi {
    /**
     * Client-side helper to check whether a pass is in portal or main view
     */
    @JvmStatic
    fun isRenderingPortal(): Boolean = PortalRenderer.isRenderingPortal()

    @JvmStatic
    fun portalViewerRotation(): Matrix3fc? = if (isRenderingPortal()) PortalRenderer.viewerRotation() else null

    @JvmStatic
    fun portalViewInverse(): Matrix3fc? = if (isRenderingPortal()) PortalRenderer.mainViewInverse() else null

    /**
     * Raycast result from player's crosshair through portal
     */
    @JvmStatic
    fun crosshairThroughPortal(): HitResult? = PortalPick.target?.inner

    @JvmStatic
    fun crosshairEntryPortal(): PortalControllerBlockEntity? = PortalPick.target?.a

    @JvmStatic
    fun crosshairTargetLevel(): ClientLevel? = PortalPick.target?.level

    /** Includes the local player's predicted or remembered N:1 return route. */
    @JvmStatic
    fun destination(portal: PortalControllerBlockEntity): GlobalPos? = PortalRouteClient.destination(portal)

    @JvmStatic
    fun partner(portal: PortalControllerBlockEntity): PortalControllerBlockEntity? = PortalRouteClient.partner(portal)

    /**
     * Gets exit portal of the portal the player is looking at
     */
    @JvmStatic
    fun crosshairExitPortal(): PortalControllerBlockEntity? = PortalPick.target?.b

    /**
     * Sets a "rendering sphere" around a player, to only render infinite portal within these distances
     */
    @JvmStatic
    fun seeThrough(key: ResourceKey<Level>, solidWithin: Float = 32f, hiddenBeyond: Float = 64f) {
        PortalRenderer.seeThrough[key] = PortalRenderer.SeeThrough(solidWithin, hiddenBeyond)
    }

    @JvmStatic
    @JvmOverloads
    fun pick(
        distance: Double? = null,
        partialTick: Float = 1f,
        fluids: Boolean = false,
        entities: Boolean = true,
    ): PortalApi.RayResult? {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return null
        val cam = mc.cameraEntity ?: return null
        val reach = distance ?: (cam as? Player)?.blockInteractionRange() ?: 4.5
        return PortalApi.raycast(
            level, cam.getEyePosition(partialTick), cam.getViewVector(partialTick), reach,
            ClipContext.Block.OUTLINE,
            if (fluids) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE,
            cam,
            if (entities) Predicate { !it.isSpectator && it.isPickable } else null,
        )
    }
}