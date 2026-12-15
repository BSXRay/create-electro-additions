package com.createelectroadditions.client;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.cable.NozzleCableRope;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.UUID;

// draws each nozzle wire as a square tube with electro energetics' heavily insulated wire texture,
// smoothed through the physics points so the sag reads as a curve and not a chain of sticks.
// a hot wire gets a second, slightly wider glowing shell over the insulation. with the debugView config value on,
// every curve the wire is drawn from is shown as coloured lines on top
public final class CableRenderer {

    private static final ResourceLocation WIRE_TEXTURE = ResourceLocation.fromNamespaceAndPath("electroenergetics", "block/wire");
    private static final double HALF = NozzleCableRope.RADIUS;
    private static final double GLOW_HALF = NozzleCableRope.RADIUS * 1.12;
    private static final int SUBDIVISIONS = 8;
    // a wire steeper than this (the up part of its direction) carries its tube sides from its neighbour
    private static final double STEEP = 0.95;
    private static final int SOFTEN_PASSES = 6;
    // a turn sharper than about 70 degrees counts as a kink or a short wiggle, a natural bend turns far less per link
    private static final double SPIKE_COS = 0.34;
    private static final int DESPIKE_PASSES = 6;
    // a stretch of up to this many links that ends this close to where it began is a small loop
    private static final int LOOP_REACH = 6;
    private static final double LOOP_GAP = 0.45;
    // links steeper than this are left alone, and a loop must lie within this height band
    private static final double FLAT_SLOPE = 0.5;
    private static final double FLAT_BAND = 0.4;
    private static final double SOFTEN_STRENGTH = 0.4;
    // turns gentler than about 20 degrees between neighbouring curve points are left alone
    private static final double CORNER_COS = 0.94;
    // texture regions in pixels of the 16x16 wire texture: the black insulation strip and the copper strip
    private static final float[] INSULATION_UV = {0, 0, 8, 2};
    private static final float[] COPPER_UV = {8, 2, 16, 4};
    // a glow starts once the wire passes this share of its burn through temperature
    private static final float GLOW_START = 0.5f;

    private record Style(double half, float[] uv, int r, int g, int b, int a, boolean fullBright) {}

    private static final Style INSULATION = new Style(HALF, INSULATION_UV, 255, 255, 255, 255, false);
    // a fluid hose: its own rubber texture, the whole sprite
    private static final ResourceLocation HOSE_TEXTURE = CreateElectroAdditions.id("block/hose/fluid_hose");
    private static final Style HOSE = new Style(HALF, new float[] {0, 0, 16, 16}, 255, 255, 255, 255, false);
    // a dyed wire takes its colour from electro energetics' coloured wire strips, two pixels high each, the way its
    // own dyed heavily insulated wire does. a dyed hose is a light grey hose tinted in the dye colour
    private static final ResourceLocation COLORED_WIRE_TEXTURE = ResourceLocation.fromNamespaceAndPath("electroenergetics", "block/colored_wire");
    private static final ResourceLocation DYED_HOSE_TEXTURE = CreateElectroAdditions.id("block/hose/fluid_hose_dyeable");
    // by dye colour id: white, orange, magenta, light blue, yellow, lime, pink, gray, light gray, cyan, purple, blue,
    // brown, green, red, black. the left or right half of the texture and the strip's top row
    private static final int[][] COLOR_STRIPS = {{8, 2}, {8, 12}, {8, 4}, {0, 8}, {0, 12}, {8, 10}, {0, 4}, {8, 0},
            {0, 2}, {8, 8}, {0, 6}, {8, 6}, {8, 14}, {0, 10}, {0, 14}, {0, 0}};
    private static final Style[] COLORED_WIRES = new Style[16];
    private static final Style[] DYED_HOSES = new Style[16];

    private static Style coloredWire(int color) {
        int c = Mth.clamp(color, 0, 15);
        if (COLORED_WIRES[c] == null) {
            int[] strip = COLOR_STRIPS[c];
            COLORED_WIRES[c] = new Style(HALF, new float[] {strip[0], strip[1], strip[0] + 8, strip[1] + 2},
                    255, 255, 255, 255, false);
        }
        return COLORED_WIRES[c];
    }

