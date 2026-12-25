package dev.dominiklol.brokenportals.impl.action

import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.gui.StatusLine
import dev.dominiklol.brokenportals.impl.editor.PortalEditorServer
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.network.PacketSender
import java.util.*

object PortalActionServer {
    private const val MAX_DISTANCE = 128.0

    fun handleRequest(player: ServerPlayer, pos: BlockPos) {
        val be = editable(player, pos) ?: return
        send(player, be, open = true, extra = emptyList())
    }

    fun handleApply(player: ServerPlayer, pos: BlockPos, config: ActionConfig, test: Boolean) {
        val be = editable(player, pos) ?: return
        val messages = apply(player, be, config).toMutableList()
        if (test && messages.none { it.level == StatusLine.ERROR }) {
            val level = be.level as? ServerLevel
            val problem = if (level == null) "No level" else be.completionAccessProblem(player, level) ?: be.activateFor(level, player)
            messages += if (problem == null) StatusLine.ok("Fired") else StatusLine.error(problem)
        }
        send(player, be, open = false, extra = messages)
    }

    fun handleReset(player: ServerPlayer, pos: BlockPos) {
        val be = editable(player, pos) ?: return
        val level = be.level as? ServerLevel ?: return
        val problem = be.reset(level, player)
        val msg = if (problem == null) StatusLine.ok("Reset the action's motion and After action changes")
        else StatusLine.warn(problem)
        send(player, be, open = false, extra = listOf(msg))
    }

