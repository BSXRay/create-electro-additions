package com.createelectroadditions.heat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

// the thermostat's panel: a brass-framed steel plate. on the left a thermometer tube filled to the room's temperature
// with a red mark at the target (drag it to set the target), in the middle the room, the target and the outside in
// big figures, on the right what heats the room, and below the heaters' share of their full power, the switch and
// - and + for the target
public class ThermostatScreen extends Screen {

    private static final int W = 232, H = 184;
    // the tube, and the temperatures its ends stand for
    private static final int TUBE_X = 22, TUBE_Y0 = 28, TUBE_Y1 = 132, TUBE_W = 8;
    private static final float TUBE_MIN = 0f, TUBE_MAX = 55f;
    private static final int CARD_X = 62, CARD_W = 78, CARD_Y = 26, CARD_H = 32, CARD_GAP = 3;
    private static final int INFO_X = 146, INFO_X1 = 222, INFO_Y = 26;
    private static final int BAR_X0 = 62, BAR_X1 = 222, BAR_Y = 136, BAR_H = 8;
    private static final int BTN_Y = 150, BTN_H = 16, POWER_X = 10, POWER_W = 42, MINUS_X = 62, PLUS_X = 124, STEP_W = 16;
    private static final int STATUS_Y = 170;

    private static final int BRASS = 0xFFB8893A, BRASS_LIGHT = 0xFFE2B866, BRASS_DARK = 0xFF6E4E1A;
    private static final int STEEL = 0xFF2B2E35, STEEL_DARK = 0xFF1B1D22, STEEL_LIGHT = 0xFF3D414A;
    private static final int TEXT = 0xFFEDEAE0, TEXT_DIM = 0xFF8C8F99, GOLD = 0xFFFFC456, COLD = 0xFF6EB6FF, WARN = 0xFFFF7A4A;

    private final BlockPos pos;
    private boolean on;
    private float targetC;
    private boolean dirty;
    private long followAfter;
    private boolean dragging;
    private float roomShown = Float.NaN;

    private ThermostatScreen(BlockPos pos) {
        super(Component.translatable("block.create_electro_additions.thermostat"));
        this.pos = pos;
    }

    public static void open(BlockPos pos) {
        Minecraft.getInstance().setScreen(new ThermostatScreen(pos));
    }

    @Nullable
    private ThermostatBlockEntity thermostat() {
        return minecraft != null && minecraft.level != null && minecraft.level.getBlockEntity(pos) instanceof ThermostatBlockEntity t ? t : null;
    }

    @Override
    protected void init() {
        ThermostatBlockEntity t = thermostat();
        if (t != null) {
            on = t.isOn();
            targetC = t.targetC();
        }
    }

    private int left() {
        return (width - W) / 2;
    }

    private int top() {
        return (height - H) / 2;
    }

    private boolean in(double mx, double my, int x, int y, int w, int h) {
        double lx = mx - left(), ly = my - top();
        return lx >= x && lx < x + w && ly >= y && ly < y + h;
    }

    @Override
    protected void renderBlurredBackground(float partialTick) {
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        ThermostatBlockEntity t = thermostat();
        if (t == null) {
            onClose();
            return;
        }
        long now = minecraft.level.getGameTime();
        if (dirty) {
            PacketDistributor.sendToServer(new ThermostatSettingsPacket(pos, on, targetC));
            dirty = false;
            followAfter = now + 20;
        } else if (now >= followAfter && !dragging) {
            on = t.isOn();
            targetC = t.targetC();
        }
    }

    private void changed() {
        dirty = true;
        if (minecraft != null && minecraft.level != null) {
            followAfter = minecraft.level.getGameTime() + 20;
        }
    }

