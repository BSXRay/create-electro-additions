package com.createelectroadditions.dock;

import com.createelectroadditions.compat.powergrid.PowerGridCompat;
import com.createelectroadditions.nozzle.HoseNozzleBlock;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.createelectroadditions.socket.NozzleDockService;
import com.createelectroadditions.socket.NozzleSocketBlock;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// a hose nozzle pressed flat against any side of any electro energetics device plugs straight into it: its two
// conductors touch the two device nodes nearest that side, as if the side were a socket.
public final class DeviceDock implements IDockable {

    // the nozzle's contact face is half a block below its center
    private static final double NOZZLE_HALF = 0.5;
    // how far beyond its contact face the nozzle looks for a device
    private static final double[] PROBE_DEPTHS = {0.6, 0.9, 1.2};
    // how close the nozzle must come to the seat, and how squarely its contact face must point at the side
    private static final double CATCH_RADIUS = 0.45;
    private static final double MIN_ALIGNMENT = 0.75;

    private record Key(ResourceKey<Level> dimension, BlockPos pos, Direction face) {}

    private static final Map<Key, DeviceDock> OCCUPIED = new ConcurrentHashMap<>();

    private final ServerLevel level;
    private final BlockPos pos;
    private final Direction face;
    private final int[] nodes;
    private final boolean powerGrid;
    // distance from the device's center to where the nozzle's center sits, follows the device's real shape
    private final double seat;
    // read on the physics side, refreshed on the server thread
    private volatile boolean present = true;

    private DeviceDock(ServerLevel level, BlockPos pos, Direction face, int[] nodes, boolean powerGrid, double seat) {
        this.powerGrid = powerGrid;
        this.seat = seat;
        this.level = level;
        this.pos = pos.immutable();
        this.face = face;
        this.nodes = nodes;
    }

    private Key key() {
        return new Key(level.dimension(), pos, face);
    }

