package com.createelectroadditions.client;

import com.createelectroadditions.network.LockRingPacket;
import com.createelectroadditions.nozzle.HoseNozzleBlock;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

// the locking plug's ring, seen from the front of the plug: drag it round to the locked mark to hold the plug in its
// socket, or back to unlocked to pull it out. drawn flat in the same swatches as the plug's own texture. esc leaves the
// ring as it was
public class LockRingScreen extends Screen {

    private static final int RING_OUTER = 52;
    private static final int RING_INNER = 40;
    private static final int FACE = 30;
    private static final int RIDGES = 12;
    private static final float SNAP_STEP = 12.0f;
    // short, so the ring screwing home on the plug is seen once the screen is gone
    private static final int CLOSE_TICKS = 3;

    private static final int PANEL = 0xEE242427;
    private static final int PANEL_EDGE = 0xFF3a3a3e;
    private static final int RING = 0xFF6a6a64;
    private static final int RING_EDGE = 0xFF4e4e4a;
    private static final int RIDGE = 0xFF5a5a55;
    private static final int RED = 0xFFc8312c;
    private static final int RED_DARK = 0xFF891f1b;
    private static final int FACE_DARK = 0xFF3a3a3e;
    private static final int PIN = 0xFFe4e4dc;
    private static final int PIN_EDGE = 0xFFafafa9;
    private static final int LABEL = 0xFFecece6;
    private static final int DIM = 0xFF8e897c;
    private static final int GREEN = 0xFF5be05b;

    // the five contacts as they sit on the plug's face, model pixels from its middle
    private static final float[][] PINS = {{0, -1.5f}, {-1.6f, 0}, {1.6f, 0}, {-1, 1.5f}, {1, 1.5f}};

    private final BlockPos plug;
    private final boolean wasLocked;
    // 0 is unlocked with the latch to the right, LOCK_DEGREES locked, turning clockwise
    private float angle;
    private float target;
    private boolean dragging;
    private float lastMouseAngle;
    private int closeIn = -1;
    // ticks open: right after the plug goes in, the client may not see it powered yet
    private int age;
    private static final int SETTLE_TICKS = 20;

    private LockRingScreen(BlockPos plug, boolean locked) {
        super(Component.translatable("create_electro_additions.lock.title"));
        this.plug = plug;
        this.wasLocked = locked;
        this.angle = locked ? HoseNozzleBlockEntity.LOCK_DEGREES : 0.0f;
        this.target = angle;
    }

