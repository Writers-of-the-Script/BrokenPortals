package dev.dominiklol.brokenportals.impl.client.gui

import dev.dominiklol.brokenportals.api.PortalOrientation
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalRotation
import dev.dominiklol.brokenportals.api.PortalShape
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.handling.PortalEditorClient
import dev.dominiklol.brokenportals.impl.editor.*
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import net.minecraft.ChatFormatting
import net.minecraft.Util
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Checkbox
import net.minecraft.client.gui.components.CycleButton
import net.minecraft.client.gui.components.EditBox
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import kotlin.math.max

@SideOnly(Side.CLIENT)
class PortalEditorScreen(state: PortalEditorState) : PortalTabbedScreen(Component.literal("Portal Controller")) {
    var pos: BlockPos = BlockPos.of(state.pos)
        private set

    var dimension: String = state.dim
        private set

    private var mode = EditorShapeMode.FIXED
    private var front = Direction.SOUTH
    private var top = Direction.UP
    private var mirrored = false
    private var linkMode = PortalLinkMode.PAIR
    private var linked = false
    private var linkDim = ""
    private var linkBoth = true
    private var exitOnly = false
    private var mirror = false
    private var noRender = false
    private var copyShape = false
    private var side = 0
    private var passThrough = false
    private var orientedCollision = false
    private var rotateAperture = false
    private var customThickness = false
    private var noSelfRender = false
    private var mobVision = false
    private var interpolateGeometry = false
    private var deepView = false
    private var noFog = false
    private var interpolationCheckbox: Checkbox? = null

    private var applyButton: Button? = null
    private var destroyButton: Button? = null
    private var destroyArmedUntil = 0L

    override val tabs = listOf("Shape", "Facing", "Link", "Collision", "Options", "Rotation")

    init {
        load(state)
    }

    fun receive(state: PortalEditorState) {
        load(state)
        localMessage = null
        needsRebuild = true
    }

    private fun load(s: PortalEditorState) {
        pos = BlockPos.of(s.pos)
        dimension = s.dim
        (val shape, val facing, val link, val flags, val name, val thicknessBox) = s.config
        text[PORTAL_NAME] = name

        mode = shape.mode
        text[W] = fmt(shape.width)
        text[H] = fmt(shape.height)
        text[R] = fmt(shape.offsetRight)
        text[U] = fmt(shape.offsetUp)
        text[F] = fmt(shape.offsetFront)
        text[T] = fmt(shape.thickness)
        customThickness = thicknessBox.enabled
        text[CW] = fmt(thicknessBox.width)
        text[CH] = fmt(thicknessBox.height)
        text[CD] = fmt(thicknessBox.depth)
        text[CR] = fmt(thicknessBox.right)
        text[CU] = fmt(thicknessBox.up)
        text[CF] = fmt(thicknessBox.front)

        front = Direction.from3DDataValue(facing.front)
        top = Direction.from3DDataValue(facing.top)
        mirrored = facing.mirrored
        text[PLANE] = fmt(facing.planeOffset)
        text[ROLL] = fmt(flags.roll.toDouble())
        text[OBB_PITCH] = fmt(flags.pitch.toDouble())
        text[OBB_YAW] = fmt(flags.yaw.toDouble())
        rotateAperture = flags.rotateAperture
        text[SR] = fmt(facing.shiftRight)
        text[SU] = fmt(facing.shiftUp)
        text[SF] = fmt(facing.shiftFront)

        linkMode = link.mode
        linked = link.linked
        val lp = BlockPos.of(link.pos)
        text[LX] = lp.x.toString()
        text[LY] = lp.y.toString()
        text[LZ] = lp.z.toString()
        linkDim = link.dim
        linkBoth = link.both

        exitOnly = flags.exitOnly
        mirror = flags.mirror
        noRender = flags.noRender
        copyShape = flags.copyShapeToPartner
        side = flags.side
        passThrough = flags.passThrough
        orientedCollision = flags.orientedCollision
        noSelfRender = flags.noSelfRender
        mobVision = flags.mobVision
        interpolateGeometry = flags.interpolateGeometry
        deepView = flags.deepView
        noFog = flags.noFog

        status = s.status
    }

