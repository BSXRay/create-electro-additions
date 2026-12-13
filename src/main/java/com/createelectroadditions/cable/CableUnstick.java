package com.createelectroadditions.cable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;

// finds rope points that ended up inside a block and lifts them back out on top of it. sable can't move single
// rope points, so a stuck wire is built again with the corrected shape, which looks the same apart from the fix.
public final class CableUnstick {

    // how deep a point has to sit in a block to count as stuck, a rope resting on top only touches it
    private static final double DEPTH = 0.03;
    // a lifted point ends up this far above the block it was stuck in
    private static final double CLEARANCE = NozzleCableRope.RADIUS + 0.03;
    // points this close to a nozzle are left alone, the nozzle itself may sit in a socket or device
    private static final double ANCHOR_KEEP = 0.75;
    private static final double MAX_LIFT = 3.0;

    private CableUnstick() {
    }

    public static boolean anyStuck(Level level, List<Vector3d> points, Vector3dc a, Vector3dc b) {
        for (int i = 1; i < points.size() - 1; i++) {
            Vector3d p = points.get(i);
            if (checked(p, a, b) && stuckIn(level, p) != null) {
                return true;
            }
            // a link can cut through a block edge while both its ends lie outside
            Vector3d mid = middle(points.get(i), points.get(i + 1));
            if (i + 1 < points.size() - 1 && checked(mid, a, b) && stuckIn(level, mid) != null) {
                return true;
            }
        }
        return false;
    }

    // copy of the points with every stuck inner point lifted out
    public static List<Vector3d> freed(Level level, List<Vector3d> points, Vector3dc a, Vector3dc b) {
        List<Vector3d> out = new ArrayList<>(points.size());
        for (int i = 0; i < points.size(); i++) {
            Vector3d p = new Vector3d(points.get(i));
            if (i > 0 && i < points.size() - 1 && checked(p, a, b)) {
                lift(level, p);
            }
            out.add(p);
        }
        // links that cut through a block lift both their ends up to its top
        for (int i = 1; i < out.size() - 2; i++) {
            Vector3d mid = middle(out.get(i), out.get(i + 1));
            if (!checked(mid, a, b)) {
                continue;
            }
            AABB box = stuckIn(level, mid);
            if (box != null) {
                double top = box.maxY + CLEARANCE;
                if (top - Math.min(out.get(i).y, out.get(i + 1).y) <= MAX_LIFT) {
                    out.get(i).y = Math.max(out.get(i).y, top);
                    out.get(i + 1).y = Math.max(out.get(i + 1).y, top);
                }
            }
        }
        return out;
    }

    private static Vector3d middle(Vector3dc p, Vector3dc q) {
        return new Vector3d(p).add(q).mul(0.5);
    }

    private static boolean checked(Vector3dc p, Vector3dc a, Vector3dc b) {
        return p.distance(a) > ANCHOR_KEEP && p.distance(b) > ANCHOR_KEEP;
    }

    // lets a point sink by up to dist, it comes to rest lying on whatever is below it and never jumps up
    public static void fall(Level level, Vector3d p, double dist) {
        double target = p.y - dist;
        AABB box = under(level, p.x, target - CLEARANCE, p.z);
        if (box != null) {
            target = Math.max(target, box.maxY + CLEARANCE);
        }
        p.y = Math.min(p.y, target);
    }

    // the collision box at that spot, touching counts
    private static AABB under(Level level, double x, double y, double z) {
        BlockPos pos = BlockPos.containing(x, y, z);
        if (!level.isLoaded(pos)) {
            return null;
        }
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
        for (AABB part : shape.toAabbs()) {
            AABB box = part.move(pos);
            if (x >= box.minX && x <= box.maxX && y >= box.minY && y <= box.maxY && z >= box.minZ && z <= box.maxZ) {
                return box;
            }
        }
        return null;
    }

    // lifts a point that sank into a block back on top of it
    public static void settle(Level level, Vector3d p) {
        lift(level, p);
    }

    // moves the point straight up until it is clear, gives up past MAX_LIFT and leaves it where it was
    private static void lift(Level level, Vector3d p) {
        double startY = p.y;
        for (int step = 0; step < 8; step++) {
            AABB box = stuckIn(level, p);
            if (box == null) {
                return;
            }
            p.y = box.maxY + CLEARANCE;
            if (p.y - startY > MAX_LIFT) {
                p.y = startY;
                return;
            }
        }
    }

    // the collision box the point sits inside, or null when it is free
    private static AABB stuckIn(Level level, Vector3dc p) {
        BlockPos pos = BlockPos.containing(p.x(), p.y(), p.z());
        if (!level.isLoaded(pos)) {
            return null;
        }
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return null;
        }
        for (AABB part : shape.toAabbs()) {
            AABB box = part.move(pos);
            if (p.x() > box.minX + DEPTH && p.x() < box.maxX - DEPTH
                    && p.y() > box.minY + DEPTH && p.y() < box.maxY - DEPTH
                    && p.z() > box.minZ + DEPTH && p.z() < box.maxZ - DEPTH) {
                return box;
            }
        }
        return null;
    }
}
