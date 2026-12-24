package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Entity.class)
public interface EntityVehicleAccessor {
    @Accessor("vehicle")
    void bp$setVehicle(Entity vehicle);

    @Invoker("removePassenger")
    void bp$removePassenger(Entity passenger);
}
