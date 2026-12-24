package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import dev.dominiklol.brokenportals.impl.interact.PortalInteractServer;
import dev.dominiklol.brokenportals.impl.interact.PortalMenus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class PlayerPortalReachMixin {
    @WrapOperation(
        method = "canFallAtLeast(DDF)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z"
        )
    )
    private boolean bp$checkPortalLedge(Level level, Entity entity, AABB feet, Operation<Boolean> original) {
        if (!original.call(level, entity, feet)) return false;
        return !PortalCollision.hasPortalSupport((Player) (Object) this, feet);
    }

    @Inject(method = "canInteractWithBlock", at = @At("HEAD"), cancellable = true)
    private void bp$portalBlockReach(BlockPos pos, double distance, CallbackInfoReturnable<Boolean> cir) {
        if (PortalInteractServer.isVirtual()) return;
        Player self = (Player) (Object) this;
        Vec3 eye = PortalMenus.virtualEye(self);
        if (eye != null) cir.setReturnValue(PortalMenus.canInteractWithBlock(self, eye, pos, distance));
    }

    @Inject(method = "canInteractWithEntity(Lnet/minecraft/world/phys/AABB;D)Z", at = @At("HEAD"), cancellable = true)
    private void bp$portalEntityReach(AABB box, double distance, CallbackInfoReturnable<Boolean> cir) {
        if (PortalInteractServer.isVirtual()) return;
        Player self = (Player) (Object) this;
        Vec3 eye = PortalMenus.virtualEye(self);
        if (eye != null) cir.setReturnValue(PortalMenus.canInteractWithEntity(self, eye, box, distance));
    }
}

