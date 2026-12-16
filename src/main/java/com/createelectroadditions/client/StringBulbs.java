package com.createelectroadditions.client;

import com.createelectroadditions.CreateElectroAdditions;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.List;

// the bulbs along string lights: a little socket under the wire and a coloured glass bulb below it. lit, the bulbs
// glow at full brightness, twinkle softly and shine through a halo that always faces the camera
public final class StringBulbs {

    // an undyed string is a green wire, the way fairy lights usually are
    public static final int WIRE_COLOR = 13;
    private static final double SPACING = 0.5;
    private static final ResourceLocation WHITE = CreateElectroAdditions.id("block/string_lights/white");
    private static final ResourceLocation GLOW = CreateElectroAdditions.id("block/string_lights/glow");
    // warm red, amber, green, blue, pink, warm white
    private static final int[] COLORS = {0xFF3B30, 0xFFB020, 0x4CD964, 0x3B8BFF, 0xFF5FC8, 0xFFF1C8};
    private static final int SOCKET = 0x23331F;

    public record Run(List<Vector3d> path, int[] lights, boolean lit, int seed) {}

    private StringBulbs() {
    }

    public static void render(List<Run> runs, PoseStack.Pose pose, MultiBufferSource.BufferSource buffers, Camera camera,
                              float time, double wireHalf) {
        if (runs.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        TextureAtlasSprite white = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(WHITE);
        TextureAtlasSprite glow = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(GLOW);
        Vec3 cam = camera.getPosition();

        RenderType solid = RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS);
        VertexConsumer solidConsumer = buffers.getBuffer(solid);
        for (Run run : runs) {
            walk(run, (i, at, segment) -> {
                int world = run.lights() == null || run.lights().length == 0 ? LightTexture.FULL_BRIGHT
                        : run.lights()[Mth.clamp(segment, 0, run.lights().length - 1)];
                int light = run.lit() ? LightTexture.FULL_BRIGHT : world;
                double top = at.y - wireHalf;
                box(solidConsumer, pose, cam, white, at.x, top - 0.035, at.z, 0.035, 0.035, 0.035, SOCKET, 255, world);
                int color = COLORS[Math.floorMod(i + run.seed(), COLORS.length)];
                // lit, the glass glows almost white hot with a touch of its colour
                int glass = run.lit() ? toWhite(color, 0.35f * twinkle(time, i, run.seed())) : scale(color, 0.45f);
                box(solidConsumer, pose, cam, white, at.x, top - 0.13, at.z, 0.045, 0.065, 0.045, glass, 255, light);
            });
        }
        buffers.endBatch(solid);

        RenderType halo = RenderType.entityTranslucentEmissive(InventoryMenu.BLOCK_ATLAS);
        VertexConsumer haloConsumer = buffers.getBuffer(halo);
        Vector3f left = camera.getLeftVector();
        Vector3f up = camera.getUpVector();
        boolean any = false;
        for (Run run : runs) {
            if (!run.lit()) {
                continue;
            }
            any = true;
            walk(run, (i, at, segment) -> {
                int color = COLORS[Math.floorMod(i + run.seed(), COLORS.length)];
                float shine = twinkle(time, i, run.seed());
                double y = at.y - wireHalf - 0.13;
                billboard(haloConsumer, pose, cam, glow, at.x, y, at.z, left, up, 0.09f, 0xFFFFFF, (int) (255 * shine));
                billboard(haloConsumer, pose, cam, glow, at.x, y, at.z, left, up, 0.2f, color, 255);
                billboard(haloConsumer, pose, cam, glow, at.x, y, at.z, left, up, 0.55f, color, (int) (120 * shine));
            });
        }
        if (any) {
            buffers.endBatch(halo);
        }
    }

    private interface BulbVisitor {
        void bulb(int index, Vector3d at, int segment);
    }

    // a bulb every SPACING along the path, the first half a spacing in from the plug
    private static void walk(Run run, BulbVisitor visitor) {
        List<Vector3d> path = run.path();
        if (path == null || path.size() < 2) {
            return;
        }
        double along = 0.0;
        double next = SPACING * 0.75;
        int index = 0;
        Vector3d at = new Vector3d();
        for (int s = 1; s < path.size(); s++) {
            Vector3d p = path.get(s - 1);
            Vector3d q = path.get(s);
            double length = p.distance(q);
            while (length > 1.0e-6 && next <= along + length) {
                p.lerp(q, (next - along) / length, at);
                visitor.bulb(index++, at, s - 1);
                next += SPACING;
            }
            along += length;
        }
    }