    fun setLinkTarget(target: BlockPos, dim: String) {
        linked = true
        mirror = false
        text[LX] = target.x.toString()
        text[LY] = target.y.toString()
        text[LZ] = target.z.toString()
        linkDim = dim
        localMessage = StatusLine.info("Picked ${target.toShortString()}. Press Apply to link")
        needsRebuild = true
    }

    override fun header() = "Portal controller ${pos.toShortString()}"

    override fun clientStatus(): List<StatusLine> =
        if (front.axis == top.axis) listOf(StatusLine.error("Front and top can't be on the same axis")) else emptyList()

    override fun buildTab(index: Int) {
        interpolationCheckbox = null
        when (index) {
            TAB_SHAPE -> shapeTab()
            TAB_FACING -> facingTab()
            TAB_LINK -> linkTab()
            TAB_OPTIONS -> optionsTab()
            TAB_COLLISION -> collisionTab()
            TAB_OBB -> obbTab()
        }
    }

    private fun shapeTab() {
        val fixed = mode == EditorShapeMode.FIXED
        val sized = mode != EditorShapeMode.EXTENDERS

        var y = row(0)
        addRenderableWidget(CycleButton.builder<Int> { Component.literal(EditorShapeMode.NAMES[it]) }
            .withValues(if (mode == EditorShapeMode.EXTENDERS)
                listOf(EditorShapeMode.EXTENDERS, EditorShapeMode.FIXED, EditorShapeMode.INFINITE)
            else listOf(EditorShapeMode.FIXED, EditorShapeMode.INFINITE))
            .withInitialValue(mode).create(left, y, 200, 20, Component.literal("Shape")) { _, v ->
                mode = v
                needsRebuild = true
            })
        if (!sized) hint("size set by extender blocks", left + 208, y)

        y = row(1)
        numberField("Width", W, left, y, fixed)
        numberField("Height", H, left + 120, y, fixed)
        numberField("Thickness", T, left + 240, y, sized && !customThickness)

        y = row(2)
        numberField("Right", R, left, y, fixed)
        numberField("Up", U, left + 120, y, fixed)
        numberField("Front", F, left + 240, y, sized)

        y = row(3)
        addRenderableWidget(checkbox("Copy aperture size", copyShape, left, y) { copyShape = it }).active = linked
        hint(if (linked) "width and height only; thickness stays local" else "needs a link (Link tab)", left + 170, y)

        y = row(4)
        addLabel("Portal name", left, y + 6)
        val name = EditBox(font, left + 82, y + 1, PANEL_W - 82, 18, Component.literal("Portal name"))
        name.setMaxLength(PortalControllerBlockEntity.MAX_NAME_LENGTH)
        name.value = text[PORTAL_NAME].orEmpty()
        name.setResponder { text[PORTAL_NAME] = it }
        addRenderableWidget(name)
    }

    private fun facingTab() {
        var y = row(0)
        addRenderableWidget(directionCycle("Front", front, left, y) { front = it })
        addRenderableWidget(directionCycle("Top", top, left + 118, y) { top = it })
        addRenderableWidget(checkbox("Mirrored", mirrored, left + 240, y) { mirrored = it })

        y = row(1)
        numberField("Plane offset", PLANE, left, y, true, labelW = 70, boxW = 64)
        addRenderableWidget(CycleButton.builder<Int> { Component.literal(SIDE_NAMES[it]) }.withValues(0, 1, 2)
            .withInitialValue(side)
            .create(left + 142, y, PANEL_W - 142, 20, Component.literal("Enter from")) { _, v -> side = v })

        y = row(2)
        numberField("Shift R", SR, left, y, true)
        numberField("Shift U", SU, left + 120, y, true)
        numberField("Shift F", SF, left + 240, y, true)

        y = row(4)
        hint("right/up/front shift; actions move this too", left, y)
    }

