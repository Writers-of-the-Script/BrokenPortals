package dev.dominiklol.brokenportals.impl.client.renderer.trace

import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import java.nio.ByteBuffer
import kotlin.math.max

internal class ObjectAtlas {
    private class Entry(val texture: Int, val x: Int, val y: Int, val width: Int, val height: Int, val slot: TextureSlot)

    private val entries = LinkedHashMap<Int, Entry>()
    private var readBuffer = 0
    private var drawBuffer = 0
    private var size = 0
    private var shelfX = 0
    private var shelfY = 0
    private var shelfHeight = 0
    private var refreshed = 0

    var texture = 0
        private set

    fun beginFrame() {
        if (texture == 0) {
            allocate(START_SIZE)
            return
        }
        if (entries.isEmpty()) return
        val entry = entries.values.elementAt(refreshed++ % entries.size)
        if (!GL11.glIsTexture(entry.texture)) reset() else copy(entry)
    }

    fun reset() {
        entries.clear()
        shelfX = 0
        shelfY = 0
        shelfHeight = 0
    }

    fun prepare(textures: Set<Int>) {
        while (true) {
            if (textures.all { it in entries || add(it) }) return
            if (size < MAX_SIZE) { allocate(size * 2); continue }
            reset()
            for (t in textures) if (!add(t)) return
            return
        }
    }

    fun slot(texture: Int): TextureSlot = entries[texture]?.slot ?: TraceObjects.MISSING

    private fun add(id: Int): Boolean {
        RenderSystem.activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0)
        RenderSystem.bindTexture(id)

        val w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH)
        val h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT)

        if (w <= 0 || h <= 0 || max(w, h) > MAX_SIZE / 2) return true

        if (shelfX + w > size) {
            shelfX = 0
            shelfY += shelfHeight
            shelfHeight = 0
        }
        if (shelfX + w > size || shelfY + h > size) return false

        val s = size.toFloat()
        val entry = Entry(id, shelfX, shelfY, w, h, TextureSlot(w / s, h / s, shelfX / s, shelfY / s))
        shelfX += w
        shelfHeight = max(shelfHeight, h)
        entries[id] = entry
        copy(entry)
        return true
    }

    private fun copy(e: Entry) {
        if (readBuffer == 0) readBuffer = GL30.glGenFramebuffers()
        if (drawBuffer == 0) drawBuffer = GL30.glGenFramebuffers()

        RenderSystem.disableScissor()
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readBuffer)
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, e.texture, 0)
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawBuffer)
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0)
        RenderSystem.colorMask(true, true, true, true)

        if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE) {
            GlStateManager._glBlitFrameBuffer(
                0, 0, e.width, e.height, e.x, e.y, e.x + e.width, e.y + e.height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST
            )
        }

        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0)
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
    }

    private fun allocate(wanted: Int) {
        reset()
        size = wanted
        if (texture == 0) texture = GlStateManager._genTexture()
        RenderSystem.activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0)
        RenderSystem.bindTexture(texture)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null as ByteBuffer?)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
    }

    private companion object {
        const val START_SIZE = 1024
        const val MAX_SIZE = 4096
    }
}
