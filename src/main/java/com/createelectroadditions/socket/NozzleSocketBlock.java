package com.createelectroadditions.socket;

import com.createelectroadditions.ModRegistry;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection;
import com.george_vi.electroenergetics.simulation.infrastructure.InWorldNodeData;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.simibubi.create.AllItems;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.HashMap;
import java.util.Map;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

public class NozzleSocketBlock extends Block implements IBE<NozzleSocketBlockEntity>, IWrenchable, SimpleWaterloggedBlock,
        ElectricalDeviceBlock<SocketConnectorDevice> {

    public static final EnumProperty<Direction> FACING = EnumProperty.create("facing", Direction.class, d -> true);
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final IntegerProperty LID_HINGE = IntegerProperty.create("lid_hinge", 0, 3);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

    private static final VoxelShape[] SHAPES = new VoxelShape[6];

    static {
        SHAPES[Direction.DOWN.get3DDataValue()] = Shapes.box(0.125, 0.0, 0.125, 0.875, 0.25, 0.875);
        SHAPES[Direction.UP.get3DDataValue()] = Shapes.box(0.125, 0.75, 0.125, 0.875, 1.0, 0.875);
        SHAPES[Direction.NORTH.get3DDataValue()] = Shapes.box(0.125, 0.125, 0.0, 0.875, 0.875, 0.25);
        SHAPES[Direction.SOUTH.get3DDataValue()] = Shapes.box(0.125, 0.125, 0.75, 0.875, 0.875, 1.0);
        SHAPES[Direction.WEST.get3DDataValue()] = Shapes.box(0.0, 0.125, 0.125, 0.25, 0.875, 0.875);
        SHAPES[Direction.EAST.get3DDataValue()] = Shapes.box(0.75, 0.125, 0.125, 1.0, 0.875, 0.875);
    }

    public NozzleSocketBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.DOWN).setValue(OPEN, false).setValue(LID_HINGE, 0)
                .setValue(WATERLOGGED, false).setValue(POWERED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN, LID_HINGE, WATERLOGGED, POWERED);
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        NozzleSocketBlockEntity be = getBlockEntity(context.getLevel(), context.getClickedPos());
        if (be != null && be.isDocked()) {
            return InteractionResult.PASS;
        }
        return IWrenchable.super.onWrenched(state, context);
    }

    @Override
    public BlockState getRotatedBlockState(BlockState state, Direction targetedFace) {
        Direction.Axis axis = targetedFace.getAxis();
        Direction side = hingeSide(state.getValue(FACING), state.getValue(LID_HINGE));
        Direction facing = state.getValue(FACING).getClockWise(axis);
        return state.setValue(FACING, facing).setValue(LID_HINGE, hingeFor(facing, side.getClockWise(axis)));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace().getOpposite();
        return defaultBlockState().setValue(FACING, face)
                .setValue(WATERLOGGED, context.getLevel().getFluidState(context.getClickedPos()).getType() == Fluids.WATER)
                .setValue(LID_HINGE, hingeFor(face, hingeSideAimedAt(context, face)));
    }

    // the lid hinge goes on the edge the player aimed at
    private static Direction hingeSideAimedAt(BlockPlaceContext context, Direction face) {
        Vec3 offset = context.getClickLocation().subtract(Vec3.atCenterOf(context.getClickedPos()));
        Direction best = null;
        double bestOffset = 0.15;
        for (Direction side : Direction.values()) {
            if (side.getAxis() == face.getAxis()) {
                continue;
            }
            double along = side.getAxis().choose(offset.x, offset.y, offset.z) * side.getAxisDirection().getStep();
            if (along > bestOffset) {
                best = side;
                bestOffset = along;
            }
        }
        if (best != null) {
            return best;
        }
        return face.getAxis().isVertical() ? context.getHorizontalDirection() : Direction.UP;
    }

    // the rotations mirror NozzleSocketRenderer, the lid hinge sits on the model's +z edge before they run
    public static Direction hingeSide(Direction facing, int hinge) {
        double h = Math.toRadians(hinge * 90.0 + (facing == Direction.SOUTH ? 180.0 : 0.0));
        double[] v = {Math.sin(h), 0.0, Math.cos(h)};
        switch (facing) {
            case UP -> rotateX(v, 180);
            case NORTH -> rotateX(v, 90);
            case SOUTH -> rotateX(v, 270);
            case WEST -> {
                rotateX(v, 90);
                rotateY(v, 90);
            }
            case EAST -> {
                rotateX(v, 90);
                rotateY(v, 270);
            }
            default -> { }
        }
        return Direction.getNearest(v[0], v[1], v[2]);
    }

    public static int hingeFor(Direction facing, Direction side) {
        for (int hinge = 0; hinge < 4; hinge++) {
            if (hingeSide(facing, hinge) == side) {
                return hinge;
            }
        }
        return 0;
    }

    private static void rotateX(double[] v, double degrees) {
        double a = Math.toRadians(degrees);
        double y = v[1] * Math.cos(a) - v[2] * Math.sin(a);
        double z = v[1] * Math.sin(a) + v[2] * Math.cos(a);
        v[1] = y;
        v[2] = z;
    }

    private static void rotateY(double[] v, double degrees) {
        double a = Math.toRadians(degrees);
        double x = v[0] * Math.cos(a) + v[2] * Math.sin(a);
        double z = -v[0] * Math.sin(a) + v[2] * Math.cos(a);
        v[0] = x;
        v[2] = z;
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
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES[state.getValue(FACING).get3DDataValue()];
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        // electro energetics items (wire spools and the like) work on the copper nodes, so the lid must not eat the click
        if (AllItems.WRENCH.isIn(stack)
                || BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("electroenergetics")) {
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    // right click opens and closes the lid, a docked nozzle or a redstone signal keeps it as it is
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        boolean open = !state.getValue(OPEN);
        if (open && state.getValue(POWERED)) {
            return InteractionResult.CONSUME;
        }
        if (!open) {
            NozzleSocketBlockEntity be = getBlockEntity(level, pos);
            if (be != null && be.isDocked()) {
                return InteractionResult.CONSUME;
            }
        }
        setOpen(level, pos, state, open, player);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    static void setOpen(Level level, BlockPos pos, BlockState state, boolean open, @Nullable Player player) {
        level.setBlock(pos, state.setValue(OPEN, open), Block.UPDATE_ALL);
        level.playSound(null, pos, open ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                SoundSource.BLOCKS, 1.0f, 1.0f);
        level.gameEvent(player, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
    }

    // --- electro energetics wire nodes on the copper contacts ---

    // node centers in model pixels for the unrotated (facing down) socket: pixel 2 and 4 of the
    // 5 pixel wide connector plate, halfway up the copper and in the middle of its 1 pixel thickness
    private static final Vec3[] NODES = {new Vec3(7, 1.5, 1.5), new Vec3(9, 1.5, 1.5)};

    @Override
    public SimulatedDeviceType<SocketConnectorDevice> getDevice() {
        return ModRegistry.SOCKET_CONNECTOR_DEVICE.get();
    }

    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        Map<Integer, Vec3> nodes = new HashMap<>();
        for (int id = 0; id < NODES.length; id++) {
            nodes.put(id, nodePosition(state, id));
        }
        return nodes;
    }

    @Override
    @Nullable
    public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int id) {
        return id >= 0 && id < NODES.length ? nodePosition(state, id) : null;
    }

    @Override
    public float getNodeSize(Level level, BlockPos pos, BlockState state, int id) {
        // the two contacts sit 2 pixels apart, so their hitboxes must stay smaller than that
        return 2 / 16f;
    }

    // same rotations NozzleSocketRenderer applies to the base model
    private static Vec3 nodePosition(BlockState state, int id) {
        Vector3f p = NODES[id].scale(1 / 16.0).subtract(0.5, 0.5, 0.5).toVector3f();
        Quaternionf turn = new Quaternionf();
        switch (state.getValue(FACING)) {
            case UP -> turn.rotateX((float) Math.toRadians(180));
            case NORTH -> turn.rotateX((float) Math.toRadians(90));
            case SOUTH -> turn.rotateX((float) Math.toRadians(270));
            case WEST -> turn.rotateY((float) Math.toRadians(90)).rotateX((float) Math.toRadians(90));
            case EAST -> turn.rotateY((float) Math.toRadians(270)).rotateX((float) Math.toRadians(90));
            default -> { }
        }
        turn.transform(p);
        return new Vec3(p.x + 0.5, p.y + 0.5, p.z + 0.5);
    }

    // the next two mirror electro energetics' SimpleElectricalDeviceBlock, which this block cannot extend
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

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        // a creative player breaking the socket removes its wires so they don't drop
        if (level instanceof ServerLevel sl && player.isCreative()) {
            InfrastructureSavedData sd = InfrastructureSavedData.load(sl);
            for (InWorldNodeData nodeData : sd.getNodesAt(pos)) {
                for (InWorldNodeConnection connection : sd.getConnections(nodeData)) {
                    sd.removeConnection(connection);
                }
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        removeWiresByPlayer(context.getPlayer(), context.getLevel(), context.getClickedPos());
        return IWrenchable.super.onSneakWrenched(state, context);
    }

    @Override
    public Class<NozzleSocketBlockEntity> getBlockEntityClass() {
        return NozzleSocketBlockEntity.class;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        IBE.onRemove(state, level, pos, newState);
    }

    @Override
    public BlockEntityType<? extends NozzleSocketBlockEntity> getBlockEntityType() {
        return ModRegistry.NOZZLE_SOCKET_BE.get();
    }
}
