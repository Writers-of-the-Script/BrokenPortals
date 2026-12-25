package dev.dominiklol.brokenportals.impl.block

import dev.dominiklol.brokenportals.api.BPEvents
import dev.dominiklol.brokenportals.impl.action.*
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRouteData
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.HolderLookup
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.call
import net.thebrokenscript.brokencore.api.network.PacketSender
import java.util.*

class PortalActionBlockEntity(type: BlockEntityType<*>, pos: BlockPos, state: BlockState) : BlockEntity(type, pos, state) {
    internal var triggerAreas = listOf(ActionBox.DEFAULT)

    var actionName = ""
        internal set(value) {
            field = value.trim().take(MAX_NAME_LENGTH).trimEnd()
        }

    var targetOffset: BlockPos? = null

    var target: BlockPos?
        get() = targetOffset?.let { blockPos.offset(it.rotate(rotation)) }
        set(value) {
            targetOffset = value?.subtract(blockPos)?.rotate(inverse(rotation))
        }

    var targetDim: ResourceKey<Level>? = null

    var doRoll = false
    var roll = 0.0
    var doRight = false
    var right = 0.0
    var doUp = false
    var up = 0.0
    var doFront = false
    var front = 0.0
    var doWidth = false
    var width = 0.0
    var doHeight = false
    var height = 0.0

    var relative = false
    var partnerToo = false

    var continuous = false
    var loop = ActionLoop()

    var single = false
    internal var afterActions: List<ActionAfter> = emptyList()
    internal val hasSizeMotion get() = doWidth || doHeight
    internal val hasMotion get() = doRoll || doRight || doUp || doFront || hasSizeMotion

    internal fun absolute(ref: ActionTarget): ActionTarget {
        val pos = blockPos.offset(BlockPos.of(ref.pos).rotate(rotation))
        return ActionTarget(true, pos.asLong(), ref.dim.ifEmpty { level!!.dimension().location().toString() })
    }

    private var fired = false

    private var stayAllowed = false

    val firedOnce: Boolean get() = fired

    var seconds = 1.0
    var easeType = 1
    var easeMode = PortalEasing.IN_OUT

    var sound: ResourceLocation? = null
    var soundVolume = 1.0f
    var soundPitch = 1.0f

    private var occupied = false

    private var driving = false

    private var testUntil = 0L
    private var testActivation: Activation? = null
    private var queuedActivation: QueuedActivation? = null
    internal val sequence = ActionSequence(this)
    internal var sequenceProblem: String? = null
    private val afterUndo = AfterActionUndo()
    private var waitingMotion = false
    private var watchedPartner: net.minecraft.core.GlobalPos? = null

    private data class QueuedActivation(val activation: Activation, val queuedAtTick: Long)

    internal fun queueActivation(activation: Activation, await: Boolean): Boolean {
        val world = level as? ServerLevel ?: return false
        if (queuedActivation != null || (await && (sequence.running || driving || testActivation != null))) return false
        queuedActivation = QueuedActivation(activation, world.gameTime)
        setChanged()
        return true
    }

    internal fun pending(id: UUID): Boolean =
        queuedActivation?.activation?.randomUUID == id || testActivation?.randomUUID == id || sequence.owns(id)

    internal fun rearm() {
        fired = false
        setChanged()
    }

    internal fun restoreMotion(ticks: Int): Boolean {
        val world = level as? ServerLevel ?: return false
        val controller = targetController(world) ?: return false
        val partner = if (partnerToo) controller.partner(world.server) else null
        if (partnerToo && partner == null) return false
        if (driving) {
            if (!stopDrive(world)) return false
            sequence.cancel()
        }
        driving = false
        stayAllowed = false
        testUntil = 0L
        testActivation = null
        if (waitingMotion) sequence.cancel()
        waitingMotion = false
        for (portal in listOfNotNull(controller, partner)) {
            PortalMotions.restore(portal, owner, ticks, easeType, easeMode)
        }
        setChanged()
        return true
    }

    val owner: Long get() = blockPos.asLong()

