package com.createelectroadditions.grow;

import com.createelectroadditions.ModRegistry;
import com.george_vi.electroenergetics.content.bulb.BulbBlock;
import com.george_vi.electroenergetics.content.bulb.BulbBlockEntity;
import com.george_vi.electroenergetics.content.bulb.BulbDevice;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

// electro energetics' bulb with a long glass: it draws more power and its light makes the plants around it grow
// faster. the socket, its wire nodes, facing and roll are the bulb's own
public class GrowBulbBlock extends BulbBlock {

    // the bulb standing on the floor, in sixteenths: the socket with its two terminals, the long glass and its cap
    private static final double[][] BOXES = {
            {5, 0, 5, 11, 2, 11},
            {6, 2, 6, 10, 5, 10},
            {5, 4, 5, 11, 14, 11},
            {6, 14, 6, 10, 15, 10},
    };
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.values()) {
            VoxelShape shape = Shapes.empty();
            for (double[] b : BOXES) {
                shape = Shapes.or(shape, box(facing, b));
            }
            SHAPES.put(facing, shape.optimize());
        }
    }

    public GrowBulbBlock(Properties properties) {
        super(properties, false);
    }

    // the box of a bulb pointing up turned to point the way it faces: its foot stays on the face it hangs from
    private static VoxelShape box(Direction facing, double[] b) {
        double x0 = b[0], y0 = b[1], z0 = b[2], x1 = b[3], y1 = b[4], z1 = b[5];
        return switch (facing) {
            case UP -> box(x0, y0, z0, x1, y1, z1);
            case DOWN -> box(x0, 16 - y1, z0, x1, 16 - y0, z1);
            case NORTH -> box(x0, z0, 16 - y1, x1, z1, 16 - y0);
            case SOUTH -> box(x0, z0, y0, x1, z1, y1);
            case WEST -> box(16 - y1, z0, x0, 16 - y0, z1, x1);
            case EAST -> box(y0, z0, x0, y1, z1, x1);
        };
    }

    @Override
    public SimulatedDeviceType<BulbDevice> getDevice() {
        return ModRegistry.GROW_BULB_DEVICE.get();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    // the bulb mends with glass into electro energetics' own bulb: a grow bulb never breaks into that kind, so it skips it
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public Class<BulbBlockEntity> getBlockEntityClass() {
        return BulbBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends BulbBlockEntity> getBlockEntityType() {
        return ModRegistry.GROW_BULB_BE.get();
    }
}
