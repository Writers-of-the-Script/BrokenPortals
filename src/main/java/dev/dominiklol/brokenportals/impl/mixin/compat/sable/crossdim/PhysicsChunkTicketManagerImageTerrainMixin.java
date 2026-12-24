/*
 * Image terrain enrollment in the far level's own ticket update follows IPSable's IplHostedTicketManagerMixin
 * (ipl.sable.mixin), Copyright the IPSable authors, licensed under the Apache License 2.0. Modified for
 * The Broken Script.
 */
package dev.dominiklol.brokenportals.impl.mixin.compat.sable.crossdim;

import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicket;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import dev.dominiklol.brokenportals.impl.compat.sable.CrossDimTerrain;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

@SuppressWarnings("UnstableApiUsage")
@Mixin(value = PhysicsChunkTicketManager.class, remap = false)
public abstract class PhysicsChunkTicketManagerImageTerrainMixin {
    @Shadow
    @Final
    private Map<SectionPos, PhysicsChunkTicket> physicsChunks;

    @Inject(method = "update", at = @At("HEAD"), require = 0)
    private void bp$enrollImageTerrain(ServerLevel level, ServerSubLevelContainer container, SubLevelPhysicsSystem system,
                                        PhysicsPipeline pipeline, double timeStep, CallbackInfo ci) {
        CrossDimTerrain.enrollImages(level, pipeline, this.physicsChunks);
    }
}
