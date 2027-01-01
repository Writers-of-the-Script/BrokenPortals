package dev.dominiklol.brokenportals.impl.builder

import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import dev.dominiklol.brokenportals.impl.handling.PortalCrossings
import dev.dominiklol.brokenportals.impl.phys.PortalCollision
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.ryanhcode.sable.companion.SableCompanion
import net.minecraft.core.GlobalPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import java.util.UUID
import java.util.WeakHashMap

internal object PortalBuildHistory {
    private const val LIMIT = 20

    private data class Copy(val state: BlockState, val data: CompoundTag, val tags: Set<String>, val keepLoaded: Boolean)

    private class Entry(
        val label: String,
        val before: Map<GlobalPos, Copy?>, val after: Map<GlobalPos, Copy?>,
        val pairBefore: PortalBuilderState.Selection?, val pairAfter: PortalBuilderState.Selection?,
    )

    private class Stacks {
        val undo = ArrayDeque<Entry>()
        val redo = ArrayDeque<Entry>()
    }

    private class Recording(val server: MinecraftServer) {
        val before = LinkedHashMap<GlobalPos, Copy?>()
        var routed = false

        fun touch(portal: PortalControllerBlockEntity) {
            if (portal.linkMode != PortalLinkMode.PAIR) routed = true
            for (p in listOfNotNull(portal, portal.partner(server))) {
                val key = key(p) ?: continue
                if (key !in before) before[key] = copy(p)
            }
        }
    }

    private val players = WeakHashMap<MinecraftServer, HashMap<UUID, Stacks>>()
    private var current: Recording? = null

    init {
        PortalApi.addCreatedListener { created(it) }
    }

    fun created(portal: PortalControllerBlockEntity) {
        val recording = current ?: return
        key(portal)?.let { if (it !in recording.before) recording.before[it] = null }
    }

    fun record(
        player: ServerPlayer, stack: ItemStack, label: String,
        portals: List<PortalControllerBlockEntity>, action: () -> Unit,
    ) {
        if (current != null) return action()
        val recording = Recording(player.server)
        portals.forEach(recording::touch)
        val pairBefore = PortalBuilderState.pair(stack)
        current = recording

        try {
            action()
        } finally {
            current = null
        }

        val after = recording.before.keys.associateWith { key -> find(player.server, key)?.let(::copy) }

        if (recording.routed || after == recording.before) return

        val stacks = stacks(player)

        stacks.redo.clear()

        stacks.undo.addLast(Entry(label, recording.before, after, pairBefore, PortalBuilderState.pair(stack)))

        if (stacks.undo.size > LIMIT) stacks.undo.removeFirst()
    }

    fun undo(player: ServerPlayer, stack: ItemStack): String = step(player, stack, true)
    fun redo(player: ServerPlayer, stack: ItemStack): String = step(player, stack, false)

    private fun step(player: ServerPlayer, stack: ItemStack, back: Boolean): String {
        val stacks = stacks(player)
        val from = if (back) stacks.undo else stacks.redo
        val entry = from.lastOrNull() ?: return if (back) "Nothing to undo" else "Nothing to redo"
        val expected = if (back) entry.after else entry.before
        val target = if (back) entry.before else entry.after

        restore(player, expected, target)?.let { problem ->
            from.removeLast()

            return "Can't ${if (back) "undo" else "redo"} \"${entry.label}\": $problem"
        }
        from.removeLast()
        (if (back) stacks.redo else stacks.undo).addLast(entry)
        PortalBuilderState.select(stack, null)
        PortalBuilderState.pair(stack, if (back) entry.pairBefore else entry.pairAfter)
        return "${if (back) "Undone" else "Redone"}: ${entry.label}"
    }

    private fun restore(player: ServerPlayer, expected: Map<GlobalPos, Copy?>, target: Map<GlobalPos, Copy?>): String? {
        val server = player.server
        for ([key, copy] in target) {
            val level = server.getLevel(key.dimension()) ?: return "its dimension is gone"
            val pos = key.pos()
            if (!SablePortalMount.canHold(level, pos)) return "its contraption is not available"
            if (!SableCompanion.INSTANCE.isInPlotGrid(level, pos)) level.getChunkAt(pos)
            if (!level.isLoaded(pos)) return "it is not loaded"
            if (!player.mayInteract(level, pos)) return "you can't build there"
            val present = level.getBlockEntity(pos) is PortalControllerBlockEntity
            if (present != (expected[key] != null)) return "the portal at ${pos.toShortString()} was changed since"
            if (copy != null && !present && !level.getBlockState(pos).isAir) return "${pos.toShortString()} is blocked now"
        }

        for ([key, copy] in target) {
            val portal = find(server, key) ?: continue
            val partner = portal.partner(server)
            if (partner != null && key(partner) !in target) PortalApi.unlink(portal)
            if (copy == null) PortalApi.remove(portal)
        }

        val restored = ArrayList<PortalControllerBlockEntity>()

        for ([key, copy] in target) {
            if (copy == null) continue
            val level = server.getLevel(key.dimension()) ?: continue
            val pos = key.pos()

            if (level.getBlockState(pos) != copy.state) level.setBlock(pos, copy.state, Block.UPDATE_ALL)

            val portal = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: continue

            portal.loadWithComponents(copy.data, level.registryAccess())
            restored += portal
        }

        for (portal in restored) {
            (val tags, val keepLoaded) = key(portal)?.let { target[it] } ?: continue
            for (tag in PortalApi.tags(portal).toList()) if (tag !in tags) PortalApi.untag(portal, tag)
            for (tag in tags) PortalApi.tag(portal, tag)

            PortalApi.setKeepLoaded(portal, keepLoaded)
            portal.refreshBox()
            portal.markChanged()
        }
        PortalCrossings.invalidate()
        for (dimension in target.keys.map { it.dimension() }.distinct())
            server.getLevel(dimension)?.let { PortalCollision.invalidateGeometry(it) }
        PortalApi.refreshViewers(*restored.toTypedArray())
        return null
    }

    private fun stacks(player: ServerPlayer) =
        players.getOrPut(player.server) { HashMap() }.getOrPut(player.uuid) { Stacks() }

    private fun key(portal: PortalControllerBlockEntity): GlobalPos? =
        portal.level?.let { GlobalPos.of(it.dimension(), portal.blockPos.immutable()) }

    private fun find(server: MinecraftServer, key: GlobalPos): PortalControllerBlockEntity? =
        PortalApi.find(server, key.dimension(), key.pos())

    private fun copy(portal: PortalControllerBlockEntity): Copy {
        val level = portal.level as ServerLevel
        return Copy(
            portal.blockState, portal.saveWithFullMetadata(level.registryAccess()),
            PortalApi.tags(portal).toSet(), PortalApi.isKeepLoaded(portal),
        )
    }
}
