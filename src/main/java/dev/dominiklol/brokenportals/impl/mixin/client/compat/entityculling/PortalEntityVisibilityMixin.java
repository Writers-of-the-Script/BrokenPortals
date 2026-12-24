package dev.dominiklol.brokenportals.impl.mixin.client.compat.entityculling;

import dev.dominiklol.brokenportals.impl.client.compat.entityculling.PortalEntityVisibility;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Entity.class)
public abstract class PortalEntityVisibilityMixin implements PortalEntityVisibility {
    @Shadow public int tickCount;
    @Unique private int bp$lastPortalView = -3;

    @Override
    public void bp$markPortalView() {
        bp$lastPortalView = tickCount;
    }

    @Override
    public boolean bp$needsPortalTick() {
        int elapsed = tickCount - bp$lastPortalView;
        return elapsed >= 0 && elapsed < 3;
    }
}