    // --- drawing ---

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        ThermostatBlockEntity t = thermostat();
        if (t == null) {
            return;
        }
        int l = left(), tp = top();
        panel(g, l, tp);
        header(g, t, l, tp);
        tube(g, t, l, tp);
        cards(g, t, l, tp);
        info(g, t, l, tp);
        bar(g, t, l, tp);
        buttons(g, l, tp, mouseX, mouseY);
        Component status = status(t);
        int colour = warning(t) ? WARN : TEXT_DIM;
        float scale = Math.min(1f, (W - 20) / (float) Math.max(1, font.width(status)));
        g.pose().pushPose();
        g.pose().translate(l + 10, tp + STATUS_Y + (1 - scale) * 4, 0);
        g.pose().scale(scale, scale, 1f);
        g.drawString(font, status, 0, 0, colour, false);
        g.pose().popPose();
    }

    private void panel(GuiGraphics g, int l, int tp) {
        g.fill(l, tp, l + W, tp + H, BRASS_DARK);
        g.fill(l + 1, tp + 1, l + W - 1, tp + H - 1, BRASS);
        g.fill(l + 1, tp + 1, l + W - 1, tp + 2, BRASS_LIGHT);
        g.fill(l + 1, tp + 1, l + 2, tp + H - 1, BRASS_LIGHT);
        g.fill(l + 4, tp + 18, l + W - 4, tp + H - 4, STEEL_DARK);
        g.fill(l + 5, tp + 19, l + W - 5, tp + H - 5, STEEL);
        // rivets in the brass corners
        for (int[] r : new int[][]{{4, 4}, {W - 7, 4}, {4, H - 4}, {W - 7, H - 4}}) {
            if (r[1] < H - 4) {
                g.fill(l + r[0], tp + r[1], l + r[0] + 3, tp + r[1] + 3, BRASS_DARK);
                g.fill(l + r[0], tp + r[1], l + r[0] + 1, tp + r[1] + 1, BRASS_LIGHT);
            }
        }
    }

    private void header(GuiGraphics g, ThermostatBlockEntity t, int l, int tp) {
        g.drawString(font, title, l + 12, tp + 5, 0xFF3A2808, false);
        String tag = Component.translatable("create_electro_additions.thermostat.screen." + (!on ? "off" : t.share() > 0.01f ? "heating" : "idle"))
                .getString().toUpperCase(Locale.ROOT);
        int w = font.width(tag) + 10, x1 = l + W - 12;
        int lamp = !on ? 0xFF6A6A6A : warning(t) ? WARN : 0xFF6BE07A;
        g.fill(x1 - w, tp + 3, x1, tp + 15, BRASS_DARK);
        g.fill(x1 - w + 1, tp + 4, x1 - 1, tp + 14, STEEL_DARK);
        g.drawString(font, tag, x1 - w + 5, tp + 6, lamp, false);
    }

    private int tubeY(float c) {
        float f = (Mth.clamp(c, TUBE_MIN, TUBE_MAX) - TUBE_MIN) / (TUBE_MAX - TUBE_MIN);
        return Math.round(TUBE_Y1 - f * (TUBE_Y1 - TUBE_Y0));
    }

    private void tube(GuiGraphics g, ThermostatBlockEntity t, int l, int tp) {
        int x0 = l + TUBE_X, x1 = x0 + TUBE_W;
        // the glass, the bulb at its foot
        g.fill(x0 - 1, tp + TUBE_Y0 - 3, x1 + 1, tp + TUBE_Y1 + 1, STEEL_LIGHT);
        g.fill(x0, tp + TUBE_Y0 - 2, x1, tp + TUBE_Y1, STEEL_DARK);
        g.fill(x0 - 3, tp + TUBE_Y1, x1 + 3, tp + TUBE_Y1 + 9, STEEL_LIGHT);
        float room = Float.isNaN(t.roomC()) ? TUBE_MIN : t.roomC();
        roomShown = Float.isNaN(roomShown) ? room : roomShown + (room - roomShown) * 0.15f;
        int fillTop = tubeY(roomShown);
        for (int y = fillTop; y < TUBE_Y1; y++) {
            float c = TUBE_MIN + (TUBE_Y1 - y) / (float) (TUBE_Y1 - TUBE_Y0) * (TUBE_MAX - TUBE_MIN);
            g.fill(x0 + 1, tp + y, x1 - 1, tp + y + 1, heatColour(c));
        }
        g.fill(x0 - 2, tp + TUBE_Y1 + 1, x1 + 2, tp + TUBE_Y1 + 8, heatColour(roomShown));
        // the scale: a tick every 5 degrees, a figure every 10
        for (int c = 0; c <= 55; c += 5) {
            int y = tp + tubeY(c);
            boolean major = c % 10 == 0;
            g.fill(x1 + 2, y, x1 + (major ? 7 : 5), y + 1, TEXT_DIM);
            if (major) {
                small(g, String.valueOf(c), x1 + 9, y - 2, TEXT_DIM, 0.75f);
            }
        }
        // the target: a red arrow on the tube's left
        int ty = tp + tubeY(targetC);
        int red = on ? 0xFFE8473C : 0xFF7A4440;
        for (int i = 0; i < 4; i++) {
            g.fill(x0 - 8 + i, ty - (3 - i), x0 - 7 + i, ty + (4 - i), red);
        }
        g.fill(x0 - 10, ty, x0 - 8, ty + 1, red);
    }

    private void cards(GuiGraphics g, ThermostatBlockEntity t, int l, int tp) {
        card(g, l, tp, 0, "room", ThermostatBlockEntity.celsius(t.roomC()), TEXT);
        card(g, l, tp, 1, "set", ThermostatBlockEntity.celsius(targetC), on ? GOLD : TEXT_DIM);
        card(g, l, tp, 2, "outside", ThermostatBlockEntity.celsius(t.outsideC()), COLD);
    }

    private void card(GuiGraphics g, int l, int tp, int i, String key, String value, int colour) {
        int x = l + CARD_X, y = tp + CARD_Y + i * (CARD_H + CARD_GAP);
        g.fill(x, y, x + CARD_W, y + CARD_H, STEEL_DARK);
        g.fill(x + 1, y + 1, x + CARD_W - 1, y + CARD_H - 1, STEEL_LIGHT);
        g.fill(x + 1, y + 1, x + 3, y + CARD_H - 1, colour);
        small(g, Component.translatable("create_electro_additions.thermostat.screen." + key).getString().toUpperCase(Locale.ROOT),
                x + 6, y + 3, TEXT_DIM, 0.75f);
        float scale = Math.min(1.6f, (CARD_W - 10) / (float) Math.max(1, font.width(value)));
        g.pose().pushPose();
        g.pose().translate(x + 6, y + 12, 0);
        g.pose().scale(scale, scale, 1f);
        g.drawString(font, value, 0, 0, colour, false);
        g.pose().popPose();
    }

    private void info(GuiGraphics g, ThermostatBlockEntity t, int l, int tp) {
        int x0 = l + INFO_X, x1 = l + INFO_X1, y = tp + INFO_Y;
        g.fill(x0, y, x1, y + 3 * CARD_H + 2 * CARD_GAP, STEEL_DARK);
        String[][] rows = {
                {"room", t.closed() ? Component.translatable("create_electro_additions.thermostat.screen.blocks", t.cells()).getString()
                        : Component.translatable("create_electro_additions.thermostat.screen.open").getString()},
                {"walls", t.closed() ? String.valueOf(t.faces()) : "-"},
                {"heaters", String.valueOf(t.heaters())},
                {"draw", HeaterBlockEntity.watts(t.watts())},
                {"full", HeaterBlockEntity.watts(t.fullWatts())},
                {"hold", t.closed() ? HeaterBlockEntity.watts(t.holdWatts()) : "-"},
        };
        for (int i = 0; i < rows.length; i++) {
            int ry = y + 4 + i * 16;
            small(g, Component.translatable("create_electro_additions.thermostat.screen.row." + rows[i][0]).getString(), x0 + 4, ry, TEXT_DIM, 0.75f);
            boolean bad = i == 0 && !t.closed() || i == 2 && t.heaters() == 0 || i == 5 && t.closed() && t.holdWatts() > t.fullWatts();
            String value = rows[i][1];
            float scale = Math.min(1f, (x1 - x0 - 8) / (float) Math.max(1, font.width(value)));
            g.pose().pushPose();
            g.pose().translate(x1 - 4 - font.width(value) * scale, ry + 6, 0);
            g.pose().scale(scale, scale, 1f);
            g.drawString(font, value, 0, 0, bad ? WARN : TEXT, false);
            g.pose().popPose();
        }
    }

    // the heaters' share of their full power, in segments that light up warm
    private void bar(GuiGraphics g, ThermostatBlockEntity t, int l, int tp) {
        int x0 = l + BAR_X0, x1 = l + BAR_X1, y = tp + BAR_Y;
        g.fill(x0, y, x1, y + BAR_H, STEEL_DARK);
        int segments = 20;
        float share = on ? t.share() : 0f;
        float seg = (x1 - x0 - 2) / (float) segments;
        for (int i = 0; i < segments; i++) {
            int sx0 = Math.round(x0 + 1 + i * seg), sx1 = Math.round(x0 + 1 + (i + 1) * seg) - 1;
            boolean lit = (i + 0.5f) / segments <= share;
            g.fill(sx0, y + 1, sx1, y + BAR_H - 1, lit ? heatColour(15 + i * 2f) : STEEL_LIGHT);
        }
        small(g, Component.translatable("create_electro_additions.thermostat.screen.share", Math.round(share * 100) + "%").getString(),
                x0, y - 7, TEXT_DIM, 0.75f);
    }

    private void buttons(GuiGraphics g, int l, int tp, int mx, int my) {
        button(g, l + POWER_X, tp + BTN_Y, POWER_W, Component.translatable("create_electro_additions.thermostat.screen." + (on ? "on" : "off")).getString()
                .toUpperCase(Locale.ROOT), on ? 0xFF6BE07A : TEXT_DIM, in(mx, my, POWER_X, BTN_Y, POWER_W, BTN_H));
        button(g, l + MINUS_X, tp + BTN_Y, STEP_W, "-", TEXT, in(mx, my, MINUS_X, BTN_Y, STEP_W, BTN_H));
        button(g, l + PLUS_X, tp + BTN_Y, STEP_W, "+", TEXT, in(mx, my, PLUS_X, BTN_Y, STEP_W, BTN_H));
        int wx0 = l + MINUS_X + STEP_W + 2, wx1 = l + PLUS_X - 2;
        g.fill(wx0, tp + BTN_Y, wx1, tp + BTN_Y + BTN_H, STEEL_DARK);
        String value = ThermostatBlockEntity.celsius(targetC);
        g.drawString(font, value, (wx0 + wx1 - font.width(value)) / 2, tp + BTN_Y + 4, on ? GOLD : TEXT_DIM, false);
        small(g, Component.translatable("create_electro_additions.thermostat.screen.hint").getString(), l + PLUS_X + STEP_W + 6, tp + BTN_Y + 5,
                TEXT_DIM, 0.7f);
    }

    private void button(GuiGraphics g, int x, int y, int w, String label, int colour, boolean hover) {
        g.fill(x, y, x + w, y + BTN_H, BRASS_DARK);
        g.fill(x + 1, y + 1, x + w - 1, y + BTN_H - 1, hover ? BRASS_LIGHT : BRASS);
        g.fill(x + 2, y + 2, x + w - 2, y + BTN_H - 2, hover ? STEEL_LIGHT : STEEL);
        g.drawString(font, label, x + (w - font.width(label)) / 2, y + 4, colour, false);
    }

    private void small(GuiGraphics g, String text, int x, int y, int colour, float scale) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1f);
        g.drawString(font, text, 0, 0, colour, false);
        g.pose().popPose();
    }

    // blue cold, green mild, amber warm, red hot
    private static int heatColour(float c) {
        float[][] stops = {{0, 0x3E7BE0}, {15, 0x4FC46A}, {28, 0xFFB238}, {45, 0xE04A36}};
        int rgb = (int) stops[stops.length - 1][1];
        if (c <= stops[0][0]) {
            rgb = (int) stops[0][1];
        } else {
            for (int i = 1; i < stops.length; i++) {
                if (c <= stops[i][0]) {
                    float f = (c - stops[i - 1][0]) / (stops[i][0] - stops[i - 1][0]);
                    int a = (int) stops[i - 1][1], b = (int) stops[i][1];
                    int r = Math.round((a >> 16 & 255) + ((b >> 16 & 255) - (a >> 16 & 255)) * f);
                    int gg = Math.round((a >> 8 & 255) + ((b >> 8 & 255) - (a >> 8 & 255)) * f);
                    int bb = Math.round((a & 255) + ((b & 255) - (a & 255)) * f);
                    rgb = r << 16 | gg << 8 | bb;
                    break;
                }
            }
        }
        return 0xFF000000 | rgb;
    }

    private boolean warning(ThermostatBlockEntity t) {
        return !t.closed() || t.heaters() == 0 || on && t.holdWatts() > t.fullWatts();
    }

    private Component status(ThermostatBlockEntity t) {
        String key;
        Object[] args = {};
        if (!t.closed()) {
            return t.leakText();
        } else if (t.heaters() == 0) {
            key = "no_heaters";
        } else if (!on) {
            key = "off";
        } else if (t.holdWatts() > t.fullWatts()) {
            key = "short";
            args = new Object[]{HeaterBlockEntity.watts(t.holdWatts()), HeaterBlockEntity.watts(t.fullWatts())};
        } else if (Math.abs(t.roomC() - targetC) < 0.3f) {
            key = "holding";
        } else {
            key = t.roomC() < targetC ? "warming" : "cooling";
        }
        return Component.translatable("create_electro_additions.thermostat.status." + key, args);
    }

    // --- input ---

    private void setTarget(float celsius) {
        float next = Math.round(Mth.clamp(celsius, ThermostatBlockEntity.MIN_C, ThermostatBlockEntity.MAX_C) * 2f) / 2f;
        if (next != targetC) {
            targetC = next;
            changed();
        }
    }

    private boolean overTube(double mx, double my) {
        return in(mx, my, TUBE_X - 12, TUBE_Y0 - 4, TUBE_W + 24, TUBE_Y1 - TUBE_Y0 + 14);
    }

    private float tubeTemperature(double my) {
        float f = (float) ((top() + TUBE_Y1 - my) / (TUBE_Y1 - TUBE_Y0));
        return TUBE_MIN + f * (TUBE_MAX - TUBE_MIN);
    }

    private void click(float pitch) {
        if (minecraft != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.4f));
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (in(mx, my, POWER_X, BTN_Y, POWER_W, BTN_H)) {
                on = !on;
                changed();
                click(on ? 1.2f : 0.9f);
                return true;
            }
            float step = hasShiftDown() ? 5f : 0.5f;
            if (in(mx, my, MINUS_X, BTN_Y, STEP_W, BTN_H)) {
                setTarget(targetC - step);
                click(0.9f);
                return true;
            }
            if (in(mx, my, PLUS_X, BTN_Y, STEP_W, BTN_H)) {
                setTarget(targetC + step);
                click(1.1f);
                return true;
            }
            if (overTube(mx, my)) {
                dragging = true;
                setTarget(tubeTemperature(my));
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging) {
            setTarget(tubeTemperature(my));
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (scrollY != 0 && in(mx, my, 0, 0, W, H)) {
            setTarget(targetC + (float) Math.signum(scrollY) * (hasShiftDown() ? 5f : 0.5f));
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }
}
