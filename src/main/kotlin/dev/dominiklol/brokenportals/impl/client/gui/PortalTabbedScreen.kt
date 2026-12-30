package dev.dominiklol.brokenportals.impl.client.gui

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.AbstractButton
import net.minecraft.client.gui.components.Checkbox
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import org.lwjgl.glfw.GLFW
import java.util.*
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

@SideOnly(Side.CLIENT)
abstract class PortalTabbedScreen(title: Component) : Screen(title) {
    protected abstract val tabs: List<String>

    protected abstract fun header(): String

    protected abstract fun buildTab(index: Int)

    protected abstract fun buildFooter(y: Int)

    protected open fun clientStatus(): List<StatusLine> = emptyList()

    protected val text = HashMap<String, String>()
    protected var status: List<StatusLine> = emptyList()
        set(value) {
            field = value
            statusScroll = 0
        }
    protected var localMessage: StatusLine? = null
    protected var needsRebuild = false

    protected var left = 0
        private set
    protected var topY = 0
        private set

    private var sideLeft = 0
    private var uiScale = 1f
    private var tab = 0
    private var statusScroll = 0
    private var statusMaxScroll = 0
    private val labels = mutableListOf<Label>()

    private class Label(val text: String, val x: Int, val y: Int, val color: Int)

    override fun init() {
        labels.clear()

        val guiScale = minecraft!!.window.guiScale.toFloat()
        val fit = min(width.toFloat() / (TOTAL_W + 16), height.toFloat() / (PANEL_H + 16))
        uiScale = min(TARGET_SCALE / guiScale, fit)

        val virtualW = (width / uiScale).toInt()
        val virtualH = (height / uiScale).toInt()
        sideLeft = (virtualW - TOTAL_W) / 2
        left = sideLeft + SIDE_W + SIDE_GAP
        topY = max(6, (virtualH - PANEL_H) / 2)

        tab = tab.coerceIn(0, tabs.lastIndex)
        val w = PANEL_W / tabs.size
        for ([i, name] in tabs.withIndex()) {
            val tw = if (i == tabs.lastIndex) PANEL_W - i * w else w
            addRenderableWidget(TabButton(left + i * w, topY + TAB_TOP, tw, i, name))
        }

        buildTab(tab)
        buildFooter(topY + FOOTER_TOP)
    }

    protected fun selectTab(index: Int) {
        if (index == tab) return
        tab = index
        needsRebuild = true
    }

    protected fun row(i: Int) = topY + CONTENT_TOP + i * ROW

    protected fun addLabel(text: String, x: Int, y: Int, color: Int = LABEL_COLOR) {
        labels += Label(text, x, y + 6, color)
    }

    protected fun hint(text: String, x: Int, y: Int) {
        val room = left + PANEL_W - x
        if (font.width(text) <= room) {
            addLabel(text, x, y, HINT_COLOR)
            return
        }
        val lines = font.splitter.splitLines(text, room, Style.EMPTY).map { it.string.trim() }
        var second = lines.drop(1).joinToString(" ")
        if (font.width(second) > room) second = font.plainSubstrByWidth(second, room - font.width("…")) + "…"
        labels += Label(lines[0], x, y + 1, HINT_COLOR)
        labels += Label(second, x, y + 11, HINT_COLOR)
    }

    protected fun numberField(
        label: String, key: String, x: Int, y: Int, enabled: Boolean, labelW: Int = 50, boxW: Int = 64
    ): EditBox {
        if (label.isNotEmpty()) addLabel(label, x, y)
        val box = EditBox(font, x + labelW, y + 1, boxW, 18, Component.literal(label))
        box.setMaxLength(16)
        box.setFilter { it.isEmpty() || NUMBER.matches(it) }
        box.value = text[key] ?: ""
        box.setResponder { text[key] = it }
        box.active = enabled
        box.setEditable(enabled)
        return addRenderableWidget(box)
    }

