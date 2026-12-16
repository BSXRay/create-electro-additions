package com.createelectroadditions.dock;

import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import org.jetbrains.annotations.Nullable;

// a block entity a plug can sit in: after a reload the plug asks for its seat back
public interface PlugSeatHost {

    // the seat at index, now held by plug. null when another plug has it, or it can't be had
    @Nullable
    PlugSeat relinkSeat(int index, HoseNozzleBlockEntity plug);
}
