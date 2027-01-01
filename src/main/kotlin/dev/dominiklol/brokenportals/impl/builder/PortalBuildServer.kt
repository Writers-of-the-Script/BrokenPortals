package dev.dominiklol.brokenportals.impl.builder

import dev.dominiklol.brokenportals.api.PortalFailure
import dev.dominiklol.brokenportals.api.PortalPlacement
import dev.dominiklol.brokenportals.api.PortalResult
import dev.dominiklol.brokenportals.api.PortalRotation
import dev.dominiklol.brokenportals.api.PortalShape
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.builder.PortalBuildRequest.Action
import dev.dominiklol.brokenportals.impl.handling.PortalCrossings
import dev.dominiklol.brokenportals.impl.phys.PortalCollision
import dev.dominiklol.brokenportals.impl.registry.BPItems
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.ryanhcode.sable.companion.SableCompanion
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

internal object PortalBuildServer {
    private const val MAX_DISTANCE = 160.0
    private const val MAX_OFFSET = 64.0
    private const val SAME_SIZE = 1.0e-6

    fun handle(player: ServerPlayer, request: PortalBuildRequest) {
        val stack = player.mainHandItem
        if (!player.isCreative || !stack.`is`(BPItems.LINKER)) return
        if (request.values.size > 8 || request.values.any { !it.isFinite() }) return

        when (Action.entries.getOrNull(request.action) ?: return) {
            Action.CREATE -> create(player, stack, request)

            Action.FINISH -> if (PortalBuilderState.pair(stack) != null) {
                PortalBuilderState.pair(stack, null)
                message(player, "Kept as a single portal")
            }

            Action.CONTINUE -> {
                val portal = target(player, request.pos) ?: return
                val shape = PortalApi.fixedShape(portal)

                if (shape == null || shape.infinite || portal.linkMode != PortalLinkMode.PAIR || portal.mirror)
                    return message(player, "This portal can only be linked in the advanced tools")

                PortalBuilderState.select(stack, null)

                PortalBuilderState.pair(stack, PortalBuilderState.Selection(
                    portal.blockPos, player.serverLevel().dimension().location().toString(), portal.orientation,
                    PortalBuilderState.OpeningSize(shape.width, shape.height),
                ))

                message(player, "Now choose where it leads")
            }

            Action.EDIT -> edit(player, stack, request)

            Action.LINK -> link(player, stack, request)

            Action.SIDE -> change(player, stack, request, "change side") {
                PortalApi.setSide(it, PortalSide.entries[(it.side.ordinal + 1) % PortalSide.entries.size])

                when (it.side) {
                    PortalSide.BOTH -> "Can be entered from both sides"
                    PortalSide.FRONT -> "Can be entered from the front only (arrow side)"
                    PortalSide.BACK -> "Can be entered from the back only"
                }
            }

            Action.ONE_WAY -> change(player, stack, request, "one-way") {
                val partner = it.partner() ?: return@change "Link this portal first"
                if (it.linkMode != PortalLinkMode.PAIR) return@change "N:1 portals are set up in the advanced tools"

                if (PortalApi.isOneWay(it)) {
                    PortalApi.setTwoWay(it)
                    "Works in both directions again"
                } else error(PortalApi.setOneWay(it, partner)) ?: "One-way: in through this portal only"
            }

            Action.MIRROR -> change(player, stack, request, "mirror") {
                if (!it.canMirror) "Only a portal without a link can be a mirror"
                else error(PortalApi.setMirror(it, !it.mirror)) ?: if (it.mirror) "Now a mirror" else "No longer a mirror"
            }

            Action.UNLINK -> change(player, stack, request, "unlink") {
                if (it.linkedPos == null) "This portal has no link" else {
                    PortalApi.unlink(it)
                    "Unlinked"
                }
            }

            Action.REMOVE -> change(player, stack, request, "remove portal") {
                val routed = it.linkMode != PortalLinkMode.PAIR
                PortalApi.remove(it)
                if (routed) "Removed. N:1 portals can't be restored with undo" else "Removed. Ctrl+Z brings it back"
            }

            Action.UNDO -> message(player, PortalBuildHistory.undo(player, stack))
            Action.REDO -> message(player, PortalBuildHistory.redo(player, stack))
        }
    }

