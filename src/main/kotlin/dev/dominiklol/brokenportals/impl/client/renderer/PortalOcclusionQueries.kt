package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import org.lwjgl.opengl.*
import org.lwjgl.system.MemoryStack
import java.util.*

internal object PortalOcclusionQueries {
    private const val MAX_PER_FRAME = 128
    private const val MAX_PENDING = 512
    private const val RECHECK_FRAMES = 8
    private const val MAX_AGE = 24
    private const val MAX_EYE_MOVE_SQ = 0.10 * 0.10
    private const val VIEW_EPS = 0.012f
    private val logger = LogUtils.getLogger()

    class Path(val parent: Path?, val entrance: PortalControllerBlockEntity?, val exit: PortalControllerBlockEntity) {
        private val hash = (parent.hashCode() * 31 + System.identityHashCode(entrance)) * 31 +
            System.identityHashCode(exit)

        override fun hashCode(): Int = hash

        override fun equals(other: Any?): Boolean =
            other is Path && hash == other.hash && entrance === other.entrance && exit === other.exit && parent == other.parent
    }

    @JvmRecord
    private data class Key(
        val level: ClientLevel, val path: Path?, val entrance: PortalControllerBlockEntity, val iris: Boolean,
    )

    internal class Stamp(view: PortalRenderer.View, val epoch: Long) {
        val eye = view.pos
        val rotation = Matrix4f(view.view)
        val projection = Matrix4f(view.projection)
        val rect = view.scissor?.copyOf()
        val exit = view.exitPlane
        val width = view.target.width
        val height = view.target.height
        fun matches(current: PortalRenderer.View, currentEpoch: Long): Boolean =
            epoch == currentEpoch && width == current.target.width && height == current.target.height &&
                exit == current.exitPlane && rect.contentEquals(current.scissor) && eye.distanceToSqr(current.pos) <= MAX_EYE_MOVE_SQ &&
                rotation.equals(current.view, VIEW_EPS) && projection.equals(current.projection, 1e-5f)
        fun stationary(current: PortalRenderer.View): Boolean =
            eye.distanceToSqr(current.pos) <= 1e-6 && rotation.equals(current.view, 0.001f)

        fun coherent(other: Stamp): Boolean =
            epoch == other.epoch && width == other.width && height == other.height &&
                exit == other.exit && rect.contentEquals(other.rect) && eye.distanceToSqr(other.eye) <= MAX_EYE_MOVE_SQ &&
                rotation.equals(other.rotation, VIEW_EPS) && projection.equals(other.projection, 1e-5f)
    }

    internal class History {
        var lastSeen = 0
        var lastIssued = -100000
        var lastResult = -100000
        var inFlight = false
        var hiddenCount = 0
        var plane: PortalPlane? = null
        private var stamp: Stamp? = null

        fun matches(view: PortalRenderer.View, plane: PortalPlane, epoch: Long): Boolean =
            this.plane == plane && stamp?.matches(view, epoch) == true

        fun stationary(view: PortalRenderer.View, plane: PortalPlane, epoch: Long): Boolean =
            matches(view, plane, epoch) && stamp?.stationary(view) == true

        fun hidden(view: PortalRenderer.View, plane: PortalPlane, epoch: Long): Boolean =
            hiddenCount >= 2 && frame - lastResult <= MAX_AGE && matches(view, plane, epoch)

        fun record(visible: Boolean, plane: PortalPlane, stamp: Stamp, issued: Int) {
            hiddenCount = if (visible) 0 else if (this.plane == plane && this.stamp?.coherent(stamp) == true &&
                issued - lastResult <= MAX_AGE) minOf(hiddenCount + 1, 2) else 1
            this.plane = plane
            this.stamp = stamp
            lastResult = issued
        }
    }

    internal class Request internal constructor(
        val level: ClientLevel, val plane: PortalPlane, val history: History, val distance: Double, val clip: List<Vector4f>?,
    )

    @JvmRecord
    private data class Pending(
        val id: Int, val history: History, val plane: PortalPlane, val stamp: Stamp, val issued: Int,
    )

    @JvmRecord
    private data class Draw(val request: Request, val first: Int, val count: Int)

