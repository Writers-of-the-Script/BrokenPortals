package dev.dominiklol.brokenportals.impl.client.compat.iris

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.impl.mixin.compat.iris.IrisPipelineAccessor
import net.irisshaders.iris.Iris
import net.irisshaders.iris.pipeline.IrisRenderingPipeline
import net.minecraft.client.renderer.GameRenderer
import org.lwjgl.opengl.*
import org.lwjgl.system.MemoryStack

// HACK!: shader fixer against placeholder post process hack to not Z-Fight

internal object IrisPlaceholderDepth {
    private val logger = LogUtils.getLogger()
    private val textures = IntArray(3)
    private var width = 0
    private var height = 0
    private var x0 = 0
    private var y0 = 0
    private var regionWidth = 0
    private var regionHeight = 0

    private var setupNs = 0L
    private var copyNs = 0L
    private var captures = 0

    private var storageWidth = 0
    private var storageHeight = 0
    private var sourceDepth = 0
    private var pending = false
    private var program = 0
    private var vao = 0
    private var failed = false
    private var depthFbo = 0
    private val queries = IntArray(2)
    private var queryPending = false
    private var querySize = ""
    private var lastResult = -1
    private var reportCounter = 0
    private var loggedSource = 0

    private var verifiedAttachment = 0

    private val verifiedCapture = LongArray(3)
    private var verifiedRestore = 0L

    @JvmField
    var noStateReadback = true

    private var copyImage: Boolean? = null
    private var sourceFormat = 0
    private var formatOf = 0
    private var allocatedFormat = 0
    private var uniformsSet = false

    private fun captureKey(target: RenderTarget, index: Int): Long =
        ((target.depthTextureId.toLong() * 31 + width) * 31 + height) * 4 + index

    private const val VERTEX = """
        #version 330 core
        
        void main() {
            vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
        }
    """
    private const val FRAGMENT = """
        #version 330 core
        
        uniform sampler2D beforeDepth;
        uniform sampler2D placeholderDepth;
        uniform sampler2D finalDepth;
        uniform int candidateOnly;
        
        void main() {
            ivec2 p = ivec2(gl_FragCoord.xy);
            float before = texelFetch(beforeDepth, p, 0).r;
            float after = texelFetch(placeholderDepth, p, 0).r;
            float current = texelFetch(finalDepth, p, 0).r;
            if (after >= before || (candidateOnly == 0 && current != after)) discard;
            gl_FragDepth = before;
        }
    """

