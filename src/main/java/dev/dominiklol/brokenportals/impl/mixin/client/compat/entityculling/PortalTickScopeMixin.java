package dev.dominiklol.brokenportals.impl.mixin.client.compat.entityculling;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dominiklol.brokenportals.impl.client.compat.entityculling.PortalTickScope;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ClientLevel.class)
public abstract class PortalTickScopeMixin {
    @WrapMethod(method = "tickEntities")
    private void bp$withPortalTickScope(Operation<Void> original) {
        PortalTickScope.enter();
        try {
            original.call();
        } finally {
            PortalTickScope.exit();
        }
    }
}