    private fun create(player: ServerPlayer, stack: ItemStack, request: PortalBuildRequest) {
        if (request.values.size != 5) return
        val [x, y, z, width, height] = request.values
        val rect = PortalBuildMath.Rect(
            Vec3(x, y, z), Direction.from3DDataValue(request.front), Direction.from3DDataValue(request.top), width, height,
        )
        if (!rect.orientation.isValid || !validSize(width) || !validSize(height)) return
        val level = player.serverLevel()
        val space = PortalBuilderSpace.at(level, BlockPos.containing(rect.center))
            ?: return message(player, "This contraption is not available")
        if (space.worldPoint(rect.center).distanceTo(player.eyePosition) > MAX_DISTANCE) return message(player, "Too far away")

        val anchor = PortalBuildMath.anchor(rect) { canAnchor(level, it) && player.mayInteract(level, it) }
            ?: return message(player, "No free block here to hold the portal")

        val pending = PortalBuilderState.pair(stack).takeIf { request.flag }

        val first = pending?.let {
            find(player, it) ?: run {
                PortalBuilderState.pair(stack, null)
                return message(player, "The first portal is gone. Start again")
            }
        }

        val size = first?.let { PortalApi.fixedShape(it) }
        if (first != null && (size == null || size.infinite || abs(size.width - width) > SAME_SIZE || abs(size.height - height) > SAME_SIZE)) {
            return message(player, "The exit needs the size of the first portal")
        }

        PortalBuildHistory.record(player, stack, if (first == null) "new portal" else "new exit", listOfNotNull(first)) {

            val mounted = request.other != 0L

            val reversed = first != null && first.side != PortalSide.BACK && (mounted || first.side != PortalSide.BOTH)
            val front = if (reversed) rect.front.opposite else rect.front

            val placement = PortalPlacement(
                level, anchor, front, rect.top,
                shape = shapeAt(rect.copy(front = front), anchor, mounted),
                side = if (!mounted) PortalSide.BOTH else if (reversed) PortalSide.BACK else PortalSide.FRONT,
            )

            when (val result = PortalApi.create(placement)) {
                is PortalResult.Err -> message(player, explain(result.failure))

                is PortalResult.Ok -> {
                    val portal = result.value
                    PortalApi.setPassThrough(portal, mounted)
                    val failure = first?.let { error(PortalApi.link(it, portal)) }
                    if (failure != null) {
                        PortalApi.remove(portal)
                        message(player, failure)
                    } else {
                        PortalBuilderState.select(stack, null)
                        PortalBuilderState.pair(stack, if (first != null) null else PortalBuilderState.Selection(
                            portal.blockPos, level.dimension().location().toString(), portal.orientation,
                            PortalBuilderState.OpeningSize(width, height),
                        ))
                        message(player, if (first == null) "Portal placed. Now choose where it leads" else "Done! Walk through")
                    }
                }
            }
        }
    }

    fun canAnchor(level: Level, pos: BlockPos): Boolean =
        level.isInWorldBounds(pos) && level.isLoaded(pos) && level.getBlockState(pos).isAir &&
            PortalBuilderSpace.at(level, pos) != null && PortalBuilderSpace.attached(level, pos)

    private fun shapeAt(rect: PortalBuildMath.Rect, anchor: BlockPos, mounted: Boolean): PortalShape {
        val offset = rect.orientation.matrix.transpose().transform(rect.center.subtract(Vec3.atCenterOf(anchor)))
        return PortalShape(
            rect.width, rect.height, offset.x, offset.y, offset.z,
            thickness = if (mounted) mountThickness(rect.front) else 1.0,
        )
    }

    private fun mountThickness(front: Direction) = if (front.axis == Direction.Axis.Y) 4.0 else 2.0

