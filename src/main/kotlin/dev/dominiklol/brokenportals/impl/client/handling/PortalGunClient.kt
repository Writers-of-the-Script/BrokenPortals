package dev.dominiklol.brokenportals.impl.client.handling

import net.minecraft.client.player.LocalPlayer
import net.thebrokenscript.brokencore.api.dsl.MC
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.gun.PortalGun
import dev.dominiklol.brokenportals.impl.item.PortalGunItem
import dev.dominiklol.brokenportals.impl.gun.PortalGunFire
import dev.dominiklol.brokenportals.impl.registry.BPPackets

@ForceRuntimeInit
@SideOnly(Side.CLIENT)
object PortalGunClient {
    init {
        PlatformUtil.onClientTickEnd { tick() }
    }

    private fun tick() {
        var pressed = false

        while (PortalKeys.RESET_GUN.consumeClick()) pressed = true

        if (pressed) send(MC.player, PortalGunFire.RESET)
    }

    @JvmStatic
    fun holding(player: LocalPlayer?): Boolean = player?.mainHandItem?.item is PortalGunItem

    @JvmStatic
    fun fire(player: LocalPlayer?, color: Int): Boolean = send(player, color)

    private fun send(player: LocalPlayer?, color: Int): Boolean {
        if (player == null || !holding(player) || player.isSpectator) return false
        val item = player.mainHandItem.item as PortalGunItem
        if (!player.cooldowns.isOnCooldown(item)) {
            player.cooldowns.addCooldown(item, PortalGun.COOLDOWN_TICKS)

            PacketSender.sendToServer(BPPackets.PORTAL_GUN_FIRE_PACKET.of(PortalGunFire(color)))
        }
        return true
    }
}
