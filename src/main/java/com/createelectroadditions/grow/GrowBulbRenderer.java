package com.createelectroadditions.grow;

import com.george_vi.electroenergetics.CEEPartialModels;
import com.george_vi.electroenergetics.content.bulb.BulbBlock;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.foundation.blockEntity.renderer.SmartBlockEntityRenderer;
import com.simibubi.create.foundation.render.RenderTypes;
import dev.engine_room.flywheel.lib.transform.TransformStack;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

// the filament and glow of a grow bulb: electro energetics' bulb filament raised into the long glass, glowing warm like
// the plain bulb, with the glow stretched along the glass
public class GrowBulbRenderer extends SmartBlockEntityRenderer<GrowBulbBlockEntity> {

    // the long glass runs from 4 to 14 sixteenths, the plain bulb's from 4 to 10: the filament sits this much higher
    private static final float RAISE = 2.0f / 16.0f;
    private static final int RED = 255;
    private static final int GREEN = 200;
    private static final int BLUE = 140;

    public GrowBulbRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected void renderSafe(GrowBulbBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer, int light, int overlay) {
        super.renderSafe(be, partialTicks, ms, buffer, light, overlay);
        BlockState state = be.getBlockState();
        Direction facing = state.getValue(BulbBlock.FACING);
        ms.pushPose();
        // the same turn the bulb's own renderer gives it
        TransformStack.of(ms).center()
                .rotateYDegrees(facing.getAxis().isHorizontal() ? (int) facing.toYRot() : 0)
                .rotateXDegrees(facing == Direction.DOWN ? 180 : facing.getAxis().isHorizontal() ? 270 : 0)
                .rotateZDegrees(facing.getAxis() == Direction.Axis.Z ? 180 : 0)
                .rotateYDegrees(state.getValue(BulbBlock.ROLL) ? 90 : 0)
                .uncenter();
        float lit = be.glow.getValue(partialTicks);
        if (lit > 0.5f) {
            float k = lit - 0.3f;
            int color = ((int) (RED * k) << 16) | ((int) (GREEN * k) << 8) | (int) (BLUE * k);
            CachedBuffers.partial(CEEPartialModels.BULB_FILAMENT_BRIGHT, state)
                    .translate(0, RAISE, 0)
                    .color(color)
                    .disableDiffuse()
                    .renderInto(ms, buffer.getBuffer(RenderTypes.additive()));
            glow(state, ms, buffer, color, 3.5f, 5.25f);
            glow(state, ms, buffer, color, 3.0625f, 4.6f);
        } else {
            int c = lit > 0.05f ? Math.min(255, (int) (lit * 330) + 22) : 60;
            CachedBuffers.partial(CEEPartialModels.BULB_FILAMENT, state)
                    .translate(0, RAISE, 0)
                    .light(lit > 0.05f ? LightTexture.FULL_BRIGHT : light)
                    .color(c, (int) (c * GREEN / 255f), (int) (c * BLUE / 255f), 255)
                    .renderInto(ms, buffer.getBuffer(RenderType.cutout()));
        }
        ms.popPose();
    }

    // the indicator bulb's glow, as the plain bulb draws it, around the middle of the long glass
    private static void glow(BlockState state, PoseStack ms, MultiBufferSource buffer, int color, float wide, float tall) {
        CachedBuffers.partial(CEEPartialModels.INDICATOR_BULB_GLOW, state)
                .light(LightTexture.FULL_BRIGHT)
                .color(color)
                .disableDiffuse()
                .translate(0.5f, 0.4375f + RAISE, 0.5f)
                .scale(wide, tall, wide)
                .translate(-0.25f, -0.3125f, -0.5f)
                .renderInto(ms, buffer.getBuffer(RenderTypes.additive()));
    }
}
