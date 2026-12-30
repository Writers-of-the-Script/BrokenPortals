package dev.dominiklol.brokenportals.impl.editor

import dev.dominiklol.brokenportals.api.PortalShape
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlock
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.gui.StatusLine
import dev.dominiklol.brokenportals.impl.registry.BPBlocks
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.network.PacketSender
import kotlin.math.abs

object PortalEditorServer {
    private const val MAX_DISTANCE = 128.0

    const val MIN_SIZE = 1.0 / 16.0
    const val MAX_SIZE = 512.0
    const val MAX_OFFSET = 64.0
    const val MAX_THICKNESS = 16.0

    fun handleRequest(player: ServerPlayer, pos: BlockPos) {
        val be = editable(player, pos) ?: return
        send(player, be, open = true, extra = emptyList())
    }

    fun handleApply(player: ServerPlayer, pos: BlockPos, config: PortalEditorConfig) {
        val be = editable(player, pos) ?: return
        val messages = apply(player, be, config)
        send(player, be, open = false, extra = messages)
    }

    fun handleDestroy(player: ServerPlayer, pos: BlockPos) {
        val be = editable(player, pos) ?: return
        val level = be.level as? ServerLevel ?: return

        val partner = be.partner(level.server).takeIf { be.linkMode == PortalLinkMode.PAIR }
        val partnerLevel = partner?.level as? ServerLevel
        val partnerPos = partner?.blockPos

        var removed = destroyPortal(level, be.blockPos)
        if (partnerLevel != null && partnerPos != null) removed += destroyPortal(partnerLevel, partnerPos)

        val what = if (partnerPos != null) "portal pair" else "portal (no partner linked back)"
        player.displayClientMessage(Component.literal("Destroyed $what: $removed blocks"), true)
    }

