package com.createelectroadditions.mixin;

import net.createmod.catnip.config.ui.entries.ValueEntry;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// the config value behind a row of Create's config screen
@Mixin(value = ValueEntry.class, remap = false)
public interface CatnipValueEntryAccessor {
    @Accessor("value")
    ModConfigSpec.ConfigValue<?> cea$value();
}
