package dev.dominiklol.brokenportals.impl.client.model.geo.item

import dev.dominiklol.brokenportals.impl.PortalsMod
import net.thebrokenscript.brokencore.api.entity.base.BasicGeoModel
import software.bernie.geckolib.animatable.GeoAnimatable

class PortalGunModel<T : GeoAnimatable> : BasicGeoModel<T>() {
    override val modelPath = PortalsMod.id("geo/items/portal_gun.geo.json")
    override val texturePath = PortalsMod.id("textures/item/portal_gun.png")
    override val animationPath = PortalsMod.id("animations/item/portal_gun.animation.json")
}