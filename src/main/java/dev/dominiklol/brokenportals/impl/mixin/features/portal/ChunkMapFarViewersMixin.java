package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import dev.dominiklol.brokenportals.impl.far.FarChunkSender;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

@Mixin(ChunkMap.class)
public abstract class ChunkMapFarViewersMixin {
    @Shadow @Final ServerLevel level;

    @Inject(method = "getPlayers", at = @At("RETURN"), cancellable = true)
    private void bp$addFarViewers(ChunkPos pos, boolean boundaryOnly, CallbackInfoReturnable<List<ServerPlayer>> cir) {
        if (boundaryOnly) return;
        List<ServerPlayer> extra = FarChunkSender.farViewers(this.level, pos);
        if (extra.isEmpty()) return;
        List<ServerPlayer> out = new ArrayList<>(cir.getReturnValue());
        for (ServerPlayer p : extra) if (!out.contains(p)) out.add(p);
        cir.setReturnValue(out);
    }
}
