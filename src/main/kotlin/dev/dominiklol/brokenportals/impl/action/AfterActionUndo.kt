package dev.dominiklol.brokenportals.impl.action

import dev.dominiklol.brokenportals.api.PortalResult
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalCrossings
import dev.dominiklol.brokenportals.impl.routing.PortalRouteData
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import java.util.*

internal class AfterActionUndo {
    enum class Flag {
        EXIT_ONLY, HIDDEN;

        fun value(portal: PortalControllerBlockEntity) = when (this) {
            EXIT_ONLY -> portal.exitOnly
            HIDDEN -> portal.noRender
        }

        fun write(portal: PortalControllerBlockEntity) = when (this) {
            EXIT_ONLY -> portal.afterEntryWrite
            HIDDEN -> portal.afterRenderWrite
        }

        fun set(portal: PortalControllerBlockEntity, value: Boolean, write: UUID?) {
            when (this) {
                EXIT_ONLY -> {
                    portal.exitOnly = value
                    portal.afterEntryWrite = write
                }
                HIDDEN -> {
                    portal.noRender = value
                    portal.afterRenderWrite = write
                }
            }
        }
    }

    private data class Key(val portal: GlobalPos, val flag: Flag)
    private data class Change(val before: Boolean, val previousWrite: UUID?, val write: UUID)

    private var owner: GlobalPos? = null
    private val changes = LinkedHashMap<Key, Change>()

    @JvmRecord
    private data class RouteKey(val master: GlobalPos, val player: UUID?)
    @JvmRecord
    private data class RouteChange(val before: GlobalPos?, val after: GlobalPos?)
    private val routes = linkedMapOf<RouteKey, RouteChange>()

    private fun record(key: RouteKey, old: GlobalPos?, next: GlobalPos?) {
        if (old == next) return
        val prior = routes[key]
        val before = if (prior != null && prior.after == old) prior.before else old
        if (before == next) routes.remove(key) else routes[key] = RouteChange(before, next)
    }

    fun route(level: ServerLevel, master: PortalControllerBlockEntity, entrance: PortalControllerBlockEntity?,
              scope: RouteScope, player: UUID?): Boolean {
        val address = PortalRoutes.address(master) ?: return false
        val next = entrance?.let(PortalRoutes::address)
        val data = PortalRouteData.get(level.server)
        if (scope != RouteScope.PLAYER) {
            val old = PortalRoutes.configured(master)
            if (PortalApi.setDefaultEntrance(master, entrance) is PortalResult.Err) return false
            record(RouteKey(address, null), old, next)
        }
        val players = when (scope) {
            RouteScope.DEFAULT -> emptyList()
            RouteScope.PLAYER -> listOf(player ?: return false)
            RouteScope.GLOBAL -> (data.remembering(address) + level.server.playerList.players.map { it.uuid }).distinct()
        }
        for (id in players) {
            val destination = if (scope == RouteScope.PLAYER) next else null
            record(RouteKey(address, id), data.routes(id)[address], destination)
            PortalRoutes.setPersonal(level.server, id, address, destination)
        }
        return true
    }

    fun bind(level: ServerLevel, pos: BlockPos) {
        val here = GlobalPos.of(level.dimension(), pos)
        if (owner == here) return
        changes.clear()
        routes.clear()
        owner = here
    }

    fun set(portal: PortalControllerBlockEntity, flag: Flag, value: Boolean): Boolean {
        if (flag.value(portal) == value) return false
        val level = portal.level as? ServerLevel ?: return false
        val key = Key(GlobalPos.of(level.dimension(), portal.blockPos), flag)
        val previousWrite = flag.write(portal)
        val write = UUID.randomUUID()
        val earlier = changes[key]?.takeIf { it.write == previousWrite }
        changes[key] = earlier?.copy(write = write) ?: Change(flag.value(portal), previousWrite, write)
        flag.set(portal, value, write)
        return true
    }

    fun resetProblem(level: ServerLevel, player: ServerPlayer?): String? {
        for ([key, change] in routes) {
            val dest = level.server.getLevel(key.master.dimension()) ?: return "Missing master dimension"
            if (!dest.isLoaded(key.master.pos())) return "Load the N:1 master before resetting"
            if (player != null && !player.mayInteract(dest, key.master.pos())) return "Cannot reset this master"
            val master = dest.getBlockEntity(key.master.pos()) as? PortalControllerBlockEntity ?: continue
            if (key.player == null && change.before != null && PortalRoutes.configured(master) == change.after) {
                val old = PortalApi.find(level.server, change.before.dimension(), change.before.pos())
                    ?: return "Load the previous N:1 entrance before resetting"
                PortalRoutes.validate(master, master.linkMode, old)?.let { return it }
            }
        }
        for ([key, change] in changes) {
            val address = key.portal
            val destination = level.server.getLevel(address.dimension())
            if (destination == null || !destination.isLoaded(address.pos())) {
                return "Load the After action controller at ${address.pos().toShortString()} in ${address.dimension().location()} before resetting"
            }
            val portal = destination.getBlockEntity(address.pos()) as? PortalControllerBlockEntity ?: continue
            if (key.flag.write(portal) == change.write && player != null && !player.mayInteract(destination, address.pos())) {
                return "You cannot reset the After action controller at ${address.pos().toShortString()}"
            }
        }
        return null
    }

