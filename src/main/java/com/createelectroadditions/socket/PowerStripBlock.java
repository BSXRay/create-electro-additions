package com.createelectroadditions.socket;

import com.createelectroadditions.ModRegistry;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

// a site power distributor: four sockets, one input at the back marked blue and three outputs, a main switch and
// an ammeter on the input. every plug in it meets the same five nodes, so
// whatever comes in at one port goes out at the others. the physics kind is its own body you can grab and carry, the
// static kind stays put like a block, see the recipes to turn one into the other
public class PowerStripBlock extends Block implements IBE<PowerStripBlockEntity>, IWrenchable,
        ElectricalDeviceBlock<SocketConnectorDevice> {

    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    // the plug's conductors, L1 or +, N or -, L2, L3 and data, five nodes for each: the input on 0 to 4, the three
    // outputs on 5 to 19, a bus inside on 20 to 24. the main switch joins input and bus, each output's switch joins
    // the bus and that output, see PowerStripBlockEntity.syncSwitches
    static final int[] INPUT = {0, 1, 2, 3, 4};
    static final int[] BUS = {20, 21, 22, 23, 24};
    private static final int NODES = 25;

    static int[] outputNodes(int output) {
        int base = 5 * (output + 1);
        return new int[] {base, base + 1, base + 2, base + 3, base + 4};
    }
    private static final String[] LABELS = {"L1", "N", "L2", "L3", "D"};
    private static final VoxelShape SHAPE = Shapes.box(1 / 16.0, 0.0, 1 / 16.0, 15 / 16.0, 11 / 16.0, 15 / 16.0);

    private final boolean physics;

    public PowerStripBlock(BlockBehaviour.Properties properties, boolean physics) {
        super(properties);
        this.physics = physics;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    // the input faces whoever places it
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (physics && level instanceof ServerLevel serverLevel) {
            com.createelectroadditions.nozzle.SubLevelAssemblyUtil.assembleSingleBlock(serverLevel, pos, "[power strip]");
        }
    }

    // a click flips the switch
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, net.minecraft.world.entity.player.Player player,
            net.minecraft.world.phys.BlockHitResult hit) {
        // the switches live in the block entity: a new block state would shake a physics strip and the plugs in it
        int which = switchAt(state, pos, hit.getLocation());
        if (which < 0) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof PowerStripBlockEntity strip) {
            strip.toggle(which);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // the switches on the cover, in model pixels of the north facing model: main by the input, then the outputs
    private static final double[][] SWITCHES = {{8, 12}, {3.5, 8}, {8, 3.5}, {12.5, 8}};

    // the switch nearest a click on the cover, 0 the main one and 1 to 3 the outputs', -1 for a click lower down
    private static int switchAt(BlockState state, BlockPos pos, Vec3 hit) {
        Vec3 local = hit.subtract(pos.getX(), pos.getY(), pos.getZ());
        if (local.y < 10.0 / 16.0) {
            return -1;
        }
        // turn the click back into the north facing model, a quarter turn at a time
        double x = local.x - 0.5;
        double z = local.z - 0.5;
        int turns = state.getValue(FACING).get2DDataValue() == 2 ? 0 : (state.getValue(FACING).get2DDataValue() + 2) % 4;
        for (int i = 0; i < turns; i++) {
            double t = x;
            x = z;
            z = -t;
        }
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < SWITCHES.length; i++) {
            double dx = SWITCHES[i][0] / 16.0 - 0.5 - x;
            double dz = SWITCHES[i][1] / 16.0 - 0.5 - z;
            double d = dx * dx + dz * dz;
            if (d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }

    // the ports in order: the input at the back, then the outputs clockwise from it. the front, with the meter and
    // the switch, faces whoever places it
    static Direction[] ports(BlockState state) {
        Direction in = state.getValue(FACING).getOpposite();
        return new Direction[] {in, in.getClockWise(), in.getOpposite(), in.getCounterClockWise()};
    }

    // --- electro energetics nodes on the copper contacts ---

    @Override
    public SimulatedDeviceType<SocketConnectorDevice> getDevice() {
        return ModRegistry.SOCKET_CONNECTOR_DEVICE.get();
    }

    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        Map<Integer, Vec3> nodes = new HashMap<>();
        for (int id = 0; id < NODES; id++) {
            nodes.put(id, nodePosition(state, id));
        }
        return nodes;
    }

    @Override
    @Nullable
    public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int id) {
        return id >= 0 && id < NODES ? nodePosition(state, id) : null;
    }

    @Override
    public MutableComponent getNodeLabel(Level level, BlockPos pos, BlockState state, int id) {
        return id >= 0 && id < NODES ? Component.literal((id < 5 ? "In " : id >= 20 ? "Bus " : "Out " + (id / 5) + " ") + LABELS[id % 5])
                : ElectricalDeviceBlock.super.getNodeLabel(level, pos, state, id);
    }

    @Override
    public float getNodeSize(Level level, BlockPos pos, BlockState state, int id) {
        return 0.01f;
    }

    // the nodes sit hidden inside the box: wires reach them only through the plugs
    private static Vec3 nodePosition(BlockState state, int id) {
        return new Vec3(0.5, 0.4, 0.5);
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
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        removeWiresByPlayer(context.getPlayer(), context.getLevel(), context.getClickedPos());
        return IWrenchable.super.onSneakWrenched(state, context);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        IBE.onRemove(state, level, pos, newState);
    }

    @Override
    public Class<PowerStripBlockEntity> getBlockEntityClass() {
        return PowerStripBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends PowerStripBlockEntity> getBlockEntityType() {
        return ModRegistry.POWER_STRIP_BE.get();
    }
}
