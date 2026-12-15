package com.createelectroadditions.cable;

import net.minecraft.world.level.Level;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

// the wire's own physics: a chain of nodes half a block apart, from plug to plug. each node keeps its speed, falls
// under gravity and is held to its neighbours by wire that doesn't stretch; a little stiffness keeps it from folding
// sharply. it collides with the collision boxes of the world's blocks directly, no rays (see CableCollision), and with
// sable bodies in their own space. a node touching something grips it, so a wire at rest lies still and goes to sleep.
// a node may be held by a hand: it goes where the hand is and the rest hangs off it. the wire drawn is a smooth curve
// through the nodes
final class CableDrag {

    // how far apart the nodes are along the wire; a stretch longer than SPLIT_AT gets a node in its middle, nodes
    // closer together than MERGE_AT are merged
    static final double NODE_GAP = 0.5;
    private static final double SPLIT_AT = NODE_GAP * 1.5;
    private static final double MERGE_AT = NODE_GAP * 0.4;
    // each tick is worked out in SUBSTEPS steps, each with ITERATIONS passes over the wire
    private static final int SUBSTEPS = 6;
    private static final int ITERATIONS = 12;
    // fall per tick squared, and the share of its speed a node keeps each tick
    private static final double GRAVITY = 0.1;
    private static final double DAMPING = 0.25;
    private static final double FALL_DAMPING = 0.8;
    // most a node carries on moving per tick on its own
    private static final double MAX_SPEED = 0.15;
    private static final double MAX_FALL = 0.6;
    // a node slower than this per tick stops
    private static final double STILL = 0.004;
    // stiffness: a node and the one after next stay at least this share of the wire between them apart, so the wire
    // can't bend sharper than about 20 degrees over a node
    private static final double BEND = 0.985;
    private static final double BEND_WIDE = 0.97;
    // right at a plug the wire may bend a lot more, so it curls away in a small bend instead of standing out in a big
    // arc: the bend constraints that reach the first or last two nodes use these
    private static final double BEND_PLUG = 0.6;
    private static final double BEND_WIDE_PLUG = 0.5;

    // share of the way to straight out of its plug the node next to a plug turns each pass
    private static final double PLUG_STRAIGHT = 0.15;
    // a node touching something loses this share of its sliding each step, and doesn't slide at all below GRIP
    private static final double FRICTION = 0.6;
    private static final double GRIP = 0.004;
    // nodes this close to a plug don't collide, the plug may sit inside a socket or device
    private static final double ANCHOR_KEEP = 0.5;
    // the hand leaves at least this much extra wire on its side when it reels in
    private static final double REEL_SLACK = 0.3;
    // while held: each side of the hand keeps this much wire for its straight way, and reels at most this fast
    private static final double HOLD_SLACK = 1.1;
    private static final double HOLD_EXTRA = 0.3;
    private static final double HOLD_REEL_PER_TICK = 0.6;
    // a side of the hand laid out longer than this share of its wire is being pulled
    private static final double PULLED = 1.03;
    // a side of the hand with less wire than this share of its straight way pays out
    private static final double TIGHT = 1.03;
    // a plug carried away pays out to this share of the way to its first node
    private static final double UNROLL = 1.02;
    // spacing of the points the wire is drawn through
    private static final double DRAW_STEP = 0.3;
    // share of the way to the middle of its neighbours a free node eases each step
    private static final double SMOOTH = 0.25;
    private static final double MIN_STRETCH = 0.15;
    // held and laid out this much past its full length, the hand can't pull it further
    private static final double PAY_OUT_AT = 1.02;

