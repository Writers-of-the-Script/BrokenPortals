package dev.dominiklol.brokenportals.impl.client.compat.dh

import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.logging.LogUtils
import org.joml.Matrix4f
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30

object LodDepthWriter {
    private var program = 0
    private var vao = 0
    private var uDepth = -1
    private var uInvDh = -1
    private var uMc = -1
    private val buf = FloatArray(16)
    private var uLodBias = -1

    private const val VS = """#version 150
out vec2 uv;
void main() {
    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    uv = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}"""

    private const val FS = """#version 150
uniform sampler2D DhDepth;
uniform mat4 InvDhProj;
uniform mat4 McProj;
uniform float LodBias;
in vec2 uv;
void main() {
    float d = texture(DhDepth, uv).r;
    if (d >= 1.0) discard;
    vec4 v = InvDhProj * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    v /= v.w;
    v.xyz *= 1.0 + LodBias;
    vec4 c = McProj * v;
    if (c.w <= 0.0) discard;
    float z = c.z / c.w;
    if (z < -1.0 || z > 1.0) discard;
    gl_FragDepth = z * 0.5 + 0.5;
}"""

    private fun init(): Boolean {
        if (program != 0) return program > 0
        val vs = compile(GL20.GL_VERTEX_SHADER, VS)
        val fs = compile(GL20.GL_FRAGMENT_SHADER, FS)
        if (vs == 0 || fs == 0) {
            program = -1; return false
        }
        val p = GL20.glCreateProgram()
        GL20.glAttachShader(p, vs); GL20.glAttachShader(p, fs)
        GL20.glLinkProgram(p)
        GL20.glDeleteShader(vs); GL20.glDeleteShader(fs)
        if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) {
            LogUtils.getLogger().error("[portal] LOD depth program link failed: {}", GL20.glGetProgramInfoLog(p))
            GL20.glDeleteProgram(p); program = -1; return false
        }
        program = p
        uDepth = GL20.glGetUniformLocation(p, "DhDepth")
        uInvDh = GL20.glGetUniformLocation(p, "InvDhProj")
        uMc = GL20.glGetUniformLocation(p, "McProj")
        uLodBias = GL20.glGetUniformLocation(p, "LodBias")
        vao = GL30.glGenVertexArrays()
        return true
    }

    private fun compile(type: Int, src: String): Int {
        val s = GL20.glCreateShader(type)
        GL20.glShaderSource(s, src)
        GL20.glCompileShader(s)
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) {
            LogUtils.getLogger().error("[portal] LOD depth shader compile failed: {}", GL20.glGetShaderInfoLog(s))
            GL20.glDeleteShader(s); return 0
        }
        return s
    }

    fun draw(depthTexture: Int, invDhProj: Matrix4f, mcProj: Matrix4f) {
        if (!init()) return

        RenderSystem.colorMask(false, false, false, false)
        RenderSystem.depthMask(true)
        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LESS)
        RenderSystem.disableBlend()
        RenderSystem.disableCull()

        GlStateManager._glUseProgram(program)
        GlStateManager._activeTexture(GL13.GL_TEXTURE0)
        GlStateManager._bindTexture(depthTexture)
        GL20.glUniform1i(uDepth, 0)
        GL20.glUniform1f(uLodBias, DhPortalLods.depthBias)
        GL20.glUniformMatrix4fv(uInvDh, false, invDhProj.get(buf))
        GL20.glUniformMatrix4fv(uMc, false, mcProj.get(buf))

        GlStateManager._glBindVertexArray(vao)
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3)

        GlStateManager._glBindVertexArray(0)
        BufferUploader.invalidate()
        GlStateManager._bindTexture(0)
        GlStateManager._glUseProgram(0)

        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.enableCull()
    }
}
