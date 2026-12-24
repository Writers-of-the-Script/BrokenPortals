package dev.dominiklol.brokenportals.impl.action

import dev.dominiklol.brokenportals.api.BPEvents
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalCrossings
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.core.GlobalPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.call
import java.util.*

internal data class Activation(val player: UUID?, val playSounds: Boolean = true, val randomUUID: UUID = UUID.randomUUID()) {
    fun save() = CompoundTag().apply {
        player?.let { putUUID("player", it) }
        putUUID("id", randomUUID)
        putBoolean("sounds", playSounds)
    }

    companion object {
        fun load(tag: CompoundTag): Activation? {
            if (!tag.hasUUID("id")) return null
            return Activation(if (tag.hasUUID("player")) tag.getUUID("player") else null,
                tag.getBoolean("sounds"), tag.getUUID("id"))
        }
    }
}

/** Only successful teleports wake a waiter. Never execute map code in the teleport callback. */
private object CrossingWaits {
    private val waits = WeakHashMap<PortalActionBlockEntity, GlobalPos>()

    init {
        PortalApi.addTeleportListener { entity, from, _ ->
            if (entity is ServerPlayer && waits.isNotEmpty()) {
                val address = PortalRoutes.address(from)
                for ([action, portal] in waits) {
                    if (portal == address && action.level?.server === entity.serverLevel().server && !action.isRemoved) {
                        action.sequence.crossed(entity.uuid)
                    }
                }
            }
        }
    }

    fun watch(action: PortalActionBlockEntity, portal: GlobalPos) {
        waits[action] = portal
    }

    fun remove(action: PortalActionBlockEntity) {
        waits.remove(action)
    }
}

internal class ActionSequence(private val owner: PortalActionBlockEntity) {
    private var active: Activation? = null
    private var completed: UUID? = null
    private var index = 0
    private var deadline = -1L
    private var childId: UUID? = null
    private var selected = -1
    private var crossing = false
    private var passed = false
    private val cursors = mutableMapOf<Int, Int>()

    val running get() = active != null

    fun start(activation: Activation) {
        cancel()
        active = activation
        owner.setChanged()
    }

    fun cancel(reset: Boolean = false) {
        active = null
        index = 0
        clearWait()
        if (reset) cursors.clear()
    }

    fun detach() {
        if (crossing) CrossingWaits.remove(owner)
        crossing = false
    }

    private fun clearWait() {
        detach()
        passed = false
        deadline = -1L
        childId = null
        selected = -1
    }

    fun crossed(player: UUID) {
        val step = owner.afterActions.getOrNull(index) ?: return
        if (!crossing || (step.scope == RouteScope.PLAYER && active?.player != player)) return
        passed = true
        owner.setChanged()
    }

    fun hasFinished(id: UUID) = completed == id
    fun owns(id: UUID) = active?.randomUUID == id

    private fun advance() {
        clearWait()
        index++
        owner.setChanged()
    }

    private fun fail(reason: String) {
        owner.sequenceProblem = "After action ${index + 1}: $reason"
        cancel()
        owner.setChanged()
    }

