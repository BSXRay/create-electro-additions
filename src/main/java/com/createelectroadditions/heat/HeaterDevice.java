package com.createelectroadditions.heat;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleElectricalDevice;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

// the heating rods of a row of heaters in the circuit, run by its first heater: one resistance across the two
// terminals for the whole row. every watt it draws becomes heat. a thermostat turns it down by raising the
// resistance, and above full voltage it raises it too, so a heater never gives more than its full power
public class HeaterDevice extends SimpleElectricalDevice {

    // one heater's full power, the voltage it is reached at and the least it heats at, all from the config. once on the
    // rods hold on down to OFF_SHARE of the least, so a sagging supply won't flicker
    private static final double OFF_SHARE = 0.9;

    public static double fullWatts() {
        return com.createelectroadditions.ModConfig.heaterMaxWatts();
    }

    public static double fullVolts() {
        return com.createelectroadditions.ModConfig.heaterFullVolts();
    }

    public static double minVolts() {
        return com.createelectroadditions.ModConfig.heaterMinVolts();
    }

    // one heater's rods: full power at the full voltage
    public static double ohms() {
        return fullVolts() * fullVolts() / fullWatts();
    }
    // a share below this is off
    private static final double IDLE = 0.005;

    private boolean on;
    // switched off by a sagging supply: it waits this long before it tries again, so it won't flicker
    private long offUntil;
    private static final int RETRY_TICKS = 60;
    private double volts;
    private double ohms;
    private int row = 1;
    private float duty = 1.0f;

    public HeaterDevice(Level level, BlockPos pos, DevicesSavedData deviceSD, SimulatedDeviceType<?> type) {
        super(level, pos, deviceSD, type);
    }

    // what a row of n heaters gives at full share at this voltage
    public static double fullWatts(double volts, int row) {
        return row * Math.min(fullWatts(), volts * volts / ohms());
    }

    @Override
    public void preTick(BridgeCollector bridges) {
        super.preTick(bridges);
        ohms = 0.0;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof ElectricHeaterBlock) || !state.getValue(ElectricHeaterBlock.PART).leads()
                || !(level.getBlockEntity(pos) instanceof HeaterBlockEntity heater)) {
            return;
        }
        duty = heater.dutyNow(level.getGameTime());
        row = ElectricHeaterBlock.rowLength(level, pos, state);
        long now = level.getGameTime();
        boolean was = on;
        on = on ? volts >= minVolts() * OFF_SHARE : volts >= minVolts() && now >= offUntil;
        if (was && !on) {
            offUntil = now + RETRY_TICKS;
        }
        double watts = on ? fullWatts(volts, row) * duty : 0.0;
        if (watts > fullWatts() * row * IDLE) {
            ohms = volts * volts / watts;
            bridges.builder(pos).resistor(0, 1, ohms);
        }
    }

    @Override
    public void postTick(SimulationResults results) {
        super.postTick(results);
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof ElectricHeaterBlock) || !state.getValue(ElectricHeaterBlock.PART).leads()
                || !(level.getBlockEntity(pos) instanceof HeaterBlockEntity heater)) {
            return;
        }
        double measured = 0.0;
        try {
            measured = Math.abs(results.getVoltageAt(pos, 0, 1));
        } catch (RuntimeException e) {
            // not wired up
        }
        volts = Double.isFinite(measured) ? measured : 0.0;
        double watts = ohms > 0.0 ? volts * volts / ohms : 0.0;
        double full = on ? fullWatts(volts, row) : 0.0;
        heater.readings((float) volts, (float) watts, (float) full, row, ohms > 0.0 ? duty : 0.0f);
        // every heater of the row glows alike, by the share of its full power it gives
        float heat = (float) Math.min(1.0, watts / (fullWatts() * row));
        Direction along = ElectricHeaterBlock.along(state);
        BlockPos at = pos;
        for (int i = 0; i < row; i++) {
            if (level.getBlockEntity(at) instanceof HeaterBlockEntity member) {
                member.setHeat(heat);
            }
            at = at.relative(along);
        }
    }
}