    private val rotation: Rotation
        get() {
            val state = blockState
            if (!state.hasProperty(PortalActionBlock.FACING)) return Rotation.NONE
            return when (state.getValue(PortalActionBlock.FACING)) {
                Direction.EAST -> Rotation.CLOCKWISE_90
                Direction.SOUTH -> Rotation.CLOCKWISE_180
                Direction.WEST -> Rotation.COUNTERCLOCKWISE_90
                else -> Rotation.NONE
            }
        }

    private fun inverse(r: Rotation): Rotation = when (r) {
        Rotation.CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90
        Rotation.COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90
        else -> r
    }

    private fun rotateVec(v: Vec3, r: Rotation): Vec3 = when (r) {
        Rotation.CLOCKWISE_90 -> Vec3(-v.z, v.y, v.x)
        Rotation.CLOCKWISE_180 -> Vec3(-v.x, v.y, -v.z)
        Rotation.COUNTERCLOCKWISE_90 -> Vec3(v.z, v.y, -v.x)
        Rotation.NONE -> v
    }

    internal fun triggerBounds(area: ActionBox): AABB {
        val r = rotation
        val quarter = r == Rotation.CLOCKWISE_90 || r == Rotation.COUNTERCLOCKWISE_90
        val center = Vec3.atCenterOf(blockPos).add(rotateVec(Vec3(area.offsetX, area.offsetY, area.offsetZ), r))
        return AABB.ofSize(center, if (quarter) area.sizeZ else area.sizeX, area.sizeY,
            if (quarter) area.sizeX else area.sizeZ)
    }

    internal fun localTriggerArea(box: AABB): ActionBox {
        val r = rotation
        val quarter = r == Rotation.CLOCKWISE_90 || r == Rotation.COUNTERCLOCKWISE_90
        val offset = rotateVec(box.center.subtract(Vec3.atCenterOf(blockPos)), inverse(r))
        return ActionBox(if (quarter) box.zsize else box.xsize, box.ysize, if (quarter) box.xsize else box.zsize,
            offset.x, offset.y, offset.z)
    }

    internal fun retarget(level: ServerLevel, pos: BlockPos, dimension: ResourceKey<Level>): String? {
        val local = controllerOffset(pos) ?: return "The target is too far from the action"
        if (target == pos && (targetDim ?: level.dimension()) == dimension) return null
        if (driving && !stopDrive(level)) return "Load the old target before changing this running action"
        driving = false
        release(level)
        targetOffset = local
        targetDim = dimension.takeIf { it != level.dimension() }
        markChanged()
        return null
    }

    fun playSound(c: PortalControllerBlockEntity) {
        val id = sound ?: return
        val lvl = c.level as? ServerLevel ?: return
        if (soundVolume <= 0f) return

        val event = BuiltInRegistries.SOUND_EVENT
            .getHolder(ResourceKey.create(Registries.SOUND_EVENT, id))
            .map { it.value() }
            .orElseGet { SoundEvent.createVariableRangeEvent(id) }
        val p = c.portalPlane.center

        val range = event.getRange(soundVolume).toDouble()
        val data = ActionSoundPlayback(lvl.dimension().location().toString(), c.blockPos.asLong(),
            id.toString(), soundVolume, soundPitch, lvl.random.nextLong())

        val recipients = LinkedHashSet(lvl.players().filter { it.distanceToSqr(p) < range * range })
        recipients.addAll(CrossDimSender.crossViewersAt(lvl, p.x, p.z))
        recipients.addAll(CrossDimSender.crossViewersAt(lvl, c.blockPos.x.toDouble(), c.blockPos.z.toDouble()))
        for (player in recipients) PacketSender.sendToPlayer(player, BPPackets.ACTION_SOUND_PACKET.of(data))
    }

    private fun triggerOccupant(level: ServerLevel): ServerPlayer? {
        val bounds = triggerAreas.map(::triggerBounds)
        return level.players().firstOrNull { player ->
            !player.isSpectator && player.isAlive && bounds.any { it.intersects(player.boundingBox) }
        }
    }

    internal fun syncTriggerOccupancy(level: ServerLevel) {
        occupied = triggerOccupant(level) != null
    }

