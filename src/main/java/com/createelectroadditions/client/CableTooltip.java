package com.createelectroadditions.client;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.ModConfig;
import com.createelectroadditions.cable.NozzleCables;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.client.ElectricStatsTooltipModifier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

// heavily insulated wire shows the nozzle wire's limits the same way electro energetics' spools show theirs,
// read live from this mod's (server synced) config
public final class CableTooltip {

    private CableTooltip() {
    }

    public static void register() {
        Item wire = BuiltInRegistries.ITEM.get(NozzleCables.WIRE_ITEM);
        try {
            ElectricStatsTooltipModifier.ALL_ENTRIES.register(wire, new ElectricStatsTooltipModifier.ElectricStatSet()
                    .addResistancePerMeter(() -> CEEWireTypes.HEAVILY_INSULATED.get().getResistance())
                    .addMaxVoltage(ModConfig::insulationVoltage)
                    .addMaxCurrent(ModConfig::maxCurrent));
        } catch (IllegalArgumentException | IllegalStateException e) {
            CreateElectroAdditions.LOGGER.warn("Heavily insulated wire already has electric stats, nozzle wire stats not shown", e);
        }
        // one heater's rods: their resistance, the voltage of full power and the power there
        if (com.createelectroadditions.compat.coldsweat.ColdSweat.LOADED) {
            try {
                ElectricStatsTooltipModifier.ALL_ENTRIES.register(com.createelectroadditions.ModRegistry.ELECTRIC_HEATER_ITEM.get(), new ElectricStatsTooltipModifier.ElectricStatSet()
                        .addResistance(com.createelectroadditions.heat.HeaterDevice::ohms)
                        .addMaxVoltage(com.createelectroadditions.heat.HeaterDevice::fullVolts)
                        .addMaxPower(com.createelectroadditions.heat.HeaterDevice::fullWatts));
            } catch (IllegalArgumentException | IllegalStateException e) {
                CreateElectroAdditions.LOGGER.warn("Electric heater stats not shown", e);
            }
        }
        // the grow bulb's numbers: its resistance, the most voltage it holds before it burns out and the power it draws there
        try {
            ElectricStatsTooltipModifier.ALL_ENTRIES.register(com.createelectroadditions.ModRegistry.GROW_BULB_ITEM.get(), new ElectricStatsTooltipModifier.ElectricStatSet()
                    .addResistance(CableTooltip::growOhms)
                    .addMaxVoltage(com.createelectroadditions.grow.GrowBulbDevice::maxVolts)
                    .addMaxPower(() -> Math.pow(com.createelectroadditions.grow.GrowBulbDevice.maxVolts(), 2) / growOhms()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            CreateElectroAdditions.LOGGER.warn("Grow bulb stats not shown", e);
        }
    }

    // electro energetics adds the stats block after the description, this hint goes on top of it
    public static void onTooltip(ItemTooltipEvent event) {
        if (NozzleCables.isWire(event.getItemStack())) {
            event.getToolTip().add(1, Component.translatable("create_electro_additions.cable.tooltip")
                    .withStyle(ChatFormatting.GRAY));
        } else if (NozzleCables.isLights(event.getItemStack())) {
            event.getToolTip().add(1, Component.translatable("create_electro_additions.lights.tooltip")
                    .withStyle(ChatFormatting.GRAY));
            event.getToolTip().add(2, Component.translatable("create_electro_additions.lights.power",
                    Component.literal((int) com.createelectroadditions.cable.StringLights.WATTS + " W").withStyle(ChatFormatting.GOLD))
                    .withStyle(ChatFormatting.GRAY));
            // the same stats block as the heavily insulated wire, read from the wire's own entry: it carries the same
            new ElectricStatsTooltipModifier(BuiltInRegistries.ITEM.get(NozzleCables.WIRE_ITEM)).modify(event);
        } else if (event.getItemStack().is(com.createelectroadditions.ModRegistry.GROW_BULB_ITEM.get())) {
            growTooltip(event.getToolTip());
            new ElectricStatsTooltipModifier(com.createelectroadditions.ModRegistry.GROW_BULB_ITEM.get()).modify(event);
        } else if (com.createelectroadditions.compat.coldsweat.ColdSweat.LOADED
                && event.getItemStack().is(com.createelectroadditions.ModRegistry.ELECTRIC_HEATER_ITEM.get())) {
            event.getToolTip().add(1, Component.translatable("create_electro_additions.heater.tooltip",
                    Component.literal(volts(com.createelectroadditions.heat.HeaterDevice.minVolts())).withStyle(ChatFormatting.AQUA), Component.literal(volts(com.createelectroadditions.heat.HeaterDevice.fullVolts())).withStyle(ChatFormatting.AQUA))
                    .withStyle(ChatFormatting.GRAY));
            new ElectricStatsTooltipModifier(com.createelectroadditions.ModRegistry.ELECTRIC_HEATER_ITEM.get()).modify(event);
        } else if (com.createelectroadditions.compat.coldsweat.ColdSweat.LOADED
                && event.getItemStack().is(com.createelectroadditions.ModRegistry.THERMOSTAT_ITEM.get())) {
            event.getToolTip().add(1, Component.translatable("create_electro_additions.thermostat.tooltip").withStyle(ChatFormatting.GRAY));
        } else if (NozzleCables.isHose(event.getItemStack())) {
            event.getToolTip().add(1, Component.translatable("create_electro_additions.hose.tooltip")
                    .withStyle(ChatFormatting.GRAY));
        }
    }

    private static String volts(double v) {
        return v >= 1000.0 ? String.format(java.util.Locale.ROOT, v % 1000.0 == 0 ? "%.0f kV" : "%.1f kV", v / 1000.0) : String.format(java.util.Locale.ROOT, "%.0f V", v);
    }

    private static double growOhms() {
        return com.george_vi.electroenergetics.config.CEEConfigs.server().resistanceValues.bulbResistance.get()
                / com.createelectroadditions.grow.GrowBulbDevice.POWER;
    }

    // what the grow bulb does, from the config; its numbers follow in electro energetics' own stats block
    private static void growTooltip(java.util.List<Component> tip) {
        double plain = com.george_vi.electroenergetics.config.CEEConfigs.server().resistanceValues.bulbResistance.get();
        double ohms = plain / com.createelectroadditions.grow.GrowBulbDevice.POWER;
        double volts = com.createelectroadditions.grow.GrowBulbDevice.FULL_VOLTS;
        tip.add(1, Component.translatable("create_electro_additions.grow_bulb.tooltip",
                Component.literal(String.valueOf(com.createelectroadditions.ModConfig.growRadius())).withStyle(ChatFormatting.GOLD),
                Component.literal(String.format(java.util.Locale.ROOT, "%.3gx", com.createelectroadditions.ModConfig.growMultiplier())).withStyle(ChatFormatting.GOLD))
                .withStyle(ChatFormatting.GRAY));
    }
}
