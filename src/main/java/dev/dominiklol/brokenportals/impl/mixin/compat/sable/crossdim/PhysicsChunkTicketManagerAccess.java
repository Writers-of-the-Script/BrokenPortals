package dev.dominiklol.brokenportals.impl.mixin.compat.sable.crossdim;

import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicket;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(value = PhysicsChunkTicketManager.class, remap = false)
public interface PhysicsChunkTicketManagerAccess {
    @SuppressWarnings("UnstableApiUsage")
    @Accessor("physicsChunks")
    Map<SectionPos, PhysicsChunkTicket> bp$physicsChunks();
}
