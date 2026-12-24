package dev.dominiklol.brokenportals.impl.client.handling

import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.client.viewing.PortalViewing
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRouteUpdate
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos

object PortalRouteClient {
    private const val PREDICTION_TICKS = 100

    @JvmRecord
    private data class Prediction(val entrance: GlobalPos, val until: Int)

    private var connection: ClientPacketListener? = null
    private val arrivals = mutableMapOf<GlobalPos, GlobalPos>()
    private val predictions = mutableMapOf<GlobalPos, Prediction>()

    private fun checkConnection() {
        val current = Minecraft.getInstance().connection
        if (connection === current) return
        connection = current
        for (master in arrivals.keys) PortalRenderer.routeChanged(master)
        for (master in predictions.keys) PortalRenderer.routeChanged(master)
        if (arrivals.isNotEmpty() || predictions.isNotEmpty()) PortalViewing.reset()
        arrivals.clear()
        predictions.clear()
    }

    fun update(route: PortalRouteUpdate) {
        checkConnection()
        val previous = if (route.clear) arrivals.remove(route.master) else arrivals.put(route.master, route.entrance)
        val confirmed = route.overridePrediction || predictions[route.master]?.entrance == route.entrance
        if (confirmed) predictions.remove(route.master)
        if (previous != route.entrance || confirmed) routeChanged(route.master)
    }

    fun predictArrival(entrance: PortalControllerBlockEntity, exit: PortalControllerBlockEntity, tick: Int) {
        if (entrance.linkMode != PortalLinkMode.ENTRANCE || exit.linkMode != PortalLinkMode.MASTER) return
        val master = PortalRoutes.address(exit) ?: return
        val source = PortalRoutes.address(entrance) ?: return
        checkConnection()
        predictions[master] = Prediction(source, tick + PREDICTION_TICKS)
        routeChanged(master)
    }

    fun rejectArrival(entrance: BlockPos) {
        checkConnection()
        predictions.entries.removeIf { [master, prediction] ->
            if (prediction.entrance.pos() != entrance) return@removeIf false
            routeChanged(master)
            true
        }
    }

    private fun routeChanged(master: GlobalPos) {
        PortalRenderer.routeChanged(master)
        PortalViewing.reset()
    }

    internal fun expirePredictions() {
        checkConnection()
        if (predictions.isEmpty()) return
        val tick = Minecraft.getInstance().player?.tickCount
        predictions.entries.removeIf { [master, prediction] ->
            if (tick != null && tick < prediction.until) return@removeIf false
            routeChanged(master)
            true
        }
    }

    internal fun rememberedDestination(portal: PortalControllerBlockEntity): GlobalPos? {
        if (portal.linkMode != PortalLinkMode.MASTER) return null
        expirePredictions()
        val master = PortalRoutes.address(portal) ?: return null
        return predictions[master]?.entrance ?: arrivals[master]
    }

    fun destination(portal: PortalControllerBlockEntity): GlobalPos? {
        if (portal.linkMode == PortalLinkMode.MASTER) {
            val route = rememberedDestination(portal)

            if (route != null) {
                val level = portal.level?.takeIf { it.dimension() == route.dimension() }
                    ?: ClientDimensions.worldFor(route.dimension())?.level
                if (level == null || !level.isLoaded(route.pos())) return route
                val target = level.getBlockEntity(route.pos()) as? PortalControllerBlockEntity
                if (target != null && PortalRoutes.matches(portal, target) && portal.transformTo(target) != null) return route
            }

        }
        return PortalRoutes.configured(portal)
    }

    fun partner(portal: PortalControllerBlockEntity, personal: Boolean = true): PortalControllerBlockEntity? {
        val route = (if (personal) destination(portal) else PortalRoutes.configured(portal)) ?: return null
        val level = portal.level?.takeIf { it.dimension() == route.dimension() }
            ?: ClientDimensions.worldFor(route.dimension())?.level ?: return null

        if (!level.isLoaded(route.pos())) return null

        val target = level.getBlockEntity(route.pos()) as? PortalControllerBlockEntity ?: return null

        return target.takeIf { PortalRoutes.matches(portal, it) }
    }
}
