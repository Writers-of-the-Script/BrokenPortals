package dev.dominiklol.brokenportals.impl.client.handling

import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import dev.dominiklol.brokenportals.impl.gun.PortalGun
import dev.dominiklol.brokenportals.impl.item.PortalGunItem
import dev.dominiklol.brokenportals.impl.gun.PortalGunFire
import dev.dominiklol.brokenportals.impl.registry.BPPackets

@SideOnly(Side.CLIENT)
object PortalGunClient {
    @JvmStatic
    fun holding(player: LocalPlayer?): Boolean = player?.mainHandItem?.item is PortalGunItem

    @JvmStatic
    fun fire(player: LocalPlayer?, color: Int): Boolean {
        if (player == null || !holding(player) || player.isSpectator) return false
        val item = player.mainHandItem.item
        if (!player.cooldowns.isOnCooldown(item)) {
            player.cooldowns.addCooldown(item, PortalGun.COOLDOWN_TICKS)
            player.swing(InteractionHand.MAIN_HAND)
            PacketSender.sendToServer(BPPackets.PORTAL_GUN_FIRE_PACKET.of(PortalGunFire(color)))
        }
        return true
    }
}
