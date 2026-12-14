package com.createelectroadditions.cable;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;

// the wire against the blocks of the world, worked out from their collision boxes directly, no rays. a wire node is a
// ball of the wire's radius, so each box counts as grown by that radius. sable bodies are handled the same way in
// their own space. one instance lives for one tick of one wire and keeps the boxes it looked up
final class CableCollision {

    static final double RADIUS = NozzleCableRope.RADIUS;
    // a node pushed out of a box ends up this far outside it, so it sits on the surface and not in it
    private static final double SKIN = 1.0e-4;
    // a node stuck deep in a block goes up onto it rather than out a side, unless the side is this much closer
    private static final double UP_BIAS = 0.3;
    private static final AABB[] NONE = new AABB[0];

    private final Level level;
    private final Long2ObjectOpenHashMap<AABB[]> boxes = new Long2ObjectOpenHashMap<>();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    // blocks the wire goes right through, the rope connectors it hangs on
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet ignored = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    CableCollision(Level level) {
        this.level = level;
    }

    void ignore(BlockPos pos) {
        ignored.add(pos.asLong());
        boxes.remove(pos.asLong());
    }

    // the collision boxes of the block at x y z in world space, nothing when it isn't loaded
    private AABB[] boxes(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        AABB[] found = boxes.get(key);
        if (found == null) {
            cursor.set(x, y, z);
            found = NONE;
            if (!ignored.contains(key) && level.isLoaded(cursor)) {
                VoxelShape shape = level.getBlockState(cursor).getCollisionShape(level, cursor);
                if (!shape.isEmpty()) {
                    found = shape.toAabbs().stream().map(b -> b.move(x, y, z)).toArray(AABB[]::new);
                }
            }
            boxes.put(key, found);
        }
        return found;
    }

    // moves p out of every block it overlaps. from is where it was before this step: it leaves a block through the side
    // it came in by, so a node falling onto a block lands on top and one pushed against a wall stays in front of it,
    // and a node on an edge never flips between the top and the side. a node that was already inside goes out the
    // nearest way, up preferred. normal gets the direction it was pushed out to, zero when it touched nothing
    boolean resolve(Vector3d p, Vector3dc from, Vector3d normal) {
        normal.zero();
        boolean touched = false;
        for (int pass = 0; pass < 3; pass++) {
            boolean moved = false;
            int x0 = Mth.floor(p.x - RADIUS);
            int x1 = Mth.floor(p.x + RADIUS);
            int y0 = Mth.floor(p.y - RADIUS - 0.5);
            int y1 = Mth.floor(p.y + RADIUS);
            int z0 = Mth.floor(p.z - RADIUS);
            int z1 = Mth.floor(p.z + RADIUS);
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    for (int z = z0; z <= z1; z++) {
                        for (AABB box : boxes(x, y, z)) {
                            if (pushOut(p, from, box, normal)) {
                                moved = true;
                            }
                        }
                    }
                }
            }
            if (!moved) {
                break;
            }
            touched = true;
        }
        if (touched && normal.lengthSquared() > 1.0e-12) {
            normal.normalize();
        }
        return touched;
    }

    // resolve against the blocks of the sable bodies near the wire (see CableUnstick.near): p and from are taken into
    // each body's own space, where its blocks sit in their plot, resolved there exactly like world blocks and
    // taken back. no rays. normal gets the push direction in the world, added to what it held
    boolean resolveBodies(Vector3d p, Vector3dc from, Vector3d normal) {
        boolean hit = false;
        for (SubLevel sub : CableUnstick.bodies()) {
            Pose3dc pose = sub.logicalPose();
            Vector3d local = pose.transformPositionInverse(p, new Vector3d());
            Vector3d localFrom = pose.transformPositionInverse(new Vector3d(from), new Vector3d());
            Vector3d localNormal = new Vector3d();
            if (resolve(local, localFrom, localNormal)) {
                pose.transformPosition(local, p);
                normal.add(pose.transformNormal(localNormal, new Vector3d()));
                hit = true;
            }
        }
        if (hit && normal.lengthSquared() > 1.0e-12) {
            normal.normalize();
        }
        return hit;
    }

    // world blocks and sable bodies both
    boolean resolveAll(Vector3d p, Vector3dc from, Vector3d normal) {
        boolean hit = resolve(p, from, normal);
        return resolveBodies(p, from, normal) || hit;
    }

    // whether p lies on something or presses against it: any block within a hair of its surface
    boolean touching(Vector3dc p) {
        Vector3d probe = new Vector3d(p.x(), p.y() - 0.05, p.z());
        Vector3d ignored = new Vector3d();
        return resolve(probe, p, ignored);
    }

    private static boolean pushOut(Vector3d p, Vector3dc from, AABB box, Vector3d normal) {
        double minX = box.minX - RADIUS;
        double maxX = box.maxX + RADIUS;
        double minY = box.minY - RADIUS;
        double maxY = box.maxY + RADIUS;
        double minZ = box.minZ - RADIUS;
        double maxZ = box.maxZ + RADIUS;
        if (p.x <= minX || p.x >= maxX || p.y <= minY || p.y >= maxY || p.z <= minZ || p.z >= maxZ) {
            return false;
        }
        // the side it came in by: of the sides from lies outside of, the one the way from there crosses last
        int face = -1;
        double latest = -1.0;
        double[] entry = new double[6];
        entry[0] = from.x() <= minX ? cross(from.x(), p.x, minX) : -1.0;
        entry[1] = from.x() >= maxX ? cross(from.x(), p.x, maxX) : -1.0;
        entry[2] = from.y() <= minY ? cross(from.y(), p.y, minY) : -1.0;
        entry[3] = from.y() >= maxY ? cross(from.y(), p.y, maxY) : -1.0;
        entry[4] = from.z() <= minZ ? cross(from.z(), p.z, minZ) : -1.0;
        entry[5] = from.z() >= maxZ ? cross(from.z(), p.z, maxZ) : -1.0;
        for (int f = 0; f < 6; f++) {
            if (entry[f] > latest) {
                latest = entry[f];
                face = f;
            }
        }
        if (face < 0) {
            // it started inside: out the nearest side, up onto the block if that is not much further
            double[] depth = {p.x - minX, maxX - p.x, p.y - minY, maxY - p.y, p.z - minZ, maxZ - p.z};
            face = 0;
            for (int f = 1; f < 6; f++) {
                if (depth[f] < depth[face]) {
                    face = f;
                }
            }
            if (face != 3 && depth[3] <= depth[face] + UP_BIAS) {
                face = 3;
            }
        }
        switch (face) {
            case 0 -> {
                p.x = minX - SKIN;
                normal.x -= 1.0;
            }
            case 1 -> {
                p.x = maxX + SKIN;
                normal.x += 1.0;
            }
            case 2 -> {
                p.y = minY - SKIN;
                normal.y -= 1.0;
            }
            case 3 -> {
                p.y = maxY + SKIN;
                normal.y += 1.0;
            }
            case 4 -> {
                p.z = minZ - SKIN;
                normal.z -= 1.0;
            }
            default -> {
                p.z = maxZ + SKIN;
                normal.z += 1.0;
            }
        }
        return true;
    }

    // how far along the way from a to b it crosses the plane at c, 0 at a and 1 at b
    private static double cross(double a, double b, double c) {
        double d = b - a;
        return Math.abs(d) < 1.0e-12 ? 0.0 : (c - a) / d;
    }
}
