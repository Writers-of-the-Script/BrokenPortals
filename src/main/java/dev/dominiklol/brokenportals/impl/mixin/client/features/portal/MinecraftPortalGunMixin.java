package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import dev.dominiklol.brokenportals.impl.client.handling.PortalGunClient;
import dev.dominiklol.brokenportals.impl.gun.PortalGun;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class MinecraftPortalGunMixin {
    @Shadow @Nullable public LocalPlayer player;

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void bp$fireBlack(CallbackInfoReturnable<Boolean> cir) {
        if (PortalGunClient.fire(this.player, PortalGun.BLACK)) cir.setReturnValue(false);
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void bp$fireRed(CallbackInfo ci) {
        if (PortalGunClient.fire(this.player, PortalGun.RED)) ci.cancel();
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void bp$noMining(boolean leftClick, CallbackInfo ci) {
        if (PortalGunClient.holding(this.player)) ci.cancel();
    }
}