    // the nodes, plug tip first and last
    final List<Vector3d> controls;
    // where each node was a tick ago, the difference is its speed
    final List<Vector3d> previous;
    // length of wire between neighbouring nodes
    final List<Double> rest;
    // the curve drawn, through the plugs and all nodes
    List<Vector3d> current;
    // which nodes touched something last tick, for the debug view
    boolean[] touching = new boolean[0];
    int count;
    int quiet;
    // ticks since a plug or the hand last moved
    int idle;
    // ticks spent awake in a row, for the debug log
    int awake;
    double span = Double.NaN;
    // the node held in hand, -1 for none, and where the hand is
    int pin = -1;
    final Vector3d pinAt = new Vector3d();
    // where the hand was last tick
    final Vector3d lastPinAt = new Vector3d();
    // rope connectors the wire runs through: like an eye, the wire always passes through it but slides freely.
    // node is the node nearest to it, kept up to date
    static final class Hook {
        final net.minecraft.core.BlockPos pos;
        int node;
        final Vector3d at = new Vector3d();

        Hook(net.minecraft.core.BlockPos pos, int node, Vector3d at) {
            this.pos = pos;
            this.node = node;
            this.at.set(at);
        }
    }

    final List<Hook> hooks = new ArrayList<>();
    // how much wire has come out of each plug in all,
    private double spoolA;
    // step number of the first point between the plugs in current, MIN_VALUE when the points carry none
    int firstId = Integer.MIN_VALUE;
    // current near each plug in that plug's own space, see NozzleCables.local
    List<Vector3d> localA = List.of();
    List<Vector3d> localB = List.of();
    private double spoolB;
    // where the plug ends were last tick
    private final Vector3d lastA = new Vector3d(Double.NaN, Double.NaN, Double.NaN);
    private final Vector3d lastB = new Vector3d(Double.NaN, Double.NaN, Double.NaN);
    // whether wire was reeled in this tick, the wire stays awake while it is
    boolean reeling;
    // whether the hand pulls the wire tighter than it can give, at full length
    boolean overstretched;
    // which nodes lay on something when the wire went to sleep
    private boolean[] supported;

    // a wire lying along points, as long as length or the points, whichever is longer
    CableDrag(List<Vector3d> points, double length) {
        double arc = NozzleCables.polylineLength(points);
        double wire = Math.max(length, arc);
        int n = Math.max(3, (int) Math.ceil(wire / NODE_GAP) + 1);
        List<Vector3d> nodes = CableSpline.resample(points, n);
        controls = new ArrayList<>(n);
        previous = new ArrayList<>(n);
        rest = new ArrayList<>(n - 1);
        for (Vector3d p : nodes) {
            controls.add(new Vector3d(p));
            previous.add(new Vector3d(p));
        }
        for (int i = 0; i + 1 < n; i++) {
            rest.add(wire / (n - 1));
        }
        current = new ArrayList<>(points.size());
        for (Vector3d p : points) {
            current.add(new Vector3d(p));
        }
        count = points.size();
    }

    double restLength() {
        double sum = 0.0;
        for (double r : rest) {
            sum += r;
        }
        return sum;
    }

