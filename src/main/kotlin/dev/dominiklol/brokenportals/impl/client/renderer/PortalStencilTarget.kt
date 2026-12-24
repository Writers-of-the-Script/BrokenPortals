package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.pipeline.TextureTarget
import net.minecraft.client.Minecraft
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30

internal object PortalStencilTarget {
    private var repeatColor: TextureTarget? = null
    private var repeatDepthStencil = 0
    var repeatTargetUnsupported = false

    fun releaseRepeatTarget() {
        repeatColor?.destroyBuffers()
        repeatColor = null
        if (repeatDepthStencil != 0) GL30.glDeleteRenderbuffers(repeatDepthStencil)
        repeatDepthStencil = 0
    }

    fun repeatTarget(w: Int, h: Int): TextureTarget? {
        if (repeatTargetUnsupported) return null
        repeatColor?.let { if (it.width == w && it.height == h) return it }
        releaseRepeatTarget()
        val previous = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING)
        try {
            val target = TextureTarget(w, h, false, Minecraft.ON_OSX)
            repeatColor = target
            target.bindWrite(true)
            repeatDepthStencil = GL30.glGenRenderbuffers()
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, repeatDepthStencil)
            GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL30.GL_DEPTH24_STENCIL8, w, h)
            GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT,
                GL30.GL_RENDERBUFFER, repeatDepthStencil)
            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE) return target
            releaseRepeatTarget()
            repeatTargetUnsupported = true
            return null
        } finally {
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, previous)
        }
    }

}

internal class StencilFaceState(back: Boolean) {
    private val face = if (back) GL11.GL_BACK else GL11.GL_FRONT

    fun restore() {
        GL20.glStencilFuncSeparate(face, GL11.GL_ALWAYS, 0, 0xff)
        GL20.glStencilMaskSeparate(face, 0xff)
        GL20.glStencilOpSeparate(face, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP)
    }
}