    private fun linkTab() {
        var y = row(0)

        addRenderableWidget(CycleButton.builder<PortalLinkMode> { Component.literal(it.label) }
            .withValues(PortalLinkMode.entries).withInitialValue(linkMode)
            .create(left, y, 150, 20, Component.literal("Link mode")) { _, value ->
                linkMode = value
                linked = value == PortalLinkMode.ENTRANCE
                if (value != PortalLinkMode.PAIR) mirror = false
                needsRebuild = true
            })

        val targetHint = when (linkMode) {
            PortalLinkMode.PAIR -> "Choose a paired controller"
            PortalLinkMode.MASTER -> "Optional default entrance"
            PortalLinkMode.ENTRANCE -> "Choose the shared master"
        }

        hint(targetHint, left + 158, y)
        y = row(1)
        addRenderableWidget(checkbox(if (linkMode == PortalLinkMode.MASTER) "Default" else "Linked", linked, left, y) {
            linked = it
            if (it) mirror = false
            needsRebuild = true
        }).active = linkMode != PortalLinkMode.ENTRANCE
        numberField("X", LX, left + 90, y, linked, labelW = 12, boxW = 60)
        numberField("Y", LY, left + 180, y, linked, labelW = 12, boxW = 60)
        numberField("Z", LZ, left + 270, y, linked, labelW = 12, boxW = 60)

        y = row(2)
        addRenderableWidget(CycleButton.builder<String> { Component.literal(it) }
            .withValues(dimensionIds(linkDim, dimension)).withInitialValue(linkDim)
            .create(left, y, 230, 20, Component.literal("Dim")) { _, v -> linkDim = v }).active = linked
        addRenderableWidget(Button.builder(Component.literal("Pick in world")) { PortalEditorClient.startPick(this) }
            .bounds(left + 238, y, PANEL_W - 238, 20).build())

        y = row(3)
        if (linkMode == PortalLinkMode.PAIR) {
            addRenderableWidget(checkbox("Link the partner back", linkBoth, left, y) { linkBoth = it }).active = linked
        }

        y = row(4)
        addRenderableWidget(checkbox("Exit only", exitOnly, left, y) { exitOnly = it }).active = !mirror
        hint("entities come out here but can't go in", left + 110, y)

        y = row(5)
        val canMirror = linkMode == PortalLinkMode.PAIR && !linked
        addRenderableWidget(checkbox("Mirror", mirror, left, y) {
            mirror = it
            if (it) exitOnly = false
            needsRebuild = true
        }).active = canMirror
        if (!canMirror) hint("Unlink the controller and disable N:1", left + 110, y)
    }

    private fun collisionTab() {
        var y = row(0)
        addRenderableWidget(checkbox("Pass-through", passThrough, left, y) {
            passThrough = it
        })
        hint("Remove local block collisions near the opening", left + 120, y)

        y = row(1)
        addRenderableWidget(checkbox("Custom thickness box", customThickness, left, y) {
            customThickness = it
            needsRebuild = true
        })
        addRenderableWidget(Button.builder(Component.literal("Match aperture")) {
            text[CW] = text[W].orEmpty()
            text[CH] = text[H].orEmpty()
            text[CD] = text[T].orEmpty()
            for (key in listOf(CR, CU, CF)) text[key] = "0"
            needsRebuild = true
        }.bounds(left + 230, y, 120, 20).build()).active = customThickness && mode != EditorShapeMode.INFINITE

        y = row(2)
        numberField("Width", CW, left, y, customThickness)
        numberField("Height", CH, left + 120, y, customThickness)
        numberField("Depth", CD, left + 240, y, customThickness)

        y = row(3)
        numberField("Right", CR, left, y, customThickness)
        numberField("Up", CU, left + 120, y, customThickness)
        numberField("Front", CF, left + 240, y, customThickness)

        hint("Offsets are relative to the portal center.", left, row(4))
        hint("Green outline: custom collision volume.", left, row(5))
    }

    private fun obbTab() {
        addRenderableWidget(checkbox("OBB collisions", orientedCollision || rotateAperture, left, row(0)) {
            orientedCollision = it
        }).active = !rotateAperture

        addRenderableWidget(checkbox("Rotate aperture", rotateAperture, left, row(1)) {
            rotateAperture = it
            if (it) orientedCollision = true
            needsRebuild = true
        })

        hint("Pitch and yaw automatically enable OBB rotation", left + 140, row(1))
        numberField("Pitch °", OBB_PITCH, left, row(2), true, labelW = 62, boxW = 80)
        numberField("Yaw °", OBB_YAW, left + 180, row(2), true, labelW = 62, boxW = 80)
        numberField("Roll °", ROLL, left, row(3), true, labelW = 62, boxW = 80)

        addRenderableWidget(Button.builder(Component.literal("Reset rotation")) {
            for (key in listOf(OBB_PITCH, OBB_YAW, ROLL)) text[key] = "0"
            needsRebuild = true
        }.bounds(left + 180, row(3), 140, 20).build())

        hint("Angles are relative to the controller facing.", left, row(4))
        hint("roll keeps the opening fixed when Rotate aperture is off.", left, row(5))
    }

