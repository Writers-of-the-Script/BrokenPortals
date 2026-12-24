package dev.dominiklol.brokenportals.impl.compat.iris

import java.util.regex.Pattern

object PortalClipShaderPatch {
    const val UNIFORM: String = "tbs_PortalClip"
    const val TERRAIN_UNIFORM: String = "tbs_PortalTerrainClip"
    const val OFFSET_UNIFORM: String = "tbs_PortalClipOffset"

    private const val MARKER = "tbs_portalClipPatched"
    private val MAIN_DEF = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)")
    private val EMIT_VERTEX = Pattern.compile("\\bEmitVertex\\s*\\(\\s*\\)")
    private val HEADER_DIRECTIVE = Pattern.compile("^\\s*#\\s*(version|extension)\\b.*$", Pattern.MULTILINE)

    private val SODIUM_POSITION = Regex("""\bvec4\s+getVertexPosition\s*\(\s*(?:void)?\s*\)\s*\{([^{}]*)}""")
    private const val CLIP_DISTANCE = "gl_ClipDistance[0] = dot(gl_Position, $UNIFORM) + $OFFSET_UNIFORM;"

    fun isPatched(src: String?): Boolean = src != null && src.contains(MARKER)

    @JvmStatic
    fun patchVertexLike(src: String): String {
        if (isPatched(src)) return src

        val m = MAIN_DEF.matcher(src)

        if (!m.find()) return src

        val renamed = MAIN_DEF.matcher(src).replaceAll("void tbs_portalClipMain()")
        val header = "uniform vec4 $UNIFORM;\nuniform float $OFFSET_UNIFORM;\n#define $MARKER\n"

        val wrapper = ("\nvoid main() {\n"
            + "    tbs_portalClipMain();\n"
            + "    $CLIP_DISTANCE\n"
            + "}\n")

        return patchSodiumTerrain(insertAfterHeader(renamed, header) + wrapper)
    }

    @JvmStatic
    fun patchSodiumTerrain(src: String): String {
        if (!isPatched(src) || !src.contains(CLIP_DISTANCE) || !src.contains("_vert_init")) return src
        val helper = SODIUM_POSITION.find(src)?.groupValues?.get(1) ?: return src
        if (!helper.contains("_vert_position") || !helper.contains("u_RegionOffset") ||
            !helper.contains("_get_draw_translation")) return src

        val distance = "gl_ClipDistance[0] = dot(getVertexPosition(), $TERRAIN_UNIFORM);"
        return insertAfterHeader(src.replace(CLIP_DISTANCE, distance), "uniform vec4 $TERRAIN_UNIFORM;\n")
    }

    @JvmStatic
    fun patchGeometry(src: String?): String? {
        if (src == null || isPatched(src)) return src
        if (!EMIT_VERTEX.matcher(src).find()) return src
        val replaced = EMIT_VERTEX.matcher(src).replaceAll("tbs_portalClipEmit()")
        val header = ("uniform vec4 " + UNIFORM + ";\n"
            + "uniform float $OFFSET_UNIFORM;\n"
            + "#define " + MARKER + "\n"
            + "void tbs_portalClipEmit() {\n"
            + "    gl_ClipDistance[0] = dot(gl_Position, $UNIFORM) + $OFFSET_UNIFORM;\n"
            + "    EmitVertex();\n"
            + "}\n")
        return insertAfterHeader(replaced, header)
    }

    fun insertAfterHeader(src: String, text: String): String {
        var text = text
        var insertAt = 0
        val m = HEADER_DIRECTIVE.matcher(src)
        val firstCode = firstNonDirectiveOffset(src)

        while (m.find()) {
            if (m.start() > firstCode) break
            insertAt = m.end()
        }

        if (insertAt == 0) return text + src

        if (insertAt < src.length && src[insertAt] == '\r') insertAt++
        if (insertAt < src.length && src[insertAt] == '\n') insertAt++
        else text = "\n" + text

        return src.substring(0, insertAt) + text + src.substring(insertAt)
    }

    private fun firstNonDirectiveOffset(src: String): Int {
        var i = 0
        val n = src.length

        while (i < n) {
            var eol = src.indexOf('\n', i)

            if (eol < 0) eol = n

            val line = src.substring(i, eol).trim { it <= ' ' }

            if (!(line.isEmpty() || line.startsWith("#") || line.startsWith("//"))) return i

            i = eol + 1
        }

        return n
    }
}
