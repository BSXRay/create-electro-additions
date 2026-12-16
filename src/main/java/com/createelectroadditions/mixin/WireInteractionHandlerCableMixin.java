package com.createelectroadditions.mixin;

import com.createelectroadditions.client.CableClampTargeting;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.george_vi.electroenergetics.client.WireRenderer;
import com.george_vi.electroenergetics.content.wire.interaction.WireInteractionHandler;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection;
import com.george_vi.electroenergetics.simulation.infrastructure.WireData;
import net.createmod.catnip.data.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

// electro energetics aims its wire tools along each wire's own sag curve. the nozzle wire's conductors are drawn
// as a physics rope instead, so they're hidden from that aiming and the clamp meter grabs the rope itself.
// other addons change the same method, so these wrap instead of replace and are skipped where they find nothing:
// the wire tools then simply aim at our wires the way electro energetics draws them
@Mixin(value = WireInteractionHandler.class, remap = false)
public abstract class WireInteractionHandlerCableMixin {
    @WrapOperation(method = "tick", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/george_vi/electroenergetics/client/WireRenderer;getAllConnections()Ljava/util/List;"))
    private static List<Pair<InWorldNodeConnection, WireData>> createElectroAdditions$hideNozzleWires(
            Operation<List<Pair<InWorldNodeConnection, WireData>>> original) {
        return CableClampTargeting.visibleWires(original.call());
    }

    @Inject(method = "tick", at = @At("RETURN"), require = 0)
    private static void createElectroAdditions$targetRope(CallbackInfo ci) {
        CableClampTargeting.afterCeeTargeting();
    }
}
