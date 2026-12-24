package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundStartTrackingSubLevelPacket;
import dev.ryanhcode.sable.sublevel.SubLevel;
import foundry.veil.api.network.handler.PacketContext;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(value = ClientboundStartTrackingSubLevelPacket.class, remap = false)
public abstract class SableStartTrackingReplaceMixin {
    @Unique private static final Logger bp$LOGGER = LogUtils.getLogger();

    @Shadow @Final private long plotCoordinate;
    @Shadow @Final private UUID subLevelID;

    @Inject(method = "handle", at = @At("HEAD"))
    private void bp$dropStalePlot(PacketContext context, CallbackInfo ci) {
        SubLevelContainer container = SubLevelContainer.getContainer(context.level());
        if (container == null) return;
        int x = ChunkPos.getX(plotCoordinate);
        int z = ChunkPos.getZ(plotCoordinate);
        SubLevel stale = container.getSubLevel(x, z);
        if (stale == null) return;
        bp$LOGGER.warn("[portal] replacing stale sub-level {} on plot {}, {} with {}", stale.getUniqueId(), x, z, subLevelID);
        container.removeSubLevel(x, z, SubLevelRemovalReason.REMOVED);
    }
}