    // one tick. a and b are where the wire leaves the plugs, plugA and plugB the plug centres. wanted is how much wire
    // the way between the plugs (and the hand) needs, -1 when unknown. returns how far a node moved
    double tick(Level level, Vector3d a, Vector3d b, Vector3d plugA, Vector3d plugB, double maxLength, boolean movedA,
                boolean movedB, double wanted) {
        CableCollision world = new CableCollision(level);
        for (Hook h : hooks) {
            world.ignore(h.pos);
        }
        // wire lying on a ship or another sable body goes along with it first
        for (int i = 1; i < controls.size() - 1; i++) {
            if (!fixed(i)) {
                CableUnstick.carry(level, controls.get(i), previous.get(i));
            }
        }
        List<Vector3d> before = new ArrayList<>(controls.size());
        for (Vector3d c : controls) {
            before.add(new Vector3d(c));
        }
        controls.get(0).set(a);
        controls.get(controls.size() - 1).set(b);
        boolean held = pin > 0 && pin < controls.size() - 1;
        reeling = false;
        // a moved plug works like a reel: carried away it pays out all the wire it needs, so the wire comes out of
        // it instead of being dragged along; carried back over its own wire it takes in what it passes
        if (!held) {
            if (movedA) {
                reeling |= plugEnd(true, a, lastA, maxLength);
            }
            if (movedB) {
                reeling |= plugEnd(false, b, lastB, maxLength);
            }
        }
        lastA.set(a);
        lastB.set(b);
        if (held) {
            // in hand, each side of the hand is reeled on its own: pushing the wire toward a plug takes the wire
            // between hand and plug back into that plug, fast enough to keep up with the hand
            // only the plug nearest the hand takes wire in, the other only pays out
            boolean nearA = a.distance(pinAt) <= b.distance(pinAt);
            reeling |= reelSide(true, a, maxLength, nearA);
            reeling |= reelSide(false, b, maxLength, !nearA);
        }
        lastPinAt.set(pinAt);
        split();
        idle = movedA || movedB || held ? 0 : idle + 1;

        int n = controls.size();
        touching = new boolean[n];
        // speed per step, from the move last tick
        Vector3d[] speed = new Vector3d[n];
        for (int i = 0; i < n; i++) {
            Vector3d v = new Vector3d(controls.get(i)).sub(previous.get(i));
            // a thick cable carries almost no swing sideways or upward, that is what made it wobble and whip at
            // speed. falling it keeps, it is heavy and drops
            v.x *= DAMPING;
            v.z *= DAMPING;
            v.y *= v.y < 0.0 ? FALL_DAMPING : DAMPING;
            if (v.length() < STILL) {
                v.zero();
            }
            // a thick cable is heavy and slow: no node keeps more than this much speed, so nothing whips
            double flat = Math.hypot(v.x, v.z);
            if (flat > MAX_SPEED) {
                v.x *= MAX_SPEED / flat;
                v.z *= MAX_SPEED / flat;
            }
            // falling is not held back as much, the wire is heavy and drops
            v.y = Math.max(-MAX_FALL, Math.min(MAX_SPEED, v.y));
            speed[i] = v.div(SUBSTEPS);
        }
        double fall = GRAVITY / (SUBSTEPS * SUBSTEPS);
        Vector3d handFrom = held ? new Vector3d(controls.get(pin)) : null;
        Vector3d[] start = new Vector3d[n];
        Vector3d normal = new Vector3d();
        for (int step = 0; step < SUBSTEPS; step++) {
            for (int i = 1; i < n - 1; i++) {
                Vector3d c = controls.get(i);
                start[i] = new Vector3d(c);
                if (i == pin) {
                    c.set(handFrom).lerp(pinAt, (step + 1) / (double) SUBSTEPS);
                } else {
                    c.add(speed[i]);
                    c.y -= fall;
                }
            }
            for (int it = 0; it < ITERATIONS; it++) {
                boolean forward = (it & 1) == 0;
                for (int k = 0; k < n - 1; k++) {
                    int i = forward ? k : n - 2 - k;
                    link(i, i + 1, rest.get(i), n);
                }
                for (int k = 0; k + 2 < n; k++) {
                    int i = forward ? k : n - 3 - k;
                    unfold(i, i + 2, bend(i, i + 2, n, BEND, BEND_PLUG) * (rest.get(i) + rest.get(i + 1)), n);
                }
                // the wire leaves the plug straight out of its outlet and only then bends, no kink right at the plug
                if (n > 2) {
                    straightenAtPlug(plugA, 0, 1, n);
                    straightenAtPlug(plugB, n - 1, n - 2, n);
                }
                // and over three stretches too, so the wire bends in a wide arc like a thick cable, not a lasso
                for (int k = 0; k + 3 < n; k++) {
                    int i = forward ? k : n - 4 - k;
                    unfold(i, i + 3, bend(i, i + 3, n, BEND_WIDE, BEND_WIDE_PLUG) * (rest.get(i) + rest.get(i + 1) + rest.get(i + 2)), n);
                }
                threadHooks(n);
            }
            // a little bending stiffness: each free node eases toward the middle of its neighbours, so the wire rounds
            // itself off into a smooth curve instead of kinking at the nodes
            for (int i = 1; i < n - 1; i++) {
                if (weight(i, n) > 0.0) {
                    Vector3d mid = new Vector3d(controls.get(i - 1)).add(controls.get(i + 1)).mul(0.5);
                    controls.get(i).lerp(mid, SMOOTH);
                }
            }
            // out of the blocks and sable bodies, then friction where it touches
            for (int i = 1; i < n - 1; i++) {
                Vector3d c = controls.get(i);
                if (fixed(i) || nearHook(c) || c.distance(plugA) < ANCHOR_KEEP || c.distance(plugB) < ANCHOR_KEEP) {
                    speed[i] = new Vector3d(c).sub(start[i]);
                    continue;
                }
                boolean hit = world.resolveAll(c, start[i], normal);
                if (hit) {
                    touching[i] = true;
                    // static friction: a tiny tug doesn't move a node lying on something, so the wire lies still
                    Vector3d moveBy = new Vector3d(c).sub(start[i]);
                    Vector3d slide = new Vector3d(moveBy).sub(new Vector3d(normal).mul(moveBy.dot(normal)));
                    if (slide.length() < GRIP) {
                        c.sub(slide);
                    }
                }
                speed[i] = new Vector3d(c).sub(start[i]);
                if (hit) {
                    // sliding friction only slows what it carries on with: the pull of the wire itself always wins,
                    // so the wire can be dragged over the ground
                    double into = speed[i].dot(normal);
                    Vector3d along = new Vector3d(speed[i]).sub(new Vector3d(normal).mul(into));
                    speed[i].set(along.mul(1.0 - FRICTION)).add(new Vector3d(normal).mul(Math.max(0.0, into)));
                }
            }
        }
        for (int i = 0; i < n; i++) {
            previous.get(i).set(controls.get(i)).sub(new Vector3d(speed[i] == null ? new Vector3d() : speed[i]).mul(SUBSTEPS));
        }
        previous.get(0).set(controls.get(0));
        previous.get(n - 1).set(controls.get(n - 1));

        // out to its full length, a carried plug has no more wire to give: it drags its wire along behind it, the whole
        // length at once like a stiff cable, instead of the wire stretching
        if (!held && restLength() >= maxLength - 1.0e-3 && (movedA || movedB)) {
            follow(movedA, world, plugA, plugB, normal);
        }
        // at full length and still pulled tight: the hand can't pull it any further. wire only ever comes out at the
        // plugs, never all along it, so the slack doesn't pile up anywhere
        double stretched = 0.0;
        for (int i = 0; i < n - 1; i++) {
            stretched += controls.get(i).distance(controls.get(i + 1));
        }
        overstretched = held && stretched > maxLength * PAY_OUT_AT;

        // the curve drawn: smooth through the plugs and all nodes, then taken out of any block it cuts through
        List<Vector3d> curve = CableSpline.sample(CableSpline.withPlugs(plugA, controls, plugB));
        List<Vector3d> drawn = sampleWire(curve, Math.max(DRAW_STEP, maxLength * 1.5 / 240.0));
        for (int i = 1; i < drawn.size() - 1; i++) {
            Vector3d p = drawn.get(i);
            if (p.distance(plugA) >= ANCHOR_KEEP && p.distance(plugB) >= ANCHOR_KEEP) {
                world.resolveAll(p, p, normal);
            }
        }
        current = drawn;

        double moved = 0.0;
        if (before.size() == controls.size()) {
            for (int i = 1; i < n - 1; i++) {
                moved = Math.max(moved, before.get(i).distance(controls.get(i)));
            }
        } else {
            moved = Double.MAX_VALUE;
        }
        return moved;
    }

