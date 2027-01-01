package dev.dominiklol.brokenportals.impl.compat.sable

import foundry.veil.api.client.render.shader.processor.ShaderPreProcessor
import foundry.veil.platform.VeilEventPlatform
import io.github.ocelot.glslprocessor.api.GlslInjectionPoint
import io.github.ocelot.glslprocessor.api.GlslParser
import io.github.ocelot.glslprocessor.api.GlslSyntaxException
import io.github.ocelot.glslprocessor.api.node.GlslTree
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelClipShaderPatch.patchVertexBody
import net.minecraft.resources.ResourceLocation
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

class SubLevelClipVeil private constructor() : ShaderPreProcessor {
    override fun modify(ctx: ShaderPreProcessor.Context, tree: GlslTree) {
        if (!ctx.isVertex) return

        val name = ctx.name() ?: return
        val core = name.path.startsWith("shaders/core/")
        val sableDerived = "sable" == name.namespace

        if (!core && !sableDerived) return

        val version = tree.versionStatement

        if (version != null && version.version < 130) return

        if (appendToMain(tree)) {
            markPatched(name)
            return
        }

        val before = tree.toSourceString()
        val after = patchVertexBody(before)

        if (after == before) return

        try {
            val patched = GlslParser.parse(after)

            tree.body.clear()
            tree.body.addAll(patched.body)

            markPatched(name)
        } catch (e: GlslSyntaxException) {
            if (FAILED.add(name.toString())) LOG.warn("Couldn't add the sub-level clip plane to {}", name, e)
        } catch (e: RuntimeException) {
            if (FAILED.add(name.toString())) LOG.warn("Couldn't add the sub-level clip plane to {}", name, e)
        }
    }

    private fun markPatched(name: ResourceLocation) {
        if (PATCHED.add(name.toString())) LOG.debug("Added the sub-level clip plane to {}", name)
        if (PATCHED.size == 1) LOG.info("Adding the sub-level clip plane to Veil-compiled core shaders (first: {})", name)
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger("Portal/SubLevelClip")
        private val INSTANCE = SubLevelClipVeil()
        private val FAILED: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val PATCHED: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val RETURN = Regex("""\breturn\b""")
        private var registered = false

        internal fun appendToMain(tree: GlslTree): Boolean {
            val main = tree.mainFunction().orElse(null) ?: return false
            val body = main.body ?: return false
            if (RETURN.containsMatchIn(main.toSourceString())) return false

            val uniform = GlslParser.parseExpression("uniform vec4 ${SubLevelClipShaderPatch.UNIFORM};")
            val clip = GlslParser.parseExpression("gl_ClipDistance[1] = dot(gl_Position, ${SubLevelClipShaderPatch.UNIFORM});")
            tree.body.add(GlslInjectionPoint.BEFORE_MAIN, uniform)
            body.add(clip)
            return true
        }

        fun init() {
            if (registered) return
            registered = true

            VeilEventPlatform.INSTANCE.onVeilAddShaderProcessors { _, registry ->
                registry.addPreprocessor(INSTANCE, false)
            }

            LOG.info("Registered the sub-level clip plane with Veil")
        }
    }
}
