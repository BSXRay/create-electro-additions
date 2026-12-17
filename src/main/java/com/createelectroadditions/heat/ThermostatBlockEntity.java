package com.createelectroadditions.heat;

import com.createelectroadditions.compat.coldsweat.ColdSweatHeat;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.createmod.catnip.animation.LerpedFloat;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Locale;

// the thermostat: it finds its room, keeps the room's own temperature and runs the room's heaters to hold the target.
//
// the room is a simple heat store. its air and walls take ROOM_HEAT joules per kelvin for every block of air, and lose
// LEAK watts per kelvin through every face of wall, floor and ceiling that bounds it, to the outside temperature Cold
// Sweat gives where the thermostat hangs. the heaters' power goes in, times the config's heat multiplier. a big room or a long wall so takes more power to
// hold warm, and more time to warm up.
//
// to hold the target it asks the heaters for exactly what the walls lose at the target, plus what brings the air there
// within CATCH_UP seconds. the room so comes up to the target and settles on it, never past it
public class ThermostatBlockEntity extends SmartBlockEntity implements IHaveGoggleInformation {

    public static final float MIN_C = 5f;
    public static final float MAX_C = 55f;
    private static final float DEFAULT_C = 21f;
    // watts each face of the room loses per kelvin, joules a block of air stores per kelvin
    public static final double LEAK = 2.5;
    public static final double ROOM_HEAT = 150.0;
    // how fast the room is brought to the target, in seconds
    private static final double CATCH_UP = 12.0;
    // what the heaters really give can fall short of what was asked (a sagging supply, the rods easing in): the shortfall
    // is learned over TRIM seconds and asked for on top, so the room ends up exactly on the target
    private static final double TRIM = 8.0;
    // a room warmer than it should be, or one with the heating off, loses its heat this much faster
    private static final double COOL_BOOST = 1.5;
    // how often it steps, and how often it scans its room again, in ticks
    private static final int STEP_TICKS = 20;
    private static final int SCAN_TICKS = 100;
    // the outside temperature is followed slowly: Cold Sweat's own reading wanders with the weather and the time
    private static final double OUTSIDE_FOLLOW = 30.0;

    private RoomScan.Room room = RoomScan.Room.NONE;
    private long nextScan;

    // set by the player
    private boolean on = true;
    private float targetC = DEFAULT_C;
    // the room's own temperature and the outside's
    private float roomC = Float.NaN;
    private float outsideC = Float.NaN;
    // synced readings: size, faces and whether the room is closed, its heater rows, the power they give, could give at
    // full share and that the room asks for, and the share they run at
    private int cells;
    private int faces;
    private boolean closed;
    // why the room is not closed, and where it got out
    private RoomScan.Leak leak = RoomScan.Leak.NONE;
    @org.jetbrains.annotations.Nullable
    private BlockPos leakAt;
    private int heaters;
    private float watts;
    private float fullWatts;
    private float demand;
    private float share;
    // the extra watts learned to make up for what the heaters fall short of
    private float trim;
    // heat per watt drawn, from the config: synced so the screen shows the power that holding takes
    private float multiplier = 1f;

    final LerpedFloat actualGauge = LerpedFloat.angular();

