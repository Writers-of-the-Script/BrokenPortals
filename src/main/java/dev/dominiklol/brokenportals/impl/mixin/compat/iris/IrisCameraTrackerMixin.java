package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.irisshaders.iris.uniforms.CameraUniforms;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import dev.dominiklol.brokenportals.impl.compat.iris.CameraTrackerExt;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.irisshaders.iris.uniforms.CameraUniforms$CameraPositionTracker", remap = false)
public abstract class IrisCameraTrackerMixin implements CameraTrackerExt {
    @Shadow @Final private Vector3d shift;
    @Shadow private Vector3d previousCameraPosition;
    @Shadow private Vector3d currentCameraPosition;
    @Shadow private Vector3d previousCameraPositionUnshifted;
    @Shadow private Vector3d currentCameraPositionUnshifted;

    @Unique
    private final Long2ObjectOpenHashMap<Vector3d> bp$perView = new Long2ObjectOpenHashMap<>();

    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void bp$portalFrame(CallbackInfo ci) {
        if (!IrisPortalFrames.isInFrame()) return;
        IrisPortalFrames.rememberTracker(this);

        Vector3d now = CameraUniforms.getUnshiftedCameraPosition();
        long key = IrisPortalFrames.currentViewKey();
        if (bp$perView.size() > 64) bp$perView.clear();
        Vector3d before = bp$perView.put(key, new Vector3d(now));

        if (before == null || before.distanceSquared(now) > 64.0 * 64.0) before = now;

        currentCameraPositionUnshifted = new Vector3d(now);
        previousCameraPositionUnshifted = new Vector3d(before);
        currentCameraPosition = new Vector3d(now).add(shift);
        previousCameraPosition = new Vector3d(before).add(shift);
        ci.cancel();
    }

    @Override
    public double[] bp$save() {
        return new double[]{
            shift.x, shift.y, shift.z,
            previousCameraPosition.x, previousCameraPosition.y, previousCameraPosition.z,
            currentCameraPosition.x, currentCameraPosition.y, currentCameraPosition.z,
            previousCameraPositionUnshifted.x, previousCameraPositionUnshifted.y, previousCameraPositionUnshifted.z,
            currentCameraPositionUnshifted.x, currentCameraPositionUnshifted.y, currentCameraPositionUnshifted.z,
        };
    }

    @Override
    public void bp$restore(double[] s) {
        shift.set(s[0], s[1], s[2]);
        previousCameraPosition = new Vector3d(s[3], s[4], s[5]);
        currentCameraPosition = new Vector3d(s[6], s[7], s[8]);
        previousCameraPositionUnshifted = new Vector3d(s[9], s[10], s[11]);
        currentCameraPositionUnshifted = new Vector3d(s[12], s[13], s[14]);
    }
}
