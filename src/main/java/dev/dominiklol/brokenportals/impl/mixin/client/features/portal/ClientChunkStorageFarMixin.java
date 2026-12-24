package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import dev.dominiklol.brokenportals.impl.client.far.FarChunkCacheExt;
import dev.dominiklol.brokenportals.impl.far.FarChunks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.client.multiplayer.ClientChunkCache$Storage")
public abstract class ClientChunkStorageFarMixin {

    @WrapOperation(
        method = "replace(ILnet/minecraft/world/level/chunk/LevelChunk;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;unload(Lnet/minecraft/world/level/chunk/LevelChunk;)V"
        )
    )
    private void bp$keepEvictedChunk(
        ClientLevel level, LevelChunk old, Operation<Void> original, @Local(argsOnly = true) LevelChunk incoming
    ) {
        if (FarChunks.getActive() && incoming != null && !incoming.getPos().equals(old.getPos())
            && ((FarChunkCacheExt) level.getChunkSource()).bp$far().adopt(level, old)) {
            return;
        }
        original.call(level, old);
    }
}

