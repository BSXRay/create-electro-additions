package com.createelectroadditions.tesla;

import com.createelectroadditions.ModConfig;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleElectricalDevice;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

// the primary coil of a tesla coil, on its base: one resistance across the two terminals. it runs once the supply
// reaches the configured least voltage and gives its full power at the full voltage. above that it raises its
// resistance, so it never draws more than its full power, but the sparks still grow with the voltage
public class TeslaCoilDevice extends SimpleElectricalDevice {

    // once on it holds on down to this share of the least voltage, so a sagging supply won't flicker
    private static final double OFF_SHARE = 0.9;
    private static final int RETRY_TICKS = 60;

    private boolean on;
    private long offUntil;
    private double volts;
    private double ohms;

    public TeslaCoilDevice(Level level, BlockPos pos, DevicesSavedData deviceSD, SimulatedDeviceType<?> type) {
        super(level, pos, deviceSD, type);
    }

    // the primary at full power and full voltage
    public static double ohmsAtFull() {
        double full = ModConfig.teslaFullVolts();
        return full * full / ModConfig.teslaMaxWatts();
    }

    private boolean isBase() {
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof TeslaCoilBlock && state.getValue(TeslaCoilBlock.PART) == TeslaPart.BASE;
    }

    @Override
    public void preTick(BridgeCollector bridges) {
        super.preTick(bridges);
        ohms = 0.0;
        if (!isBase() || !(level.getBlockEntity(pos) instanceof TeslaCoilBlockEntity)) {
            return;
        }
        long now = level.getGameTime();
        boolean was = on;
        double min = ModConfig.teslaMinVolts();
        on = on ? volts >= min * OFF_SHARE : volts >= min && now >= offUntil;
        if (was && !on) {
            offUntil = now + RETRY_TICKS;
        }
        if (on) {
            ohms = Math.max(ohmsAtFull(), volts * volts / ModConfig.teslaMaxWatts());
            bridges.builder(pos).resistor(0, 1, ohms);
        }
    }

    @Override
    public void postTick(SimulationResults results) {
        super.postTick(results);
        if (!isBase() || !(level.getBlockEntity(pos) instanceof TeslaCoilBlockEntity coil)) {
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
        coil.readings((float) volts, (float) watts, ohms > 0.0);
    }
}