    protected fun readNumber(key: String, default: Double): Double? {
        val raw = text[key]?.trim().orEmpty()
        if (raw.isEmpty()) {
            text[key] = fmt(default)
            needsRebuild = true
            return default
        }
        return raw.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    protected fun readInt(key: String, default: Int): Int? {
        val raw = text[key]?.trim().orEmpty()
        if (raw.isEmpty()) {
            text[key] = default.toString()
            needsRebuild = true
            return default
        }
        return raw.toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt()
    }

    protected fun checkbox(label: String, value: Boolean, x: Int, y: Int, set: (Boolean) -> Unit): Checkbox =
        Checkbox.builder(Component.literal(label), font)
            .pos(x, y)
            .selected(value)
            .onValueChange { _, v -> set(v) }
            .build()

    protected fun dimensionIds(vararg extra: String): List<String> {
        val known = minecraft?.connection?.levels()?.map { it.location().toString() } ?: emptyList()
        return (known + extra).filter { it.isNotEmpty() }.distinct().sorted()
    }

    private fun orderedLines(): List<StatusLine> {
        val [flagged, other] = (clientStatus() + status).partition { rank(levelOf(it)) >= 2 }
        return buildList {
            addAll(listOfNotNull(this@PortalTabbedScreen.localMessage))
            addAll(flagged)
            addAll(other)
        }
    }

    private fun worstLevel(): Int? = orderedLines().map { levelOf(it) }.maxByOrNull { rank(it) }

    private fun overStatus(x: Double, y: Double) =
        x >= sideLeft && x < sideLeft + SIDE_W && y >= topY + TAB_TOP && y < topY + PANEL_H

    override fun renderBackground(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        g.fill(sideLeft - 8, topY - 8, left + PANEL_W + 8, topY + PANEL_H + 8, PANEL_COLOR)
        val lineY = topY + TAB_TOP + TAB_H
        g.fill(left, lineY, left + PANEL_W, lineY + 1, TAB_SELECTED)
    }

    override fun render(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        if (needsRebuild) {
            needsRebuild = false
            rebuildWidgets()
        }
        g.pose().pushPose()
        g.pose().scale(uiScale, uiScale, 1f)
        try {
            renderScaled(g, (mouseX / uiScale).toInt(), (mouseY / uiScale).toInt(), partialTick)
        } finally {
            g.pose().popPose()
        }
    }

    private fun renderScaled(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.render(g, mouseX, mouseY, partialTick)

        g.drawString(font, header(), sideLeft, topY, 0xFFFFFF)
        for (l in labels) g.drawString(font, l.text, l.x, l.y, l.color)

        renderStatus(g)
    }

    private fun renderStatus(g: GuiGraphics) {
        val x = sideLeft
        val hy = topY + TAB_TOP
        val bottom = topY + PANEL_H

        g.fill(x, hy, x + SIDE_W, hy + TAB_H, TAB_SELECTED)
        g.fill(x, hy, x + SIDE_W, hy + 1, TAB_ACCENT)
        val worst = worstLevel()
        val flagged = worst == StatusLine.ERROR || worst == StatusLine.WARN
        val title = if (flagged) prefix(worst) + "Status" else "Status"
        g.drawCenteredString(font, title, x + SIDE_W / 2, hy + (TAB_H - 8) / 2, if (flagged) color(worst) else 0xFFFFFF)

        val bodyTop = hy + TAB_H
        g.fill(x, bodyTop, x + SIDE_W, bottom, STATUS_BG)

        val rows = ArrayList<Pair<FormattedCharSequence, Int>>()
        for ((level, text) in orderedLines()) {
            for (seq in font.split(Component.literal(prefix(level) + text), SIDE_W - 10)) rows += seq to color(level)
        }
        if (rows.isEmpty()) rows += Component.literal("Nothing to report").visualOrderText to HINT_COLOR

        val textTop = bodyTop + 5
        val visible = max(1, (bottom - 3 - textTop) / 10)
        statusMaxScroll = max(0, rows.size - visible)
        statusScroll = statusScroll.coerceIn(0, statusMaxScroll)

        var y = textTop
        for (i in statusScroll until min(rows.size, statusScroll + visible)) {
            val [seq, c] = rows[i]
            g.drawString(font, seq, x + 4, y, c)
            y += 10
        }

        if (statusMaxScroll > 0) {
            val trackH = visible * 10
            val thumbH = max(8, trackH * visible / rows.size)
            val thumbY = textTop + (trackH - thumbH) * statusScroll / statusMaxScroll
            g.fill(x + SIDE_W - 3, textTop, x + SIDE_W - 1, textTop + trackH, SCROLL_TRACK)
            g.fill(x + SIDE_W - 3, thumbY, x + SIDE_W - 1, thumbY + thumbH, SCROLL_THUMB)
        }
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (keyCode == GLFW.GLFW_KEY_TAB && hasControlDown()) {
            selectTab(Math.floorMod(tab + if (hasShiftDown()) -1 else 1, tabs.size))
            return true
        }
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int) =
        super.mouseClicked(mouseX / uiScale, mouseY / uiScale, button)

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int) =
        super.mouseReleased(mouseX / uiScale, mouseY / uiScale, button)

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double) =
        super.mouseDragged(mouseX / uiScale, mouseY / uiScale, button, dragX / uiScale, dragY / uiScale)

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val x = mouseX / uiScale
        val y = mouseY / uiScale
        if (overStatus(x, y)) {
            statusScroll = (statusScroll - sign(scrollY).toInt() * 2).coerceIn(0, statusMaxScroll)
            return true
        }
        return super.mouseScrolled(x, y, scrollX, scrollY)
    }

    override fun mouseMoved(mouseX: Double, mouseY: Double) =
        super.mouseMoved(mouseX / uiScale, mouseY / uiScale)

    override fun isPauseScreen() = false

    private inner class TabButton(x: Int, y: Int, w: Int, private val index: Int, name: String) :
        AbstractButton(x, y, w, TAB_H, Component.literal(name)) {

        override fun onPress() = selectTab(index)

        override fun renderWidget(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
            val selected = index == tab
            val bg = when {
                selected -> TAB_SELECTED
                isHovered() -> TAB_HOVER
                else -> TAB_IDLE
            }
            g.fill(x, y, x + width - 1, y + height, bg)
            if (selected) g.fill(x, y, x + width - 1, y + 1, TAB_ACCENT)
            g.drawCenteredString(font, message, x + width / 2, y + (height - 8) / 2, if (selected) 0xFFFFFF else 0xA0A0A0)
        }

        override fun updateWidgetNarration(output: NarrationElementOutput) = defaultButtonNarrationText(output)
    }

    companion object {
        private const val TARGET_SCALE = 2f

        internal const val PANEL_W = 360
        internal const val ROW = 22

        private const val SIDE_W = 190
        private const val SIDE_GAP = 10
        private const val TOTAL_W = SIDE_W + SIDE_GAP + PANEL_W

        private const val TAB_TOP = 13
        private const val TAB_H = 18
        private const val CONTENT_TOP = TAB_TOP + TAB_H + 8
        private const val CONTENT_ROWS = 7
        private const val FOOTER_TOP = CONTENT_TOP + ROW * CONTENT_ROWS + 4
        private const val PANEL_H = FOOTER_TOP + 20

        private const val PANEL_COLOR = 0xD0101010.toInt()
        private const val STATUS_BG = 0x60000000
        private const val SCROLL_TRACK = 0x40FFFFFF
        private const val SCROLL_THUMB = 0xA0FFFFFF.toInt()
        private const val TAB_IDLE = 0xC0202020.toInt()
        private const val TAB_HOVER = 0xE0303030.toInt()
        private const val TAB_SELECTED = 0xFF3A3A3A.toInt()
        private const val TAB_ACCENT = 0xFFB070FF.toInt()
        private const val LABEL_COLOR = 0xA0A0A0
        private const val HINT_COLOR = 0x707070

        private val NUMBER = Regex("^-?\\d*\\.?\\d*$")

        internal fun fmt(v: Double): String {
            if (v == 0.0) return "0"
            return "%.5f".format(Locale.ROOT, v).trimEnd('0').trimEnd('.')
        }

        @Suppress("DestructingShortFormNameMismatch")
        private fun levelOf(line: StatusLine): Int {
            val (level, _) = line
            return level
        }

        private fun rank(level: Int) = when (level) {
            StatusLine.ERROR -> 3
            StatusLine.WARN -> 2
            StatusLine.OK -> 1
            else -> 0
        }

        private fun prefix(level: Int) = when (level) {
            StatusLine.OK -> "✔ "
            StatusLine.WARN -> "⚠ "
            StatusLine.ERROR -> "✖ "
            else -> "• "
        }

        private fun color(level: Int) = when (level) {
            StatusLine.OK -> 0x55FF55
            StatusLine.WARN -> 0xFFCC33
            StatusLine.ERROR -> 0xFF5555
            else -> 0xBBBBBB
        }
    }
}