    private val history = HashMap<Key, History>()
    private val epochs = IdentityHashMap<ClientLevel, Long>()
    private val pending = ArrayDeque<Pending>()
    private val free = ArrayDeque<Int>()
    private var mainLevel: ClientLevel? = null
    private var frame = 0
    private var remaining = 0
    private var enabled = false
    private var failed = false
    private var program = 0
    private var buffer = 0
    private var vao = 0
    private var fbo = 0
    private var issuedCount = 0
    private var culledCount = 0
    private var readyCount = 0

    fun invalidate(level: ClientLevel) {
        epochs[level] = (epochs[level] ?: 0L) + 1
    }

    fun invalidateAll() {
        history.clear()
    }

    fun beginFrame(level: ClientLevel, useQueries: Boolean) {
        frame++
        if (mainLevel !== level) {
            invalidateAll()
            mainLevel = level
        }
        if (!useQueries) {
            if (enabled) resetQueries()
            enabled = false
            return
        }
        enabled = !failed && GL.getCapabilities().OpenGL33
        remaining = MAX_PER_FRAME
        if (!enabled) return
        poll()
        if (frame % 120 == 0) {
            history.entries.removeIf { (key, value) ->
                frame - value.lastSeen > 120 || key.entrance.isRemoved
            }
            epochs.keys.removeIf { it !== level &&
                dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions.all.none { w -> w.level === it } }
            if (PortalRenderer.logStats) {
                logger.info("[portal] occlusion/120 frames: issued={} ready={} culled={} pending={}",
                    issuedCount, readyCount, culledCount, pending.size)
            }
            issuedCount = 0; readyCount = 0; culledCount = 0
        }
    }

    private fun poll() {
        while (pending.isNotEmpty()) {
            (val id, val history1 = history, val plane, val stamp, val issued) = pending.first()

            if (GL15.glGetQueryObjecti(id, GL15.GL_QUERY_RESULT_AVAILABLE) == 0) break

            pending.removeFirst()

            val visible = GL15.glGetQueryObjecti(id, GL15.GL_QUERY_RESULT) != 0

            history1.inFlight = false
            history1.record(visible, plane, stamp, issued)

            free.addLast(id)

            readyCount++
        }
    }

    fun consider(
        level: ClientLevel, view: PortalRenderer.View, entrance: PortalControllerBlockEntity,
        plane: PortalPlane, dist: Double, clip: List<Vector4f>?,
    ): Boolean {
        if (!enabled || !view.occlusionEnabled || !PortalRenderer.occlusionCheck || entrance.dynamicGeometry ||
            entrance.isInfinite || dist < PortalRenderer.nearKeepDistance * PortalRenderer.nearKeepDistance) return false
        val record = history.getOrPut(Key(level, view.occlusionPath, entrance, view.occlusionIris)) { History() }
        record.lastSeen = frame
        val epoch = epochs[level] ?: 0L
        val interval = if (record.stationary(view, plane, epoch) && record.hiddenCount != 1) RECHECK_FRAMES else 1
        if (!record.inFlight && frame - record.lastIssued >= interval) {
            view.occlusionRequests.add(Request(level, plane, record, dist, clip))
        }
        val hidden = record.hidden(view, plane, epoch)
        if (hidden) culledCount++
        return hidden
    }

    fun lastHidden(level: ClientLevel, view: PortalRenderer.View, entrance: PortalControllerBlockEntity): Boolean {
        if (!enabled || !view.occlusionEnabled) return false
        val record = history[Key(level, view.occlusionPath, entrance, view.occlusionIris)] ?: return false
        return record.hiddenCount > 0 && frame - record.lastResult <= MAX_AGE
    }

