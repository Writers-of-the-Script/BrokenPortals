package dev.dominiklol.brokenportals.impl.client.compat.iris

import com.mojang.logging.LogUtils
import net.irisshaders.iris.Iris
import net.irisshaders.iris.pipeline.WorldRenderingPhase
import net.irisshaders.iris.pipeline.WorldRenderingPipeline
import net.irisshaders.iris.vertices.ImmediateState
import net.minecraft.client.renderer.LevelRenderer
import java.lang.reflect.Field
import java.lang.reflect.Modifier

@PublishedApi
internal object IrisLevelPipeline {
    private val LOGGER = LogUtils.getLogger()

    const val UNTOUCHED = 0
    const val ATTACHED = 1
    const val UNAVAILABLE = 2

    private val field: Field? by lazy {
        val found = LevelRenderer::class.java.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && WorldRenderingPipeline::class.java.isAssignableFrom(it.type)
        }
        if (found.size != 1) {
            LOGGER.warn("[portal] expected one Iris pipeline field on LevelRenderer, found {}: {}", found.size, found.map { it.name })
        }
        found.firstOrNull()?.apply { isAccessible = true }
    }

    @JvmStatic
    fun attach(lr: LevelRenderer): Int {
        val f = field ?: return UNTOUCHED
        if (f.get(lr) != null) return UNTOUCHED
        val pipeline = Iris.getPipelineManager().pipelineNullable ?: return UNAVAILABLE
        f.set(lr, pipeline)
        return ATTACHED
    }

    fun <T> immediate(block: () -> T): T {
        val pipeline = checkNotNull(Iris.getPipelineManager().pipelineNullable)
        val phase = pipeline.phase
        val bypass = ImmediateState.bypass
        val extension = ImmediateState.skipExtension.get()
        ImmediateState.bypass = true
        ImmediateState.skipExtension.set(true)
        try {
            pipeline.phase = WorldRenderingPhase.NONE
            return block()
        } finally {
            try {
                pipeline.phase = phase
            }
            finally {
                ImmediateState.skipExtension.set(extension)
                ImmediateState.bypass = bypass
            }
        }
    }

    @JvmStatic
    fun detach(lr: LevelRenderer, token: Int) {
        if (token == ATTACHED) field?.set(lr, null)
    }
}