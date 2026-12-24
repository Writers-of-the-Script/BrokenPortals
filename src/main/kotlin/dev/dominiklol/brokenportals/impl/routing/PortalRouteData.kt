package dev.dominiklol.brokenportals.impl.routing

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
        for ((player, routes) in byPlayer) for ((master, entrance) in routes) {
            list.add(CompoundTag().apply {
                putUUID("player", player)
                put("master", writeAddress(master))
                put("entrance", writeAddress(entrance))
            })
        }
        tag.put("routes", list)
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
            return data
        }
    }
}
