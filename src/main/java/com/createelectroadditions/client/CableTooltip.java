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
        try {
            ElectricStatsTooltipModifier.ALL_ENTRIES.register(com.createelectroadditions.ModRegistry.STRING_LIGHTS.get(), new ElectricStatsTooltipModifier.ElectricStatSet()
                    .addResistancePerMeter(() -> CEEWireTypes.HEAVILY_INSULATED.get().getResistance())
                    .addMaxVoltage(ModConfig::insulationVoltage)
                    .addMaxCurrent(ModConfig::maxCurrent));
        } catch (IllegalArgumentException | IllegalStateException e) {
            CreateElectroAdditions.LOGGER.warn("String lights stats not shown", e);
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
        } else if (NozzleCables.isHose(event.getItemStack())) {
            event.getToolTip().add(1, Component.translatable("create_electro_additions.hose.tooltip")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
