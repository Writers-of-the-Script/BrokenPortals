package dev.dominiklol.brokenportals.impl.client.compat.sable

import com.mojang.blaze3d.shaders.Uniform
import com.mojang.blaze3d.systems.RenderSystem
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import org.joml.Matrix4f
import org.joml.Vector4f
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import org.slf4j.LoggerFactory

object SubLevelClip {
    const val UNIFORM = "tbs_SubLevelClip"

    private val LOG = LoggerFactory.getLogger("Portal/SubLevelClip")

    private const val UNKNOWN = -2

    private var active = false
    private var glEnabled = false
    private val plane = FloatArray(4)
    private val locations = Int2IntOpenHashMap().apply { defaultReturnValue(UNKNOWN) }

    @JvmStatic
    fun isActive(): Boolean = active

    @JvmStatic
    fun begin(clip: SubLevelStraddleClient.Clip, camX: Double, camY: Double, camZ: Double, modelView: Matrix4f, projection: Matrix4f) {
        val n = clip.n
        val p = clip.p
        val c = Vector4f(
            n.x.toFloat(), n.y.toFloat(), n.z.toFloat(),
            (-(n.x * (p.x - camX) + n.y * (p.y - camY) + n.z * (p.z - camZ))).toFloat()
        )

        Matrix4f(projection).mul(modelView).invert().transpose().transform(c)
        plane[0] = c.x; plane[1] = c.y; plane[2] = c.z; plane[3] = c.w
        active = true

        RenderSystem.getShader()?.getUniform(UNIFORM)?.let { syncShaderUniform(it) }
        onProgramBound(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM))
    }

    @JvmStatic
    fun end() {
        active = false
        setGl(false)
    }

    @JvmStatic
    fun syncShaderUniform(uniform: Uniform) {
        if (active) uniform.set(plane[0], plane[1], plane[2], plane[3]) else uniform.set(0f, 0f, 0f, 0f)
    }

    @JvmStatic
    fun onProgramBound(program: Int) {
        if (!active) {
            if (glEnabled) setGl(false)
            return
        }

        val loc = location(program)
        if (loc >= 0) GL20.glUniform4f(loc, plane[0], plane[1], plane[2], plane[3])
        setGl(loc >= 0)
    }

    @JvmStatic
    fun onProgramDeleted(program: Int) {
        locations.remove(program)
    }

    private fun location(program: Int): Int {
        if (program == 0) return -1
        var loc = locations.get(program)
        if (loc == UNKNOWN) {
            loc = GL20.glGetUniformLocation(program, UNIFORM)
            locations.put(program, loc)

            if (loc < 0) LOG.warn("Program {} has no {} uniform: sub-levels drawn with it won't be cut at portals", program, UNIFORM)
            else LOG.info("Program {} has the sub-level clip plane", program)
        }
        return loc
    }

    private fun setGl(on: Boolean) {
        if (on == glEnabled) return
        glEnabled = on
        if (on) GL11.glEnable(GL30.GL_CLIP_DISTANCE1) else GL11.glDisable(GL30.GL_CLIP_DISTANCE1)
    }
}
