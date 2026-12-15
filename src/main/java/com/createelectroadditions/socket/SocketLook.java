package com.createelectroadditions.socket;

import com.createelectroadditions.client.ModPartialModels;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import dev.engine_room.flywheel.lib.transform.Affine;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

// what a socket is drawn from and how its parts sit, shared by the instanced visual and the plain renderer
public final class SocketLook {

    private static final float OPEN_DEGREES = 105.0f;

    // base: the plate on the wall, collar: the mouth the plug goes in, lid: the flap. leaning: collar and lid lean
    // down and away from the hinge, the fluid hose connector stands straight
    public record Parts(PartialModel base, PartialModel collar, PartialModel lid, boolean leaning) {}

    private SocketLook() {
    }

    public static Parts parts(BlockState state) {
        boolean powered = state.getValue(NozzleSocketBlock.POWERED);
        SocketKind kind = state.getBlock() instanceof NozzleSocketBlock socket ? socket.kind() : SocketKind.DC;
        PartialModel base = switch (kind) {
            case DC -> powered ? ModPartialModels.SOCKET_BASE_POWERED : ModPartialModels.SOCKET_BASE;
            case THREE_PHASE -> powered ? ModPartialModels.SOCKET_BASE_THREE_PHASE_POWERED : ModPartialModels.SOCKET_BASE_THREE_PHASE;
            case DC_DATA -> powered ? ModPartialModels.SOCKET_BASE_DATA_POWERED : ModPartialModels.SOCKET_BASE_DATA;
            case THREE_PHASE_DATA -> powered ? ModPartialModels.SOCKET_BASE_THREE_PHASE_DATA_POWERED : ModPartialModels.SOCKET_BASE_THREE_PHASE_DATA;
            case FLUID -> powered ? ModPartialModels.SOCKET_BASE_FLUID_POWERED : ModPartialModels.SOCKET_BASE_FLUID;
        };
        PartialModel collar = kind.fluid()
                ? (powered ? ModPartialModels.SOCKET_COLLAR_FLUID_POWERED : ModPartialModels.SOCKET_COLLAR_FLUID)
                : powered ? ModPartialModels.SOCKET_COLLAR_POWERED : ModPartialModels.SOCKET_COLLAR;
        PartialModel lid = kind.fluid() ? ModPartialModels.SOCKET_LID_FLUID : ModPartialModels.SOCKET_LID;
        return new Parts(base, collar, lid, !kind.fluid());
    }

    // the dye a socket's accent parts are drawn in, ARGB, or -1 while undyed
    public static int tint(NozzleSocketBlockEntity be) {
        return be.accent == null ? -1 : 0xFF000000 | be.accent.getTextureDiffuseColor();
    }

    public static float lidAngle(NozzleSocketBlockEntity be, float partialTicks) {
        float t = be.lid.getValue(partialTicks);
        return (t < 0.5f ? 2 * t * t : 1 - 2 * (1 - t) * (1 - t)) * OPEN_DEGREES;
    }

    public static <T extends Affine<T>> T base(T part, BlockState state) {
        orient(part, state.getValue(NozzleSocketBlock.FACING));
        hinge(part, state);
        return part;
    }

    public static <T extends Affine<T>> T collar(T part, BlockState state, boolean leaning) {
        base(part, state);
        if (leaning) {
            tilt(part);
        }
        return part;
    }

    // the lid swings around its hinge on the collar's +z edge
    public static <T extends Affine<T>> T lid(T part, BlockState state, boolean leaning, float angle) {
        collar(part, state, leaning);
        part.translate(0, NozzleSocketBlock.LID_PIVOT_Y / 16f, NozzleSocketBlock.LID_PIVOT_Z / 16f)
                .rotateXDegrees(angle)
                .translate(0, -NozzleSocketBlock.LID_PIVOT_Y / 16f, -NozzleSocketBlock.LID_PIVOT_Z / 16f);
        return part;
    }

    // the whole socket turns so the lid hinge sits on the chosen edge
    private static <T extends Affine<T>> void hinge(T part, BlockState state) {
        Direction facing = state.getValue(NozzleSocketBlock.FACING);
        float degrees = state.getValue(NozzleSocketBlock.LID_HINGE) * 90.0f + (facing == Direction.SOUTH ? 180.0f : 0.0f);
        if (degrees != 0) {
            part.center().rotateYDegrees(degrees).uncenter();
        }
    }

    // the collar and lid lean so the mouth looks down and away from the hinge, the way a wall power socket does
    private static <T extends Affine<T>> void tilt(T part) {
        part.translate(0.5f, NozzleSocketBlock.TILT_PIVOT_Y / 16f, 0.5f)
                .rotateXDegrees(-NozzleSocketBlock.TILT_DEGREES)
                .translate(-0.5f, -NozzleSocketBlock.TILT_PIVOT_Y / 16f, -0.5f);
    }

    private static <T extends Affine<T>> void orient(T part, Direction facing) {
        part.center();
        switch (facing) {
            case UP -> part.rotateXDegrees(180);
            case NORTH -> part.rotateXDegrees(90);
            case SOUTH -> part.rotateXDegrees(270);
            case WEST -> part.rotateYDegrees(90).rotateXDegrees(90);
            case EAST -> part.rotateYDegrees(270).rotateXDegrees(90);
            default -> { }
        }
        part.uncenter();
    }
}
