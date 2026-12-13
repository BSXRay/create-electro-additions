package com.createelectroadditions.cable;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class NozzleCableSavedData extends SavedData {

    private static final String NAME = "create_electro_additions_nozzle_cables";

    private final Map<UUID, NozzleCable> cables = new LinkedHashMap<>();

    public static NozzleCableSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(NozzleCableSavedData::new, NozzleCableSavedData::load), NAME);
    }

    private static NozzleCableSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        NozzleCableSavedData data = new NozzleCableSavedData();
        ListTag list = tag.getList("Cables", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            NozzleCable cable = NozzleCable.load(list.getCompound(i));
            data.cables.put(cable.id, cable);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (NozzleCable cable : cables.values()) {
            list.add(cable.save());
        }
        tag.put("Cables", list);
        return tag;
    }

    public Collection<NozzleCable> all() {
        return cables.values();
    }

    public void add(NozzleCable cable) {
        cables.put(cable.id, cable);
        setDirty();
    }

    public void remove(UUID id) {
        if (cables.remove(id) != null) {
            setDirty();
        }
    }
}
