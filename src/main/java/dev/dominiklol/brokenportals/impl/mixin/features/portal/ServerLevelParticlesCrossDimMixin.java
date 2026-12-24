package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender;
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(ServerLevel.class)
public abstract class ServerLevelParticlesCrossDimMixin {
    @Inject(
        method = "sendParticles(Lnet/minecraft/core/particles/ParticleOptions;DDDIDDDD)I",
        at = @At("HEAD")
    )
    private <T extends ParticleOptions> void bp$crossDimParticles(
        T type, double x, double y, double z, int count, double dx, double dy, double dz, double speed,
        CallbackInfoReturnable<Integer> cir
    ) {
        ServerLevel level = (ServerLevel) (Object) this;
        List<ServerPlayer> viewers = CrossDimSender.crossViewersAt(level, x, z);
        if (viewers.isEmpty()) return;
        ClientboundLevelParticlesPacket packet = new ClientboundLevelParticlesPacket(
            type, false, x, y, z, (float) dx, (float) dy, (float) dz, (float) speed, count
        );
        for (ServerPlayer p : viewers) CrossDimPackets.sendWrapped(p, level.dimension(), packet);
    }
}
