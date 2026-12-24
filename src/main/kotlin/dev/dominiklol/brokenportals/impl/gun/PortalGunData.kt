package dev.dominiklol.brokenportals.impl.gun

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
import java.util.*
import kotlin.collections.iterator

class PortalGunData : SavedData() {
    val portals = HashMap<UUID, Array<GlobalPos?>>()

    fun get(player: UUID, color: Int): GlobalPos? = portals[player]?.get(color)

    fun set(player: UUID, color: Int, pos: GlobalPos?) {
        val slots = portals.getOrPut(player) { arrayOfNulls(2) }
        if (slots[color] == pos) return
        slots[color] = pos
        if (slots.all { it == null }) portals.remove(player)
        setDirty()
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val list = ListTag()
        for ((uuid, slots) in portals) {
            val entry = CompoundTag()
            entry.putUUID("player", uuid)
            slots.forEachIndexed { i, gp ->
                if (gp != null) {
                    entry.putString("dim$i", gp.dimension().location().toString())
                    entry.putLong("pos$i", gp.pos().asLong())
                }
            }
            list.add(entry)
        }
        tag.put("portals", list)
        return tag
    }

    companion object {
        private const val NAME = "tbs_portal_gun"

        @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
        private val FACTORY =
            Factory({ PortalGunData() }, { tag, registries -> load(tag, registries) }, null)

        fun get(server: MinecraftServer): PortalGunData = server.overworld().dataStorage.computeIfAbsent(FACTORY, NAME)

        @Suppress("UNUSED_PARAMETER")
        private fun load(tag: CompoundTag, registries: HolderLookup.Provider): PortalGunData {
            val data = PortalGunData()
            for (e in tag.getList("portals", Tag.TAG_COMPOUND.toInt())) {
                val entry = e as CompoundTag
                if (!entry.hasUUID("player")) continue
                val slots = arrayOfNulls<GlobalPos>(2)
                for (i in 0..1) {
                    if (!entry.contains("dim$i") || !entry.contains("pos$i")) continue
                    val dim = ResourceLocation.tryParse(entry.getString("dim$i")) ?: continue
                    slots[i] = GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dim), BlockPos.of(entry.getLong("pos$i")))
                }
                if (slots.any { it != null }) data.portals[entry.getUUID("player")] = slots
            }
            return data
        }
    }
}