package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dominiklol.brokenportals.impl.crossdim.UntickedChunkBroadcast;
import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import it.unimi.dsi.fastutil.shorts.ShortSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelHeightAccessor;
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender;
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;

@Mixin(ChunkHolder.class)
public abstract class ChunkHolderCrossDimMixin {
    @Shadow @Final private LevelHeightAccessor levelHeightAccessor;
    @Shadow @Final private ShortSet[] changedBlocksPerSection;
    @Shadow private boolean hasChangedSections;
    @Shadow @Final private LevelLightEngine lightEngine;
    @Shadow @Final private BitSet blockChangedLightSectionFilter;
    @Shadow @Final private BitSet skyChangedLightSectionFilter;

    @Shadow public abstract LevelChunk getTickingChunk();
    @Shadow public abstract CompletableFuture<ChunkResult<LevelChunk>> getFullChunkFuture();

    @Unique
    private LevelChunk bp$untickedChunk() {
        if (this.getTickingChunk() != null) return null;
        return this.getFullChunkFuture().getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK).orElse(null);
    }

    @Inject(method = "blockChanged", at = @At("HEAD"))
    private void bp$recordUntickedBlock(BlockPos pos, CallbackInfo ci) {
        if (bp$untickedChunk() == null) return;

        int i = this.levelHeightAccessor.getSectionIndex(pos.getY());

        if (i < 0 || i >= this.changedBlocksPerSection.length) return;

        if (this.changedBlocksPerSection[i] == null) {
            this.hasChangedSections = true;
            this.changedBlocksPerSection[i] = new ShortOpenHashSet();
        }

        this.changedBlocksPerSection[i].add(SectionPos.sectionRelativePos(pos));
        UntickedChunkBroadcast.mark((ChunkHolder) (Object) this);
    }

    @Inject(method = "sectionLightChanged", at = @At("HEAD"))
    private void bp$recordUntickedLight(LightLayer type, int sectionY, CallbackInfo ci) {
        if (bp$untickedChunk() == null) return;

        int min = this.lightEngine.getMinLightSection();
        int max = this.lightEngine.getMaxLightSection();

        if (sectionY < min || sectionY > max) return;

        if (type == LightLayer.SKY) this.skyChangedLightSectionFilter.set(sectionY - min);

        else this.blockChangedLightSectionFilter.set(sectionY - min);
        
        UntickedChunkBroadcast.mark((ChunkHolder) (Object) this);
    }

    @ModifyExpressionValue(
        method = "broadcastChanges",
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ChunkHolder$PlayerProvider;getPlayers(Lnet/minecraft/world/level/ChunkPos;Z)Ljava/util/List;")
    )
    private List<ServerPlayer> bp$addCrossViewers(List<ServerPlayer> players) {
        if (!(this.levelHeightAccessor instanceof ServerLevel level)) return players;
        List<ServerPlayer> extra = CrossDimSender.crossViewers(level, ((ChunkHolder) (Object) this).getPos());
        if (extra.isEmpty()) return players;
        List<ServerPlayer> out = new ArrayList<>(players);
        for (ServerPlayer p : extra) if (!out.contains(p)) out.add(p);
        return out;
    }

    @Inject(method = "broadcast", at = @At("HEAD"), cancellable = true)
    private void bp$wrapForOtherDimensions(List<ServerPlayer> players, Packet<?> packet, CallbackInfo ci) {
        if (!(this.levelHeightAccessor instanceof ServerLevel level)) return;
        boolean any = false;
        for (ServerPlayer p : players) {
            if (p.level() != level) { any = true; break; }
        }
        if (!any) return;

        ci.cancel();
        for (ServerPlayer p : players) {
            if (p.level() == level) p.connection.send(packet);
            else CrossDimPackets.sendWrapped(p, level.dimension(), packet);
        }
    }
}
