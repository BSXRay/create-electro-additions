package com.createelectroadditions.compat.powergrid;

import com.createelectroadditions.nozzle.HoseNozzleBlock;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// power grid is optional. this class never touches a power grid class itself, everything that does lives in
// PowerGridBridge and is only reached once power grid is known to be installed.
//
// a plug pressed against a power grid block joins the two circuits through a short virtual line, so power flows
// either way: a power grid generator, battery or source feeds the wire, or the wire feeds a power grid consumer.
// each side sees the other as a source behind the line's impedance, set from what the other side measured one tick
// before. a line that is lossless and matched settles in a tick or two and passes direct current unchanged.
public final class PowerGridCompat {

    public static final boolean LOADED = ModList.get().isLoaded("powergrid");

    // the line impedance follows whichever side draws the power, so its far end barely reflects and the two settle
    private static final double MIN_IMPEDANCE = 0.05;
    private static final double MAX_IMPEDANCE = 1.0e5;
    private static final double START_IMPEDANCE = 10.0;
    private static final double IMPEDANCE_EASE = 0.3;
    private static final double MIN_POWER = 1.0e-3;
    private static final double RELAX = 0.5;

    private record Key(ResourceKey<Level> dimension, BlockPos pos) {}

    // one plug's line. cee: the wire's side in electro energetics, pg: the block's side in power grid. e is the
    // voltage each side's source is set to, v what was measured across the plug after its solve, i the current the
    // line drove into that side, z the impedance the solve ran with
    static final class Line {
        volatile double z = START_IMPEDANCE;
        volatile double eCee;
        volatile double ePg;
        volatile double vCee;
        volatile double iCee;
        volatile double vPg;
        volatile double iPg;
        // what the last solve on each side actually ran with, the exchange can come between a solve's start and end
        volatile double eCeeUsed;
        volatile double zCeeUsed = START_IMPEDANCE;
        volatile double ePgUsed;
        volatile double zPgUsed = START_IMPEDANCE;
        int signCee;
        int signPg;
        volatile boolean ceeSolved;
        volatile boolean pgSolved;
    }

    private static final Map<Key, Line> LINES = new ConcurrentHashMap<>();

    private PowerGridCompat() {
    }

    private static Key key(Level level, BlockPos pos) {
        return new Key(level.dimension(), pos.immutable());
    }

    // --- registration ---

    public static HoseNozzleBlock nozzleBlock(BlockBehaviour.Properties properties) {
        return LOADED ? PowerGridBridge.nozzleBlock(properties) : new HoseNozzleBlock(properties);
    }

    public static HoseNozzleBlockEntity nozzleEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        return LOADED ? PowerGridBridge.nozzleEntity(type, pos, state) : new HoseNozzleBlockEntity(type, pos, state);
    }

    // --- docking ---

    // a power grid block with at least two terminals a plug can be pressed against
    public static boolean isConsumer(BlockState state) {
        return LOADED && PowerGridBridge.isConsumer(state);
    }

    // the two terminals nearest the side the plug is pressed against, in index order
    public static int[] terminalsNearest(BlockState state, Vec3 normal) {
        return LOADED ? PowerGridBridge.terminalsNearest(state, normal) : new int[0];
    }

    public static void tick(ServerLevel level) {
        if (LOADED) {
            PowerGridBridge.tick(level);
        }
    }

    // --- the line ---

    static Line line(Level level, BlockPos pos) {
        return LINES.computeIfAbsent(key(level, pos), k -> new Line());
    }

    @Nullable
    private static Line existing(Level level, BlockPos pos) {
        return LINES.get(key(level, pos));
    }

    static void unplugged(Level level, BlockPos pos) {
        LINES.remove(key(level, pos));
    }

    // electro energetics side, before its solve: the source across the plug, null when it isn't on a power grid block
    @Nullable
    public static double[] ceeSource(Level level, BlockPos pos) {
        Line line = existing(level, pos);
        if (line == null) {
            return null;
        }
        line.eCeeUsed = line.eCee;
        line.zCeeUsed = line.z;
        return new double[]{line.eCeeUsed, line.zCeeUsed};
    }

    // electro energetics side, after its solve: the voltage measured across the plug
    public static void ceeSolved(Level level, BlockPos pos, double volts) {
        Line line = existing(level, pos);
        if (line == null) {
            return;
        }
        volts = Double.isFinite(volts) ? volts : 0.0;
        line.vCee = volts;
        line.iCee = (line.eCeeUsed - volts) / line.zCeeUsed;
        line.ceeSolved = true;
    }

    // power grid side, after its solve
    static void pgSolved(Line line, double volts) {
        volts = Double.isFinite(volts) ? volts : 0.0;
        line.vPg = volts;
        line.iPg = (line.ePgUsed - volts) / line.zPgUsed;
        line.pgSolved = true;
    }

    // once a tick: what each side measured becomes the source the other side sees next
    static void exchange(Line line) {
        if (!line.ceeSolved || !line.pgSolved) {
            return;
        }
        double z = line.z;
        double eCee = line.vPg - z * line.iPg;
        double ePg = line.vCee - z * line.iCee;
        // the side drawing power sets the impedance
        double pCee = line.vCee * line.iCee;
        double pPg = line.vPg * line.iPg;
        double load = Double.NaN;
        if (pCee > MIN_POWER && pCee >= pPg) {
            load = line.vCee / line.iCee;
        } else if (pPg > MIN_POWER) {
            load = line.vPg / line.iPg;
        }
        if (Double.isFinite(load) && load > 0.0) {
            double target = Math.max(MIN_IMPEDANCE, Math.min(MAX_IMPEDANCE, load));
            // in log space, so a jump from milliohms to kiloohms doesn't take forever
            z = Math.exp(Math.log(z) + (Math.log(target) - Math.log(z)) * IMPEDANCE_EASE);
        }
        // half way to the new value: a wave bouncing to and fro between the two ends flips sign every tick, easing
        // cancels that out, so a direct voltage comes through steady instead of flickering between + and -
        if (Double.isFinite(eCee)) {
            line.eCee += (eCee - line.eCee) * RELAX;
        }
        if (Double.isFinite(ePg)) {
            line.ePg += (ePg - line.ePg) * RELAX;
        }
        // only fresh readings from both sides make the next exchange
        line.ceeSolved = false;
        line.pgSolved = false;
        line.z = z;
    }

    // the current through the plug, for the clamp meter
    public static double current(Level level, BlockPos pos) {
        Line line = existing(level, pos);
        return line == null ? 0.0 : Math.abs(line.iCee);
    }

    public static void forget(Level level, BlockPos pos) {
        LINES.remove(key(level, pos));
    }
}
