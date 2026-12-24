package dev.dominiklol.brokenportals.impl.client.compat.iris

import dev.dominiklol.brokenportals.impl.mixin.compat.iris.IrisPipelineAccessor
import dev.dominiklol.brokenportals.impl.mixin.compat.iris.IrisRenderTargetsAccessor
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.irisshaders.iris.pipeline.IrisRenderingPipeline
import net.irisshaders.iris.pipeline.WorldRenderingPipeline
import net.irisshaders.iris.uniforms.CapturedRenderingState
import org.lwjgl.opengl.*
import java.util.*
import kotlin.math.ceil
import kotlin.math.floor

object IrisHistoryGuard {
    @JvmField
    var protectMainView = true

    @JvmField
    var perPortalHistory = true

    @JvmField
    var maxIdleFrames = 20

    @JvmField
    var maxPortalSlots = 32

    private const val MAIN = 0L

    private class History(
        val ids: IntArray,
        val widths: IntArray,
        val heights: IntArray,
        val clearColors: Array<FloatArray>,
        val integer: BooleanArray,
    ) {
        fun sameLayout(o: History) =
            ids.contentEquals(o.ids) && widths.contentEquals(o.widths) && heights.contentEquals(o.heights)
    }

    private class Slot(val copies: IntArray, val source: History, var lastUsed: Int) {
        fun destroy() = copies.forEach { if (it != 0) GL11.glDeleteTextures(it) }
    }

    private class Store {
        val slots = Long2ObjectOpenHashMap<Slot>()
    }

    private val stores = IdentityHashMap<WorldRenderingPipeline, Store>()
    private var batch = 0
    private var lastHome: WorldRenderingPipeline? = null

    private val supported: Boolean by lazy {
        val c = GL.getCapabilities()
        (c.OpenGL43 || c.GL_ARB_copy_image) && (c.OpenGL42 || c.GL_ARB_texture_storage) &&
            (c.OpenGL44 || c.GL_ARB_clear_texture)
    }

    fun beginBatch(home: WorldRenderingPipeline?) {
        batch++
        dropDeadStores()
        if (home !== lastHome) {
            clear()
            lastHome = home
        }
        evictIdle()
        if (!protectMainView || home == null) return
        save(home, MAIN)
    }

    fun enterView(pipeline: WorldRenderingPipeline?, key: Long, region: IntArray? = null, screenW: Int = 0, screenH: Int = 0) {
        if (!perPortalHistory || pipeline == null || !supported) return
        val src = historyTextures(pipeline) ?: return
        val slot = stores[pipeline]?.slots?.get(key)
        if (slot != null && slot.source.sameLayout(src)) {
            slot.lastUsed = batch
            for (i in src.ids.indices) copyRegion(slot.copies[i], src.ids[i], src.widths[i], src.heights[i], region, screenW, screenH)
        } else {
            reset(src)
        }
    }

    fun leaveView(pipeline: WorldRenderingPipeline?, key: Long, region: IntArray? = null, screenW: Int = 0, screenH: Int = 0) {
        if (!perPortalHistory || pipeline == null) return
        save(pipeline, key, region, screenW, screenH)
    }

    private fun copyRegion(src: Int, dst: Int, w: Int, h: Int, region: IntArray?, screenW: Int, screenH: Int) {
        if (region == null || screenW <= 0 || screenH <= 0) return copy(src, dst, w, h)

        val sx = w.toDouble() / screenW
        val sy = h.toDouble() / screenH

        val x0 = floor(region[0] * sx).toInt().coerceIn(0, w)
        val y0 = floor(region[1] * sy).toInt().coerceIn(0, h)
        val x1 = ceil((region[0] + region[2]) * sx).toInt().coerceIn(x0, w)
        val y1 = ceil((region[1] + region[3]) * sy).toInt().coerceIn(y0, h)

        if (x1 <= x0 || y1 <= y0) return
        GL43.glCopyImageSubData(src, GL11.GL_TEXTURE_2D, 0, x0, y0, 0, dst, GL11.GL_TEXTURE_2D, 0, x0, y0, 0,
            x1 - x0, y1 - y0, 1)
    }

    fun endBatch(home: WorldRenderingPipeline?) {
        if (!protectMainView || home == null || !supported) return
        if (!isAlive(home)) {
            forget(home)
            if (lastHome === home) lastHome = null
            return
        }
        val src = historyTextures(home) ?: return
        val slot = stores[home]?.slots?.get(MAIN) ?: return
        if (!slot.source.sameLayout(src)) return
        for (i in src.ids.indices) copy(slot.copies[i], src.ids[i], src.widths[i], src.heights[i])
    }