    fun tick(level: ServerLevel, undo: AfterActionUndo) {
        val activation = active ?: return
        undo.bind(level, owner.blockPos)

        while (active === activation && index < owner.afterActions.size) {
            val step = owner.afterActions[index]
            val effect = step.effect
            val child = childId

            if (child != null) {
                val target = step.targets().getOrNull(selected) ?: return fail("Missing child")
                val action = owner.resolve(level, target) as? PortalActionBlockEntity ?: return
                if (action.pending(child)) return
                if (!action.sequence.hasFinished(child)) return fail("Child was cancelled")
                advance()
                continue
            }

            if (deadline >= 0L && effect != ActionPost.CROSSING) {
                if (level.gameTime < deadline) return
                advance()
                continue
            }

            when (effect) {
                ActionPost.NONE -> advance()

                ActionPost.EMIT_EVENT -> {
                    advance()
                    BPEvents.ACTION_EVENT.call(BPEvents.ActionEvent(step.event, owner,
                        activation.player?.let { level.server.playerList.getPlayer(it) },
                        owner.targetController(level), level, activation.player))
                    if (owner.isRemoved) return
                }

                ActionPost.WAIT -> {
                    deadline = level.gameTime + step.ticks
                    owner.setChanged()
                    return
                }

                ActionPost.CROSSING -> {
                    if (passed || (deadline >= 0 && level.gameTime >= deadline)) {
                        advance()
                        continue
                    }
                    if (!crossing) {
                        if (step.scope == RouteScope.PLAYER && activation.player == null) return fail("No triggering player")
                        val portal = owner.resolve(level, step.target) as? PortalControllerBlockEntity ?: return
                        CrossingWaits.watch(owner, PortalRoutes.address(portal) ?: return)
                        crossing = true
                        if (step.ticks > 0 && deadline < 0L) deadline = level.gameTime + step.ticks
                        owner.setChanged()
                    }
                    return
                }

                ActionPost.ACTIVATE_ACTION, ActionPost.RANDOM, ActionPost.CYCLE -> {
                    val options = step.targets()
                    if (options.isEmpty()) return fail("No choices")
                    val previous = cursors[index] ?: -1
                    val choice = when (effect) {
                        ActionPost.RANDOM -> randomIndex(options.size, previous)
                        ActionPost.CYCLE -> (previous + 1) % options.size
                        else -> 0
                    }
                    val action = owner.resolve(level, options[choice]) as? PortalActionBlockEntity ?: return
                    val request = Activation(activation.player, activation.playSounds)
                    if (!action.queueActivation(request, step.await)) return fail("Action already queued or busy")
                    if (effect.multiple) cursors[index] = choice
                    if (step.await) {
                        selected = choice
                        childId = request.randomUUID
                        owner.setChanged()
                        return
                    }
                    advance()
                }

                ActionPost.REARM, ActionPost.RESTORE -> {
                    val action = owner.resolveStep(level, step, step.target) as? PortalActionBlockEntity ?: return
                    if (effect == ActionPost.REARM) action.rearm()
                    else {
                        if (!action.restoreMotion(step.ticks)) return fail("Cannot restore motion")
                        if (step.ticks > 0) {
                            deadline = level.gameTime + step.ticks
                            owner.setChanged()
                            return
                        }
                    }
                    advance()
                }

                ActionPost.SET_ENTRANCE, ActionPost.CLEAR_ENTRANCE -> {
                    val portals = step.targets().map { owner.resolve(level, it) as? PortalControllerBlockEntity ?: return }
                    if (portals.isEmpty()) return fail("No entrances")
                    val clear = effect == ActionPost.CLEAR_ENTRANCE
                    val master = if (clear) portals.single() else portals.first().partner(level.server) ?: return
                    if (!PortalApi.isMaster(master)) return fail("Expected an N:1 master")
                    val entrance = if (clear) null else {
                        if (portals.any { !PortalApi.isEntrance(it) || !PortalRoutes.matches(master, it) ||
                                master.transformTo(it) == null }) return fail("Entrances must share a compatible master")
                        val player = if (step.scope == RouteScope.PLAYER) activation.player?.let {
                            level.server.playerList.getPlayer(it)
                        } else null
                        val current = PortalRoutes.destination(level.server, master, player)
                        val i = portals.indexOfFirst { PortalRoutes.address(it) == current }
                        val next = when (step.mode) {
                            ChoiceMode.NEXT -> (i + 1) % portals.size
                            ChoiceMode.PREVIOUS -> if (i <= 0) portals.lastIndex else i - 1
                            ChoiceMode.RANDOM -> randomIndex(portals.size, i)
                        }
                        portals[next]
                    }
                    if (!undo.route(level, master, entrance, step.scope, activation.player)) return fail("Cannot change route")
                    advance()
                }

                ActionPost.DISABLE_PAIR, ActionPost.ENABLE_PAIR, ActionPost.EXIT_ONLY_TARGET,
                ActionPost.ALLOW_TARGET_ENTRY, ActionPost.HIDE_TARGET, ActionPost.SHOW_TARGET -> {
                    val portal = owner.resolve(level, step.target) as? PortalControllerBlockEntity ?: return
                    val portals = if (effect.requiresPair) {
                        if (PortalApi.isMaster(portal) || PortalApi.isEntrance(portal)) return fail("Expected a pair")
                        listOf(portal, portal.partner(level.server) ?: return)
                    } else listOf(portal)
                    val hidden = effect == ActionPost.HIDE_TARGET || effect == ActionPost.SHOW_TARGET
                    val flag = if (hidden) AfterActionUndo.Flag.HIDDEN else AfterActionUndo.Flag.EXIT_ONLY
                    val value = effect == ActionPost.HIDE_TARGET || effect == ActionPost.DISABLE_PAIR ||
                        effect == ActionPost.EXIT_ONLY_TARGET
                    for (controller in portals) {
                        if (undo.set(controller, flag, value)) {
                            if (!hidden) PortalCrossings.invalidate()
                            controller.markChanged()
                        }
                    }
                    advance()
                }
            }
        }

        if (active === activation) {
            completed = activation.randomUUID
            cancel()
            owner.setChanged()
        }
    }

    private fun randomIndex(size: Int, previous: Int): Int {
        if (size == 1) return 0
        if (previous !in 0 until size) return kotlin.random.Random.nextInt(size)
        val pick = kotlin.random.Random.nextInt(size - 1)
        return if (pick >= previous) pick + 1 else pick
    }

    fun save(tag: CompoundTag) {
        completed?.let { tag.putUUID("completed", it) }
        if (cursors.isNotEmpty()) tag.putIntArray("cursors", IntArray(owner.afterActions.size) { cursors[it] ?: -1 })
        val run = active ?: return
        tag.put("active", run.save())
        tag.putInt("index", index)
        tag.putLong("deadline", deadline)
        tag.putBoolean("passed", passed)
        childId?.let { tag.putUUID("child", it) }
        tag.putInt("selected", selected)
    }

    fun load(tag: CompoundTag) {
        cancel(true)
        completed = if (tag.hasUUID("completed")) tag.getUUID("completed") else null
        tag.getIntArray("cursors").take(owner.afterActions.size).forEachIndexed { i, value ->
            if (value >= 0) cursors[i] = value
        }
        active = Activation.load(tag.getCompound("active")) ?: return
        index = tag.getInt("index").coerceIn(0, owner.afterActions.size)
        deadline = tag.getLong("deadline")
        passed = tag.getBoolean("passed")
        childId = if (tag.hasUUID("child")) tag.getUUID("child") else null
        selected = tag.getInt("selected")
    }
}
