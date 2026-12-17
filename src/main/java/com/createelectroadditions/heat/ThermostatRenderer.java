package com.createelectroadditions.heat;

import com.createelectroadditions.client.ModPartialModels;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.simibubi.create.foundation.blockEntity.renderer.SmartBlockEntityRenderer;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

// the thermostat's moving parts: the dark hand shows the room's temperature, the red one the target, both turning about
// the hub at (8, 9); the knob below turns with the target. up is 27.5 °C, each degree 5.5 degrees of turn: the scale
// runs from 0 °C at the left to 55 °C at the right
public class ThermostatRenderer extends SmartBlockEntityRenderer<ThermostatBlockEntity> {

    private static final float DEG_PER_C = 5.5f;
    private static final float CENTRE_C = 27.5f;
    private static final float STOP_DEG = 155f;

    public ThermostatRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    static float degrees(float celsius) {
        return Math.max(-STOP_DEG, Math.min(STOP_DEG, (CENTRE_C - celsius) * DEG_PER_C));
    }

    @Override
    protected void renderSafe(ThermostatBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer, int light, int overlay) {
        super.renderSafe(be, partialTicks, ms, buffer, light, overlay);
        BlockState state = be.getBlockState();
        float facing = -state.getValue(ThermostatBlock.FACING).toYRot();
        VertexConsumer cutout = buffer.getBuffer(RenderType.cutout());
        float actual = Float.isNaN(be.roomC()) ? 0f : be.actualGauge.getValue(partialTicks);
        hand(ModPartialModels.THERMOSTAT_ACTUAL, state, ms, cutout, light, facing, actual, 8f, 9f);
        float target = degrees(be.targetC());
        hand(ModPartialModels.THERMOSTAT_TARGET, state, ms, cutout, light, facing, target, 8f, 9f);
        hand(ModPartialModels.THERMOSTAT_KNOB, state, ms, cutout, light, facing, target, 8f, 4.5f);
    }

    private static void hand(PartialModel model, BlockState state, PoseStack ms, VertexConsumer consumer, int light,
                             float facing, float degrees, float pivotX, float pivotY) {
        CachedBuffers.partial(model, state)
                .rotateYCenteredDegrees(facing)
                .translate(pivotX / 16f, pivotY / 16f, 0)
                .rotateZDegrees(degrees)
                .translate(-pivotX / 16f, -pivotY / 16f, 0)
                .light(light)
                .renderInto(ms, consumer);
    }
}
