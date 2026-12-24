package dev.dominiklol.brokenportals.api

import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.state.BlockState
import net.thebrokenscript.brokencore.api.event.Cancelable
import net.thebrokenscript.brokencore.api.event.GameEvent
import java.util.*

object BPEvents {
    /** Fires on the server when a player successfully triggers a portal teleport (controller doesn't need a name). */
    @JvmField
    val PORTAL_TELEPORT = GameEvent<PortalTeleport>()

    /** Fires on the server when a player successfully triggers a named action. */
    @JvmField
    val ACTION_ACTIVATION = GameEvent<ActionActivation>()

    /** An explicit server-side sequence step. API activations may have no player. */
    @JvmField
    val ACTION_EVENT = GameEvent<ActionEvent>()

    class ActionEvent(
        val eventName: String,
        val action: PortalActionBlockEntity,
        val player: ServerPlayer?,
        val target: PortalControllerBlockEntity?,
        val level: ServerLevel,
        val playerId: UUID?,
    )

    class ActionActivation(
        val name: String,
        val action: PortalActionBlockEntity,
        val player: ServerPlayer,
    )

    open class PortalTeleport @JvmOverloads constructor(
        val player: Player,
        val face: Direction,
        val from: PortalControllerBlockEntity,
        val to: PortalControllerBlockEntity,
        override var canceled: Boolean = false,
    ) : Cancelable {
        /** Entrance name at the time of the event, or an empty string. */
        val fromName: String = from.portalName

        /** Exit name at the time of the event, or an empty string. */
        val toName: String = to.portalName

        val fromState: BlockState get() = from.blockState
        val toState: BlockState get() = to.blockState
    }
}