    private double weight(int i, int n) {
        return i == 0 || i == n - 1 || fixed(i) ? 0.0 : 1.0;
    }

    // follow the leader from one plug: each node in turn is pulled to within its stretch of the one before it, so a
    // pull at the plug reaches the far end of the wire in one go. moved nodes keep out of blocks and carry no swing
    private void follow(boolean fromA, CableCollision world, Vector3d plugA, Vector3d plugB, Vector3d normal) {
        int n = controls.size();
        for (int k = 1; k < n - 1; k++) {
            int i = fromA ? k : n - 1 - k;
            Vector3d leader = controls.get(fromA ? i - 1 : i + 1);
            double length = rest.get(fromA ? i - 1 : i);
            Vector3d c = controls.get(i);
            double d = c.distance(leader);
            if (d <= length || d < 1.0e-9) {
                continue;
            }
            Vector3d was = new Vector3d(c);
            c.sub(leader).mul(length / d).add(leader);
            if (c.distance(plugA) >= ANCHOR_KEEP && c.distance(plugB) >= ANCHOR_KEEP) {
                world.resolveAll(c, was, normal);
            }
            previous.get(i).add(new Vector3d(c).sub(was));
        }
    }

    // keeps two nodes no further apart than the wire between them
    private void link(int i, int j, double length, int n) {
        double wi = weight(i, n);
        double wj = weight(j, n);
        if (wi + wj == 0.0) {
            return;
        }
        Vector3d p = controls.get(i);
        Vector3d q = controls.get(j);
        double d = p.distance(q);
        if (d <= length || d < 1.0e-9) {
            return;
        }
        Vector3d correction = new Vector3d(q).sub(p).mul((d - length) / d / (wi + wj));
        p.add(new Vector3d(correction).mul(wi));
        q.sub(correction.mul(wj));
    }