    public ThermostatBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
    }

    public boolean isOn() {
        return on;
    }

    public float targetC() {
        return targetC;
    }

    public float roomC() {
        return roomC;
    }

    public float outsideC() {
        return outsideC;
    }

    public int cells() {
        return cells;
    }

    public int faces() {
        return faces;
    }

    public boolean closed() {
        return closed;
    }

    public RoomScan.Leak leak() {
        return leak;
    }

    @org.jetbrains.annotations.Nullable
    public BlockPos leakAt() {
        return leakAt;
    }

    // why the heaters are off, for the screen and the goggles
    public Component leakText() {
        return switch (leak) {
            case SKY -> leakAt == null ? Component.translatable("create_electro_additions.thermostat.leak.sky_here")
                    : Component.translatable("create_electro_additions.thermostat.leak.sky", leakAt.getX(), leakAt.getY(), leakAt.getZ());
            case TOO_BIG -> Component.translatable("create_electro_additions.thermostat.leak.too_big", com.createelectroadditions.ModConfig.maxRoomBlocks());
            default -> leakAt == null ? Component.translatable("create_electro_additions.thermostat.leak.unloaded_here")
                    : Component.translatable("create_electro_additions.thermostat.leak.unloaded", leakAt.getX(), leakAt.getY(), leakAt.getZ());
        };
    }

    public int heaters() {
        return heaters;
    }

    public float watts() {
        return watts;
    }

    public float fullWatts() {
        return fullWatts;
    }

    public float demand() {
        return demand;
    }

    public float share() {
        return share;
    }

    // the power that holds the room at the target against the outside, once it is there
    public float holdWatts() {
        return (float) Math.max(0.0, LEAK * faces * (targetC - outsideC) / multiplier);
    }

    // from the screen
    public void apply(boolean on, float targetC) {
        this.on = on;
        this.targetC = Math.max(MIN_C, Math.min(MAX_C, Math.round(targetC * 2f) / 2f));
        setChanged();
        sendData();
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null) {
            return;
        }
        if (level.isClientSide) {
            actualGauge.tickChaser();
            return;
        }
        long now = level.getGameTime();
        if (now % STEP_TICKS != 0 || !(level instanceof ServerLevel server)) {
            return;
        }
        if (now >= nextScan) {
            nextScan = now + SCAN_TICKS;
            room = RoomScan.scan(server, worldPosition);
        }
        step(server, now);
    }

    private void step(ServerLevel server, long now) {
        float reading = (float) ColdSweatHeat.celsiusAt(server, worldPosition);
        float outside = Float.isNaN(outsideC) ? reading
                : (float) (outsideC + (reading - outsideC) * (1.0 - Math.exp(-STEP_TICKS / 20.0 / OUTSIDE_FOLLOW)));
        if (Float.isNaN(roomC)) {
            roomC = outside;
        }
        double seconds = STEP_TICKS / 20.0;
        multiplier = (float) com.createelectroadditions.ModConfig.heaterMultiplier();
        // what the heaters gave over the last step and could give
        double given = 0.0, full = 0.0;
        for (BlockPos at : room.heaters()) {
            if (server.getBlockEntity(at) instanceof HeaterBlockEntity row) {
                given += row.watts();
                full += row.fullWatts();
            }
        }
        double newRoom;
        double wanted = 0.0;
        if (room.closed()) {
            double store = ROOM_HEAT * room.size();
            double leak = LEAK * room.faces();
            // the room over the last step: what came in from the heaters, what left through the walls
            double cooling = !on || roomC > targetC + 0.5f ? leak * COOL_BOOST : leak;
            double rate = cooling / store;
            double balance = outside + given * multiplier / cooling;
            newRoom = balance + (roomC - balance) * Math.exp(-rate * seconds);
            if (on) {
                double error = targetC - newRoom;
                double base = leak * (targetC - outside) + store * error / CATCH_UP;
                // learn only while the heaters have room left to give more or less, and only near the target
                boolean free = share > 0.01f && share < 0.99f || error < 0 && trim > 0 || error > 0 && trim < 0;
                if (free && Math.abs(error) < 3.0) {
                    trim = (float) Math.max(-full * multiplier, Math.min(full * multiplier, trim + leak * error * seconds / TRIM));
                }
                wanted = Math.max(0.0, base + trim);
            } else {
                trim = 0f;
            }
        } else {
            // no walls: the room is the outside
            newRoom = outside;
            given = 0.0;
        }
        float newShare = full > 1.0 ? (float) Math.min(1.0, wanted / (full * multiplier)) : 0.0f;
        for (BlockPos at : room.heaters()) {
            if (server.getBlockEntity(at) instanceof HeaterBlockEntity row) {
                row.regulate(newShare, worldPosition, now);
            }
        }
        // everyone inside feels the room rather than the weather
        if (room.closed()) {
            for (ServerPlayer player : server.players()) {
                if (room.cells().contains(player.blockPosition()) || room.cells().contains(player.blockPosition().above())) {
                    ColdSweatHeat.feelRoom(player, newRoom, outside, STEP_TICKS * 2);
                }
            }
        }
        boolean changed = Float.isNaN(outsideC) || Math.abs(newRoom - roomC) > 0.02f || Math.abs(outside - outsideC) > 0.1f
                || cells != room.size() || faces != room.faces() || closed != room.closed() || leak != room.leak() || !java.util.Objects.equals(leakAt, room.leakAt()) || heaters != room.heaters().size()
                || Math.abs(newShare - share) > 0.005f || Math.abs(given - watts) > Math.max(50.0, watts * 0.02)
                || Math.abs(full - fullWatts) > Math.max(50.0, fullWatts * 0.02) || Math.abs(wanted / multiplier - demand) > Math.max(50.0, demand * 0.02);
        roomC = (float) newRoom;
        outsideC = outside;
        cells = room.size();
        faces = room.faces();
        closed = room.closed();
        leak = room.leak();
        leakAt = room.leakAt();
        heaters = room.heaters().size();
        watts = (float) given;
        fullWatts = (float) full;
        demand = (float) (wanted / multiplier);
        share = newShare;
        setChanged();
        if (changed) {
            sendData();
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putBoolean("On", on);
        tag.putFloat("Target", targetC);
        if (!Float.isNaN(roomC)) {
            tag.putFloat("Room", roomC);
        }
        if (!Float.isNaN(outsideC)) {
            tag.putFloat("Outside", outsideC);
        }
        tag.putInt("Cells", cells);
        tag.putInt("Faces", faces);
        tag.putBoolean("Closed", closed);
        tag.putInt("Leak", leak.ordinal());
        if (leakAt != null) {
            tag.put("LeakAt", net.minecraft.nbt.NbtUtils.writeBlockPos(leakAt));
        }
        tag.putInt("Heaters", heaters);
        tag.putFloat("Watts", watts);
        tag.putFloat("Full", fullWatts);
        tag.putFloat("Demand", demand);
        tag.putFloat("Share", share);
        tag.putFloat("Trim", trim);
        tag.putFloat("Multiplier", multiplier);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        on = !tag.contains("On") || tag.getBoolean("On");
        targetC = tag.contains("Target") ? tag.getFloat("Target") : DEFAULT_C;
        roomC = tag.contains("Room") ? tag.getFloat("Room") : Float.NaN;
        outsideC = tag.contains("Outside") ? tag.getFloat("Outside") : Float.NaN;
        cells = tag.getInt("Cells");
        faces = tag.getInt("Faces");
        closed = tag.getBoolean("Closed");
        leak = RoomScan.Leak.values()[Math.max(0, Math.min(RoomScan.Leak.values().length - 1, tag.getInt("Leak")))];
        leakAt = net.minecraft.nbt.NbtUtils.readBlockPos(tag, "LeakAt").orElse(null);
        heaters = tag.getInt("Heaters");
        watts = tag.getFloat("Watts");
        fullWatts = tag.getFloat("Full");
        demand = tag.getFloat("Demand");
        share = tag.getFloat("Share");
        trim = tag.getFloat("Trim");
        multiplier = tag.contains("Multiplier") ? Math.max(0.1f, tag.getFloat("Multiplier")) : 1f;
        if (clientPacket && !Float.isNaN(roomC)) {
            actualGauge.chase(ThermostatRenderer.degrees(roomC), 0.15, LerpedFloat.Chaser.EXP);
        }
    }

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(Component.literal("    ").append(Component.translatable("create_electro_additions.thermostat.header")));
        tooltip.add(line("create_electro_additions.thermostat.actual", Component.literal(celsius(roomC)).withStyle(ChatFormatting.AQUA)));
        tooltip.add(line("create_electro_additions.thermostat.target_line", Component.literal(celsius(targetC))
                .withStyle(on ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY)));
        if (!closed) {
            tooltip.add(Component.literal("     ").append(leakText()).withStyle(ChatFormatting.RED));
            return true;
        }
        tooltip.add(line("create_electro_additions.thermostat.room", Component.literal(String.valueOf(cells)).withStyle(ChatFormatting.AQUA)));
        tooltip.add(line("create_electro_additions.thermostat.power", Component.literal(HeaterBlockEntity.watts(watts) + " / "
                + HeaterBlockEntity.watts(fullWatts)).withStyle(ChatFormatting.GOLD)));
        if (on && holdWatts() > fullWatts) {
            tooltip.add(line("create_electro_additions.thermostat.short", Component.literal(HeaterBlockEntity.watts(holdWatts())))
                    .withStyle(ChatFormatting.RED));
        }
        return true;
    }

    public static String celsius(float c) {
        return Float.isNaN(c) ? "--" : String.format(Locale.ROOT, "%.1f °C", c);
    }

    private static MutableComponent line(String key, Object... args) {
        return Component.literal("     ").append(Component.translatable(key, args)).withStyle(ChatFormatting.GRAY);
    }
}
