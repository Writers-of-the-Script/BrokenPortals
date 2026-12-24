package dev.dominiklol.brokenportals.impl.mixin.compat.sable.crossdim;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelTrackingSystem;
import foundry.veil.api.network.VeilPacketManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import dev.dominiklol.brokenportals.impl.compat.sable.SableDimRoutes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SubLevelTrackingSystem.class, remap = false)
public abstract class SubLevelTrackingSystemDimRouteMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lfoundry/veil/api/network/VeilPacketManager;player(Lnet/minecraft/server/level/ServerPlayer;)Lfoundry/veil/api/network/VeilPacketManager$PacketSink;"),
        require = 0
    )
    private VeilPacketManager.PacketSink bp$routeRemoval(ServerPlayer player, Operation<VeilPacketManager.PacketSink> original) {
        return SableDimRoutes.player(this.level, player);
    }

    @Inject(method = "serverWidePlayerSink", at = @At("HEAD"), cancellable = true, require = 0)
    private void bp$routeServerWide(ServerSubLevel serverSubLevel, CallbackInfoReturnable<VeilPacketManager.PacketSink> cir) {
        cir.setReturnValue(SableDimRoutes.serverWide(this.level, serverSubLevel));
    }
}
