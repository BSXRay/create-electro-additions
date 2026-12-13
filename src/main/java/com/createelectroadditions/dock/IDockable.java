package com.createelectroadditions.dock;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;

public interface IDockable {

    Vec3 getDockPoint();

    Quaterniond getDockOrientation();

    default double dockRadius() {
        return 1.25;
    }

    default double dockSeatOffset() {
        return 10.0 / 16.0;
    }

    boolean canDock();

    default boolean isDockPresent() {
        return true;
    }

    void onDocked();

    void onUndocked();

    // where the nozzle's conductors make contact while docked here, null for a dock without contacts
    @Nullable
    default DockContacts contacts() {
        return null;
    }
}
