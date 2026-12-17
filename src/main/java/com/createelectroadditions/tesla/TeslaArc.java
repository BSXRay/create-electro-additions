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

    // the main channel as a bundle of a few strands that leave and meet at the same ends and run close beside
    // each other between, then a few branches forking off it, and seldom a twig off a branch
    private static void grow(List<Strand> out, Vec3 a, Vec3 b, float width, int depth, RandomSource random) {
        double length = a.distanceTo(b);
        if (length < 0.05) {
            return;
        }
        List<Vec3> main = jag(a, b, length, random);
        out.add(new Strand(main, width));
        if (depth == 0) {
            int bundle = 2 + random.nextInt(2);
            for (int k = 0; k < bundle; k++) {
                out.add(new Strand(beside(main, length * 0.035, random), width * 0.45f));
            }
        }
        if (depth >= 2) {
            return;
        }
        Vec3 along = b.subtract(a).normalize();
        int branches = depth == 0 ? 2 + random.nextInt(3) : (random.nextFloat() < 0.35f ? 1 : 0);
        for (int n = 0; n < branches; n++) {
            // off the middle stretch of the channel, not its very ends
            int i = 1 + (int) ((0.15 + random.nextDouble() * 0.65) * (main.size() - 2));
            double left = length * (1.0 - (double) i / (main.size() - 1));
            double reach = Math.max(0.3, left * (0.25 + random.nextDouble() * 0.35));
            Vec3 way = along.add(randomUnit(random).scale(0.7 + random.nextDouble() * 0.5)).normalize();
            Vec3 start = main.get(i);
            grow(out, start, start.add(way.scale(reach)), width * 0.5f, depth + 1, random);
        }
    }

    // a strand running close beside the given one: every point moved a little aside, less towards the ends, so
    // the strands meet where the channel starts and ends
    private static List<Vec3> beside(List<Vec3> main, double spread, RandomSource random) {
        List<Vec3> out = new ArrayList<>(main.size());
        Vec3 drift = Vec3.ZERO;
        for (int i = 0; i < main.size(); i++) {
            double t = (double) i / (main.size() - 1);
            double taper = Math.sin(Math.PI * t);
            drift = drift.scale(0.7).add(randomUnit(random).scale(spread * 0.6));
            out.add(main.get(i).add(drift.scale(taper)));
        }
        return out;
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
