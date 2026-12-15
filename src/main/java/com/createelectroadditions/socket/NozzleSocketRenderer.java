package com.createelectroadditions.socket;

import com.createelectroadditions.client.ModPartialModels;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import com.simibubi.create.foundation.blockEntity.renderer.SafeBlockEntityRenderer;
import net.createmod.catnip.render.CachedBuffers;
import net.createmod.catnip.render.SuperByteBuffer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;

public class NozzleSocketRenderer extends SafeBlockEntityRenderer<NozzleSocketBlockEntity> {

    private static final float OPEN_DEGREES = 105.0f;

    public NozzleSocketRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    protected void renderSafe(NozzleSocketBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer,
                              int light, int overlay) {
        float angle = ease(be.lid.getValue(partialTicks)) * OPEN_DEGREES;
        Direction facing = be.getBlockState().getValue(NozzleSocketBlock.FACING);
        boolean powered = be.getBlockState().getValue(NozzleSocketBlock.POWERED);

        SocketKind kind = be.getBlockState().getBlock() instanceof NozzleSocketBlock socket ? socket.kind() : SocketKind.DC;
        PartialModel basePart = switch (kind) {
            case DC -> powered ? ModPartialModels.SOCKET_BASE_POWERED : ModPartialModels.SOCKET_BASE;
            case THREE_PHASE -> powered ? ModPartialModels.SOCKET_BASE_THREE_PHASE_POWERED : ModPartialModels.SOCKET_BASE_THREE_PHASE;
            case DC_DATA -> powered ? ModPartialModels.SOCKET_BASE_DATA_POWERED : ModPartialModels.SOCKET_BASE_DATA;
            case THREE_PHASE_DATA -> powered ? ModPartialModels.SOCKET_BASE_THREE_PHASE_DATA_POWERED : ModPartialModels.SOCKET_BASE_THREE_PHASE_DATA;
            case FLUID -> powered ? ModPartialModels.SOCKET_BASE_FLUID_POWERED : ModPartialModels.SOCKET_BASE_FLUID;
        };
        SuperByteBuffer base = CachedBuffers.partial(basePart, be.getBlockState());
        int hingeIndex = be.getBlockState().getValue(NozzleSocketBlock.LID_HINGE);
        float hingeDeg = hingeIndex * 90.0f + (facing == Direction.SOUTH ? 180.0f : 0.0f);
        orient(base, facing);
        hinge(base, hingeDeg);
        base.light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        // a dyed socket: its accent parts drawn once more over themselves, in the dye colour
        int tint = be.accent == null ? -1 : 0xFF000000 | be.accent.getTextureDiffuseColor();
        if (tint != -1) {
            SuperByteBuffer accent = CachedBuffers.partial(ModPartialModels.accentOf(basePart), be.getBlockState());
            orient(accent, facing);
            hinge(accent, hingeDeg);
            accent.color(tint).light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        }

        // the fluid hose ends stand straight
        boolean leaning = !kind.fluid();
        PartialModel collarPart = kind.fluid() ? (powered ? ModPartialModels.SOCKET_COLLAR_FLUID_POWERED : ModPartialModels.SOCKET_COLLAR_FLUID)
                : powered ? ModPartialModels.SOCKET_COLLAR_POWERED : ModPartialModels.SOCKET_COLLAR;
        SuperByteBuffer collar = CachedBuffers.partial(collarPart, be.getBlockState());
        orient(collar, facing);
        hinge(collar, hingeDeg);
        if (leaning) {
            tilt(collar);
        }
        collar.light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        if (tint != -1) {
            SuperByteBuffer accent = CachedBuffers.partial(ModPartialModels.accentOf(collarPart), be.getBlockState());
            orient(accent, facing);
            hinge(accent, hingeDeg);
            if (leaning) {
                tilt(accent);
            }
            accent.color(tint).light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        }

        PartialModel lidPart = kind.fluid() ? ModPartialModels.SOCKET_LID_FLUID : ModPartialModels.SOCKET_LID;
        SuperByteBuffer lid = CachedBuffers.partial(lidPart, be.getBlockState());
        orient(lid, facing);
        hinge(lid, hingeDeg);
        if (leaning) {
            tilt(lid);
        }
        // the lid swings around its hinge on the collar's +z edge
        lid.translate(0, NozzleSocketBlock.LID_PIVOT_Y / 16f, NozzleSocketBlock.LID_PIVOT_Z / 16f)
                .rotateXDegrees(angle)
                .translate(0, -NozzleSocketBlock.LID_PIVOT_Y / 16f, -NozzleSocketBlock.LID_PIVOT_Z / 16f);
        lid.light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        if (tint != -1) {
            SuperByteBuffer accent = CachedBuffers.partial(ModPartialModels.accentOf(lidPart), be.getBlockState());
            orient(accent, facing);
            hinge(accent, hingeDeg);
            if (leaning) {
                tilt(accent);
            }
            accent.translate(0, NozzleSocketBlock.LID_PIVOT_Y / 16f, NozzleSocketBlock.LID_PIVOT_Z / 16f)
                    .rotateXDegrees(angle)
                    .translate(0, -NozzleSocketBlock.LID_PIVOT_Y / 16f, -NozzleSocketBlock.LID_PIVOT_Z / 16f);
            accent.color(tint).light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        }
    }

    // the whole socket turns so the lid hinge sits on the chosen edge
    private static void hinge(SuperByteBuffer buf, float degrees) {
        if (degrees != 0) {
            buf.center().rotateYDegrees(degrees).uncenter();
        }
    }

    // the collar and lid lean so the mouth looks down and away from the hinge, the way a wall power socket does
    private static void tilt(SuperByteBuffer buf) {
        buf.translate(0.5f, NozzleSocketBlock.TILT_PIVOT_Y / 16f, 0.5f)
                .rotateXDegrees(-NozzleSocketBlock.TILT_DEGREES)
                .translate(-0.5f, -NozzleSocketBlock.TILT_PIVOT_Y / 16f, -0.5f);
    }

    private static void orient(SuperByteBuffer buf, Direction facing) {
        buf.center();
        switch (facing) {
            case UP -> buf.rotateXDegrees(180);
            case NORTH -> buf.rotateXDegrees(90);
            case SOUTH -> buf.rotateXDegrees(270);
            case WEST -> buf.rotateYDegrees(90).rotateXDegrees(90);
            case EAST -> buf.rotateYDegrees(270).rotateXDegrees(90);
            default -> { }
        }
        buf.uncenter();
    }

    private static float ease(float t) {
        return t < 0.5f ? 2 * t * t : 1 - 2 * (1 - t) * (1 - t);
    }
}
