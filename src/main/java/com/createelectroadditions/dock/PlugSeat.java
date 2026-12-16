package com.createelectroadditions.dock;

import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

// a place a plug sits in on some block: a socket, or one port of a power strip. a plug saves its block and the port, and
// finds the seat again after a reload, see PlugSeatHost
public interface PlugSeat extends IDockable {

    BlockEntity seatHost();

    int seatIndex();

    // where the plug's center sits, in the host's own space
    Vec3 seatAnchorLocal();
}