    private var runtimeDimension = ""

    fun serverTick(level: ServerLevel) {
        if (runtimeDimension.isNotEmpty()) {
            if (runtimeDimension != level.dimension().location().toString()) {
                driving = false
                occupied = false
                release(level)
            }
            runtimeDimension = ""
        }

        if (!driving) finishTimedAction(level)
        if (isRemoved) return

        val queued = queuedActivation?.takeUnless { it.queuedAtTick >= level.gameTime }
        if (queued != null) {
            queuedActivation = null
            setChanged()
        }
        val chained = queued != null && fire(level, queued.activation) == null
        if (chained) {
            activated(queued.activation.player?.let { level.server.playerList.getPlayer(it) })
        }

        val occupant = triggerOccupant(level)
        val entered = occupant != null && !occupied
        if (continuous) {
            if (entered) stayAllowed = !(single && fired)
            val activator = occupant?.takeIf { stayAllowed }
            val scheduled = testActivation?.takeIf { level.gameTime < testUntil }
            if (scheduled == null) testActivation = null
            val wanted = activator != null || scheduled != null
            if (wanted && !driving) {
                if (startDrive(level, scheduled ?: Activation(activator?.uuid)) == null) {
                    driving = true
                    if (activator != null && scheduled == null) triggerActivated(activator)
                }
            } else if (!wanted && driving) {
                if (stopDrive(level)) {
                    driving = false
                    waitingMotion = false
                    sequence.tick(level, afterUndo)
                    setChanged()
                }
            }
        } else {
            if (driving && stopDrive(level)) driving = false
            if (!chained && occupant != null && entered && !(single && fired) && fire(level, Activation(occupant.uuid)) == null) {
                triggerActivated(occupant)
            }
        }
        occupied = occupant != null
    }

    private fun finishTimedAction(level: ServerLevel) {
        if (!sequence.running) return

        if (waitingMotion) {
            val portal = targetController(level) ?: return
            if (portal.layers.any { it.owner == owner }) return
            val address = watchedPartner
            if (address != null) {
                val partner = portal.partner(level.server) ?: return
                if (PortalRoutes.address(partner) != address) {
                    sequence.cancel()
                    setChanged()
                    return
                }
                if (partner.layers.any { it.owner == owner }) return
            }
            waitingMotion = false
            setChanged()
        }
        sequence.tick(level, afterUndo)
    }

    private fun triggerActivated(player: ServerPlayer) {
        if (single) {
            fired = true
            setChanged()
        }
        activated(player)
    }

    private fun activated(player: ServerPlayer?) {
        val effectivelyRelative = relative || (continuous && !loop.enabled)
        val name = actionName
        if (player != null && name.isNotEmpty() && (effectivelyRelative || single)) {
            BPEvents.ACTION_ACTIVATION.call(BPEvents.ActionActivation(name, this, player))
        }
    }

    fun targetController(level: ServerLevel): PortalControllerBlockEntity? =
        blockEntityAt(level, target, targetDim) as? PortalControllerBlockEntity

    internal fun resolve(world: ServerLevel, ref: ActionTarget): BlockEntity? {
        if (!ref.set) return targetController(world)
        (val pos, val dim1 = dim) = absolute(ref)

        val dim = ResourceLocation.tryParse(dim1) ?: return null
        return blockEntityAt(world, BlockPos.of(pos), ResourceKey.create(Registries.DIMENSION, dim))
    }

    internal fun resolveStep(world: ServerLevel, step: ActionAfter, ref: ActionTarget): BlockEntity? =
        if (step.effect.allowsSelf && !ref.set) this else resolve(world, ref)

    private fun blockEntityAt(level: ServerLevel, pos: BlockPos?, dim: ResourceKey<Level>?): BlockEntity? {
        if (pos == null) return null
        val dest = level.server.getLevel(dim ?: level.dimension()) ?: return null
        if (!dest.isLoaded(pos)) return null
        return dest.getBlockEntity(pos)
    }

