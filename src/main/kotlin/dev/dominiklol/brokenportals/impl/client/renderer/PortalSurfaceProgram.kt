package dev.dominiklol.brokenportals.impl.client.renderer
import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.logging.LogUtils
import net.minecraft.client.renderer.GameRenderer
import dev.dominiklol.brokenportals.impl.block.PortalMask
import net.minecraft.client.Minecraft
import org.joml.Vector3f
import org.lwjgl.opengl.*
import org.lwjgl.system.MemoryUtil

internal object PortalSurfaceProgram {
    private val logger = LogUtils.getLogger()
    private const val VERTEX = """
    #version 150
    
    in vec3 aPos;
    out vec2 screenPos;
    
    void main() {
        screenPos = aPos.xy;
        gl_Position = vec4(aPos, 1.0);
    }
"""

    private const val FRAGMENT = """
    #version 150
    
    in vec2 screenPos;
    uniform int MaskKind;
    uniform mat3 ScreenToMask;
    uniform int MaskSize;
    uniform sampler2D MaskImage;
    uniform bool Flat;
    uniform bool UseFog;
    uniform sampler2D Tex;
    uniform sampler2D LayerDepth;
    uniform bool CopyLayer;
    uniform vec2 TargetSize;
    uniform vec2 UvScale;
    uniform vec2 UvOffset;
    uniform mat4 InvPV;
    uniform float FogStart;
    uniform float FogEnd;
    uniform vec4 FogColor;
    uniform vec3 MissingColor;
    uniform int FogShape;
    uniform float FadeStart;
    uniform float FadeEnd;
    uniform bool HasCoverage;
    uniform vec2 CoverageOffset;
    uniform int MissingRows[${PortalCoverage.SIZE * PortalCoverage.WORDS}];
    out vec4 fragColor;

    bool missing(ivec2 cell) {
        if (any(lessThan(cell, ivec2(0))) || any(greaterThanEqual(cell, ivec2(${PortalCoverage.SIZE})))) return true;
        return (MissingRows[cell.y * ${PortalCoverage.WORDS} + (cell.x >> 5)] & (1 << (cell.x & 31))) != 0;
    }

    float missingFog(vec2 hit) {
        vec2 grid = (hit + CoverageOffset) / 16.0;
        ivec2 cell = ivec2(floor(grid));
        if (missing(cell)) return 1.0;
        vec2 offset = fract(grid) - 0.5;
        ivec2 side = ivec2(sign(offset));
        vec2 edge = (0.5 - abs(offset)) * 16.0;
        float distanceToGap = 4.0;
        
        if (missing(cell + ivec2(side.x, 0))) distanceToGap = min(distanceToGap, edge.x);
        if (missing(cell + ivec2(0, side.y))) distanceToGap = min(distanceToGap, edge.y);
        if (missing(cell + side)) distanceToGap = min(distanceToGap, length(edge));
       
        return 1.0 - smoothstep(0.0, 4.0, distanceToGap);
    }
    
    void main() {
        if (MaskKind != 0) {
            vec3 q = ScreenToMask * vec3(screenPos, 1.0);
            
            if (!(q.z > 0.0)) discard;
            
            vec2 uv = clamp(q.xy / q.z, 0.0, 1.0);
            
            if (MaskKind == 1) {
                ivec2 pixel = min(ivec2(uv * float(MaskSize)), ivec2(MaskSize - 1));
                int index = pixel.y * MaskSize + pixel.x;
                
                int address = index >> 3;
                int stride = textureSize(MaskImage, 0).x;
                
                ivec2 coord = ivec2(address % stride, address / stride);
                int bits = int(texelFetch(MaskImage, coord, 0).r * 255.0 + 0.5);
                
                if ((bits & (1 << (index & 7))) == 0) discard;
            } else {
                ivec2 size = textureSize(MaskImage, 0);
                ivec2 pixel = min(ivec2(uv * vec2(size)), size - 1);
                
                vec4 value = texelFetch(MaskImage, pixel, 0);
                
                if (value.a < 0.5 || dot(value.rgb, vec3(0.299, 0.587, 0.114)) < 0.5) discard;
            }
        }
        
        if (Flat || !UseFog) {
            fragColor = Flat ? FogColor : texture(Tex, screenPos * UvScale + UvOffset);
            
            gl_FragDepth = max(0.0, gl_FragCoord.z - ${PortalRenderer.PORTAL_DEPTH_BIAS});
            
            return;
        }
        
        vec2 ndc = gl_FragCoord.xy / TargetSize * 2.0 - 1.0;
        vec3 color = texture(Tex, ndc * UvScale + UvOffset).rgb;

        if (CopyLayer) {
            float d = texture(LayerDepth, gl_FragCoord.xy / TargetSize).r;

            if (FogEnd > FogStart) {
                float f = FadeStart;
                
                if (d < 1.0) {
                    vec4 q = InvPV * vec4(ndc, d * 2.0 - 1.0, 1.0);
                    float dist = length(q.xyz / q.w);
                    f = dist <= FogStart ? 0.0 : (dist < FogEnd ? smoothstep(FogStart, FogEnd, dist) : 1.0);
                }
                
                color = mix(color, FogColor.rgb, f * FogColor.a);
            }
            
            fragColor = vec4(color, 1.0);
            gl_FragDepth = d;
            return;
        }
        
        vec4 p = InvPV * vec4(ndc, gl_FragCoord.z * 2.0 - 1.0, 1.0);
        vec3 rel = p.xyz / p.w;
        float dist = FogShape == 0 ? length(rel) : max(length(rel.xz), abs(rel.y));
        
        if (HasCoverage) color = mix(color, MissingColor, missingFog(rel.xz));
        
        if (dist > FogStart) {
            float f = dist < FogEnd ? smoothstep(FogStart, FogEnd, dist) : 1.0;
            color = mix(color, FogColor.rgb, f * FogColor.a);
        }

        float alpha = 1.0;
        
        if (FadeEnd > 0.0) {
            alpha = 1.0 - smoothstep(FadeStart, FadeEnd, length(rel));
            if (alpha <= 0.001) discard;
        }
        
        fragColor = vec4(color, alpha);
        gl_FragDepth = max(0.0, gl_FragCoord.z - ${PortalRenderer.PORTAL_DEPTH_BIAS});
    }
"""

