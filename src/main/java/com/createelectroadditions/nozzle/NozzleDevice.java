package com.createelectroadditions.nozzle;

import com.createelectroadditions.cable.CableElectrics;
import com.createelectroadditions.compat.powergrid.PowerGridCompat;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleElectricalDevice;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

// a nozzle has no circuit of its own, it only passes its four conductors through.
// after each solve it notes the highest voltage to ground of them, the wire's shock check reads them.
public class NozzleDevice extends SimpleElectricalDevice {

    public NozzleDevice(Level level, BlockPos pos, DevicesSavedData deviceSD, SimulatedDeviceType<?> type) {
        super(level, pos, deviceSD, type);
    }

    // pressed against a power grid block, the plug carries the current that block draws there
    @Override
    public void preTick(BridgeCollector bridges) {
        long perf = com.createelectroadditions.perf.Perf.SERVER.start();
        preTickTimed(bridges);
        com.createelectroadditions.perf.Perf.SERVER.end("plug device pre", perf);
    }

    private void preTickTimed(BridgeCollector bridges) {
        super.preTick(bridges);
        com.createelectroadditions.cable.StringLights.preTick(level, pos, bridges);
        double[] source = PowerGridCompat.ceeSource(level, pos);
        if (source != null) {
            // the line's end in electro energetics: a source behind the line impedance, node 0 positive
            bridges.builder(pos).voltageSourceWithResistance(1, 0, source[1], source[0]);
        }
    }

    @Override
    public void postTick(SimulationResults results) {
        long perf = com.createelectroadditions.perf.Perf.SERVER.start();
        postTickTimed(results);
        com.createelectroadditions.perf.Perf.SERVER.end("plug device post", perf);
    }

    private void postTickTimed(SimulationResults results) {
        super.postTick(results);
        com.createelectroadditions.cable.StringLights.postTick(level, pos, results);
        if (PowerGridCompat.LOADED) {
            PowerGridCompat.ceeSolved(level, pos, signedVoltage(results));
        }
        double highest = 0.0;
        for (int i = 0; i < 4; i++) {
            try {
                highest = Math.max(highest, Math.abs(results.getVoltageAt(pos, i)));
            } catch (RuntimeException e) {
                // a conductor that is in no circuit this solve
            }
        }
        CableElectrics.recordVoltage(level, pos, highest);
        if (level instanceof ServerLevel serverLevel) {
            CableElectrics.recordCurrent(serverLevel, pos, results);
        }
    }

    // the voltage of node 0 over node 1: its effective value, with the sign of its average when it is direct current
    private double signedVoltage(SimulationResults results) {
        double rms = results.getVoltageAt(pos, 0, 1);
        double[] v0;
        double[] v1;
        try {
            v0 = results.getVoltages(new InWorldNode(0, pos));
            v1 = results.getVoltages(new InWorldNode(1, pos));
        } catch (RuntimeException e) {
            return rms;
        }
        if (v0 == null || v1 == null || v0.length == 0 || v0.length != v1.length) {
            return rms;
        }
        double mean = 0.0;
        for (int i = 0; i < v0.length; i++) {
            mean += v0[i] - v1[i];
        }
        mean /= v0.length;
        return mean < 0.0 && -mean >= 0.5 * rms ? -rms : rms;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        CableElectrics.forget(level, pos);
        com.createelectroadditions.cable.StringLights.forget(level, pos);
        PowerGridCompat.forget(level, pos);
    }
}
