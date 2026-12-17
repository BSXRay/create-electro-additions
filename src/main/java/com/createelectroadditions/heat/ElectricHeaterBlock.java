package com.createelectroadditions.heat;

import com.createelectroadditions.ModRegistry;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.base.SimpleElectricalDeviceBlock;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;

// an electric room heater in the style of electro energetics' resistive heater: a casing with three heating rods that
// glow as they heat. up to three stand side by side facing the same way and join into one heater, the first of the
// row carries the two wire terminals and draws the power for all of them
public class ElectricHeaterBlock extends SimpleElectricalDeviceBlock<HeaterDevice> implements IBE<HeaterBlockEntity> {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<HeaterPart> PART = EnumProperty.create("part", HeaterPart.class);
    // the most heaters a row joins
    public static final int MAX_ROW = 3;

    // the casing, from its front rods back to the wall, for a heater facing north
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);
    // the two terminals on top of the first heater, for one facing north
    private static final Vec3[] NODES = {new Vec3(3.0 / 16, 16.5 / 16, 11.0 / 16), new Vec3(6.0 / 16, 16.5 / 16, 11.0 / 16)};

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            Vec3 a = orient(facing, new Vec3(0, 0, 7.0 / 16));
            Vec3 b = orient(facing, new Vec3(1, 1, 1));
            SHAPES.put(facing, box(Math.min(a.x, b.x) * 16, 0, Math.min(a.z, b.z) * 16, Math.max(a.x, b.x) * 16, 16,
                    Math.max(a.z, b.z) * 16));
        }
    }

    public ElectricHeaterBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PART, HeaterPart.SINGLE));
    }

    // a point of the heater facing north turned to face the given way, about the block's middle
    static Vec3 orient(Direction facing, Vec3 p) {
        double x = p.x, z = p.z;
        int turns = Math.floorMod(facing.get2DDataValue() - Direction.NORTH.get2DDataValue(), 4);
        for (int i = 0; i < turns; i++) {
            double nx = 1 - z;
            z = x;
            x = nx;
        }
        return new Vec3(x, p.y, z);
    }

    // the way the row runs, from the first heater to the last
    public static Direction along(BlockState state) {
        return state.getValue(FACING).getClockWise();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, PART);
    }

    // its back to the wall it is put against, or facing the player when stood on the floor. a row never grows past
    // MAX_ROW: one more heater won't go down there
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite();
        BlockState state = defaultBlockState().setValue(FACING, facing);
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction along = along(state);
        int row = 1 + count(level, pos, along, facing) + count(level, pos, along.getOpposite(), facing);
        if (row > MAX_ROW) {
            return null;
        }
        return state.setValue(PART, partAt(level, pos, state));
    }

    // heaters facing the same way next to pos, going one way
    private static int count(BlockGetter level, BlockPos pos, Direction way, Direction facing) {
        int n = 0;
        BlockPos at = pos.relative(way);
        while (n < MAX_ROW && isRowMate(level.getBlockState(at), facing)) {
            n++;
            at = at.relative(way);
        }
        return n;
    }

    private static boolean isRowMate(BlockState state, Direction facing) {
        return state.getBlock() instanceof ElectricHeaterBlock && state.getValue(FACING) == facing;
    }

    private static HeaterPart partAt(BlockGetter level, BlockPos pos, BlockState state) {
        Direction facing = state.getValue(FACING);
        Direction along = along(state);
        boolean before = isRowMate(level.getBlockState(pos.relative(along.getOpposite())), facing);
        boolean after = isRowMate(level.getBlockState(pos.relative(along)), facing);
        return before ? (after ? HeaterPart.MIDDLE : HeaterPart.LAST) : (after ? HeaterPart.FIRST : HeaterPart.SINGLE);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level,
                                     BlockPos pos, BlockPos neighborPos) {
        HeaterPart part = partAt(level, pos, state);
        if (part != state.getValue(PART)) {
            // the terminals moved: electro energetics picks the new nodes up on the next tick
            level.scheduleTick(pos, this, 1);
            return state.setValue(PART, part);
        }
        return state;
    }

    // the first heater of the row, the one with the terminals, seen from any heater in it
    public static BlockPos leader(BlockGetter level, BlockPos pos, BlockState state) {
        Direction back = along(state).getOpposite();
        BlockPos at = pos;
        for (int i = 0; i < MAX_ROW - 1; i++) {
            BlockState here = level.getBlockState(at);
            if (!(here.getBlock() instanceof ElectricHeaterBlock) || here.getValue(PART).leads()) {
                break;
            }
            at = at.relative(back);
        }
        return at;
    }

    // how many heaters the row led from pos has
    public static int rowLength(BlockGetter level, BlockPos leader, BlockState state) {
        return 1 + count(level, leader, along(state), state.getValue(FACING));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public SimulatedDeviceType<HeaterDevice> getDevice() {
        return ModRegistry.HEATER_DEVICE.get();
    }

    // only the first heater of a row has terminals
    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        if (!state.getValue(PART).leads()) {
            return Map.of();
        }
        Direction facing = state.getValue(FACING);
        return Map.of(0, orient(facing, NODES[0]), 1, orient(facing, NODES[1]));
    }

    @Override
    public @Nullable Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int id) {
        return getNodePositions(level, pos, state).get(id);
    }

    @Override
    public MutableComponent getNodeLabel(Level level, BlockPos pos, BlockState state, int id) {
        return Component.translatable("create_electro_additions.heater.terminal");
    }

    @Override
    public Class<HeaterBlockEntity> getBlockEntityClass() {
        return HeaterBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends HeaterBlockEntity> getBlockEntityType() {
        return ModRegistry.HEATER_BE.get();
    }
}
