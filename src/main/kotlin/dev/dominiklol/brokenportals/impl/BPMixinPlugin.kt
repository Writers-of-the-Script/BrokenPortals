package dev.dominiklol.brokenportals.impl

import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.objectweb.asm.tree.ClassNode
import org.spongepowered.asm.mixin.MixinEnvironment
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin
import org.spongepowered.asm.mixin.extensibility.IMixinInfo
import org.spongepowered.asm.service.MixinService

class BPMixinPlugin : IMixinConfigPlugin {
    override fun onLoad(mixinPackage: String) {}
    override fun getRefMapperConfig(): String? = null

    private val isServer by lazy {
        MixinEnvironment.getCurrentEnvironment().side == MixinEnvironment.Side.SERVER
    }

    val hasIMMPTL by lazy {
        PlatformUtil.isModLoadedEarly("imm_ptl_core") ||
            PlatformUtil.isModLoadedEarly("immersive_portals") ||
            PlatformUtil.isModLoadedEarly("immersive_portals_core")
    }

    override fun shouldApplyMixin(targetClassName: String, mixinClassName: String): Boolean {
        if (isServer && isClientOnly(mixinClassName)) return false

        if (mixinClassName.contains("compat.entityculling.")) {
            return PlatformUtil.isModLoadedEarly("entityculling")
        }

        if (mixinClassName.contains("compat.distanthorizons")) {
            return PlatformUtil.isModLoadedEarly("distanthorizons")
        }

        if (mixinClassName.contains("compat.sodiumextras")) {
            return PlatformUtil.isModLoadedEarly("sodiumextras")
        }

        if (mixinClassName.contains("compat.sodium")) {
            return PlatformUtil.isModLoadedEarly("sodium")
        }

        if (mixinClassName.contains("compat.iris")) {
            return PlatformUtil.isModLoadedEarly("iris")
        }

        if (mixinClassName.contains("compat.simulated")) {
            return PlatformUtil.isModLoadedEarly("simulated")
        }

        if (mixinClassName.contains("compat.xaero.minimap")) {
            return PlatformUtil.isModLoadedEarly("xaerominimap")
        }

        if (mixinClassName.contains("compat.xaero.worldmap")) {
            return PlatformUtil.isModLoadedEarly("xaeroworldmap")
        }

        if (mixinClassName.contains("compat.journeymap")) {
            return PlatformUtil.isModLoadedEarly("journeymap")
        }

        if (mixinClassName.contains("compat.voicechat")) {
            return PlatformUtil.isModLoadedEarly("voicechat")
        }

        if (mixinClassName.contains("features.waystones")) {
            return PlatformUtil.isModLoadedEarly("waystones")
        }

        if (mixinClassName.contains("compat.nomansland")) {
            return PlatformUtil.isModLoadedEarly("nomansland")
        }

        if (mixinClassName.contains("compat.modernfix")) {
            return PlatformUtil.isModLoadedEarly("modernfix")
        }

        if (mixinClassName.contains("compat.scannable_unofficial")) {
            return PlatformUtil.isModLoadedEarly("scannable_unofficial")
        }

        if (mixinClassName.contains("compat.scannable")) {
            return PlatformUtil.isModLoadedEarly("scannable")
        }

        if (mixinClassName.contains("compat.securitycraft")) {
            return PlatformUtil.isModLoadedEarly("securitycraft")
        }

        if (mixinClassName.contains("compat.confluence")) {
            return PlatformUtil.isModLoadedEarly("confluence_magic_lib")
        }

        if (mixinClassName.endsWith(".LevelRendererCrossDimShipMixin")) {
            return PlatformUtil.isModLoadedEarly("sable") && !PlatformUtil.isModLoadedEarly("sodium")
        }
        if (mixinClassName.endsWith(".SodiumCrossDimShipMixin")) {
            return PlatformUtil.isModLoadedEarly("sable") && PlatformUtil.isModLoadedEarly("sodium")
        }

        if (mixinClassName.contains("compat.sable")) {
            return PlatformUtil.isModLoadedEarly("sable")
        }

        if (mixinClassName.contains("compat.flywheel")) {
            return PlatformUtil.isModLoadedEarly("flywheel")
        }

        if (mixinClassName.contains("compat.lithium")) {
            return PlatformUtil.isModLoadedEarly("lithium")
        }

        if (mixinClassName.contains("compat.immptl")) {
            return hasIMMPTL
        }

        if (mixinClassName.endsWith(".TrackedEntityFarMixin")) {
            return !hasIMMPTL
        }

        if (mixinClassName.contains("compat.moonlight.")) {
            return PlatformUtil.isModLoadedEarly("moonlight")
        }

        return true
    }

    private fun isClientOnly(mixinClassName: String): Boolean {
        return mixinClassName.contains(".mixin.client.") || try {
            val node = MixinService.getService().bytecodeProvider.getClassNode(mixinClassName)
            node.invisibleAnnotations.orEmpty().any { it.desc == CLIENT_ONLY } ||
                    node.visibleAnnotations.orEmpty().any { it.desc == CLIENT_ONLY }
        } catch (_: Exception) {
            false
        }
    }

    override fun acceptTargets(myTargets: Set<String>, otherTargets: Set<String>) {}
    override fun getMixins(): List<String>? = null

    override fun preApply(
        targetClassName: String, targetClass: ClassNode, mixinClassName: String, mixinInfo: IMixinInfo
    ) {
    }

    override fun postApply(
        targetClassName: String, targetClass: ClassNode, mixinClassName: String, mixinInfo: IMixinInfo
    ) {
    }

    private companion object {
        const val CLIENT_ONLY = "Ldev/dominiklol/brokenportals/impl/ClientMixin;"
    }
}
