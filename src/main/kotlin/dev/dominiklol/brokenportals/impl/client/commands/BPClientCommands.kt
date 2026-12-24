package dev.dominiklol.brokenportals.impl.client.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.BoolArgumentType
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisCompat
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRendererStage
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

                add ("gpuProfile [bool]", BoolArgumentType.bool()) {
                    PortalRenderer.profilePortalGpu = BoolArgumentType.getBool(it, "bool")
                    0
                }
            }
        }
    }
}