package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.vertex.VertexBuffer
import net.minecraft.client.CloudStatus
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.LevelRendererCloudAccessor

object PortalClouds {
    private const val MAX_CACHED = 4
    private const val EVICT_FRAMES = 200

    private class State {
        var buffer: VertexBuffer? = null
        var x = Int.MIN_VALUE
        var y = Int.MIN_VALUE
        var z = Int.MIN_VALUE
        var color: Vec3 = Vec3.ZERO
        var type: CloudStatus? = null
        var generate = true
        var lastUsed = 0
    }

    private val states = HashMap<Long, State>()
    private var level: ClientLevel? = null

    fun render(lr: LevelRenderer, key: Long, frame: Int, draw: () -> Unit) {
        val currentLevel = Minecraft.getInstance().level
        if (currentLevel !== level) { clear(); level = currentLevel }

        val state = states.getOrPut(key) { State() }
        state.lastUsed = frame
        val acc = lr as LevelRendererCloudAccessor

        swap(acc, state)
        try {
            draw()
        } finally {
            swap(acc, state)
        }

        if (states.size > MAX_CACHED) evict(frame)
    }

    private fun swap(acc: LevelRendererCloudAccessor, s: State) {
        val buffer = acc.`bp$getCloudBuffer`()
        val x = acc.`bp$getPrevCloudX`()
        val y = acc.`bp$getPrevCloudY`()
        val z = acc.`bp$getPrevCloudZ`()
        val color = acc.`bp$getPrevCloudColor`()
        val type = acc.`bp$getPrevCloudsType`()
        val generate = acc.`bp$getGenerateClouds`()

        acc.`bp$setCloudBuffer`(s.buffer)
        acc.`bp$setPrevCloudX`(s.x)
        acc.`bp$setPrevCloudY`(s.y)
        acc.`bp$setPrevCloudZ`(s.z)
        acc.`bp$setPrevCloudColor`(s.color)
        acc.`bp$setPrevCloudsType`(s.type)
        acc.`bp$setGenerateClouds`(s.generate)

        s.buffer = buffer; s.x = x; s.y = y; s.z = z
        s.color = color; s.type = type; s.generate = generate
    }

    private fun evict(frame: Int) {
        val it = states.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (frame - e.value.lastUsed > EVICT_FRAMES || states.size > MAX_CACHED * 2) {
                e.value.buffer?.close()
                it.remove()
            }
        }
    }

    fun clear() {
        for (s in states.values) s.buffer?.close()
        states.clear()
    }
}