package dev.dominiklol.brokenportals.impl.client.gui

import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderMode
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.client.gui.components.Button
import net.minecraft.network.chat.Component
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly

@SideOnly(Side.CLIENT)
internal class ActionBuilderScreen(private val current: ActionBuilderMode) :
    PortalTabbedScreen(Component.literal("Action Builder")) {

    override val tabs = listOf("Modes")

    override fun header() = "Action Builder"

    override fun clientStatus() = listOf(StatusLine.ok("Current mode: ${current.label}"))

    override fun buildTab(index: Int) {
        for ((i, mode) in ActionBuilderMode.entries.withIndex()) {
            val y = row(i)
            val label = if (mode == current) "✓ ${mode.label}" else mode.label
            addRenderableWidget(Button.builder(Component.literal(label)) {
                if (mode != current) PacketSender.sendToServer(BPPackets.ACTION_BUILDER_MODE_PACKET.of(mode.name))
                onClose()
            }.bounds(left, y, 132, 20).build())
            hint(mode.hint, left + 142, y)
        }
    }

    override fun buildFooter(y: Int) {
        addRenderableWidget(Button.builder(Component.literal("Back to build")) { onClose() }
            .bounds(left + PANEL_W - 80, y, 80, 20).build())
    }
}
