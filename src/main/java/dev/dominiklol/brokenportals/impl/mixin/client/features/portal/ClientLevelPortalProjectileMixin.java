package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import dev.dominiklol.brokenportals.impl.client.handling.PortalEntityCrossing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public class ClientLevelPortalProjectileMixin {
    @Inject(method = "tickNonPassenger", at = @At("TAIL"))
    private void bp$predictPortalCrossing(Entity entity, CallbackInfo ci) {
        PortalEntityCrossing.afterClientTick(entity);
    }
}
