package dev.dominiklol.brokenportals.impl.client.gui

import dev.dominiklol.brokenportals.impl.builder.PortalBuilderMode
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderModeRequest
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderState
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.client.gui.components.Button
import net.minecraft.network.chat.Component
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly

@SideOnly(Side.CLIENT)
internal class PortalBuilderScreen(
    private val current: PortalBuilderMode,
    private val hasSelection: Boolean,
    private val pendingPair: PortalBuilderState.Selection?,
) : PortalTabbedScreen(Component.literal("Advanced portal tools")) {
    override val tabs = listOf("Build", "Shape", "Transform", "Manage", "N:1")
    private var initialized = false

    override fun header() = "Advanced portal tools"

    override fun init() {
        if (!initialized) {
            initialized = true
            selectTab(MODES.indexOfFirst { current in it }.coerceAtLeast(0))
            needsRebuild = false
        }
        super.init()
    }

    override fun clientStatus() = buildList {
        add(StatusLine.ok("Current mode: ${current.label}"))
        add(StatusLine.info(current.hint))
        pendingPair?.let { (val pos, val dim) ->
            add(StatusLine.info("First portal: ${pos.toShortString()} in $dim"))
            add(StatusLine.info("Clearing the selection leaves the first portal in place."))
        }
    }

    override fun buildTab(index: Int) {
        for ([i, mode] in MODES[index].withIndex()) {
            val y = row(i)
            val label = if (mode == current) "* ${mode.label}" else mode.label
            addRenderableWidget(Button.builder(Component.literal(label)) {
                PacketSender.sendToServer(BPPackets.PORTAL_BUILDER_MODE_PACKET.of(PortalBuilderModeRequest(mode.id)))
                onClose()
            }.bounds(left, y, 132, 20).build())
            hint(mode.hint, left + 142, y)
        }
    }

    override fun buildFooter(y: Int) {
        addRenderableWidget(Button.builder(Component.literal("Simple mode")) {
            PacketSender.sendToServer(BPPackets.PORTAL_BUILDER_MODE_PACKET.of(PortalBuilderModeRequest(PortalBuilderMode.BUILD.id)))
            onClose()
        }
            .bounds(left + PANEL_W - 80, y, 80, 20).build())
        if (hasSelection || pendingPair != null) {
            addRenderableWidget(Button.builder(Component.literal("Clear selection")) {
                PacketSender.sendToServer(BPPackets.PORTAL_BUILDER_MODE_PACKET.of(
                    PortalBuilderModeRequest(PortalBuilderModeRequest.CLEAR_SELECTION)
                ))
                onClose()
            }.bounds(left, y, 104, 20).build())
        }
    }

    companion object {
        private val MODES = listOf(
            listOf(PortalBuilderMode.CREATE, PortalBuilderMode.CREATE_PAIR, PortalBuilderMode.OPENING,
                PortalBuilderMode.COPY, PortalBuilderMode.MIRROR, PortalBuilderMode.GRAB_PLANE),
            listOf(PortalBuilderMode.WIDER, PortalBuilderMode.NARROWER, PortalBuilderMode.TALLER, PortalBuilderMode.SHORTER,
                PortalBuilderMode.SIDE, PortalBuilderMode.PASS_THROUGH),
            listOf(PortalBuilderMode.ROLL, PortalBuilderMode.PITCH, PortalBuilderMode.YAW, PortalBuilderMode.OFFSET_FORWARD,
                PortalBuilderMode.OFFSET_BACK, PortalBuilderMode.SHIFT),
            listOf(PortalBuilderMode.LINK, PortalBuilderMode.UNLINK, PortalBuilderMode.MOVE_CONTROLLER, PortalBuilderMode.EDIT,
                PortalBuilderMode.CONVERT, PortalBuilderMode.REMOVE),
            listOf(PortalBuilderMode.SET_MASTER, PortalBuilderMode.ADD_ENTRANCE, PortalBuilderMode.SET_DEFAULT),
        )
    }
}