    private static Style dyedHose(int color) {
        int c = Mth.clamp(color, 0, 15);
        if (DYED_HOSES[c] == null) {
            int rgb = net.minecraft.world.item.DyeColor.byId(c).getTextureDiffuseColor();
            DYED_HOSES[c] = new Style(HALF, new float[] {0, 0, 16, 16}, (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF,
                    255, false);
        }
        return DYED_HOSES[c];
    }

    // the wire the clamp meter is aimed at shines through a faint white shell
    private static final Style CLAMP_HIGHLIGHT = new Style(NozzleCableRope.RADIUS * 1.3, INSULATION_UV, 255, 255, 255, 90, true);

    private CableRenderer() {
    }

    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || ClientCables.all().isEmpty()) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera = event.getCamera().getPosition();
        TextureAtlasSprite sprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(WIRE_TEXTURE);
        TextureAtlasSprite hoseSprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(HOSE_TEXTURE);
        TextureAtlasSprite coloredSprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(COLORED_WIRE_TEXTURE);
        TextureAtlasSprite dyedHoseSprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(DYED_HOSE_TEXTURE);
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType solid = RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS);
        RenderType glowing = RenderType.entityTranslucentEmissive(InventoryMenu.BLOCK_ATLAS);
        PoseStack.Pose pose = event.getPoseStack().last();

        List<List<Vector3d>> paths = new ArrayList<>();
        List<int[]> lights = new ArrayList<>();
        List<Float> glows = new ArrayList<>();
        List<Style> styles = new ArrayList<>();
        List<TextureAtlasSprite> sprites = new ArrayList<>();
        List<Vector3d> highlighted = null;
        Frustum frustum = event.getFrustum();
        for (ClientCables.Cable cable : ClientCables.all()) {
            List<Vector3d> points = renderPoints(cable, partial);
            if (points.size() < 2) {
                continue;
            }
            // pin the ends to where the nozzles are drawn this frame
            Vector3d a = anchor(level, cable.subA, cable.posA, partial);
            Vector3d b = anchor(level, cable.subB, cable.posB, partial);
            if (a != null) {
                points.set(0, a);
            }
            if (b != null) {
                points.set(points.size() - 1, b);
            }
            lockEnds(level, cable, points, partial);
            // a wire out of view isn't smoothed or drawn at all
            if (frustum != null && !frustum.isVisible(bounds(points))) {
                continue;
            }
            // a wire lying still comes out the same every frame: its smoothed curve and the light along it are kept
            Shape shape = SHAPES.computeIfAbsent(cable, c -> new Shape());
            if (!shape.matches(points)) {
                shape.store(points);
                shape.path = easeEnds(soften(smooth(despike(points))));
                shape.lights = null;
            }
            if (shape.lights == null || ++shape.lightAge > LIGHT_REFRESH_FRAMES) {
                shape.lights = segmentLights(level, shape.path);
                shape.lightAge = 0;
            }
            paths.add(shape.path);
            lights.add(shape.lights);
            if (cable == CableClampTargeting.targeted()) {
                highlighted = shape.path;
            }
            glows.add(Mth.clamp((cable.heat - GLOW_START) / (1f - GLOW_START), 0f, 1f));
            boolean hose = isHose(level, cable);
            sprites.add(cable.color < 0 ? (hose ? hoseSprite : sprite) : hose ? dyedHoseSprite : coloredSprite);
            styles.add(cable.color < 0 ? (hose ? HOSE : INSULATION) : hose ? dyedHose(cable.color) : coloredWire(cable.color));
        }

        // in the debug view the wire itself isn't drawn, only the lines it is made from
        if (ClientCables.debugOn()) {
            paths.clear();
            highlighted = null;
        }
        VertexConsumer consumer = buffers.getBuffer(solid);
        for (int i = 0; i < paths.size(); i++) {
            drawTube(consumer, pose, paths.get(i), lights.get(i), sprites.get(i), camera, styles.get(i));
        }
        buffers.endBatch(solid);

        consumer = buffers.getBuffer(glowing);
        boolean anyGlow = false;
        for (int i = 0; i < paths.size(); i++) {
            float glow = glows.get(i);
            if (glow <= 0f) {
                continue;
            }
            anyGlow = true;
            // dull red first, toward bright orange right before it burns through
            Style style = new Style(GLOW_HALF, COPPER_UV, 255, (int) (60 + 110 * glow), (int) (20 + 30 * glow),
                    (int) (40 + 200 * glow), true);
            drawTube(consumer, pose, paths.get(i), null, sprite, camera, style);
        }
        if (highlighted != null) {
            anyGlow = true;
            drawTube(consumer, pose, highlighted, null, sprite, camera, CLAMP_HIGHLIGHT);
        }
        if (anyGlow) {
            buffers.endBatch(glowing);
        }
        CableTags.renderTies(level, event.getPoseStack(), buffers, camera, partial);
        buffers.endBatch(RenderType.cutout());

        // debug view (debugView config value): every layer the wire's look is made from, each in its own colour
        //   green line + crosses: the physics nodes on the server, red where a node touches something, a big yellow
        //   cross at the one in hand
        //   grey line: the curve as the server sent it last, before the client interpolates it
        //   pink line: that curve interpolated for this frame, ends pinned to the plugs
        //   orange line: the smoothed path the textured wire is drawn along
        //   cyan crosses: the plug anchors the ends are pinned to
        if (ClientCables.debugOn()) {
            RenderType lines = RenderType.lines();
            VertexConsumer debugLines = buffers.getBuffer(lines);
            for (ClientCables.Cable cable : ClientCables.all()) {
                for (int i = 0; i + 1 < cable.points.size(); i++) {
                    line(debugLines, pose, cable.points.get(i).latest(), cable.points.get(i + 1).latest(), camera, 170, 170, 170);
                }
                List<Vector3d> points = renderPoints(cable, partial);
                Vector3d a = anchor(level, cable.subA, cable.posA, partial);
                Vector3d b = anchor(level, cable.subB, cable.posB, partial);
                if (a != null && !points.isEmpty()) {
                    points.set(0, a);
                    cross(debugLines, pose, a, 0.2, camera, 40, 230, 255);
                }
                if (b != null && !points.isEmpty()) {
                    points.set(points.size() - 1, b);
                    cross(debugLines, pose, b, 0.2, camera, 40, 230, 255);
                }
                lockEnds(level, cable, points, partial);
                for (int i = 0; i + 1 < points.size(); i++) {
                    line(debugLines, pose, points.get(i), points.get(i + 1), camera, 255, 60, 220);
                }
                Shape shape = SHAPES.get(cable);
                if (shape != null && shape.path != null) {
                    for (int i = 0; i + 1 < shape.path.size(); i++) {
                        line(debugLines, pose, shape.path.get(i), shape.path.get(i + 1), camera, 255, 150, 30);
                    }
                }
                ClientCables.Debug debug = ClientCables.debug(cable.id);
                if (debug != null) {
                    List<Vector3d> nodes = debug.nodes();
                    for (int i = 0; i < nodes.size(); i++) {
                        if (i + 1 < nodes.size()) {
                            line(debugLines, pose, nodes.get(i), nodes.get(i + 1), camera, 60, 255, 90);
                        }
                        byte f = i < debug.flags().length ? debug.flags()[i] : 0;
                        if ((f & com.createelectroadditions.network.CableDebugPacket.HELD) != 0) {
                            cross(debugLines, pose, nodes.get(i), 0.25, camera, 255, 230, 0);
                        } else if ((f & com.createelectroadditions.network.CableDebugPacket.TOUCHING) != 0) {
                            cross(debugLines, pose, nodes.get(i), 0.08, camera, 255, 40, 40);
                        } else {
                            cross(debugLines, pose, nodes.get(i), 0.08, camera, 60, 255, 90);
                        }
                    }
                }
            }
            buffers.endBatch(lines);
        }
    }

    // a hose between fluid plugs, drawn as one
    private static boolean isHose(ClientLevel level, ClientCables.Cable cable) {
        return cable.posA != null && level.getBlockState(cable.posA).getBlock() instanceof com.createelectroadditions.nozzle.FluidNozzleBlock
                || cable.posB != null && level.getBlockState(cable.posB).getBlock() instanceof com.createelectroadditions.nozzle.FluidNozzleBlock;
    }

    private static void cross(VertexConsumer consumer, PoseStack.Pose pose, Vector3d c, double s, Vec3 camera,
                              int r, int g, int b) {
        line(consumer, pose, new Vector3d(c).sub(s, 0, 0), new Vector3d(c).add(s, 0, 0), camera, r, g, b);
        line(consumer, pose, new Vector3d(c).sub(0, s, 0), new Vector3d(c).add(0, s, 0), camera, r, g, b);
        line(consumer, pose, new Vector3d(c).sub(0, 0, s), new Vector3d(c).add(0, 0, s), camera, r, g, b);
    }

    private static void line(VertexConsumer consumer, PoseStack.Pose pose, Vector3d p, Vector3d q, Vec3 camera,
                             int r, int g, int b) {
        float nx = (float) (q.x - p.x);
        float ny = (float) (q.y - p.y);
        float nz = (float) (q.z - p.z);
        float len = Mth.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1.0e-6f) {
            return;
        }
        nx /= len;
        ny /= len;
        nz /= len;
        consumer.addVertex(pose, (float) (p.x - camera.x), (float) (p.y - camera.y), (float) (p.z - camera.z))
                .setColor(r, g, b, 255).setNormal(pose, nx, ny, nz);
        consumer.addVertex(pose, (float) (q.x - camera.x), (float) (q.y - camera.y), (float) (q.z - camera.z))
                .setColor(r, g, b, 255).setNormal(pose, nx, ny, nz);
    }

    // the smoothed curve of one wire and the light along it, kept while the wire's points don't change
    private static final class Shape {
        double[] input = new double[0];
        List<Vector3d> path;
        int[] lights;
        int lightAge;

        boolean matches(List<Vector3d> points) {
            if (path == null || input.length != points.size() * 3) {
                return false;
            }
            for (int i = 0; i < points.size(); i++) {
                Vector3d p = points.get(i);
                if (input[i * 3] != p.x || input[i * 3 + 1] != p.y || input[i * 3 + 2] != p.z) {
                    return false;
                }
            }
            return true;
        }

        void store(List<Vector3d> points) {
            input = new double[points.size() * 3];
            for (int i = 0; i < points.size(); i++) {
                Vector3d p = points.get(i);
                input[i * 3] = p.x;
                input[i * 3 + 1] = p.y;
                input[i * 3 + 2] = p.z;
            }
        }
    }

    private static final Map<ClientCables.Cable, Shape> SHAPES = new WeakHashMap<>();
    // light changes slowly, so a still wire looks it up again only every few frames
    private static final int LIGHT_REFRESH_FRAMES = 20;

    private static AABB bounds(List<Vector3d> points) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (Vector3d p : points) {
            minX = Math.min(minX, p.x);
            minY = Math.min(minY, p.y);
            minZ = Math.min(minZ, p.z);
            maxX = Math.max(maxX, p.x);
            maxY = Math.max(maxY, p.y);
            maxZ = Math.max(maxZ, p.z);
        }
        // the smoothed curve may swing a little past its points
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(0.5);
    }

    // the light in the middle of each stretch of the curve
    private static int[] segmentLights(ClientLevel level, List<Vector3d> path) {
        int[] out = new int[Math.max(0, path.size() - 1)];
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int i = 0; i < out.length; i++) {
            Vector3d p = path.get(i);
            Vector3d q = path.get(i + 1);
            at.set(Mth.floor((p.x + q.x) * 0.5), Mth.floor((p.y + q.y) * 0.5), Mth.floor((p.z + q.z) * 0.5));
            out[i] = LevelRenderer.getLightColor(level, at);
        }
        return out;
    }

    private static List<Vector3d> renderPoints(ClientCables.Cable cable, float partial) {
        List<Vector3d> out = new ArrayList<>(cable.points.size());
        for (ClientCables.Point point : cable.points) {
            out.add(point.renderPos(partial, new Vector3d()));
        }
        return out;
    }

    // the wire right at a plug goes with the plug as it is drawn this frame: those points are taken from the plug's own
    // space and blended into the rest, fully at the plug and fading out along the first stretch. otherwise the plug,
    // drawn on sable's clock, and the wire, drawn on the server's, shake against each other while the plug moves
    private static void lockEnds(ClientLevel level, ClientCables.Cable cable, List<Vector3d> points, float partial) {
        lockEnd(level, cable.subA, cable.localA, points, partial, true);
        lockEnd(level, cable.subB, cable.localB, points, partial, false);
    }

    private static void lockEnd(ClientLevel level, @Nullable UUID subId, List<Vector3d> local, List<Vector3d> points,
                                float partial, boolean fromA) {
        if (subId == null || local.isEmpty() || points.size() < 2) {
            return;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null || !(container.getSubLevel(subId) instanceof ClientSubLevel sub)) {
            return;
        }
        int k = Math.min(local.size(), points.size() / 2);
        for (int j = 0; j < k; j++) {
            int i = fromA ? j : points.size() - 1 - j;
            Vector3d locked = sub.renderPose(partial).transformPosition(local.get(j), new Vector3d());
            double w = 1.0 - j / (double) k;
            points.get(i).lerp(locked, w);
        }
    }

    @Nullable
    private static Vector3d anchor(ClientLevel level, @Nullable UUID subId, @Nullable BlockPos pos, float partial) {
        if (subId == null || pos == null) {
            return null;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null || !(container.getSubLevel(subId) instanceof ClientSubLevel sub)) {
            return null;
        }
        return sub.renderPose(partial).transformPosition(NozzleCableRope.localAnchor(pos), new Vector3d());
    }

    // catmull rom through every point, the curve still passes exactly through the physics points
    private static List<Vector3d> smooth(List<Vector3d> points) {
        int n = points.size();
        List<Vector3d> out = new ArrayList<>((n - 1) * SUBDIVISIONS + 1);
        for (int i = 0; i < n - 1; i++) {
            Vector3d p0 = points.get(Math.max(i - 1, 0));
            Vector3d p1 = points.get(i);
            Vector3d p2 = points.get(i + 1);
            Vector3d p3 = points.get(Math.min(i + 2, n - 1));
            for (int s = 0; s < SUBDIVISIONS; s++) {
                double t = s / (double) SUBDIVISIONS;
                double t2 = t * t;
                double t3 = t2 * t;
                // the curve may swing past its points; it may never dip below the lower of the two it runs
                // between, otherwise a wire lying on the ground sags into it between two points
                double y = Math.min(Math.max(catmull(p0.y, p1.y, p2.y, p3.y, t, t2, t3), Math.min(p1.y, p2.y)), Math.max(p1.y, p2.y));
                out.add(new Vector3d(
                        catmull(p0.x, p1.x, p2.x, p3.x, t, t2, t3),
                        y,
                        catmull(p0.z, p1.z, p2.z, p3.z, t, t2, t3)));
            }
        }
        out.add(new Vector3d(points.get(n - 1)));
        return out;
    }

    // takes out the spots where the physics rope folded back on itself: a point where the wire turns back sharply
    // is set between its neighbours, and a short stretch that runs in a small loop back to where it started is laid
    // straight. everything else stays exactly where the physics put it, and the ends never move
    // the stretch from i to j stays within a small height band, so it lies on the ground and isn't held up
    private static boolean flat(List<Vector3d> points, int i, int j) {
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (int k = i; k <= j; k++) {
            min = Math.min(min, points.get(k).y);
            max = Math.max(max, points.get(k).y);
        }
        return max - min < FLAT_BAND;
    }

    private static List<Vector3d> despike(List<Vector3d> points) {
        int n = points.size();
        List<Vector3d> out = new ArrayList<>(n);
        for (Vector3d p : points) {
            out.add(new Vector3d(p));
        }
        if (n < 3) {
            return out;
        }
        for (int i = 0; i < n - 3; i++) {
            for (int j = Math.min(n - 1, i + LOOP_REACH); j >= i + 3; j--) {
                if (out.get(i).distance(out.get(j)) < LOOP_GAP && flat(out, i, j)) {
                    for (int k = i + 1; k < j; k++) {
                        out.get(i).lerp(out.get(j), (k - i) / (double) (j - i), out.get(k));
                    }
                    break;
                }
            }
        }
        Vector3d in = new Vector3d();
        Vector3d next = new Vector3d();
        for (int pass = 0; pass < DESPIKE_PASSES; pass++) {
            boolean changed = false;
            for (int i = 1; i < n - 1; i++) {
                Vector3d prev = out.get(i - 1);
                Vector3d p = out.get(i);
                Vector3d after = out.get(i + 1);
                p.sub(prev, in);
                after.sub(p, next);
                double lengths = in.length() * next.length();
                // only where the wire lies flat: a wire lifted up or hanging over an edge turns sharply on purpose
                boolean level = Math.abs(in.y) < FLAT_SLOPE * in.length() && Math.abs(next.y) < FLAT_SLOPE * next.length();
                if (level && (lengths < 1.0e-8 || in.dot(next) / lengths < SPIKE_COS)) {
                    prev.add(after, p).mul(0.5);
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
        return out;
    }

    // a light touch after the curve: each inner point is nudged a little toward the middle of its neighbours, which
    // rounds off the sharpest corners without changing the shape. points are never lowered, so a wire on the ground
    // or over an edge stays out of the blocks. the ends stay where they are
    private static List<Vector3d> soften(List<Vector3d> curve) {
        int n = curve.size();
        if (n < 3) {
            return curve;
        }
        List<Vector3d> current = curve;
        for (int pass = 0; pass < SOFTEN_PASSES; pass++) {
            List<Vector3d> next = new ArrayList<>(n);
            next.add(current.get(0));
            for (int i = 1; i < n - 1; i++) {
                Vector3d p = current.get(i);
                Vector3d prev = current.get(i - 1);
                Vector3d after = current.get(i + 1);
                // only corners are rounded, a curve that is already smooth stays exactly as it is
                double turn = com.createelectroadditions.cable.CableSpline.turnCos(prev, p, after);
                if (turn > CORNER_COS) {
                    next.add(p);
                    continue;
                }
                Vector3d moved = new Vector3d(
                        p.x + ((prev.x + after.x) * 0.5 - p.x) * SOFTEN_STRENGTH,
                        p.y + ((prev.y + after.y) * 0.5 - p.y) * SOFTEN_STRENGTH,
                        p.z + ((prev.z + after.z) * 0.5 - p.z) * SOFTEN_STRENGTH);
                moved.y = Math.max(moved.y, curve.get(i).y);
                next.add(moved);
            }
            next.add(current.get(n - 1));
            current = next;
        }
        return current;
    }

    // the wire right at each plug is redrawn as one smooth sweep: it starts the way the plug's outlet points and
    // runs into the rest of the wire in its direction there (a cubic hermite curve between the two), so it leaves the
    // plug in an even arc instead of a tight hook. the plug end and everything past the sweep stay as they are
    private static List<Vector3d> easeEnds(List<Vector3d> path) {
        int n = path.size();
        if (n < 8) {
            return path;
        }
        double total = 0.0;
        for (int i = 1; i < n; i++) {
            total += path.get(i).distance(path.get(i - 1));
        }
        double reach = Math.min(EASE_LENGTH, total * 0.35);
        List<Vector3d> out = new ArrayList<>(path);
        ease(out, reach, true);
        ease(out, reach, false);
        return out;
    }

    private static void ease(List<Vector3d> path, double reach, boolean fromStart) {
        int n = path.size();
        java.util.function.IntFunction<Vector3d> at = i -> path.get(fromStart ? i : n - 1 - i);
        // where the sweep joins the wire, and the outlet's direction from the first straight bit
        double run = 0.0;
        int join = 1;
        int outletEnd = 1;
        for (; join < n / 2; join++) {
            run += at.apply(join).distance(at.apply(join - 1));
            if (run < OUTLET_RUN) {
                outletEnd = join;
            }
            if (run >= reach) {
                break;
            }
        }
        if (join < 3 || join >= n - 1) {
            return;
        }
        Vector3d p0 = at.apply(0);
        Vector3d p1 = at.apply(join);
        Vector3d t0 = new Vector3d(at.apply(outletEnd)).sub(p0);
        Vector3d t1 = new Vector3d(at.apply(join + 1)).sub(at.apply(join - 1));
        if (t0.lengthSquared() < 1.0e-10 || t1.lengthSquared() < 1.0e-10) {
            return;
        }
        // tangents as long as the way between the two ends: a round, even arc
        double chord = p0.distance(p1);
        double strength = Math.max(chord, run * 0.6) * EASE_TENSION;
        t0.normalize(strength);
        t1.normalize(strength);
        double floor = Math.min(p0.y, p1.y);
        for (int i = 1; i < join; i++) {
            double t = i / (double) join;
            double t2 = t * t;
            double t3 = t2 * t;
            double h00 = 2 * t3 - 3 * t2 + 1;
            double h10 = t3 - 2 * t2 + t;
            double h01 = -2 * t3 + 3 * t2;
            double h11 = t3 - t2;
            Vector3d p = new Vector3d(
                    h00 * p0.x + h10 * t0.x + h01 * p1.x + h11 * t1.x,
                    h00 * p0.y + h10 * t0.y + h01 * p1.y + h11 * t1.y,
                    h00 * p0.z + h10 * t0.z + h01 * p1.z + h11 * t1.z);
            // never lower than the lower end, so it doesn't sink into the ground it lies on
            p.y = Math.max(p.y, floor);
            path.set(fromStart ? i : n - 1 - i, p);
        }
    }

    // how much wire at each plug is drawn as one smooth sweep, at most
    private static final double EASE_LENGTH = 1.2;
    // the bit right at the plug that says which way its outlet points
    private static final double OUTLET_RUN = 0.15;
    // how far the sweep keeps each end's direction before it turns: higher is rounder
    private static final double EASE_TENSION = 1.1;

    private static double catmull(double p0, double p1, double p2, double p3, double t, double t2, double t3) {
        return 0.5 * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
    }

    private static void drawTube(VertexConsumer consumer, PoseStack.Pose pose, List<Vector3d> path,
                                 @Nullable int[] lights, TextureAtlasSprite sprite, Vec3 camera, Style style) {
        int n = path.size();
        Vector3d[][] rings = new Vector3d[n][];
        Vector3d[] tangents = new Vector3d[n];
        for (int i = 0; i < n; i++) {
            Vector3d tangent = new Vector3d(path.get(Math.min(i + 1, n - 1))).sub(path.get(Math.max(i - 1, 0)));
            // two points on top of each other have no direction: the ring takes its neighbour's, never a made up one
            tangents[i] = tangent.lengthSquared() < 1.0e-10 ? null : tangent.normalize();
        }
        for (int i = 1; i < n; i++) {
            if (tangents[i] == null) {
                tangents[i] = tangents[i - 1];
            }
        }
        for (int i = n - 2; i >= 0; i--) {
            if (tangents[i] == null) {
                tangents[i] = tangents[i + 1];
            }
        }
        for (int i = 0; i < n; i++) {
            if (tangents[i] == null) {
                tangents[i] = new Vector3d(1, 0, 0);
            }
        }
        Vector3d[] sides = twistFreeSides(path, tangents);
        for (int i = 0; i < n; i++) {
            Vector3d side = sides[i];
            Vector3d up = new Vector3d(side).cross(tangents[i]).normalize();
            Vector3d c = path.get(i);
            rings[i] = new Vector3d[]{
                    corner(c, side, up, 1, 1, style.half()), corner(c, side, up, -1, 1, style.half()),
                    corner(c, side, up, -1, -1, style.half()), corner(c, side, up, 1, -1, style.half())};
        }
        float[] uv = style.uv();
        float u0 = sprite.getU(uv[0] / 16f);
        float v0 = sprite.getV(uv[1] / 16f);
        float v1 = sprite.getV(uv[3] / 16f);
        float uSpan = (uv[2] - uv[0]) / 16f;
        for (int i = 0; i < n - 1; i++) {
            int light = style.fullBright() || lights == null || i >= lights.length ? LightTexture.FULL_BRIGHT : lights[i];
            // the strip is 8 pixels long for half a block of wire
            float length = (float) path.get(i).distance(path.get(i + 1));
            float u1 = sprite.getU(uv[0] / 16f + Math.min(uSpan, length));
            for (int k = 0; k < 4; k++) {
                int k2 = (k + 1) % 4;
                Vector3d a = rings[i][k];
                Vector3d b = rings[i][k2];
                Vector3d c = rings[i + 1][k2];
                Vector3d d = rings[i + 1][k];
                Vector3d normal = new Vector3d(a).add(b).sub(path.get(i)).sub(path.get(i)).normalize();
                vertex(consumer, pose, a, camera, u0, v0, light, normal, style);
                vertex(consumer, pose, b, camera, u0, v1, light, normal, style);
                vertex(consumer, pose, c, camera, u1, v1, light, normal, style);
                vertex(consumer, pose, d, camera, u1, v0, light, normal, style);
            }
        }
    }

    // the sides of the square tube along the wire. the frame is carried from ring to ring without turning about the
    // wire, so the tube never jumps. lying flat it should stand level, so at every ring that isn't steep the turn to
    // level is measured (a square looks the same every quarter turn, so only the nearest quarter counts) and those
    // turns are smoothed out over TWIST_SPREAD of wire: the tube evens out slowly along its length instead of
    // twisting at one spot. the result only depends on how the wire lies, so it doesn't spin while it moves
    private static Vector3d[] twistFreeSides(List<Vector3d> path, Vector3d[] tangents) {
        int n = tangents.length;
        Vector3d[] carried = new Vector3d[n];
        Vector3d first = level(tangents[0]);
        carried[0] = first != null ? first : carry(new Vector3d(1, 0, 0), tangents[0]);
        for (int i = 1; i < n; i++) {
            carried[i] = transport(carried[i - 1], tangents[i - 1], tangents[i]);
        }
        double quarter = Math.PI / 2.0;
        double[] turn = new double[n];
        double[] weight = new double[n];
        double last = 0.0;
        for (int i = 0; i < n; i++) {
            Vector3d level = level(tangents[i]);
            if (level == null) {
                continue;
            }
            Vector3d up = new Vector3d(carried[i]).cross(tangents[i]);
            double a = Math.atan2(level.dot(up), level.dot(carried[i]));
            // the quarter turn nearest the last one measured, so the turns run on without jumps
            a += quarter * Math.rint((last - a) / quarter);
            turn[i] = a;
            last = a;
            double flat = 1.0 - Math.abs(tangents[i].y);
            // only the flat bits really ask to be level, a steep bit hardly at all
            weight[i] = flat * flat * flat * flat;
        }
        double[] along = new double[n];
        for (int i = 1; i < n; i++) {
            along[i] = along[i - 1] + path.get(i).distance(path.get(i - 1));
        }
        double[] smoothed = new double[n];
        int from = 0;
        for (int i = 0; i < n; i++) {
            while (along[i] - along[from] > TWIST_SPREAD * 3.0) {
                from++;
            }
            double sum = 0.0;
            double total = 0.0;
            for (int j = from; j < n && along[j] - along[i] <= TWIST_SPREAD * 3.0; j++) {
                if (weight[j] <= 0.0) {
                    continue;
                }
                double d = (along[j] - along[i]) / TWIST_SPREAD;
                double w = weight[j] * Math.exp(-0.5 * d * d);
                sum += turn[j] * w;
                total += w;
            }
            smoothed[i] = total > 1.0e-9 ? sum / total : Double.NaN;
        }
        // where no ring nearby lies level the tube keeps the turn of the nearest one that does
        double carriedTurn = last;
        for (int i = n - 1; i >= 0; i--) {
            if (Double.isNaN(smoothed[i])) {
                smoothed[i] = carriedTurn;
            } else {
                carriedTurn = smoothed[i];
            }
        }
        // the tube never turns faster than MAX_TWIST per block of wire, both ways along it, so a turn is always
        // spread over a long stretch and never happens on one segment
        for (int i = 1; i < n; i++) {
            double limit = MAX_TWIST * (along[i] - along[i - 1]);
            smoothed[i] = Math.clamp(smoothed[i], smoothed[i - 1] - limit, smoothed[i - 1] + limit);
        }
        for (int i = n - 2; i >= 0; i--) {
            double limit = MAX_TWIST * (along[i + 1] - along[i]);
            smoothed[i] = Math.clamp(smoothed[i], smoothed[i + 1] - limit, smoothed[i + 1] + limit);
        }
        Vector3d[] sides = new Vector3d[n];
        for (int i = 0; i < n; i++) {
            double a = smoothed[i];
            Vector3d up = new Vector3d(carried[i]).cross(tangents[i]);
            sides[i] = new Vector3d(carried[i]).mul(Math.cos(a)).add(up.mul(Math.sin(a))).normalize();
        }
        return sides;
    }

    // the side that lies level for a wire running this way, null where it runs almost straight up or down
    @Nullable
    private static Vector3d level(Vector3d tangent) {
        if (Math.abs(tangent.y) > STEEP) {
            return null;
        }
        return new Vector3d(tangent).cross(0, 1, 0).normalize();
    }

    // how far along the wire a turn of the tube is spread out
    private static final double TWIST_SPREAD = 1.5;
    // the fastest the tube turns about itself, radians per block of wire (about 60 degrees)
    private static final double MAX_TWIST = 1.05;

    // the side of the previous ring, turned along with the wire from its direction to the next: the same turn the
    // wire makes, so even at a sharp bend the tube keeps its sides and doesn't flip
    private static Vector3d transport(Vector3d side, Vector3d from, Vector3d to) {
        Vector3d next = new org.joml.Quaterniond().rotationTo(from, to).transform(new Vector3d(side));
        return carry(next, to);
    }

    // the side vector of the previous ring, turned just enough to stand square on the new tangent
    private static Vector3d carry(Vector3d side, Vector3d tangent) {
        Vector3d next = new Vector3d(side).sub(new Vector3d(tangent).mul(side.dot(tangent)));
        if (next.lengthSquared() < 1.0e-8) {
            next = new Vector3d(tangent).cross(1, 0, 0);
        }
        return next.normalize();
    }

    private static Vector3d corner(Vector3d center, Vector3d side, Vector3d up, int s, int u, double half) {
        return new Vector3d(center).add(side.x * s * half, side.y * s * half, side.z * s * half)
                .add(up.x * u * half, up.y * u * half, up.z * u * half);
    }

    private static void vertex(VertexConsumer consumer, PoseStack.Pose pose, Vector3d p, Vec3 camera, float u, float v,
                               int light, Vector3d normal, Style style) {
        // camera relative in double first, world coordinates are too big for float precision
        consumer.addVertex(pose, (float) (p.x - camera.x), (float) (p.y - camera.y), (float) (p.z - camera.z))
                .setColor(style.r(), style.g(), style.b(), style.a())
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(pose, (float) normal.x, (float) normal.y, (float) normal.z);
    }
}
