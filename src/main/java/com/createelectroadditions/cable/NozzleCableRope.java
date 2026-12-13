package com.createelectroadditions.cable;

import dev.ryanhcode.sable.api.physics.object.rope.RopeHandle;
import dev.ryanhcode.sable.api.physics.object.rope.RopePhysicsObject;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

// sable rope whose segments are one block long except the first, whose length carries the fraction.
// growing or shrinking the cable adds or drops points at the start, the same way loconautics reels its hoses.
public final class NozzleCableRope extends RopePhysicsObject {

    // half the 3/16 thickness of electro energetics' heavily insulated wire
    public static final double RADIUS = 1.5 / 16.0;
    // short links bend smoothly instead of folding into visible kinks
    public static final double SEGMENT = 1.0;
    private static final double MIN_FIRST_SEGMENT = 0.15;
    // how far a nozzle may have moved since saving for the saved shape to still be used
    private static final double RESTORE_TOLERANCE = 1.5;

    private final NozzleCable cable;

    private double firstSegment;
    private double lastFirstSegment;
    private double appliedFirstSegment = -1.0;
    private int lastPointCount;
    private boolean attachmentsApplied;
    // nozzle movement below this does not wake a resting wire
    private static final double ANCHOR_EPSILON_SQR = 1.0e-8;
    private final Vector3d appliedA = new Vector3d();
    private final Vector3d appliedB = new Vector3d();
    @Nullable private volatile Vector3d startOverride;
    @Nullable private volatile Vector3d endOverride;
    @Nullable private volatile Vector3d startPrevious;
    @Nullable private volatile Vector3d endPrevious;

    private NozzleCableRope(NozzleCable cable, List<Vector3d> points, double firstSegment) {
        super(points, RADIUS);
        this.cable = cable;
        this.firstSegment = firstSegment;
        this.lastFirstSegment = firstSegment;
        this.lastPointCount = points.size();
    }

    // lays the rope out straight from a to b, a rest length longer than that straight line makes it sag once it falls
    public static NozzleCableRope build(net.minecraft.world.level.Level level, NozzleCable cable, Vector3dc worldA, Vector3dc worldB) {
        double length = Math.max(cable.length, MIN_FIRST_SEGMENT);
        int whole = (int) Math.floor(length / SEGMENT);
        double first = length - whole * SEGMENT;
        if (first < MIN_FIRST_SEGMENT && whole > 0) {
            whole--;
            first += SEGMENT;
        }
        List<Vector3d> points = restoredShape(cable, worldA, worldB, whole, first, length);
        if (points == null) {
            points = new ArrayList<>();
            points.add(new Vector3d(worldA));
            for (int k = 0; k <= whole; k++) {
                points.add(worldA.lerp(worldB, (first + k * SEGMENT) / length, new Vector3d()));
            }
        }
        // never start inside the ground or a wall, a rope laid out through blocks gets stuck in them
        points = CableUnstick.freed(level, points, worldA, worldB);
        return new NozzleCableRope(cable, points, first);
    }

    // the way the wire lay when it was saved, if it still fits: same point count and the nozzles still where it
    // ended. otherwise null and the wire is laid out straight again
    @Nullable
    // the saved shape, laid onto as many points as the rope needs now. when the count still matches the points are
    // taken as they are, otherwise the saved line is walked and points are set at the rope's link spacing, scaled
    // so they cover the whole saved line. null when nothing fits
    private static List<Vector3d> restoredShape(NozzleCable cable, Vector3dc worldA, Vector3dc worldB,
                                                int whole, double first, double length) {
        int count = whole + 2;
        List<Vector3d> shape = cable.shape;
        if (shape == null || shape.size() < 2
                || shape.get(0).distance(worldA) > RESTORE_TOLERANCE
                || shape.get(shape.size() - 1).distance(worldB) > RESTORE_TOLERANCE) {
            return null;
        }
        List<Vector3d> points = shape.size() == count ? copy(shape) : resample(shape, whole, first, length);
        points.get(0).set(worldA);
        points.get(count - 1).set(worldB);
        return points;
    }

    private static List<Vector3d> copy(List<Vector3d> shape) {
        List<Vector3d> points = new ArrayList<>(shape.size());
        for (Vector3d p : shape) {
            points.add(new Vector3d(p));
        }
        return points;
    }

    private static List<Vector3d> resample(List<Vector3d> shape, int whole, double first, double length) {
        double total = 0.0;
        for (int i = 0; i < shape.size() - 1; i++) {
            total += shape.get(i).distance(shape.get(i + 1));
        }
        double scale = length > 1.0e-6 ? total / length : 0.0;
        List<Vector3d> points = new ArrayList<>(whole + 2);
        points.add(new Vector3d(shape.get(0)));
        int seg = 0;
        double walked = 0.0;
        for (int k = 0; k <= whole; k++) {
            double want = (first + k * SEGMENT) * scale;
            while (seg < shape.size() - 2 && walked + shape.get(seg).distance(shape.get(seg + 1)) < want) {
                walked += shape.get(seg).distance(shape.get(seg + 1));
                seg++;
            }
            Vector3d a = shape.get(seg);
            Vector3d b = shape.get(seg + 1);
            double len = a.distance(b);
            double t = len > 1.0e-9 ? Math.min(1.0, Math.max(0.0, (want - walked) / len)) : 0.0;
            points.add(a.lerp(b, t, new Vector3d()));
        }
        return points;
    }

