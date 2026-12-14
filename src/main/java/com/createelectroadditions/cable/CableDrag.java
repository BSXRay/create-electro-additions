package com.createelectroadditions.cable;

import net.minecraft.world.level.Level;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

// the wire as a spline: a handful of control points with a smooth curve through them. the control points carry a
// little, strongly damped momentum, so a lifted wire swings out softly and settles instead of snapping or rippling.
// a moved plug pulls new wire off its end and drags the nearest stretch along, the rest keeps the curves it was laid
// in. collisions come from sable's raycast, so the wire rests on ships and other sable bodies as well as the world.
// a wire at rest costs nothing until a plug moves or what it lies on goes away
final class CableDrag {

    // how far apart the control points are at most, along the wire
    private static final double CONTROL_GAP = 1.0;
    // at most this many corner points are added a tick, and only on stretches at least this long
    private static final int MAX_WRAPS = 4;
    private static final double WRAP_MARGIN = 0.35;
    private static final double MERGE_BELOW = 0.5;
    private static final double MIN_WRAP_STRETCH = 0.6;
    private static final double DRAPE_SLACK = 0.02;
    private static final int HOLD_STILL_AFTER = 20;
    private static final double JITTER = 0.06;
    // pull of gravity per tick, and the share of its speed a control point keeps each tick
    private static final double GRAVITY = 0.08;
    private static final double DAMPING = 0.55;
    private static final double MAX_SPEED = 1.0;
    private static final double REST_SPEED = 0.02;
    // how long the swing takes to die away once the plugs are left alone
    private static final int FADE_TICKS = 60;
    private static final int ITERATIONS = 8;
    // share of the wire a moved plug needs that comes off its end, the rest is pulled along behind it
    private static final double PAY_OUT_SHARE = 0.6;
    // how fast a moved plug reels in wire it doesn't need, and how short a stretch gets before its point is dropped
    private static final double REEL_PER_TICK = 0.15;
    // only this much more wire than wanted is reeled in, so paying out and reeling in never fight
    private static final double REEL_SLACK = 0.5;
    private static final double MIN_STRETCH = 0.3;
    // still pulled tighter than this after paying out at the plugs, the whole wire pays out
    private static final double PAY_OUT_AT = 1.01;
    // a little stiffness: corners sharper than about 60 degrees straighten out toward their neighbours
    private static final double STIFF_COS = 0.92;
    private static final double STIFF_RANGE = 0.5;
    private static final double STIFFNESS = 0.35;
    // what a resting point lies on may shift this much before the wire wakes up
    private static final double SUPPORT_SHIFT = 0.05;

    final List<Vector3d> controls;
    // where each control point was last tick, the difference is its speed
    final List<Vector3d> previous;
    // length of wire between neighbouring control points
    final List<Double> rest;
    List<Vector3d> current;
    int count;
    int quiet;
    // ticks since a plug last moved
    int idle;
    // ticks spent awake in a row, for the debug log
    int awake;
    // length of the way between the plugs pulled tight around what is in between, NaN until measured
    double span = Double.NaN;
    // height each control point rested on when the wire went to sleep, NaN for one hanging free
    private double[] support;

    CableDrag(List<Vector3d> points, double length) {
        int[] kept = CableSpline.keptIndices(points, CONTROL_GAP);
        double[] arc = new double[points.size()];
        for (int i = 1; i < points.size(); i++) {
            arc[i] = arc[i - 1] + points.get(i).distance(points.get(i - 1));
        }
        controls = new ArrayList<>(kept.length);
        previous = new ArrayList<>(kept.length);
        for (int i : kept) {
            controls.add(new Vector3d(points.get(i)));
            previous.add(new Vector3d(points.get(i)));
        }
        rest = new ArrayList<>(kept.length - 1);
        for (int i = 0; i + 1 < kept.length; i++) {
            rest.add(Math.max(1.0e-3, arc[kept[i + 1]] - arc[kept[i]]));
        }
        // laid out shorter than the wire is: the slack is spread over it and sags
        double sum = restLength();
        if (length > sum) {
            double scale = length / sum;
            for (int i = 0; i < rest.size(); i++) {
                rest.set(i, rest.get(i) * scale);
            }
        }
        current = new ArrayList<>(points.size());
        for (Vector3d p : points) {
            current.add(new Vector3d(p));
        }
        count = points.size();
    }