    internal fun controllerOffset(pos: BlockPos): BlockPos? {
        val offset = pos.subtract(blockPos).rotate(inverse(rotation))
        return offset.takeIf { BlockPos.of(it.asLong()) == it }
    }

    internal fun completionAccessProblem(player: ServerPlayer, level: ServerLevel): String? {
        if (partnerToo) {
            val partner = targetController(level)?.partner(level.server)
            if (partner != null && !player.mayInteract(partner.level as ServerLevel, partner.blockPos))
                return "You cannot edit the motion target’s partner"
        }

        for ([index, action] in afterActions.withIndex()) for (ref in action.targets()) {
            val controller = resolveStep(level, action, ref) ?: continue
            val partner = if (action.effect.requiresPair || action.effect == ActionPost.SET_ENTRANCE)
                (controller as? PortalControllerBlockEntity)?.partner(level.server) else null
            for (portal in listOfNotNull(controller, partner)) {
                val destination = portal.level as? ServerLevel ?: continue
                if (!player.mayInteract(destination, portal.blockPos)) {
                    return "After action ${index + 1}: you cannot edit the controller at ${portal.blockPos.toShortString()}"
                }
            }
        }
        return null
    }

    @JvmOverloads
    fun fire(level: ServerLevel, playSounds: Boolean = true): String? =
        fire(level, Activation(null, playSounds))

    internal fun activateFor(level: ServerLevel, player: ServerPlayer, playSounds: Boolean = true) =
        fire(level, Activation(player.uuid, playSounds))

    private fun fire(level: ServerLevel, activation: Activation): String? {
        sequenceProblem = null
        if (activation.player == null && afterActions.any { (val effect, val scope) ->
                (effect.route || effect == ActionPost.CROSSING) && scope == RouteScope.PLAYER
            }) return "Choose a triggering player for this sequence"

        if (continuous) {
            check(level)?.let { return it }
            if (driving && !stopDrive(level)) return "Load the animated controller before restarting this action"
            testUntil = level.gameTime + (seconds * 20.0).toLong().coerceAtLeast(1L)
            testActivation = activation
            driving = false
            sequence.cancel()
            setChanged()
            return null
        }

        check(level)?.let { return it }

        if (!hasMotion) {
            if (activation.playSounds && sound != null) targetController(level)?.let(::playSound)
            waitingMotion = false
            sequence.start(activation)
            return null
        }

        val be = targetController(level)!!
        val partner = if (partnerToo) be.partner(level.server) else null

        val spec = motionSpec((seconds * 20.0).toInt().coerceAtLeast(0))
        PortalMotions.start(be, owner, spec)
        if (activation.playSounds) playSound(be)
        if (partner != null) {
            PortalMotions.start(partner, owner, spec)
            if (activation.playSounds) playSound(partner)
        }
        watchCompletion(partner, activation)
        return null
    }

    private fun watchCompletion(animatedPartner: PortalControllerBlockEntity?, activation: Activation) {
        sequence.start(activation)
        waitingMotion = true
        watchedPartner = animatedPartner?.let(PortalRoutes::address)
    }

    private fun motionSpec(durationTicks: Int) = PortalMotions.Spec(
        roll.takeIf { doRoll }?.toFloat(),
        right.takeIf { doRight }, up.takeIf { doUp }, front.takeIf { doFront },
        relative, durationTicks, easeType, easeMode,
        width.takeIf { doWidth }, height.takeIf { doHeight },
    )

    private fun check(level: ServerLevel): String? {
        if (hasMotion && targetController(level) == null) return "Choose a loaded motion target"

        if (hasSizeMotion) {
            val portal = targetController(level) ?: return "Choose a loaded size target"
            sizeMotionProblem(portal)?.let { return it }

            if (partnerToo) {
                val partner = portal.partner(level.server) ?: return "Load the partner to resize both controllers"
                sizeMotionProblem(partner)?.let { return it }
            }
        }
        if (!hasMotion && afterActions.isEmpty()) return "Choose motion or add an after action"
        return completionProblem(level)
    }

    internal fun sizeMotionProblem(portal: PortalControllerBlockEntity): String? {
        val shape = portal.shape ?: return "Size actions require a fixed-size portal"
        if (shape.infinite) return "Infinite portals cannot be resized"
        return null
    }