    private fun destroyPortal(level: ServerLevel, origin: BlockPos): Int {
        val blocks = connectedExtenders(level, origin)
        level.setBlock(origin, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
        for (p in blocks) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
        return blocks.size + 1
    }

    private fun connectedExtenders(level: ServerLevel, origin: BlockPos): List<BlockPos> {
        val max = PortalControllerBlockEntity.MAX_EXTENT
        val seen = HashSet<BlockPos>().apply { add(origin) }
        val queue = ArrayDeque<BlockPos>().apply { add(origin) }
        val found = ArrayList<BlockPos>()

        while (queue.isNotEmpty() && seen.size < PortalControllerBlockEntity.MAX_BLOCKS) {
            val p = queue.removeFirst()
            for (d in Direction.entries) {
                val n = p.relative(d)
                if (abs(n.x - origin.x) > max || abs(n.y - origin.y) > max || abs(n.z - origin.z) > max) continue
                if (!seen.add(n)) continue
                if (!level.isLoaded(n) || !level.getBlockState(n).`is`(BPBlocks.PORTAL_EXTENDER)) continue
                found += n
                queue += n
            }
        }
        return found
    }

    internal fun editable(player: ServerPlayer, pos: BlockPos): PortalControllerBlockEntity? {
        if (!player.isCreative) return null
        val level = player.serverLevel()
        if (!level.isLoaded(pos) || !player.mayInteract(level, pos)) return null
        val controller = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return null
        if (player.distanceToSqr(controller.controllerCenter) > MAX_DISTANCE * MAX_DISTANCE) return null
        return controller
    }

    private fun send(player: ServerPlayer, be: PortalControllerBlockEntity, open: Boolean, extra: List<StatusLine>) {
        val dim = be.level?.dimension()?.location()?.toString() ?: return
        val state = PortalEditorState(be.blockPos.asLong(), dim, snapshot(be), extra + status(be), open)
        PacketSender.sendToPlayer(player, BPPackets.PORTAL_EDITOR_STATE_PACKET.of(state))
    }

    fun snapshot(be: PortalControllerBlockEntity): PortalEditorConfig {
        val o = be.orientation
        val s = be.shape

        val shape = when {
            s == null -> {
                val toLocal = o.matrix.transpose()
                val box = be.localAabb
                val size = toLocal.transform(Vec3(box.xsize, box.ysize, box.zsize))
                val offset = toLocal.transform(box.center.subtract(0.5, 0.5, 0.5))
                EditorShape(
                    EditorShapeMode.EXTENDERS,
                    abs(size.x), abs(size.y), offset.x, offset.y, offset.z, abs(size.z)
                )
            }
            s.infinite -> EditorShape(EditorShapeMode.INFINITE, 3.0, 3.0, 0.0, 0.0, s.offsetFront, s.thickness)
            else -> EditorShape(EditorShapeMode.FIXED, s.width, s.height, s.offsetRight, s.offsetUp, s.offsetFront, s.thickness)
        }

        val sh = be.shift
        val facing = EditorFacing(
            o.front.get3DDataValue(), o.top.get3DDataValue(), o.mirrored, be.planeOffset,
            sh.x, sh.y, sh.z,
        )

        val linkedPos = be.linkedPos
        val link = EditorLink(
            linked = linkedPos != null,
            pos = (linkedPos ?: be.blockPos).asLong(),
            dim = (be.targetDim ?: be.level!!.dimension()).location().toString(),
            both = true,
            mode = be.linkMode
        )

        val flags = EditorFlags(be.exitOnly, be.noRender, false, be.side.ordinal, be.passThrough, be.roll,
            be.noSelfRender, be.interpolateGeometry, be.mirror, be.mobVision, be.orientedCollision, be.obbRotation.pitch, be.obbRotation.yaw, be.rotateAperture, be.deepView, be.noFog)
        val thickness = be.thicknessBox?.let { (val width, val height, val depth, val offsetRight, val offsetUp, val offsetFront) ->
            EditorThicknessBox(true, width, height, depth, offsetRight, offsetUp, offsetFront)
        } ?: EditorThicknessBox(false, shape.width, shape.height, shape.thickness)

        return PortalEditorConfig(shape, facing, link, flags, be.portalName, thickness)
    }

    private fun apply(player: ServerPlayer, be: PortalControllerBlockEntity, c: PortalEditorConfig): List<StatusLine> {
        val level = be.level as? ServerLevel ?: return listOf(StatusLine.error("Controller has no level"))
        val messages = mutableListOf<StatusLine>()
        if (c.flags.mirror && (c.link.linked || c.link.mode != PortalLinkMode.PAIR)) {
            return listOf(StatusLine.error("Mirror requires an unlinked controller with N:1 disabled"))
        }

        val front = Direction.from3DDataValue(c.facing.front)
        val top = Direction.from3DDataValue(c.facing.top)
        if (front.axis == top.axis) return listOf(StatusLine.error("Front and top can't be on the same axis"))

        val thickness = if (c.thicknessBox.enabled) {
            0.0
        } else {
            c.shape.thickness.finite(1.0).coerceIn(0.0, MAX_THICKNESS)
        }

        val shape: PortalShape? = when (c.shape.mode) {
            EditorShapeMode.FIXED -> PortalShape(
                width = c.shape.width.finite(1.0).coerceIn(MIN_SIZE, MAX_SIZE),
                height = c.shape.height.finite(1.0).coerceIn(MIN_SIZE, MAX_SIZE),
                offsetRight = c.shape.offsetRight.finite(0.0).coerceIn(-MAX_OFFSET, MAX_OFFSET),
                offsetUp = c.shape.offsetUp.finite(0.0).coerceIn(-MAX_OFFSET, MAX_OFFSET),
                offsetFront = c.shape.offsetFront.finite(0.0).coerceIn(-MAX_OFFSET, MAX_OFFSET),
                thickness = thickness,
            )

            EditorShapeMode.INFINITE -> PortalShape.infinite(
                offsetFront = c.shape.offsetFront.finite(0.0).coerceIn(-MAX_OFFSET, MAX_OFFSET),
                thickness = thickness,
            )

            else -> null
        }

        var targetLevel: ServerLevel? = null
        var targetPos: BlockPos? = null
        if (c.link.linked) {
            val key = ResourceLocation.tryParse(c.link.dim)?.let { ResourceKey.create(Registries.DIMENSION, it) }
                ?: return listOf(StatusLine.error("Invalid dimension id: ${c.link.dim}"))
            targetLevel = level.server.getLevel(key) ?: return listOf(StatusLine.error("Unknown dimension: ${c.link.dim}"))
            targetPos = BlockPos.of(c.link.pos)
            if (targetLevel === level && targetPos == be.blockPos) return listOf(StatusLine.error("A portal can't link to itself"))
            if (!targetLevel.isInWorldBounds(targetPos)) return listOf(StatusLine.error("Link target is outside the world"))
        }

        val target = if (targetLevel != null && targetPos != null) {
            if (!player.mayInteract(targetLevel, targetPos)) {
                return listOf(StatusLine.error("You cannot edit the target controller"))
            }
            PortalApi.find(level.server, targetLevel.dimension(), targetPos, load = c.link.mode != PortalLinkMode.PAIR)
        } else null

        if (c.link.mode != PortalLinkMode.PAIR) {
            if (c.link.linked && target == null) return listOf(StatusLine.error("Choose a loaded target controller"))
            PortalRoutes.validate(be, c.link.mode, target)?.let { return listOf(StatusLine.error(it)) }
        } else if (target != null && target.linkMode != PortalLinkMode.PAIR) {
            return listOf(StatusLine.error("Choose N:1 entrance mode to link to a master"))
        }

        val oldPartner = be.partner(level.server).takeIf { be.linkMode == PortalLinkMode.PAIR }

        val state = be.blockState
        val newState = state
            .setValue(PortalControllerBlock.FRONT, front)
            .setValue(PortalControllerBlock.TOP, top)
            .setValue(PortalControllerBlock.MIRRORED, c.facing.mirrored)
        if (newState != state) be.reorient(newState)

        be.portalName = c.name
        be.shape = shape
        if (shape == null) be.refreshBox()
        be.planeOffset = c.facing.planeOffset.finite(0.0)
        be.exitOnly = c.flags.exitOnly && !c.flags.mirror
        be.noRender = c.flags.noRender
        be.side = PortalSide.entries.getOrElse(c.flags.side) { PortalSide.BOTH }
        be.passThrough = c.flags.passThrough
        be.orientedCollision = c.flags.orientedCollision
        be.thicknessBox = c.thicknessBox.box()
        be.noSelfRender = c.flags.noSelfRender
        be.mobVision = c.flags.mobVision
        be.interpolateGeometry = c.flags.interpolateGeometry
        be.deepView = c.flags.deepView
        be.noFog = c.flags.noFog

        if (be.animating) {
            messages += StatusLine.warn("An action is animating this portal: rotation and shift weren't changed")
        } else {
            val newRoll = c.flags.roll.takeIf { it.isFinite() } ?: 0f
            be.obbRotation = dev.dominiklol.brokenportals.api.PortalRotation(
                c.flags.pitch.takeIf { it.isFinite() } ?: 0f,
                c.flags.yaw.takeIf { it.isFinite() } ?: 0f, newRoll)
            be.rotateAperture = c.flags.rotateAperture
            if (be.rotateAperture) be.orientedCollision = true
            be.shift = PortalControllerBlockEntity.clampShift(
                Vec3(c.facing.shiftRight.finite(0.0), c.facing.shiftUp.finite(0.0), c.facing.shiftFront.finite(0.0))
            )
        }

        if (c.link.mode != PortalLinkMode.PAIR) {
            PortalRoutes.configure(be, c.link.mode, target)?.let {
                be.markChanged()
                return listOf(StatusLine.error(it))
            }
            return messages + StatusLine.ok("Applied N:1 link settings")
        }
        be.linkMode = PortalLinkMode.PAIR
        var newPartner: PortalControllerBlockEntity? = null
        if (targetLevel != null && targetPos != null) {
            be.linked = be.orientation.toCanonical(targetPos.subtract(be.blockPos))
            be.linkedDim = targetLevel.dimension().takeIf { it != level.dimension() }

            if (c.link.both) {
                if (!targetLevel.isLoaded(targetPos)) {
                    messages += StatusLine.warn("Target isn't loaded: linked this side only")
                } else {
                    newPartner = targetLevel.getBlockEntity(targetPos) as? PortalControllerBlockEntity
                    if (newPartner == null) {
                        messages += StatusLine.warn("No portal controller at ${targetPos.toShortString()}: linked this side only")
                    } else {
                        newPartner.linked = newPartner.orientation.toCanonical(be.blockPos.subtract(newPartner.blockPos))
                        newPartner.linkedDim = level.dimension().takeIf { it != targetLevel.dimension() }
                        newPartner.markChanged()
                    }
                }
            }
        } else {
            be.linked = null
            be.linkedDim = null
        }
        be.mirror = c.flags.mirror

        if (oldPartner != null) {
            val stillSame = targetLevel != null && oldPartner.level === targetLevel && oldPartner.blockPos == targetPos
            if (!stillSame && oldPartner.linkedPos == be.blockPos && oldPartner.targetDim == level.dimension()) {
                oldPartner.linked = null
                oldPartner.linkedDim = null
                oldPartner.markChanged()
                messages += StatusLine.info("Unlinked the previous partner at ${oldPartner.blockPos.toShortString()}")
            }
        }

        if (c.flags.copyShapeToPartner) {
            val partner = newPartner ?: be.partner(level.server)
            when {
                partner == null -> messages += StatusLine.warn("Can't copy the shape: no loaded partner linked back")
                shape == null -> messages += StatusLine.warn("Only fixed or infinite shapes can be copied to the partner")
                else -> {
                    val otherShape = PortalApi.fixedShape(partner)
                    if (otherShape == null) {
                        messages += StatusLine.warn("Can't copy the aperture: unsupported partner shape")
                    } else {
                        partner.shape = otherShape.copy(width = shape.width, height = shape.height, infinite = shape.infinite)
                        partner.markChanged()
                        messages += StatusLine.info("Copied aperture size to the partner")
                    }
                }
            }
        }

        be.markChanged()
        messages += StatusLine.ok("Applied")
        return messages
    }

    private fun Double.finite(fallback: Double) = if (isFinite()) this else fallback

    fun status(be: PortalControllerBlockEntity): List<StatusLine> {
        val out = mutableListOf<StatusLine>()
        val level = be.level as? ServerLevel ?: return out
        (val front, val top, val mirrored) = be.orientation

        out += StatusLine.info(
            "Shape: ${be.sizeDescription}; front ${front.serializedName}, top ${top.serializedName}" +
                if (mirrored) ", mirrored" else ""
        )

        if (be.passThrough) out += StatusLine.info("Pass-through: blocks inside the portal box don't collide in the opening")
        if (be.orientedCollision) out += StatusLine.info("Oriented cross-portal collision enabled from this side")
        if (be.mobVision) out += StatusLine.info("Mob vision enabled from this side")
        if (be.interpolateGeometry) out += StatusLine.info("Geometry interpolation: experimental, this entry only")

        when (be.side) {
            PortalSide.FRONT -> out += StatusLine.info("One-sided: only enterable from the front (arrow side)")
            PortalSide.BACK -> out += StatusLine.info("One-sided: only enterable from the back")
            else -> {}
        }

        if (be.obbRotation != dev.dominiklol.brokenportals.api.PortalRotation()) {
            (val pitch, val yaw, val roll) = be.obbRotation
            out += StatusLine.info("Rotation: pitch ${pitch}°, yaw ${yaw}°, roll ${roll}°")
        }
        val sh = be.shift
        if (sh != Vec3.ZERO) {
            out += StatusLine.info("Shifted: right ${"%.2f".format(sh.x)}, up ${"%.2f".format(sh.y)}, front ${"%.2f".format(sh.z)}")
        }
        if (be.animating) out += StatusLine.info("An action animation is running")
        if (be.shape == null && be.boxSize == BlockPos.ZERO) {
            out += StatusLine.warn("Extender mode without extenders: the portal is a single block")
        }

        if (be.linkMode != PortalLinkMode.PAIR) {
            val route = PortalRoutes.configured(be)
            if (be.linkMode == PortalLinkMode.MASTER) {
                out += StatusLine.ok("N:1 master. Each player returns to their last entrance")
                if (route == null) out += StatusLine.info("No default entrance")
            } else {
                out += if (be.partner(level.server) != null) StatusLine.ok("Linked to an N:1 master")
                    else StatusLine.warn("The master is unavailable")
            }
            if (route != null) out += StatusLine.info("${route.pos().toShortString()} in ${route.dimension().location()}")
            return out
        }

        val linkedPos = be.linkedPos
        val dim = be.targetDim
        if (linkedPos == null || dim == null) {
            out += if (be.mirror) StatusLine.ok("Mirror enabled") else StatusLine.warn("Not linked")
            return out
        }

        val where = linkedPos.toShortString() + if (dim != level.dimension()) " in ${dim.location()}" else ""
        val target = level.server.getLevel(dim)
        if (target == null) {
            out += StatusLine.error("Linked dimension ${dim.location()} doesn't exist")
            return out
        }
        if (!target.isLoaded(linkedPos)) {
            out += StatusLine.warn("Partner at $where isn't loaded, so the pair can't be checked")
            return out
        }
        val other = target.getBlockEntity(linkedPos) as? PortalControllerBlockEntity
        if (other == null) {
            out += StatusLine.error("No portal controller at $where")
            return out
        }

        if (other.linkedPos != be.blockPos || other.targetDim != level.dimension()) {
            val back = other.linkedPos?.let { p ->
                p.toShortString() + (other.targetDim?.takeIf { it != target.dimension() }?.let { " in ${it.location()}" } ?: "")
            } ?: "nothing"
            out += StatusLine.error("Partner at $where links to $back, not back here")
        } else {
            out += StatusLine.ok("Linked both ways with $where")
        }

        val problem = pairProblem(be, other) ?: pairProblem(other, be)?.let { "From the partner's side: $it" }
        val twist = Mth.wrapDegrees(other.roll - be.roll)
        if (twist != 0f) out += StatusLine.info("The view turns ${"%.0f".format(twist)}° through this portal")
        out += if (problem != null) StatusLine.error(problem) else StatusLine.ok("Shapes and facings match: entities can pass")

        when {
            be.exitOnly && other.exitOnly -> out += StatusLine.warn("Both ends are exit-only: nothing can pass")
            be.exitOnly -> out += StatusLine.info("One-way: enter at the partner, exit here")
            other.exitOnly -> out += StatusLine.info("One-way: enter here, exit at the partner")
        }
        if (be.noRender) out += StatusLine.info("Hidden: the view isn't rendered from this side")
        if (be.noSelfRender) out += StatusLine.info("You aren't drawn in views through this portal")

        return out
    }

    private fun pairProblem(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity): String? {
        val oa = a.orientation
        val ob = b.orientation
        if (oa.mirrored != ob.mirrored) return "Mirrored on one side only"

        val r = ob.matrix.mul(oa.matrix.transpose())
        if (r.determinant != 1) return "The facings can't be rotated onto each other"

        val boxA = a.nominalLocalBox
        val boxB = b.nominalLocalBox
        val mapped = r.transform(Vec3(boxA.xsize, boxA.ysize, boxA.zsize))
        val normal = r.transform(Direction.fromAxisAndDirection(a.portalAxis, Direction.AxisDirection.POSITIVE))
        if (normal.axis != b.portalAxis) {
            return "The planes don't line up: this plane maps to the ${normal.axis} axis, the partner's is ${b.portalAxis}"
        }
        if (!a.nominalAperturesMatch(b)) {
            val axes = Direction.Axis.entries.filter { it != b.portalAxis }
            fun aperture(size: (Direction.Axis) -> Double) = axes.joinToString(" × ") {
                val value = size(it)
                if (value > 1e6) "∞" else "%.2f".format(value)
            }
            return "Aperture size mismatch: this side maps to ${aperture { abs(mapped.get(it)) }}, " +
                "the partner is ${aperture { boxB.max(it) - boxB.min(it) }}"
        }
        return null
    }

}
