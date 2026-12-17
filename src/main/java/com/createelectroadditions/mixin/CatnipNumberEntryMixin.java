package com.createelectroadditions.mixin;

import com.createelectroadditions.ModConfig;
import net.createmod.catnip.config.ui.entries.NumberEntry;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

// Create's config screen draws every number field at most 40 pixels wide, too narrow for the heater's voltages and
// power. for those rows only the field grows to the left, its right end staying where it was
@Mixin(value = NumberEntry.class, remap = false)
public abstract class CatnipNumberEntryMixin {

    @Unique
    private static final int CEA$WIDTH = 80;
    @Unique
    private static final int CEA$CAP = 40;

    @ModifyArg(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/createmod/catnip/config/ui/HintableTextFieldWidget;setX(I)V"))
    private int cea$moveLeft(int x) {
        return cea$wide() ? x - (CEA$WIDTH - CEA$CAP) : x;
    }

    @ModifyArg(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/createmod/catnip/config/ui/HintableTextFieldWidget;setWidth(I)V"))
    private int cea$widen(int width) {
        return cea$wide() ? width + (CEA$WIDTH - CEA$CAP) : width;
    }

    @Unique
    private boolean cea$wide() {
        ModConfigSpec.ConfigValue<?> value = ((CatnipValueEntryAccessor) this).cea$value();
        return value != null && (value == ModConfig.HEATER_MIN_VOLTS || value == ModConfig.HEATER_FULL_VOLTS
                || value == ModConfig.HEATER_MAX_KW || value == ModConfig.HEATER_MULTIPLIER);
    }
}
