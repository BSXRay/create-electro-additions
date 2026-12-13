package com.createelectroadditions.mixin;

import com.createelectroadditions.client.CableClampTargeting;
import com.george_vi.electroenergetics.client.WireRenderer;
import com.george_vi.electroenergetics.content.wire.interaction.WireInteractionHandler;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection;
import com.george_vi.electroenergetics.simulation.infrastructure.WireData;
import net.createmod.catnip.data.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

// electro energetics aims its wire tools along each wire's own sag curve. the nozzle wire's conductors are drawn
// as a physics rope instead, so they're hidden from that aiming and the clamp meter grabs the rope itself.
@Mixin(value = WireInteractionHandler.class, remap = false)
public abstract class WireInteractionHandlerCableMixin {
    @Redirect(method = "tick", at = @At(value = "INVOKE",
            target = "Lcom/george_vi/electroenergetics/client/WireRenderer;getAllConnections()Ljava/util/List;"))
    private static List<Pair<InWorldNodeConnection, WireData>> createElectroAdditions$hideNozzleWires() {
        return CableClampTargeting.visibleWires(WireRenderer.getAllConnections());
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private static void createElectroAdditions$targetRope(CallbackInfo ci) {
        CableClampTargeting.afterCeeTargeting();
    }
}
