package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.staff;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.simulated_team.simulated.content.physics_staff.PhysicsStaffClientHandler;
import net.createmod.catnip.render.SuperRenderTypeBuffer;
import com.llamalad7.mixinextras.sugar.Local;
import kotlin.Pair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.player.Player;
import dev.dominiklol.brokenportals.impl.client.compat.simulated.StaffPortalClient;
import dev.dominiklol.brokenportals.impl.client.compat.simulated.StaffPortalRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.UUID;

import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.ActiveSableCompanion;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.core.Position;
import org.joml.Quaterniond;
import org.joml.Vector3dc;

@Mixin(value = PhysicsStaffClientHandler.class, remap = false)
public abstract class SimulatedStaffClientMixin {

    @WrapOperation(
        method = "onItemUsed",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;pick(DFZ)Lnet/minecraft/world/phys/HitResult;")
    )
    private HitResult bp$pickThroughPortals(LocalPlayer player, double range, float partial, boolean fluids, Operation<HitResult> original) {
        HitResult vanilla = original.call(player, range, partial, fluids);
        return StaffPortalClient.pickForGrab(player, range, partial, fluids, vanilla);
    }

    @WrapOperation(
        method = "onItemUsed",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/ActiveSableCompanion;getContainingClient(Lnet/minecraft/core/Position;)Ldev/ryanhcode/sable/sublevel/ClientSubLevel;")
    )
    private ClientSubLevel bp$shipInOtherDimension(ActiveSableCompanion helper, Position pos, Operation<ClientSubLevel> original) {
        return StaffPortalClient.containingForGrab(pos, () -> original.call(helper, pos));
    }

    @WrapOperation(
        method = "startDraggingSubLevel",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceTo(Lnet/minecraft/world/phys/Vec3;)D"),
        require = 0
    )
    private double bp$holdDistanceAlongBeam(Vec3 eye, Vec3 vec, Operation<Double> original) {
        return StaffPortalClient.holdDistance(eye, vec);
    }

    @WrapOperation(
        method = "startDraggingSubLevel",
        at = @At(value = "NEW", target = "(Ldev/ryanhcode/sable/sublevel/SubLevel;Lorg/joml/Vector3dc;Lorg/joml/Quaterniond;D)Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffClientHandler$ClientDragSession;")
    )
    private PhysicsStaffClientHandler.ClientDragSession bp$grabOrientationThroughPortals(
        SubLevel dragSubLevel, Vector3dc dragLocalAnchor, Quaterniond dragOrientation, double distance,
        Operation<PhysicsStaffClientHandler.ClientDragSession> original, @Local(argsOnly = true) LocalPlayer player
    ) {
        Quaterniond seen = StaffPortalClient.grabOrientation(player.getUUID(), dragSubLevel.getUniqueId(), dragOrientation);
        return original.call(dragSubLevel, dragLocalAnchor, seen, distance);
    }

    @WrapOperation(
        method = "lambda$onRender$3",
        at = @At(
            value = "INVOKE",
            target = "Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffClientHandler;getStaffFocusPos(Lnet/minecraft/world/entity/player/Player;ZF)Lnet/minecraft/world/phys/Vec3;"
        )
    )
    private static Vec3 bp$focusFromMainView(Player player, boolean mainHand, float pt, Operation<Vec3> original) {
        return StaffPortalRender.focus(player.getUUID(), () -> original.call(player, mainHand, pt));
    }

    @WrapOperation(
        method = "lambda$onRender$3",
        at = @At(
            value = "INVOKE",
            target = "Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffClientHandler$PhysicsBeam;render(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/createmod/catnip/render/SuperRenderTypeBuffer;Lnet/minecraft/world/phys/Vec3;F)V"
        )
    )
    private static void bp$beamThroughPortals(
        PhysicsStaffClientHandler.PhysicsBeam beam, Vec3 start, Vec3 end, PoseStack ms, SuperRenderTypeBuffer buffer,
        Vec3 camera, float pt, Operation<Void> original, @Local(argsOnly = true) UUID player
    ) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            original.call(beam, start, end, ms, buffer, camera, pt);
            return;
        }
        for (Pair<Vec3, Vec3> piece : StaffPortalClient.route(level, player, start, end)) {
            original.call(beam, piece.getFirst(), piece.getSecond(), ms, buffer, camera, pt);
        }
    }
}
