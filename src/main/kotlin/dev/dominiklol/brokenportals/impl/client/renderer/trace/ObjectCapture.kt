package dev.dominiklol.brokenportals.impl.client.renderer.trace

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.blaze3d.vertex.VertexFormatElement
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import org.lwjgl.opengl.GL11
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class ObjectCapture : MultiBufferSource {
    private class Look(val kind: Int, val texture: Int, val shaded: Boolean, val bright: Boolean)

    private val looks = IdentityHashMap<RenderType, Look?>()
    private val writers = IdentityHashMap<RenderType, Writer>()
    private var mesh = ObjectMesh()

    var skipText = false

    var nether = false

    fun beginFrame() {
        looks.clear()
        writers.clear()
    }

    fun begin() {
        mesh = ObjectMesh()
    }

    fun finish(): ObjectMesh {
        for (w in writers.values) w.end()
        return mesh.finish()
    }

    override fun getBuffer(type: RenderType): VertexConsumer {
        val look = if (type in looks) looks[type] else lookOf(type).also { looks[type] = it }
        if (look == null) return Ignore
        return writers.getOrPut(type) { Writer(look) }.also { it.end() }
    }

    private fun lookOf(type: RenderType): Look? {
        if (type.mode() != VertexFormat.Mode.QUADS) return null
        if (!type.format().contains(VertexFormatElement.UV0)) return null

        // "RenderType[entity_cutout_no_cull:CompositeState[...]]"
        val name = type.toString().substringAfter('[').substringBefore(':')
        if (SKIPPED.any { it in name }) return null
        val text = "text" in name
        if (text && (skipText || "intensity" in name || "see_through" in name)) return null

        type.setupRenderState()
        val texture = RenderSystem.getShaderTexture(0)
        val culled = GL11.glIsEnabled(GL11.GL_CULL_FACE)
        type.clearRenderState()
        if (texture <= 0) return null

        val emissive = "eyes" in name || "beacon" in name || "energy_swirl" in name

        val layer = when {
            text || emissive || "translucent" in name || "tripwire" in name -> TraceMesh.TRANSLUCENT
            name == "solid" || "entity_solid" in name -> TraceMesh.SOLID
            else -> TraceMesh.CUTOUT
        }

        val shaded = !text && !emissive && type.format().contains(VertexFormatElement.UV1) &&
            type.format().contains(VertexFormatElement.NORMAL)
        return Look(if (culled) layer else layer or TraceMesh.NO_CULL, texture, shaded, emissive)
    }

    private inner class Writer(private val look: Look) : VertexConsumer {
        private val quad = FloatArray(TraceMesh.STRIDE * 4)
        private val colors = IntArray(12)
        private val normals = FloatArray(12)
        private var alpha = 0
        private var vertex = -1

        fun end() {
            if (vertex == 3) flush()
            vertex = -1
        }

        private fun flush() {
            for (i in 0 until 4) {
                val shade = if (look.shaded) diffuse(normals[i * 3], normals[i * 3 + 1], normals[i * 3 + 2]) else 1f
                val r = (colors[i * 3] * shade).toInt()
                val g = (colors[i * 3 + 1] * shade).toInt()
                val b = (colors[i * 3 + 2] * shade).toInt()
                quad[i * TraceMesh.STRIDE + 5] = ((r shl 16) or (g shl 8) or b).toFloat()
            }
            if (alpha > 0) mesh.add(quad, look.kind or (alpha shl TraceMesh.ALPHA_SHIFT), look.texture)
            vertex = -1
        }

        private fun diffuse(x: Float, y: Float, z: Float): Float {
            val length = sqrt(x * x + y * y + z * z)
            if (length < 1e-4f) return 1f
            val below = if (nether) -1f else 1f
            val a = max(0f, (0.2f * x + y - 0.7f * z) / (LIGHT_LENGTH * length))
            val b = max(0f, (-0.2f * x + below * y + 0.7f * z) / (LIGHT_LENGTH * length))
            return min(1f, (a + b) * 0.6f + 0.4f)
        }

        override fun addVertex(x: Float, y: Float, z: Float): VertexConsumer {
            if (vertex == 3) flush()

            vertex++

            val o = vertex * TraceMesh.STRIDE

            quad[o] = x
            quad[o + 1] = y
            quad[o + 2] = z
            quad[o + 3] = 0f
            quad[o + 4] = 0f
            quad[o + 6] = FULL_LIGHT

            colors.fill(255, vertex * 3, vertex * 3 + 3)
            normals.fill(0f, vertex * 3, vertex * 3 + 3)
            if (vertex == 0) alpha = 255
            return this
        }

        override fun setColor(red: Int, green: Int, blue: Int, alpha: Int): VertexConsumer {
            colors[vertex * 3] = red and 255
            colors[vertex * 3 + 1] = green and 255
            colors[vertex * 3 + 2] = blue and 255
            if (vertex == 0) this.alpha = alpha and 255
            return this
        }

        override fun setUv(u: Float, v: Float): VertexConsumer {
            quad[vertex * TraceMesh.STRIDE + 3] = u.coerceIn(0f, 1f)
            quad[vertex * TraceMesh.STRIDE + 4] = v.coerceIn(0f, 1f)
            return this
        }

        override fun setUv1(u: Int, v: Int): VertexConsumer {

            if (v == 3) {
                colors[vertex * 3 + 1] = colors[vertex * 3 + 1] * 5 / 9
                colors[vertex * 3 + 2] = colors[vertex * 3 + 2] * 5 / 9
            }

            return this
        }

        override fun setUv2(u: Int, v: Int): VertexConsumer {
            if (!look.bright) quad[vertex * TraceMesh.STRIDE + 6] = ((u and 255) + (v and 255) * 256).toFloat()

            return this
        }

        override fun setNormal(normalX: Float, normalY: Float, normalZ: Float): VertexConsumer {
            normals[vertex * 3] = normalX
            normals[vertex * 3 + 1] = normalY
            normals[vertex * 3 + 2] = normalZ
            return this
        }
    }

    private object Ignore : VertexConsumer {
        override fun addVertex(x: Float, y: Float, z: Float): VertexConsumer = this
        override fun setColor(red: Int, green: Int, blue: Int, alpha: Int): VertexConsumer = this
        override fun setUv(u: Float, v: Float): VertexConsumer = this
        override fun setUv1(u: Int, v: Int): VertexConsumer = this
        override fun setUv2(u: Int, v: Int): VertexConsumer = this
        override fun setNormal(normalX: Float, normalY: Float, normalZ: Float): VertexConsumer = this
    }

    private companion object {
        val SKIPPED = listOf("glint", "shadow", "outline", "lines", "leash", "water_mask", "crumbling", "end_portal", "end_gateway")
        const val FULL_LIGHT = 240f + 240f * 256f
        val LIGHT_LENGTH = sqrt(0.2f * 0.2f + 1f + 0.7f * 0.7f)
    }
}
