package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.KeyMapping
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly

/** Created together with the game options, which is before mods are loaded, so nothing else belongs in here. */
@SideOnly(Side.CLIENT)
object PortalKeys {
    @JvmField
    val RESET_GUN = KeyMapping("key.brokenportals.reset_portal_gun", InputConstants.KEY_R, "key.categories.gameplay")
}