    // picks up from a wire laid by hand: these exact control points, so it lies on just as it was let go
    CableDrag(List<Vector3d> laid, List<Vector3d> points) {
        controls = new ArrayList<>(laid.size());
        previous = new ArrayList<>(laid.size());
        for (Vector3d c : laid) {
            controls.add(new Vector3d(c));
            previous.add(new Vector3d(c));
        }
        rest = new ArrayList<>(laid.size() - 1);
        for (int i = 0; i + 1 < laid.size(); i++) {
            rest.add(Math.max(1.0e-3, laid.get(i).distance(laid.get(i + 1))));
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

    // one tick: the ends go to the plugs, the rest swings, sags and trails behind. returns how far a control point moved
    // a and b are where the wire leaves the plugs, plugA and plugB the plug centres
    double tick(Level level, Vector3d a, Vector3d b, Vector3d plugA, Vector3d plugB, double maxLength, boolean movedA,
                boolean movedB, double wanted) {
        // wire lying on a ship or another sable body goes along with it first, before anything else looks at it
        for (int i = 1; i < controls.size() - 1; i++) {
            CableUnstick.carry(level, controls.get(i), previous.get(i));
        }
        List<Vector3d> before = new ArrayList<>(controls.size());
        for (Vector3d c : controls) {
            before.add(new Vector3d(c));
        }
        controls.get(0).set(a);
        controls.get(controls.size() - 1).set(b);
        // a plug carried off pulls new wire off its end, part of the way: the nearest stretch comes along
        if (movedA) {
            payOut(0, maxLength);
        }
        if (movedB) {
            payOut(rest.size() - 1, maxLength);
        }
        // more wire out than the way between the plugs needs: a moved plug reels the extra back in
        if (wanted > 0.0 && restLength() > wanted + REEL_SLACK) {
            if (movedA) {
                reelIn(true, Math.min(REEL_PER_TICK, restLength() - wanted));
            }
            if (movedB && restLength() > wanted) {
                reelIn(false, Math.min(REEL_PER_TICK, restLength() - wanted));
            }
        }
        split();

        boolean[] resting = new boolean[controls.size()];
        // a point that ended up inside a block, from an old save or a block placed onto the wire, is put back out first:
        // every move below starts with a ray, which can't leave a block it starts in
        for (int i = 1; i < controls.size() - 1; i++) {
            if (CableUnstick.pushOut(level, controls.get(i))) {
                previous.get(i).set(controls.get(i));
            }
        }
        // left alone, the swing dies away over a few seconds whatever happens
        idle = movedA || movedB ? 0 : idle + 1;
        double damping = DAMPING * Math.max(0.0, 1.0 - idle / (double) FADE_TICKS);
        int n = controls.size();
        // momentum and gravity, stopped by whatever is in the way
        Vector3d target = new Vector3d();
        for (int i = 1; i < n - 1; i++) {
            Vector3d c = controls.get(i);
            Vector3d prev = previous.get(i);
            Vector3d velocity = new Vector3d(c).sub(prev).mul(damping);
            // the last trace of a swing is dropped, so the wire comes to a full stop instead of trembling
            if (velocity.lengthSquared() < REST_SPEED * REST_SPEED) {
                velocity.zero();
            }
            velocity.y -= GRAVITY;
            if (velocity.length() > MAX_SPEED) {
                velocity.normalize(MAX_SPEED);
            }
            prev.set(c);
            target.set(c).add(velocity);
            if (CableUnstick.sweep(level, c, target)) {
                // lying on something: it grips and doesn't slide on
                prev.set(c);
                resting[i] = true;
            }
        }
        // the wire holds together and resists sharp bends. worked out freely first, then each point moves there along
        // a ray, so nothing is ever pushed into a block or a wall and needs pushing back out
        List<Vector3d> free = new ArrayList<>(n);
        for (Vector3d c : controls) {
            free.add(new Vector3d(c));
        }
        // each stretch pulls both its ends toward each other by the same amount, the plugs don't give way. run from
        // alternating sides so the wire doesn't lean toward one plug and swing back and forth between them
        for (int it = 0; it < ITERATIONS; it++) {
            boolean forward = (it & 1) == 0;
            for (int k = 0; k < n - 1; k++) {
                int i = forward ? k : n - 2 - k;
                link(free.get(i), free.get(i + 1), rest.get(i), i > 0, i + 1 < n - 1);
            }
        }
        for (int i = 1; i < n - 1; i++) {
            CableUnstick.slide(level, controls.get(i), free.get(i));
        }
        // sharp bends ease toward a curve, once a tick and gently. this only shapes the wire, it adds no swing, so it
        // settles into a balance with gravity instead of pumping the wire up and down
        List<Vector3d> eased = new ArrayList<>(n);
        for (Vector3d c : controls) {
            eased.add(new Vector3d(c));
        }
        stiffen(eased, resting, -1);
        Vector3d was = new Vector3d();
        for (int i = 1; i < n - 1; i++) {
            Vector3d c = controls.get(i);
            was.set(c);
            CableUnstick.slide(level, c, eased.get(i));
            previous.get(i).add(c).sub(was);
        }
        drape(level);
        wrap(level);
        n = controls.size();
        // left alone, a wire that the blocks keep stretched takes the length it lies in: otherwise its pull fights the
        // blocks and gravity every tick and the wire never stops trembling
        if (!movedA && !movedB) {
            relax(maxLength);
        }
        // at full length and still stretched: the plugs drag the wire along
        if (movedA || movedB) {
            double stretched = 0.0;
            for (int i = 0; i < n - 1; i++) {
                stretched += controls.get(i).distance(controls.get(i + 1));
            }
            double length = restLength();
            if (stretched > length * PAY_OUT_AT) {
                double scale = Math.min(maxLength, stretched) / length;
                if (scale > 1.0) {
                    for (int i = 0; i < rest.size(); i++) {
                        rest.set(i, rest.get(i) * scale);
                    }
                }
            }
        }

        // a while after the plugs last moved, the little to-and-fro the wire still does against blocks is cut off: a
        // point that would only shift a hair stays where it was, so a wire that has found its place lies still
        if (idle > HOLD_STILL_AFTER && before.size() == controls.size()) {
            for (int i = 1; i < controls.size() - 1; i++) {
                if (before.get(i).distance(controls.get(i)) < JITTER) {
                    controls.get(i).set(before.get(i));
                    previous.get(i).set(before.get(i));
                }
            }
        }
        List<Vector3d> curve = CableSpline.sample(CableSpline.withPlugs(plugA, controls, plugB));
        count = Math.max(count, (int) Math.ceil(NozzleCables.polylineLength(curve) / NozzleCableRope.SEGMENT) + 1);
        current = CableUnstick.freed(level, CableSpline.resample(curve, count), plugA, plugB);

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

    // a stretch that cuts through a block gets a new control point just outside it, at the corner the wire would
    // run around. so a wire led past a block bends around it instead of riding up over it
    // nothing holds a bit of wire up above the line between its neighbours unless something is under it: such a hump
    // drops onto whatever is below, down to that line at most. a wire over a block keeps lying on the block
    private void relax(double maxLength) {
        double total = restLength();
        for (int i = 0; i < rest.size() && i + 1 < controls.size(); i++) {
            double d = controls.get(i).distance(controls.get(i + 1));
            double extra = d - rest.get(i);
            if (extra <= 0.0) {
                continue;
            }
            extra = Math.min(extra, maxLength - total);
            if (extra <= 0.0) {
                return;
            }
            rest.set(i, rest.get(i) + extra);
            total += extra;
        }
    }

    private void drape(Level level) {
        int n = controls.size();
        Vector3d was = new Vector3d();
        for (int i = 1; i < n - 1; i++) {
            Vector3d prev = controls.get(i - 1);
            Vector3d c = controls.get(i);
            Vector3d next = controls.get(i + 1);
            double toPrev = Math.hypot(c.x - prev.x, c.z - prev.z);
            double toNext = Math.hypot(c.x - next.x, c.z - next.z);
            double t = toPrev + toNext < 1.0e-6 ? 0.5 : toPrev / (toPrev + toNext);
            double chord = prev.y + (next.y - prev.y) * t;
            if (c.y <= chord + DRAPE_SLACK) {
                continue;
            }
            was.set(c);
            CableUnstick.sweep(level, c, new Vector3d(c.x, chord, c.z));
            previous.get(i).add(c).sub(was);
        }
    }

    private void wrap(Level level) {
        int added = 0;
        for (int i = 0; i + 1 < controls.size() && added < MAX_WRAPS; i++) {
            if (rest.get(i) < MIN_WRAP_STRETCH) {
                continue;
            }
            Vector3d p = controls.get(i);
            Vector3d q = controls.get(i + 1);
            Vector3d middle = new Vector3d(p).add(q).mul(0.5);
            Vector3d corner = new Vector3d(middle);
            if (!CableUnstick.pushOut(level, corner)) {
                continue;
            }
            // a little further out, so the wire rounds the corner in a wider bend instead of scraping it
            // the extra room is only sideways, around a wall. over the top the wire lies right on the block, not on a hump
            Vector3d outward = new Vector3d(corner).sub(middle);
            outward.y = 0.0;
            if (outward.lengthSquared() > 1.0e-4) {
                Vector3d wider = new Vector3d(outward).normalize(WRAP_MARGIN).add(corner);
                if (!CableUnstick.pushOut(level, new Vector3d(wider))) {
                    corner.set(wider);
                }
            }
            double toP = corner.distance(p);
            double toQ = corner.distance(q);
            double share = toP + toQ < 1.0e-9 ? 0.5 : toP / (toP + toQ);
            double length = rest.get(i);
            controls.add(i + 1, corner);
            previous.add(i + 1, new Vector3d(corner));
            rest.set(i, length * share);
            rest.add(i + 1, length * (1.0 - share));
            added++;
            i++;
        }
    }

    // remembers what each control point lies on, for noticing when it goes away
    void sleep(Level level) {
        support = new double[controls.size()];
        for (int i = 1; i < controls.size() - 1; i++) {
            support[i] = CableUnstick.support(level, controls.get(i));
        }
        for (int i = 0; i < controls.size(); i++) {
            previous.get(i).set(controls.get(i));
        }
    }

    // whether what the sleeping wire lies on moved or went away, like a ship sailing off beneath it
    boolean supportChanged(Level level) {
        if (support == null || support.length != controls.size()) {
            return true;
        }
        for (int i = 1; i < controls.size() - 1; i++) {
            if (Double.isNaN(support[i])) {
                continue;
            }
            double now = CableUnstick.support(level, controls.get(i));
            if (Double.isNaN(now) || Math.abs(now - support[i]) > SUPPORT_SHIFT) {
                return true;
            }
        }
        return false;
    }

    // the wire between a plug and its neighbouring control point grows part of the way to reach the plug
    private void payOut(int segment, double maxLength) {
        double reach = controls.get(segment).distance(controls.get(segment + 1));
        double room = maxLength - restLength();
        double grow = Math.min((reach - rest.get(segment)) * PAY_OUT_SHARE, room);
        if (grow > 0.0) {
            rest.set(segment, rest.get(segment) + grow);
        }
    }

    // takes wire back in at one plug, the stretch next to it shrinks and a control point that ends up right at the
    // plug is dropped
    private void reelIn(boolean atA, double amount) {
        int seg = atA ? 0 : rest.size() - 1;
        rest.set(seg, rest.get(seg) - amount);
        if (rest.get(seg) < MIN_STRETCH && rest.size() > 1) {
            int next = atA ? 1 : seg - 1;
            int control = atA ? 1 : controls.size() - 2;
            rest.set(next, rest.get(next) + Math.max(0.0, rest.get(seg)));
            rest.remove(seg);
            controls.remove(control);
            previous.remove(control);
        } else if (rest.get(seg) < MIN_STRETCH) {
            rest.set(seg, MIN_STRETCH);
        }
    }

    // bends sharper than the wire likes are eased toward a curve, so a lifted plug doesn't leave a right angle
    // a heavy power cable doesn't bend tighter than about two and a half blocks: any bend sharper than that is eased
    // toward a wider arc. a point lying on something only eases sideways, so the cable still drapes over edges.
    // fixed is a point that stays put, the one in a hand, or -1
    static void stiffen(List<Vector3d> controls, boolean[] resting, int fixed) {
        int n = controls.size();
        for (int i = 1; i < n - 1; i++) {
            if (i == fixed) {
                continue;
            }
            Vector3d prev = controls.get(i - 1);
            Vector3d c = controls.get(i);
            Vector3d next = controls.get(i + 1);
            // the sharper the bend, the more it eases, with no threshold to flip back and forth across
            double sharpness = (STIFF_COS - CableSpline.turnCos(prev, c, next)) / STIFF_RANGE;
            if (sharpness > 0.0) {
                Vector3d mid = new Vector3d(prev).add(next).mul(0.5);
                double y = c.y;
                c.lerp(mid, STIFFNESS * Math.min(1.0, sharpness));
                if (resting != null && resting[i]) {
                    c.y = y;
                }
            }
        }
    }

    // a stretch that grew long gets a control point in its middle, so it can sag and curve like the rest
    private void split() {
        // control points crowded closer than this together are merged again, so they don't pile up over time
        for (int i = 1; i + 1 < controls.size() && rest.size() > 2; i++) {
            if (rest.get(i - 1) + rest.get(i) < MERGE_BELOW) {
                rest.set(i - 1, rest.get(i - 1) + rest.get(i));
                rest.remove(i);
                controls.remove(i);
                previous.remove(i);
                i--;
            }
        }
        for (int i = 0; i < rest.size(); i++) {
            if (rest.get(i) > CONTROL_GAP * 2.0) {
                Vector3d mid = new Vector3d(controls.get(i)).add(controls.get(i + 1)).mul(0.5);
                double half = rest.get(i) * 0.5;
                controls.add(i + 1, mid);
                previous.add(i + 1, new Vector3d(mid));
                rest.set(i, half);
                rest.add(i + 1, half);
            }
        }
    }

    // keeps two neighbouring points within length of each other, each giving way by the same share
    private static void link(Vector3d p, Vector3d q, double length, boolean pMoves, boolean qMoves) {
        if (!pMoves && !qMoves) {
            return;
        }
        double d = p.distance(q);
        if (d <= length || d < 1.0e-9) {
            return;
        }
        Vector3d correction = new Vector3d(q).sub(p).mul((d - length) / d / ((pMoves ? 1 : 0) + (qMoves ? 1 : 0)));
        if (pMoves) {
            p.add(correction);
        }
        if (qMoves) {
            q.sub(correction);
        }
    }

    // keeps p within length of anchor
    private static void pull(Vector3d p, Vector3d anchor, double length) {
        double d = p.distance(anchor);
        if (d > length && d > 1.0e-9) {
            p.sub(anchor).mul(length / d).add(anchor);
        }
    }
}
