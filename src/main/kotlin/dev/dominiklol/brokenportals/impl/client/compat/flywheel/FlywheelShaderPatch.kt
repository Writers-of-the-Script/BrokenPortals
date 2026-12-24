package dev.dominiklol.brokenportals.impl.client.compat.flywheel

import com.mojang.logging.LogUtils
import net.minecraft.resources.ResourceLocation

object FlywheelShaderPatch {
    private val LOG = LogUtils.getLogger()

    private const val COMMON_ANCHOR = "gl_Position = flw_viewProjection * flw_vertexPos;"
    private const val FULLSCREEN_ANCHOR = "gl_Position = vec4(vertices[gl_VertexID], 0, 1);"
    private const val INDIRECT_UNIFORM_ANCHOR = "uniform uint _flw_baseDraw;"
    private const val INDIRECT_UNPACK_ANCHOR = "_flw_unpackMatrices(_flw_matrices[draw.matrixIndex]"
    private const val INSTANCING_UNIFORM_ANCHOR = "uniform uint _flw_baseVertex;"
    private const val INSTANCING_ASSIGN_ANCHOR = "_flw_normalMatrix = _flw_normalMatrixUniform;"

    @JvmStatic
    fun patch(name: ResourceLocation, source: String): String {
        if (name.namespace != "flywheel") return source
        return try {
            when (name.path) {
                "internal/common.vert" -> common(source)
                "internal/fullscreen.vert" -> fullscreen(source)
                "internal/indirect/main.vert" -> indirect(source)
                "internal/instancing/main.vert" -> instancing(source)
                else -> source
            }
        } catch (e: Throwable) {
            LOG.error("[portal] couldn't patch Flywheel shader {}", name, e)
            source
        }
    }

    private fun common(src: String): String {
        if (!src.contains(COMMON_ANCHOR)) return missing("common.vert", src) { FlywheelStraddle.vertexPatched = false }
        FlywheelStraddle.vertexPatched = true
        return "vec4 _tbs_clipPlane = vec4(0.0);\n" + src.replace(
            COMMON_ANCHOR,
            "$COMMON_ANCHOR\n    gl_ClipDistance[1] = dot(_tbs_clipPlane.xyz, flw_vertexPos.xyz) + _tbs_clipPlane.w;"
        )
    }

    private fun fullscreen(src: String): String {
        if (!src.contains(FULLSCREEN_ANCHOR)) return missing("fullscreen.vert", src) { FlywheelStraddle.fullscreenPatched = false }
        FlywheelStraddle.fullscreenPatched = true
        return src.replace(FULLSCREEN_ANCHOR, "$FULLSCREEN_ANCHOR\n    gl_ClipDistance[1] = 1.0;")
    }

    private fun indirect(src: String): String {
        if (!src.contains(INDIRECT_UNIFORM_ANCHOR) || !src.contains(INDIRECT_UNPACK_ANCHOR)) return missing("indirect/main.vert", src) {}
        if (!FlywheelStraddle.ssboUsable()) {
            LOG.warn("[portal] no spare SSBO binding for Flywheel portal clipping (indirect backend); ships won't be cut there")
            return src
        }
        val decl = "layout(std430, binding = ${FlywheelStraddle.SSBO_BINDING}) restrict readonly buffer _TbsClipPlanes {\n" +
            "    vec4 _tbs_clipPlanes[];\n};\n"
        var out = src.replace(INDIRECT_UNIFORM_ANCHOR, decl + INDIRECT_UNIFORM_ANCHOR)
        val at = out.indexOf(INDIRECT_UNPACK_ANCHOR)
        val eol = out.indexOf('\n', at).let { if (it < 0) out.length else it }
        out = out.substring(0, eol) +
            "\n    if (draw.matrixIndex < uint(_tbs_clipPlanes.length())) _tbs_clipPlane = _tbs_clipPlanes[draw.matrixIndex];" +
            out.substring(eol)
        return out
    }

    private fun instancing(src: String): String {
        if (!src.contains(INSTANCING_UNIFORM_ANCHOR) || !src.contains(INSTANCING_ASSIGN_ANCHOR)) return missing("instancing/main.vert", src) {}
        return src
            .replace(INSTANCING_UNIFORM_ANCHOR, "uniform vec4 _tbs_clipPlaneUniform;\n$INSTANCING_UNIFORM_ANCHOR")
            .replace(INSTANCING_ASSIGN_ANCHOR, "$INSTANCING_ASSIGN_ANCHOR\n    _tbs_clipPlane = _tbs_clipPlaneUniform;")
    }

    private inline fun missing(file: String, src: String, onMissing: () -> Unit): String {
        onMissing()
        LOG.warn("[portal] Flywheel {} changed (anchor not found); ship parts won't be cut at portals", file)
        return src
    }
}