    // turns the node next to a plug toward the line straight out of the plug, at the distance it already has: the wire
    // leaves the plug straight, but the node is never pushed away, so a plug can still come up to its wire and reel
    // it in
    private void straightenAtPlug(Vector3d plug, int tip, int i, int n) {
        if (weight(i, n) == 0.0) {
            return;
        }
        Vector3d out = new Vector3d(controls.get(tip)).sub(plug);
        if (out.lengthSquared() < 1.0e-9) {
            return;
        }
        out.normalize();
        Vector3d c = controls.get(i);
        double d = c.distance(controls.get(tip));
        Vector3d straight = new Vector3d(out).mul(d).add(controls.get(tip));
        c.lerp(straight, PLUG_STRAIGHT);
    }

    // keeps a node and the one after next at least min apart, so the wire bends in a curve instead of folding
    private void unfold(int i, int k, double min, int n) {
        double wi = weight(i, n);
        double wk = weight(k, n);
        if (wi + wk == 0.0) {
            return;
        }
        Vector3d p = controls.get(i);
        Vector3d q = controls.get(k);
        double d = p.distance(q);
        if (d >= min || d < 1.0e-9) {
            return;
        }
        Vector3d correction = new Vector3d(q).sub(p).mul((d - min) / d / (wi + wk));
        p.add(new Vector3d(correction).mul(wi));
        q.sub(correction.mul(wk));
    }

    // remembers which nodes lie on something, to notice when that goes away
    void sleep(Level level) {
        CableCollision world = new CableCollision(level);
        supported = new boolean[controls.size()];
        for (int i = 1; i < controls.size() - 1; i++) {
            supported[i] = world.touching(controls.get(i));
        }
        for (int i = 0; i < controls.size(); i++) {
            previous.get(i).set(controls.get(i));
        }
    }

    // whether what the sleeping wire lies on went away, or a block was put where the wire is
    boolean supportChanged(Level level) {
        if (supported == null || supported.length != controls.size()) {
            return true;
        }
        CableCollision world = new CableCollision(level);
        Vector3d normal = new Vector3d();
        for (int i = 1; i < controls.size() - 1; i++) {
            Vector3d c = controls.get(i);
            if (supported[i] && !world.touching(c)) {
                return true;
            }
            Vector3d probe = new Vector3d(c);
            world.resolve(probe, c, normal);
            if (probe.distanceSquared(c) > 1.0e-4) {
                return true;
            }
        }
        return false;
    }

