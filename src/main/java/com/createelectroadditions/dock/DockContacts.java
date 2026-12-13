package com.createelectroadditions.dock;

import net.minecraft.core.BlockPos;

// the electrical side of a dock: the block whose nodes the nozzle's two conductors touch, nozzle node i meets
// nodes[i]. a dock with a single node only carries the first conductor.
public record DockContacts(BlockPos pos, int[] nodes) {
}