    // each bulb breathes on its own slow rhythm, between about three quarters and full brightness
    private static float twinkle(float time, int index, int seed) {
        float phase = (index * 2.39f + (seed & 0xFF) * 0.1f);
        float speed = 0.09f + 0.04f * ((index * 7 + seed) & 3);
        return 0.72f + 0.28f * Mth.sin(time * speed + phase);
    }

    private static int toWhite(int rgb, float f) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return (int) (r + (255 - r) * f) << 16 | (int) (g + (255 - g) * f) << 8 | (int) (b + (255 - b) * f);
    }

    private static int scale(int rgb, float f) {
        int r = Mth.clamp((int) (((rgb >> 16) & 0xFF) * f), 0, 255);
        int g = Mth.clamp((int) (((rgb >> 8) & 0xFF) * f), 0, 255);
        int b = Mth.clamp((int) ((rgb & 0xFF) * f), 0, 255);
        return r << 16 | g << 8 | b;
    }

    private static void box(VertexConsumer c, PoseStack.Pose pose, Vec3 cam, TextureAtlasSprite sprite,
                            double cx, double cy, double cz, double hx, double hy, double hz, int rgb, int a, int light) {
        float x0 = (float) (cx - hx - cam.x), x1 = (float) (cx + hx - cam.x);
        float y0 = (float) (cy - hy - cam.y), y1 = (float) (cy + hy - cam.y);
        float z0 = (float) (cz - hz - cam.z), z1 = (float) (cz + hz - cam.z);
        // up, down, north, south, west, east
        quad(c, pose, sprite, rgb, a, light, 0, 1, 0, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0);
        quad(c, pose, sprite, rgb, a, light, 0, -1, 0, x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1);
        quad(c, pose, sprite, rgb, a, light, 0, 0, -1, x1, y1, z0, x1, y0, z0, x0, y0, z0, x0, y1, z0);
        quad(c, pose, sprite, rgb, a, light, 0, 0, 1, x0, y1, z1, x0, y0, z1, x1, y0, z1, x1, y1, z1);
        quad(c, pose, sprite, rgb, a, light, -1, 0, 0, x0, y1, z0, x0, y0, z0, x0, y0, z1, x0, y1, z1);
        quad(c, pose, sprite, rgb, a, light, 1, 0, 0, x1, y1, z1, x1, y0, z1, x1, y0, z0, x1, y1, z0);
    }

    private static void billboard(VertexConsumer c, PoseStack.Pose pose, Vec3 cam, TextureAtlasSprite sprite,
                                  double cx, double cy, double cz, Vector3f left, Vector3f up, float size, int rgb, int a) {
        if (a <= 0) {
            return;
        }
        float x = (float) (cx - cam.x), y = (float) (cy - cam.y), z = (float) (cz - cam.z);
        float lx = left.x() * size, ly = left.y() * size, lz = left.z() * size;
        float ux = up.x() * size, uy = up.y() * size, uz = up.z() * size;
        // facing the camera: its normal points back along the view
        Vector3f n = new Vector3f(left).cross(up);
        quad(c, pose, sprite, rgb, Math.min(255, a), LightTexture.FULL_BRIGHT, n.x(), n.y(), n.z(),
                x + lx + ux, y + ly + uy, z + lz + uz,
                x + lx - ux, y + ly - uy, z + lz - uz,
                x - lx - ux, y - ly - uy, z - lz - uz,
                x - lx + ux, y - ly + uy, z - lz + uz);
    }

    private static void quad(VertexConsumer c, PoseStack.Pose pose, TextureAtlasSprite sprite, int rgb, int a, int light,
                             float nx, float ny, float nz,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
        c.addVertex(pose, ax, ay, az).setColor(r, g, b, a).setUv(u0, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        c.addVertex(pose, bx, by, bz).setColor(r, g, b, a).setUv(u0, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        c.addVertex(pose, cx, cy, cz).setColor(r, g, b, a).setUv(u1, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        c.addVertex(pose, dx, dy, dz).setColor(r, g, b, a).setUv(u1, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
    }
}