    // one side of the hand, between it and a plug, works like a reel at that plug: pulled tight, the plug pays out
    // as much wire as the pull needs, so the wire really comes out of the plug instead of dragging everything along;
    // brought closer, the plug takes the extra back in, so the whole wire gets shorter
    private boolean reelSide(boolean atA, Vector3d plug, double maxLength, boolean mayReel) {
        int from = atA ? 0 : pin;
        int to = atA ? pin : rest.size();
        double length = 0.0;
        double laid = 0.0;
        for (int i = from; i < to; i++) {
            length += rest.get(i);
            laid += controls.get(i).distance(controls.get(i + 1));
        }
        // no slack left between hand and plug, or still stretched: the plug pays out. slack lying around is used up
        // first, so pulling drags the wire along until it runs straight, then the wire comes out of the plug. only
        // while the hand moves away from this plug: just picking up a wire that lies straight pays nothing out, or
        // the plug ends would twitch with wire coming out on every tick
        double straight = plug.distance(pinAt);
        double away = straight - plug.distance(lastPinAt);
        if (away > 1.0e-3 && (length < straight * TIGHT || laid > length * PULLED)) {
            int seg = atA ? 0 : rest.size() - 1;
            double grow = Math.min(Math.max(straight * TIGHT - length, (laid - length) * 0.5), maxLength - restLength());
            if (grow > 0.0) {
                rest.set(seg, rest.get(seg) + grow);
                spool(atA, grow);
            }
            return false;
        }
        // wire is only taken in while the hand moves toward this plug, by as much as it came closer: the plug never
        // reels in on its own
        double closer = plug.distance(lastPinAt) - plug.distance(pinAt);
        double want = plug.distance(pinAt) * HOLD_SLACK + HOLD_EXTRA;
        double extra = length - want;
        if (!mayReel || closer <= 1.0e-3 || extra <= REEL_SLACK) {
            return false;
        }
        reelPieces(atA, Math.min(Math.min(extra, closer), HOLD_REEL_PER_TICK));
        return true;
    }

    // the plug end of the wire as the plug moves: the stretch to the first node grows to reach the plug with a
    // little slack, or, while the plug comes back toward that node, shrinks by as much as it came closer
    private boolean plugEnd(boolean atA, Vector3d plug, Vector3d last, double maxLength) {
        int seg = atA ? 0 : rest.size() - 1;
        Vector3d next = controls.get(atA ? 1 : controls.size() - 2);
        double reach = plug.distance(next);
        double want = reach * HOLD_SLACK + HOLD_EXTRA;
        // walking away with the plug lays the wire down straight behind it, like unrolling a real cable: just what
        // reaches, no extra
        if (rest.get(seg) < reach * TIGHT) {
            double grow = Math.min(reach * UNROLL - rest.get(seg), maxLength - restLength());
            if (grow > 0.0) {
                rest.set(seg, rest.get(seg) + grow);
                spool(atA, grow);
            }
            return false;
        }
        double closer = Double.isNaN(last.x) ? 0.0 : last.distance(next) - reach;
        double extra = rest.get(seg) - want;
        if (closer <= 1.0e-3 || extra <= 0.0) {
            return false;
        }
        reelPieces(atA, Math.min(Math.min(extra, closer), HOLD_REEL_PER_TICK));
        return true;
    }

    // reels in amount at one plug, in pieces no longer than the stretch there, so whole nodes can go in one tick
    private void reelPieces(boolean atA, double amount) {
        double left = amount;
        for (int guard = 0; left > 1.0e-6 && guard < 16; guard++) {
            int seg = atA ? 0 : rest.size() - 1;
            double piece = Math.min(left, Math.max(rest.get(seg) - MIN_STRETCH * 0.5, 0.05));
            int before = controls.size();
            reelIn(atA, piece);
            left -= piece;
            if (controls.size() == before && rest.get(seg) <= MIN_STRETCH) {
                break;
            }
        }
    }

