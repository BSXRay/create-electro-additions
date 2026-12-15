package com.createelectroadditions.client;

import com.createelectroadditions.cable.CableTag;
import com.createelectroadditions.cable.NozzleCables;
import com.mojang.blaze3d.vertex.PoseStack;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.List;

// name tags clipped onto wires and hoses, drawn like the computercraft electro energetics addon's paper labels: a paper
// band round the wire with the tag hanging off it, and looking at it shows the name under the crosshair
public final class CableTags {

    // electro energetics' label colour and how far under the crosshair the name sits
    private static final int LABEL_COLOR = 0xFFFBDD7D;
    private static final int LABEL_OFFSET = 33;

    public static final LayeredDraw.Layer OVERLAY = CableTags::renderLabel;

    private CableTags() {
    }

    public record Hovered(ClientCables.Cable cable, int tag) {}

    // where a tag hangs on the wire this frame
    public static Vector3d position(ClientCables.Cable cable, CableTag tag, float partial) {
        List<ClientCables.Point> points = cable.points;
        double f = Mth.clamp(tag.at(), 0f, 1f) * (points.size() - 1);
        int i = Mth.clamp((int) Math.floor(f), 0, Math.max(0, points.size() - 2));
        Vector3d a = points.get(i).renderPos(partial, new Vector3d());
        if (points.size() < 2) {
            return a;
        }
        Vector3d b = points.get(i + 1).renderPos(partial, new Vector3d());
        return a.lerp(b, Mth.clamp(f - i, 0.0, 1.0));
    }

    // which way the wire runs at a tag
    private static Vector3d tangent(ClientCables.Cable cable, CableTag tag, float partial) {
        List<ClientCables.Point> points = cable.points;
        if (points.size() < 2) {
            return new Vector3d(1, 0, 0);
        }
        int i = Mth.clamp((int) Math.floor(Mth.clamp(tag.at(), 0f, 1f) * (points.size() - 1)), 0, points.size() - 2);
        Vector3d d = points.get(i + 1).renderPos(partial, new Vector3d()).sub(points.get(i).renderPos(partial, new Vector3d()));
        return d.lengthSquared() < 1.0e-9 ? new Vector3d(1, 0, 0) : d.normalize();
    }

    // the tag the player looks at, if any
    @Nullable
    public static Hovered hovered(Minecraft mc) {
        if (mc.player == null) {
            return null;
        }
        CableClampTargeting.Pick pick = CableClampTargeting.pick(mc, mc.player);
        if (pick == null || pick.cable().tags.isEmpty() || pick.cable().points.isEmpty()) {
            return null;
        }
        ClientCables.Cable cable = pick.cable();
        Vector3d spot = cable.points.get(Mth.clamp(pick.index(), 0, cable.points.size() - 1)).position;
        int best = -1;
        double bestDist = NozzleCables.TAG_REACH * NozzleCables.TAG_REACH;
        for (int i = 0; i < cable.tags.size(); i++) {
            double d = position(cable, cable.tags.get(i), 1f).distanceSquared(spot);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best < 0 ? null : new Hovered(cable, best);
    }

    // electro energetics' wire tie at every tag, unturned like its own
    private static final double TIE_DISTANCE = 48.0;

    public static void renderTies(ClientLevel level, PoseStack ms, MultiBufferSource buffers, Vec3 camera, float partial) {
        for (ClientCables.Cable cable : ClientCables.all()) {
            if (cable.tags.isEmpty() || cable.points.isEmpty()) {
                continue;
            }
            for (CableTag tag : cable.tags) {
                Vector3d p = position(cable, tag, partial);
                // a paper label is too small to see from far away
                if (p.distanceSquared(camera.x, camera.y, camera.z) > TIE_DISTANCE * TIE_DISTANCE) {
                    continue;
                }
                Vector3d along = tangent(cable, tag, partial);
                double flat = Math.sqrt(along.x * along.x + along.z * along.z);
                ms.pushPose();
                ms.translate(p.x - camera.x, p.y - camera.y, p.z - camera.z);
                // the band runs along the model's z: turned onto the wire, then upside down so the paper hangs below
                CachedBuffers.partial(ModPartialModels.CABLE_NAME_TAG, Blocks.ANDESITE.defaultBlockState())
                        .rotateYDegrees((float) Math.toDegrees(Math.atan2(along.x, along.z)))
                        .rotateXDegrees((float) Math.toDegrees(-Math.atan2(along.y, flat)))
                        .rotateZDegrees(180f)
                        .light(LevelRenderer.getLightColor(level, BlockPos.containing(p.x, p.y, p.z)))
                        .renderInto(ms, buffers.getBuffer(RenderType.cutout()));
                ms.popPose();
            }
        }
    }

    private static void renderLabel(GuiGraphics graphics, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) {
            return;
        }
        Hovered hovered = hovered(mc);
        if (hovered == null) {
            return;
        }
        Component text = Component.literal(hovered.cable().tags.get(hovered.tag()).name())
                .withStyle(net.minecraft.ChatFormatting.ITALIC, net.minecraft.ChatFormatting.BOLD);
        int x = (graphics.guiWidth() - mc.font.width(text)) / 2;
        int y = graphics.guiHeight() / 2 + LABEL_OFFSET;
        graphics.drawString(mc.font, text, x, y, LABEL_COLOR);
    }
}
