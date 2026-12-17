package com.createelectroadditions.socket;

import com.george_vi.electroenergetics.CEEPartialModels;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.foundation.blockEntity.renderer.SafeBlockEntityRenderer;
import net.createmod.catnip.render.CachedBuffers;
import net.createmod.catnip.render.SuperByteBuffer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

// the needle of electro energetics' panel ammeter on the front, turned by the current through the input
public class PowerStripRenderer extends SafeBlockEntityRenderer<PowerStripBlockEntity> {

    // the needle's pivot and the meter's size, in model pixels, see the ammeter in power_strip.json, which lies face up
    private static final float PIVOT_X = 7.25f / 16f;
    private static final float PIVOT_Y = 13.375f / 16f;
    private static final float PIVOT_Z = 7.25f / 16f;
    private static final float SCALE = 0.5f;

    public PowerStripRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    protected void renderSafe(PowerStripBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer,
                              int light, int overlay) {
        long perf = com.createelectroadditions.perf.Perf.CLIENT.start();
        try {
            renderTimed(be, partialTicks, ms, buffer, light, overlay);
        } finally {
            com.createelectroadditions.perf.Perf.CLIENT.end("render power strip", perf);
        }
    }

    private void renderTimed(PowerStripBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer,
                              int light, int overlay) {
        BlockState state = be.getBlockState();
        float turn = switch (state.getValue(PowerStripBlock.FACING)) {
            case EAST -> 90.0f;
            case SOUTH -> 180.0f;
            case WEST -> 270.0f;
            default -> 0.0f;
        };
        SuperByteBuffer dial = CachedBuffers.partial(CEEPartialModels.PANEL_ATTACHMENT_DIAL, state);
        dial.translate(0.5f, 0.0f, 0.5f).rotateYDegrees(-turn).translate(-0.5f, 0.0f, -0.5f)
                .translate(PIVOT_X, PIVOT_Y, PIVOT_Z)
                .rotateXDegrees(90.0f)
                .rotateZ(be.getNeedle(partialTicks) * (float) (Math.PI / 2))
                .scale(SCALE);
        dial.light(light).renderInto(ms, buffer.getBuffer(RenderType.solid()));
        for (int i = 0; i < 4; i++) {
            SuperByteBuffer handle = CachedBuffers.partial(be.isOn(i) ? com.createelectroadditions.client.ModPartialModels.STRIP_SWITCH_ON[i]
                    : com.createelectroadditions.client.ModPartialModels.STRIP_SWITCH_OFF[i], state);
            handle.translate(0.5f, 0.0f, 0.5f).rotateYDegrees(-turn).translate(-0.5f, 0.0f, -0.5f);
            handle.light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        }
    }
}
