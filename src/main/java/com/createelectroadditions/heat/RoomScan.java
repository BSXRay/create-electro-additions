package com.createelectroadditions.heat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// the room around a thermostat: every block of air reachable from it without passing a wall, a door, a trapdoor or a
// gate, how many faces of wall, floor and ceiling bound it (where its heat leaks out), and the heater rows that face
// into it. a room that reaches the sky or runs on past MAX_CELLS is no room
public final class RoomScan {

    public static final int MAX_CELLS = 16384;

    public record Room(Set<BlockPos> cells, int faces, boolean closed, List<BlockPos> heaters) {
        public static final Room NONE = new Room(Set.of(), 0, false, List.of());

        public int size() {
            return cells.size();
        }
    }

    private RoomScan() {
    }

    public static Room scan(Level level, BlockPos start) {
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> heaters = new LinkedHashSet<>();
        seen.add(start);
        queue.add(start);
        boolean closed = true;
        int faces = 0;
        while (!queue.isEmpty()) {
            BlockPos cell = queue.poll();
            if (seen.size() > MAX_CELLS) {
                closed = false;
                break;
            }
            if (!cell.equals(start) && level.canSeeSky(cell)) {
                closed = false;
                break;
            }
            for (Direction d : Direction.values()) {
                BlockPos next = cell.relative(d);
                if (seen.contains(next)) {
                    continue;
                }
                if (!level.isLoaded(next)) {
                    closed = false;
                    continue;
                }
                BlockState state = level.getBlockState(next);
                if (state.getBlock() instanceof ElectricHeaterBlock) {
                    heaters.add(ElectricHeaterBlock.leader(level, next, state));
                    faces++;
                    continue;
                }
                if (!isAir(level, next, state)) {
                    faces++;
                    continue;
                }
                seen.add(next);
                queue.add(next);
            }
        }
        return new Room(closed ? seen : Set.of(), faces, closed, new ArrayList<>(heaters));
    }

    // air carries the room on: anything without a full face to stop it, but never a door or the like, which is the
    // room's edge however it stands
    private static boolean isAir(Level level, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock
                || state.getBlock() instanceof FenceGateBlock) {
            return false;
        }
        if (!state.getFluidState().isEmpty()) {
            return false;
        }
        return !state.isCollisionShapeFullBlock(level, pos);
    }
}
