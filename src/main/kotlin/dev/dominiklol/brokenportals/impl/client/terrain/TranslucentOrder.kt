package dev.dominiklol.brokenportals.impl.client.terrain

import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.MeshData
import com.mojang.blaze3d.vertex.VertexBuffer
import com.mojang.blaze3d.vertex.VertexSorting
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.CompiledSectionAccessor
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.VertexBufferAccessor
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher
import net.minecraft.world.phys.Vec3
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL31

internal object TranslucentOrder {
    private const val MAX_SECTIONS = 12
    private const val MAX_DISTANCE = 40.0
    private const val RESORT_DISTANCE = 0.5
    private const val UNUSED_FRAMES = 200

    private data class Key(val pass: Long, val section: Long)

    private class Order(val buffer: Int) {
        var state: MeshData.SortState? = null
        var eye: Vec3 = Vec3.ZERO
        var indices = 0
        var lastUsed = 0
    }

    private val orders = HashMap<Key, Order>()
    private val scratch by lazy { ByteBufferBuilder(64 * 1024) }

    fun draw(sections: List<SectionRenderDispatcher.RenderSection>, pass: Long, eye: Vec3, frame: Int, draw: () -> Unit) {
        val changed = ArrayList<VertexBuffer>()
        try {
            for (section in sections) {
                if (changed.size >= MAX_SECTIONS) break

                val o = section.origin

                if (eye.distanceToSqr(o.x + 8.0, o.y + 8.0, o.z + 8.0) > MAX_DISTANCE * MAX_DISTANCE) break

                val compiled = section.compiled.get()

                if (compiled.isEmpty(RenderType.translucent())) continue

                val state = (compiled as CompiledSectionAccessor).`bp$getTransparencyState`() ?: continue

                val vertices = section.getBuffer(RenderType.translucent())
                val access = vertices as VertexBufferAccessor

                if (access.`bp$getSequentialIndices`() != null || access.`bp$getIndexType`() != state.indexType()) continue

                val order = orders.getOrPut(Key(pass, o.asLong())) { Order(GL15.glGenBuffers()) }

                order.lastUsed = frame

                if (order.state !== state || order.eye.distanceToSqr(eye) > RESORT_DISTANCE * RESORT_DISTANCE) {
                    sort(order, state, eye, Vec3(o.x.toDouble(), o.y.toDouble(), o.z.toDouble()))
                }

                if (order.indices == 0 || order.indices != access.`bp$getIndexCount`()) continue

                changed += vertices
                useIndices(vertices, order.buffer)
            }
            VertexBuffer.unbind()
            draw()
        } finally {
            for (vertices in changed) useIndices(vertices, (vertices as VertexBufferAccessor).`bp$getIndexBufferId`())
            VertexBuffer.unbind()
        }
    }

    private fun useIndices(vertices: VertexBuffer, buffer: Int) {
        vertices.bind()
        GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, buffer)
    }

    private fun sort(order: Order, state: MeshData.SortState, eye: Vec3, origin: Vec3) {
        val from = eye.subtract(origin)

        order.state = state
        order.eye = eye
        order.indices = 0

        val sorted = state.buildSortedIndexBuffer(
            scratch, VertexSorting.byDistance(from.x.toFloat(), from.y.toFloat(), from.z.toFloat())
        ) ?: return

        sorted.use {
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, order.buffer)
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, it.byteBuffer(), GL15.GL_DYNAMIC_DRAW)
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0)
        }

        order.indices = state.centroids().size * 6
    }

    fun cleanUp(frame: Int) {
        if (orders.isEmpty()) return

        orders.values.removeIf { old ->
            val unused = frame - old.lastUsed > UNUSED_FRAMES

            if (unused) GL15.glDeleteBuffers(old.buffer)
            unused
        }
    }
}
