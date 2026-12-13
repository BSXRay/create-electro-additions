package com.createelectroadditions.socket;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleNonTickingElectricalDevice;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

// the socket's copper contacts only carry wire ends, there is no circuit inside
public class SocketConnectorDevice extends SimpleNonTickingElectricalDevice {

    public SocketConnectorDevice(Level level, BlockPos pos, DevicesSavedData deviceSD, SimulatedDeviceType<?> type) {
        super(level, pos, deviceSD, type);
    }
}