    @Override
    public Vec3 getDockPoint() {
        return Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(face.getNormal()).scale(seat));
    }

    @Override
    public Quaterniond getDockOrientation() {
        return HorizontalDockPoint.orientation(face);
    }

    @Override
    public double dockRadius() {
        return CATCH_RADIUS;
    }

    @Override
    public boolean canDock() {
        return present && !OCCUPIED.containsKey(key());
    }

    @Override
    public boolean isDockPresent() {
        return present;
    }

    @Override
    public void onDocked() {
        OCCUPIED.put(key(), this);
    }

    @Override
    public void onUndocked() {
        OCCUPIED.remove(key(), this);
    }

    @Override
    public DockContacts contacts() {
        return new DockContacts(pos, nodes, powerGrid);
    }

    // --- finding devices next to loose nozzles, once per server tick ---

    public static void tick(ServerLevel level) {
        // a device that was broken lets go of its nozzle
        for (DeviceDock dock : OCCUPIED.values()) {
            if (dock.level == level) {
                dock.present = level.isLoaded(dock.pos) && isDevice(level.getBlockState(dock.pos));
            }
        }
        long now = level.getGameTime();
        for (HoseNozzleBlockEntity nozzle : List.copyOf(NozzleDockService.all())) {
            if (nozzle.getLevel() != level || nozzle.isRemoved() || nozzle.isDocked() || !nozzle.canRedock(now) || PlugCoupling.isPartner(nozzle)
                    || nozzle.isFluid()) {
                continue;
            }
            SubLevel sub = Sable.HELPER.getContaining(nozzle);
            if (sub == null) {
                continue;
            }
            tryDock(level, nozzle, sub);
        }
    }

    private static void tryDock(ServerLevel level, HoseNozzleBlockEntity nozzle, SubLevel sub) {
        Vec3 center = nozzle.worldCenter(sub);
        // the contact face is the nozzle's underside
        Vector3d down = sub.logicalPose().orientation().transform(new Vector3d(0.0, -1.0, 0.0));
        BlockPos devicePos = null;
        BlockState state = null;
        for (double depth : PROBE_DEPTHS) {
            BlockPos at = BlockPos.containing(center.add(down.x * depth, down.y * depth, down.z * depth));
            if (!level.isLoaded(at)) {
                return;
            }
            BlockState st = level.getBlockState(at);
            if (isDevice(st)) {
                devicePos = at;
                state = st;
                break;
            }
        }
        if (devicePos == null) {
            return;
        }
        Direction face = Direction.getNearest(-down.x, -down.y, -down.z);
        Vec3 normal = Vec3.atLowerCornerOf(face.getNormal());
        if (-(down.x * normal.x + down.y * normal.y + down.z * normal.z) < MIN_ALIGNMENT) {
            return;
        }
        boolean powerGrid = !(state.getBlock() instanceof ElectricalDeviceBlock<?>);
        int[] nodes = powerGrid ? PowerGridCompat.terminalsNearest(state, normal) : nodesNearest(level, devicePos, state, normal);
        if (nodes.length == 0) {
            return;
        }
        DeviceDock dock = new DeviceDock(level, devicePos, face, nodes, powerGrid, surface(level, devicePos, state, normal) + NOZZLE_HALF);
        if (!dock.canDock() || center.distanceToSqr(dock.getDockPoint()) > CATCH_RADIUS * CATCH_RADIUS) {
            return;
        }
        nozzle.dock(dock, null, dock.getDockPoint(), dock.getDockOrientation());
        dock.onDocked();
    }

    // how far the device's surface reaches from its center along the docked side's normal. a ray is cast at the
    // middle of that side so a heater or any other smaller than full block gets the nozzle seated right on it;
    // a side with nothing in its middle falls back to the shape's outermost extent
    private static double surface(ServerLevel level, BlockPos pos, BlockState state, Vec3 normal) {
        VoxelShape shape = state.getShape(level, pos);
        if (shape.isEmpty()) {
            return 0.5;
        }
        Vec3 center = Vec3.atCenterOf(pos);
        BlockHitResult hit = shape.clip(center.add(normal), center, pos);
        if (hit != null) {
            return Math.max(0.0, hit.getLocation().subtract(center).dot(normal));
        }
        AABB bounds = shape.bounds();
        double reach = 0.0;
        if (normal.x > 0) reach = bounds.maxX - 0.5;
        if (normal.x < 0) reach = 0.5 - bounds.minX;
        if (normal.y > 0) reach = bounds.maxY - 0.5;
        if (normal.y < 0) reach = 0.5 - bounds.minY;
        if (normal.z > 0) reach = bounds.maxZ - 0.5;
        if (normal.z < 0) reach = 0.5 - bounds.minZ;
        return Math.max(0.0, reach);
    }

    private static boolean isDevice(BlockState state) {
        return (state.getBlock() instanceof ElectricalDeviceBlock<?> || PowerGridCompat.isConsumer(state))
                && !(state.getBlock() instanceof NozzleSocketBlock)
                && !(state.getBlock() instanceof HoseNozzleBlock);
    }

    // the two nodes closest to the docked side, in id order so the conductors always meet the same nodes
    private static int[] nodesNearest(ServerLevel level, BlockPos pos, BlockState state, Vec3 normal) {
        // a three phase alternator's brushes: node 0 is the star point, 1 to 3 the phases. the plug takes all four, the
        // star point on N and the phases on L1, L2 and L3, so it carries the whole three phase supply
        if (state.getBlock() instanceof com.george_vi.electroenergetics.content.rotor.ThreePhaseAlternatorBrushesBlock) {
            return new int[] {1, 0, 2, 3};
        }
        Map<Integer, Vec3> positions;
        try {
            positions = ((ElectricalDeviceBlock<?>) state.getBlock()).getNodePositions(level, pos, state);
        } catch (RuntimeException e) {
            return new int[0];
        }
        if (positions == null || positions.isEmpty()) {
            return new int[0];
        }
        List<Map.Entry<Integer, Vec3>> entries = new ArrayList<>(positions.entrySet());
        entries.sort(Comparator.<Map.Entry<Integer, Vec3>>comparingDouble(e -> -towardFace(e.getValue(), normal))
                .thenComparingInt(Map.Entry::getKey));
        return entries.stream().limit(2).mapToInt(Map.Entry::getKey).sorted().toArray();
    }

    private static double towardFace(@Nullable Vec3 node, Vec3 normal) {
        if (node == null) {
            return 0.0;
        }
        // node positions are inside the block, measured from its corner
        return (node.x - 0.5) * normal.x + (node.y - 0.5) * normal.y + (node.z - 0.5) * normal.z;
    }
}
