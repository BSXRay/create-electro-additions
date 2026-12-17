package com.createelectroadditions.heat;

import net.minecraft.util.StringRepresentable;

// where a heater sits in its row of up to three: alone, or first, middle or last. the first one carries the wire
// terminals and runs the row
public enum HeaterPart implements StringRepresentable {
    SINGLE, FIRST, MIDDLE, LAST;

    public boolean leads() {
        return this == SINGLE || this == FIRST;
    }

    @Override
    public String getSerializedName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
