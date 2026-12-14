package com.createelectroadditions.mixin;

import com.createelectroadditions.compat.ccaddon.DataCables;
import com.george_vi.electroenergetics.simulation.WireType;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

// the computercraft addon's data cable walk, see DataCables. pseudo, so it's simply skipped without the addon.
@Pseudo
@Mixin(targets = "com.newclear.ccceaddon.util.CableGraph", remap = false)
public abstract class CableGraphDataPlugMixin {
    @WrapOperation(method = "walk", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/newclear/ccceaddon/registry/CCEEWireTypes;same(Lcom/george_vi/electroenergetics/simulation/WireType;Lcom/george_vi/electroenergetics/simulation/WireType;)Z"))
    private static boolean createElectroAdditions$throughDataPlugs(WireType a, WireType b, Operation<Boolean> original) {
        return original.call(a, b) || DataCables.passes(a, b);
    }
}