    private fun compile(type: Int, text: String): Int {
        val shader = GL20.glCreateShader(type)
        GL20.glShaderSource(shader, text.trimIndent())
        GL20.glCompileShader(shader)
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            val log = GL20.glGetShaderInfoLog(shader)
            GL20.glDeleteShader(shader)
            error(log)
        }
        return shader
    }

    private fun ensureProgram() {
        if (program != 0) return
        val vs = compile(GL20.GL_VERTEX_SHADER, VERTEX)
        var fs = 0
        val p = GL20.glCreateProgram()
        try {
            fs = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT)
            GL20.glAttachShader(p, vs); GL20.glAttachShader(p, fs)
            GL20.glLinkProgram(p)
            check(GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) != GL11.GL_FALSE) { GL20.glGetProgramInfoLog(p) }
            vao = GL30.glGenVertexArrays()
            program = p
        } finally {
            GL20.glDeleteShader(vs)
            if (fs != 0) GL20.glDeleteShader(fs)
            if (program != p) GL20.glDeleteProgram(p)
        }
    }

    private inline fun textureScope(block: () -> Unit) {
        val active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
        val old = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        try { block() } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, old)
            GL13.glActiveTexture(active)
        }
    }

    private fun allocate(w: Int, h: Int, internalFormat: Int = GL30.GL_DEPTH_COMPONENT32F) {
        if (storageWidth >= w && storageHeight >= h && textures[0] != 0 && allocatedFormat == internalFormat) return
        val sw = maxOf(storageWidth, w)
        val sh = maxOf(storageHeight, h)
        val [format, type] = uploadFormat(internalFormat)
        for (i in textures.indices) {
            if (textures[i] == 0) textures[i] = GL11.glGenTextures()
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[i])
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, sw, sh, 0,
                format, type, null as java.nio.ByteBuffer?)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE)
        }
        storageWidth = sw; storageHeight = sh
        allocatedFormat = internalFormat
        verifiedCapture.fill(0L)
        verifiedRestore = 0L
    }

    private fun uploadFormat(internalFormat: Int): Pair<Int, Int> = when (internalFormat) {
        GL30.GL_DEPTH24_STENCIL8 -> GL30.GL_DEPTH_STENCIL to GL30.GL_UNSIGNED_INT_24_8
        GL30.GL_DEPTH32F_STENCIL8 -> GL30.GL_DEPTH_STENCIL to GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
        else -> GL11.GL_DEPTH_COMPONENT to GL11.GL_FLOAT
    }

    private val COPYABLE_FORMATS = intArrayOf(
        GL14.GL_DEPTH_COMPONENT16, GL14.GL_DEPTH_COMPONENT24, GL14.GL_DEPTH_COMPONENT32,
        GL30.GL_DEPTH_COMPONENT32F, GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH32F_STENCIL8,
    )

    private fun copyFormat(texture: Int): Int {
        if (copyImage == null) {
            val caps = GL.getCapabilities()
            copyImage = (caps.OpenGL43 || caps.GL_ARB_copy_image) && caps.OpenGL45
        }
        if (copyImage != true) return 0
        if (formatOf != texture) {
            formatOf = texture
            val f = GL45.glGetTextureLevelParameteri(texture, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT)
            sourceFormat = if (f in COPYABLE_FORMATS) f else 0
        }
        return sourceFormat
    }


    private fun bindDepth(target: RenderTarget, binding: Int) {
        if (depthFbo == 0) {
            depthFbo = GL30.glGenFramebuffers()
            val read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
            val draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, depthFbo)
            GL11.glReadBuffer(GL11.GL_NONE)
            GL11.glDrawBuffer(GL11.GL_NONE)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read)
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw)
        }
        GL30.glBindFramebuffer(binding, depthFbo)
        GL30.glFramebufferTexture2D(binding, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, target.depthTextureId, 0)
        if (verifiedAttachment != target.depthTextureId || IrisCompat.debugPlaceholderDepth) {
            check(GL30.glCheckFramebufferStatus(binding) == GL30.GL_FRAMEBUFFER_COMPLETE) { "depth-only framebuffer incomplete" }
            verifiedAttachment = target.depthTextureId
        }
    }

    private fun capture(target: RenderTarget, index: Int) {
        val format = if (noStateReadback) copyFormat(target.depthTextureId) else 0
        if (format == 0) return captureBound(target, index)
        val timed = IrisCompat.debugPlaceholderDepth
        val start = if (timed) System.nanoTime() else 0L
        if (storageWidth < width || storageHeight < height || textures[0] == 0 || allocatedFormat != format) {
            textureScope { allocate(width, height, format) }
        }

        GL43.glCopyImageSubData(
            target.depthTextureId, GL11.GL_TEXTURE_2D, 0, x0, y0, 0,
            textures[index], GL11.GL_TEXTURE_2D, 0, x0, y0, 0,
            regionWidth, regionHeight, 1,
        )

        if (timed) logTiming(start, start)
        val key = captureKey(target, index)
        if (verifiedCapture[index] != key || timed) {
            check(GL11.glGetError() == GL11.GL_NO_ERROR) { "depth snapshot failed" }
            verifiedCapture[index] = key
        }
    }

    private fun logTiming(start: Long, before: Long) {
        setupNs += before - start
        copyNs += System.nanoTime() - before
        if (++captures == 300) {
            logger.info("[portal] Iris depth CPU us/capture: setup={} copy={} latest={}x{} of {}x{}",
                setupNs / 300000.0, copyNs / 300000.0, regionWidth, regionHeight, width, height)
            captures = 0
            setupNs = 0
            copyNs = 0
        }
    }

    private fun captureBound(target: RenderTarget, index: Int) {
        val timed = IrisCompat.debugPlaceholderDepth
        val start = if (timed) System.nanoTime() else 0L
        val read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)

        try {
            bindDepth(target, GL30.GL_READ_FRAMEBUFFER)
            val namedCopy = GL.getCapabilities().OpenGL45

            if (storageWidth < width || storageHeight < height || textures[0] == 0 ||
                allocatedFormat != GL30.GL_DEPTH_COMPONENT32F) {
                textureScope { allocate(width, height) }
            }

            fun copy(named: Boolean) {
                val before = if (timed) System.nanoTime() else 0L
                if (named) GL45.glCopyTextureSubImage2D(textures[index], 0, x0, y0, x0, y0, regionWidth, regionHeight)
                else GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x0, y0, x0, y0, regionWidth, regionHeight)
                if (timed) logTiming(start, before)
            }

            if (namedCopy) copy(true) else textureScope {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[index])
                copy(false)
            }

            val key = captureKey(target, index)
            if (verifiedCapture[index] != key || IrisCompat.debugPlaceholderDepth) {
                check(GL11.glGetError() == GL11.GL_NO_ERROR) { "depth snapshot failed" }
                verifiedCapture[index] = key
            }
        } finally { GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read) }
    }

    private fun pollQuery() {
        if (!queryPending || queries.any { GL15.glGetQueryObjecti(it, GL15.GL_QUERY_RESULT_AVAILABLE) == 0 }) return
        val candidates = GL15.glGetQueryObjectui(queries[0], GL15.GL_QUERY_RESULT).toLong() and 0xffffffffL
        val restored = GL15.glGetQueryObjectui(queries[1], GL15.GL_QUERY_RESULT).toLong() and 0xffffffffL
        queryPending = false
        val status = when {
            candidates == 0L -> 0
            restored == 0L -> 1
            restored < candidates -> 2
            else -> 3
        }
        if (IrisCompat.debugPlaceholderDepth && (lastResult != status || ++reportCounter >= 120)) {
            logger.info("[portal] Iris placeholder repair: candidates={} restored={} ({})", candidates, restored, querySize)
            lastResult = status
            reportCounter = 0
        }
    }

    internal fun hasSceneDepth(target: RenderTarget): Boolean {
        val pipeline = Iris.getPipelineManager().pipelineNullable as? IrisRenderingPipeline ?: return false
        return target.depthTextureId > 0 &&
            (pipeline as IrisPipelineAccessor).`bp$getRenderTargets`().depthTexture == target.depthTextureId
    }

    fun begin(target: RenderTarget, left: Float, bottom: Float, right: Float, top: Float): Boolean {
        pending = false
        if (failed || target.depthTextureId <= 0) return false
        return try {
            pollQuery()
            val pipeline = Iris.getPipelineManager().pipelineNullable as? IrisRenderingPipeline ?: return false
            val shared = (pipeline as IrisPipelineAccessor).`bp$getRenderTargets`().depthTexture
            if (shared != target.depthTextureId) {
                if (loggedSource != shared) {
                    logger.warn("[portal] Iris placeholder skipped: G-buffer depth {} != target depth {}", shared, target.depthTextureId)
                    loggedSource = shared
                }
                return false
            }
            ensureProgram()
            width = target.width; height = target.height

            x0 = 0
            y0 = 0
            regionWidth = width
            regionHeight = height
            if (left.isFinite() && bottom.isFinite() && right.isFinite() && top.isFinite()) {
                run {
                    val vp = if (noStateReadback) intArrayOf(
                        GlStateManager.Viewport.x(), GlStateManager.Viewport.y(),
                        GlStateManager.Viewport.width(), GlStateManager.Viewport.height(),
                    ) else MemoryStack.stackPush().use { stack ->
                        val b = stack.mallocInt(4)
                        GL11.glGetIntegerv(GL11.GL_VIEWPORT, b)
                        intArrayOf(b[0], b[1], b[2], b[3])
                    }

                    fun lo(v: Float, i: Int) = kotlin.math.floor(vp[i] + (v * 0.5 + 0.5) * vp[i + 2]).toInt() - 4
                    fun hi(v: Float, i: Int) = kotlin.math.ceil(vp[i] + (v * 0.5 + 0.5) * vp[i + 2]).toInt() + 4

                    val x = lo(left, 0).coerceIn(0, width)
                    val y = lo(bottom, 1).coerceIn(0, height)

                    val w = hi(right, 0).coerceIn(0, width) - x
                    val h = hi(top, 1).coerceIn(0, height) - y

                    if (w > 0 && h > 0) {
                        x0 = x
                        y0 = y
                        regionWidth = w
                        regionHeight = h
                    }
                }
            }

            capture(target, 0)
            sourceDepth = target.depthTextureId
            true
        } catch (e: Exception) {
            failed = true
            logger.warn("[portal] Iris placeholders disabled: cannot capture scene depth", e)
            false
        }
    }

    fun end(target: RenderTarget) {
        try {
            check(matches(target))
            capture(target, 1)
            pending = true
        } catch (e: Exception) {
            pending = false
            failed = true
            logger.warn("[portal] Iris placeholder depth capture failed", e)
        }
    }

    private fun matches(target: RenderTarget) = target.depthTextureId == sourceDepth &&
        target.width == width && target.height == height

    fun discard() { pending = false }

    fun restore(target: RenderTarget, destination: RenderTarget = target) {
        if (!pending) return
        pending = false
        if (!matches(target) || destination.width != width || destination.height != height || destination.depthTextureId <= 0) {
            if (IrisCompat.debugPlaceholderDepth) logger.warn("[portal] Iris placeholder repair skipped: depth target changed")
            return
        }
        try {
            capture(target, 2)
            if (noStateReadback) restoreDepthTracked(destination, destination !== target)
            else restoreDepth(destination, destination !== target)
        } catch (e: Exception) {
            failed = true
            logger.warn("[portal] Iris placeholder depth restore failed", e)
        }
    }

    private fun restoreDepthTracked(target: RenderTarget, root: Boolean) {
        val viewportX = GlStateManager.Viewport.x()
        val viewportY = GlStateManager.Viewport.y()
        val viewportW = GlStateManager.Viewport.width()
        val viewportH = GlStateManager.Viewport.height()
        val active = GlStateManager._getActiveTexture()

        bindDepth(target, GL30.GL_DRAW_FRAMEBUFFER)
        try {
            RenderSystem.viewport(0, 0, width, height)
            RenderSystem.enableDepthTest()
            RenderSystem.depthFunc(GL11.GL_ALWAYS)
            RenderSystem.depthMask(true)
            RenderSystem.disableCull()
            RenderSystem.disablePolygonOffset()
            RenderSystem.disableBlend()
            RenderSystem.enableScissor(x0, y0, regionWidth, regionHeight)

            for (i in 0..2) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + i)
                GlStateManager._bindTexture(textures[i])
                GL33.glBindSampler(i, 0)
            }

            GL20.glUseProgram(program)

            if (!uniformsSet) {
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "beforeDepth"), 0)
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "placeholderDepth"), 1)
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "finalDepth"), 2)
                candidateOnlyLocation = GL20.glGetUniformLocation(program, "candidateOnly")
                uniformsSet = true
            }

            GL30.glBindVertexArray(vao)

            val measure = root && IrisCompat.debugPlaceholderDepth && !queryPending &&
                GL15.glGetQueryi(GL15.GL_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) == 0

            if (measure) {
                for (i in queries.indices) if (queries[i] == 0) queries[i] = GL15.glGenQueries()
                GL20.glUniform1i(candidateOnlyLocation, 1)
                RenderSystem.depthMask(false)
                GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, queries[0])
                try { GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3) }
                finally { GL15.glEndQuery(GL15.GL_SAMPLES_PASSED); RenderSystem.depthMask(true) }
            }

            GL20.glUniform1i(candidateOnlyLocation, 0)

            if (measure) GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, queries[1])

            try {
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3)
            } finally {
                if (measure) {
                    GL15.glEndQuery(GL15.GL_SAMPLES_PASSED)
                    queryPending = true
                    querySize = "${width}x$height"
                }
            }

            val key = captureKey(target, 3)

            if (verifiedRestore != key || measure || IrisCompat.debugPlaceholderDepth) {
                check(GL11.glGetError() == GL11.GL_NO_ERROR) { "placeholder depth repair draw failed" }
                verifiedRestore = key
            }
        } finally {
            GL30.glBindVertexArray(0)
            BufferUploader.invalidate()
            GL20.glUseProgram(0)
            resetShaderProgramCache()
            for (i in 0..2) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + i)
                GlStateManager._bindTexture(0)
            }
            GlStateManager._activeTexture(active)
            RenderSystem.disableScissor()
            RenderSystem.depthFunc(GL11.GL_LEQUAL)
            RenderSystem.enableCull()
            RenderSystem.viewport(viewportX, viewportY, viewportW, viewportH)
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0)
        }
    }

    private var candidateOnlyLocation = -1

    /** Minecraft skips glUseProgram when its last program is still "current": forget it after binding ours. */
    private fun resetShaderProgramCache() {
        GameRenderer.getPositionShader()?.clear()
    }

    private fun restoreDepth(target: RenderTarget, root: Boolean) {
        val draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        val oldProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
        val oldVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING)
        val active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        val oldDepthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC)
        val oldDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)
        val caps = intArrayOf(GL11.GL_DEPTH_TEST, GL11.GL_SCISSOR_TEST, GL11.GL_CULL_FACE,
            GL11.GL_STENCIL_TEST, GL11.GL_POLYGON_OFFSET_FILL, GL30.GL_RASTERIZER_DISCARD,
            GL30.GL_CLIP_DISTANCE0, GL30.GL_CLIP_DISTANCE0 + 1, GL30.GL_CLIP_DISTANCE0 + 2,
            GL30.GL_CLIP_DISTANCE0 + 3, GL30.GL_CLIP_DISTANCE0 + 4, GL30.GL_CLIP_DISTANCE0 + 5,
            GL30.GL_CLIP_DISTANCE0 + 6, GL30.GL_CLIP_DISTANCE0 + 7)
        val enabled = caps.map { GL11.glIsEnabled(it) }
        val oldTextures = IntArray(3)
        val oldSamplers = IntArray(3)
        MemoryStack.stackPush().use { stack ->
            val oldScissor = stack.mallocInt(4)
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, oldScissor)
            val viewport = stack.mallocInt(4)
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport)
            for (i in 0..2) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + i)
                oldTextures[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
                oldSamplers[i] = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING)
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[i])
                GL33.glBindSampler(i, 0)
            }
            try {
                bindDepth(target, GL30.GL_DRAW_FRAMEBUFFER)
                GL11.glViewport(0, 0, width, height)
                GL11.glEnable(GL11.GL_DEPTH_TEST)
                for (i in 1 until caps.size) GL11.glDisable(caps[i])
                GL11.glEnable(GL11.GL_SCISSOR_TEST)
                GL11.glScissor(x0, y0, regionWidth, regionHeight)
                GL11.glDepthFunc(GL11.GL_ALWAYS)
                GL11.glDepthMask(true)
                GL20.glUseProgram(program)
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "beforeDepth"), 0)
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "placeholderDepth"), 1)
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "finalDepth"), 2)
                GL30.glBindVertexArray(vao)
                val candidateOnly = GL20.glGetUniformLocation(program, "candidateOnly")
                val measure = root && IrisCompat.debugPlaceholderDepth && !queryPending &&
                    GL15.glGetQueryi(GL15.GL_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) == 0
                if (measure) {
                    for (i in queries.indices) if (queries[i] == 0) queries[i] = GL15.glGenQueries()
                    GL20.glUniform1i(candidateOnly, 1)
                    GL11.glDepthMask(false)
                    GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, queries[0])
                    try { GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3) }
                    finally { GL15.glEndQuery(GL15.GL_SAMPLES_PASSED); GL11.glDepthMask(true) }
                }
                GL20.glUniform1i(candidateOnly, 0)
                if (measure) GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, queries[1])
                try {
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3)
                } finally {
                    if (measure) {
                        GL15.glEndQuery(GL15.GL_SAMPLES_PASSED)
                        queryPending = true
                        querySize = "${width}x$height"
                    }
                }
                val key = captureKey(target, 3)
                if (verifiedRestore != key || measure || IrisCompat.debugPlaceholderDepth) {
                    check(GL11.glGetError() == GL11.GL_NO_ERROR) { "placeholder depth repair draw failed" }
                    verifiedRestore = key
                }
            } finally {
                GL30.glBindVertexArray(oldVao)
                GL20.glUseProgram(oldProgram)
                GL11.glDepthMask(oldDepthMask)
                GL11.glDepthFunc(oldDepthFunc)
                GL11.glScissor(oldScissor[0], oldScissor[1], oldScissor[2], oldScissor[3])
                for (i in caps.indices) if (enabled[i]) GL11.glEnable(caps[i]) else GL11.glDisable(caps[i])
                GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw)
                for (i in 0..2) {
                    GL13.glActiveTexture(GL13.GL_TEXTURE0 + i)
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, oldTextures[i])
                    GL33.glBindSampler(i, oldSamplers[i])
                }
                GL13.glActiveTexture(active)
            }
        }
    }

    fun clear() {
        pending = false
        uniformsSet = false
        candidateOnlyLocation = -1
        formatOf = 0
        sourceFormat = 0
        allocatedFormat = 0
        copyImage = null
        verifiedAttachment = 0
        verifiedCapture.fill(0L)
        verifiedRestore = 0L
        for (i in textures.indices) {
            if (textures[i] != 0) GL11.glDeleteTextures(textures[i])
            textures[i] = 0
        }
        if (program != 0) GL20.glDeleteProgram(program)
        if (vao != 0) GL30.glDeleteVertexArrays(vao)
        if (depthFbo != 0) GL30.glDeleteFramebuffers(depthFbo)
        for (i in queries.indices) {
            if (queries[i] != 0) GL15.glDeleteQueries(queries[i])
            queries[i] = 0
        }
        depthFbo = 0; queryPending = false; lastResult = -1; reportCounter = 0; loggedSource = 0
        width = 0; height = 0; storageWidth = 0; storageHeight = 0; sourceDepth = 0; program = 0; vao = 0; failed = false
    }
}