    // a piece of a wire that is being held: the given points as they lie, first link this long
    public static NozzleCableRope fromPoints(NozzleCable cable, List<Vector3d> points, double first) {
        List<Vector3d> copy = new ArrayList<>(points.size());
        for (Vector3d p : points) {
            copy.add(new Vector3d(p));
        }
        return new NozzleCableRope(cable, copy, Math.max(first, MIN_FIRST_SEGMENT));
    }

    public double firstSegment() {
        return firstSegment;
    }

    // while a player holds the wire it is two ropes: one runs from nozzle a to the hand, the other from the hand to
    // nozzle b. the end at the hand hangs on this point instead of on its nozzle
    // the hand moves once a tick, the physics steps several times in between: each substep the end is set
    // part of the way from last tick's hand to this tick's, so it glides instead of jumping
    public void holdStart(@Nullable Vector3dc hand) {
        startPrevious = startOverride;
        startOverride = hand == null ? null : new Vector3d(hand);
    }

    public void holdEnd(@Nullable Vector3dc hand) {
        endPrevious = endOverride;
        endOverride = hand == null ? null : new Vector3d(hand);
    }

    @Nullable
    private static Vector3d glide(@Nullable Vector3d previous, @Nullable Vector3d current, double partial) {
        if (current == null) {
            return null;
        }
        return previous == null ? current : previous.lerp(current, partial, new Vector3d());
    }

    public NozzleCable cable() {
        return cable;
    }

    public double restLength() {
        return firstSegment + (getPoints().size() - 2) * SEGMENT;
    }

    // moves the rest length to the given value, start is the world point of end a where new points appear
    public void setRestLength(double length, Vector3dc start) {
        double first = length - (getPoints().size() - 2) * SEGMENT;
        while (first > SEGMENT) {
            addPoint(start);
            first -= SEGMENT;
        }
        while (first < MIN_FIRST_SEGMENT && getPoints().size() > 2) {
            removeFirstPoint();
            first += SEGMENT;
        }
        lastFirstSegment = firstSegment;
        firstSegment = Math.max(first, MIN_FIRST_SEGMENT);
    }

    @Override
    public void addPoint(Vector3dc position) {
        super.addPoint(position);
        attachmentsApplied = false;
    }

    @Override
    public void removeFirstPoint() {
        super.removeFirstPoint();
        attachmentsApplied = false;
    }

    // runs before every physics substep, eases the first segment so length changes don't jolt the rope
    public void prePhysicsTick(SubLevelPhysicsSystem system) {
        attachmentsApplied = applyAttachments(system);
        if (getPoints().size() != lastPointCount) {
            lastFirstSegment = firstSegment;
            lastPointCount = getPoints().size();
        }
        double segment = Mth.lerp(system.getPartialPhysicsTick(), lastFirstSegment, firstSegment);
        if (!Mth.equal(segment, appliedFirstSegment)) {
            setFirstSegmentLength(segment);
            appliedFirstSegment = segment;
        }
    }

    // the ends hang on fixed world points that are moved onto the nozzles every substep instead of on the nozzles
    // themselves: the wire follows them but never tugs them along while it reels in or swings
    private boolean applyAttachments(SubLevelPhysicsSystem system) {
        double partial = system.getPartialPhysicsTick();
        Vector3d heldA = glide(startPrevious, startOverride, partial);
        Vector3d heldB = glide(endPrevious, endOverride, partial);
        Vector3d a = heldA != null ? heldA : NozzleCables.anchorWorld(system.getLevel(), cable.subA, cable.posA);
        Vector3d b = heldB != null ? heldB : NozzleCables.anchorWorld(system.getLevel(), cable.subB, cable.posB);
        if (a == null || b == null) {
            return false;
        }
        boolean force = !attachmentsApplied;
        boolean moved = false;
        if (force || a.distanceSquared(appliedA) > ANCHOR_EPSILON_SQR) {
            setAttachment(RopeHandle.AttachmentPoint.START, a, null);
            appliedA.set(a);
            moved = true;
        }
        if (force || b.distanceSquared(appliedB) > ANCHOR_EPSILON_SQR) {
            setAttachment(RopeHandle.AttachmentPoint.END, b, null);
            appliedB.set(b);
            moved = true;
        }
        if (moved && !force) {
            // a resting rope would otherwise keep hanging where the nozzles were
            wakeUp();
        }
        return true;
    }

    // where the wire meets the nozzle, in the nozzle's own plot space
    public static Vector3d localAnchor(BlockPos nozzle) {
        return new Vector3d(nozzle.getX() + 0.5, nozzle.getY() + 0.5, nozzle.getZ() + 0.5);
    }

    @Override
    public void onAddition(SubLevelPhysicsSystem system) {
        super.onAddition(system);
        appliedFirstSegment = firstSegment;
        lastFirstSegment = firstSegment;
        setFirstSegmentLength(firstSegment);
        attachmentsApplied = applyAttachments(system);
    }

    @Override
    public void onRemoved() {
        super.onRemoved();
        attachmentsApplied = false;
    }

    @Override
    public void onUnloaded(dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunkMap holdingChunkMap,
                           net.minecraft.world.level.ChunkPos chunkPos) {
        super.onUnloaded(holdingChunkMap, chunkPos);
        attachmentsApplied = false;
    }
}