    fun reset(level: ServerLevel): Boolean {
        var restored = false
        for ([key, change] in routes) {
            val master = PortalApi.find(level.server, key.master.dimension(), key.master.pos()) ?: continue
            if (!PortalApi.isMaster(master)) continue
            if (key.player == null) {
                if (PortalRoutes.configured(master) != change.after) continue
                val old = change.before?.let { PortalApi.find(level.server, it.dimension(), it.pos()) }
                if (change.before != null && old == null) continue
                if (PortalApi.setDefaultEntrance(master, old) is PortalResult.Err) continue
            } else {
                if (PortalRouteData.get(level.server).routes(key.player)[key.master] != change.after) continue
                PortalRoutes.setPersonal(level.server, key.player, key.master, change.before)
            }
            restored = true
        }
        val changed = LinkedHashSet<PortalControllerBlockEntity>()
        var entryChanged = false
        for ([key, change] in changes) {
            val destination = level.server.getLevel(key.portal.dimension()) ?: continue
            val pos = key.portal.pos()
            if (!destination.isLoaded(pos)) continue
            val portal = destination.getBlockEntity(pos) as? PortalControllerBlockEntity ?: continue
            if (key.flag.write(portal) != change.write) continue
            if (key.flag == Flag.EXIT_ONLY && portal.exitOnly != change.before) entryChanged = true
            key.flag.set(portal, change.before, change.previousWrite)
            changed += portal
        }
        changes.clear()
        routes.clear()
        if (entryChanged) PortalCrossings.invalidate()
        for (portal in changed) portal.markChanged()
        return restored || changed.isNotEmpty()
    }

    fun save(): CompoundTag? {
        val source = owner ?: return null
        if (changes.isEmpty() && routes.isEmpty()) return null
        return CompoundTag().apply {
            putLong("ownerPos", source.pos().asLong())
            putString("ownerDim", source.dimension().location().toString())
            put("routes", ListTag().apply {
                for ([key, change] in routes) add(CompoundTag().apply {
                    put("master", PortalRouteData.writeAddress(key.master))
                    key.player?.let { putUUID("player", it) }
                    change.before?.let { put("before", PortalRouteData.writeAddress(it)) }
                    change.after?.let { put("after", PortalRouteData.writeAddress(it)) }
                })
            })
            put("changes", ListTag().apply {
                for ([key, change] in changes) add(CompoundTag().apply {
                    putLong("pos", key.portal.pos().asLong())
                    putString("dim", key.portal.dimension().location().toString())
                    putString("flag", key.flag.name)
                    putBoolean("before", change.before)
                    change.previousWrite?.let { putUUID("previousWrite", it) }
                    putUUID("write", change.write)
                })
            })
        }
    }

    fun load(tag: CompoundTag, pos: BlockPos) {
        owner = null
        changes.clear()
        routes.clear()
        if (!tag.contains("ownerPos", Tag.TAG_LONG.toInt()) || BlockPos.of(tag.getLong("ownerPos")) != pos) return
        val dim = ResourceLocation.tryParse(tag.getString("ownerDim")) ?: return
        owner = GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dim), pos)
        for (item in tag.getList("routes", Tag.TAG_COMPOUND.toInt())) {
            val row = item as CompoundTag
            val master = PortalRouteData.readAddress(row.getCompound("master")) ?: continue
            val player = if (row.hasUUID("player")) row.getUUID("player") else null
            routes[RouteKey(master, player)] = RouteChange(
                PortalRouteData.readAddress(row.getCompound("before")),
                PortalRouteData.readAddress(row.getCompound("after"))
            )
        }
        for (item in tag.getList("changes", Tag.TAG_COMPOUND.toInt())) {
            val saved = item as CompoundTag
            if (!saved.contains("pos", Tag.TAG_LONG.toInt()) || !saved.hasUUID("write")) continue
            val location = ResourceLocation.tryParse(saved.getString("dim")) ?: continue
            val flag = Flag.entries.firstOrNull { it.name == saved.getString("flag") } ?: continue
            val address = GlobalPos.of(ResourceKey.create(Registries.DIMENSION, location), BlockPos.of(saved.getLong("pos")))
            val previousWrite = if (saved.hasUUID("previousWrite")) saved.getUUID("previousWrite") else null
            changes[Key(address, flag)] = Change(saved.getBoolean("before"), previousWrite, saved.getUUID("write"))
        }
    }
}
