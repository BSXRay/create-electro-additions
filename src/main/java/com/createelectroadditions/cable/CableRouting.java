package com.createelectroadditions.cable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.List;

// how long the wire is when pulled tight along the way it's actually laid. a wire wrapped around a pillar or
// draped over a wall needs more than the straight line between the nozzles, reeling it in to that straight
// line would drag it into the blocks. the rope's own points are pulled taut like a string: each step jumps
// ahead to the farthest point it can still see without a block in between.
public final class CableRouting {

    private CableRouting() {
    }

    public static double tautLength(Level level, Vector3dc start, List<Vector3d> points, Vector3dc end) {
        int n = points.size();
        if (n < 2) {
            return start.distance(end);
        }
        Vec3[] path = new Vec3[n];
        for (int i = 0; i < n; i++) {
            Vector3dc p = i == 0 ? start : i == n - 1 ? end : points.get(i);
            path[i] = new Vec3(p.x(), p.y(), p.z());
        }
        double length = 0.0;
        int i = 0;
        while (i < n - 1) {
            int j = i + 1;
            while (j + 1 < n && clear(level, path[i], path[j + 1])) {
                j++;
            }
            length += path[i].distanceTo(path[j]);
            i = j;
        }
        return length;
    }

    // no block between the two points. the blocks the points themselves sit in are skipped, the ends hang inside
    // the nozzle or a socket hatch and the rope may rest right against a block
    private static boolean clear(Level level, Vec3 from, Vec3 to) {
        if (from.distanceToSqr(to) < 1.0e-6) {
            return true;
        }
        BlockPos fromPos = BlockPos.containing(from);
        BlockPos toPos = BlockPos.containing(to);
        Boolean blocked = BlockGetter.traverseBlocks(from, to, level, (lvl, pos) -> {
            if (pos.equals(fromPos) || pos.equals(toPos)) {
                return null;
            }
            BlockState state = lvl.getBlockState(pos);
            VoxelShape shape = state.getCollisionShape(lvl, pos);
            if (shape.isEmpty()) {
                return null;
            }
            BlockHitResult hit = shape.clip(from, to, pos);
            return hit != null ? Boolean.TRUE : null;
        }, lvl -> Boolean.FALSE);
        return !blocked;
    }
}
