package com.createelectroadditions.mixin;

import com.createelectroadditions.client.CableClampTargeting;
import com.george_vi.electroenergetics.client.ElectricPropertiesOverlay;
import com.george_vi.electroenergetics.content.clamp_meter.ClampMeterItem;
import com.george_vi.electroenergetics.content.wire.interaction.WireInteractionHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// on the nozzle wire the reading is shown, but the current arrows would run along an invisible straight curve,
// the rope gets its own highlight from the cable renderer instead
@Mixin(value = ClampMeterItem.class, remap = false)
public abstract class ClampMeterItemCableMixin {
    @Inject(method = "setMetering", at = @At("HEAD"), cancellable = true, require = 0)
    private void createElectroAdditions$meterRope(float amperage, CallbackInfo ci) {
        if (CableClampTargeting.isTargeted(WireInteractionHandler.targetedPoint)) {
            ElectricPropertiesOverlay.INSTANCE.setAmmeter(CableClampTargeting.smoothAmps(Math.abs(amperage)));
            ci.cancel();
        }
    }
}