    internal fun completionProblem(level: ServerLevel): String? {
        for ([index, action] in afterActions.withIndex()) {
            val effect = action.effect
            val prefix = "After action ${index + 1}"
            if (effect.multiple && action.choices.isEmpty()) return "$prefix needs choices"
            for (ref in action.targets()) {
                val controller = resolveStep(level, action, ref) ?: return "$prefix target unavailable"
                if (effect.actionBlock) {
                    if (controller !is PortalActionBlockEntity || (controller === this && !effect.allowsSelf)) return "$prefix needs another action"
                    continue
                }
                if (controller !is PortalControllerBlockEntity) return "$prefix needs a controller"
                if (effect.requiresPair && (controller.linkMode != PortalLinkMode.PAIR ||
                        controller.partner(level.server) == null)) return "$prefix needs both controllers loaded"
                if (effect == ActionPost.SET_ENTRANCE && controller.linkMode != PortalLinkMode.ENTRANCE)
                    return "$prefix needs an N:1 entrance"
                if (effect == ActionPost.CLEAR_ENTRANCE && controller.linkMode != PortalLinkMode.MASTER)
                    return "$prefix needs a master"
            }
        }
        return null
    }

    private fun startDrive(level: ServerLevel, activation: Activation): String? {
        check(level)?.let { return it }
        if (!hasMotion) {
            if (activation.playSounds && sound != null) targetController(level)?.let(::playSound)
            waitingMotion = false
            sequence.start(activation)
            return null
        }
        val be = targetController(level)!!
        val partner = if (partnerToo) be.partner(level.server) else null

        fun go(c: PortalControllerBlockEntity, spec: PortalMotions.Spec) {
            if (loop.enabled) {
                val period = loop.seconds.coerceIn(ActionLoop.MIN_SECONDS, MAX_SECONDS)
                PortalMotions.startLoop(c, owner, spec.copy(durationTicks = kotlin.math.round(period * 20.0).toInt()), loop)
            } else {
                PortalMotions.startContinuous(
                    c, owner, spec.roll, spec.right, spec.up, spec.front, spec.width, spec.height,
                )
            }
        }

        val spec = motionSpec(0)
        go(be, spec)
        if (activation.playSounds) playSound(be)

        if (partner != null) {
            go(partner, spec)
            if (activation.playSounds) playSound(partner)
        }
        watchCompletion(partner, activation)
        setChanged()
        return null
    }

    private fun stopDrive(level: ServerLevel): Boolean {
        if (!hasMotion) return true
        val be = targetController(level) ?: return target == null
        PortalMotions.stop(be, owner)
        be.partner(level.server)?.let { PortalMotions.stop(it, owner) }
        setChanged()
        return true
    }

    @JvmOverloads
    fun reset(level: ServerLevel, player: ServerPlayer? = null): String? {
        afterUndo.bind(level, blockPos)
        afterUndo.resetProblem(level, player)?.let { return it }
        val motionTarget = target
        val motionLevel = level.server.getLevel(targetDim ?: level.dimension())
        if (motionTarget != null && (motionLevel == null || !motionLevel.isLoaded(motionTarget))) {
            return "Load the animated controller before resetting"
        }
        val controller = targetController(level)
        val partner = controller?.partner(level.server)
        if (player != null) {
            for (portal in listOfNotNull(controller, partner)) {
                val destination = portal.level as? ServerLevel ?: continue
                if (!player.mayInteract(destination, portal.blockPos)) return "You cannot reset the animated controller or its partner"
            }
        }

        val hadPending = fired || sequence.running || queuedActivation != null || testUntil > level.gameTime
        sequence.cancel(true)
        sequenceProblem = null
        waitingMotion = false
        driving = false
        testUntil = 0L
        testActivation = null
        queuedActivation = null
        fired = false
        stayAllowed = false
        var any = hadPending
        for (portal in listOfNotNull(controller, partner)) {
            if (PortalMotions.reset(portal, owner)) any = true
        }
        if (afterUndo.reset(level)) any = true
        setChanged()
        return if (any) null else "Nothing to reset: no motion or After action changes to undo"
    }