    fun submit(view: PortalRenderer.View, source: RenderTarget) {
        if (!enabled || !view.occlusionEnabled || view.occlusionRequests.isEmpty() || remaining <= 0 ||
            source.depthTextureId <= 0 || source.width != view.target.width || source.height != view.target.height) return

        val requests = view.occlusionRequests

        val limit = minOf(remaining, MAX_PENDING - pending.size,
            if (view.depth == 0) PortalRenderer.maxVisibilityChecks else maxOf(4, PortalRenderer.maxVisibilityChecks / 4))

        if (limit <= 0) return

        requests.sortWith(compareBy<Request> { it.history.lastIssued }.thenBy { it.distance })

        val vertices = ArrayList<Vector3f>()
        val draws = ArrayList<Draw>()
        val pv = Matrix4f(view.projection).mul(view.view)

        for (request in requests) {
            if (draws.size >= limit) break

            val poly = request.clip?.map { Vector3f(it.x / it.w, it.y / it.w, it.z / it.w) }
                ?: PortalRenderer.projectQuad(PortalRenderer.occlusionCorners(request.plane, view),
                    view.pos, view.view, view.projection, view.depth > 0) ?: continue

            val correction = PortalRenderer.wallDepthCorrection(request.plane, view.pos, pv, source.width, source.height, true)
            val corrected = PortalRenderer.wallDepthPoly(poly, correction)
            draws += Draw(request, vertices.size, corrected.size)
            vertices.addAll(corrected)
        }

        requests.clear()
        if (draws.isEmpty()) return

        val profiler = Minecraft.getInstance().profiler
        profiler.push("gpu_occlusion_submit")

        try {
            ensureResources()

            val queryType = if (GL.getCapabilities().OpenGL43) GL43.GL_ANY_SAMPLES_PASSED_CONSERVATIVE else GL33.GL_ANY_SAMPLES_PASSED

            if (GL15.glGetQueryi(GL15.GL_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) != 0 ||
                GL15.glGetQueryi(GL33.GL_ANY_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) != 0 ||
                (GL.getCapabilities().OpenGL43 &&
                    GL15.glGetQueryi(GL43.GL_ANY_SAMPLES_PASSED_CONSERVATIVE, GL15.GL_CURRENT_QUERY) != 0)) return

            withDepthTarget(source, view.scissor) {

                MemoryStack.stackPush().use { stack ->
                    val data = stack.mallocFloat(vertices.size * 3)
                    for (v in vertices) data.put(v.x).put(v.y).put((v.z - PortalRenderer.PORTAL_NDC_DEPTH_BIAS).coerceIn(-1f, 1f))
                    data.flip()
                    GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW)
                }

                val stamp = Stamp(view, epochs[draws.first().request.level] ?: 0L)

                for ((val request, val first, val count) in draws) {
                    val entry = request.history

                    if (entry.inFlight) continue

                    val id = if (free.isEmpty()) GL15.glGenQueries() else free.removeFirst()

                    if (id == 0) continue

                    GL15.glBeginQuery(queryType, id)

                    try {
                        GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, first, count)
                    } finally {
                        GL15.glEndQuery(queryType)
                    }

                    entry.inFlight = true
                    entry.lastIssued = frame
                    pending.addLast(Pending(id, entry, request.plane, stamp, frame))
                    remaining--
                    issuedCount++
                }
            }

