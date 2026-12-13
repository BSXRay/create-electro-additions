package com.createelectroadditions.cable;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

// the wire as a spline while it is held: a few control points, the plugs at both ends and the hand somewhere in
// between, with a smooth curve running through all of them. moving the hand only reshapes the curve up to the
// neighbouring control points, the rest of the wire keeps the curves it had.
public final class CableSpline {

    // how far the simplified control polygon may stray from the wire, smaller keeps more of its curves
    private static final double SIMPLIFY_TOLERANCE = 0.5;
    // control points this close to the hand would make a kink right next to it
    private static final double CLEAR_AROUND_HAND = 1.5;
    // spacing of the points sampled along the curve
    private static final double SAMPLE_STEP = 0.25;
    // a light evening out of the control points
    private static final int RELAX_PASSES = 2;
    private static final double RELAX_STRENGTH = 0.5;
    // a turn sharper than about 50 degrees counts as a corner
    private static final double SHARP_COS = 0.64;

    private CableSpline() {
    }

    // control points for a wire lying along points, with the grabbed point at index grabbed among them.
    // returns the control points, the grabbed one's position in the list is written to handSlot[0]
    public static List<Vector3d> controls(List<Vector3d> points, int grabbed, int[] handSlot) {
        int n = points.size();
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        simplify(points, 0, n - 1, keep);
        Vector3d hand = points.get(grabbed);
        List<Vector3d> controls = new ArrayList<>();
        int slot = -1;
        for (int i = 0; i < n; i++) {
            boolean end = i == 0 || i == n - 1;
            if (i == grabbed) {
                slot = controls.size();
                controls.add(new Vector3d(hand));
                continue;
            }
            if (keep[i] && (end || points.get(i).distance(hand) >= CLEAR_AROUND_HAND)) {
                controls.add(new Vector3d(points.get(i)));
            }
        }
        relax(controls, slot);
        handSlot[0] = slot;
        return controls;
    }

