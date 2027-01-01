package dev.dominiklol.brokenportals.impl.builder

import dev.dominiklol.brokenportals.api.PortalOrientation
import dev.dominiklol.brokenportals.api.PortalPlacement
import dev.dominiklol.brokenportals.api.PortalResult
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.handling.PortalCrossings
import dev.dominiklol.brokenportals.impl.phys.PortalCollision
import dev.dominiklol.brokenportals.impl.editor.PortalEditorServer
import dev.dominiklol.brokenportals.impl.registry.BPItems
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.ryanhcode.sable.companion.SableCompanion
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal object PortalBuilderServer {
    private const val LOOSE = "The controller has to touch a block of the contraption"

    fun chooseMode(player: ServerPlayer, mode: Int, grabDistance: Double = -1.0, grabSnap: Int = 0) {
        if (!player.isCreative || !player.mainHandItem.`is`(BPItems.LINKER)) return

        val stack = player.mainHandItem

        if (mode == PortalBuilderModeRequest.GRAB_PLANE_CLICK) {
            if (PortalBuilderState.mode(stack) == PortalBuilderMode.GRAB_PLANE) {
                val snap = PortalBuilderGrab.Snap.entries.getOrNull(grabSnap) ?: return
                if (grabDistance != -1.0 && grabDistance !in 0.0..PortalBuilderGrab.REACH) return
                grabPlane(player, stack, grabDistance, snap)
            }
            return
        }

        if (mode == PortalBuilderModeRequest.CLEAR_SELECTION) {
            val first = PortalBuilderState.pair(stack)
            if (first == null && PortalBuilderState.selected(stack) == null) return
            PortalBuilderState.clearSelection(stack)
            message(player, if (PortalBuilderState.mode(stack) == PortalBuilderMode.GRAB_PLANE) "Grab cancelled" else if (first == null) "Selection cleared" else
                "Pair cancelled. First portal is at ${first.pos.toShortString()} in ${first.dim}")
            return
        }

        val value = PortalBuilderMode.fromId(mode) ?: return
        if (value != PortalBuilderState.mode(stack)) PortalBuilderState.setMode(stack, value)
        message(player, "${value.label}: ${value.hint}")
    }

    fun useAir(player: ServerPlayer, stack: ItemStack) {
        if (!player.isCreative) return

        val mode = PortalBuilderState.mode(stack)

        if (mode == PortalBuilderMode.BUILD) return

        if (mode == PortalBuilderMode.GRAB_PLANE) return grabPlane(player, stack)

        val level = player.serverLevel()
        val selected = PortalBuilderState.selected(stack)?.takeIf { it.dim == level.dimension().location().toString() }
        val creating = mode == PortalBuilderMode.CREATE || mode == PortalBuilderMode.CREATE_PAIR
        val placing = creating || mode == PortalBuilderMode.MOVE_CONTROLLER || mode == PortalBuilderMode.COPY
        val space = if (selected == null || !placing) PortalBuilderSpace.world(player)
            else PortalBuilderSpace.at(level, selected.pos) ?: return lostContraption(player, stack)

        if (mode == PortalBuilderMode.MIRROR) return message(player, "Right-click an unlinked portal controller")
        if (!creating && mode != PortalBuilderMode.OPENING && mode != PortalBuilderMode.MOVE_CONTROLLER && mode != PortalBuilderMode.COPY) {
            message(player, "Sneak + right-click to change tool mode")
            return
        }

        (val first, val second) = PortalBuilderSelection.airTarget(player, space, if (creating) selected else null)
            ?: return message(player, "Look at the selected plane")

        if (!level.isLoaded(first)) return message(player, "Target is in an unloaded chunk")
        val targetState = level.getBlockState(first)
        if (!targetState.canBeReplaced()) return message(player, "Aim at a clear block")

        val hit = level.clip(ClipContext(
            player.eyePosition, Vec3.atCenterOf(first),
            ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, player,
            )
        )

        if (hit.type != HitResult.Type.MISS) return message(player, "The target is obstructed")
        use(player, stack, first, second)
    }

    fun use(player: ServerPlayer, stack: ItemStack, clicked: BlockPos, face: Direction) {
        val mode = PortalBuilderState.mode(stack)
        if (mode == PortalBuilderMode.BUILD) return
        val level = player.serverLevel()

        val portals = listOfNotNull(
            PortalApi.find(player.server, level.dimension(), clicked),
            PortalBuilderState.selected(stack)?.let { loaded(player, it) },
            PortalBuilderState.pair(stack)?.let { loaded(player, it) },
        )

        PortalBuildHistory.record(player, stack, mode.label.lowercase(), portals) { useNow(player, stack, clicked, face) }
    }

    private fun loaded(player: ServerPlayer, selection: PortalBuilderState.Selection): PortalControllerBlockEntity? {
        val id = ResourceLocation.tryParse(selection.dim) ?: return null
        return PortalApi.find(player.server, ResourceKey.create(Registries.DIMENSION, id), selection.pos)
    }

    private fun useNow(player: ServerPlayer, stack: ItemStack, clicked: BlockPos, face: Direction) {
        val level = player.serverLevel()

        if (!player.isCreative) return
        if (PortalBuilderState.mode(stack) == PortalBuilderMode.GRAB_PLANE) return grabPlane(player, stack)
        if (!level.isLoaded(clicked)) return message(player, "Target is in an unloaded chunk")
        if (!player.mayInteract(level, clicked)) return message(player, "You cannot build here")

        val mode = PortalBuilderState.mode(stack)
        val selected = PortalBuilderState.selected(stack)
        val dim = level.dimension().location().toString()
        val space = PortalBuilderSpace.at(level, clicked) ?: return message(player, "This contraption is not available")

        if (selected != null && selected.dim == dim &&
            (mode == PortalBuilderMode.CREATE || mode == PortalBuilderMode.CREATE_PAIR) &&
            !PortalBuilderSpace.same(level, clicked, selected.pos)
        ) {
            val own = PortalBuilderSpace.at(level, selected.pos) ?: return lostContraption(player, stack)

            (val first, val second) = PortalBuilderSelection.airTarget(player, own, selected)
                ?: return message(player, "Look at the selected plane")

            if (!PortalBuilderSpace.same(level, first, selected.pos)) return message(player, "Look at the selected plane")

            return use(player, stack, first, second)
        }

        val orientation = PortalBuilderSelection.orientation(face, space.horizontal(player))
        val cell = PortalBuilderSelection.cell(level, clicked, face)

        fun select(pos: BlockPos, o: PortalOrientation = orientation) {
            PortalBuilderState.select(stack, PortalBuilderState.Selection(pos, dim, o))
        }

        if (mode == PortalBuilderMode.CREATE || mode == PortalBuilderMode.CREATE_PAIR || mode == PortalBuilderMode.OPENING) {
            val opening = if (mode == PortalBuilderMode.OPENING) {
                val front = Direction.getNearest(space.vector(player.lookAngle)).opposite
                PortalBuilderSelection.detect(level, cell, PortalBuilderSelection.orientation(front, space.horizontal(player)))
            } else {
                if (selected == null || selected.dim != dim) {
                    select(cell)
                    message(player, "First corner selected")
                    return
                }
                PortalBuilderSelection.rectangle(level, selected.pos, cell, selected.orientation)
            }
            if (opening == null) {
                message(player, "Needs a clear rectangle without blocks in it, at most 32 × 32")
                return
            }
            if (!player.mayInteract(level, opening.pos)) return message(player, "You cannot place the controller here")
            val pending = PortalBuilderState.pair(stack)
            val first = if (mode == PortalBuilderMode.CREATE_PAIR && pending != null) {
                resolve(player, pending) ?: run {
                    message(player, "First controller is missing or unavailable")
                    return
                }
            } else null
            val reversed = first != null && first.side != PortalSide.BACK &&
                    (opening.backed || first.side != PortalSide.BOTH)
            (val pos, val orientation1 = orientation, val shape, val backed) = if (reversed) opening.reversed() else opening
            val side = when {
                !backed -> PortalSide.BOTH
                reversed -> PortalSide.BACK
                else -> PortalSide.FRONT
            }
            val placement = PortalPlacement(
                level, pos, orientation1.front, orientation1.top,
                shape = shape, side = side,
            )
            if (!opening.hasEmptyAnchor(level)) return message(player, "Controller needs air at ${opening.pos.toShortString()}")
            if (!opening.attached) return message(player, LOOSE)
            if (first != null && PortalApi.fixedShape(first)?.sameSizeAs(opening.shape) != true) {
                message(player, "The second opening must match the first")
                return
            }
            when (val result = PortalApi.create(placement)) {
                is PortalResult.Err -> report(player, result)
                is PortalResult.Ok -> {
                    val portal = result.value
                    PortalApi.setPassThrough(portal, opening.backed)
                    if (first != null) {
                        val link = PortalApi.link(first, portal)
                        if (link is PortalResult.Err) {
                            PortalApi.remove(portal)
                            report(player, link)
                            return
                        }
                    }
                    PortalBuilderState.select(stack, null)
                    PortalBuilderState.pair(stack, if (mode == PortalBuilderMode.CREATE_PAIR && first == null)
                        PortalBuilderState.Selection(portal.blockPos, dim, portal.orientation, opening.size) else null)
                    message(player, if (mode == PortalBuilderMode.CREATE_PAIR && first == null)
                        "First portal created; select the second opening" else "Portal created")
                }
            }
            return
        }

        if (selected != null && (mode == PortalBuilderMode.MOVE_CONTROLLER || mode == PortalBuilderMode.COPY)) {
            val source = resolve(player, selected) ?: run {
                message(player, "Selected controller is missing or unavailable")
                return
            }
            if (!player.mayInteract(level, cell) || !level.isLoaded(cell) || !level.getBlockState(cell).isAir) {
                message(player, "Choose an empty loaded block")
                return
            }
            val moved = source.blockPos.takeIf { mode == PortalBuilderMode.MOVE_CONTROLLER }
            if (!PortalBuilderSpace.attached(level, cell, moved)) return message(player, LOOSE)
            if (mode == PortalBuilderMode.MOVE_CONTROLLER && source.level === level &&
                !PortalBuilderSpace.same(level, cell, source.blockPos)
            ) return message(player, "Move the controller within its own contraption or world")
            val result = if (mode == PortalBuilderMode.MOVE_CONTROLLER) {
                if (source.level !== level) {
                    message(player, "Move the controller within its original dimension")
                    return
                }
                PortalApi.relocate(source, cell).also { if (it is PortalResult.Ok) PortalBuildHistory.created(it.value) }
            } else PortalApi.copy(source, level, cell, orientation)
            report(player, result)
            if (result.isOk && mode == PortalBuilderMode.MOVE_CONTROLLER) PortalBuilderState.select(stack, null)
            return
        }

        val portal = PortalApi.find(level.server, level.dimension(), clicked) ?: run {
            message(player, "Select a portal controller")
            return
        }
        when (mode) {
            PortalBuilderMode.BUILD, PortalBuilderMode.GRAB_PLANE -> return
            PortalBuilderMode.SET_MASTER -> {
                if (portal.linkMode == PortalLinkMode.MASTER) return message(player, "This controller is already a master")
                if (portal.linkedPos != null) return message(player, "Unlink this controller before making it a master")
                val error = PortalRoutes.configure(portal, PortalLinkMode.MASTER, null)
                message(player, error ?: "N:1 master set. Add entrances, then travel through one or set a default")
            }
            PortalBuilderMode.ADD_ENTRANCE, PortalBuilderMode.SET_DEFAULT -> {
                if (selected == null) {
                    if (portal.linkMode != PortalLinkMode.MASTER) return message(player, "Choose an N:1 master first")
                    select(clicked, portal.orientation)
                    return message(player, "Master selected. Choose an entrance controller")
                }
                val master = resolve(player, selected) ?: return message(player, "Master controller is unavailable")
                if (master.linkMode != PortalLinkMode.MASTER) return message(player, "Selected controller is no longer a master")
                val add = mode == PortalBuilderMode.ADD_ENTRANCE
                if (add && portal.linkMode == PortalLinkMode.MASTER) return message(player, "Choose an entrance instead of a master")
                if (add && portal.linkMode == PortalLinkMode.PAIR && portal.linkedPos != null) {
                    return message(player, "Unlink this controller before making it an entrance")
                }
                val error = if (add) PortalRoutes.configure(portal, PortalLinkMode.ENTRANCE, master)
                    else PortalRoutes.configure(master, PortalLinkMode.MASTER, portal)
                if (error == null && !add) PortalBuilderState.select(stack, null)
                message(player, error ?: if (add) "Entrance added. Click another controller to add it" else "Default entrance set")
            }

            PortalBuilderMode.LINK -> {
                if (selected == null) {
                    select(clicked, portal.orientation)
                    message(player, "Select the other controller")
                } else {
                    val first = resolve(player, selected) ?: return message(player, "First controller is missing or unavailable")
                    val result = PortalApi.linkFacing(first, portal)
                    report(player, result)
                    if (result.isOk) PortalBuilderState.select(stack, null)
                }
            }

            PortalBuilderMode.MOVE_CONTROLLER, PortalBuilderMode.COPY -> {
                select(clicked, portal.orientation)
                message(player, "Select a destination block")
            }

            PortalBuilderMode.WIDER, PortalBuilderMode.NARROWER, PortalBuilderMode.TALLER, PortalBuilderMode.SHORTER -> {
                (val width, val height, val infinite) = PortalApi.fixedShape(portal) ?: return message(player, "Unsupported legacy shape")
                if (infinite) return message(player, "Infinite portals cannot be resized")
                val w = width + when (mode) {
                    PortalBuilderMode.WIDER -> 1.0
                    PortalBuilderMode.NARROWER -> -1.0
                    else -> 0.0
                }
                val h = height + when (mode) {
                    PortalBuilderMode.TALLER -> 1.0
                    PortalBuilderMode.SHORTER -> -1.0
                    else -> 0.0
                }
                if (w !in 0.0625..512.0 || h !in 0.0625..512.0) return message(player, "Size limit reached")
                report(player, PortalApi.resize(portal, w, h))
            }

            PortalBuilderMode.ROLL -> {
                if (portal.animating) return message(player, "An action is animating this portal")
                report(player, PortalApi.setRoll(portal, PortalApi.roll(portal) + 15f))
            }

            PortalBuilderMode.PITCH -> report(player, PortalApi.rotatePitch(portal, 1))

            PortalBuilderMode.YAW -> report(player, PortalApi.rotateYaw(portal, 1))

            PortalBuilderMode.OFFSET_FORWARD, PortalBuilderMode.OFFSET_BACK -> report(player, PortalApi.setPlaneOffset(
                portal, portal.planeOffset + if (mode == PortalBuilderMode.OFFSET_FORWARD) 0.0625 else -0.0625,
            ))

            PortalBuilderMode.SHIFT -> {
                val step = portal.orientation.matrix.transpose().transform(Vec3.atLowerCornerOf(face.normal)).scale(0.25)
                report(player, PortalApi.setShift(portal, portal.shift.add(step)))
            }

            PortalBuilderMode.SIDE -> {
                PortalApi.setSide(portal, PortalSide.entries[(PortalApi.side(portal).ordinal + 1) % PortalSide.entries.size])
                message(player, "Side: ${PortalApi.side(portal)}")
            }

            PortalBuilderMode.PASS_THROUGH -> {
                PortalApi.setPassThrough(portal, !portal.passThrough)
                message(player, "Pass-through: ${portal.passThrough}")
            }

            PortalBuilderMode.MIRROR -> {
                if (!portal.canMirror) return message(player, "Mirror requires an unlinked controller with N:1 disabled")
                portal.mirror = !portal.mirror
                if (portal.mirror) portal.exitOnly = false
                portal.markChanged()
                message(player, if (portal.mirror) "Mirror enabled" else "Mirror disabled")
            }

            PortalBuilderMode.EDIT -> PortalEditorServer.handleRequest(player, clicked)

            PortalBuilderMode.CONVERT -> report(player, PortalApi.convertToFixed(portal))

            PortalBuilderMode.UNLINK -> {
                PortalApi.unlink(portal)
                message(player, "Unlinked")
            }

            PortalBuilderMode.REMOVE -> {
                if (selected?.pos == clicked && selected.dim == dim) {
                    PortalApi.remove(portal)
                    PortalBuilderState.select(stack, null)
                    message(player, "Removed")
                } else {
                    select(clicked, portal.orientation)
                    message(player, "Click again to remove this controller")
                }
            }
        }
    }

    private fun grabPlane(
        player: ServerPlayer, stack: ItemStack, distance: Double = -1.0,
        snap: PortalBuilderGrab.Snap = PortalBuilderGrab.Snap.OFF,
    ) {
        val level = player.serverLevel()
        val dim = level.dimension().location().toString()
        val selected = PortalBuilderState.selected(stack)
        if (selected == null) {
            (val portal, val grip) = PortalBuilderGrab.pick(player, ServerPortalRegistry.of(level))
                ?: return message(player, "Aim at a portal plane or its controller")
            if (!player.mayInteract(level, portal.blockPos)) return message(player, "You cannot edit this controller")
            if (!PortalBuilderGrab.canMove(portal)) return message(player, "This portal cannot be grabbed while infinite, gun-created or controlled by an action")
            PortalBuilderState.select(stack, PortalBuilderState.Selection(portal.blockPos, dim, portal.orientation, grab = grip))
            return message(player, "Plane grabbed. Scroll to adjust distance, Ctrl + scroll to snap")
        }

        val grip = selected.grab
        if (grip == null || selected.dim != dim) {
            PortalBuilderState.clearSelection(stack)
            return message(player, "Grab cancelled: the original portal is unavailable")
        }
        val portal = PortalApi.find(level.server, level.dimension(), selected.pos)
        if (portal == null || !PortalBuilderGrab.canMove(portal)) {
            PortalBuilderState.clearSelection(stack)
            return message(player, "Grab cancelled: the portal is unavailable or controlled by an action")
        }
        if (!player.mayInteract(level, portal.blockPos)) return message(player, "You cannot edit this controller")
        val adjustedGrip = if (distance == -1.0) grip else grip.copy(distance = distance)
        val placement = PortalBuilderGrab.placement(portal, adjustedGrip, player.eyePosition, player.lookAngle, snap)
        if (!placement.withinLimits(level)) return message(player, "Choose a loaded position within the portal shift limit")
        if (!player.mayInteract(level, BlockPos.containing(placement.plane.center))) return message(player, "You cannot build here")

        var result: PortalResult<Unit> = PortalResult.Ok(Unit)
        PortalBuildHistory.record(player, stack, "move portal", listOf(portal)) { result = PortalApi.setShift(portal, placement.shift) }
        if (result.isOk) {
            PortalCrossings.invalidate()
            PortalCollision.invalidateGeometry(level)
            PortalBuilderState.clearSelection(stack)
            message(player, "Plane placed")
        } else report(player, result)
    }

    private fun resolve(player: ServerPlayer, selection: PortalBuilderState.Selection): PortalControllerBlockEntity? {
        val id = ResourceLocation.tryParse(selection.dim) ?: return null

        val server = player.serverLevel().server
        val level = server.getLevel(ResourceKey.create(Registries.DIMENSION, id)) ?: return null

        if (!level.isInWorldBounds(selection.pos) || !player.mayInteract(level, selection.pos)) return null

        // Blocks of contraptions can't be loaded on demand.
        return PortalApi.find(server, level.dimension(), selection.pos,
            load = !SableCompanion.INSTANCE.isInPlotGrid(level, selection.pos))
    }

    private fun lostContraption(player: ServerPlayer, stack: ItemStack) {
        PortalBuilderState.select(stack, null)
        message(player, "Selection cleared: its contraption is not available")
    }

    private fun report(player: ServerPlayer, result: PortalResult<*>) {
        message(player, when (result) {
            is PortalResult.Ok -> "Portal updated"
            is PortalResult.Err -> PortalBuildServer.explain(result.failure)
        })
    }

    private fun message(player: ServerPlayer, text: String) {
        player.displayClientMessage(Component.literal(text), true)
    }
}
