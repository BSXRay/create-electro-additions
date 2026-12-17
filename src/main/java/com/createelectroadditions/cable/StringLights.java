package com.createelectroadditions.cable;

import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// string lights: a wire like the plug wire with bulbs along it. they draw the same power at any voltage, so a higher
// voltage means less current. the load sits at the first plug, from every phase that carries voltage to N, the power
// split evenly over them. lit, they put invisible light blocks along the way so the world around them lights up
public final class StringLights {

    // what a whole string draws, at any voltage
    public static final double WATTS = 60.0;
    // a phase counts as live, and the bulbs light, above this voltage to N
    private static final double LIVE_VOLTS = 5.0;
    // the plug's conductors: L1, L2, L3 and N
    private static final int[] PHASES = {0, 2, 3};
    private static final int NEUTRAL = 1;
    // a dead phase still gets a sense resistor so its voltage can be read
    private static final double OPEN_OHMS = 1.0e7;
    private static final double MIN_OHMS = 0.5;
    // the load eases toward its constant power resistance, so it doesn't swing against the source's own resistance
    private static final double EASE = 0.5;
    // a load not solved for this long counts as unpowered (its plug unloaded or gone)
    private static final long STALE_TICKS = 20;
    private static final int LIGHT_TICKS = 10;
    private static final double LIGHT_SPACING = 2.0;
    private static final int LIGHT_LEVEL = 14;

    private record Key(ResourceKey<Level> dimension, BlockPos pos) {}

    private static final class Load {
        final double[] volts = new double[PHASES.length];
        final double[] ohms = {OPEN_OHMS, OPEN_OHMS, OPEN_OHMS};
        long solved = Long.MIN_VALUE;
    }

    private static final Map<Key, Load> LOADS = new ConcurrentHashMap<>();

    private StringLights() {
    }

    // the plugs that carry a string's load, gathered once a tick instead of once per plug
    private static final Map<ResourceKey<Level>, Set<BlockPos>> LOAD_PLUGS = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Long> LOAD_PLUGS_TICK = new ConcurrentHashMap<>();

    private static boolean carriesLoad(ServerLevel level, BlockPos pos) {
        long now = level.getGameTime();
        if (LOAD_PLUGS_TICK.getOrDefault(level.dimension(), Long.MIN_VALUE) != now) {
            Set<BlockPos> plugs = new java.util.HashSet<>();
            for (NozzleCable cable : NozzleCableSavedData.get(level).all()) {
                if (cable.lights) {
                    plugs.add(cable.posA);
                }
            }
            LOAD_PLUGS.put(level.dimension(), plugs);
            LOAD_PLUGS_TICK.put(level.dimension(), now);
        }
        return LOAD_PLUGS.get(level.dimension()).contains(pos);
    }

    // --- the load, from the plug's own device ---

    public static void preTick(Level level, BlockPos pos, BridgeCollector bridges) {
        Key key = new Key(level.dimension(), pos.immutable());
        if (!(level instanceof ServerLevel server) || !carriesLoad(server, pos)) {
            LOADS.remove(key);
            return;
        }
        Load load = LOADS.computeIfAbsent(key, k -> new Load());
        int live = 0;
        for (double v : load.volts) {
            if (v > LIVE_VOLTS) {
                live++;
            }
        }
        for (int i = 0; i < PHASES.length; i++) {
            double v = load.volts[i];
            double target = live == 0 || v <= LIVE_VOLTS ? OPEN_OHMS : Math.max(MIN_OHMS, v * v / (WATTS / live));
            // eased on a log scale, the resistance spans many orders of magnitude
            double eased = Math.exp(Math.log(load.ohms[i]) + (Math.log(target) - Math.log(load.ohms[i])) * EASE);
            load.ohms[i] = Double.isFinite(eased) ? eased : OPEN_OHMS;
            bridges.builder(pos).resistor(PHASES[i], NEUTRAL, load.ohms[i]);
        }
    }

    public static void postTick(Level level, BlockPos pos, SimulationResults results) {
        Load load = LOADS.get(new Key(level.dimension(), pos));
        if (load == null) {
            return;
        }
        for (int i = 0; i < PHASES.length; i++) {
            double v;
            try {
                v = Math.abs(results.getVoltageAt(pos, PHASES[i], NEUTRAL));
            } catch (RuntimeException e) {
                v = 0.0;
            }
            load.volts[i] = Double.isFinite(v) ? v : 0.0;
        }
        load.solved = level.getGameTime();
    }

    public static void forget(Level level, BlockPos pos) {
        LOADS.remove(new Key(level.dimension(), pos));
    }

    private static boolean powered(ServerLevel level, NozzleCable cable) {
        Load load = LOADS.get(new Key(level.dimension(), cable.posA));
        if (load == null || level.getGameTime() - load.solved > STALE_TICKS) {
            return false;
        }
        for (double v : load.volts) {
            if (v > LIVE_VOLTS) {
                return true;
            }
        }
        return false;
    }

    // --- lighting the world ---

    public static void tick(ServerLevel level, NozzleCableSavedData data) {
        boolean lightTick = level.getGameTime() % LIGHT_TICKS == 0;
        for (NozzleCable cable : data.all()) {
            if (!cable.lights) {
                continue;
            }
            cable.lit = powered(level, cable);
            if (lightTick && placeLights(level, cable)) {
                data.setDirty();
            }
        }
    }

    // keeps a light block about every few blocks along the lit string, returns whether any changed
    private static boolean placeLights(ServerLevel level, NozzleCable cable) {
        Set<BlockPos> wanted = new LinkedHashSet<>();
        if (cable.lit) {
            List<Vector3d> points = NozzleCables.wirePoints(level, cable, null);
            double along = 0.0;
            double next = LIGHT_SPACING * 0.5;
            for (int i = 1; i < points.size(); i++) {
                Vector3d p = points.get(i - 1);
                Vector3d q = points.get(i);
                double length = p.distance(q);
                while (length > 1.0e-6 && next <= along + length) {
                    double t = (next - along) / length;
                    // the bulbs hang just under the wire
                    wanted.add(BlockPos.containing(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t - 0.25, p.z + (q.z - p.z) * t));
                    next += LIGHT_SPACING;
                }
                along += length;
            }
        }
        boolean changed = false;
        for (Iterator<BlockPos> it = cable.lightBlocks.iterator(); it.hasNext(); ) {
            BlockPos pos = it.next();
            if (wanted.contains(pos) || !level.isLoaded(pos)) {
                continue;
            }
            if (level.getBlockState(pos).is(Blocks.LIGHT)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            }
            it.remove();
            changed = true;
        }
        BlockState light = Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, LIGHT_LEVEL);
        for (BlockPos pos : wanted) {
            if (cable.lightBlocks.contains(pos) || !level.isLoaded(pos) || !level.getBlockState(pos).isAir()) {
                continue;
            }
            level.setBlock(pos, light, 3);
            cable.lightBlocks.add(pos);
            changed = true;
        }
        return changed;
    }

    // the string comes off: its light blocks go with it
    public static void removed(ServerLevel level, NozzleCable cable) {
        for (BlockPos pos : cable.lightBlocks) {
            if (level.isLoaded(pos) && level.getBlockState(pos).is(Blocks.LIGHT)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            }
        }
        cable.lightBlocks.clear();
        cable.lit = false;
    }
}
