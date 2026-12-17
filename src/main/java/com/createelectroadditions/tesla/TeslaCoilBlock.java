package com.createelectroadditions.tesla;

import com.createelectroadditions.ModRegistry;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.base.SimpleElectricalDeviceBlock;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;

// a big tesla coil, four blocks high: a base with the primary coil and the two wire terminals, two blocks of
// secondary winding and a toroid on top that throws branching sparks into the air around it. placed as a whole,
// breaking any of its blocks takes the whole coil down
public class TeslaCoilBlock extends SimpleElectricalDeviceBlock<TeslaCoilDevice> implements IBE<TeslaCoilBlockEntity> {

    public static final EnumProperty<TeslaPart> PART = EnumProperty.create("part", TeslaPart.class);

    private static final Map<TeslaPart, VoxelShape> SHAPES = new EnumMap<>(TeslaPart.class);
    // the two terminals on the base's plinth, either side of the primary coil, inside the base's own block
    private static final Vec3 NODE_A = new Vec3(2.0 / 16, 9.5 / 16, 8.0 / 16);
    private static final Vec3 NODE_B = new Vec3(14.0 / 16, 9.5 / 16, 8.0 / 16);
    // where the sparks leave from, seen from the base: the middle of the toroid
    public static final Vec3 TOROID = new Vec3(0.5, 3 + 9.0 / 16, 0.5);
    // the toroid's outer radius, in blocks
    public static final double TOROID_RADIUS = 15.0 / 16;

    static {
        SHAPES.put(TeslaPart.BASE, Shapes.or(box(0, 0, 0, 16, 6, 16), box(3, 6, 3, 13, 7.5, 13), box(3.5, 7.5, 3.5, 12.5, 16, 12.5)));
        SHAPES.put(TeslaPart.LOWER, box(3.5, 0, 3.5, 12.5, 16, 12.5));
        SHAPES.put(TeslaPart.UPPER, Shapes.or(box(3.5, 0, 3.5, 12.5, 15, 12.5), box(3, 15, 3, 13, 16, 13)));
        SHAPES.put(TeslaPart.TOP, Shapes.or(box(3, 0, 3, 13, 3, 13), box(6, 3, 6, 10, 6, 10), box(0, 6, 0, 16, 12, 16), box(5, 12, 5, 11, 13, 11)));
    }

    public TeslaCoilBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(PART, TeslaPart.BASE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PART);
    }

    // only where the three blocks above are free too
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (pos.getY() + TeslaPart.HEIGHT - 1 >= level.getMaxBuildHeight()) {
            return null;
        }
        for (int i = 1; i < TeslaPart.HEIGHT; i++) {
            if (!level.getBlockState(pos.above(i)).canBeReplaced(context)) {
                return null;
            }
        }
        return defaultBlockState();
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) {
            return;
        }
        TeslaPart[] parts = TeslaPart.values();
        for (int i = 1; i < parts.length; i++) {
            level.setBlock(pos.above(i), state.setValue(PART, parts[i]), Block.UPDATE_ALL);
        }
    }

    // a block whose neighbour in the coil is gone goes too, with no drop: only the block broken drops the coil
    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level,
                                     BlockPos pos, BlockPos neighborPos) {
        int at = state.getValue(PART).level();
        if (direction == Direction.DOWN && at > 0 && !isPart(neighbor, at - 1)) {
            return Blocks.AIR.defaultBlockState();
        }
        if (direction == Direction.UP && at < TeslaPart.HEIGHT - 1 && !isPart(neighbor, at + 1)) {
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, direction, neighbor, level, pos, neighborPos);
    }

    private static boolean isPart(BlockState state, int level) {
        return state.getBlock() instanceof TeslaCoilBlock && state.getValue(PART).level() == level;
    }

    // the base of the coil pos is part of
    public static BlockPos base(BlockState state, BlockPos pos) {
        return state.hasProperty(PART) ? pos.below(state.getValue(PART).level()) : pos;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(PART));
    }

    // a strike the server picked, passed to the clients through the block event
    @Override
    protected boolean triggerEvent(BlockState state, Level level, BlockPos pos, int id, int param) {
        super.triggerEvent(state, level, pos, id, param);
        BlockEntity be = level.getBlockEntity(pos);
        return be != null && be.triggerEvent(id, param);
    }

    @Override
    public SimulatedDeviceType<TeslaCoilDevice> getDevice() {
        return ModRegistry.TESLA_COIL_DEVICE.get();
    }

    // only the base has terminals
    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        if (state.getValue(PART) != TeslaPart.BASE) {
            return Map.of();
        }
        return Map.of(0, NODE_A, 1, NODE_B);
    }

    @Override
    public @Nullable Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int id) {
        return getNodePositions(level, pos, state).get(id);
    }

    @Override
    public MutableComponent getNodeLabel(Level level, BlockPos pos, BlockState state, int id) {
        return Component.translatable("create_electro_additions.tesla_coil.terminal");
    }

    @Override
    public Class<TeslaCoilBlockEntity> getBlockEntityClass() {
        return TeslaCoilBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends TeslaCoilBlockEntity> getBlockEntityType() {
        return ModRegistry.TESLA_COIL_BE.get();
    }
}
