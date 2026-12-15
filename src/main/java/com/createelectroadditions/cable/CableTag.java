package com.createelectroadditions.cable;

// a name tag clipped onto a wire or hose: where along it (0 at the first plug, 1 at the other) and the name on it
public record CableTag(float at, String name) {
    // the most tags one wire carries
    public static final int MAX = 8;
}
