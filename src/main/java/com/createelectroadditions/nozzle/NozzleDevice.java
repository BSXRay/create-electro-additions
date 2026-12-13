package com.createelectroadditions.nozzle;

import com.createelectroadditions.cable.CableElectrics;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleElectricalDevice;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

// a nozzle has no circuit of its own, it only passes its two conductors through.
// after each solve it notes the voltage to ground of both, the wire's shock check reads them.
public class NozzleDevice extends SimpleElectricalDevice {

    public NozzleDevice(Level level, BlockPos pos, DevicesSavedData deviceSD, SimulatedDeviceType<?> type) {
        super(level, pos, deviceSD, type);
    }

    @Override
    public void postTick(SimulationResults results) {
        super.postTick(results);
        double v0 = Math.abs(results.getVoltageAt(pos, 0));
        double v1 = Math.abs(results.getVoltageAt(pos, 1));
        CableElectrics.recordVoltage(level, pos, Math.max(v0, v1));
        if (level instanceof ServerLevel serverLevel) {
            CableElectrics.recordCurrent(serverLevel, pos, results);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        CableElectrics.forget(level, pos);
    }
}
