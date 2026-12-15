package com.createelectroadditions.nozzle;

import com.createelectroadditions.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

// the plug on the end of a fluid hose: the same plug, but it carries no conductors, only fluid, and it fits only the
// fluid socket, see HoseFluidPassage
public class FluidNozzleBlock extends HoseNozzleBlock {

    public FluidNozzleBlock(Properties properties) {
        super(properties);
    }

    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        return Map.of();
    }

    @Override
    @Nullable
    public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int id) {
        return null;
    }

    // no electro energetics nodes to keep alive
    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
    }

    @Override
    public BlockEntityType<? extends HoseNozzleBlockEntity> getBlockEntityType() {
        return ModRegistry.FLUID_NOZZLE_BE.get();
    }
}