    private fun optionsTab() {
        var y = row(0)
        addRenderableWidget(checkbox("Hidden", noRender, left, y) { noRender = it })
        hint("the view isn't rendered from this side", left + 110, y)

        y = row(1)
        addRenderableWidget(checkbox("Hide self", noSelfRender, left, y) { noSelfRender = it })
        hint("you aren't drawn in views through it", left + 110, y)

        y = row(2)
        addRenderableWidget(checkbox("Pass-through", passThrough, left, y) { passThrough = it })
        hint("Configure the removal box in the Collision tab", left + 110, y)

        y = row(3)
        addRenderableWidget(checkbox("Mob vision", mobVision, left, y) { mobVision = it })
        hint("hostile mobs can see and pursue through this side", left + 110, y)

        y = row(4)
        interpolationCheckbox = addRenderableWidget(checkbox("Geometry interpolation", interpolateGeometry, left, y) { interpolateGeometry = it })
        hint("smooth rolled geometry (this entry)", left + 145, y)

        y = row(5)
        addRenderableWidget(checkbox("Deep recursion", deepView, left, y) { deepView = it })
        hint("many portals in one view, no particles after the first", left + 120, y)

        y = row(6)
        addRenderableWidget(checkbox("No Recursive fog", noFog, left, y) { noFog = it })
        hint("a recursion ends in a picture of itself, not in fog", left + 110, y)
    }

    override fun render(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.render(g, mouseX, mouseY, partialTick)
        if (interpolationCheckbox?.isHovered() == true) {
            val warning = Component.literal("Experimental: twists nearby terrain. Sodium and Iris support is experimental; some shader packs may not work. Visual only.")
                .withStyle(ChatFormatting.YELLOW)
            g.renderTooltip(font, font.split(warning, 200), mouseX, mouseY)
        }
    }

    override fun buildFooter(y: Int) {
        addRenderableWidget(
            Button.builder(Component.literal("Refresh")) { requestRefresh() }.bounds(left, y, 80, 20).build()
        )
        destroyArmedUntil = 0L
        destroyButton = addRenderableWidget(
            Button.builder(Component.literal("Destroy")) { destroy() }.bounds(left + 88, y, 90, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.literal("Cancel")) { onClose() }.bounds(left + PANEL_W - 170, y, 80, 20).build()
        )
        applyButton = addRenderableWidget(
            Button.builder(Component.literal("Apply")) { apply() }.bounds(left + PANEL_W - 85, y, 85, 20).build()
        )
        applyButton?.active = front.axis != top.axis
    }

    private fun directionCycle(label: String, value: Direction, x: Int, y: Int, set: (Direction) -> Unit) =
        CycleButton.builder<Direction> { Component.literal(it.serializedName) }.withValues(Direction.entries)
            .withInitialValue(value).create(x, y, 110, 20, Component.literal(label)) { _, v -> set(v) }

    override fun tick() {
        super.tick()
        applyButton?.active = front.axis != top.axis

        if (destroyArmedUntil != 0L && Util.getMillis() > destroyArmedUntil) {
            destroyArmedUntil = 0L
            destroyButton?.message = Component.literal("Destroy")
            localMessage = null
        }
    }

    private fun requestRefresh() {
        localMessage = StatusLine.info("Refreshing…")
        PacketSender.sendToServer(BPPackets.PORTAL_EDITOR_REQUEST_PACKET.of(PortalEditorRequest(pos.asLong())))
    }

    private fun destroy() {
        val now = Util.getMillis()
        if (now > destroyArmedUntil) {
            destroyArmedUntil = now + 3000
            destroyButton?.message = Component.literal("Confirm?").withStyle(ChatFormatting.RED)
            localMessage =
                StatusLine.warn(if (linkMode == PortalLinkMode.PAIR)
                    "Click again to destroy this controller, its extenders and the linked partner"
                    else "Click again to destroy this controller and its extenders")
            return
        }
        PacketSender.sendToServer(BPPackets.PORTAL_EDITOR_DESTROY_PACKET.of(PortalEditorRequest(pos.asLong())))
        onClose()
    }

