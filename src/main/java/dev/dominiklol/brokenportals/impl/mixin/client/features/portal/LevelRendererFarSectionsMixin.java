package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions;
import dev.dominiklol.brokenportals.impl.client.far.FarSections;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererFarSectionsMixin {
    @Shadow @Nullable private ClientLevel level;

    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
    private void bp$farDirty(int x, int y, int z, boolean reRenderOnMainThread, CallbackInfo ci) {
        if (this.level != null) {
            FarSections.markDirty(this.level, x, y, z, reRenderOnMainThread);
        }
    }

    @Inject(method = "allChanged", at = @At("TAIL"))
    private void bp$farAllChanged(CallbackInfo ci) {
        if (this.level != null) {
            FarSections.markAllDirty(this.level);
        }
        ClientDimensions.onAllChanged((LevelRenderer) (Object) this);
    }
}