    private fun editable(player: ServerPlayer, pos: BlockPos): PortalActionBlockEntity? {
        if (!player.isCreative) return null
        val level = player.serverLevel()
        if (!level.isLoaded(pos)) return null
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_DISTANCE * MAX_DISTANCE) return null
        return level.getBlockEntity(pos) as? PortalActionBlockEntity
    }

    private fun send(player: ServerPlayer, be: PortalActionBlockEntity, open: Boolean, extra: List<StatusLine>) {
        val dim = be.level?.dimension()?.location()?.toString() ?: return
        val state = ActionState(be.blockPos.asLong(), dim, snapshot(be), extra + status(be), open)
        PacketSender.sendToPlayer(player, BPPackets.ACTION_STATE_PACKET.of(state))
    }

    fun snapshot(be: PortalActionBlockEntity): ActionConfig {
        val home = be.level!!.dimension()
        return ActionConfig(
            be.triggerAreas,
            ActionTarget(be.target != null, (be.target ?: be.blockPos).asLong(), (be.targetDim ?: home).location().toString()),
            ActionMove(
                be.doRoll, be.roll, be.doRight, be.right, be.doUp, be.up, be.doFront, be.front, be.relative, be.partnerToo,
                be.continuous, be.single, be.doWidth, be.width, be.doHeight, be.height,
            ),
            ActionTiming(be.seconds, be.easeType, be.easeMode),
            ActionSound(be.sound != null, be.sound?.toString() ?: "", be.soundVolume.toDouble(), be.soundPitch.toDouble()),
            be.loop,
            be.actionName,
            be.afterActions.map { it.mapTargets(be::absolute) },
        )
    }

    private fun apply(player: ServerPlayer, be: PortalActionBlockEntity, c: ActionConfig): List<StatusLine> {
        val level = be.level as? ServerLevel ?: return listOf(StatusLine.error("Action block has no level"))
        if (c.boxes.size > PortalActionBlockEntity.MAX_TRIGGER_AREAS) {
            return listOf(StatusLine.error("Choose up to ${PortalActionBlockEntity.MAX_TRIGGER_AREAS} trigger areas"))
        }
        if (c.after.size > PortalActionBlockEntity.MAX_AFTER_ACTIONS) {
            return listOf(StatusLine.error("Choose up to ${PortalActionBlockEntity.MAX_AFTER_ACTIONS} after actions"))
        }
        val after = mutableListOf<ActionAfter>()
        for ([index, action] in c.after.withIndex()) {
            val effect = action.effect
            if (effect == ActionPost.NONE) continue
            fun error(message: String) = listOf(StatusLine.error("After action ${index + 1}: $message"))

            if (action.ticks !in 0..ActionAfter.MAX_TICKS || effect == ActionPost.WAIT && action.ticks == 0)
                return error("Wait must be 1–12000 ticks")

            if (effect == ActionPost.EMIT_EVENT && (action.event.isBlank() || action.event.length > 64))
                return error("Enter an event name (1–64 characters)")

            if (effect.multiple && action.choices.size !in 1..ActionAfter.MAX_CHOICES)
                return error("Pick 1–32 choices")

            if (action.choices.size > ActionAfter.MAX_CHOICES) return error("Too many choices")

            if (action.choices.distinct().size != action.choices.size) return error("Duplicate choice")

            val refs = mutableListOf<ActionTarget>()
            var master: PortalControllerBlockEntity? = null

            for (ref in action.targets()) {
                if (!ref.set && effect.allowsSelf) {
                    refs += ActionTarget(false, 0L, "")
                    continue
                }
                if (!ref.set && (effect.actionBlock || effect.multiple)) return error("Pick a target")

                (val set, val pos1 = pos, val dim1 = dim) = if (ref.set) ref else c.target

                if (!set) return error("Choose a controller")

                val pos = BlockPos.of(pos1)
                val id = ResourceLocation.tryParse(dim1) ?: return error("Invalid dimension")
                val dim = ResourceKey.create(Registries.DIMENSION, id)
                val dest = level.server.getLevel(dim) ?: return error("Unknown dimension")

                if (!dest.isInWorldBounds(pos) || !player.mayInteract(dest, pos)) return error("Cannot edit the target")
                if (effect.actionBlock && pos == be.blockPos && dest === level) return error("Choose another action")

                if (dest.isLoaded(pos)) {
                    val target = dest.getBlockEntity(pos)
                    if (effect.actionBlock) {
                        if (target !is PortalActionBlockEntity) return error("Choose an Action Block")
                        if (effect == ActionPost.RESTORE) {
                            val portal = target.targetController(dest) ?: return error("Load the motion target")
                            val partner = if (target.partnerToo) portal.partner(level.server) else null
                            for (part in listOfNotNull(portal, partner)) {
                                if (!player.mayInteract(part.level as ServerLevel, part.blockPos)) return error("Cannot restore this portal")
                            }
                        }
                    } else {
                        if (target !is PortalControllerBlockEntity) return error("Choose a portal controller")
                        val partner = if (effect.requiresPair || effect == ActionPost.SET_ENTRANCE) target.partner(level.server) else null
                        if (partner != null && !player.mayInteract(partner.level as ServerLevel, partner.blockPos))
                            return error("Cannot edit the linked controller")
                        if (effect == ActionPost.SET_ENTRANCE) {
                            if (partner == null || !PortalApi.isEntrance(target) || !PortalApi.isMaster(partner))
                                return error("Pick an entrance linked to a loaded master")
                            if (master != null && master !== partner) return error("Use entrances from one master")
                            master = partner
                        }
                        if (effect == ActionPost.CLEAR_ENTRANCE && !PortalApi.isMaster(target)) return error("Pick a master")
                    }
                } else if (effect.route || effect == ActionPost.RESTORE) return error("Load this target before applying")
                val offset = be.controllerOffset(pos) ?: return error("Target too far away")
                refs += if (ref.set) ActionTarget(true, offset.asLong(), if (dest === level) "" else id.toString())
                    else ActionTarget(false, 0L, "")
            }

            after += action.copy(
                target = if (effect.multiple || refs.isEmpty()) ActionTarget(false, 0L, "") else refs.single(),
                choices = if (effect.multiple) refs else emptyList(),
                event = if (effect == ActionPost.EMIT_EVENT) action.event.trim() else ""
            )
        }

        val sound = if (c.sound.set) {
            ResourceLocation.tryParse(c.sound.id.trim())
                ?: return listOf(StatusLine.error("Invalid sound id: ${c.sound.id}"))
        } else null

        val motionTarget = if (c.target.set) BlockPos.of(c.target.pos) else null
        val motionDim = if (motionTarget != null) {
            val key = ResourceLocation.tryParse(c.target.dim)?.let { ResourceKey.create(Registries.DIMENSION, it) }
                ?: return listOf(StatusLine.error("Invalid dimension id: ${c.target.dim}"))
            val dest = level.server.getLevel(key) ?: return listOf(StatusLine.error("Unknown dimension: ${c.target.dim}"))
            if (!dest.isInWorldBounds(motionTarget)) return listOf(StatusLine.error("Target is outside the world"))
            key.takeIf { it != level.dimension() }
        } else null

        if (motionTarget != null) {
            val dest = level.server.getLevel(motionDim ?: level.dimension()) ?: return listOf(StatusLine.error("Unknown dimension"))
            if (!player.mayInteract(dest, motionTarget)) return listOf(StatusLine.error("Cannot edit motion target"))

            if (c.move.doWidth || c.move.doHeight) {
                val portal = if (dest.isLoaded(motionTarget)) dest.getBlockEntity(motionTarget) as? PortalControllerBlockEntity else null

                if (portal != null) {
                    be.sizeMotionProblem(portal)?.let { return listOf(StatusLine.error(it)) }

                    if (c.move.partner) {
                        val partner = portal.partner(level.server) ?: return listOf(StatusLine.error("Load the partner to resize both controllers"))
                        be.sizeMotionProblem(partner)?.let { return listOf(StatusLine.error(it)) }

                        if (!player.mayInteract(partner.level as ServerLevel, partner.blockPos))
                            return listOf(StatusLine.error("Cannot resize the motion target’s partner"))
                    }
                }
            }
        }
        if (!be.release(level)) {
            return listOf(StatusLine.error("Load the animated controller before editing this running action"))
        }

        be.target = motionTarget
        be.targetDim = motionDim
        be.sound = sound
        be.soundVolume = c.sound.volume.finite(1.0).coerceIn(0.0, PortalActionBlockEntity.MAX_SOUND_VOLUME).toFloat()
        be.soundPitch = c.sound.pitch.finite(1.0).coerceIn(0.5, 2.0).toFloat()
        val max = PortalActionBlockEntity.MAX_SIZE
        val off = PortalActionBlockEntity.MAX_OFFSET
        val shift = PortalControllerBlockEntity.MAX_SHIFT

        be.triggerAreas = c.boxes.map { (val sizeX, val sizeY, val sizeZ, val offsetX, val offsetY, val offsetZ) ->
            ActionBox(
                sizeX.finite(3.0).coerceIn(0.1, max),
                sizeY.finite(3.0).coerceIn(0.1, max),
                sizeZ.finite(3.0).coerceIn(0.1, max),
                offsetX.finite(0.0).coerceIn(-off, off),
                offsetY.finite(0.0).coerceIn(-off, off),
                offsetZ.finite(0.0).coerceIn(-off, off),
            )
        }

        be.actionName = c.name
        be.afterActions = after

        (val doRoll, val roll, val doRight, val right, val doUp, val up, val doFront, val front, val relative, val partner, val continuous, val single) = c.move
        val looping = continuous && c.loop.enabled
        val rate = continuous && !looping
        val rollMax = if (rate) PortalActionBlockEntity.MAX_ROLL_RATE else 3600.0
        val shiftMax = if (rate) PortalActionBlockEntity.MAX_SHIFT_RATE else shift

        be.doRoll = doRoll; be.roll = roll.finite(0.0).coerceIn(-rollMax, rollMax)
        be.doRight = doRight; be.right = right.finite(0.0).coerceIn(-shiftMax, shiftMax)
        be.doUp = doUp; be.up = up.finite(0.0).coerceIn(-shiftMax, shiftMax)
        be.doFront = doFront; be.front = front.finite(0.0).coerceIn(-shiftMax, shiftMax)
        val sizeMax = if (rate) PortalActionBlockEntity.MAX_SHIFT_RATE else PortalEditorServer.MAX_SIZE
        val sizeMin = if (rate || relative) -sizeMax else 0.0
        be.doWidth = c.move.doWidth; be.width = if (be.doWidth) c.move.width.finite(0.0).coerceIn(sizeMin, sizeMax) else 0.0
        be.doHeight = c.move.doHeight; be.height = if (be.doHeight) c.move.height.finite(0.0).coerceIn(sizeMin, sizeMax) else 0.0
        be.relative = relative
        be.partnerToo = partner
        be.continuous = continuous
        be.single = single
        be.loop = ActionLoop(
            c.loop.enabled,
            c.loop.seconds.finite(2.0).coerceIn(ActionLoop.MIN_SECONDS, PortalActionBlockEntity.MAX_SECONDS),
            c.loop.roll.finite(0.0).coerceIn(-3600.0, 3600.0),
            c.loop.right.finite(0.0).coerceIn(-shift, shift),
            c.loop.up.finite(0.0).coerceIn(-shift, shift),
            c.loop.front.finite(0.0).coerceIn(-shift, shift),
            if (be.doWidth && looping) c.loop.width.finite(0.0).coerceIn(sizeMin, sizeMax) else c.loop.width.finite(0.0).coerceIn(-PortalEditorServer.MAX_SIZE, PortalEditorServer.MAX_SIZE),
            if (be.doHeight && looping) c.loop.height.finite(0.0).coerceIn(sizeMin, sizeMax) else c.loop.height.finite(0.0).coerceIn(-PortalEditorServer.MAX_SIZE, PortalEditorServer.MAX_SIZE),
        )

        be.seconds = c.timing.seconds.finite(1.0).coerceIn(0.0, PortalActionBlockEntity.MAX_SECONDS)
        be.easeType = c.timing.easeType.coerceIn(0, PortalEasing.TYPES.size - 1)
        be.easeMode = c.timing.easeMode.coerceIn(0, PortalEasing.MODES.size - 1)

        be.syncTriggerOccupancy(level)
        be.markChanged()
        return listOf(StatusLine.ok("Applied"))
    }

    private fun Double.finite(fallback: Double) = if (isFinite()) this else fallback

    fun status(be: PortalActionBlockEntity): List<StatusLine> {
        val out = mutableListOf<StatusLine>()
        val level = be.level as? ServerLevel ?: return out

        be.sequenceProblem?.let { out += StatusLine.error(it) }
        val count = be.triggerAreas.size
        out += StatusLine.info("$count trigger area${if (count == 1) "" else "s"}")
        out += if (be.continuous) StatusLine.info("Runs while any trigger area is occupied")
        else StatusLine.info("Fires when the trigger areas go from empty to occupied")
        if (be.single) {
            out += if (be.firedOnce) StatusLine.warn("Single trigger already used. Apply again to re-arm it")
            else StatusLine.info(if (be.continuous) "Single trigger: runs during the first stay" else "Single trigger: fires on the first entry")
        }
        if (be.afterActions.isNotEmpty()) {
            val count = be.afterActions.size
            out += StatusLine.info("$count after action${if (count == 1) "" else "s"} configured")
            be.completionProblem(level)?.let { out += StatusLine.warn(it) }
        }

        val looping = be.continuous && be.loop.enabled
        val unit = if (be.continuous && !looping) "/s" else ""

        val parts = buildList {
            fun value(start: Double, end: Double) = if (looping) "${sign(start)} → ${sign(end)}" else sign(end)
            if (be.doRoll) add("roll ${value(be.loop.roll, be.roll)}°$unit")
            if (be.doRight) add("right ${value(be.loop.right, be.right)}$unit")
            if (be.doUp) add("up ${value(be.loop.up, be.up)}$unit")
            if (be.doFront) add("front ${value(be.loop.front, be.front)}$unit")
            if (be.doWidth) add("width ${value(be.loop.width, be.width)}$unit")
            if (be.doHeight) add("height ${value(be.loop.height, be.height)}$unit")
        }

        if (parts.isEmpty()) {
            out += if (be.afterActions.isEmpty()) StatusLine.warn("Choose motion or add an after action")
                else StatusLine.info("After actions only")
        } else if (looping) {
            out += StatusLine.info("Loops ${parts.joinToString(", ")} every ${fmt(be.loop.seconds)} s")
        } else if (be.continuous) {
            out += StatusLine.info("Changes by ${parts.joinToString(", ")}. Apply + test runs it for ${fmt(be.seconds)} s")
        } else {
            val how = if (be.relative) "by" else "to"
            val ease = "${PortalEasing.TYPES[be.easeType]} ${PortalEasing.MODES[be.easeMode].lowercase(Locale.ROOT)}"
            out += StatusLine.info("Moves $how ${parts.joinToString(", ")} over ${fmt(be.seconds)} s ($ease)")
        }

        be.sound?.let { id ->
            out += StatusLine.info("Plays $id at the animated portal plane (volume ${fmt(be.soundVolume.toDouble())}, pitch ${fmt(be.soundPitch.toDouble())})")
            if (!BuiltInRegistries.SOUND_EVENT.containsKey(id)) {
                out += StatusLine.warn("$id isn't a registered sound; it only plays if a resource pack defines it")
            }
        }

        val pos = be.target
        if (pos == null) {
            if (be.hasMotion) out += StatusLine.warn("No target controller")
            return out
        }
        val dim = be.targetDim ?: level.dimension()
        val where = pos.toShortString() + if (dim != level.dimension()) " in ${dim.location()}" else ""
        val dest = level.server.getLevel(dim)
        when {
            dest == null -> out += StatusLine.error("Target dimension ${dim.location()} doesn't exist")

            !dest.isLoaded(pos) -> out += StatusLine.warn("Target at $where isn't loaded: it can only fire while it is")

            else -> {
                val c = dest.getBlockEntity(pos) as? PortalControllerBlockEntity

                if (c == null) {
                    out += StatusLine.error("No portal controller at $where")
                } else {
                    out += StatusLine.ok("Targets the controller at $where")
                    val sh = c.shift
                    out += StatusLine.info("It's at roll ${fmt(c.roll.toDouble())}°, shift right ${fmt(sh.x)}, up ${fmt(sh.y)}, front ${fmt(sh.z)}")

                    val mine = c.layers.count { it.owner == be.owner }
                    val others = c.layers.size - mine

                    if (mine > 0) out += StatusLine.info("This action is moving it right now")
                    if (others > 0) out += StatusLine.info("$others other action${if (others == 1) " is" else "s are"} moving it too; the moves add up")
                    if (PortalMotions.hasContribution(c, be.owner)) out += StatusLine.info("Reset undoes only this action's changes")
                    if (be.hasSizeMotion) {
                        be.sizeMotionProblem(c)?.let { out += StatusLine.warn(it) }
                        out += StatusLine.info(if (be.partnerToo) "Both controllers resize" else "Only the target aperture resizes")
                    }
                    if (be.partnerToo) {
                        out += if (c.partner(level.server) != null) StatusLine.info("Its partner moves the same way")
                        else StatusLine.warn("Partner too: the partner isn't loaded or linked back")
                    }
                }
            }
        }
        return out
    }

    private fun fmt(v: Double): String = "%.2f".format(Locale.ROOT, v).trimEnd('0').trimEnd('.')
    private fun sign(v: Double): String = if (v > 0) "+${fmt(v)}" else fmt(v)
}
