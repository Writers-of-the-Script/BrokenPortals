package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.network.client.SubLevelSnapshotInterpolator;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SubLevelSnapshotInterpolator.class, remap = false)
public abstract class SubLevelSnapshotInterpolatorMixin {
    @Unique
    private static final ThreadLocal<Boolean> bp$carrying = ThreadLocal.withInitial(() -> false);

    @Inject(
        method = "receiveSnapshot(ILdev/ryanhcode/sable/companion/math/Pose3dc;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void bp$carryThroughPortal(int gameTick, Pose3dc data, CallbackInfo ci) {
        if (bp$carrying.get()) return;
        SubLevelSnapshotInterpolator self = (SubLevelSnapshotInterpolator) (Object) this;
        Pose3dc mapped = SubLevelStraddleClient.mapIncoming(self, gameTick, data);
        if (mapped == data) return;
        ci.cancel();
        bp$carrying.set(true);
        try {
            self.receiveSnapshot(gameTick, mapped);
        } finally {
            bp$carrying.set(false);
        }
    }
}
