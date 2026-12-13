package com.createelectroadditions.client;

import com.createelectroadditions.network.CablePointsPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// wire points as the server sent them, each stamped with sable's interpolation tick. they are replayed on sable's
// own tick pointer, so the wire runs exactly as far behind the server as the nozzle poses do and never jitters
// against them (same scheme as loconautics' ClientStrands)
public final class ClientCables {

    private static final int SNAPSHOT_HISTORY_TICKS = 6;
    // heat share above which a wire smokes
    private static final float SMOKE_HEAT = 0.85f;

    private record Snapshot(double tick, Vector3d position) {}

    public static final class Point {
        public final Vector3d position = new Vector3d();
        public final Vector3d previousPosition = new Vector3d();
        private final List<Snapshot> snapshots = new ArrayList<>();

        Point(Vector3d initial) {
            position.set(initial);
            previousPosition.set(initial);
        }

        public Vector3d renderPos(float partialTicks, Vector3d dst) {
            return dst.set(previousPosition).lerp(position, partialTicks);
        }

        void tick(double tick) {
            previousPosition.set(position);
            snapshots.removeIf(s -> s.tick() < tick - SNAPSHOT_HISTORY_TICKS);
            Snapshot before = null;
            Snapshot beforeBefore = null;
            Snapshot after = null;
            for (Snapshot s : snapshots) {
                if (s.tick() <= tick) {
                    beforeBefore = before;
                    before = s;
                } else {
                    after = s;
                    break;
                }
            }
            if (before != null && after != null) {
                double f = (tick - before.tick()) / (after.tick() - before.tick());
                before.position().lerp(after.position(), f, position);
            } else if (before != null) {
                position.set(before.position());
                // ran out of fresh data: keep coasting along the last step for up to a tick instead of freezing
                if (beforeBefore != null && before.tick() > beforeBefore.tick()) {
                    double lead = Mth.clamp(tick - before.tick(), 0.0, 1.0) / (before.tick() - beforeBefore.tick());
                    beforeBefore.position().lerp(before.position(), 1.0 + lead, position);
                }
            } else if (after != null) {
                position.set(after.position());
            }
        }
    }

    public static final class Cable {
        public UUID id;
        public UUID subA;
        public BlockPos posA;
        public UUID subB;
        public BlockPos posB;
        public float heat;
        public final List<Point> points = new ArrayList<>();

        // length changes add or drop points, usually at the start, but while the wire is held also where the hand
        // is. the new or dropped points go where the old and the new line match best, so every other point keeps
        // its own history and nothing jumps
        private void align(List<Vector3d> incoming) {
            int oldN = points.size();
            int newN = incoming.size();
            if (oldN == newN) {
                return;
            }
            if (oldN == 0) {
                for (Vector3d p : incoming) {
                    points.add(new Point(p));
                }
                return;
            }
            int shift = Math.abs(newN - oldN);
            boolean grows = newN > oldN;
            // the shorter list is matched against the longer one, with a gap of shift at k
            int shortN = Math.min(oldN, newN);
            double[] head = new double[shortN + 1];
            double[] tail = new double[shortN + 1];
            for (int i = 0; i < shortN; i++) {
                head[i + 1] = head[i] + reference(i).distance(incoming.get(i));
            }
            for (int i = shortN - 1; i >= 0; i--) {
                Vector3d old = grows ? reference(i) : reference(i + shift);
                Vector3d fresh = grows ? incoming.get(i + shift) : incoming.get(i);
                tail[i] = tail[i + 1] + old.distance(fresh);
            }
            int best = 0;
            double bestCost = Double.MAX_VALUE;
            for (int k = 0; k <= shortN; k++) {
                double cost = head[k] + tail[k];
                // ties go to the start, where a wire normally reels
                if (cost < bestCost - 1.0e-6) {
                    bestCost = cost;
                    best = k;
                }
            }
            if (grows) {
                for (int j = 0; j < shift; j++) {
                    points.add(best + j, new Point(incoming.get(best + j)));
                }
            } else {
                for (int j = 0; j < shift; j++) {
                    points.remove(best);
                }
            }
        }

