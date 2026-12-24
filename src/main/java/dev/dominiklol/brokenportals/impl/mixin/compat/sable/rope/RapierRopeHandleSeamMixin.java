package dev.dominiklol.brokenportals.impl.mixin.compat.sable.rope;

import dev.ryanhcode.sable.api.physics.object.rope.RopeHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.dominiklol.brokenportals.impl.compat.simulated.RopeSeams;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.rope.RapierRopeHandle", remap = false)
public abstract class RapierRopeHandleSeamMixin {
    @Shadow
    @Final
    private long sceneHandle;

    @Shadow
    @Final
    private long handle;

    @Inject(method = "setAttachment", at = @At("TAIL"))
    private void bp$keepPortalSeam(RopeHandle.AttachmentPoint attachmentPoint, Vector3dc location, ServerSubLevel subLevel, CallbackInfo ci) {
        RopeSeams.reapply(this.sceneHandle, this.handle, attachmentPoint == RopeHandle.AttachmentPoint.END);
    }
}
