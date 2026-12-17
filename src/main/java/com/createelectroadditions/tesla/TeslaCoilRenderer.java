package com.createelectroadditions.tesla;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.simibubi.create.foundation.blockEntity.renderer.SmartBlockEntityRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

// the sparks of a tesla coil: every strand a ribbon turned to the camera, a wide faint violet glow under a thin
// white core, both added onto what is behind them and fully bright
public class TeslaCoilRenderer extends SmartBlockEntityRenderer<TeslaCoilBlockEntity> {

    // the lightning render type, but without writing depth and drawn from both sides, so glows overlap softly
    private static final RenderType ARC = Types.ARC;

    public TeslaCoilRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected void renderSafe(TeslaCoilBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer, int light, int overlay) {
        super.renderSafe(be, partialTicks, ms, buffer, light, overlay);
        if (be.arcs.isEmpty()) {
            return;
        }
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()
                .subtract(Vec3.atLowerCornerOf(be.getBlockPos()));
        VertexConsumer consumer = buffer.getBuffer(ARC);
        Matrix4f pose = ms.last().pose();
        for (TeslaArc arc : be.arcs) {
            float fade = Math.max(0.0f, Math.min(1.0f, arc.fade())) * arc.flicker;
            float boost = arc.strike ? 1.25f : 1.0f;
            for (TeslaArc.Strand strand : arc.strands) {
                ribbon(consumer, pose, camera, strand.points(), strand.width() * 4.0f, 0.45f, 0.35f, 1.0f, 0.22f * fade * boost);
                ribbon(consumer, pose, camera, strand.points(), strand.width() * 1.8f, 0.6f, 0.7f, 1.0f, 0.45f * fade * boost);
                ribbon(consumer, pose, camera, strand.points(), strand.width() * 0.6f, 1.0f, 1.0f, 1.0f, 0.95f * fade);
            }
        }
    }

    // a strip along the points, as wide as width at the start and thinner towards the end, facing the camera
    private static void ribbon(VertexConsumer consumer, Matrix4f pose, Vec3 camera, List<Vec3> points, float width,
                               float r, float g, float b, float a) {
        int n = points.size();
        if (n < 2 || a <= 0.0f) {
            return;
        }
        Vec3 prevLeft = null;
        Vec3 prevRight = null;
        for (int i = 0; i < n; i++) {
            Vec3 p = points.get(i);
            Vec3 tangent = points.get(Math.min(n - 1, i + 1)).subtract(points.get(Math.max(0, i - 1)));
            Vec3 side = tangent.cross(camera.subtract(p));
            double length = side.length();
            side = length < 1e-6 ? new Vec3(width * 0.5, 0, 0) : side.scale(width * 0.5 * (1.0 - 0.6 * i / (n - 1)) / length);
            Vec3 left = p.add(side);
            Vec3 right = p.subtract(side);
            if (prevLeft != null) {
                vertex(consumer, pose, prevLeft, r, g, b, a);
                vertex(consumer, pose, prevRight, r, g, b, a);
                vertex(consumer, pose, right, r, g, b, a);
                vertex(consumer, pose, left, r, g, b, a);
            }
            prevLeft = left;
            prevRight = right;
        }
    }

    private static void vertex(VertexConsumer consumer, Matrix4f pose, Vec3 p, float r, float g, float b, float a) {
        consumer.addVertex(pose, (float) p.x, (float) p.y, (float) p.z).setColor(r, g, b, a);
    }

    @Override
    public boolean shouldRenderOffScreen(TeslaCoilBlockEntity be) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 128;
    }

    @Override
    public AABB getRenderBoundingBox(TeslaCoilBlockEntity be) {
        double reach = TeslaCoilBlockEntity.reach(TeslaCoilBlockEntity.maxStrength()) + 2.0;
        return new AABB(be.getBlockPos()).expandTowards(0, 4, 0).inflate(reach);
    }

    private static final class Types extends RenderType {
        static final RenderType ARC = create("create_electro_additions_tesla_arc", DefaultVertexFormat.POSITION_COLOR,
                VertexFormat.Mode.QUADS, 8192, false, true, CompositeState.builder()
                        .setShaderState(RENDERTYPE_LIGHTNING_SHADER)
                        .setWriteMaskState(COLOR_WRITE)
                        .setTransparencyState(LIGHTNING_TRANSPARENCY)
                        .setCullState(NO_CULL)
                        .setOutputState(WEATHER_TARGET)
                        .createCompositeState(false));

        private Types(String name, VertexFormat format, VertexFormat.Mode mode, int bufferSize, boolean crumbling,
                      boolean sort, Runnable setup, Runnable clear) {
            super(name, format, mode, bufferSize, crumbling, sort, setup, clear);
        }
    }
}
