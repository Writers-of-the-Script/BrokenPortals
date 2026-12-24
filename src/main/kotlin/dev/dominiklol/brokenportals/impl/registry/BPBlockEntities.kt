package dev.dominiklol.brokenportals.impl.registry

import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.client.block.PortalControllerBER
import dev.dominiklol.brokenportals.impl.client.block.PortalActionBER
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity

@ForceRuntimeInit
object BPBlockEntities {
    @JvmField
    val PORTAL_CONTROLLER = BPReg.blockEntity("portal_controller", ::PortalControllerBlockEntity) {
        validBlocks += BPBlocks.PORTAL_CONTROLLER
        renderer = { { _ -> PortalControllerBER() } }
    }

    @JvmField
    val PORTAL_ACTION = BPReg.blockEntity("portal_action", ::PortalActionBlockEntity) {
        validBlocks += BPBlocks.PORTAL_ACTION
        renderer = { { _ -> PortalActionBER() } }
    }
}