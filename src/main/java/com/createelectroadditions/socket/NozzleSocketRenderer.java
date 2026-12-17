package com.createelectroadditions.socket;

import com.createelectroadditions.client.ModPartialModels;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.simibubi.create.foundation.blockEntity.renderer.SafeBlockEntityRenderer;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import net.createmod.catnip.render.CachedBuffers;
import net.createmod.catnip.render.SuperByteBuffer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

// the socket drawn without flywheel, whenever no NozzleSocketVisual is drawing it
public class NozzleSocketRenderer extends SafeBlockEntityRenderer<NozzleSocketBlockEntity> {

    public NozzleSocketRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    protected void renderSafe(NozzleSocketBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer,
                              int light, int overlay) {
        long perf = com.createelectroadditions.perf.Perf.CLIENT.start();
        try {
            renderTimed(be, partialTicks, ms, buffer, light, overlay);
        } finally {
            com.createelectroadditions.perf.Perf.CLIENT.end("render socket", perf);
        }
    }

    private void renderTimed(NozzleSocketBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer,
                              int light, int overlay) {
        if (be.visualized) {
            return;
        }
        BlockState state = be.getBlockState();
        SocketLook.Parts parts = SocketLook.parts(state);
        float angle = SocketLook.lidAngle(be, partialTicks);
        // a dyed socket: its accent parts drawn once more over themselves, in the dye colour
        int tint = SocketLook.tint(be);
        VertexConsumer cutout = buffer.getBuffer(RenderType.cutout());
        for (int layer = 0; layer < (tint == -1 ? 1 : 2); layer++) {
            boolean accent = layer == 1;
            SocketLook.base(part(parts.base(), accent, state), state).color(accent ? tint : -1).light(light)
                    .renderInto(ms, cutout);
            SocketLook.collar(part(parts.collar(), accent, state), state, parts.leaning()).color(accent ? tint : -1)
                    .light(light).renderInto(ms, cutout);
            SocketLook.lid(part(parts.lid(), accent, state), state, parts.leaning(), angle).color(accent ? tint : -1)
                    .light(light).renderInto(ms, cutout);
        }
    }

    private static SuperByteBuffer part(PartialModel model, boolean accent, BlockState state) {
        return CachedBuffers.partial(accent ? ModPartialModels.accentOf(model) : model, state);
    }
}
