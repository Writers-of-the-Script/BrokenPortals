package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.logging.LogUtils
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL33
import java.util.*

internal object PortalGpuProfiler {
    enum class Stage {
        TOTAL, REAL_VIEW, REPEATED_GEOMETRY, TRACED, COMPOSITE, CAPS,
        IRIS_SETUP, IRIS_HISTORY, IRIS_LEVEL, IRIS_SHADOW, IRIS_DEFERRED, IRIS_COMPOSITE, IRIS_COPY_OUT,
    }

    private const val MAX_QUERIES = 2048
    private const val SAMPLE_INTERVAL = 20
    private val logger = LogUtils.getLogger()
    private data class Span(val stage: Stage, val start: Int, val end: Int)
    private class Batch(val frame: Int, val sampled: Boolean) { val spans = ArrayList<Span>(); var dropped = 0 }
    private val free = ArrayDeque<Int>()
    private val pending = ArrayDeque<Batch>()
    private var current: Batch? = null
    private var allocated = 0
    private var supported: Boolean? = null
    private var lastReport = -1000
    private var latest = "waiting for GPU results"
    private var enabledLast = false

    fun beginFrame(frame: Int, enabled: Boolean) {
        current = null
        if (!enabled) {
            if (enabledLast) clear()
            enabledLast = false
            return
        }
        enabledLast = true
        if (supported == null) {
            val caps = GL.getCapabilities()
            supported = caps.OpenGL33 || caps.GL_ARB_timer_query
            if (supported != true) logger.warn("[portal] GPU timer queries unavailable")
        }
        if (supported != true) return

        repeat(4) {
            val batch = pending.peekFirst() ?: return@repeat
            if (batch.spans.any { (val start, val end) ->
                    GL15.glGetQueryObjecti(end, GL15.GL_QUERY_RESULT_AVAILABLE) == 0 ||
                    GL15.glGetQueryObjecti(start, GL15.GL_QUERY_RESULT_AVAILABLE) == 0 }) return@repeat
            pending.removeFirst()
            val times = LongArray(Stage.entries.size)
            val counts = IntArray(Stage.entries.size)
            for ((val stage, val start, val end) in batch.spans) {
                val a = GL33.glGetQueryObjectui64(start, GL15.GL_QUERY_RESULT)
                val b = GL33.glGetQueryObjectui64(end, GL15.GL_QUERY_RESULT)
                times[stage.ordinal] += (b-a).coerceAtLeast(0L)
                counts[stage.ordinal]++
                free.add(start); free.add(end)
            }
            fun summary(stages: List<Stage>): String = "frame=${batch.frame} dropped=${batch.dropped} " + stages.joinToString(" ") { stage ->
                val i = stage.ordinal
                if (counts[i] == 0) "${stage.name.lowercase(Locale.ROOT)}=--" else
                    "${stage.name.lowercase(Locale.ROOT)}=${String.format(Locale.ROOT, "%.3f", times[i] / 1e6)}ms(${counts[i]})"
            }
            if (batch.sampled && counts[Stage.TOTAL.ordinal] > 0) latest = summary(Stage.entries)
        }
        if (frame - lastReport >= 80) {
            logger.info("[portal] GPU {}", latest)
            lastReport = frame
        }
        if (pending.size < 8) current = Batch(frame, frame % SAMPLE_INTERVAL == 0)
    }

    private fun query(): Int {
        if (free.isNotEmpty()) return free.removeFirst()
        if (allocated >= MAX_QUERIES) return 0
        val id = GL15.glGenQueries()
        if (id != 0) allocated++
        return id
    }

    fun begin(stage: Stage): Int {
        val batch = current ?: return -1
        if (!batch.sampled) return -1
        val a = query(); if (a == 0) { batch.dropped++; return -1 }
        val b = query(); if (b == 0) { free.add(a); batch.dropped++; return -1 }
        GL33.glQueryCounter(a, GL33.GL_TIMESTAMP)
        batch.spans.add(Span(stage,a,b))
        return batch.spans.lastIndex
    }

    fun end(token: Int) {
        if (token < 0) return
        val span = current?.spans?.getOrNull(token) ?: return
        GL33.glQueryCounter(span.end, GL33.GL_TIMESTAMP)
    }

    inline fun <T> measure(stage: Stage, block: () -> T): T {
        val token = begin(stage)
        try { return block() } finally { end(token) }
    }

    fun endFrame() {
        current?.let { if (it.spans.isNotEmpty()) pending.add(it) }
        current = null
    }

    fun clear() {
        current?.spans?.forEach { (val start, val end) -> GL15.glDeleteQueries(start); GL15.glDeleteQueries(end) }
        for (batch in pending) for ((val start, val end) in batch.spans) { GL15.glDeleteQueries(start); GL15.glDeleteQueries(
            end
        ) }
        for (q in free) GL15.glDeleteQueries(q)
        pending.clear(); free.clear(); current = null; allocated = 0
        latest = "waiting for GPU results"; lastReport = -1000
    }
}
