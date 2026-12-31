package dev.dominiklol.brokenportals.impl.registry

import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.network.*
import dev.dominiklol.brokenportals.impl.network.builder.PortalBuildPacket
import dev.dominiklol.brokenportals.impl.network.builder.PortalBuilderModePacket
import dev.dominiklol.brokenportals.impl.network.builder.ActionBuilderModePacket
import dev.dominiklol.brokenportals.impl.network.action.ActionApplyPacket
import dev.dominiklol.brokenportals.impl.network.action.ActionRequestPacket
import dev.dominiklol.brokenportals.impl.network.action.ActionResetPacket
import dev.dominiklol.brokenportals.impl.network.action.ActionSoundPacket
import dev.dominiklol.brokenportals.impl.network.action.ActionStatePacket
import dev.dominiklol.brokenportals.impl.network.crossdim.DimClosePacket
import dev.dominiklol.brokenportals.impl.network.crossdim.DimOpenPacket
import dev.dominiklol.brokenportals.impl.network.crossdim.DimPacketPacket
import dev.dominiklol.brokenportals.impl.network.crossdim.DimSwitchedPacket
import dev.dominiklol.brokenportals.impl.network.editor.PortalEditorApplyPacket
import dev.dominiklol.brokenportals.impl.network.editor.PortalEditorDestroyPacket
import dev.dominiklol.brokenportals.impl.network.editor.PortalEditorRequestPacket
import dev.dominiklol.brokenportals.impl.network.editor.PortalEditorStatePacket
import dev.dominiklol.brokenportals.impl.network.interact.PortalActionPacket
import net.thebrokenscript.brokencore.api.network.PacketInitializer

@ForceRuntimeInit
object BPPackets : PacketInitializer() {
    @JvmField
    val PORTAL_MASK_PACKET = register(PortalMaskPacket())

    @JvmField
    val PORTAL_TELEPORT_PACKET = register(PortalTeleportPacket())

    @JvmField
    val PORTAL_SNAP_PACKET = register(PortalSnapPacket())

    @JvmField
    val PORTAL_PLAYER_SNAP_PACKET = register(PortalPlayerSnapPacket())

    @JvmField
    val PORTAL_ROUTE_PACKET = register(PortalRoutePacket())

    @JvmField
    val PORTAL_REJECT_PACKET = register(PortalRejectPacket())

    @JvmField
    val DIM_OPEN_PACKET = register(DimOpenPacket())

    @JvmField
    val DIM_PACKET_PACKET = register(DimPacketPacket())

    @JvmField
    val DIM_CLOSE_PACKET = register(DimClosePacket())

    @JvmField
    val DIM_SWITCHED_PACKET = register(DimSwitchedPacket())

    @JvmField
    val PORTAL_ACTION_PACKET = register(PortalActionPacket())

    @JvmField
    val PORTAL_EDITOR_REQUEST_PACKET = register(PortalEditorRequestPacket())

    @JvmField
    val PORTAL_EDITOR_APPLY_PACKET = register(PortalEditorApplyPacket())

    @JvmField
    val PORTAL_EDITOR_STATE_PACKET = register(PortalEditorStatePacket())

    @JvmField
    val PORTAL_EDITOR_DESTROY_PACKET = register(PortalEditorDestroyPacket())

    @JvmField
    val PORTAL_GUN_FIRE_PACKET = register(PortalGunFirePacket())

    @JvmField
    val PORTAL_VIEWING_PACKET = register(PortalViewingPacket())

    @JvmField
    val ACTION_REQUEST_PACKET = register(ActionRequestPacket())

    @JvmField
    val ACTION_RESET_PACKET = register(ActionResetPacket())

    @JvmField
    val ACTION_APPLY_PACKET = register(ActionApplyPacket())

    @JvmField
    val ACTION_STATE_PACKET = register(ActionStatePacket())

    @JvmField
    val ACTION_SOUND_PACKET = register(ActionSoundPacket())

    @JvmField
    val PORTAL_BUILDER_MODE_PACKET = register(PortalBuilderModePacket())

    @JvmField
    val PORTAL_BUILD_PACKET = register(PortalBuildPacket())

    @JvmField
    val ACTION_BUILDER_MODE_PACKET = register(ActionBuilderModePacket())
}