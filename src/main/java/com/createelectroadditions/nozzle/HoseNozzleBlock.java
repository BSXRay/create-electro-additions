package com.createelectroadditions.nozzle;

import com.createelectroadditions.ModRegistry;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.foundation.block.IBE;
import com.createelectroadditions.cable.NozzleCables;
import dev.ryanhcode.sable.api.block.BlockSubLevelCollisionShape;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import java.util.Map;
import dev.ryanhcode.sable.api.block.BlockWithSubLevelCollisionCallback;
import dev.ryanhcode.sable.api.physics.callback.BlockSubLevelCollisionCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public class HoseNozzleBlock extends Block
        implements IWrenchable, IBE<HoseNozzleBlockEntity>, BlockSubLevelCollisionShape, SimpleWaterloggedBlock,
        BlockWithSubLevelCollisionCallback, ElectricalDeviceBlock<NozzleDevice> {

    private static final VoxelShape SHAPE = Shapes.or(
            Shapes.box(0.28125, 0.0, 0.28125, 0.71875, 0.4375, 0.71875),
            Shapes.box(0.34375, 0.4375, 0.34375, 0.65625, 0.5625, 0.65625));

    private static final VoxelShape PHYSICS_SHAPE = Shapes.box(0.28125, 0.0, 0.28125, 0.71875, 0.375, 0.71875);

    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    // the dye its red parts are coloured in: 0 while undyed, else the dye colour id + 1
    public static final net.minecraft.world.level.block.state.properties.IntegerProperty COLOR =
            net.minecraft.world.level.block.state.properties.IntegerProperty.create("color", 0, 16);

    public HoseNozzleBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(POWERED, false).setValue(WATERLOGGED, false).setValue(COLOR, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(POWERED, WATERLOGGED, COLOR);
    }

    // the locking plug: an industrial plug with a lock ring instead of handlebars, see HoseNozzleBlockEntity.isLocked
    public boolean locking() {
        return ModRegistry.LOCKING_NOZZLE.isBound() && ModRegistry.LOCKING_NOZZLE.get() == this;
    }

    // a dye colours the plug's red parts
    @Override
    protected net.minecraft.world.ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
            net.minecraft.world.entity.player.Player player, net.minecraft.world.InteractionHand hand,
            net.minecraft.world.phys.BlockHitResult hit) {
        // the locking plug keeps its red, it has no dyed parts
        if (!(stack.getItem() instanceof net.minecraft.world.item.DyeItem dye) || locking()) {
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }
        int color = dye.getDyeColor().getId() + 1;
        if (state.getValue(COLOR) == color) {
            return net.minecraft.world.ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.setValue(COLOR, color), Block.UPDATE_ALL);
            stack.consume(1, player);
            level.playSound(null, pos, net.minecraft.sounds.SoundEvents.DYE_USE, net.minecraft.sounds.SoundSource.BLOCKS, 1.0f, 1.0f);
        }
        return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        FluidState fluid = context.getLevel().getFluidState(context.getClickedPos());
        return defaultBlockState().setValue(WATERLOGGED, fluid.getType() == Fluids.WATER);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public VoxelShape getSubLevelCollisionShape(BlockGetter level, BlockState state) {
        return PHYSICS_SHAPE;
    }

    // --- electro energetics: the five conductor ends inside the nozzle, reached only through the wire and the socket.
    // 0 and 1 are L1 or + and N or -, 2 and 3 are L2 and L3, which only a three phase socket uses, 4 the data line of a
    // socket with a data pin ---

    private static final Vec3[] NODES = {new Vec3(0.44, 0.5, 0.5), new Vec3(0.56, 0.5, 0.5), new Vec3(0.5, 0.5, 0.44),
            new Vec3(0.5, 0.5, 0.56), new Vec3(0.5, 0.56, 0.5)};

    @Override
    public SimulatedDeviceType<NozzleDevice> getDevice() {
        return ModRegistry.NOZZLE_DEVICE.get();
    }

    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        return Map.of(0, NODES[0], 1, NODES[1], 2, NODES[2], 3, NODES[3], 4, NODES[4]);
    }

    @Override
    @Nullable
    public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int id) {
        return id >= 0 && id < NODES.length ? NODES[id] : null;
    }

    @Override
    public boolean isNodeAccessible(Level level, BlockPos pos, BlockState state, int id) {
        return false;
    }

    // mirrors electro energetics' SimpleElectricalDeviceBlock, which this block cannot extend
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.getBlockTicks().hasScheduledTick(pos, this)) {
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        ensureNodesExist(level, pos, state);
        super.tick(state, level, pos, random);
    }

    // keeps a nozzle from fighting the end of its own wire
    @Override
    public BlockSubLevelCollisionCallback sable$getCallback() {
        return NozzleCables.NOZZLE_CONTACTS;
    }

    // placing the nozzle turns it into its own physics body
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel serverLevel) {
            SubLevelAssemblyUtil.assembleSingleBlock(serverLevel, pos, "[nozzle]");
        }
    }

    @Override
    public Class<HoseNozzleBlockEntity> getBlockEntityClass() {
        return HoseNozzleBlockEntity.class;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock())) {
            NozzleCables.onNozzleRemoved(level, pos);
        }
        IBE.onRemove(state, level, pos, newState);
    }

    @Override
    public BlockEntityType<? extends HoseNozzleBlockEntity> getBlockEntityType() {
        return ModRegistry.HOSE_NOZZLE_BE.get();
    }
}