    // wire that came out of (positive) or went into (negative) a plug, kept as where along the wire the drawn points
    // sit, so they stay on the same bit of wire
    private void spool(boolean atA, double amount) {
        if (atA) {
            spoolA += amount;
        } else {
            spoolB += amount;
        }
    }

    // the drawn points along the curve, step apart. they stay fixed on the wire itself: wire coming out of plug A
    // moves them away from it, wire going in takes them in, so paying out and reeling in don't make every point
    // slide along the wire and the wire doesn't wobble. measured from plug A: wire out of plug B only
    // adds or drops points at B's end
    private List<Vector3d> sampleWire(List<Vector3d> curve, double step) {
        int n = curve.size();
        double[] arc = new double[n];
        for (int i = 1; i < n; i++) {
            arc[i] = arc[i - 1] + curve.get(i).distance(curve.get(i - 1));
        }
        double total = arc[n - 1];
        // the bit of wire at u along the curve is the bit at u - spoolA along the wire itself; the points sit at whole
        // steps of that, and the step number of the first is sent along so the client keeps each point's history
        double turns = Math.floor(spoolA / step);
        double phase = spoolA - turns * step;
        List<Double> at = new ArrayList<>();
        at.add(0.0);
        int first = Integer.MIN_VALUE;
        int j0 = 0;
        for (double u = phase; u < total - 1.0e-4; u = phase + (++j0) * step) {
            if (u > 1.0e-4) {
                if (first == Integer.MIN_VALUE) {
                    first = j0 - (int) turns;
                }
                at.add(u);
            }
        }
        at.add(total);
        firstId = first;
        List<Vector3d> out = new ArrayList<>(at.size());
        int j = 1;
        for (double want : at) {
            while (j < n - 1 && arc[j] < want) {
                j++;
            }
            double span = arc[j] - arc[j - 1];
            double f = span < 1.0e-9 ? 0.0 : Math.max(0.0, Math.min(1.0, (want - arc[j - 1]) / span));
            out.add(new Vector3d(curve.get(j - 1)).lerp(curve.get(j), f));
        }
        out.get(0).set(curve.get(0));
        out.get(out.size() - 1).set(curve.get(n - 1));
        return out;
    }

    // takes wire back in at one plug: the stretch next to it shrinks, and a node that ends up right at the plug goes
    private void reelIn(boolean atA, double amount) {
        int seg = atA ? 0 : rest.size() - 1;
        rest.set(seg, rest.get(seg) - amount);
        spool(atA, -amount);
        if (rest.get(seg) >= MIN_STRETCH) {
            return;
        }
        int node = atA ? 1 : controls.size() - 2;
        if (rest.size() > 2 && !fixed(node)) {
            int next = atA ? 1 : seg - 1;
            rest.set(next, rest.get(next) + Math.max(0.0, rest.get(seg)));
            rest.remove(seg);
            controls.remove(node);
            previous.remove(node);
            removedAt(node);
        } else {
            rest.set(seg, MIN_STRETCH);
        }
    }

    // soft right at the plug, then stiffer node by node until the normal stiffness: no sudden stiff part a few nodes
    // out that holds the wire up in a hump before it can sag down
    private static double bend(int i, int j, int n, double normal, double nearPlug) {
        int fromPlug = Math.min(i, n - 1 - j);
        if (fromPlug <= 1) {
            return nearPlug;
        }
        if (fromPlug >= PLUG_RAMP) {
            return normal;
        }
        return nearPlug + (normal - nearPlug) * (fromPlug - 1) / (double) (PLUG_RAMP - 1);
    }

    // nodes from a plug over which the stiffness grows back to normal
    private static final int PLUG_RAMP = 6;

    // held in hand: the node goes where the hand puts it, the wire doesn't move it
    boolean fixed(int i) {
        return i == pin;
    }