    fun release(level: ServerLevel): Boolean {
        if (driving && !stopDrive(level)) return false
        driving = false
        sequence.cancel(true)
        sequenceProblem = null
        waitingMotion = false
        testUntil = 0L
        testActivation = null
        queuedActivation = null
        fired = false
        stayAllowed = false
        return true
    }

    override fun setRemoved() {
        sequence.detach()

        val lvl = level
        if (driving && lvl is ServerLevel && !lvl.server.isStopped) {
            if (stopDrive(lvl)) driving = false
        }
        super.setRemoved()
    }

    fun markChanged() {
        setChanged()
        level?.sendBlockUpdated(blockPos, blockState, blockState, Block.UPDATE_ALL)
    }

    override fun saveAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.saveAdditional(tag, registries)
        if (actionName.isNotEmpty()) tag.putString("actionName", actionName)
        tag.putBoolean("noTriggerAreas", triggerAreas.isEmpty())
        triggerAreas.firstOrNull()?.saveTo(tag)
        if (triggerAreas.size > 1) {
            tag.put("extraTriggerAreas", ListTag().apply { triggerAreas.drop(1).forEach { add(it.save()) } })
        }
        targetOffset?.let { tag.putLong("targetRel", it.asLong()) }
        targetDim?.let { tag.putString("targetDim", it.location().toString()) }

