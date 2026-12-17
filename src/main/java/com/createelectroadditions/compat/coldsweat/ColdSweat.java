package com.createelectroadditions.compat.coldsweat;

import net.neoforged.fml.ModList;

// Cold Sweat is optional: the electric heater and the thermostat only exist with it installed. nothing here touches
// its classes, ColdSweatHeat does, and is only loaded when it is there
public final class ColdSweat {

    public static final boolean LOADED = ModList.get().isLoaded("cold_sweat");

    private ColdSweat() {
    }
}
