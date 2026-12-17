package com.createelectroadditions.heat;

import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.createmod.catnip.animation.LerpedFloat;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

// one heater of a row: how hot its rods are, and on the first heater what the row draws and which thermostat runs it
public class HeaterBlockEntity extends SmartBlockEntity implements IHaveGoggleInformation {

    // a thermostat that stops sending lets the heater run on its own, at full power, after this long
    private static final long REGULATION_TICKS = 100;

    // 0 cold to 1 full heat, the same on every heater of the row
    private float heat;
    // first heater only: the voltage across the terminals, the power drawn, the row's length, the thermostat's share
    private float volts;
    private float watts;
    // what the row would give at full share at the voltage it has now
    private float fullWatts;
    private int row = 1;
    private float duty = 1.0f;
    @Nullable
    private BlockPos thermostat;

    // server: the share the thermostat set and until when it holds
    private float setDuty = 1.0f;
    private long regulatedUntil;
    // the share the rods run at now: it eases to the set one, so the draw on the grid never jumps
    private float applied = 1.0f;
    private static final float EASE_PER_TICK = 0.02f;

    final LerpedFloat glow = LerpedFloat.linear();

    public HeaterBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
    }

    @Override
    public void tick() {
        super.tick();
        if (level != null && level.isClientSide) {
            glow.tickChaser();
        }
    }

    public float heat() {
        return heat;
    }

    public float watts() {
        return watts;
    }

    public float fullWatts() {
        return fullWatts;
    }

    // a thermostat runs this row: then its warmth goes into the room, not to whoever stands close
    public boolean regulated() {
        return thermostat != null;
    }

    // a thermostat sets the share of full power the row runs at
    public void regulate(float share, BlockPos by, long now) {
        setDuty = Math.max(0.0f, Math.min(1.0f, share));
        regulatedUntil = now + REGULATION_TICKS;
        if (!by.equals(thermostat)) {
            thermostat = by;
            sendData();
        }
    }

    float dutyNow(long now) {
        float wanted = setDuty;
        if (now > regulatedUntil) {
            if (thermostat != null) {
                thermostat = null;
                sendData();
            }
            wanted = 1.0f;
        }
        applied += Math.max(-EASE_PER_TICK, Math.min(EASE_PER_TICK, wanted - applied));
        return applied;
    }

    void setHeat(float value) {
        if (Math.abs(value - heat) > 0.02f || (value == 0.0f) != (heat == 0.0f)) {
            heat = value;
            sendData();
        }
    }

    void readings(float volts, float watts, float fullWatts, int row, float duty) {
        this.fullWatts = fullWatts;
        boolean changed = Math.abs(volts - this.volts) > Math.max(5.0f, this.volts * 0.02f)
                || Math.abs(watts - this.watts) > Math.max(5.0f, this.watts * 0.02f)
                || row != this.row || Math.abs(duty - this.duty) > 0.01f;
        this.volts = volts;
        this.watts = watts;
        this.row = row;
        this.duty = duty;
        if (changed) {
            sendData();
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putFloat("Heat", heat);
        tag.putFloat("Volts", volts);
        tag.putFloat("Watts", watts);
        tag.putFloat("Full", fullWatts);
        tag.putInt("Row", row);
        tag.putFloat("Duty", duty);
        if (thermostat != null) {
            tag.put("Thermostat", NbtUtils.writeBlockPos(thermostat));
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        heat = tag.getFloat("Heat");
        volts = tag.getFloat("Volts");
        watts = tag.getFloat("Watts");
        fullWatts = tag.getFloat("Full");
        row = Math.max(1, tag.getInt("Row"));
        duty = tag.getFloat("Duty");
        thermostat = NbtUtils.readBlockPos(tag, "Thermostat").orElse(null);
        if (clientPacket) {
            glow.chase(heat, 0.05, LerpedFloat.Chaser.EXP);
        }
    }

    // goggles on any heater of a row show the row's first, which runs it
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        HeaterBlockEntity lead = this;
        if (level != null && !getBlockState().getValue(ElectricHeaterBlock.PART).leads()
                && level.getBlockEntity(ElectricHeaterBlock.leader(level, worldPosition, getBlockState())) instanceof HeaterBlockEntity first) {
            lead = first;
        }
        tooltip.add(Component.literal("    ").append(Component.translatable("create_electro_additions.heater.header")));
        tooltip.add(line("create_electro_additions.heater.row", Component.literal(String.valueOf(lead.row)).withStyle(ChatFormatting.AQUA)));
        tooltip.add(line("create_electro_additions.heater.voltage", Component.literal(String.format(Locale.ROOT, "%.0f V", lead.volts))
                .withStyle(lead.volts < HeaterDevice.minVolts() ? ChatFormatting.RED : ChatFormatting.AQUA)));
        tooltip.add(line("create_electro_additions.heater.power", Component.literal(watts(lead.watts) + " / " + watts(lead.fullWatts)).withStyle(ChatFormatting.GOLD)));
        tooltip.add(line("create_electro_additions.heater.heat", Component.literal(Math.round(lead.heat * 100) + " %").withStyle(ChatFormatting.GOLD)));
        if (lead.volts < HeaterDevice.minVolts()) {
            tooltip.add(line("create_electro_additions.heater.too_low", Component.literal(String.format(Locale.ROOT, "%.0f V", HeaterDevice.minVolts())))
                    .withStyle(ChatFormatting.RED));
        }
        tooltip.add(lead.thermostat != null
                ? line("create_electro_additions.heater.regulated", Component.literal(Math.round(lead.duty * 100) + " %").withStyle(ChatFormatting.AQUA))
                : line("create_electro_additions.heater.unregulated").withStyle(ChatFormatting.DARK_GRAY));
        return true;
    }

    public static String watts(float watts) {
        return watts >= 1000.0f ? String.format(Locale.ROOT, "%.1f kW", watts / 1000.0f) : String.format(Locale.ROOT, "%.0f W", watts);
    }

    private static net.minecraft.network.chat.MutableComponent line(String key, Object... args) {
        return Component.literal("     ").append(Component.translatable(key, args)).withStyle(ChatFormatting.GRAY);
    }
}
