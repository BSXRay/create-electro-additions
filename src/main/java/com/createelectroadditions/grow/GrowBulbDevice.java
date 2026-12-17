package com.createelectroadditions.grow;

import com.createelectroadditions.ModConfig;
import com.george_vi.electroenergetics.config.CEEConfigs;
import com.george_vi.electroenergetics.content.bulb.BulbBlock;
import com.george_vi.electroenergetics.content.bulb.BulbDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.SendSparkPacket;
import com.george_vi.electroenergetics.foundation.device.ElectricalDevice;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.ChorusFlowerBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.NyliumBlock;
import net.minecraft.world.level.block.SpreadingSnowyDirtBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

// the grow bulb in the circuit: a bulb of a third of electro energetics' bulb resistance, so it draws three times the
// power at the same voltage and lights the same way. lit, it hands the plants in reach extra random ticks
public class GrowBulbDevice extends BulbDevice {

    // how many times a plain bulb's power it draws
    public static final double POWER = 3.0;
    // the glass gives out like the plain bulb's, at the same heat
    private static final float BURN_TEMP = 2900.0f;
    // the voltage the bulb is fully lit at, as electro energetics' bulb
    public static final double FULL_VOLTS = 500.0;

    // the highest voltage it holds for good: its filament settles where electro energetics' heat model, fed the heat of
    // a plain bulb at that voltage, stays below BURN_TEMP. that model settles at T = 1000 * ((P + 30) / 33.3 - 1)
    public static double maxVolts() {
        double watts = 33.3 * (1.0 + BURN_TEMP / 1000.0) - 30.0;
        return Math.floor(Math.sqrt(watts * plainResistance()));
    }
    // a vanilla section of 16 cubed blocks gets randomTickSpeed random ticks a tick
    private static final double SECTION = 4096.0;
    // the most extra ticks one bulb hands out a tick, whatever the config says
    private static final int MAX_TICKS = 256;

    // the brightness last handed to the entity, whose own field this mod can't read
    private float sent = -1.0f;

    public GrowBulbDevice(Level level, BlockPos pos, DevicesSavedData deviceSD, SimulatedDeviceType<?> type) {
        super(level, pos, deviceSD, type);
    }

    private static double plainResistance() {
        return CEEConfigs.server().resistanceValues.bulbResistance.get();
    }

    @Override
    public void preTick(BridgeCollector bridges) {
        if (!destroyed) {
            bridges.builder(pos).resistor(0, 1, plainResistance() / POWER);
        }
    }

    @Override
    public void postTick(SimulationResults results) {
        double volts = Math.abs(results.getVoltageAt(pos, 0, 1));
        if (!level.isLoaded(pos)) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof GrowBulbBlock)) {
            return;
        }
        if (destroyed) {
            burnOut();
            return;
        }
        int lightLevel = (int) Math.min(15, Math.round(volts / 19.0));
        if (state.getValue(BulbBlock.LIGHT) != lightLevel) {
            level.setBlockAndUpdate(pos, state.setValue(BulbBlock.LIGHT, lightLevel));
        }
        // the plain bulb's brightness curve: full at 500 volts, eased
        float lit = (float) Math.min(1.0, volts / FULL_VOLTS);
        lit = 1.0f - (1.0f - lit) * (1.0f - lit);
        if (be == null && level.getBlockEntity(pos) instanceof GrowBulbBlockEntity entity) {
            be = entity;
        }
        if (be != null) {
            if (be.isRemoved()) {
                be = null;
            } else if (Math.abs(lit - sent) > 0.025f) {
                sent = lit;
                be.setLight(lit);
            }
        }
        if (level instanceof ServerLevel server) {
            grow(server, lit);
        }
        // it heats like a plain bulb at this voltage, so it burns out where one would
        temp = ElectricalDevice.updateTemp(temp, (float) (volts * volts / plainResistance()));
        if (CEEConfigs.server().componentDamage.get() && temp > BURN_TEMP) {
            destroyed = true;
            temp = 0.0f;
        }
    }

    private void burnOut() {
        if (level instanceof ServerLevel server) {
            Vec3 at = Vec3.atCenterOf(pos);
            CatnipServices.NETWORK.sendToClientsAround(server, at, 40.0, new SendSparkPacket(at, SendSparkPacket.SparkSize.SMALL));
            level.playSound(null, pos, SoundEvents.GLASS_BREAK, SoundSource.BLOCKS, 0.8f, 1.2f);
            level.destroyBlock(pos, false);
        }
    }

    // random ticks for the plants in reach, on top of the world's own: (multiplier - 1) times as many, by brightness
    private void grow(ServerLevel server, float lit) {
        double multiplier = ModConfig.growMultiplier();
        if (lit < 0.05f || multiplier <= 1.0) {
            return;
        }
        int radius = ModConfig.growRadius();
        int side = 2 * radius + 1;
        int speed = server.getGameRules().getInt(GameRules.RULE_RANDOMTICKING);
        double extra = side * side * side * speed / SECTION * (multiplier - 1.0) * lit;
        RandomSource random = server.random;
        int count = (int) extra;
        if (random.nextDouble() < extra - count) {
            count++;
        }
        count = Math.min(count, MAX_TICKS);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int i = 0; i < count; i++) {
            at.set(pos.getX() + random.nextInt(side) - radius, pos.getY() + random.nextInt(side) - radius,
                    pos.getZ() + random.nextInt(side) - radius);
            if (!server.isLoaded(at)) {
                continue;
            }
            BlockState plant = server.getBlockState(at);
            if (!plant.isRandomlyTicking() || !isPlant(plant)) {
                continue;
            }
            BlockPos fixed = at.immutable();
            plant.randomTick(server, fixed, random);
            if (random.nextInt(4) == 0) {
                server.sendParticles(ParticleTypes.HAPPY_VILLAGER, fixed.getX() + 0.5, fixed.getY() + 0.5, fixed.getZ() + 0.5,
                        1, 0.25, 0.25, 0.25, 0.0);
            }
        }
    }

    // crops, saplings, stems, cane, cactus, wart, chorus and anything else that grows on bone meal. grass and nylium
    // only spread, they are left alone
    private static boolean isPlant(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof SpreadingSnowyDirtBlock || block instanceof NyliumBlock) {
            return false;
        }
        return block instanceof BonemealableBlock || block instanceof SugarCaneBlock || block instanceof CactusBlock
                || block instanceof NetherWartBlock || block instanceof StemBlock || block instanceof ChorusFlowerBlock
                || state.is(BlockTags.CROPS) || state.is(BlockTags.SAPLINGS);
    }
}
