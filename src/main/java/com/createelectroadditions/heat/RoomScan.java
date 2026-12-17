package com.createelectroadditions.heat;

import com.createelectroadditions.ModConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// the room around a thermostat: every block of air reachable from it without passing a wall, how many faces of wall,
// floor and ceiling bound it (where its heat leaks out), and the heater rows that face into it.
//
// every block with a hitbox is a wall, whatever its shape or material: glass, panes, fences, doors, shafts, pipes,
// stairs, slabs. only cells you could walk through are room: air, torches, signs, flowers, open gates. a room is open
// to the sky only where nothing with a hitbox stands anywhere above one of its cells, and it is too big past the
// config's size
public final class RoomScan {

    public enum Leak {
        NONE, SKY, TOO_BIG, UNLOADED
    }

    public record Room(Set<BlockPos> cells, int faces, Leak leak, @Nullable BlockPos leakAt, List<BlockPos> heaters) {
        public static final Room NONE = new Room(Set.of(), 0, Leak.UNLOADED, null, List.of());

        public boolean closed() {
            return leak == Leak.NONE;
        }

        public int size() {
            return cells.size();
        }
    }

    private RoomScan() {
    }

    public static Room scan(Level level, BlockPos start) {
        int most = ModConfig.maxRoomBlocks();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> heaters = new LinkedHashSet<>();
        seen.add(start);
        queue.add(start);
        Leak leak = Leak.NONE;
        BlockPos leakAt = null;
        int faces = 0;
        while (!queue.isEmpty() && leak == Leak.NONE) {
            BlockPos cell = queue.poll();
            if (seen.size() > most) {
                leak = Leak.TOO_BIG;
                break;
            }
            if (!cell.equals(start) && openToSky(level, cell)) {
                leak = Leak.SKY;
                leakAt = cell;
                break;
            }
            for (Direction d : Direction.values()) {
                BlockPos next = cell.relative(d);
                if (seen.contains(next)) {
                    continue;
                }
                if (!level.isLoaded(next)) {
                    leak = Leak.UNLOADED;
                    leakAt = next;
                    break;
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
        boolean closed = leak == Leak.NONE;
        return new Room(closed ? seen : Set.of(), faces, leak, leakAt, new ArrayList<>(heaters));
    }

    // nothing with a hitbox anywhere above. the heightmap answers most cells at once, the rest are looked up block
    // by block, so a roof of panes, slabs or anything thin still counts
    private static boolean openToSky(Level level, BlockPos pos) {
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ());
        if (pos.getY() < top) {
            return false;
        }
        BlockPos.MutableBlockPos up = pos.mutable();
        for (int y = pos.getY() + 1; y < level.getMaxBuildHeight(); y++) {
            up.setY(y);
            if (!level.getBlockState(up).getCollisionShape(level, up).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAir(Level level, BlockPos pos, BlockState state) {
        return state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty();
    }
}