    private fun apply() {
        val config = buildConfig() ?: return
        localMessage = StatusLine.info("Applying…")
        PacketSender.sendToServer(BPPackets.PORTAL_EDITOR_APPLY_PACKET.of(PortalEditorApply(pos.asLong(), config)))
    }

    private fun buildConfig(): PortalEditorConfig? {
        if (front.axis == top.axis) {
            localMessage = StatusLine.error("Front and top can't be on the same axis")
            return null
        }

        fun number(key: String, name: String, used: Boolean, fallback: Double): Double? {
            if (!used) return readNumber(key, fallback) ?: fallback
            return readNumber(key, fallback) ?: run {
                localMessage = StatusLine.error("$name isn't a number")
                null
            }
        }

        fun int(key: String, name: String, fallback: Int): Int? = readInt(key, fallback) ?: run {
            localMessage = StatusLine.error("$name isn't a number")
            null
        }

        val fixed = mode == EditorShapeMode.FIXED
        val sized = mode != EditorShapeMode.EXTENDERS

        val shape = EditorShape(
            mode,
            number(W, "Width", fixed, 1.0) ?: return null,
            number(H, "Height", fixed, 1.0) ?: return null,
            number(R, "Right offset", fixed, 0.0) ?: return null,
            number(U, "Up offset", fixed, 0.0) ?: return null,
            number(F, "Front offset", sized, 0.0) ?: return null,
            number(T, "Thickness", sized, 1.0) ?: return null,
        )
        if (fixed && (shape.width <= 0.0 || shape.height <= 0.0)) {
            localMessage = StatusLine.error("Width and height must be positive")
            return null
        }

        val thickness = EditorThicknessBox(
            customThickness,
            number(CW, "Collision width", customThickness, 1.0) ?: return null,
            number(CH, "Collision height", customThickness, 1.0) ?: return null,
            number(CD, "Collision depth", customThickness, 1.0) ?: return null,
            number(CR, "Collision right", customThickness, 0.0) ?: return null,
            number(CU, "Collision up", customThickness, 0.0) ?: return null,
            number(CF, "Collision front", customThickness, 0.0) ?: return null,
        )
        if (customThickness && minOf(thickness.width, thickness.height, thickness.depth) <= 0.0) {
            localMessage = StatusLine.error("Collision box dimensions must be positive")
            return null
        }

        val facing = EditorFacing(
            front.get3DDataValue(),
            top.get3DDataValue(),
            mirrored,
            number(PLANE, "Plane offset", true, 0.0) ?: return null,
            shiftRight = number(SR, "Shift right", true, 0.0) ?: return null,
            shiftUp = number(SU, "Shift up", true, 0.0) ?: return null,
            shiftFront = number(SF, "Shift front", true, 0.0) ?: return null,
        )

        val roll = number(ROLL, "Roll", true, 0.0) ?: return null
        val pitch = number(OBB_PITCH, "Pitch", true, 0.0) ?: return null
        val yaw = number(OBB_YAW, "Yaw", true, 0.0) ?: return null
        val obb = rotateAperture || pitch != 0.0 || yaw != 0.0

        val linkPos = if (linked) {
            BlockPos(
                int(LX, "X", pos.x) ?: return null,
                int(LY, "Y", pos.y) ?: return null,
                int(LZ, "Z", pos.z) ?: return null
            )
        } else {
            pos
        }

        return PortalEditorConfig(
            shape,
            facing,
            EditorLink(linked, linkPos.asLong(), linkDim.ifEmpty { dimension }, linkBoth, linkMode),
            EditorFlags(exitOnly, noRender, copyShape && linked, side, passThrough, roll.toFloat(), noSelfRender,
                interpolateGeometry, mirror, mobVision, orientedCollision || obb, pitch.toFloat(), yaw.toFloat(), obb, deepView, noFog),
            text[PORTAL_NAME].orEmpty(),
            thickness,
        )
    }

