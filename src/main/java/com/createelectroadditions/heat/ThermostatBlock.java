package com.createelectroadditions.heat;

import com.createelectroadditions.ModRegistry;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

// the wall thermostat: a brass plate with a dial, a dark hand for the room's temperature and a red one for the target,
// and a knob that turns with the target. it finds the room it hangs in by itself and runs every heater facing into it
public class ThermostatBlock extends Block implements IBE<ThermostatBlockEntity>, IWrenchable {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    // the dial's body and its knob, in sixteenths, for one facing south with its back on the wall at z = 0
    static final double[] BODY = {4, 3, 0, 12, 13, 1.4};
    static final double[] KNOB = {7, 3.5, 0, 9, 5.5, 2.2};
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            SHAPES.put(facing, Shapes.or(box(facing, BODY), box(facing, KNOB)));
        }
    }

    public ThermostatBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.SOUTH));
    }

    // a point of the thermostat facing south turned to face the given way, as its blockstate turns the model
    static Vec3 orient(Direction facing, Vec3 p) {
        int turns = switch (facing) {
            case WEST -> 1;
            case NORTH -> 2;
            case EAST -> 3;
            default -> 0;
        };
        double x = p.x, z = p.z;
        for (int i = 0; i < turns; i++) {
            double nx = 1 - z;
            z = x;
            x = nx;
        }
        return new Vec3(x, p.y, z);
    }

    private static VoxelShape box(Direction facing, double[] b) {
        Vec3 a = orient(facing, new Vec3(b[0] / 16, b[1] / 16, b[2] / 16));
        Vec3 c = orient(facing, new Vec3(b[3] / 16, b[4] / 16, b[5] / 16));
        return Shapes.box(Math.min(a.x, c.x), a.y, Math.min(a.z, c.z), Math.max(a.x, c.x), c.y, Math.max(a.z, c.z));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite();
        return defaultBlockState().setValue(FACING, facing);
    }

    // the panel opens on the client
    @Override
    protected net.minecraft.world.InteractionResult useWithoutItem(BlockState state, net.minecraft.world.level.Level level, BlockPos pos,
                                                                  net.minecraft.world.entity.player.Player player, net.minecraft.world.phys.BlockHitResult hit) {
        if (level.isClientSide) {
            ThermostatScreen.open(pos);
        }
        return net.minecraft.world.InteractionResult.sidedSuccess(level.isClientSide);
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
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    public Class<ThermostatBlockEntity> getBlockEntityClass() {
        return ThermostatBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends ThermostatBlockEntity> getBlockEntityType() {
        return ModRegistry.THERMOSTAT_BE.get();
    }
}
