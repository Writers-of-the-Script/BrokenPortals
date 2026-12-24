package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import dev.dominiklol.brokenportals.impl.client.far.FarChunkCacheExt;
import dev.dominiklol.brokenportals.impl.client.far.FarChunkStore;
import dev.dominiklol.brokenportals.impl.client.far.FarSections;
import dev.dominiklol.brokenportals.impl.far.FarChunks;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;

@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheFarMixin implements FarChunkCacheExt {
    @Shadow @Final ClientLevel level;

    @Unique
    private final FarChunkStore bp$far = new FarChunkStore();

    @Override
    public @NotNull FarChunkStore bp$far() {
        return bp$far;
    }

    @Inject(
        method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/LevelChunk;",
        at = @At("RETURN"), cancellable = true
    )
    private void bp$farGet(int x, int z, ChunkStatus status, boolean requireChunk, CallbackInfoReturnable<LevelChunk> cir) {
        LevelChunk result = cir.getReturnValue();
        if (result != null && !(result instanceof EmptyLevelChunk)) return;
        LevelChunk far = bp$far.get(x, z);
        if (far != null) cir.setReturnValue(far);
    }

    @Inject(method = "replaceWithPacketData", at = @At("HEAD"))
    private void bp$farReplaceHead(
        int x, int z, FriendlyByteBuf buf, CompoundTag tag,
        Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput> consumer, CallbackInfoReturnable<LevelChunk> cir
    ) {
        bp$far.discard(this.level, x, z);
        FarSections.onChunkData(this.level, x, z);
    }

    @Inject(
        method = "replaceWithPacketData",
        at = @At(value = "INVOKE", target = "Lorg/slf4j/Logger;warn(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V", remap = false),
        cancellable = true
    )
    private void bp$farReplace(
        int x, int z, FriendlyByteBuf buf, CompoundTag tag,
        Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput> consumer, CallbackInfoReturnable<LevelChunk> cir
    ) {
        if (!FarChunks.getActive()) return;
        cir.setReturnValue(bp$far.load(this.level, x, z, buf, tag, consumer));
    }

    @Inject(method = "drop", at = @At("HEAD"))
    private void bp$farDrop(ChunkPos pos, CallbackInfo ci) {
        bp$far.unload(this.level, pos.x, pos.z);
        FarSections.onChunkDropped(this.level, pos.x, pos.z);
    }
}
