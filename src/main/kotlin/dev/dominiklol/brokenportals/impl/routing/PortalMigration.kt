package dev.dominiklol.brokenportals.impl.routing

import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import net.minecraft.core.GlobalPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.UUID
import java.util.WeakHashMap

internal class PortalMigration {
    private var id = UUID.randomUUID()
    private var targetId: UUID? = null
    private var origin: GlobalPos? = null
    private var destination: GlobalPos? = null
    private var wasMounted = false
    private var persistId = true

    fun linkChanged(portal: PortalControllerBlockEntity) {
        targetId = null
        destination = null
        schedule(portal)
    }

    fun save(portal: PortalControllerBlockEntity, tag: CompoundTag) {
        if (portal.level?.isClientSide == true) return
        tag.putUUID("bpControllerId", id)
        targetId?.let { tag.putUUID("bpTargetId", it) }
        (origin ?: PortalRoutes.address(portal))?.let { tag.put("bpOrigin", PortalRouteData.writeAddress(it)) }
        (destination ?: PortalRoutes.configured(portal))?.let { tag.put("bpDestination", PortalRouteData.writeAddress(it)) }
        tag.putBoolean("bpMounted", if (origin != null) wasMounted else portal.mounted)
    }

    fun load(portal: PortalControllerBlockEntity, tag: CompoundTag) {
        if (portal.level?.isClientSide == true) return
        persistId = !tag.hasUUID("bpControllerId")
        id = if (!persistId) tag.getUUID("bpControllerId") else UUID.randomUUID()
        targetId = if (tag.hasUUID("bpTargetId")) tag.getUUID("bpTargetId") else null
        origin = PortalRouteData.readAddress(tag.getCompound("bpOrigin"))
        destination = PortalRouteData.readAddress(tag.getCompound("bpDestination"))
        wasMounted = tag.getBoolean("bpMounted")
        schedule(portal)
    }

    companion object {
        private val pending = WeakHashMap<MinecraftServer, MutableSet<PortalControllerBlockEntity>>()

        fun init() {
            PlatformUtil.onServerTickEnd(::flush)
        }

        fun schedule(portal: PortalControllerBlockEntity) {
            val level = portal.level as? ServerLevel ?: return
            pending.getOrPut(level.server) { mutableSetOf() }.add(portal)
        }

        private fun flush(server: MinecraftServer) {
            val batch = pending.remove(server) ?: return
            val loaded = server.allLevels.flatMap { ServerPortalRegistry.of(it) }
                .filterNot { it.isRemoved }.associateBy { checkNotNull(PortalRoutes.address(it)) }
            val data = PortalRouteData.get(server)
            val moves = mutableMapOf<GlobalPos, GlobalPos>()
            val changed = mutableSetOf<PortalControllerBlockEntity>()
            val restored = mutableMapOf<PortalControllerBlockEntity, GlobalPos>()

            for (portal in batch) {
                val here = PortalRoutes.address(portal) ?: continue
                if (loaded[here] !== portal) continue
                val state = portal.migration
                val old = state.origin

                if (old != null && old != here) {
                    val plot = SablePortalMount.isPlot(checkNotNull(portal.level), ChunkPos(here.pos()))
                    val source = loaded[old]
                    val known = data.location(state.id)

                    if ((plot || state.wasMounted) && source?.migration?.id != state.id &&
                        (known == null || known == old || known == here)) {
                        moves[old] = here
                        data.relocate(state.id, here)
                        data.forgetShip(old)
                        state.destination?.let { restored[portal] = it }
                    } else {
                        state.id = UUID.randomUUID()
                        state.targetId = null
                    }
                    changed.add(portal)
                }

                if (state.persistId) {
                    portal.setChanged()
                    state.persistId = false
                }
                state.origin = null
                state.destination = null
            }

            for ([here, portal] in loaded) {
                val configured = PortalRoutes.configured(portal) ?: continue

                val state = portal.migration
                val original = restored[portal] ?: configured
                val target = state.targetId?.let(data::location) ?: moves[original] ?: original
                val other = loaded[target]

                if (other != null && state.targetId != null && other.migration.id != state.targetId) continue

                val identity = state.targetId ?: other?.migration?.id

                if (target != configured && target != here) {
                    portal.linked = portal.orientation.toCanonical(target.pos().subtract(portal.blockPos))
                    portal.linkedDim = target.dimension().takeIf { it != here.dimension() }
                    changed.add(portal)
                }

                if (identity != state.targetId) {
                    state.targetId = identity
                    portal.setChanged()
                }
            }

            for (portal in changed) portal.markChanged()

            data.migrateRoutes(server, moves)
            if (changed.isNotEmpty()) PortalApi.refreshViewers(*changed.toTypedArray())
        }
    }
}