        private Vector3d reference(int i) {
            Point point = points.get(i);
            return point.snapshots.isEmpty() ? point.position : point.snapshots.get(point.snapshots.size() - 1).position();
        }

        void accept(double tick, List<Vector3d> incoming) {
            align(incoming);
            for (int i = 0; i < incoming.size(); i++) {
                points.get(i).snapshots.add(new Snapshot(tick, new Vector3d(incoming.get(i))));
            }
        }
    }

    private static final Map<UUID, Cable> CABLES = new ConcurrentHashMap<>();
    private static ClientLevel lastLevel;
    // sable keeps poses about a tick and a half behind the newest server data
    private static final double CATCH_UP_DELAY = 1.5;
    private static double sablePointer = Double.NaN;
    private static boolean sableAdvanced;
    private static double clock = Double.NaN;
    private static double newestTick = Double.NaN;

    private ClientCables() {
    }

    public static void accept(CablePointsPacket packet) {
        if (packet.points().isEmpty()) {
            CABLES.remove(packet.id());
            return;
        }
        Cable cable = CABLES.computeIfAbsent(packet.id(), id -> new Cable());
        cable.id = packet.id();
        cable.subA = packet.subA();
        cable.posA = packet.posA();
        cable.subB = packet.subB();
        cable.posB = packet.posB();
        cable.heat = packet.heat();
        cable.accept(packet.interpolationTick(), packet.points());
        if (Double.isNaN(newestTick) || packet.interpolationTick() > newestTick) {
            newestTick = packet.interpolationTick();
        }
    }

    // called by the mixin each time sable advanced its own interpolation
    public static void onSableTick(double tickPointer) {
        if (tickPointer != sablePointer) {
            sablePointer = tickPointer;
            sableAdvanced = true;
        }
    }

    // sable's pointer only moves while some sub level moves, a wire still settling between two resting nozzles
    // would freeze on it. so the wire keeps its own clock: it follows sable while sable runs and ticks on by
    // itself otherwise, never running past the newest points the server sent
    private static void advanceClock() {
        if (Double.isNaN(newestTick)) {
            return;
        }
        if (sableAdvanced && !Double.isNaN(sablePointer)) {
            clock = sablePointer;
        } else {
            // stay as far behind the newest data as sable does, so taking over from sable again is seamless
            clock = Math.min(clock + 1.0, newestTick - CATCH_UP_DELAY);
        }
        sableAdvanced = false;
        // fell far behind or the clocks disagree: catch up instead of replaying stale motion
        if (Double.isNaN(clock) || clock < newestTick - SNAPSHOT_HISTORY_TICKS || clock > newestTick + SNAPSHOT_HISTORY_TICKS) {
            clock = newestTick - CATCH_UP_DELAY;
        }
        for (Cable cable : CABLES.values()) {
            for (Point point : cable.points) {
                point.tick(clock);
            }
        }
    }

    // runs after the level ticked, so sable's pointer for this tick is already in
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != lastLevel) {
            CABLES.clear();
            lastLevel = mc.level;
            newestTick = Double.NaN;
            clock = Double.NaN;
        }
        if (mc.level == null || mc.isPaused()) {
            return;
        }
        advanceClock();
        RandomSource random = mc.level.random;
        for (Cable cable : CABLES.values()) {
            if (cable.heat < SMOKE_HEAT || cable.points.isEmpty() || random.nextFloat() > cable.heat) {
                continue;
            }
            Vector3d p = cable.points.get(random.nextInt(cable.points.size())).position;
            mc.level.addParticle(ParticleTypes.SMOKE, p.x, p.y, p.z, 0.0, 0.03, 0.0);
        }
    }

    public static Collection<Cable> all() {
        return CABLES.values();
    }
}
