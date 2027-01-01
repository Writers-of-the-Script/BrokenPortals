package dev.dominiklol.brokenportals.impl.client.gui

import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.builder.PortalBuildRequest.Action
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderMode
import dev.dominiklol.brokenportals.impl.client.handling.PortalBuildClient
import dev.dominiklol.brokenportals.impl.client.handling.PortalEditorClient
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import net.minecraft.client.gui.components.Button
import net.minecraft.network.chat.Component
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly

@SideOnly(Side.CLIENT)
internal class PortalBuildScreen(private val portal: PortalControllerBlockEntity?) :
    PortalTabbedScreen(Component.literal("Portal Builder")) {
    private var shownSide = portal?.side
    override val tabs = if (portal != null) listOf("This portal", "Settings") else listOf("Settings")

    override fun header() = "Portal Builder"

    override fun clientStatus() = buildList {
        if (portal == null) {
            add(StatusLine.info("Click an opening to fill it, or click two corners."))
            add(StatusLine.info("Then place the exit where the portal should lead."))
            add(StatusLine.info("Click a finished portal to change it."))
            return@buildList
        }
        add(StatusLine.info("Size: ${portal.sizeDescription}"))
        add(when {
            portal.mirror -> StatusLine.ok("Mirror")
            portal.linkMode != PortalLinkMode.PAIR -> StatusLine.info("Part of an N:1 group")
            portal.linkedPos == null -> StatusLine.warn("Not linked yet")
            else -> StatusLine.ok("Linked to ${portal.linkedPos?.toShortString()}")
        })
    }

    override fun buildTab(index: Int) {
        if (portal == null || index == 1) settings() else actions(portal)
    }

    private fun actions(portal: PortalControllerBlockEntity) {
        val pair = portal.linkMode == PortalLinkMode.PAIR
        val linked = portal.linkedPos != null

        action(0, "Choose exit", "Place the other end, or click a portal", Action.CONTINUE, pair && !portal.mirror && !portal.isInfinite)
        shownSide = portal.side

        val side = when (portal.side) {
            PortalSide.BOTH -> "both"
            PortalSide.FRONT -> "front"
            PortalSide.BACK -> "back"
        }

        button(1, "Side: $side", "Which side can be entered. The arrow is on the front", true) {
            PortalBuildClient.request(Action.SIDE, portal)
        }

        action(2, if (PortalApi.isOneWay(portal)) "Two-way" else "One-way", "Use it in one or both directions", Action.ONE_WAY, pair && linked)
        action(3, if (portal.mirror) "Mirror: on" else "Mirror: off", "Reflect instead of leading somewhere", Action.MIRROR, portal.canMirror)

        action(4, "Unlink", "Keep both portals, but separate them", Action.UNLINK, pair && linked)
        action(5, "Remove", "Ctrl + Z brings it back", Action.REMOVE, true)

        button(6, "More...", "Every setting of this portal", true) {
            onClose()
            PortalEditorClient.onControllerUsed(portal.blockPos)
        }
    }

    override fun tick() {
        super.tick()
        if (portal != null && portal.side != shownSide) {
            shownSide = portal.side
            needsRebuild = true
        }
    }

    private fun settings() {
        button(0, "Grid: ${PortalBuildClient.grid.label}", "Corners and edges snap to this. Also Ctrl + scroll", true) {
            PortalBuildClient.grid = PortalBuildClient.grid.cycle(1)
            needsRebuild = true
        }

        button(1, "Fill openings: ${if (PortalBuildClient.fillHoles) "on" else "off"}", "Doorways, pits, passages and rooms. Hold Ctrl to skip once", true) {
            PortalBuildClient.fillHoles = !PortalBuildClient.fillHoles
            needsRebuild = true
        }

        button(2, "Undo", "Ctrl + Z", true) { PortalBuildClient.undo() }
        button(3, "Redo", "Ctrl + Y", true) { PortalBuildClient.redo() }

        button(4, "Advanced tools...", "N:1 groups, copying, exact steps and more", true) {
            minecraft?.setScreen(PortalBuilderScreen(PortalBuilderMode.BUILD, false, null))
        }
    }

    private fun action(row: Int, label: String, text: String, action: Action, enabled: Boolean) =
        button(row, label, text, enabled) {
            portal?.let { PortalBuildClient.request(action, it) }
            onClose()
        }

    private fun button(row: Int, label: String, text: String, enabled: Boolean, press: () -> Unit) {
        val y = row(row)
        val button = Button.builder(Component.literal(label)) { press() }.bounds(left, y, 132, 20).build()
        button.active = enabled
        addRenderableWidget(button)
        hint(text, left + 142, y)
    }

    override fun buildFooter(y: Int) {
        addRenderableWidget(Button.builder(Component.literal("Close")) { onClose() }.bounds(left + PANEL_W - 80, y, 80, 20).build())
    }
}
