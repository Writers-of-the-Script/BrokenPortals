package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.mixinhelpers.camera.camera_rotation.EntitySubLevelRotationHelper;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.entity.Entity;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities;
import org.joml.Quaterniond;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.Function;

@Mixin(value = EntitySubLevelRotationHelper.class, remap = false)
public abstract class SableRiderOrientationStraddleMixin {
    @ModifyReturnValue(method = "getSubLevelInheritedOrientation", at = @At("RETURN"))
    private static Quaterniond bp$throughPortal(
        Quaterniond original, Entity cameraEntity, Function<SubLevel, Pose3dc> poseProvider, EntitySubLevelRotationHelper.Type type
    ) {
        return StraddleEntities.riderOrientation(cameraEntity, original);
    }
}