            check(GL11.glGetError() == GL11.GL_NO_ERROR) { "occlusion draw failed" }
        } catch (e: Exception) {
            logger.warn("[portal] disabling GPU occlusion queries", e)
            failed = true
            enabled = false
            resetQueries()
        } finally {
            profiler.pop()
        }
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GL20.glCreateShader(type)
        GL20.glShaderSource(shader, source)
        GL20.glCompileShader(shader)
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
            val log = GL20.glGetShaderInfoLog(shader)
            GL20.glDeleteShader(shader)
            error(log)
        }
        return shader
    }

    private fun ensureResources() {
        if (program != 0) return

        val vertex = compile(GL20.GL_VERTEX_SHADER, "#version 330 core\nlayout(location=0) in vec3 p; void main(){ gl_Position=vec4(p,1.0); }")
        var fragment = 0
        val linked = GL20.glCreateProgram()

        try {
            fragment = compile(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nvoid main(){}")
            GL20.glAttachShader(linked, vertex)
            GL20.glAttachShader(linked, fragment)
            GL20.glLinkProgram(linked)
            check(GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) != 0) { GL20.glGetProgramInfoLog(linked) }
            program = linked
        } finally {
            GL20.glDeleteShader(vertex)
            if (fragment != 0) GL20.glDeleteShader(fragment)
            if (program != linked) GL20.glDeleteProgram(linked)
        }

        vao = GL30.glGenVertexArrays()
        buffer = GL15.glGenBuffers()
        fbo = GL30.glGenFramebuffers()

        return
    }

    private inline fun withDepthTarget(source: RenderTarget, rect: IntArray?, draw: () -> Unit) {
        val oldDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        val oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)

        val oldProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
        val oldVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING)

        val oldBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING)
        val oldDepth = GL11.glGetInteger(GL11.GL_DEPTH_FUNC)
        val oldMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)

        val flags = intArrayOf(GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE, GL11.GL_STENCIL_TEST, GL11.GL_SCISSOR_TEST,
            GL11.GL_POLYGON_OFFSET_FILL, GL32.GL_DEPTH_CLAMP, GL30.GL_RASTERIZER_DISCARD,
            GL13.GL_SAMPLE_ALPHA_TO_COVERAGE, GL13.GL_SAMPLE_COVERAGE,
            GL30.GL_CLIP_DISTANCE0, GL30.GL_CLIP_DISTANCE0 + 1, GL30.GL_CLIP_DISTANCE0 + 2, GL30.GL_CLIP_DISTANCE0 + 3,
            GL30.GL_CLIP_DISTANCE0 + 4, GL30.GL_CLIP_DISTANCE0 + 5, GL30.GL_CLIP_DISTANCE0 + 6, GL30.GL_CLIP_DISTANCE0 + 7)

        val saved = BooleanArray(flags.size) { GL11.glIsEnabled(flags[it]) }

        val viewport = IntArray(4)

        val scissor = IntArray(4)

        MemoryStack.stackPush().use { stack ->
            val values = stack.mallocInt(4)
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, values)
            for (i in 0..3) viewport[i] = values[i]
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, values)
            for (i in 0..3) scissor[i] = values[i]
        }

        if (viewport[0] != 0 || viewport[1] != 0 || viewport[2] != source.width || viewport[3] != source.height) return

        try {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo)

            GL11.glDrawBuffer(GL11.GL_NONE)
            GL11.glReadBuffer(GL11.GL_NONE)

            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D,
                source.depthTextureId, 0)

            check(GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE) { "occlusion depth framebuffer incomplete" }

            for (flag in flags) GL11.glDisable(flag)

            GL11.glEnable(GL11.GL_DEPTH_TEST)
            GL11.glEnable(GL32.GL_DEPTH_CLAMP)

            GL11.glDepthMask(false)
            GL11.glDepthFunc(GL11.GL_LEQUAL)
            GL11.glViewport(0, 0, source.width, source.height)

            if (rect != null) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST)
                GL11.glScissor(rect[0], rect[1], rect[2], rect[3])
            }

            GL20.glUseProgram(program)
            GL30.glBindVertexArray(vao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer)
            GL20.glEnableVertexAttribArray(0)
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0L)

            draw()
        } finally {
            GL20.glUseProgram(oldProgram)
            GL30.glBindVertexArray(oldVao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, oldBuffer)

            GL11.glDepthMask(oldMask)
            GL11.glDepthFunc(oldDepth)
            GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
            GL11.glScissor(scissor[0], scissor[1], scissor[2], scissor[3])

            for (i in flags.indices) if (saved[i]) GL11.glEnable(flags[i]) else GL11.glDisable(flags[i])

            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead)
        }
    }

    private fun resetQueries() {
        history.clear()
        for (query in pending) GL15.glDeleteQueries(query.id)
        for (id in free) GL15.glDeleteQueries(id)
        pending.clear()
        free.clear()
    }

    fun clear() {
        resetQueries()
        epochs.clear()
        mainLevel = null
        if (program != 0) GL20.glDeleteProgram(program)
        if (buffer != 0) GL15.glDeleteBuffers(buffer)
        if (vao != 0) GL30.glDeleteVertexArrays(vao)
        if (fbo != 0) GL30.glDeleteFramebuffers(fbo)
        program = 0; buffer = 0; vao = 0; fbo = 0
        enabled = false
        failed = false
    }
}
