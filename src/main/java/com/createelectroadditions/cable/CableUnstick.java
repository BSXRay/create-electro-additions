package com.createelectroadditions.cable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// finds rope points that ended up inside a block and lifts them back out on top of it. sable can't move single
// rope points, so a stuck wire is built again with the corrected shape, which looks the same apart from the fix.
public final class CableUnstick {

    // how deep a point has to sit in a block to count as stuck, a rope resting on top only touches it
    private static final double DEPTH = 0.03;
    // a lifted point ends up this far above the block it was stuck in
    private static final double CLEARANCE = NozzleCableRope.RADIUS + 0.03;
    private static final int SLIDE_PASSES = 3;
    private static final double UP_BIAS = 0.45;
    private static final double STEP_UP = 1.1;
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
                pushOut(level, p);
            }
            out.add(p);
        }
        // links that cut through a block lift both their ends up to its top
        for (int i = 1; i < out.size() - 2; i++) {
            Vector3d mid = middle(out.get(i), out.get(i + 1));
            if (!checked(mid, a, b)) {
                continue;
            }
            Vector3d pushed = new Vector3d(mid);
            if (pushOut(level, pushed)) {
                Vector3d shift = pushed.sub(mid);
                out.get(i).add(shift);
                out.get(i + 1).add(shift);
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

    // moves a point that sits inside a block out through the nearest side or the top, so a wire led around a block
    // goes around it and one lying on it stays on top. returns whether it moved
    public static boolean pushOut(Level level, Vector3d p) {
        boolean moved = false;
        if (!nearby.isEmpty() && pushOutOfBodies(level, p)) {
            moved = true;
        }
        for (int step = 0; step < 4; step++) {
            AABB box = stuckIn(level, p);
            if (box == null) {
                return moved;
            }
            double west = p.x - box.minX;
            double east = box.maxX - p.x;
            double north = p.z - box.minZ;
            double south = box.maxZ - p.z;
            double up = box.maxY - p.y;
            double side = Math.min(Math.min(west, east), Math.min(north, south));
            double best = Math.min(side, up);
            // a wire lies on top of things: it goes up onto a block unless that is much further than the nearest side,
            // or the block has another one on top. only then is it pushed out sideways, around a wall
            if (up <= side + UP_BIAS && stuckIn(level, new Vector3d(p.x, box.maxY + CLEARANCE, p.z)) == null) {
                best = up;
            }
            if (best == up) {
                p.y = box.maxY + CLEARANCE;
            } else if (best == west) {
                p.x = box.minX - CLEARANCE;
            } else if (best == east) {
                p.x = box.maxX + CLEARANCE;
            } else if (best == north) {
                p.z = box.minZ - CLEARANCE;
            } else {
                p.z = box.maxZ + CLEARANCE;
            }
            moved = true;
        }
        return moved;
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

    // moves p toward to and stops it short of anything in the way, blocks of ships and other sable bodies included:
    // sable makes the vanilla ray hit those too. returns whether it hit something
    // like sweep, but what runs into a surface slides along it instead of stopping, and a wire pulled against a
    // low step climbs onto it, the way a dragged cable rides up over a kerb. true if it touched anything
    public static boolean slide(Level level, Vector3d p, Vector3dc to) {
        Vector3d goal = new Vector3d(to);
        boolean touched = false;
        for (int pass = 0; pass < SLIDE_PASSES; pass++) {
            Vector3d dir = new Vector3d(goal).sub(p);
            double len = dir.length();
            if (len < 1.0e-6) {
                break;
            }
            dir.div(len);
            Vec3 from = new Vec3(p.x, p.y, p.z);
            Vec3 end = new Vec3(goal.x + dir.x * CLEARANCE, goal.y + dir.y * CLEARANCE, goal.z + dir.z * CLEARANCE);
            BlockHitResult hit = level.clip(new ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            if (hit.getType() != HitResult.Type.BLOCK) {
                p.set(goal);
                break;
            }
            touched = true;
            double reach = Math.max(0.0, hit.getLocation().distanceTo(from) - CLEARANCE);
            p.add(new Vector3d(dir).mul(Math.min(reach, len)));
            Vector3d rest = new Vector3d(goal).sub(p);
            Vector3d normal = new Vector3d(hit.getDirection().getStepX(), hit.getDirection().getStepY(), hit.getDirection().getStepZ());
            // only climbing what it is pushed into, not a wall it merely slides along
            if (normal.y == 0.0 && rest.dot(normal) < -0.3 * rest.length() && climb(level, p, rest)) {
                goal.set(p).add(rest.x, 0.0, rest.z);
                continue;
            }
            // what is left of the move, without the part into the surface
            double into = rest.dot(normal);
            if (into < 0.0) {
                rest.sub(new Vector3d(normal).mul(into));
            }
            goal.set(p).add(rest);
        }
        return touched;
    }

    // up onto a step no higher than STEP_UP, if there is room above it: lifts p and returns true
    private static boolean climb(Level level, Vector3d p, Vector3d along) {
        Vector3d flat = new Vector3d(along.x, 0.0, along.z);
        if (flat.length() < 1.0e-3) {
            return false;
        }
        Vector3d up = new Vector3d(p);
        sweep(level, up, new Vector3d(p.x, p.y + STEP_UP, p.z));
        if (up.y - p.y < 0.2) {
            return false;
        }
        // a little way over the step, still blocked: too high to climb
        Vector3d over = new Vector3d(up);
        Vector3d ahead = new Vector3d(flat).normalize(Math.min(0.3, flat.length())).add(up);
        if (sweep(level, over, ahead)) {
            return false;
        }
        p.set(up);
        return true;
    }

    public static boolean sweep(Level level, Vector3d p, Vector3dc to) {
        Vector3d dir = new Vector3d(to).sub(p);
        double len = dir.length();
        if (len < 1.0e-6) {
            return false;
        }
        dir.div(len);
        Vec3 from = new Vec3(p.x, p.y, p.z);
        Vec3 end = new Vec3(to.x() + dir.x * CLEARANCE, to.y() + dir.y * CLEARANCE, to.z() + dir.z * CLEARANCE);
        BlockHitResult hit = level.clip(new ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit.getType() != HitResult.Type.BLOCK) {
            p.set(to);
            return false;
        }
        double reach = Math.max(0.0, hit.getLocation().distanceTo(from) - CLEARANCE);
        p.add(dir.mul(Math.min(reach, len)));
        return true;
    }

    // height of what the point rests on, or NaN when nothing holds it up
    public static double support(Level level, Vector3dc p) {
        Vec3 from = new Vec3(p.x(), p.y(), p.z());
        Vec3 end = new Vec3(p.x(), p.y() - CLEARANCE - 0.06, p.z());
        BlockHitResult hit = level.clip(new ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getLocation().y : Double.NaN;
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
    // --- sable bodies ---

    // the sable bodies around the wire being worked on, ships, contraptions and loose blocks, but not its own two
    // plugs. their blocks sit far away in their plots, so a point is taken into a body's own space to test them
    private static List<SubLevel> nearby = List.of();
    // a body counts as moving once it shifted or turned this much since last tick
    private static final double BODY_MOVE = 1.0e-3;
    private static final double BODY_TURN = 1.0e-7;

    // finds the bodies the wire may touch, within around. null forgets them again
    public static void near(Level level, @Nullable AABB around, @Nullable UUID skipA, @Nullable UUID skipB) {
        if (around == null) {
            nearby = List.of();
            return;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            nearby = List.of();
            return;
        }
        List<SubLevel> found = new ArrayList<>();
        for (SubLevel sub : container.queryIntersecting(new BoundingBox3d(around))) {
            UUID id = sub.getUniqueId();
            if (!sub.isRemoved() && !id.equals(skipA) && !id.equals(skipB)) {
                found.add(sub);
            }
        }
        nearby = found;
    }

    // whether a body near the wire moved since last tick, a ship sailing into it or out from under it
    public static boolean anyBodyMoving() {
        for (SubLevel sub : nearby) {
            Pose3dc was = sub.lastPose();
            Pose3dc now = sub.logicalPose();
            if (was.position().distance(now.position()) > BODY_MOVE
                    || 1.0 - Math.abs(was.orientation().dot(now.orientation())) > BODY_TURN) {
                return true;
            }
        }
        return false;
    }

    // a point lying on a body, or caught inside one, goes along with it from where the body was last tick to where it
    // is now. previous moves the same way, so riding along adds no swing. returns whether it was carried
    public static boolean carry(Level level, Vector3d p, @Nullable Vector3d previous) {
        for (SubLevel sub : nearby) {
            Pose3dc was = sub.lastPose();
            Vector3d local = was.transformPositionInverse(p, new Vector3d());
            Vector3d below = was.transformNormalInverse(new Vector3d(0.0, -(CLEARANCE + 0.1), 0.0), new Vector3d()).add(local);
            if (under(level, below.x, below.y, below.z) == null && stuckIn(level, local) == null) {
                continue;
            }
            Vector3d moved = sub.logicalPose().transformPosition(local, new Vector3d()).sub(p);
            if (moved.lengthSquared() < 1.0e-12) {
                return false;
            }
            p.add(moved);
            if (previous != null) {
                previous.add(moved);
            }
            return true;
        }
        return false;
    }

    // pushOut for the blocks of the nearby bodies: in the body's own space, out through the nearest face, or the face
    // that looks up in the world if that is not much further, so a wire on a deck stays on the deck
    private static boolean pushOutOfBodies(Level level, Vector3d p) {
        boolean moved = false;
        for (SubLevel sub : nearby) {
            Pose3dc pose = sub.logicalPose();
            Vector3d local = pose.transformPositionInverse(p, new Vector3d());
            Vector3d up = pose.transformNormalInverse(new Vector3d(0.0, 1.0, 0.0), new Vector3d());
            boolean pushed = false;
            for (int step = 0; step < 4; step++) {
                AABB box = stuckIn(level, local);
                if (box == null) {
                    break;
                }
                double[] dist = {local.x - box.minX, box.maxX - local.x, local.y - box.minY, box.maxY - local.y,
                        local.z - box.minZ, box.maxZ - local.z};
                double[] upness = {-up.x, up.x, -up.y, up.y, -up.z, up.z};
                int best = 0;
                int top = 0;
                for (int f = 1; f < 6; f++) {
                    if (dist[f] < dist[best]) {
                        best = f;
                    }
                    if (upness[f] > upness[top]) {
                        top = f;
                    }
                }
                if (upness[top] > 0.7 && dist[top] <= dist[best] + UP_BIAS) {
                    best = top;
                }
                switch (best) {
                    case 0 -> local.x = box.minX - CLEARANCE;
                    case 1 -> local.x = box.maxX + CLEARANCE;
                    case 2 -> local.y = box.minY - CLEARANCE;
                    case 3 -> local.y = box.maxY + CLEARANCE;
                    case 4 -> local.z = box.minZ - CLEARANCE;
                    default -> local.z = box.maxZ + CLEARANCE;
                }
                pushed = true;
            }
            if (pushed) {
                pose.transformPosition(local, p);
                moved = true;
            }
        }
        return moved;
    }
}
