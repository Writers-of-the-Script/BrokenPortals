package dev.dominiklol.brokenportals.impl.compat.sable

import foundry.veil.api.client.render.shader.processor.ShaderPreProcessor
import foundry.veil.platform.VeilEventPlatform
import io.github.ocelot.glslprocessor.api.GlslParser
import io.github.ocelot.glslprocessor.api.GlslSyntaxException
import io.github.ocelot.glslprocessor.api.node.GlslTree
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelClipShaderPatch.patchVertexBody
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

        val before = tree.toSourceString()
        val after = patchVertexBody(before)

        if (after == before) return

        try {
            val patched = GlslParser.parse(after)

            tree.body.clear()
            tree.body.addAll(patched.body)

            if (PATCHED.add(name.toString())) LOG.debug("Added the sub-level clip plane to {}", name)

            if (PATCHED.size == 1) LOG.info(
                "Adding the sub-level clip plane to Veil-compiled core shaders (first: {})",
                name
            )
        } catch (e: GlslSyntaxException) {
            if (FAILED.add(name.toString())) LOG.warn("Couldn't add the sub-level clip plane to {}", name, e)
        } catch (e: RuntimeException) {
            if (FAILED.add(name.toString())) LOG.warn("Couldn't add the sub-level clip plane to {}", name, e)
        }
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger("Portal/SubLevelClip")
        private val INSTANCE = SubLevelClipVeil()
        private val FAILED: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val PATCHED: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private var registered = false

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
