package com.createelectroadditions.socket;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleElectricalDevice;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

// the socket's copper contacts only carry wire ends, there is no circuit inside. a power distributor's switches are
// parts of the circuit instead, like electro energetics' ammeter: each one closed is a tiny resistance between its
// nodes on L1, N, L2 and L3, open it isn't there. the current through the main switch is read off its voltage drop
public class SocketConnectorDevice extends SimpleElectricalDevice {

    // a closed switch
    private static final double CLOSED_OHMS = 1.0e-3;
    // the power conductors: L1, N, L2, L3
    private static final int POWER = 4;
    // L1, L2 and L3 among them
    private static final int[] PHASES = {0, 2, 3};

    public SocketConnectorDevice(Level level, BlockPos pos, DevicesSavedData deviceSD, SimulatedDeviceType<?> type) {
        super(level, pos, deviceSD, type);
    }

    @Override
    public void preTick(BridgeCollector bridges) {
        super.preTick(bridges);
        if (!(level.getBlockEntity(pos) instanceof PowerStripBlockEntity strip)) {
            return;
        }
        if (strip.isOn(0)) {
            close(bridges, PowerStripBlock.INPUT, PowerStripBlock.BUS);
        }
        for (int k = 0; k < 3; k++) {
            if (strip.isOn(k + 1)) {
                close(bridges, PowerStripBlock.BUS, PowerStripBlock.outputNodes(k));
            }
        }
    }

    private void close(BridgeCollector bridges, int[] a, int[] b) {
        for (int c = 0; c < POWER; c++) {
            bridges.builder(pos).resistor(a[c], b[c], CLOSED_OHMS);
        }
    }

    @Override
    public void postTick(SimulationResults results) {
        super.postTick(results);
        if (!(level.getBlockEntity(pos) instanceof PowerStripBlockEntity strip)) {
            return;
        }
        double[] amps = new double[PHASES.length];
        if (strip.isOn(0)) {
            for (int i = 0; i < PHASES.length; i++) {
                int c = PHASES[i];
                try {
                    // effective voltage across the closed switch over its resistance: the effective current
                    double a = Math.abs(results.getVoltageAt(pos, PowerStripBlock.INPUT[c], PowerStripBlock.BUS[c])) / CLOSED_OHMS;
                    amps[i] = Double.isFinite(a) ? a : 0.0;
                } catch (RuntimeException e) {
                    // not in a circuit this solve
                }
            }
        }
        strip.measured(amps);
    }
}
