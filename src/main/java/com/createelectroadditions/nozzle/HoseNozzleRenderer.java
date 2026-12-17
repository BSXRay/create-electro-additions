package com.createelectroadditions.nozzle;

import com.createelectroadditions.client.ModPartialModels;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.foundation.blockEntity.renderer.SafeBlockEntityRenderer;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import net.createmod.catnip.render.CachedBuffers;
import net.createmod.catnip.render.SuperByteBuffer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

public class HoseNozzleRenderer extends SafeBlockEntityRenderer<HoseNozzleBlockEntity> {

    public HoseNozzleRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    protected void renderSafe(HoseNozzleBlockEntity be, float partialTicks, PoseStack ms,
                              MultiBufferSource buffer, int light, int overlay) {
        long perf = com.createelectroadditions.perf.Perf.CLIENT.start();
        try {
            renderTimed(be, partialTicks, ms, buffer, light, overlay);
        } finally {
            com.createelectroadditions.perf.Perf.CLIENT.end("render plug", perf);
        }
    }

    private void renderTimed(HoseNozzleBlockEntity be, float partialTicks, PoseStack ms,
                              MultiBufferSource buffer, int light, int overlay) {
        if (be.visualized) return;

        BlockState state = be.getBlockState();
        if (be.isLocking()) {
            // the lock ring turns about the plug's axis, it has no handlebars
            SuperByteBuffer ring = CachedBuffers.partial(ModPartialModels.LOCKING_NOZZLE_RING, state);
            ring.translate(0.5f, -be.getRingSlide(partialTicks), 0.5f).rotateYDegrees(-be.getRingAngle(partialTicks)).translate(-0.5f, 0.0f, -0.5f);
            ring.light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
            return;
        }
        float fold = be.getHandlebarFold(partialTicks);
        boolean fluid = be.isFluid();
        bar(ms, buffer, state, light, fluid ? ModPartialModels.FLUID_NOZZLE_HANDLEBAR_LEFT : ModPartialModels.HOSE_NOZZLE_HANDLEBAR_LEFT,
                HoseNozzleHandlebars.LEFT_PIVOT_X, -HoseNozzleHandlebars.RETRACT_DEGREES * fold);
        bar(ms, buffer, state, light, fluid ? ModPartialModels.FLUID_NOZZLE_HANDLEBAR_RIGHT : ModPartialModels.HOSE_NOZZLE_HANDLEBAR_RIGHT,
                HoseNozzleHandlebars.RIGHT_PIVOT_X, HoseNozzleHandlebars.RETRACT_DEGREES * fold);
    }

    private static void bar(PoseStack ms, MultiBufferSource buffer, BlockState state, int light,
                            PartialModel model, float pivotX, float degrees) {
        SuperByteBuffer part = CachedBuffers.partial(model, state);
        part.translate(pivotX, HoseNozzleHandlebars.PIVOT_Y, 0.0f)
                .rotateZDegrees(degrees)
                .translate(-pivotX, -HoseNozzleHandlebars.PIVOT_Y, 0.0f);
        part.light(light).renderInto(ms, buffer.getBuffer(RenderType.cutout()));
    }
}