    private fun edit(player: ServerPlayer, stack: ItemStack, request: PortalBuildRequest) {
        if (request.values.size != 8) return
        val portal = target(player, request.pos) ?: return
        if (!PortalBuilderGrab.canMove(portal) || portal.linkMode != PortalLinkMode.PAIR)
            return message(player, "This portal can only be changed in the advanced tools")
        val v = request.values
        val edit = PortalBuildMath.Edit(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7])
        if (!validSize(edit.width) || !validSize(edit.height)) return message(player, "Portals can be 1/16 to 64 blocks big")
        val label = if (edit.turns) "rotate portal" else if (request.flag) "resize portal" else "move portal"
        PortalBuildHistory.record(player, stack, label, listOf(portal)) {
            message(player, applyEdit(portal, edit, request.flag) ?: "Portal updated")
        }
    }

    private fun applyEdit(portal: PortalControllerBlockEntity, edit: PortalBuildMath.Edit, resize: Boolean): String? {
        val shape = PortalApi.fixedShape(portal) ?: return "This portal uses the old extenders. Convert it in the advanced tools"
        val partner = portal.partner()
        if (portal.linkedPos != null && partner == null) return "The other end is not loaded"

        fun moved(be: PortalControllerBlockEntity, old: PortalShape): PortalShape {
            val o = be.orientation
            var offset = o.matrix.transform(Vec3(edit.right, edit.up, edit.front))
            if (be.rotateAperture) offset = be.obbRotation.frame(o).vector(offset)
            val local = o.matrix.transpose().transform(offset)
            return old.copy(
                width = edit.width, height = edit.height,
                offsetRight = old.offsetRight + local.x, offsetUp = old.offsetUp + local.y, offsetFront = old.offsetFront + local.z,
            )
        }

        val next = moved(portal, shape)
        if (maxOf(abs(next.offsetRight), abs(next.offsetUp), abs(next.offsetFront)) > MAX_OFFSET)
            return "Too far from where it was built. Remove it and place it again"

        val oldShape = portal.shape
        val oldPartnerShape = partner?.shape

        portal.shape = next
        portal.refreshBox()

        if (partner != null && resize) {

            val other = PortalApi.fixedShape(partner) ?: run {
                portal.shape = oldShape
                return "The other end can't be resized"
            }

            partner.shape = moved(partner, other)
            partner.refreshBox()
        }
        partner?.let { PortalApi.checkCompatible(portal, it) }?.let { failure ->
            portal.shape = oldShape
            portal.refreshBox()
            if (resize) {
                partner.shape = oldPartnerShape
                partner.refreshBox()
            }
            return explain(failure)
        }
        portal.markChanged()
        partner?.markChanged()

        if (edit.turns) {
            val r = portal.obbRotation
            error(PortalApi.setRotation(portal, PortalRotation(
                wrap(r.pitch + edit.pitch), wrap(r.yaw + edit.yaw), wrap(r.roll + edit.roll)
            )))?.let { return it }
        }
        changed(portal, partner)
        return null
    }

    private fun wrap(degrees: Double): Float = (degrees - 360.0 * kotlin.math.floor((degrees + 180.0) / 360.0)).toFloat()

    private fun link(player: ServerPlayer, stack: ItemStack, request: PortalBuildRequest) {
        val second = target(player, request.other) ?: return

        val pending = PortalBuilderState.pair(stack)?.takeIf { it.pos.asLong() == request.pos }
        val first = (if (pending != null) find(player, pending) else target(player, request.pos))
            ?: return message(player, "The first portal is gone")

        if (first === second) return message(player, "Choose another portal")
        if (first.linkMode != PortalLinkMode.PAIR || second.linkMode != PortalLinkMode.PAIR)
            return message(player, "N:1 portals are linked in the advanced tools")

        val a = PortalApi.fixedShape(first)
        val b = PortalApi.fixedShape(second)

        PortalBuildHistory.record(player, stack, "link", listOf(first, second)) {
            val old = second.shape

            if (request.flag && a != null && b != null && !a.infinite && !b.infinite && !a.sameSizeAs(b) &&
                PortalBuilderGrab.canMove(second)
            ) {
                PortalApi.unlink(second)
                error(PortalApi.setShape(second, b.copy(
                    width = a.width, height = a.height, offsetUp = b.offsetUp + (a.height - b.height) / 2,
                )))
            }

            val failure = error(PortalApi.linkFacing(first, second))

            if (failure != null) {
                if (second.shape != old) PortalApi.setShape(second, old)
                message(player, failure)
            } else {
                if (pending != null) PortalBuilderState.pair(stack, null)
                message(player, "Linked")
            }
        }
    }

    private fun change(
        player: ServerPlayer, stack: ItemStack, request: PortalBuildRequest, label: String,
        action: (PortalControllerBlockEntity) -> String,
    ) {
        val portal = target(player, request.pos) ?: return

        PortalBuildHistory.record(player, stack, label, listOf(portal)) {
            if (portal.animating || portal.contributions.isNotEmpty()) message(player, "An action is moving this portal")
            else message(player, action(portal))
        }
    }

    private fun changed(vararg portals: PortalControllerBlockEntity?) {
        PortalCrossings.invalidate()

        val list = portals.filterNotNull()

        list.mapNotNull { it.level }.distinct().forEach { PortalCollision.invalidateGeometry(it) }

        PortalApi.refreshViewers(*list.toTypedArray())
    }

    private fun target(player: ServerPlayer, packed: Long): PortalControllerBlockEntity? {
        val level = player.serverLevel()
        val pos = BlockPos.of(packed)
        val portal = PortalApi.find(level.server, level.dimension(), pos)

        when {
            portal == null || portal.isGunPortal -> message(player, "This portal is gone")

            !player.mayInteract(level, pos) -> message(player, "You can't build here")

            portal.controllerCenter.distanceTo(player.eyePosition) > MAX_DISTANCE -> message(player, "Too far away")

            else -> return portal
        }
        return null
    }

    private fun find(player: ServerPlayer, selection: PortalBuilderState.Selection): PortalControllerBlockEntity? {
        val id = ResourceLocation.tryParse(selection.dim) ?: return null

        val key = ResourceKey.create(Registries.DIMENSION, id)

        val level = player.server.getLevel(key) ?: return null

        if (!player.mayInteract(level, selection.pos)) return null

        return PortalApi.find(player.server, key, selection.pos, load = !SableCompanion.INSTANCE.isInPlotGrid(level, selection.pos))
    }

    private fun validSize(size: Double) = size >= PortalBuildMath.MIN_SIZE - 1.0e-6 && size <= PortalBuildMath.MAX_SIZE + 1.0e-6

    private fun error(result: PortalResult<*>): String? = (result as? PortalResult.Err)?.let { explain(it.failure) }

    fun explain(failure: PortalFailure): String = when (failure) {
        PortalFailure.SIZE_MISMATCH -> "Both ends need the same size"
        PortalFailure.OUT_OF_RANGE -> "The two ends are too far apart"
        PortalFailure.NOT_LOADED -> "The other end is not loaded"
        PortalFailure.NOT_LINKED -> "Link this portal first"
        PortalFailure.NOT_A_PORTAL -> "This portal is gone"
        PortalFailure.SAME_PORTAL -> "Choose another portal"
        PortalFailure.OCCUPIED -> "Something is in the way. Aim at a clear spot"
        PortalFailure.PLACE_FAILED -> "The portal can't be placed here"
        PortalFailure.MIRROR_MISMATCH -> "One end is mirrored and the other isn't"
        PortalFailure.INVALID_ORIENTATION -> "The portal can't face this way"
        PortalFailure.INCOMPATIBLE -> "These portal settings don't work together"
        PortalFailure.FILTERED -> "Another mod or rule doesn't allow this"
        PortalFailure.NO_ROOM -> "There is no room at the exit"
    }

    private fun message(player: ServerPlayer, text: String) = player.displayClientMessage(Component.literal(text), true)
}
