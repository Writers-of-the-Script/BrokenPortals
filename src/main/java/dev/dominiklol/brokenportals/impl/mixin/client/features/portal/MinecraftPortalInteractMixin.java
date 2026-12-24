package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dominiklol.brokenportals.impl.client.handling.ActionBuilderClient;
import dev.dominiklol.brokenportals.impl.client.handling.PortalBuilderClient;
import dev.dominiklol.brokenportals.impl.client.interact.PortalInteraction;
import dev.dominiklol.brokenportals.impl.item.ActionBuilderItem;
import dev.dominiklol.brokenportals.impl.item.LinkerItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Minecraft.class)
public abstract class MinecraftPortalInteractMixin {
    @WrapMethod(method = "startAttack")
    private boolean bp$startAttack(Operation<Boolean> original) {
        Item item = bp$heldBuilder();

        if (item instanceof LinkerItem) {
            PortalBuilderClient.clearSelection();
            return false;
        }

        if (item instanceof ActionBuilderItem) {
            ActionBuilderClient.clearSelection();
            return false;
        }

        return PortalInteraction.aroundInput("attack", original::call);
    }

    @WrapMethod(method = "continueAttack")
    private void bp$continueAttack(boolean leftClick, Operation<Void> original) {
        Item item = bp$heldBuilder();
        boolean building = item instanceof LinkerItem || item instanceof ActionBuilderItem;
        PortalInteraction.around(() -> original.call(leftClick && !building));
    }

    @Unique
    private Item bp$heldBuilder() {
        Minecraft minecraft = (Minecraft) (Object) this;
        LocalPlayer player = minecraft.player;
        if (minecraft.screen != null || player == null || !player.isCreative()) return null;
        return player.getMainHandItem().getItem();
    }

    @WrapMethod(method = "startUseItem")
    private void bp$startUseItem(Operation<Void> original) {
        PortalInteraction.aroundInput("use", original::call);
    }

    @WrapMethod(method = "pickBlock")
    private void bp$pickBlock(Operation<Void> original) {
        PortalInteraction.around(original::call);
    }
}
