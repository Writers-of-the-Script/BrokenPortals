package dev.dominiklol.brokenportals.impl.compat.sable

import java.util.regex.Pattern

object SubLevelClipShaderPatch {
    const val UNIFORM: String = "tbs_SubLevelClip"

    private const val MARKER = "tbs_subLevelClipPatched"

    private val MAIN_DEF = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)")
    private val EMIT_VERTEX = Pattern.compile("\\bEmitVertex\\s*\\(\\s*\\)")
    private val VERSION = Pattern.compile("^\\s*#\\s*version\\s+(\\d+)", Pattern.MULTILINE)
    private val HEADER_DIRECTIVE = Pattern.compile("^\\s*#\\s*(version|extension)\\b.*$", Pattern.MULTILINE)

    @JvmStatic
    fun patchVertexChunks(chunks: List<String>?): List<String>? {
        if (chunks.isNullOrEmpty()) return chunks

        val src = chunks.joinToString("")
        val patched = patchVertexLike(src)

        return if (patched == src) chunks else listOf(patched)
    }

    @JvmStatic
    fun patchVertexLike(src: String): String {
        if (!patchable(src)) return src
        if (!MAIN_DEF.matcher(src).find()) return src

        val renamed = MAIN_DEF.matcher(src).replaceAll("void tbs_subLevelClipMain()")
        val header = "uniform vec4 $UNIFORM;\n#define $MARKER\n"

        val wrapper =
            ("\nvoid main() {\n" + "    tbs_subLevelClipMain();\n" + "    gl_ClipDistance[1] = dot(gl_Position, " + UNIFORM + ");\n" + "}\n")

        return insertAfterHeader(renamed, header) + wrapper
    }

    @JvmStatic
    fun patchVertexBody(src: String?): String? {
        if (src == null || src.contains("tbs_subLevelClipMain")) return src
        if (!MAIN_DEF.matcher(src).find()) return src

        val renamed = MAIN_DEF.matcher(src).replaceAll("void tbs_subLevelClipMain()")

        return (insertAfterHeader(
            renamed, "uniform vec4 $UNIFORM;\n"
        ) + "\nvoid main() {\n" + "    tbs_subLevelClipMain();\n" + "    gl_ClipDistance[1] = dot(gl_Position, " + UNIFORM + ");\n" + "}\n")
    }

    @JvmStatic
    fun patchGeometry(src: String?): String? {
        if (!patchable(src)) return src
        if (!EMIT_VERTEX.matcher(src).find()) return src
        val replaced = EMIT_VERTEX.matcher(src).replaceAll("tbs_subLevelClipEmit()")
        val header =
            ("uniform vec4 " + UNIFORM + ";\n" + "#define " + MARKER + "\n" + "void tbs_subLevelClipEmit() {\n" + "    gl_ClipDistance[1] = dot(gl_Position, " + UNIFORM + ");\n" + "    EmitVertex();\n" + "}\n")
        return insertAfterHeader(replaced, header)
    }

    private fun patchable(src: String?): Boolean {
        if (src == null || src.contains(MARKER)) return false

        val v = VERSION.matcher(src)

        return v.find() && v.group(1).toInt() >= 130
    }

    private fun insertAfterHeader(src: String, text: String): String {
        var text = text
        var insertAt = 0
        val firstCode = firstNonDirectiveOffset(src)
        val m = HEADER_DIRECTIVE.matcher(src)

        while (m.find()) {
            if (m.start() > firstCode) break
            insertAt = m.end()
        }

        if (insertAt == 0) return text + src
        if (insertAt < src.length && src.get(insertAt) == '\r') insertAt++
        if (insertAt < src.length && src.get(insertAt) == '\n') insertAt++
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