    fun previewBox(): AABB? {
        val o = PortalOrientation(front, top, mirrored)
        if (!o.isValid) return null
        val be = minecraft?.level?.getBlockEntity(pos) as? PortalControllerBlockEntity

        fun num(key: String, fallback: Double) = text[key]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback

        val local = when (mode) {
            EditorShapeMode.FIXED -> runCatching {
                PortalShape(
                    num(W, 1.0), num(H, 1.0), num(R, 0.0), num(U, 0.0), num(F, 0.0), max(0.0, num(T, 1.0))
                ).localBox(o)
            }.getOrNull()

            EditorShapeMode.INFINITE -> runCatching {
                PortalShape(9.0, 9.0, offsetFront = num(F, 0.0), thickness = max(0.0, num(T, 1.0))).localBox(o)
            }.getOrNull()

            else -> be?.localAabb
        } ?: return null

        val forward = if (mode == EditorShapeMode.EXTENDERS) be?.planeForward ?: o.front else o.front
        val offset = num(PLANE, 0.0).coerceIn(-2.0, 2.0)

        val s = PortalControllerBlockEntity.clampShift(Vec3(num(SR, 0.0), num(SU, 0.0), num(SF, 0.0)))
        val r = o.right
        val t = o.top
        val f = o.front
        val shiftX = r.x * s.x + t.stepX * s.y + f.stepX * s.z
        val shiftY = r.y * s.x + t.stepY * s.y + f.stepY * s.z
        val shiftZ = r.z * s.x + t.stepZ * s.y + f.stepZ * s.z

        return local.move(pos)
            .move(shiftX, shiftY, shiftZ)
            .move(forward.stepX * offset, forward.stepY * offset, forward.stepZ * offset)
    }

    fun previewPlane(): PortalPlane? {
        val box = previewBox() ?: return null
        val orientation = previewOrientation() ?: return null
        fun angle(key: String) = text[key]?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
        val rotation = PortalRotation(angle(OBB_PITCH), angle(OBB_YAW), angle(ROLL))
        val enabled = rotateAperture || rotation.pitch != 0f || rotation.yaw != 0f
        val axis = if (mode == EditorShapeMode.EXTENDERS)
            (minecraft?.level?.getBlockEntity(pos) as? PortalControllerBlockEntity)?.portalAxis ?: orientation.front.axis
            else orientation.front.axis
        return PortalPlane(box, axis, if (enabled && rotation != PortalRotation()) rotation.frame(orientation) else null)
    }

    fun previewThicknessBox(): AABB? {
        if (!customThickness) return null
        val orientation = previewOrientation() ?: return null
        val center = previewBox()?.center ?: return null
        fun num(key: String, fallback: Double) = text[key]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback
        return EditorThicknessBox(
            true, num(CW, 1.0), num(CH, 1.0), num(CD, 1.0),
            num(CR, 0.0), num(CU, 0.0), num(CF, 0.0)
        ).box()?.worldBox(orientation, center)
    }

    fun previewOrientation(): PortalOrientation? = PortalOrientation(front, top, mirrored).takeIf { it.isValid }

    fun previewRoll(): Float = text[ROLL]?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toFloat() ?: 0f

    fun partnerBox(): AABB? {
        if (!linked) return null
        val level = minecraft?.level ?: return null
        if (linkDim != level.dimension().location().toString()) return null
        val x = text[LX]?.toDoubleOrNull()?.toInt() ?: return null
        val y = text[LY]?.toDoubleOrNull()?.toInt() ?: return null
        val z = text[LZ]?.toDoubleOrNull()?.toInt() ?: return null
        val p = BlockPos(x, y, z)
        val other = level.getBlockEntity(p) as? PortalControllerBlockEntity
        return other?.portalBox ?: AABB(p).inflate(0.05)
    }

    companion object {
        private const val PORTAL_NAME = "portalName"
        private const val TAB_SHAPE = 0
        private const val TAB_FACING = 1
        private const val TAB_LINK = 2
        private const val TAB_COLLISION = 3
        private const val TAB_OPTIONS = 4
        private const val TAB_OBB = 5

        private const val W = "w"
        private const val H = "h"
        private const val R = "r"
        private const val U = "u"
        private const val F = "f"
        private const val T = "t"
        private const val CW = "collisionWidth"
        private const val CH = "collisionHeight"
        private const val CD = "collisionDepth"
        private const val CR = "collisionRight"
        private const val CU = "collisionUp"
        private const val CF = "collisionFront"
        private const val PLANE = "plane"
        private const val ROLL = "roll"
        private const val OBB_PITCH = "obbPitch"
        private const val OBB_YAW = "obbYaw"
        private const val LX = "lx"
        private const val LY = "ly"
        private const val LZ = "lz"
        private const val SR = "sr"
        private const val SU = "su"
        private const val SF = "sf"


        private val SIDE_NAMES = listOf("both sides", "front only", "back only")
    }
}
