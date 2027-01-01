
package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import dev.dominiklol.brokenportals.impl.phys.PortalFling;
import dev.dominiklol.brokenportals.impl.registry.BPPackets;
import dev.dominiklol.brokenportals.impl.client.handling.PortalMoveGuard;
import dev.dominiklol.brokenportals.impl.server.PortalTeleport;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.thebrokenscript.brokencore.api.network.PacketSender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
public abstract class LocalPlayerPortalFlingMixin implements PortalTeleport.ClientPositionSync {
    @Shadow private double xLast;
    @Shadow private double yLast1;
    @Shadow private double zLast;

    @Unique private Vec3 bp$moveStart;
    @Unique private Level bp$moveLevel;

    @ModifyReturnValue(method = "suffocatesAt", at = @At("RETURN"))
    private boolean bp$ignoreCutBlocks(boolean suffocates, BlockPos pos) {
        //noinspection ConstantValue
        return suffocates && PortalCollision.stuckInColumn((LocalPlayer) (Object) this, pos);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void bp$beginPortalMove(CallbackInfo ci) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        PortalTeleport.beforeClientMove(player);
        bp$moveStart = player.getEyePosition();
        bp$moveLevel = player.level();
    }

    @Inject(method = "sendPosition", at = @At("HEAD"))
    private void bp$keepPositionValid(CallbackInfo ci) {
        PortalMoveGuard.beforeSending((LocalPlayer) (Object) this);
    }

    @Inject(method = "sendPosition", at = @At("TAIL"))
    private void bp$crossAfterSendingPosition(CallbackInfo ci) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        Vec3 from = bp$moveStart;
        bp$moveStart = null;
        if (from == null || player.level() != bp$moveLevel) return;
        PortalTeleport.clientMove(player, from, request -> {
            PacketSender.INSTANCE.sendToServer(BPPackets.PORTAL_TELEPORT_PACKET.of(request));
            bp$trackPosition(player);
            return kotlin.Unit.INSTANCE;
        });
    }

    @Override
    public void bp$sendPortalStopPosition() {
        LocalPlayer player = (LocalPlayer) (Object) this;
        PortalMoveGuard.beforeSending(player);
        player.connection.send(new ServerboundMovePlayerPacket.Pos(player.getX(), player.getY(), player.getZ(), player.onGround()));
        bp$trackPosition(player);
    }

    @Unique
    private void bp$trackPosition(LocalPlayer player) {
        xLast = player.getX();
        yLast1 = player.getY();
        zLast = player.getZ();
    }

    @Inject(method = "aiStep", at = @At("TAIL"))
    private void bp$portalFling(CallbackInfo ci) {
        PortalFling.tick((LocalPlayer) (Object) this);
    }
}
