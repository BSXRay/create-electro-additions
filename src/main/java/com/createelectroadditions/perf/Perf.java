package com.createelectroadditions.perf;

import com.createelectroadditions.CreateElectroAdditions;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// temporary, for the performance branch: time spent in each part of the mod, logged as an average per server tick
// or per client frame every few hundred of them
public final class Perf {

    public static final Perf SERVER = new Perf("server", "tick", 200);
    public static final Perf CLIENT = new Perf("client", "frame", 600);

    private final String side;
    private final String unit;
    private final int every;
    // per section: nanoseconds and calls in this period
    private final Map<String, long[]> sections = new ConcurrentHashMap<>();
    private int periods;

    private Perf(String side, String unit, int every) {
        this.side = side;
        this.unit = unit;
        this.every = every;
    }

    public static Perf of(Level level) {
        return level != null && level.isClientSide ? CLIENT : SERVER;
    }

    public long start() {
        return System.nanoTime();
    }

    public void end(String section, long start) {
        long nanos = System.nanoTime() - start;
        long[] s = sections.computeIfAbsent(section, k -> new long[2]);
        synchronized (s) {
            s[0] += nanos;
            s[1]++;
        }
    }

    // one server tick or client frame went by
    public void period() {
        if (++periods < every) {
            return;
        }
        if (!com.createelectroadditions.ModConfig.perfLog()) {
            sections.clear();
            periods = 0;
            return;
        }
        List<Map.Entry<String, long[]>> list = new ArrayList<>(sections.entrySet());
        list.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        StringBuilder out = new StringBuilder("[perf " + side + "] per " + unit + ", over " + periods + ":");
        long total = 0;
        for (Map.Entry<String, long[]> e : list) {
            long[] s = e.getValue();
            total += s[0];
            out.append(String.format("%n    %-28s %8.1f us  %7.1f calls", e.getKey(), s[0] / 1000.0 / periods, s[1] / (double) periods));
        }
        out.append(String.format("%n    %-28s %8.1f us", "total", total / 1000.0 / periods));
        CreateElectroAdditions.LOGGER.info(out.toString());
        sections.clear();
        periods = 0;
    }
}
