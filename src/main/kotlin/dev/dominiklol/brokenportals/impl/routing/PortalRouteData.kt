package dev.dominiklol.brokenportals.impl.routing

import dev.dominiklol.brokenportals.impl.compat.sable.ShipLocation
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.core.HolderLookup
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

internal class PortalRouteData : SavedData() {
    private val byPlayer = mutableMapOf<UUID, MutableMap<GlobalPos, GlobalPos>>()

    // Retain moved identities for partners that were unloaded during assembly.
    private val moved = mutableMapOf<UUID, GlobalPos>()

    private val ships = mutableMapOf<GlobalPos, ShipLocation>()

    fun ship(controller: GlobalPos): ShipLocation? = ships[controller]

    fun rememberShip(controller: GlobalPos, location: ShipLocation) {
        if (ships.put(controller, location) != location) setDirty()
    }

    fun forgetShip(controller: GlobalPos) {
        if (ships.remove(controller) != null) setDirty()
    }

    fun location(id: UUID): GlobalPos? = moved[id]

    fun relocate(id: UUID, destination: GlobalPos) {
        if (moved.put(id, destination) != destination) setDirty()
    }

    fun migrateRoutes(server: MinecraftServer, moves: Map<GlobalPos, GlobalPos>) {
        if (moves.isEmpty()) return
        for ([player, routes] in byPlayer.toMap()) {
            val affected = routes.filter { it.key in moves || it.value in moves }
            for (master in affected.keys) {
                if (master in moves) PortalRoutes.setPersonal(server, player, master, null)
            }
            for ([master, entrance] in affected) {
                PortalRoutes.setPersonal(server, player, moves[master] ?: master, moves[entrance] ?: entrance)
            }
        }
    }

    fun routes(player: UUID): Map<GlobalPos, GlobalPos> = byPlayer[player].orEmpty()

    fun remember(player: UUID, master: GlobalPos, entrance: GlobalPos) {
        val routes = byPlayer.getOrPut(player) { mutableMapOf() }
        if (routes.put(master, entrance) != entrance) setDirty()
    }

    fun remembering(master: GlobalPos): List<UUID> = byPlayer.keys.filter { master in routes(it) }

    fun forget(player: UUID, master: GlobalPos) {
        val routes = byPlayer[player] ?: return
        if (routes.remove(master) == null) return
        if (routes.isEmpty()) byPlayer.remove(player)
        setDirty()
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val list = ListTag()
        for ([player, routes] in byPlayer) for ([master, entrance] in routes) {
            list.add(CompoundTag().apply {
                putUUID("player", player)
                put("master", writeAddress(master))
                put("entrance", writeAddress(entrance))
            })
        }
        tag.put("routes", list)
        val locations = ListTag()
        for ([id, address] in moved) locations.add(writeAddress(address).apply { putUUID("id", id) })
        tag.put("movedControllers", locations)
        val seen = ListTag()
        for ([controller, ship] in ships) seen.add(ship.write(writeAddress(controller)))
        tag.put("ships", seen)
        return tag
    }

    companion object {
        @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
        private val FACTORY = Factory({ PortalRouteData() }, { tag, _ -> load(tag) }, null)

        fun get(server: MinecraftServer): PortalRouteData =
            server.overworld().dataStorage.computeIfAbsent(FACTORY, "brokenportals_routes")

        internal fun writeAddress(address: GlobalPos) = CompoundTag().apply {
            putString("dim", address.dimension().location().toString())
            putLong("pos", address.pos().asLong())
        }

        internal fun readAddress(tag: CompoundTag): GlobalPos? {
            val dim = ResourceLocation.tryParse(tag.getString("dim")) ?: return null
            if (!tag.contains("pos", Tag.TAG_LONG.toInt())) return null
            return GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dim), BlockPos.of(tag.getLong("pos")))
        }

        private fun load(tag: CompoundTag): PortalRouteData {
            val data = PortalRouteData()
            for (route in tag.getList("routes", Tag.TAG_COMPOUND.toInt())) {
                val entry = route as CompoundTag
                if (!entry.hasUUID("player")) continue
                val master = readAddress(entry.getCompound("master")) ?: continue
                val entrance = readAddress(entry.getCompound("entrance")) ?: continue
                data.byPlayer.getOrPut(entry.getUUID("player")) { mutableMapOf() }[master] = entrance
            }
            for (entry in tag.getList("movedControllers", Tag.TAG_COMPOUND.toInt())) {
                val record = entry as CompoundTag
                if (record.hasUUID("id")) data.moved[record.getUUID("id")] = readAddress(record) ?: continue
            }
            for (entry in tag.getList("ships", Tag.TAG_COMPOUND.toInt())) {
                val record = entry as CompoundTag
                data.ships[readAddress(record) ?: continue] = ShipLocation.read(record) ?: continue
            }
            return data
        }
    }
}