    @JvmStatic
    internal fun isAlive(pipeline: WorldRenderingPipeline?): Boolean {
        if (pipeline == null) return false
        if (pipeline !is IrisRenderingPipeline) return true
        val targets = (pipeline as IrisPipelineAccessor).`bp$getRenderTargets`() ?: return false
        return !(targets as IrisRenderTargetsAccessor).`bp$isDestroyed`()
    }

    private fun dropDeadStores() {
        val it = stores.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (!isAlive(e.key)) {
                e.value.slots.values.forEach { slot -> slot.destroy() }
                it.remove()
            }
        }
        lastHome?.let { if (!isAlive(it)) lastHome = null }
    }

    fun forget(pipeline: WorldRenderingPipeline) {
        stores.remove(pipeline)?.slots?.values?.forEach { it.destroy() }
    }

    fun clear() {
        stores.values.forEach { s -> s.slots.values.forEach { it.destroy() } }
        stores.clear()
    }

    private fun evictIdle() {
        for (store in stores.values) {
            val it = store.slots.long2ObjectEntrySet().iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.longKey != MAIN && batch - e.value.lastUsed > maxIdleFrames) {
                    e.value.destroy()
                    it.remove()
                }
            }
        }
    }

    private fun historyTextures(pipeline: WorldRenderingPipeline): History? {
        if (pipeline !is IrisRenderingPipeline) return null
        if (!isAlive(pipeline)) return null
        val acc = pipeline as IrisPipelineAccessor
        val targets = acc.`bp$getRenderTargets`() ?: return null
        val settings = acc.`bp$getPackDirectives`().renderTargetDirectives.renderTargetSettings
        val ids = ArrayList<Int>()
        val ws = ArrayList<Int>()
        val hs = ArrayList<Int>()
        val colors = ArrayList<FloatArray>()
        val ints = ArrayList<Boolean>()
        for ([index, s] in settings) {
            if (s.shouldClear() || index >= targets.renderTargetCount) continue
            val t = targets.get(index) ?: continue
            val color = s.clearColor.map { floatArrayOf(it.x, it.y, it.z, it.w) }.orElseGet { defaultClear(index) }
            val integer = t.internalFormat.pixelFormat.isInteger
            for (id in intArrayOf(t.mainTexture, t.altTexture)) {
                ids += id; ws += t.width; hs += t.height; colors += color; ints += integer
            }
        }
        if (ids.isEmpty()) return null
        return History(ids.toIntArray(), ws.toIntArray(), hs.toIntArray(), colors.toTypedArray(), ints.toBooleanArray())
    }

    private fun defaultClear(index: Int): FloatArray = when (index) {
        0 -> CapturedRenderingState.INSTANCE.fogColor.let { floatArrayOf(it.x.toFloat(), it.y.toFloat(), it.z.toFloat(), 1f) }
        1 -> floatArrayOf(1f, 1f, 1f, 1f)
        else -> floatArrayOf(0f, 0f, 0f, 0f)
    }

    private fun reset(src: History) {
        for (i in src.ids.indices) {
            val c = src.clearColors[i]
            if (src.integer[i]) {
                val v = intArrayOf(c[0].toInt(), c[1].toInt(), c[2].toInt(), c[3].toInt())
                ARBClearTexture.glClearTexImage(src.ids[i], 0, GL30.GL_RGBA_INTEGER, GL11.GL_INT, v)
            } else {
                ARBClearTexture.glClearTexImage(src.ids[i], 0, GL11.GL_RGBA, GL11.GL_FLOAT, c)
            }
        }
    }

    private fun save(pipeline: WorldRenderingPipeline, key: Long, region: IntArray? = null, screenW: Int = 0, screenH: Int = 0) {
        if (!supported) return
        val src = historyTextures(pipeline) ?: return
        val store = stores.getOrPut(pipeline) { Store() }
        var slot = store.slots.get(key)

        if (slot == null || !slot.source.sameLayout(src)) {
            slot?.destroy()
            if (slot == null && key != MAIN && store.slots.size > maxPortalSlots) return
            slot = Slot(IntArray(src.ids.size) { allocLike(src.ids[it], src.widths[it], src.heights[it]) }, src, batch)
            store.slots.put(key, slot)

            for (i in src.ids.indices) copy(src.ids[i], slot.copies[i], src.widths[i], src.heights[i])
            slot.lastUsed = batch
            return
        }

        slot.lastUsed = batch
        for (i in src.ids.indices) copyRegion(src.ids[i], slot.copies[i], src.widths[i], src.heights[i], region, screenW, screenH)
    }

    private fun allocLike(source: Int, w: Int, h: Int): Int {
        val prev = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, source)
        val format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT)
        val tex = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex)
        GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, format, w, h)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prev)
        return tex
    }

    private fun copy(src: Int, dst: Int, w: Int, h: Int) {
        GL43.glCopyImageSubData(src, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, dst, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, w, h, 1)
    }
}