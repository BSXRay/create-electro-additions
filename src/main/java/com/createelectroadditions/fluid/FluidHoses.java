package com.createelectroadditions.fluid;

import com.createelectroadditions.ModRegistry;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

public final class FluidHoses {
    private FluidHoses() {}

    // both fluid hose ends join the pipe network and pass fluid through the hose, see HoseFluidPassage
    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ModRegistry.NOZZLE_SOCKET_BE.get(),
                (socket, side) -> socket.isFluid() ? new HoseFluidPassage(socket) : null);
    }
}
