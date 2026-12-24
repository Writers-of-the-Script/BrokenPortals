package dev.dominiklol.brokenportals.impl.client.compat.iris

import com.mojang.blaze3d.platform.GlStateManager
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

object IrisPassScissor {

    private var rect: IntArray? = null
    private var screenW = 0
    private var screenH = 0
    private var enabledByUs = false

    private var levelActive = false
    private var passDepth = 0
    private var suppressed = 0

    private val on: Boolean
        get() = rect != null && suppressed == 0 && (levelActive || passDepth > 0)

    fun beginFrame(portalRect: IntArray?, width: Int, height: Int) {
        rect = if (IrisCompat.scissorPortalPasses) portalRect else null
        screenW = width
        screenH = height
    }

    fun endFrame() {
        rect = null
        levelActive = false
        passDepth = 0
        suppressed = 0
        refresh()
    }

    fun enterLevel() {
        if (!IrisCompat.scissorPortalGeometry) return
        levelActive = true
        refresh()
    }

    fun exitLevel() {
        levelActive = false
        refresh()
    }

    fun suppress() {
        suppressed++
        refresh()
    }

    fun unsuppress() {
        if (suppressed > 0) suppressed--
        refresh()
    }

    private fun refresh() {
        if (on) {
            if (screenW > 0 && screenH > 0) apply(GlStateManager.Viewport.x(), GlStateManager.Viewport.y(),
                GlStateManager.Viewport.width(), GlStateManager.Viewport.height())
        } else if (enabledByUs) {
            GlStateManager._disableScissorTest()
            enabledByUs = false
        }
    }

    fun region(): IntArray? {
        val r = rect ?: return null
        val m = IrisCompat.passScissorMargin
        val x0 = max(0, r[0] - m)
        val y0 = max(0, r[1] - m)
        val x1 = min(screenW, r[0] + r[2] + m)
        val y1 = min(screenH, r[1] + r[3] + m)
        if (x1 <= x0 || y1 <= y0) return null
        return intArrayOf(x0, y0, x1 - x0, y1 - y0)
    }

    /** Around a group of Iris full-screen passes. */
    fun enterPasses() {
        passDepth++
        refresh()
    }

    fun exitPasses() {
        if (passDepth > 0) passDepth--
        refresh()
    }

    @JvmStatic
    fun onViewport(x: Int, y: Int, w: Int, h: Int) {
        if (on) apply(x, y, w, h)
    }

    private fun apply(x: Int, y: Int, w: Int, h: Int) {
        val r = region() ?: return
        if (w <= 0 || h <= 0) return

        val sx = w.toDouble() / screenW
        val sy = h.toDouble() / screenH

        val x0 = (x + floor(r[0] * sx).toInt()).coerceIn(x, x + w)
        val y0 = (y + floor(r[1] * sy).toInt()).coerceIn(y, y + h)
        val x1 = (x + ceil((r[0] + r[2]) * sx).toInt()).coerceIn(x0, x + w)
        val y1 = (y + ceil((r[1] + r[3]) * sy).toInt()).coerceIn(y0, y + h)

        GlStateManager._enableScissorTest()
        GlStateManager._scissorBox(x0, y0, max(1, x1 - x0), max(1, y1 - y0))
        enabledByUs = true
    }
}