        tag.putBoolean("doRoll", doRoll); tag.putDouble("roll", roll)
        tag.putBoolean("doRight", doRight); tag.putDouble("right", right)
        tag.putBoolean("doUp", doUp); tag.putDouble("up", up)
        tag.putBoolean("doFront", doFront); tag.putDouble("front", front)
        tag.putBoolean("doWidth", doWidth); tag.putDouble("width", width)
        tag.putBoolean("doHeight", doHeight); tag.putDouble("height", height)
        tag.putBoolean("relative", relative)
        tag.putBoolean("partner", partnerToo)
        tag.putBoolean("continuous", continuous)
        if (loop != ActionLoop()) tag.put("loop", loop.save())
        tag.putBoolean("driving", driving)
        tag.putDouble("seconds", seconds)
        tag.putByte("ease", easeType.toByte())
        tag.putByte("mode", easeMode.toByte())
        tag.putBoolean("single", single)
        if (afterActions.isNotEmpty()) {
            tag.put("afterActions", ListTag().apply {
                for (action in afterActions) add(action.save())
            })
        }
        tag.put("sequence", CompoundTag().apply {
            putLong("owner", blockPos.asLong())
            level?.let { putString("dimension", it.dimension().location().toString()) }
            sequence.save(this)
            putBoolean("waitingMotion", waitingMotion)
            watchedPartner?.let { put("partner", PortalRouteData.writeAddress(it)) }
            queuedActivation?.let { (val activation, val queuedAtTick) ->
                put("queued", activation.save())
                putLong("queuedAt", queuedAtTick)
            }
            testActivation?.let {
                put("test", it.save())
                putLong("until", testUntil)
            }
            putBoolean("occupied", occupied)
            putBoolean("stayAllowed", stayAllowed)
        })
        afterUndo.save()?.let { tag.put("afterUndo", it) }
        tag.putBoolean("fired", fired)
        sound?.let { tag.putString("sound", it.toString()) }
        tag.putFloat("sVol", soundVolume)
        tag.putFloat("sPitch", soundPitch)
    }

    override fun loadAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.loadAdditional(tag, registries)
        actionName = tag.getString("actionName")
        triggerAreas = if (tag.getBoolean("noTriggerAreas")) emptyList() else buildList {
            add(ActionBox.load(tag))
            for (extra in tag.getList("extraTriggerAreas", Tag.TAG_COMPOUND.toInt()).take(MAX_TRIGGER_AREAS - 1)) {
                add(ActionBox.load(extra as CompoundTag))
            }
        }
        targetOffset = when {
            tag.contains("targetRel", Tag.TAG_LONG.toInt()) -> BlockPos.of(tag.getLong("targetRel"))

            tag.contains("target", Tag.TAG_LONG.toInt()) -> {
                target = BlockPos.of(tag.getLong("target"))
                targetOffset
            }

            else -> null
        }
        targetDim = if (tag.contains("targetDim", Tag.TAG_STRING.toInt())) {
            ResourceLocation.tryParse(tag.getString("targetDim"))?.let { ResourceKey.create(Registries.DIMENSION, it) }
        } else null

        doRoll = tag.getBoolean("doRoll"); roll = tag.getDouble("roll")
        doRight = tag.getBoolean("doRight"); right = tag.getDouble("right")
        doUp = tag.getBoolean("doUp"); up = tag.getDouble("up")
        doFront = tag.getBoolean("doFront"); front = tag.getDouble("front")
        doWidth = tag.getBoolean("doWidth"); width = tag.getDouble("width")
        doHeight = tag.getBoolean("doHeight"); height = tag.getDouble("height")
        relative = tag.getBoolean("relative")
        partnerToo = tag.getBoolean("partner")
        continuous = tag.getBoolean("continuous")
        loop = if (tag.contains("loop")) ActionLoop.load(tag.getCompound("loop")) else ActionLoop()
        driving = tag.getBoolean("driving")
        if (tag.contains("seconds")) seconds = tag.getDouble("seconds")
        if (tag.contains("ease")) easeType = tag.getByte("ease").toInt()
        if (tag.contains("mode")) easeMode = tag.getByte("mode").toInt()
        single = tag.getBoolean("single")
        afterActions = if (tag.contains("afterActions", Tag.TAG_LIST.toInt())) {
            tag.getList("afterActions", Tag.TAG_COMPOUND.toInt()).take(MAX_AFTER_ACTIONS).mapNotNull { entry ->
                ActionAfter.load(entry as CompoundTag)
            }
        } else listOfNotNull(ActionAfter.load(tag, legacy = true))
        val runtime = tag.getCompound("sequence").takeIf {
            it.contains("owner") && it.getLong("owner") == blockPos.asLong()
        } ?: CompoundTag()
        sequence.load(runtime)
        runtimeDimension = runtime.getString("dimension")
        waitingMotion = runtime.getBoolean("waitingMotion")
        watchedPartner = PortalRouteData.readAddress(runtime.getCompound("partner"))
        queuedActivation = Activation.load(runtime.getCompound("queued"))?.let { QueuedActivation(it, runtime.getLong("queuedAt")) }
        testActivation = Activation.load(runtime.getCompound("test"))
        testUntil = runtime.getLong("until")
        occupied = runtime.getBoolean("occupied")
        stayAllowed = runtime.getBoolean("stayAllowed")
        afterUndo.load(tag.getCompound("afterUndo"), blockPos)
        fired = tag.getBoolean("fired")
        sound = if (tag.contains("sound", Tag.TAG_STRING.toInt())) ResourceLocation.tryParse(tag.getString("sound")) else null
        soundVolume = if (tag.contains("sVol")) tag.getFloat("sVol") else 1.0f
        soundPitch = if (tag.contains("sPitch")) tag.getFloat("sPitch") else 1.0f
    }

    override fun getUpdateTag(registries: HolderLookup.Provider): CompoundTag =
        super.getUpdateTag(registries).also {
            saveAdditional(it, registries)
            it.remove("sequence")
            it.remove("afterUndo")
        }

    override fun getUpdatePacket(): ClientboundBlockEntityDataPacket = ClientboundBlockEntityDataPacket.create(this)

    companion object {
        const val MAX_AFTER_ACTIONS = 32
        const val MAX_NAME_LENGTH = 64
        const val MAX_SIZE = 128.0
        const val MAX_TRIGGER_AREAS = 32
        const val MAX_OFFSET = 64.0
        const val MAX_SECONDS = 600.0

        const val MAX_ROLL_RATE = 3600.0
        const val MAX_SHIFT_RATE = 64.0
        const val MAX_SOUND_VOLUME = 8.0
    }
}
