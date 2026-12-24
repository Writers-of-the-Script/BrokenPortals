package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import net.minecraft.world.entity.Entity;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dominiklol.brokenportals.impl.server.PortalPassHistory;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import dev.dominiklol.brokenportals.impl.server.PortalTeleport;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ServerGamePacketListenerImpl.class)
public class ServerGamePacketListenerImplFixMixin {
    @Shadow
    public ServerPlayer player;

    @ModifyReturnValue(method = "noBlocksAround", at = @At("RETURN"))
    private boolean bp$checkPortalSupport(boolean empty, Entity entity) {
        return empty && !(entity instanceof ServerPlayer p && PortalCollision.supportedAcrossPortal(p));
    }

    @WrapMethod(method = "handleMovePlayer")
    private void bp$recordPortalMove(ServerboundMovePlayerPacket packet, Operation<Void> original) {
        ServerLevel level = this.player.serverLevel();

        if (!level.getServer().isSameThread()) {
            original.call(packet);
            return;
        }

        Vec3 from = this.player.getEyePosition();
        original.call(packet);
        if (packet.hasPosition()) PortalPassHistory.recordMove(this.player, level, from);
    }

    @ModifyVariable(method = "handleMovePlayer", at = @At(value = "STORE"), ordinal = 10)
    private double ptl$fixDoubleTp(double d10) {
        if (PortalTeleport.recentlyTeleported(this.player, 20)) return 0.0;

        return d10;
    }
}