    // the plug sits in a sub-level's plot, the client level holds it there
    public static HoseNozzleBlockEntity plugAt(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return null;
        }
        dev.ryanhcode.sable.sublevel.SubLevel sub = dev.ryanhcode.sable.Sable.HELPER.getContaining(mc.level, pos);
        net.minecraft.world.level.Level level = sub != null ? sub.getLevel() : mc.level;
        return level.getBlockEntity(pos) instanceof HoseNozzleBlockEntity be ? be : null;
    }

    public static void open(BlockPos plug, boolean locked) {
        // the plug was just pushed in by hand: let go of it, the ring takes the click now
        if (GrabClientHandler.grabbing()) {
            GrabClientHandler.stopGrabbing();
        }
        Minecraft.getInstance().setScreen(new LockRingScreen(plug, locked));
    }

    // closed, by esc too: the plug is on its own again
    @Override
    public void removed() {
        super.removed();
        PacketDistributor.sendToServer(new LockRingPacket(plug, LockRingPacket.RELEASE));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0x66000000);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        int cx = width / 2;
        int cy = height / 2 + 4;
        Component unlockedText = Component.translatable("create_electro_additions.lock.unlocked");
        Component hint = Component.translatable("create_electro_additions.lock.hint");
        // the panel grows to whatever the words need, the german ones run long
        int halfH = RING_OUTER + 30;
        int half = Math.max(RING_OUTER + 30, Math.max(font.width(hint) / 2 + 8,
                Math.max(font.width(title) / 2 + 8, RING_OUTER + 18 + font.width(unlockedText) + 6)));
        g.fill(cx - half - 1, cy - halfH - 13, cx + half + 1, cy + halfH + 15, PANEL_EDGE);
        g.fill(cx - half, cy - halfH - 12, cx + half, cy + halfH + 14, PANEL);
        g.drawCenteredString(font, title, cx, cy - halfH - 6, LABEL);

        boolean locked = angle >= HoseNozzleBlockEntity.LOCK_DEGREES - 0.5f;
        boolean unlocked = angle <= 0.5f;
        // the two marks the latch turns between
        mark(g, cx, cy, 0.0f, unlocked ? LABEL : DIM);
        mark(g, cx, cy, HoseNozzleBlockEntity.LOCK_DEGREES, locked ? GREEN : DIM);
        g.drawString(font, unlockedText, cx + RING_OUTER + 18, cy - 4, unlocked ? LABEL : DIM, false);
        g.drawCenteredString(font, Component.translatable("create_electro_additions.lock.locked"),
                cx, cy + RING_OUTER + 18, locked ? GREEN : DIM);

        disk(g, cx, cy, RING_OUTER, RING_EDGE);
        disk(g, cx, cy, RING_OUTER - 1, RING);
        for (int i = 0; i < RIDGES; i++) {
            double a = Math.toRadians(angle + i * 360.0 / RIDGES + 15.0);
            int rx = cx + (int) Math.round(Math.cos(a) * (RING_OUTER + RING_INNER) / 2.0);
            int ry = cy + (int) Math.round(Math.sin(a) * (RING_OUTER + RING_INNER) / 2.0);
            g.fill(rx - 2, ry - 2, rx + 2, ry + 2, RIDGE);
        }
        disk(g, cx, cy, RING_INNER, RED_DARK);
        disk(g, cx, cy, RING_INNER - 1, RED);
        disk(g, cx, cy, FACE, FACE_DARK);
        for (float[] pin : PINS) {
            int px = cx + Math.round(pin[0] * 12);
            int py = cy + Math.round(pin[1] * 12);
            g.fill(px - 4, py - 4, px + 4, py + 4, PIN_EDGE);
            g.fill(px - 3, py - 3, px + 3, py + 3, PIN);
        }
        // the latch on the ring, the part you push round
        double a = Math.toRadians(angle);
        int lx = cx + (int) Math.round(Math.cos(a) * (RING_OUTER + 2));
        int ly = cy + (int) Math.round(Math.sin(a) * (RING_OUTER + 2));
        g.fill(lx - 7, ly - 7, lx + 7, ly + 7, RED_DARK);
        g.fill(lx - 6, ly - 6, lx + 6, ly + 6, RED);
        g.fill(lx - 2, ly - 2, lx + 2, ly + 2, LABEL);

        g.drawCenteredString(font, hint, cx, cy + halfH + 4, DIM);
    }

    private void mark(GuiGraphics g, int cx, int cy, float degrees, int color) {
        double a = Math.toRadians(degrees);
        for (int r = RING_OUTER + 10; r <= RING_OUTER + 14; r++) {
            int x = cx + (int) Math.round(Math.cos(a) * r);
            int y = cy + (int) Math.round(Math.sin(a) * r);
            g.fill(x - 1, y - 1, x + 2, y + 2, color);
        }
    }

    private static void disk(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int w = (int) Math.sqrt((double) r * r - (double) dy * dy);
            g.fill(cx - w, cy + dy, cx + w + 1, cy + dy + 1, color);
        }
    }

    private float mouseAngle(double mouseX, double mouseY) {
        return (float) Math.toDegrees(Math.atan2(mouseY - (height / 2.0 + 4), mouseX - width / 2.0));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        double dx = mouseX - width / 2.0;
        double dy = mouseY - (height / 2.0 + 4);
        if (button == 0 && closeIn < 0 && dx * dx + dy * dy <= (RING_OUTER + 12.0) * (RING_OUTER + 12.0)) {
            dragging = true;
            lastMouseAngle = mouseAngle(mouseX, mouseY);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!dragging) {
            return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        float now = mouseAngle(mouseX, mouseY);
        angle = Mth.clamp(angle + Mth.wrapDegrees(now - lastMouseAngle), 0.0f, HoseNozzleBlockEntity.LOCK_DEGREES);
        lastMouseAngle = now;
        target = angle;
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging) {
            dragging = false;
            // the ring clicks into whichever mark it is nearer
            target = angle >= HoseNozzleBlockEntity.LOCK_DEGREES / 2 ? HoseNozzleBlockEntity.LOCK_DEGREES : 0.0f;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void tick() {
        super.tick();
        Minecraft mc = Minecraft.getInstance();
        // the plug fell out or was taken: nothing left to turn
        HoseNozzleBlockEntity be = plugAt(plug);
        age++;
        if (age % 10 == 0) {
            PacketDistributor.sendToServer(new LockRingPacket(plug, LockRingPacket.HOLD));
        }
        if (be == null || (age > SETTLE_TICKS && !be.getBlockState().getValue(HoseNozzleBlock.POWERED))) {
            onClose();
            return;
        }
        if (closeIn >= 0) {
            if (--closeIn <= 0) {
                onClose();
            }
            return;
        }
        if (dragging) {
            return;
        }
        angle += Mth.clamp(target - angle, -SNAP_STEP, SNAP_STEP);
        boolean atLock = angle >= HoseNozzleBlockEntity.LOCK_DEGREES;
        boolean atOpen = angle <= 0.0f;
        if ((atLock && !wasLocked) || (atOpen && wasLocked)) {
            PacketDistributor.sendToServer(new LockRingPacket(plug, atLock ? LockRingPacket.LOCK : LockRingPacket.UNLOCK));
            closeIn = CLOSE_TICKS;
        }
    }
}
