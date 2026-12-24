package dev.dominiklol.brokenportals.impl.client.debug

import com.mojang.logging.LogUtils
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ClientEvents
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GLDebugMessageCallback
import org.lwjgl.opengl.KHRDebug

object GlErrorTrace {
    private val LOGGER = LogUtils.getLogger()
    private var installed = false

    // Enable this if you need OpenGL call stack in error
    private var shouldEnable = false

    private val enabled: Boolean
        get() = shouldEnable && !PlatformUtil.isProduction()

    private var callback: GLDebugMessageCallback? = null

    fun init() {
        ClientEvents.TICK_END.on { install() }
    }

    private fun install() {
        if (!enabled) return
        if (installed) return
        installed = true
        if (!GL.getCapabilities().GL_KHR_debug) {
            LOGGER.warn("[gl-trace] KHR_debug not available, can't trace GL errors")
            return
        }
        GL11.glEnable(KHRDebug.GL_DEBUG_OUTPUT)
        GL11.glEnable(KHRDebug.GL_DEBUG_OUTPUT_SYNCHRONOUS)
        callback = GLDebugMessageCallback.create { _, type, id, _, length, message, _ ->
            if (type == KHRDebug.GL_DEBUG_TYPE_ERROR) {
                LOGGER.error(
                    "[gl-trace] GL error {}: {}", id, GLDebugMessageCallback.getMessage(length, message),
                    Throwable("GL call site")
                )
            }
        }
        KHRDebug.glDebugMessageCallback(callback, 0L)
        LOGGER.info("[gl-trace] installed")
    }
}
