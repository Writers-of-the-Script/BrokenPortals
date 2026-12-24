package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import dev.dominiklol.brokenportals.impl.ClientMixin;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@ClientMixin
@Mixin(LivingEntity.class)
public interface LivingEntityLerpAccessor {
    @Accessor("lerpSteps")
    int bp$getLerpSteps();

    @Accessor("lerpYHeadRot")
    double bp$getLerpYHeadRot();

    @Accessor("lerpYHeadRot")
    void bp$setLerpYHeadRot(double value);

    @Accessor("lerpHeadSteps")
    int bp$getLerpHeadSteps();
}
