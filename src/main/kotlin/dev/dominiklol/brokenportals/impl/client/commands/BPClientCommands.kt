package dev.dominiklol.brokenportals.impl.client.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import dev.dominiklol.brokenportals.impl.client.compat.immptl.ImmPtlViews
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisCompat
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRendererStage
import dev.dominiklol.brokenportals.impl.client.renderer.trace.PortalTracer
import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import net.minecraft.commands.SharedSuggestionProvider
import net.thebrokenscript.brokencore.api.commands.CommandDSL
import net.thebrokenscript.brokencore.api.commands.arguments.EnumArgument

object BPClientCommands {
    fun <S : SharedSuggestionProvider> register(dispatcher: CommandDispatcher<S>) {
        CommandDSL(dispatcher) {
            group("bpclient") {
                add("stage [stage]", EnumArgument.enumArgument(PortalRendererStage::class.java)) {
                    PortalRenderer.debugStage = it.getArgument("stage", PortalRendererStage::class.java).id
                    0
                }

                add("debugSkips [bool]", BoolArgumentType.bool()) {
                    PortalRenderer.debugSkips = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add("gpuOcclusion [bool]", BoolArgumentType.bool()) {
                    PortalRenderer.occlusionCheck = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add("immPtlDepth [depth]", IntegerArgumentType.integer(0, 3)) {
                    ImmPtlViews.maxDepth = IntegerArgumentType.getInteger(it, "depth")
                    0
                }

                add("renderDistance [chunks]", IntegerArgumentType.integer(0, 64)) {
                    PortalTerrain.maxChunks = IntegerArgumentType.getInteger(it, "chunks")
                    0
                }

                add("clipCaps [bool]", BoolArgumentType.bool()) {
                    PortalRenderer.clipCaps = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add("irisShadows [bool]", BoolArgumentType.bool()) {
                    IrisCompat.portalShadows = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add("portalPlaceholders [bool]", BoolArgumentType.bool()) {
                    IrisCompat.portalPlaceholders = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add("deepRecursion [bool]", BoolArgumentType.bool()) {
                    PortalTracer.enabled = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add("deepRecursionObjects [bool]", BoolArgumentType.bool()) {
                    PortalTracer.objects = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add("deepRecursionShaders [bool]", BoolArgumentType.bool()) {
                    PortalTracer.withShaderPacks = BoolArgumentType.getBool(it, "bool")
                    0
                }

                add ("gpuProfile [bool]", BoolArgumentType.bool()) {
                    PortalRenderer.profilePortalGpu = BoolArgumentType.getBool(it, "bool")
                    0
                }
            }
        }
    }
}