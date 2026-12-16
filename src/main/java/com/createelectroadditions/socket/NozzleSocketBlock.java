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
import net.minecraft.world.level.block.state.properties.DirectionProperty;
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

    // the vanilla facing property, not an own one with the same name and values: world edit, schematics and other
    // tools look the property up as vanilla's and found no state on the socket
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final IntegerProperty LID_HINGE = IntegerProperty.create("lid_hinge", 0, 3);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

    // how far the hitbox stands off its face, kept low so a plug brought in by hand doesn't bump it
    private static final double DEPTH = 5.0 / 16.0;
    private static final VoxelShape[] SHAPES = new VoxelShape[6];

    static {
        SHAPES[Direction.DOWN.get3DDataValue()] = Shapes.box(0.15625, 0.0, 0.15625, 0.84375, DEPTH, 0.84375);
        SHAPES[Direction.UP.get3DDataValue()] = Shapes.box(0.15625, 1.0 - DEPTH, 0.15625, 0.84375, 1.0, 0.84375);
        SHAPES[Direction.NORTH.get3DDataValue()] = Shapes.box(0.15625, 0.15625, 0.0, 0.84375, 0.84375, DEPTH);
        SHAPES[Direction.SOUTH.get3DDataValue()] = Shapes.box(0.15625, 0.15625, 1.0 - DEPTH, 0.84375, 0.84375, 1.0);
        SHAPES[Direction.WEST.get3DDataValue()] = Shapes.box(0.0, 0.15625, 0.15625, DEPTH, 0.84375, 0.84375);
        SHAPES[Direction.EAST.get3DDataValue()] = Shapes.box(1.0 - DEPTH, 0.15625, 0.15625, 1.0, 0.84375, 0.84375);
    }

    // the pins on its connection bar, see SocketKind
    private final SocketKind kind;

    public NozzleSocketBlock(BlockBehaviour.Properties properties) {
        this(properties, SocketKind.DC);
    }

    public NozzleSocketBlock(BlockBehaviour.Properties properties, SocketKind kind) {
        super(properties);
        this.kind = kind;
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

    // the collar leans this far, its mouth looking down and away from the hinge, about a line at this height
    public static final float TILT_DEGREES = 22.5f;
    public static final float TILT_PIVOT_Y = 2.0f;
    // the lid hinge on the straight collar, in pixels
    public static final float LID_PIVOT_Y = 4.0f;
    public static final float LID_PIVOT_Z = 12.6f;
    // the plug's middle on the straight collar's axis: half a block above the floor of the pit at 3
    private static final double PLUG_MIDDLE_Y = 3.0 + 8.0;

    // where the plug's middle sits, from the block's middle, in blocks
    public static Vec3 mouth(Direction facing, int hinge, float tilt) {
        double[] v = {0.0, PLUG_MIDDLE_Y - TILT_PIVOT_Y, 0.0};
        rotateX(v, -tilt);
        v[1] += TILT_PIVOT_Y - 8.0;
        for (int i = 0; i < 3; i++) {
            v[i] /= 16.0;
        }
        place(v, facing, hinge);
        return new Vec3(v[0], v[1], v[2]);
    }

    // the way the plug goes in, out of the mouth
    public static Vec3 mouthAxis(Direction facing, int hinge, float tilt) {
        double[] v = {0.0, 1.0, 0.0};
        rotateX(v, -tilt);
        place(v, facing, hinge);
        return new Vec3(v[0], v[1], v[2]);
    }

    // the plug's whole turn in the mouth, the twist about its axis too: a locking plug's +z, where its locked mark
    // sits, faces the lid hinge, so locked always looks the same at the socket, see HoseNozzleBlockEntity.isLocking
    public static org.joml.Quaterniond mouthFrame(Direction facing, int hinge, float tilt) {
        double[] x = {1.0, 0.0, 0.0};
        double[] y = {0.0, 1.0, 0.0};
        double[] z = {0.0, 0.0, 1.0};
        for (double[] v : new double[][] {x, y, z}) {
            rotateX(v, -tilt);
            place(v, facing, hinge);
        }
        org.joml.Matrix3d m = new org.joml.Matrix3d(x[0], x[1], x[2], y[0], y[1], y[2], z[0], z[1], z[2]);
        return new org.joml.Quaterniond().setFromUnnormalized(m).normalize();
    }

    // the rotations mirror NozzleSocketRenderer, the lid hinge sits on the model's +z edge before they run
    public static Direction hingeSide(Direction facing, int hinge) {
        double[] v = {0.0, 0.0, 1.0};
        place(v, facing, hinge);
        return Direction.getNearest(v[0], v[1], v[2]);
    }

    // the socket model's own frame to the block's: turned for the hinge, then for the face it hangs on
    private static void place(double[] v, Direction facing, int hinge) {
        rotateY(v, hinge * 90.0 + (facing == Direction.SOUTH ? 180.0 : 0.0));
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
        // a dye colours the socket's red parts, the hose connector's blue ones
        if (stack.getItem() instanceof net.minecraft.world.item.DyeItem dye
                && level.getBlockEntity(pos) instanceof NozzleSocketBlockEntity socket) {
            if (socket.accent == dye.getDyeColor()) {
                return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
            }
            if (!level.isClientSide) {
                socket.accent = dye.getDyeColor();
                socket.notifyUpdate();
                stack.consume(1, player);
                level.playSound(null, pos, SoundEvents.DYE_USE, SoundSource.BLOCKS, 1.0f, 1.0f);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        // electro energetics items (wire spools and the like) and the computercraft addon's data cable spool work on the
        // wire pins, so the lid must not eat the click
        String namespace = BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace();
        if (AllItems.WRENCH.isIn(stack) || namespace.equals("electroenergetics")
                || namespace.equals(com.createelectroadditions.compat.ccaddon.DataCables.MOD_ID)) {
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

    public SocketKind kind() {
        return kind;
    }

    public boolean isThreePhase() {
        return kind.threePhase;
    }

    // has a data pin, the plug's fifth conductor carries the computercraft addon's data cables through
    public boolean isData() {
        return kind.data;
    }

    private Vec3[] nodes() {
        return kind.nodes;
    }

    public int[] plugContacts() {
        return kind.contacts.clone();
    }

    @Override
    public SimulatedDeviceType<SocketConnectorDevice> getDevice() {
        return ModRegistry.SOCKET_CONNECTOR_DEVICE.get();
    }

    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        Map<Integer, Vec3> nodes = new HashMap<>();
        for (int id = 0; id < nodes().length; id++) {
            nodes.put(id, nodePosition(state, id));
        }
        return nodes;
    }

    @Override
    @Nullable
    public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int id) {
        return id >= 0 && id < nodes().length ? nodePosition(state, id) : null;
    }

    @Override
    public net.minecraft.network.chat.MutableComponent getNodeLabel(Level level, BlockPos pos, BlockState state, int id) {
        String[] labels = kind.labels;
        return id >= 0 && id < labels.length ? net.minecraft.network.chat.Component.literal(labels[id])
                : ElectricalDeviceBlock.super.getNodeLabel(level, pos, state, id);
    }

    @Override
    public float getNodeSize(Level level, BlockPos pos, BlockState state, int id) {
        return kind.nodeSize();
    }

    // same rotations NozzleSocketRenderer applies to the base model, the hinge turn included
    private Vec3 nodePosition(BlockState state, int id) {
        Vec3 n = nodes()[id];
        double[] v = {n.x / 16.0 - 0.5, n.y / 16.0 - 0.5, n.z / 16.0 - 0.5};
        place(v, state.getValue(FACING), state.getValue(LID_HINGE));
        return new Vec3(v[0] + 0.5, v[1] + 0.5, v[2] + 0.5);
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