    private var program = 0
    private var vao = 0
    private var vbo = 0
    private var failed = false
    private var uMaskKind = -1
    private var uMaskSize = -1
    private var uMaskImage = -1
    private var uScreenToMask = -1
    private var uFlat = -1
    private var uUseFog = -1
    private var uDepth = -1
    private var uCopy = -1
    private var uTex = -1
    private var uTargetSize = -1
    private var uUvScale = -1
    private var uUvOffset = -1
    private var uInvPV = -1
    private var uFogStart = -1
    private var uFogEnd = -1
    private var uFogColor = -1
    private var uMissingColor = -1
    private var uFogShape = -1
    private var uFadeStart = -1
    private var uFadeEnd = -1
    private var uHasCoverage = -1
    private var uCoverageOffset = -1
    private var uMissingRows = -1

    private fun compile(type: Int, source: String): Int {
        val shader = GL20.glCreateShader(type)
        GL20.glShaderSource(shader, source.trimIndent())
        GL20.glCompileShader(shader)

        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            logger.error("[portal] composite shader failed to compile: {}", GL20.glGetShaderInfoLog(shader))
            GL20.glDeleteShader(shader)
            return 0
        }

        return shader
    }

    private fun ensure(): Boolean {
        if (program != 0) return true
        if (failed) return false

        val vs = compile(GL20.GL_VERTEX_SHADER, VERTEX)
        val fs = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GL20.glDeleteShader(vs)
            if (fs != 0) GL20.glDeleteShader(fs)
            failed = true
            return false
        }

        val p = GL20.glCreateProgram()

        GL20.glAttachShader(p, vs)
        GL20.glAttachShader(p, fs)
        GL20.glBindAttribLocation(p, 0, "aPos")
        GL30.glBindFragDataLocation(p, 0, "fragColor")
        GL20.glLinkProgram(p)
        GL20.glDeleteShader(vs)
        GL20.glDeleteShader(fs)

        if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            logger.error("[portal] composite shader failed to link: {}", GL20.glGetProgramInfoLog(p))
            GL20.glDeleteProgram(p)
            failed = true
            return false
        }

        program = p
        uMaskKind = GL20.glGetUniformLocation(p, "MaskKind")
        uMaskSize = GL20.glGetUniformLocation(p, "MaskSize")
        uMaskImage = GL20.glGetUniformLocation(p, "MaskImage")
        uScreenToMask = GL20.glGetUniformLocation(p, "ScreenToMask")
        uFlat = GL20.glGetUniformLocation(p, "Flat")
        uUseFog = GL20.glGetUniformLocation(p, "UseFog")
        uDepth = GL20.glGetUniformLocation(p, "LayerDepth")
        uCopy = GL20.glGetUniformLocation(p, "CopyLayer")
        uTex = GL20.glGetUniformLocation(p, "Tex")
        uTargetSize = GL20.glGetUniformLocation(p, "TargetSize")
        uUvScale = GL20.glGetUniformLocation(p, "UvScale")
        uUvOffset = GL20.glGetUniformLocation(p, "UvOffset")
        uInvPV = GL20.glGetUniformLocation(p, "InvPV")
        uFogStart = GL20.glGetUniformLocation(p, "FogStart")
        uFogEnd = GL20.glGetUniformLocation(p, "FogEnd")
        uFogColor = GL20.glGetUniformLocation(p, "FogColor")
        uMissingColor = GL20.glGetUniformLocation(p, "MissingColor")
        uFogShape = GL20.glGetUniformLocation(p, "FogShape")
        uFadeStart = GL20.glGetUniformLocation(p, "FadeStart")
        uFadeEnd = GL20.glGetUniformLocation(p, "FadeEnd")
        uHasCoverage = GL20.glGetUniformLocation(p, "HasCoverage")
        uCoverageOffset = GL20.glGetUniformLocation(p, "CoverageOffset")
        uMissingRows = GL20.glGetUniformLocation(p, "MissingRows[0]")

        vao = GL30.glGenVertexArrays()
        vbo = GL15.glGenBuffers()

        GL30.glBindVertexArray(vao)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
        GL20.glEnableVertexAttribArray(0)
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0L)
        GL30.glBindVertexArray(0)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)

        return true
    }

    fun solid(poly: List<Vector3f>, mask: PortalMaskProjection, color: FloatArray) =
        draw(poly, 0, 0f, 0f, 0f, 0f, null, mask = mask, flat = color)

    fun draw(
        poly: List<Vector3f>, texture: Int, uvScaleX: Float, uvScale: Float,
        uvOffsetX: Float, uvOffset: Float, surface: PortalRenderer.SurfaceFog?, layerDepth: Int = 0,
        mask: PortalMaskProjection? = null, flat: FloatArray? = null,
    ): Boolean {
        if (poly.size < 3 || !ensure()) return false
        val fading = surface != null && surface.fadeEnd > 0f
        val image = mask?.source
        var previousImage = 0

        val data = MemoryUtil.memAllocFloat(poly.size * 3)
        val matrix = MemoryUtil.memAllocFloat(16)
        try {
            for (v in poly) data.put(v.x).put(v.y).put(v.z)
            data.flip()
            if (image != null) {
                RenderSystem.activeTexture(GL13.GL_TEXTURE2)
                previousImage = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
                val imageTexture = when (image) {
                    is PortalMask.Image -> Minecraft.getInstance().textureManager.getTexture(image.id).id
                    is PortalMask.Custom -> PortalMaskTextures.texture(image)
                }
                RenderSystem.activeTexture(GL13.GL_TEXTURE2)
                RenderSystem.bindTexture(imageTexture)
                RenderSystem.activeTexture(GL13.GL_TEXTURE0)
            }

            GL30.glBindVertexArray(vao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW)

            GL20.glUseProgram(program)
            GL20.glUniform1i(uFlat, if (flat == null) 0 else 1)
            GL20.glUniform1i(uUseFog, if (surface == null) 0 else 1)
            if (flat != null) GL20.glUniform4f(uFogColor, flat[0], flat[1], flat[2], 1f)
            if (mask == null) {
                GL20.glUniform1i(uMaskKind, 0)
            } else {
                GL20.glUniformMatrix3fv(uScreenToMask, false, mask.inverse)
                GL20.glUniform1i(uMaskImage, 2)
                val custom = mask.source as? PortalMask.Custom
                GL20.glUniform1i(uMaskKind, if (custom == null) 2 else 1)
                if (custom != null) GL20.glUniform1i(uMaskSize, custom.size)
            }
            GL20.glUniform1i(uTex, 0)
            GL20.glUniform1i(uDepth, 1)
            GL20.glUniform1i(uCopy, if (layerDepth != 0) 1 else 0)

            val previousDepth = 0

            if (layerDepth != 0) {
                RenderSystem.activeTexture(GL13.GL_TEXTURE1)
                RenderSystem.bindTexture(layerDepth)
            }

            GL20.glUniform2f(uUvScale, uvScaleX, uvScale)
            GL20.glUniform2f(uUvOffset, uvOffsetX, uvOffset)

            if (surface != null) {
                val fog = surface.fog
                surface.invPV.get(matrix)
                GL20.glUniform2f(uTargetSize, surface.width.toFloat(), surface.height.toFloat())
                GL20.glUniformMatrix4fv(uInvPV, false, matrix)

                GL20.glUniform1f(uFogStart, fog.start)
                GL20.glUniform1f(uFogEnd, fog.end)

                GL20.glUniform4f(uFogColor, fog.color[0], fog.color[1], fog.color[2], fog.color[3])
                val gap = surface.missingColor ?: fog.color
                GL20.glUniform3f(uMissingColor, gap[0], gap[1], gap[2])

                GL20.glUniform1i(uFogShape, fog.shape)
                GL20.glUniform1f(uFadeStart, surface.fadeStart)
                GL20.glUniform1f(uFadeEnd, surface.fadeEnd)
                val coverage = surface.coverage

                GL20.glUniform1i(uHasCoverage, if (coverage == null) 0 else 1)

                if (coverage != null) {
                    GL20.glUniform2f(uCoverageOffset, coverage.offsetX, coverage.offsetZ)
                    GL20.glUniform1iv(uMissingRows, coverage.missing)
                }
            }
            RenderSystem.activeTexture(GL13.GL_TEXTURE0)
            RenderSystem.bindTexture(texture)

            if (fading) {
                RenderSystem.enableBlend()
                RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                    GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE
                )
            }

            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, poly.size)

            if (layerDepth != 0) {
                RenderSystem.activeTexture(GL13.GL_TEXTURE1)
                RenderSystem.bindTexture(previousDepth)
                RenderSystem.activeTexture(GL13.GL_TEXTURE0)
            }

            if (fading) {
                RenderSystem.disableBlend()
                RenderSystem.defaultBlendFunc()
            }

            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
            GL20.glUseProgram(0)
        } finally {
            if (image != null) {
                RenderSystem.activeTexture(GL13.GL_TEXTURE2)
                RenderSystem.bindTexture(previousImage)
                RenderSystem.activeTexture(GL13.GL_TEXTURE0)
            }
            MemoryUtil.memFree(data)
            MemoryUtil.memFree(matrix)
        }

        BufferUploader.invalidate()
        GameRenderer.getPositionTexShader()?.clear()
        return true
    }
}
