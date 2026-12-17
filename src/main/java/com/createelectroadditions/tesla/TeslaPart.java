package com.createelectroadditions.tesla;

import net.minecraft.util.StringRepresentable;

// the four blocks of a tesla coil from the ground up: the base with the primary coil and the two terminals, two blocks
// of secondary winding and the toroid on top
public enum TeslaPart implements StringRepresentable {
    BASE("base"),
    LOWER("lower"),
    UPPER("upper"),
    TOP("top");

    public static final int HEIGHT = values().length;

    private final String name;

    TeslaPart(String name) {
        this.name = name;
    }

    // how many blocks above the base
    public int level() {
        return ordinal();
    }

    @Override
    public String getSerializedName() {
        return name;
    }
}
