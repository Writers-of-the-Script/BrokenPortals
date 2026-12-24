package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import dev.dominiklol.brokenportals.impl.interact.PortalMenus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

@Mixin(ContainerOpenersCounter.class)
public abstract class ContainerOpenersCounterPortalMixin {
    @Shadow protected abstract boolean isOwnContainer(Player player);

    @Inject(method = "getPlayersWithContainerOpen", at = @At("RETURN"), cancellable = true)
    private void bp$portalOpeners(Level level, BlockPos pos, CallbackInfoReturnable<List<Player>> cir) {
        List<ServerPlayer> portalUsers = PortalMenus.usersIn(level);
        if (portalUsers.isEmpty()) return;

        List<Player> found = cir.getReturnValue();
        List<Player> out = null;
        for (ServerPlayer p : portalUsers) {
            if (found.contains(p) || !this.isOwnContainer(p)) continue;
            if (out == null) out = new ArrayList<>(found);
            out.add(p);
        }
        if (out != null) cir.setReturnValue(out);
    }
}

