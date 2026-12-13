package com.createelectroadditions.dock;

import net.minecraft.core.BlockPos;

// the electrical side of a dock: the block whose nodes the nozzle's two conductors touch, nozzle node i meets
// nodes[i]. a dock with a single node only carries the first conductor. on a power grid block the nodes are its
// terminals and the contact is made in power grid instead of electro energetics.
public record DockContacts(BlockPos pos, int[] nodes, boolean powerGrid) {

    public DockContacts(BlockPos pos, int[] nodes) {
        this(pos, nodes, false);
    }
}
