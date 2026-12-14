package com.createelectroadditions.compat.ccaddon;

import com.createelectroadditions.ModRegistry;
import com.george_vi.electroenergetics.simulation.WireType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.neoforged.fml.ModList;

// the computercraft addon for electro energetics finds a computer's peripherals by walking its data cables from
// node to node. the walk only follows wires of a data cable type, so CableGraphDataPlugMixin lets it go on
// through a data socket's plug contact and the plug wire's conductors as well. without the addon this does nothing
// and the data socket isn't registered at all.
public final class DataCables {
    public static final String MOD_ID = "computercraft_cee_addon";
    public static final boolean LOADED = ModList.get().isLoaded(MOD_ID);

    // the addon tells its data cables apart by the spool they're laid with, every colour and size shares it
    private static final ResourceLocation SPOOL = ResourceLocation.fromNamespaceAndPath(MOD_ID, "peripheral_cable_spool");

    private DataCables() {
    }

    public static boolean isDataCable(WireType type) {
        Item spool = type == null ? null : type.getSpooledItem();
        return spool != null && SPOOL.equals(BuiltInRegistries.ITEM.getKey(spool));
    }

    // wires of this mod that pass data on: the plug contact on a data socket and the plug wire between two plugs.
    // the plain contact of a power socket stops the walk, so data only gets through from data socket to data socket.
    public static boolean carriesData(WireType type) {
        return type != null && (type == ModRegistry.NOZZLE_CABLE_WIRE.get() || type == ModRegistry.NOZZLE_DATA_CONTACT_WIRE.get());
    }

    // whether the addon's walk may go on along a wire of type a while it follows data cables of type b
    public static boolean passes(WireType a, WireType b) {
        return carriesData(a) && isDataCable(b) || carriesData(b) && isDataCable(a);
    }
}
