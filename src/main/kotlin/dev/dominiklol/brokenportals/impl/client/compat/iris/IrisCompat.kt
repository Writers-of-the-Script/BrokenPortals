package dev.dominiklol.brokenportals.impl.client.compat.iris

import net.minecraft.client.renderer.LevelRenderer
import net.thebrokenscript.brokencore.api.platform.PlatformUtil

// Main Iris compat object, controls the parameters for rendering

object IrisCompat {
    @JvmField
    var enabled = true

    @JvmField
    var maxDepthWithShaders = 12

    @JvmField
    var maxFramesPerView = 4

    @JvmField
    var realRecursionDepth = 2

    @JvmField
    var shadowReuseFromDepth = 1

    @JvmField
    var shadowReuseDistance = 48f

    @JvmField
    var shadowMaxAge = 0

    @JvmField
    var shadowCasterReach = 96f

    @JvmField
    var cullToPortalRect = true

    @JvmField
    var shadowWideCulling = true

    @JvmField
    var shadowReuseWithVoxels = false

    @JvmField
    var portalShadows = true

    @JvmField
    var portalShadowDistance = 160f

    @JvmField
    var portalShadowMargin = 0.5f

    @JvmField
    var portalPlaceholders = true

    @JvmField
    var scissorPortalPasses = true

    @JvmField
    var scissorPortalGeometry = true

    @JvmField
    var passScissorMargin = 64

    @JvmField var debugPlaceholderDepth = false

    const val PLANE_FOG_OFF = 0
    const val PLANE_FOG_FADE = 1
    const val PLANE_FOG_COLOR = 2

    @JvmField
    var planeFogMode = PLANE_FOG_FADE

    @JvmField
    var planeFogStart = 0.6f

    @JvmField
    var planeFogEnd = 0.95f

    @JvmField
    var planeFogDistance = 0f

    @JvmField
    var cullFromDepth = 2

    @JvmField
    var cullDistance = 96f

    @JvmStatic
    fun cullDistanceFor(depth: Int): Float = if (cullFromDepth in 1..depth && cullDistance > 0f) cullDistance else 0f

    private val irisLoaded: Boolean by lazy {
        PlatformUtil.isModLoadedEarly("iris") || try {
            Class.forName("net.irisshaders.iris.api.v0.IrisApi", false, IrisCompat::class.java.classLoader)
            true
        } catch (_: ClassNotFoundException) {
            false
        }
    }

    @JvmStatic
    fun shaderPackActive(): Boolean {
        return enabled && irisLoaded && IrisApiAccess.packInUse()
    }

    @JvmStatic
    inline fun withLevelPipeline(lr: LevelRenderer, block: () -> Unit): Boolean {
        if (!isIrisLoaded()) {
            block()
            return true
        }
        val token = IrisLevelPipeline.attach(lr)
        if (token == IrisLevelPipeline.UNAVAILABLE) return false
        try {
            block()
        } finally {
            IrisLevelPipeline.detach(lr, token)
        }
        return true
    }

    @PublishedApi
    internal fun isIrisLoaded(): Boolean = irisLoaded

    @JvmStatic
    fun renderingShadowPass(): Boolean = irisLoaded && IrisApiAccess.shadowPass()
}