    // pulls the wire through each rope connector: the point of the wire nearest the connector is moved onto it,
    // shared by the two nodes around it by how near each is. only sideways, along the wire it slides freely
    private void threadHooks(int n) {
        for (Hook h : hooks) {
            int best = -1;
            double bestT = 0.0;
            double bestD = Double.MAX_VALUE;
            // only the stretches next to the one it ran through last: it slides along from one to the next and never
            // jumps across to another part of the wire that happens to pass close by
            int lo = 0;
            int hi = n - 2;
            if (h.node >= 1 && h.node <= n - 2) {
                lo = Math.max(0, h.node - 2);
                hi = Math.min(n - 2, h.node + 1);
            }
            for (int k = lo; k <= hi; k++) {
                Vector3d p = controls.get(k);
                Vector3d d = new Vector3d(controls.get(k + 1)).sub(p);
                double len2 = d.lengthSquared();
                double t = len2 < 1.0e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, new Vector3d(h.at).sub(p).dot(d) / len2));
                double dist = new Vector3d(d).mul(t).add(p).distanceSquared(h.at);
                if (dist < bestD) {
                    bestD = dist;
                    best = k;
                    bestT = t;
                }
            }
            if (best < 0) {
                continue;
            }
            h.node = Math.max(1, Math.min(n - 2, bestT < 0.5 ? best : best + 1));
            double w0 = weight(best, n) * (1.0 - bestT);
            double w1 = weight(best + 1, n) * bestT;
            double sum = w0 * (1.0 - bestT) + w1 * bestT;
            if (sum < 1.0e-9) {
                continue;
            }
            Vector3d point = new Vector3d(controls.get(best + 1)).sub(controls.get(best)).mul(bestT).add(controls.get(best));
            Vector3d corr = new Vector3d(h.at).sub(point).div(sum);
            controls.get(best).add(new Vector3d(corr).mul(w0));
            controls.get(best + 1).add(new Vector3d(corr).mul(w1));
        }
    }

    // right at a rope connector the wire goes through its block, it isn't pushed out of it there
    private boolean nearHook(Vector3d c) {
        for (Hook h : hooks) {
            if (c.distanceSquared(h.at) < HOOK_FREE * HOOK_FREE) {
                return true;
            }
        }
        return false;
    }

    private static final double HOOK_FREE = 0.75;

    Hook hookAt(int i) {
        for (Hook h : hooks) {
            if (h.node == i) {
                return h;
            }
        }
        return null;
    }

    // a node was taken out at i or put in at i, the held and hung nodes behind it move along
    private void removedAt(int i) {
        if (pin > i) {
            pin--;
        }
        for (Hook h : hooks) {
            if (h.node > i) {
                h.node--;
            }
        }
    }

    private void insertedAt(int i) {
        if (pin >= i) {
            pin++;
        }
        for (Hook h : hooks) {
            if (h.node >= i) {
                h.node++;
            }
        }
    }

    // a stretch that grew long gets a node in its middle, nodes crowded together are merged
    private void split() {
        for (int i = 1; i + 1 < controls.size() && rest.size() > 2; i++) {
            if (!fixed(i) && rest.get(i - 1) + rest.get(i) < MERGE_AT * 2.0) {
                rest.set(i - 1, rest.get(i - 1) + rest.get(i));
                rest.remove(i);
                controls.remove(i);
                previous.remove(i);
                removedAt(i);
                i--;
            }
        }
        for (int i = 0; i < rest.size(); i++) {
            if (rest.get(i) > SPLIT_AT) {
                Vector3d mid = new Vector3d(controls.get(i)).add(controls.get(i + 1)).mul(0.5);
                Vector3d midPrev = new Vector3d(previous.get(i)).add(previous.get(i + 1)).mul(0.5);
                double half = rest.get(i) * 0.5;
                controls.add(i + 1, mid);
                previous.add(i + 1, midPrev);
                rest.set(i, half);
                rest.add(i + 1, half);
                insertedAt(i + 1);
            }
        }
    }
}
