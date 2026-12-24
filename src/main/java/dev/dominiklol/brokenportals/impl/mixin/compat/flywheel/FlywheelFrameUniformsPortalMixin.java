package dev.dominiklol.brokenportals.impl.mixin.compat.flywheel;

import dev.engine_room.flywheel.backend.engine.uniform.FrameUniforms;
import dev.dominiklol.brokenportals.impl.client.compat.flywheel.FlywheelPortals;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = FrameUniforms.class, remap = false)
public class FlywheelFrameUniformsPortalMixin {
    @ModifyArg(
        method = "writeCullData",
        at = @At(
            value = "INVOKE",
            target = "Ldev/engine_room/flywheel/backend/engine/uniform/FrameUniforms;writeFloat(JF)J",
            ordinal = 0
        ),
        index = 1,
        remap = false)
    private static float bp$noOcclusionInPortals(float zNear) {
        return FlywheelPortals.skipOcclusion ? 1.0e9f : zNear;
    }
}
