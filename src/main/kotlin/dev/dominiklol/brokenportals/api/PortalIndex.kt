package dev.dominiklol.brokenportals.api

import net.minecraft.core.BlockPos
import net.minecraft.core.HolderLookup
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.saveddata.SavedData

internal class PortalIndex : SavedData() {
    data class Key(val dim: ResourceKey<Level>, val pos: BlockPos)

    private val tags = HashMap<Key, MutableSet<String>>()
    private val keepLoaded = HashSet<Key>()
    private val ownedChunks = HashMap<ResourceKey<Level>, MutableSet<Long>>()

    fun tagsOf(key: Key): Set<String> = tags[key] ?: emptySet()

    fun addTag(key: Key, tag: String): Boolean = tags.getOrPut(key) { HashSet() }.add(tag).also { if (it) setDirty() }

    fun removeTag(key: Key, tag: String): Boolean {
        val set = tags[key] ?: return false
        val removed = set.remove(tag)
        if (set.isEmpty()) tags.remove(key)
        if (removed) setDirty()
        return removed
    }

    fun tagged(tag: String): List<Key> = tags.filterValues { tag in it }.keys.toList()

    fun isKeepLoaded(key: Key): Boolean = key in keepLoaded

    fun setKeepLoaded(key: Key, keep: Boolean): Boolean =
        (if (keep) keepLoaded.add(key) else keepLoaded.remove(key)).also { if (it) setDirty() }

    fun keepLoadedIn(dim: ResourceKey<Level>, chunk: ChunkPos): Boolean =
        keepLoaded.any { (val dim1 = dim, val pos) -> dim1 == dim && ChunkPos(pos) == chunk }

    fun keepLoadedEntries(): Set<Key> = keepLoaded

    fun owns(dim: ResourceKey<Level>, chunk: ChunkPos): Boolean = ownedChunks[dim]?.contains(chunk.toLong()) == true

    fun setOwned(dim: ResourceKey<Level>, chunk: ChunkPos, owned: Boolean) {
        val set = ownedChunks.getOrPut(dim) { HashSet() }
        if (if (owned) set.add(chunk.toLong()) else set.remove(chunk.toLong())) setDirty()
    }

    fun forget(key: Key) {
        if (tags.remove(key) != null) setDirty()
        if (keepLoaded.remove(key)) setDirty()
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val entries = ListTag()
        val keys = tags.keys + keepLoaded
        for (k in keys) {
            val e = CompoundTag()
            e.putString("dim", k.dim.location().toString())
            e.putLong("pos", k.pos.asLong())
            tags[k]?.takeIf { it.isNotEmpty() }?.let { set ->
                e.put("tags", ListTag().apply { set.forEach { add(StringTag.valueOf(it)) } })
            }
            if (k in keepLoaded) e.putBoolean("keepLoaded", true)
            entries.add(e)
        }
        tag.put("portals", entries)

        val owned = CompoundTag()
        for ([dim, chunks] in ownedChunks) if (chunks.isNotEmpty()) owned.putLongArray(dim.location().toString(), chunks.toLongArray())
        tag.put("ownedChunks", owned)
        return tag
    }

    companion object {
        private const val NAME = "tbs_portal_index"

        private fun dimOf(s: String): ResourceKey<Level>? =
            ResourceLocation.tryParse(s)?.let { ResourceKey.create(Registries.DIMENSION, it) }

        private fun load(tag: CompoundTag, @Suppress("UNUSED_PARAMETER") registries: HolderLookup.Provider): PortalIndex {
            val index = PortalIndex()

            for (t in tag.getList("portals", Tag.TAG_COMPOUND.toInt())) {
                val e = t as CompoundTag
                val dim = dimOf(e.getString("dim")) ?: continue
                val key = Key(dim, BlockPos.of(e.getLong("pos")))
                val list = e.getList("tags", Tag.TAG_STRING.toInt())
                if (list.isNotEmpty()) index.tags[key] = list.mapTo(HashSet()) { it.asString }
                if (e.getBoolean("keepLoaded")) index.keepLoaded += key
            }

            val owned = tag.getCompound("ownedChunks")

            for (name in owned.allKeys) {
                val dim = dimOf(name) ?: continue
                index.ownedChunks[dim] = owned.getLongArray(name).toHashSet()
            }

            return index
        }

        @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
        private val FACTORY = Factory(::PortalIndex, ::load, null)

        fun of(server: MinecraftServer): PortalIndex = server.overworld().dataStorage.computeIfAbsent(FACTORY, NAME)
    }
}