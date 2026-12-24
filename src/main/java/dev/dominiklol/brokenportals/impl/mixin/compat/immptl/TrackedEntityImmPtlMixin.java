package dev.dominiklol.brokenportals.impl.mixin.compat.immptl;

import com.bawnorton.mixinsquared.TargetHandler;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import dev.dominiklol.brokenportals.impl.far.FarChunkSender;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Set;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity", priority = 1500)
public abstract class TrackedEntityImmPtlMixin {
    @Shadow @Final Entity entity;
    @Shadow @Final ServerEntity serverEntity;
    @Shadow @Final
    private Set<ServerPlayerConnection> seenBy;

    @TargetHandler(
        mixin = "qouteall.imm_ptl.core.mixin.common.entity_sync.MixinTrackedEntity",
        name = "watches"
    )
    @ModifyReturnValue(
        method = "@MixinSquared:Handler",
        at = @At("RETURN")
    )
    private static boolean bp$keepFarWatched(
        boolean original,
        Entity entity,
        Map<?, ?> watchRec,
        int effectiveRange,
        ServerPlayer player
    ) {
        if (original) {
            return true;
        }
        if (entity == player) {
            return false;
        }
        ChunkPos c = entity.chunkPosition();
        return entity.broadcastToPlayer(player) && FarChunkSender.isFarSent(player, c.x, c.z);
    }

    @TargetHandler(
        mixin = "qouteall.imm_ptl.core.mixin.common.entity_sync.MixinTrackedEntity",
        name = "ip_updateEntityTrackingStatus"
    )
    @Inject(
        method = "@MixinSquared:Handler",
        at = @At("TAIL")
    )
    private void bp$addFarPlayers(CallbackInfo ci) {
        if (!(this.entity.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        ChunkPos c = this.entity.chunkPosition();
        for (ServerPlayer player : serverLevel.players()) {
            if (player == this.entity || this.seenBy.contains(player.connection)) {
                continue;
            }
            if (this.entity.broadcastToPlayer(player) && FarChunkSender.isFarSent(player, c.x, c.z)) {
                if (this.seenBy.add(player.connection)) {
                    this.serverEntity.addPairing(player);
                }
            }
        }
    }
}