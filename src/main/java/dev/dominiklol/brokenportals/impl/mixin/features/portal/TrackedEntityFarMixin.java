package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import dev.dominiklol.brokenportals.impl.far.FarChunkSender;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class TrackedEntityFarMixin {
    @Shadow
    @Final
    Entity entity;

    @ModifyVariable(method = "updatePlayer", at = @At("STORE"), ordinal = 0)
    private boolean bp$farVisible(boolean visible, ServerPlayer player) {
        if (visible) return true;
        ChunkPos c = this.entity.chunkPosition();
        return this.entity.broadcastToPlayer(player) && FarChunkSender.isFarSent(player, c.x, c.z);
    }
}
