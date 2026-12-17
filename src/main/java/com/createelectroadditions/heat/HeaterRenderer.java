package com.createelectroadditions.heat;

import com.createelectroadditions.client.ModPartialModels;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.foundation.blockEntity.renderer.SmartBlockEntityRenderer;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

// the rods glowing as they heat, the way electro energetics' resistive heater does: an orange skin over the rods,
// fully bright, as opaque as the rods are hot
public class HeaterRenderer extends SmartBlockEntityRenderer<HeaterBlockEntity> {

    public HeaterRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected void renderSafe(HeaterBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer, int light, int overlay) {
        super.renderSafe(be, partialTicks, ms, buffer, light, overlay);
        float heat = be.glow.getValue(partialTicks);
        if (heat < 0.02f) {
            return;
        }
        BlockState state = be.getBlockState();
        int alpha = (int) Mth.clamp(40 + heat * 215, 0, 255);
        CachedBuffers.partial(ModPartialModels.HEATER_GLOW[state.getValue(ElectricHeaterBlock.PART).ordinal()], state)
                .rotateYCenteredDegrees(-state.getValue(ElectricHeaterBlock.FACING).toYRot() + 180)
                .color(255, (int) (90 + heat * 70), 30, alpha)
                .disableDiffuse()
                .light(LightTexture.FULL_BRIGHT)
                .renderInto(ms, buffer.getBuffer(RenderType.translucent()));
    }
}
