package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Camera.class)
public interface CameraAccessor {

    @Invoker("setPosition")
    void bp$SetPosition(Vec3 position);

    @Invoker("setRotation")
    void bp$SetRotation(float yRot, float xRot);

    @Accessor("eyeHeight")
    float bp$getEyeHeight();

    @Accessor("eyeHeightOld")
    float bp$getEyeHeightOld();

    @Accessor("detached")
    boolean bp$isDetached();

    @Accessor("detached")
    void bp$setDetached(boolean detached);
}
