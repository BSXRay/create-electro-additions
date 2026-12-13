package com.createelectroadditions.cable;

import net.minecraft.world.level.Level;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

// the wire as a spline: a handful of control points with a smooth curve through them. a moved plug pulls new wire
// off its end, so the rest keeps the curves it was laid in; control points sag down and rest on the ground and only
// move when the wire next to them is pulled tight. there is no momentum, so nothing whips, ripples or jiggles
final class CableDrag {

    // how far apart the control points are at most, along the wire
    private static final double CONTROL_GAP = 2.0;
    // how far a control point sinks each tick when nothing holds it up
    private static final double GRAVITY = 0.12;
    private static final int ITERATIONS = 4;
    // still pulled tighter than this after paying out at the plugs, the whole wire pays out
    private static final double PAY_OUT_AT = 1.01;

    final List<Vector3d> controls;
    // length of wire between neighbouring control points
    final List<Double> rest;
    List<Vector3d> current;
    int count;
    int quiet;

    CableDrag(List<Vector3d> points, double length) {
        int[] kept = CableSpline.keptIndices(points, CONTROL_GAP);
        double[] arc = new double[points.size()];
        for (int i = 1; i < points.size(); i++) {
            arc[i] = arc[i - 1] + points.get(i).distance(points.get(i - 1));
        }
        controls = new ArrayList<>(kept.length);
        for (int i : kept) {
            controls.add(new Vector3d(points.get(i)));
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

    double restLength() {
        double sum = 0.0;
        for (double r : rest) {
            sum += r;
        }
        return sum;
    }

    // one tick: the ends go to the plugs, the rest sags and trails behind. returns how far a control point moved
    double tick(Level level, Vector3d a, Vector3d b, double maxLength, boolean movedA, boolean movedB) {
        List<Vector3d> before = new ArrayList<>(controls.size());
        for (Vector3d c : controls) {
            before.add(new Vector3d(c));
        }
        controls.get(0).set(a);
        controls.get(controls.size() - 1).set(b);
        // a plug carried off pulls new wire off its end, the curves further along stay where they are
        if (movedA) {
            payOut(0, maxLength);
        }
        if (movedB) {
            payOut(rest.size() - 1, maxLength);
        }
        split();

        int n = controls.size();
        for (int i = 1; i < n - 1; i++) {
            Vector3d c = controls.get(i);
            CableUnstick.fall(level, c, GRAVITY);
            CableUnstick.settle(level, c);
        }
        for (int it = 0; it < ITERATIONS; it++) {
            for (int i = n - 2; i >= 1; i--) {
                pull(controls.get(i), controls.get(i + 1), rest.get(i));
            }
            for (int i = 1; i <= n - 2; i++) {
                pull(controls.get(i), controls.get(i - 1), rest.get(i - 1));
            }
            for (int i = 1; i < n - 1; i++) {
                CableUnstick.settle(level, controls.get(i));
            }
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

        List<Vector3d> curve = CableSpline.sample(controls);
        count = Math.max(count, (int) Math.ceil(NozzleCables.polylineLength(curve) / NozzleCableRope.SEGMENT) + 1);
        current = CableUnstick.freed(level, CableSpline.resample(curve, count), a, b);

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

    // the wire between a plug and its neighbouring control point grows to reach the plug
    private void payOut(int segment, double maxLength) {
        double reach = controls.get(segment).distance(controls.get(segment + 1));
        double room = maxLength - restLength();
        double grow = Math.min(reach - rest.get(segment), room);
        if (grow > 0.0) {
            rest.set(segment, rest.get(segment) + grow);
        }
    }

    // a stretch that grew long gets a control point in its middle, so it can sag and curve like the rest
    private void split() {
        for (int i = 0; i < rest.size(); i++) {
            if (rest.get(i) > CONTROL_GAP * 2.0) {
                Vector3d mid = new Vector3d(controls.get(i)).add(controls.get(i + 1)).mul(0.5);
                double half = rest.get(i) * 0.5;
                controls.add(i + 1, mid);
                rest.set(i, half);
                rest.add(i + 1, half);
            }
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
