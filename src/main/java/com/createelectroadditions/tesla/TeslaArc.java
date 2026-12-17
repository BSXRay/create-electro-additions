package com.createelectroadditions.tesla;

import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

// one spark of a tesla coil, client side: a jagged main channel from the toroid to its end, with branches forking off
// it and branches off those. it lives a few ticks and is redrawn now and then with a new jag, so it flickers.
// points are relative to the coil's base block
public class TeslaArc {

    // one line of the spark: its points one after the other, and how wide it starts
    public record Strand(List<Vec3> points, float width) {
    }

    public final Vec3 from;
    public final Vec3 to;
    // it ends on something: a block or an entity, drawn brighter
    public final boolean strike;
    public final int life;
    public int age;
    public final float width;
    public List<Strand> strands = List.of();
    // a random brightness per redraw, the flicker
    public float flicker = 1.0f;

    public TeslaArc(Vec3 from, Vec3 to, boolean strike, int life, float width, RandomSource random) {
        this.from = from;
        this.to = to;
        this.strike = strike;
        this.life = life;
        this.width = width;
        reshape(random);
    }

    public void reshape(RandomSource random) {
        List<Strand> out = new ArrayList<>();
        grow(out, from, to, width, 0, random);
        strands = out;
        flicker = 0.65f + random.nextFloat() * 0.35f;
    }

    private static void grow(List<Strand> out, Vec3 a, Vec3 b, float width, int depth, RandomSource random) {
        double length = a.distanceTo(b);
        if (length < 0.05) {
            return;
        }
        List<Vec3> points = jag(a, b, length, random);
        out.add(new Strand(points, width));
        if (depth >= 2) {
            return;
        }
        Vec3 along = b.subtract(a).normalize();
        double chance = depth == 0 ? 0.22 : 0.12;
        for (int i = 1; i < points.size() - 1; i++) {
            if (random.nextDouble() >= chance) {
                continue;
            }
            double left = length * (1.0 - (double) i / (points.size() - 1));
            double reach = Math.max(0.3, left * (0.3 + random.nextDouble() * 0.45));
            Vec3 way = along.add(randomUnit(random).scale(0.6 + random.nextDouble() * 0.6)).normalize();
            Vec3 start = points.get(i);
            grow(out, start, start.add(way.scale(reach)), width * 0.55f, depth + 1, random);
        }
    }

    // a line from a to b broken by midpoint displacement: every halving moves the middle aside by less
    private static List<Vec3> jag(Vec3 a, Vec3 b, double length, RandomSource random) {
        List<Vec3> points = new ArrayList<>();
        points.add(a);
        points.add(b);
        int rounds = Math.max(2, Math.min(6, (int) Math.ceil(Math.log(length * 4.0) / Math.log(2))));
        double offset = length * 0.17;
        for (int r = 0; r < rounds; r++) {
            List<Vec3> next = new ArrayList<>(points.size() * 2);
            for (int i = 0; i < points.size() - 1; i++) {
                Vec3 p = points.get(i);
                Vec3 q = points.get(i + 1);
                Vec3 mid = p.add(q).scale(0.5);
                Vec3 dir = q.subtract(p);
                Vec3 side = randomUnit(random);
                // only aside, not along the line
                side = side.subtract(dir.scale(side.dot(dir) / Math.max(1e-6, dir.lengthSqr())));
                next.add(p);
                next.add(mid.add(side.scale(offset * (random.nextDouble() * 2.0 - 1.0))));
            }
            next.add(points.get(points.size() - 1));
            points = next;
            offset *= 0.55;
        }
        return points;
    }

    static Vec3 randomUnit(RandomSource random) {
        double y = random.nextDouble() * 2.0 - 1.0;
        double angle = random.nextDouble() * Math.PI * 2.0;
        double r = Math.sqrt(1.0 - y * y);
        return new Vec3(r * Math.cos(angle), y, r * Math.sin(angle));
    }

    public float fade() {
        return 1.0f - (float) age / (life + 1);
    }
}
