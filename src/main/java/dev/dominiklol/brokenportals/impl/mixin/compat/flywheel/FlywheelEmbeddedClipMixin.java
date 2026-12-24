package dev.dominiklol.brokenportals.impl.mixin.compat.flywheel;

import dev.engine_room.flywheel.backend.engine.embed.EmbeddedEnvironment;
import dev.engine_room.flywheel.backend.gl.shader.GlProgram;
import dev.dominiklol.brokenportals.impl.client.compat.flywheel.FlywheelStraddle;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EmbeddedEnvironment.class, remap = false)
public abstract class FlywheelEmbeddedClipMixin {
    @Inject(method = "setupDraw", at = @At("TAIL"))
    private void bp$clipPlane(GlProgram program, CallbackInfo ci) {
        Vector4f p = FlywheelStraddle.planeOf((EmbeddedEnvironment) (Object) this);
        if (p == null) program.setVec4("_tbs_clipPlaneUniform", 0f, 0f, 0f, 0f);
        else program.setVec4("_tbs_clipPlaneUniform", p.x, p.y, p.z, p.w);
    }
}
