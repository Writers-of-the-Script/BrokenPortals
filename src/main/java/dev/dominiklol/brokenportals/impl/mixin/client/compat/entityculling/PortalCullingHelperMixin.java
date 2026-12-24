package dev.dominiklol.brokenportals.impl.mixin.client.compat.entityculling;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.client.compat.entityculling.PortalEntityVisibility;
import dev.dominiklol.brokenportals.impl.client.compat.entityculling.PortalTickScope;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer;
import dev.tr7zw.entityculling.util.NMSCullingHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = NMSCullingHelper.class, remap = false)
public abstract class PortalCullingHelperMixin {

    @ModifyReturnValue(method = "ignoresCulling", at = @At("RETURN"), require = 0, remap = false)
    private static boolean bp$allowPortalEntity(boolean original, Entity entity) {
        if (original || !Minecraft.getInstance().isSameThread()) return original;
        if (PortalRenderer.INSTANCE.isRenderingPortal()) return true;

        return PortalTickScope.active() && ((PortalEntityVisibility) entity).bp$needsPortalTick();
    }
}
