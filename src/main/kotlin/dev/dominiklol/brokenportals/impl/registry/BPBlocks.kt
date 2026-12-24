package dev.dominiklol.brokenportals.impl.registry

import net.thebrokenscript.brokencore.api.dsl.noSound
import net.thebrokenscript.brokencore.api.dsl.nonConductive
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.block.PortalActionBlock
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlock
import dev.dominiklol.brokenportals.impl.block.PortalExtenderBlock

@ForceRuntimeInit
object BPBlocks {
    @JvmField
    val PORTAL_CONTROLLER = BPReg.block("portal_controller", ::PortalControllerBlock) {
        props {
            noSound()
            noCollission()
            noOcclusion()
            nonConductive()
            forceSolidOn()
            strength(-1f, 3600000f)
        }

        model {
            models().cubeAll(name(block) + "_debug", blockTexture(block))
            simpleBlock(block, models().getBuilder(name(block)).texture("particle", blockTexture(block)))
        }

        noLoot()

        item {
            lang = this@block.lang

            model {
                withExistingParent(item, key(block).withSuffix("_debug").withPrefix("block/"))
            }
        }
    }

    @JvmField
    val PORTAL_ACTION = BPReg.block("portal_action", ::PortalActionBlock) {
        props {
            noSound()
            noCollission()
            noOcclusion()
            nonConductive()
            forceSolidOn()
            strength(-1f, 3600000f)
        }

        model {
            models().cubeAll(name(block) + "_debug", blockTexture(block))
            simpleBlock(block, models().getBuilder(name(block)).texture("particle", blockTexture(block)))
        }

        noLoot()

        item {
            lang = this@block.lang

            model {
                withExistingParent(item, key(block).withSuffix("_debug").withPrefix("block/"))
            }
        }
    }

    @Deprecated("Legacy world compatibility; use fixed-size portals")
    @JvmField
    val PORTAL_EXTENDER = BPReg.block("portal_extender", ::PortalExtenderBlock) {
        lang = "Portal Extender (Legacy)"
        props {
            noSound()
            noCollission()
            noOcclusion()
            nonConductive()
            forceSolidOn()
            strength(-1f, 3600000f)
        }

        model {
            models().cubeAll(name(block) + "_debug", blockTexture(block))
            simpleBlock(block, models().getBuilder(name(block)).texture("particle", blockTexture(block)))
        }

        noLoot()

        item {
            lang = this@block.lang

            model {
                withExistingParent(item, key(block).withSuffix("_debug").withPrefix("block/"))
            }
        }
    }
}