    // indices of the points worth keeping as control points of a wire lying along points: enough to stay close to
    // its shape, and never more than maxGap apart along it
    public static int[] keptIndices(List<Vector3d> points, double maxGap) {
        int n = points.size();
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        simplify(points, 0, n - 1, keep);
        List<Integer> out = new ArrayList<>();
        out.add(0);
        double since = 0.0;
        for (int i = 1; i < n; i++) {
            since += points.get(i).distance(points.get(i - 1));
            boolean lastBeforeGap = i + 1 < n && since + points.get(i + 1).distance(points.get(i)) > maxGap;
            if (keep[i] || lastBeforeGap) {
                out.add(i);
                since = 0.0;
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    // evens out the control points a little so the curve through them has no wobbles, the plugs and the hand stay
    private static void relax(List<Vector3d> controls, int slot) {
        for (int pass = 0; pass < RELAX_PASSES; pass++) {
            List<Vector3d> before = new ArrayList<>(controls.size());
            for (Vector3d c : controls) {
                before.add(new Vector3d(c));
            }
            for (int i = 1; i < controls.size() - 1; i++) {
                if (i == slot) {
                    continue;
                }
                // only sharp corners are rounded, gentle curves stay as they were laid
                if (turnCos(before.get(i - 1), before.get(i), before.get(i + 1)) > SHARP_COS) {
                    continue;
                }
                Vector3d mid = new Vector3d(before.get(i - 1)).add(before.get(i + 1)).mul(0.5);
                controls.get(i).lerp(mid, RELAX_STRENGTH);
            }
        }
    }

    // cosine of the angle the wire turns by at p, 1 when it runs straight on
    public static double turnCos(Vector3d prev, Vector3d p, Vector3d next) {
        Vector3d in = new Vector3d(p).sub(prev);
        Vector3d out = new Vector3d(next).sub(p);
        double len = in.length() * out.length();
        return len < 1.0e-12 ? 1.0 : in.dot(out) / len;
    }

    // the control points with the plug centres put in front and behind, the wire leaves each plug through the first
    // control point straight out of its top
    public static List<Vector3d> withPlugs(Vector3d plugA, List<Vector3d> controls, Vector3d plugB) {
        List<Vector3d> out = new ArrayList<>(controls.size() + 2);
        out.add(plugA);
        out.addAll(controls);
        out.add(plugB);
        return out;
    }

    // the same curve as count points spread evenly along it
    public static List<Vector3d> resample(List<Vector3d> curve, int count) {
        int n = curve.size();
        double[] arc = new double[n];
        for (int i = 1; i < n; i++) {
            arc[i] = arc[i - 1] + curve.get(i).distance(curve.get(i - 1));
        }
        List<Vector3d> out = new ArrayList<>(count);
        int j = 1;
        for (int s = 0; s < count; s++) {
            double want = arc[n - 1] * s / (count - 1);
            while (j < n - 1 && arc[j] < want) {
                j++;
            }
            double span = arc[j] - arc[j - 1];
            double f = span < 1.0e-9 ? 0.0 : Math.max(0.0, Math.min(1.0, (want - arc[j - 1]) / span));
            out.add(new Vector3d(curve.get(j - 1)).lerp(curve.get(j), f));
        }
        out.get(0).set(curve.get(0));
        out.get(count - 1).set(curve.get(n - 1));
        return out;
    }

    // douglas peucker: keeps the points needed to stay within the tolerance of the wire
    private static void simplify(List<Vector3d> points, int from, int to, boolean[] keep) {
        if (to <= from + 1) {
            return;
        }
        Vector3d a = points.get(from);
        Vector3d b = points.get(to);
        double worst = -1.0;
        int at = -1;
        for (int i = from + 1; i < to; i++) {
            double d = distanceToSegment(points.get(i), a, b);
            if (d > worst) {
                worst = d;
                at = i;
            }
        }
        if (worst > SIMPLIFY_TOLERANCE) {
            keep[at] = true;
            simplify(points, from, at, keep);
            simplify(points, at, to, keep);
        }
    }

    private static double distanceToSegment(Vector3d p, Vector3d a, Vector3d b) {
        Vector3d ab = new Vector3d(b).sub(a);
        double len = ab.lengthSquared();
        double t = len < 1.0e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, new Vector3d(p).sub(a).dot(ab) / len));
        return new Vector3d(ab).mul(t).add(a).distance(p);
    }

    // points along a centripetal catmull rom curve through every control point, it never overshoots into loops
    public static List<Vector3d> sample(List<Vector3d> controls) {
        int n = controls.size();
        List<Vector3d> out = new ArrayList<>();
        out.add(new Vector3d(controls.get(0)));
        for (int i = 0; i < n - 1; i++) {
            Vector3d p1 = controls.get(i);
            Vector3d p2 = controls.get(i + 1);
            Vector3d p0 = i > 0 ? controls.get(i - 1) : new Vector3d(p1).mul(2.0).sub(p2);
            Vector3d p3 = i + 2 < n ? controls.get(i + 2) : new Vector3d(p2).mul(2.0).sub(p1);
            int steps = Math.max(1, (int) Math.ceil(p1.distance(p2) / SAMPLE_STEP));
            for (int s = 1; s <= steps; s++) {
                Vector3d q = centripetal(p0, p1, p2, p3, s / (double) steps);
                // never higher or lower than the two control points it runs between: the curve rounds a bend over
                // an edge without bulging up past it, so a wire over a block lies flat on top
                q.y = Math.max(Math.min(p1.y, p2.y), Math.min(Math.max(p1.y, p2.y), q.y));
                out.add(q);
            }
        }
        return out;
    }

    private static Vector3d centripetal(Vector3d p0, Vector3d p1, Vector3d p2, Vector3d p3, double u) {
        double t0 = 0.0;
        double t1 = t0 + knot(p0, p1);
        double t2 = t1 + knot(p1, p2);
        double t3 = t2 + knot(p2, p3);
        double t = t1 + (t2 - t1) * u;
        Vector3d a1 = mix(p0, p1, t0, t1, t);
        Vector3d a2 = mix(p1, p2, t1, t2, t);
        Vector3d a3 = mix(p2, p3, t2, t3, t);
        Vector3d b1 = mix(a1, a2, t0, t2, t);
        Vector3d b2 = mix(a2, a3, t1, t3, t);
        return mix(b1, b2, t1, t2, t);
    }

    private static double knot(Vector3d a, Vector3d b) {
        return Math.max(Math.sqrt(a.distance(b)), 1.0e-4);
    }

    private static Vector3d mix(Vector3d a, Vector3d b, double ta, double tb, double t) {
        double f = (t - ta) / (tb - ta);
        return new Vector3d(a).lerp(b, f);
    }
}
